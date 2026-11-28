package com.example.core.network

import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class EgressLogEntry(
    val timestampLabel: String,
    val method: String,
    val endpoint: String,
    val statusCode: Int,
    val responseBytes: Long,
    val durationMs: Long,
    val category: String
)

data class EgressStats(
    val totalRequests: Int = 0,
    val postgrestRequests: Int = 0,
    val authRequests: Int = 0,
    val blockedByCircuitBreaker: Int = 0,
    val totalResponseBytes: Long = 0L,
    val totalRequestBytes: Long = 0L,
    val isCircuitOpen: Boolean = false,
    val circuitPauseUntilMs: Long = 0L,
    val lastStatusNote: String = "Normal",
    val topEndpoints: Map<String, Long> = emptyMap(),
    val recentLogs: List<EgressLogEntry> = emptyList()
)

class CircuitOpenException(message: String) : IOException(message)

/**
 * Tracks Supabase outbound/inbound bandwidth (egress from Supabase = response bytes received by app),
 * records a sanitized in-app usage log (no headers, tokens, or query params), and automatically pauses
 * Auth + PostgREST calls when Supabase signals quota exhaustion, rate limiting, or a paused project
 * (HTTP 402, 429, 503, 504, 540).
 */
object EgressMonitor {
    private const val TAG = "EgressMonitor"
    private const val MAX_LOG_ENTRIES = 25

    private val totalRequests = AtomicInteger(0)
    private val postgrestRequests = AtomicInteger(0)
    private val authRequests = AtomicInteger(0)
    private val blockedRequests = AtomicInteger(0)
    private val totalResponseBytes = AtomicLong(0L)
    private val totalRequestBytes = AtomicLong(0L)
    private val bytesByEndpoint = ConcurrentHashMap<String, AtomicLong>()
    private val recentLogsLock = Any()
    private val recentLogsBuffer = ArrayDeque<EgressLogEntry>(MAX_LOG_ENTRIES + 1)

    @Volatile
    private var circuitOpenUntilMs: Long = 0L

    @Volatile
    private var consecutiveFailures: Int = 0

    @Volatile
    private var lastNote: String = "Normal (Egress Saver Active)"

    private val _stats = MutableStateFlow(EgressStats())
    val stats: StateFlow<EgressStats> = _stats.asStateFlow()

    fun isCircuitOpen(): Boolean {
        val now = System.currentTimeMillis()
        if (circuitOpenUntilMs > now) return true
        if (circuitOpenUntilMs != 0L) {
            circuitOpenUntilMs = 0L
            lastNote = "Recovered — resuming throttled sync"
            publishStats()
        }
        return false
    }

    fun remainingPauseSeconds(): Long {
        val remaining = circuitOpenUntilMs - System.currentTimeMillis()
        return if (remaining > 0) (remaining / 1000L) + 1L else 0L
    }

    fun resetCircuitBreaker() {
        circuitOpenUntilMs = 0L
        consecutiveFailures = 0
        lastNote = "Resumed manually"
        publishStats()
    }

    fun resetStats() {
        totalRequests.set(0)
        postgrestRequests.set(0)
        authRequests.set(0)
        blockedRequests.set(0)
        totalResponseBytes.set(0L)
        totalRequestBytes.set(0L)
        bytesByEndpoint.clear()
        synchronized(recentLogsLock) {
            recentLogsBuffer.clear()
        }
        lastNote = if (isCircuitOpen()) "Paused (${remainingPauseSeconds()}s)" else "Stats reset — Egress Saver Active"
        publishStats()
    }

    fun recordBlocked(method: String = "REQ", path: String = "/blocked") {
        blockedRequests.incrementAndGet()
        appendLog(
            method = method,
            endpoint = path.substringBefore("?"),
            statusCode = 0,
            responseBytes = 0L,
            durationMs = 0L,
            category = "PAUSED"
        )
        publishStats()
    }

    private fun currentTimeLabel(): String {
        val sdf = SimpleDateFormat("HH:mm:ss", Locale.US)
        return sdf.format(Date())
    }

    private fun appendLog(
        method: String,
        endpoint: String,
        statusCode: Int,
        responseBytes: Long,
        durationMs: Long,
        category: String
    ) {
        val entry = EgressLogEntry(
            timestampLabel = currentTimeLabel(),
            method = method,
            endpoint = endpoint.substringBefore("?").take(48),
            statusCode = statusCode,
            responseBytes = responseBytes.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            category = category
        )
        synchronized(recentLogsLock) {
            recentLogsBuffer.addFirst(entry)
            while (recentLogsBuffer.size > MAX_LOG_ENTRIES) {
                recentLogsBuffer.removeLast()
            }
        }
    }

    internal fun tripCircuit(
        httpCode: Int,
        reason: String,
        method: String = "REQ",
        path: String = "/",
        durationMs: Long = 0L
    ) {
        consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(5)
        // Exponential backoff: 60s, 120s, 240s, 300s max
        val pauseMs = (60_000L * (1L shl (consecutiveFailures - 1))).coerceAtMost(300_000L)
        circuitOpenUntilMs = System.currentTimeMillis() + pauseMs
        lastNote = "Paused ${pauseMs / 1000}s ($httpCode: $reason)"
        appendLog(
            method = method,
            endpoint = path,
            statusCode = httpCode,
            responseBytes = 0L,
            durationMs = durationMs,
            category = "LIMIT"
        )
        Log.w(TAG, "Supabase circuit breaker TRIPPED ($httpCode). Pausing requests for ${pauseMs / 1000}s.")
        publishStats()
    }

    internal fun recordNetworkFailure(reason: String, method: String = "REQ", path: String = "/", durationMs: Long = 0L) {
        consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(4)
        appendLog(
            method = method,
            endpoint = path,
            statusCode = -1,
            responseBytes = 0L,
            durationMs = durationMs,
            category = "NET_ERR"
        )
        if (consecutiveFailures >= 3) {
            val pauseMs = 60_000L
            circuitOpenUntilMs = System.currentTimeMillis() + pauseMs
            lastNote = "Paused 60s (Repeated connection failures)"
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "Supabase repeated failures ($reason). Pausing requests for 60s.")
            }
        }
        publishStats()
    }

    internal fun recordSuccess(
        method: String,
        path: String,
        statusCode: Int,
        reqBytes: Long,
        respBytes: Long,
        durationMs: Long,
        isAuth: Boolean
    ) {
        consecutiveFailures = 0
        totalRequests.incrementAndGet()
        if (isAuth) authRequests.incrementAndGet() else postgrestRequests.incrementAndGet()
        totalRequestBytes.addAndGet(reqBytes.coerceAtLeast(0L))
        totalResponseBytes.addAndGet(respBytes.coerceAtLeast(0L))

        val cleanPath = path.substringBefore("?")
        bytesByEndpoint.computeIfAbsent(cleanPath) { AtomicLong(0L) }.addAndGet(respBytes.coerceAtLeast(0L))

        appendLog(
            method = method,
            endpoint = cleanPath,
            statusCode = statusCode,
            responseBytes = respBytes,
            durationMs = durationMs,
            category = if (isAuth) "AUTH" else "DB"
        )

        lastNote = "Active (${formatBytes(totalResponseBytes.get())} egress)"
        if (BuildConfig.DEBUG) {
            Log.d(
                TAG,
                "Supabase $method $cleanPath [$statusCode] | egress=${formatBytes(respBytes)} | total=${formatBytes(totalResponseBytes.get())} | reqs=${totalRequests.get()}"
            )
        }
        publishStats()
    }

    fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024L -> "${bytes} B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        }
    }

    private fun publishStats() {
        val now = System.currentTimeMillis()
        val top = bytesByEndpoint.entries
            .sortedByDescending { it.value.get() }
            .take(5)
            .associate { it.key to it.value.get() }
        val logsSnapshot = synchronized(recentLogsLock) {
            recentLogsBuffer.toList()
        }

        _stats.value = EgressStats(
            totalRequests = totalRequests.get(),
            postgrestRequests = postgrestRequests.get(),
            authRequests = authRequests.get(),
            blockedByCircuitBreaker = blockedRequests.get(),
            totalResponseBytes = totalResponseBytes.get(),
            totalRequestBytes = totalRequestBytes.get(),
            isCircuitOpen = circuitOpenUntilMs > now,
            circuitPauseUntilMs = circuitOpenUntilMs,
            lastStatusNote = lastNote,
            topEndpoints = top,
            recentLogs = logsSnapshot
        )
    }

    fun createInterceptor(): Interceptor = Interceptor { chain ->
        val request = chain.request()
        val method = request.method
        val path = request.url.encodedPath
        val isAuth = path.contains("/auth/v1/")
        val startMs = System.currentTimeMillis()

        // Pause background/automatic requests while Supabase is throttled or paused
        if (isCircuitOpen()) {
            val isExplicitUserAction = request.header("X-User-Initiated") == "true"
            if (!isExplicitUserAction) {
                recordBlocked(method, path)
                throw CircuitOpenException(
                    "Supabase requests temporarily paused (${remainingPauseSeconds()}s remaining) to conserve egress."
                )
            }
        }

        val reqBytes = try {
            request.body?.contentLength()?.coerceAtLeast(0L) ?: 0L
        } catch (_: Exception) {
            0L
        }

        val response: Response = try {
            chain.proceed(request)
        } catch (e: IOException) {
            val durationMs = System.currentTimeMillis() - startMs
            recordNetworkFailure(e.localizedMessage ?: "IO error", method, path, durationMs)
            throw e
        }

        val durationMs = System.currentTimeMillis() - startMs
        val contentLength = response.body?.contentLength() ?: -1L
        val respBytes = if (contentLength >= 0L) {
            contentLength
        } else {
            // Peek up to 2 MB without consuming the body stream to measure real egress bytes
            try {
                response.peekBody(2L * 1024L * 1024L).bytes().size.toLong()
            } catch (_: Exception) {
                0L
            }
        }

        // Trip circuit breaker on Supabase quota / rate-limit / paused-project codes
        when (response.code) {
            402 -> tripCircuit(402, "Supabase egress/plan quota exceeded", method, path, durationMs)
            429 -> tripCircuit(429, "Supabase rate limit exceeded", method, path, durationMs)
            503, 504, 540 -> tripCircuit(response.code, "Supabase project paused or unavailable", method, path, durationMs)
            else -> recordSuccess(method, path, response.code, reqBytes, respBytes, durationMs, isAuth)
        }

        response
    }
}
