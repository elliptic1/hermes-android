package app.hermes.remote

import android.net.Uri

/**
 * Pure URL-routing rules for the shell, kept static and dependency-free so the
 * instrumented tests can pin the behaviour that matters:
 *  - dashboard URLs stay inside the WebView,
 *  - anything else is handed to an external browser,
 *  - a tapped deep link opens the app's own host, anything else falls back to the
 *    configured server.
 *
 * The server host/port default to the per-build values (BuildConfig.DEFAULT_HOST/
 * PORT, sourced from local.properties and thus a placeholder in the public repo)
 * and can be overridden at runtime via ServerConfig. Routing calls always take
 * the active host/port so the settings change takes effect immediately.
 */
object UrlRouter {
    val HOST: String = BuildConfig.DEFAULT_HOST
    val PORT: Int = BuildConfig.DEFAULT_PORT

    /**
     * True if the URL belongs to the dashboard and should stay in the WebView.
     * Both the host AND port must match — the same IP on another port (e.g. Plane
     * on :8080) is NOT the dashboard and must go to an external browser.
     */
    fun isInternal(uri: Uri?, host: String = HOST, port: Int = PORT): Boolean =
        uri?.host == host && (uri.port == -1 || uri.port == port)

    /** The URL the WebView should load, given whatever intent data arrived on launch. */
    fun resolve(deepLink: Uri?, host: String = HOST, port: Int = PORT): String =
        deepLink?.takeIf { it.host == host }?.toString() ?: baseUrl(host, port)

    fun baseUrl(host: String = HOST, port: Int = PORT): String = "http://$host:$port/"
}
