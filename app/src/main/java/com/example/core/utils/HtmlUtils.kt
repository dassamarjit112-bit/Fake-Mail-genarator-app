package com.example.core.utils

import androidx.core.text.HtmlCompat

object HtmlUtils {
    /**
     * Unescapes HTML content up to 3 times to handle double/triple escaped strings from APIs.
     * Keeps actual HTML tags like <h2>, <p>, <a> intact for final rendering.
     */
    fun ensureUnescapedHtml(content: String?): String {
        if (content.isNullOrBlank()) return ""
        var current: String = content
        for (i in 1..4) {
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
}
