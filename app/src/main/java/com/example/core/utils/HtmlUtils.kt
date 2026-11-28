package com.example.core.utils

object HtmlUtils {
    /**
     * Unescapes HTML entities up to 2 passes to handle double-escaped strings from mail APIs.
     */
    fun ensureUnescapedHtml(content: String?): String {
        if (content.isNullOrBlank()) return ""
        var current: String = content
        for (i in 1..2) {
            val previous = current
            current = current
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&#39;", "'")
            if (current == previous) {
                break
            }
        }
        return current
    }

    private val DANGEROUS_BLOCK_TAGS = Regex(
        "<(script|iframe|object|embed|applet|form|base|link|meta|svg|math)\\b[^>]*>[\\s\\S]*?</\\1>",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val DANGEROUS_SELF_CLOSING_TAGS = Regex(
        "<(script|iframe|object|embed|applet|base|link|meta|input|button)\\b[^>]*/?>",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val INLINE_EVENT_HANDLERS = Regex(
        "\\s+on[a-zA-Z]+\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val DANGEROUS_URI_SCHEMES = Regex(
        "(href|src|action|formaction|xlink:href)\\s*=\\s*([\"']?)\\s*(?:javascript|vbscript|data|file)\\s*:[^\"'\\s>]*\\2",
        setOf(RegexOption.IGNORE_CASE)
    )

    /**
     * Sanitizes untrusted email HTML before displaying it in a sandboxed WebView or external browser.
     * Strips executable tags, inline event handlers, and javascript:/data:/file: URI schemes,
     * and wraps the output with a strict Content-Security-Policy meta header.
     */
    fun sanitizeEmailHtml(rawHtml: String?, allowRemoteImages: Boolean = false): String {
        val unescaped = ensureUnescapedHtml(rawHtml)
        if (unescaped.isBlank()) return ""

        var cleaned = unescaped
        cleaned = DANGEROUS_BLOCK_TAGS.replace(cleaned, "")
        cleaned = DANGEROUS_SELF_CLOSING_TAGS.replace(cleaned, "")
        cleaned = INLINE_EVENT_HANDLERS.replace(cleaned, "")
        cleaned = DANGEROUS_URI_SCHEMES.replace(cleaned, "$1=\"#\"")

        val imgPolicy = if (allowRemoteImages) "https: http:" else "'none'"
        val cspHeader =
            "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'none'; style-src 'unsafe-inline'; img-src $imgPolicy; font-src 'none'; connect-src 'none'; frame-src 'none'; object-src 'none';\">"

        return if (cleaned.contains("<head", ignoreCase = true)) {
            cleaned.replaceFirst(Regex("<head([^>]*)>", RegexOption.IGNORE_CASE), "<head$1>$cspHeader")
        } else {
            "<!DOCTYPE html><html><head><meta charset=\"UTF-8\">$cspHeader" +
                "<style>body{font-family:sans-serif;padding:12px;color:#111;word-wrap:break-word;}img{max-width:100%;height:auto;}</style>" +
                "</head><body>$cleaned</body></html>"
        }
    }

    /**
     * Sanitizes user input used in PostgREST filter queries (`eq.`, `ilike.`) to prevent
     * PostgREST filter-syntax manipulation via reserved delimiters.
     */
    fun sanitizePostgrestValue(raw: String): String {
        return raw.trim()
            .replace(",", "")
            .replace("(", "")
            .replace(")", "")
            .replace("*", "")
            .replace("%", "")
            .take(128)
    }
}
