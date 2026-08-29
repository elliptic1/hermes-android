package app.hermes.remote

import android.net.NetworkCapabilities

/**
 * Tiny, pure connectivity predicate so the "is there a network at all?" decision
 * is trivially testable (and kept separate from the Activity's plumbing).
 */
object Connectivity {
    /** True only when a live network with internet capability exists. */
    fun hasInternet(caps: NetworkCapabilities?): Boolean =
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}
