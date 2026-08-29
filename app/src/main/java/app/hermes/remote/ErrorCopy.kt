package app.hermes.remote

import android.webkit.WebViewClient

/**
 * Turns raw WebView failure codes into plain-language explanations a non-expert
 * can act on ("your Mac is asleep", "Tailscale is off", …). Pure and constant-free
 * from Android's perspective except for the error code mapping, so it's unit-testable.
 */
object ErrorCopy {

    /**
     * Friendly copy for a main-frame load failure. `fallback` is the platform's own
     * description — used for codes we don't special-case (or if it was also blank).
     */
    fun friendly(errorCode: Int, fallback: String): String = when (errorCode) {
        WebViewClient.ERROR_HOST_LOOKUP ->
            "The Mac\u2019s address (${UrlRouter.HOST}) wasn\u2019t found on your network \u2014 " +
                "Tailscale may have disconnected. Check your connections, then Retry."

        WebViewClient.ERROR_CONNECT ->
            "Couldn\u2019t connect to Hermes at ${UrlRouter.baseUrl()}. " +
                "The Mac may be asleep, offline, or not on your Tailscale network."

        WebViewClient.ERROR_TIMEOUT ->
            "The connection to Hermes timed out before it answered. " +
                "Your phone has a connection, so the Mac is probably busy or slow right now \u2014 Retry in a moment."

        WebViewClient.ERROR_AUTHENTICATION ->
            "Authentication failed reaching Hermes. Check that your session is still valid, then Retry."

        WebViewClient.ERROR_FAILED_SSL_HANDSHAKE ->
            "The secure link to Hermes couldn\u2019t be established. Retry, and check the Mac if it persists."

        else -> fallback.ifBlank { "Something went wrong reaching Hermes (error $errorCode). Try Retry." }
    }
}
