package com.example.features

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.data.*
import com.example.core.network.EgressMonitor
import com.example.core.network.EgressStats
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getDatabase(application)
    private val repository = MailRepository(application, database)

    // --- Core State Backings ---
    val activeUser: StateFlow<UserEntity?> = repository.activeUserFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _activeInbox = MutableStateFlow<InboxEntity?>(null)
    val activeInbox: StateFlow<InboxEntity?> = _activeInbox.asStateFlow()

    private val _currentTabIndex = MutableStateFlow(0)
    val currentTabIndex: StateFlow<Int> = _currentTabIndex.asStateFlow()

    private val _isAppInForeground = MutableStateFlow(true)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()

    // Egress monitoring & user-controlled sync pause
    val egressStats: StateFlow<EgressStats> = EgressMonitor.stats

    private val _isAutoSyncPaused = MutableStateFlow(repository.isAutoSyncPaused())
    val isAutoSyncPaused: StateFlow<Boolean> = _isAutoSyncPaused.asStateFlow()

    // On-demand email detail body state (avoids downloading html_content in list/poll queries)
    private val _selectedMessageDetail = MutableStateFlow<MessageEntity?>(null)
    val selectedMessageDetail: StateFlow<MessageEntity?> = _selectedMessageDetail.asStateFlow()

    private val _isLoadingMessageBody = MutableStateFlow(false)
    val isLoadingMessageBody: StateFlow<Boolean> = _isLoadingMessageBody.asStateFlow()

    fun setAppInForeground(inForeground: Boolean) {
        _isAppInForeground.value = inForeground
    }

    fun toggleAutoSyncPaused() {
        val next = !_isAutoSyncPaused.value
        repository.setAutoSyncPaused(next)
        _isAutoSyncPaused.value = next
    }

    fun resumeSupabaseNow() {
        EgressMonitor.resetCircuitBreaker()
        if (_isAutoSyncPaused.value) {
            repository.setAutoSyncPaused(false)
            _isAutoSyncPaused.value = false
        }
    }

    fun resetEgressStats() {
        EgressMonitor.resetStats()
    }

    fun setCurrentTabIndex(index: Int) {
        _currentTabIndex.value = index
    }

    // Dynamic inbox list derived from the active user ID
    val inboxes: StateFlow<List<InboxEntity>> = activeUser
        .distinctUntilChangedBy { it?.id }
        .flatMapLatest { user ->
            if (user != null) repository.getInboxesForUser(user.id) else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Dynamic messages list derived from the selected active inbox
    val messages: StateFlow<List<MessageEntity>> = _activeInbox
        .distinctUntilChangedBy { it?.id }
        .flatMapLatest { inbox ->
            if (inbox != null) repository.getMessagesForInbox(inbox.id) else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val totalMessagesCount: StateFlow<Int> = combine(inboxes, repository.getAllMessagesFlow()) { userInboxes, allMsgs ->
        val inboxIds = userInboxes.map { it.id }.toSet()
        allMsgs.count { it.inboxId in inboxIds }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val allMessagesList: StateFlow<List<MessageEntity>> = repository.getAllMessagesFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val supportMessages: StateFlow<List<SupportMessageEntity>> = activeUser
        .distinctUntilChangedBy { it?.id }
        .flatMapLatest { user ->
            if (user != null) repository.getSupportMessagesForUser(user.id) else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allSupportMessagesForAdmin: StateFlow<List<SupportMessageEntity>> = repository.getAllSupportMessages()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _supabaseConfig = MutableStateFlow(repository.getSupabaseConfig())
    val supabaseConfig: StateFlow<SupabaseConfig> = _supabaseConfig.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _isAuthChecking = MutableStateFlow(true)
    val isAuthChecking: StateFlow<Boolean> = _isAuthChecking.asStateFlow()

    private val _isOnline = MutableStateFlow(com.example.core.utils.NetworkUtils.isNetworkAvailable(application))
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val prefs = application.getSharedPreferences("temp_mail_prefs", Context.MODE_PRIVATE)
    private val _isDarkMode = MutableStateFlow(prefs.getBoolean("dark_mode", true))
    val isDarkMode: StateFlow<Boolean> = _isDarkMode.asStateFlow()

    fun toggleDarkMode() {
        val next = !_isDarkMode.value
        prefs.edit().putBoolean("dark_mode", next).apply()
        _isDarkMode.value = next
    }

    // Paginated Admin Panel States
    private val _globalUsers = MutableStateFlow<List<UserEntity>>(emptyList())
    val globalUsers: StateFlow<List<UserEntity>> = _globalUsers.asStateFlow()

    private val _globalInboxes = MutableStateFlow<List<InboxEntity>>(emptyList())
    val globalInboxes: StateFlow<List<InboxEntity>> = _globalInboxes.asStateFlow()

    private val _globalMessages = MutableStateFlow<List<MessageEntity>>(emptyList())
    val globalMessages: StateFlow<List<MessageEntity>> = _globalMessages.asStateFlow()

    private val _hasMoreGlobalUsers = MutableStateFlow(false)
    val hasMoreGlobalUsers: StateFlow<Boolean> = _hasMoreGlobalUsers.asStateFlow()

    private val _hasMoreGlobalInboxes = MutableStateFlow(false)
    val hasMoreGlobalInboxes: StateFlow<Boolean> = _hasMoreGlobalInboxes.asStateFlow()

    private val _hasMoreGlobalMessages = MutableStateFlow(false)
    val hasMoreGlobalMessages: StateFlow<Boolean> = _hasMoreGlobalMessages.asStateFlow()

    private var usersPage = 0
    private var inboxesPage = 0
    private var messagesPage = 0
    private var lastUserSearchQuery = ""
    private var userSearchDebounceJob: Job? = null

    private var pollingJob: Job? = null
    private var currentPollDelayMs: Long = BASE_POLL_INTERVAL_MS
    private var handledNotificationInboxId: String? = null

    companion object {
        private const val BASE_POLL_INTERVAL_MS = 45_000L // 45s when actively viewing Messages tab
        private const val MAX_POLL_INTERVAL_MS = 180_000L // Backs off to 3 minutes when idle
        private const val ADMIN_PAGE_SIZE = 25
    }

    init {
        val connectivityManager = application.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        if (connectivityManager != null) {
            val request = android.net.NetworkRequest.Builder()
                .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            try {
                connectivityManager.registerNetworkCallback(request, object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: android.net.Network) {
                        _isOnline.value = true
                    }
                    override fun onLost(network: android.net.Network) {
                        _isOnline.value = false
                    }
                })
            } catch (e: Exception) {
                _isOnline.value = com.example.core.utils.NetworkUtils.isNetworkAvailable(application)
            }
        }

        viewModelScope.launch {
            repository.handleAutoLogin()
            _isAuthChecking.value = false
            inboxes.collectLatest { list ->
                if (_activeInbox.value == null && list.isNotEmpty()) {
                    _activeInbox.value = list.first()
                }
            }
        }

        // Fetch incremental metadata-only summaries once whenever selected inbox ID changes
        viewModelScope.launch {
            activeInbox
                .distinctUntilChangedBy { it?.id }
                .collectLatest { inbox ->
                    if (inbox != null && _isOnline.value && !_isAutoSyncPaused.value) {
                        repository.fetchMessagesForInbox(inbox.id)
                    }
                }
        }

        // Fetch user's inboxes once whenever active user ID changes (avoid eagerly fetching support tickets)
        viewModelScope.launch {
            activeUser
                .distinctUntilChangedBy { it?.id }
                .collectLatest { user ->
                    if (user != null && _isOnline.value && !_isAutoSyncPaused.value) {
                        repository.fetchInboxes(user.id)
                    }
                }
        }

        startAdaptiveForegroundPollingLoop()
    }

    fun handleNotificationIntent(inboxId: String) {
        if (handledNotificationInboxId == inboxId) return
        handledNotificationInboxId = inboxId
        viewModelScope.launch {
            for (i in 1..50) {
                val target = inboxes.value.find { it.id == inboxId }
                if (target != null) {
                    selectInbox(target)
                    setCurrentTabIndex(1)
                    break
                }
                delay(100)
            }
        }
    }

    // Selecting an inbox updates _activeInbox; its collector performs a single deduplicated sync
    fun selectInbox(inbox: InboxEntity) {
        currentPollDelayMs = BASE_POLL_INTERVAL_MS
        _activeInbox.value = inbox
    }

    fun openMessage(message: MessageEntity) {
        _selectedMessageDetail.value = message
        if (!message.htmlContent.isNullOrEmpty()) {
            _isLoadingMessageBody.value = false
            return
        }
        viewModelScope.launch {
            _isLoadingMessageBody.value = true
            val loaded = repository.fetchMessageBodyIfNeeded(message.id)
            if (_selectedMessageDetail.value?.id == message.id && loaded != null) {
                _selectedMessageDetail.value = loaded
            }
            _isLoadingMessageBody.value = false
        }
    }

    fun closeMessage() {
        _selectedMessageDetail.value = null
        _isLoadingMessageBody.value = false
    }

    fun generateNewEmail(
        customAddress: String? = null,
        onResult: (Result<InboxEntity>) -> Unit = {}
    ) {
        val user = activeUser.value ?: return
        viewModelScope.launch {
            _isRefreshing.value = true
            val result = repository.generateNewInbox(user.id, customAddress)
            result.onSuccess { newInbox ->
                _activeInbox.value = newInbox
            }
            _isRefreshing.value = false
            onResult(result)
        }
    }

    fun refreshInboxMessages(force: Boolean = true) {
        val user = activeUser.value
        val inbox = _activeInbox.value
        currentPollDelayMs = BASE_POLL_INTERVAL_MS
        viewModelScope.launch {
            _isRefreshing.value = true
            if (_isOnline.value) {
                val d1 = async {
                    if (user != null) repository.fetchInboxes(user.id, force = force)
                }
                val d2 = async {
                    if (inbox != null) repository.fetchMessagesForInbox(inbox.id, force = force)
                }
                d1.await()
                d2.await()
            }
            _isRefreshing.value = false
        }
    }

    fun updateUsername(newName: String) {
        val user = activeUser.value ?: return
        viewModelScope.launch {
            repository.updateUsername(user.id, newName)
        }
    }

    fun syncUserProfile(force: Boolean = false) {
        val user = activeUser.value ?: return
        viewModelScope.launch {
            repository.syncUserProfile(user.id, force = force)
        }
    }

    fun sendOtp(email: String, onResult: (Result<String?>) -> Unit) {
        viewModelScope.launch {
            onResult(repository.sendOtp(email))
        }
    }

    fun verifyOtp(email: String, code: String, onResult: (Result<UserEntity>) -> Unit) {
        viewModelScope.launch {
            onResult(repository.verifyOtp(email, code))
        }
    }

    fun verifyOtpForReset(email: String, code: String, onResult: (Result<Boolean>) -> Unit) {
        viewModelScope.launch {
            onResult(repository.verifyOtpForReset(email, code))
        }
    }

    fun registerUser(
        email: String,
        username: String,
        password: String,
        otpCode: String,
        onResult: (Result<UserEntity>) -> Unit
    ) {
        viewModelScope.launch {
            onResult(repository.registerUser(email, username, password, otpCode))
        }
    }

    fun loginWithPassword(
        identifier: String,
        password: String,
        onResult: (Result<UserEntity>) -> Unit
    ) {
        viewModelScope.launch {
            onResult(repository.loginWithPassword(identifier, password))
        }
    }

    fun loginWithGoogleIdToken(
        idToken: String,
        isRegisterOnly: Boolean,
        isLoginOnly: Boolean,
        onResult: (Result<UserEntity>) -> Unit
    ) {
        viewModelScope.launch {
            onResult(repository.loginWithGoogleIdToken(idToken, isRegisterOnly, isLoginOnly))
        }
    }

    fun loginWithClerk(
        clerkUser: com.clerk.user.User,
        onResult: (Result<UserEntity>) -> Unit
    ) {
        viewModelScope.launch {
            onResult(repository.loginWithClerk(clerkUser))
        }
    }

    var oauthIsRegister: Boolean = false
        private set

    fun setOAuthIsRegister(isRegister: Boolean) {
        oauthIsRegister = isRegister
    }

    private val _oauthResultFlow = MutableSharedFlow<Result<UserEntity>>()
    val oauthResultFlow = _oauthResultFlow.asSharedFlow()

    fun handleOAuthAccessToken(accessToken: String) {
        viewModelScope.launch {
            val result = repository.loginWithSupabaseAccessToken(
                accessToken = accessToken,
                isRegisterOnly = oauthIsRegister,
                isLoginOnly = !oauthIsRegister
            )
            _oauthResultFlow.emit(result)
        }
    }

    fun loginWithSupabaseAccessToken(
        accessToken: String,
        isRegisterOnly: Boolean,
        isLoginOnly: Boolean,
        onResult: (Result<UserEntity>) -> Unit
    ) {
        viewModelScope.launch {
            onResult(repository.loginWithSupabaseAccessToken(accessToken, isRegisterOnly, isLoginOnly))
        }
    }

    fun resetPassword(
        email: String,
        otpCode: String,
        newPassword: String,
        onResult: (Result<Boolean>) -> Unit
    ) {
        viewModelScope.launch {
            onResult(repository.resetPassword(email, otpCode, newPassword))
        }
    }

    fun logout() {
        viewModelScope.launch {
            repository.logout()
            _activeInbox.value = null
            _selectedMessageDetail.value = null
        }
    }

    fun saveSupabaseConfig(url: String, key: String, enabled: Boolean, googleClientId: String = "") {
        viewModelScope.launch {
            _isRefreshing.value = true
            repository.saveSupabaseConfig(url, key, enabled, googleClientId)
            _supabaseConfig.value = repository.getSupabaseConfig()
            _isRefreshing.value = false
        }
    }

    fun deleteInbox(inboxId: String) {
        viewModelScope.launch {
            repository.deleteInbox(inboxId)
            if (_activeInbox.value?.id == inboxId) {
                val remaining = inboxes.value.filter { it.id != inboxId }
                _activeInbox.value = remaining.firstOrNull()
            }
        }
    }

    /**
     * Adaptive low-egress polling:
     * - Only runs while app is in foreground AND user is actively viewing the Messages tab.
     * - Fetches metadata-only incremental summaries (created_at > last_seen).
     * - Backs off from 45s -> 90s -> 180s when no new emails arrive.
     * - Skips completely when auto-sync is paused or Supabase circuit breaker is open.
     */
    private fun startAdaptiveForegroundPollingLoop() {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            while (true) {
                delay(currentPollDelayMs)
                val active = _activeInbox.value
                val shouldPoll = _isAppInForeground.value &&
                    _currentTabIndex.value == 1 &&
                    _isOnline.value &&
                    !_isAutoSyncPaused.value &&
                    !EgressMonitor.isCircuitOpen() &&
                    active != null

                if (shouldPoll && active != null) {
                    val newCount = repository.fetchMessagesForInbox(active.id, force = false)
                    currentPollDelayMs = if (newCount > 0) {
                        BASE_POLL_INTERVAL_MS
                    } else {
                        (currentPollDelayMs * 2L).coerceAtMost(MAX_POLL_INTERVAL_MS)
                    }
                }
            }
        }
    }

    // --- Paginated Admin Operations (No full-table drains, debounced search) ---
    fun fetchGlobalUsers(append: Boolean = false) {
        viewModelScope.launch {
            val targetPage = if (append) usersPage + 1 else 0
            val page = repository.searchUsers(lastUserSearchQuery, page = targetPage)
            usersPage = targetPage
            _hasMoreGlobalUsers.value = page.size >= ADMIN_PAGE_SIZE
            _globalUsers.value = if (append) (_globalUsers.value + page).distinctBy { it.id } else page
        }
    }

    fun searchGlobalUsers(query: String) {
        lastUserSearchQuery = query
        userSearchDebounceJob?.cancel()
        userSearchDebounceJob = viewModelScope.launch {
            delay(500L) // Debounce keystrokes so typing does not fire 1 query per letter
            usersPage = 0
            val page = repository.searchUsers(query, page = 0)
            _hasMoreGlobalUsers.value = page.size >= ADMIN_PAGE_SIZE
            _globalUsers.value = page
        }
    }

    fun deleteUser(userId: String) {
        viewModelScope.launch {
            _globalUsers.value = _globalUsers.value.filter { it.id != userId }
        }
    }

    fun toggleAdminPrivilege(userId: String, makeAdmin: Boolean) {
        viewModelScope.launch {
            repository.updateAdminPrivilege(userId, makeAdmin)
            _globalUsers.value = _globalUsers.value.map {
                if (it.id == userId) it.copy(isAdmin = makeAdmin) else it
            }
        }
    }

    fun transferInbox(
        inboxId: String,
        targetUsername: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            val success = repository.transferInbox(inboxId, targetUsername)
            if (success) {
                if (_activeInbox.value?.id == inboxId) {
                    val remaining = inboxes.value.filter { it.id != inboxId }
                    _activeInbox.value = remaining.firstOrNull()
                }
                onSuccess()
            } else {
                onError("User '$targetUsername' not found or transfer failed.")
            }
        }
    }

    fun transferInboxByAddress(
        emailAddress: String,
        targetUsername: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            val success = repository.transferInboxByAddress(emailAddress, targetUsername)
            if (success) {
                val currentInboxes = inboxes.value
                val matchedInbox = currentInboxes.find { it.emailAddress == emailAddress }
                if (matchedInbox != null && _activeInbox.value?.id == matchedInbox.id) {
                    val remaining = currentInboxes.filter { it.id != matchedInbox.id }
                    _activeInbox.value = remaining.firstOrNull()
                }
                onSuccess()
            } else {
                onError("Mailbox '$emailAddress' or target user '$targetUsername' not found.")
            }
        }
    }

    fun fetchGlobalInboxes(append: Boolean = false) {
        viewModelScope.launch {
            val targetPage = if (append) inboxesPage + 1 else 0
            val page = repository.getAllInboxesGlobal(page = targetPage)
            inboxesPage = targetPage
            _hasMoreGlobalInboxes.value = page.size >= ADMIN_PAGE_SIZE
            _globalInboxes.value = if (append) (_globalInboxes.value + page).distinctBy { it.id } else page
        }
    }

    fun fetchGlobalMessages(append: Boolean = false) {
        viewModelScope.launch {
            val targetPage = if (append) messagesPage + 1 else 0
            val page = repository.getAllMessagesGlobal(page = targetPage)
            messagesPage = targetPage
            _hasMoreGlobalMessages.value = page.size >= ADMIN_PAGE_SIZE
            _globalMessages.value = if (append) (_globalMessages.value + page).distinctBy { it.id } else page
        }
    }

    fun deleteInboxGlobal(inboxId: String, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val success = repository.deleteInboxGlobal(inboxId)
            if (success) {
                _globalInboxes.value = _globalInboxes.value.filter { it.id != inboxId }
                _globalMessages.value = _globalMessages.value.filter { it.inboxId != inboxId }
            }
            onResult(success)
        }
    }

    fun deleteMessageGlobal(messageId: String, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val success = repository.deleteMessageGlobal(messageId)
            if (success) {
                _globalMessages.value = _globalMessages.value.filter { it.id != messageId }
            }
            onResult(success)
        }
    }

    // --- Support Messages Operations ---
    fun refreshSupportMessages(force: Boolean = false) {
        val user = activeUser.value ?: return
        viewModelScope.launch {
            if (_isOnline.value) {
                repository.fetchSupportMessages(user.id, force = force)
            }
        }
    }

    fun refreshAllSupportMessagesForAdmin(force: Boolean = false) {
        val user = activeUser.value
        if (user == null || !user.isAdmin) return
        viewModelScope.launch {
            if (_isOnline.value) {
                repository.fetchAllSupportMessages(force = force)
            }
        }
    }

    fun sendSupportMessage(messageText: String, onComplete: (Boolean) -> Unit) {
        val user = activeUser.value ?: return
        viewModelScope.launch {
            val success = repository.sendSupportMessage(user.id, user.username, messageText)
            onComplete(success)
        }
    }

    fun replySupportMessage(messageId: String, replyText: String, onComplete: (Boolean) -> Unit) {
        val user = activeUser.value
        if (user == null || !user.isAdmin) return
        viewModelScope.launch {
            val success = repository.replySupportMessage(messageId, replyText)
            onComplete(success)
        }
    }

    override fun onCleared() {
        super.onCleared()
        pollingJob?.cancel()
        userSearchDebounceJob?.cancel()
    }
}
