package app.hermes.remote

import android.net.NetworkCapabilities
import android.webkit.WebViewClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for the pure connectivity predicate. (Only the null case is assertable —
 *  NetworkCapabilities has no public constructor.) */
class ConnectivityTest {

    @Test
    fun nullCapabilitiesMeansNoInternet() {
        assertFalse(Connectivity.hasInternet(null))
    }
}

/** Unit tests for WebView-error → friendly-copy mapping. */
class ErrorCopyTest {

    @Test
    fun hostLookupExplainsTailscale() {
        val copy = ErrorCopy.friendly(WebViewClient.ERROR_HOST_LOOKUP, "fallback")
        assertTrue(copy.contains(UrlRouter.HOST))
        assertTrue(copy.contains("Tailscale")) // tells the user what to fix
    }

    @Test
    fun connectErrorNamesTheServer() {
        val copy = ErrorCopy.friendly(WebViewClient.ERROR_CONNECT, "fallback")
        assertTrue(copy.contains(UrlRouter.baseUrl()))
    }

    @Test
    fun unhandledRealCodeWithBlankFallbackMentionsRetry() {
        // ERROR_UNKNOWN is a genuine code we don't special-case → generic path.
        val copy = ErrorCopy.friendly(WebViewClient.ERROR_UNKNOWN, "")
        assertTrue(copy.contains("Retry"))
        assertTrue(copy.contains("error"))
    }

    @Test
    fun unknownCodeFallsBackToProvidedText() {
        assertEquals("fallback", ErrorCopy.friendly(99999, "fallback"))
    }

    @Test
    fun unknownWithBlankFallbackGivesGenericThatIncludesCode() {
        val copy = ErrorCopy.friendly(99999, "")
        assertTrue(copy.contains("99999"))
        assertTrue(copy.contains("Retry"))
    }
}
