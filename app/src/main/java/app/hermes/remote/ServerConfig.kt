package app.hermes.remote

import android.content.Context

/**
 * Where the app reaches the Hermes dashboard. Priority:
 *  1. a runtime override saved in SharedPreferences (set from the settings dialog), or
 *  2. the per-build default baked in via BuildConfig.DEFAULT_HOST/PORT (sourced from
 *     this machine's local.properties, so the public repo ships only a placeholder).
 */
object ServerConfig {
    private const val PREFS = "server_config"
    private const val KEY_HOST = "host"
    private const val KEY_PORT = "port"

    fun load(context: Context): Pair<String, Int> {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val host = p.getString(KEY_HOST, null) ?: BuildConfig.DEFAULT_HOST
        val port = p.getInt(KEY_PORT, BuildConfig.DEFAULT_PORT)
        return host to port
    }

    fun save(context: Context, host: String, port: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HOST, host)
            .putInt(KEY_PORT, port)
            .apply()
    }

    fun baseUrl(host: String, port: Int): String = "http://$host:$port/"
}
