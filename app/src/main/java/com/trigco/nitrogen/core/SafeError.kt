package com.trigco.nitrogen.core

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * User-facing error text: short English, stage-named, and never
 * carrying a hostname, domain, URL, IP or raw exception text.
 * Offline used to surface e.g. `Unable to resolve host
 * "apk.nitrogen.bond": No address associated with hostname`
 * straight on the Servers screen — infrastructure names are
 * not user information. Internal logs keep stage detail via
 * [sanitize] (names stripped, meaning kept).
 */
object SafeError {

    private val urlRegex = Regex("""https?://\S+""")
    private val hostRegex = Regex(
        """\b(?:[a-zA-Z0-9-]+\.)+(?:com|net|org|io|bond|xyz|tech|cv|cd|cc|me|info|site|online|top|app|dev|gg|tv|co|us|uk|de|nl|sg|bd)\b(?::\d+)?(?:/\S*)?"""
    )
    private val ipv4Regex = Regex("""\b\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?\b""")
    private val quotedHostRegex = Regex(""""[^"]*\.[a-zA-Z]{2,}"""")
    private val exceptionPrefix = Regex(
        """^(?:[a-z]+(?:\.[a-z]+)+)?[A-Z][A-Za-z]*Exception:\s*"""
    )

    /** Strip hosts/URLs/IPs from any text bound for UI or logs. */
    fun sanitize(text: String?): String {
        if (text.isNullOrBlank()) return ""
        var out = text
            .replace(urlRegex, "server")
            .replace(quotedHostRegex, "server")
            .replace(hostRegex, "server")
            .replace(exceptionPrefix, "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        // "Unable to resolve host server: No address associated
        // with hostname" -> plain offline sentence.
        val lower = out.lowercase()
        out = when {
            "unable to resolve host" in lower ||
                "no address associated" in lower ||
                "name or service not known" in lower ->
                "No internet connection."
            "failed to connect" in lower ||
                "connection refused" in lower ->
                "Could not reach the server."
            "timed out" in lower || "timeout" in lower ->
                "Connection timed out."
            "network is unreachable" in lower ->
                "No internet connection."
            else -> out
        }
        return out
    }

    /** Short user message for a failure; never raw e.message. */
    fun userMessage(e: Throwable?, fallback: String): String {
        val msg = e?.message.orEmpty()
        val lower = msg.lowercase()
        return when {
            e is UnknownHostException ||
                "unable to resolve host" in lower ||
                "no address associated" in lower ||
                "network is unreachable" in lower ->
                "No internet connection. Check your network and retry."
            e is SocketTimeoutException ||
                "timed out" in lower ->
                "Connection timed out. Retry."
            e is ConnectException ||
                "connection refused" in lower ||
                "failed to connect" in lower ->
                "Could not reach the server. Retry."
            e is SSLException ->
                "Secure connection failed. Retry."
            e is IOException ->
                "Network error. Check your connection and retry."
            msg.isBlank() -> fallback
            else -> {
                val clean = sanitize(msg)
                // Only pass through short, already-human text
                // (our own validation messages); anything that
                // still looks like a raw exception becomes the
                // fallback.
                if (clean.length in 4..140 &&
                    !clean.contains("Exception") &&
                    !clean.contains("server:") &&
                    clean.first().isUpperCase()
                ) clean else fallback
            }
        }
    }
}
