package app.hermes.remote

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pins the URL-routing behaviour the shell depends on. These run on the device
 * (instrumented) so they exercise the real android.net.Uri parsing on the phone.
 * They intentionally assert against the ROUTING CONTRACT (host + port must match)
 * and never hardcode this repo's real server, so they pass on any configured build.
 */
@RunWith(AndroidJUnit4::class)
class UrlRouterTest {

    @Test fun dashboardPathsAreInternal() {
        val base = UrlRouter.baseUrl()
        assertTrue(UrlRouter.isInternal(Uri.parse(base)))
        assertTrue(UrlRouter.isInternal(Uri.parse(base + "sessions")))
        assertTrue(UrlRouter.isInternal(Uri.parse(base + "session/sess_abc")))
        assertTrue(UrlRouter.isInternal(Uri.parse(base + "settings")))
    }

    @Test fun anythingElseIsExternal() {
        assertFalse(UrlRouter.isInternal(Uri.parse("https://ntfy.example/Hermes")))
        assertFalse(UrlRouter.isInternal(Uri.parse("https://login.tailscale.com/admin")))
        assertFalse(UrlRouter.isInternal(Uri.parse("intent://not.a.browser")))
        assertFalse(UrlRouter.isInternal(Uri.parse("mailto:user@example.com")))
        assertFalse(UrlRouter.isInternal(null))
        // Same host on the wrong port is NOT the dashboard.
        val wrongPort = "http://${UrlRouter.HOST}:${UrlRouter.PORT + 100}/"
        assertFalse(UrlRouter.isInternal(Uri.parse(wrongPort)))
    }

    @Test fun routingHonoursExplicitHostAndPort() {
        // The routing contract must hold for ANY configured server, so we exercise a
        // placeholder host/port (never this repo's real address).
        val host = "10.0.0.5"
        val port = 9000
        assertTrue(UrlRouter.isInternal(Uri.parse("http://10.0.0.5:9000/"), host, port))
        assertFalse(UrlRouter.isInternal(Uri.parse("http://10.0.0.5:8080/"), host, port))
        assertFalse(UrlRouter.isInternal(Uri.parse("http://other:9000/"), host, port))
        assertEquals("http://10.0.0.5:9000/", UrlRouter.resolve(null, host, port))
    }

    @Test fun freshLaunchFallsBackToConfiguredBaseUrl() {
        assertEquals(UrlRouter.baseUrl(), UrlRouter.resolve(null))
    }

    @Test fun deepLinkToOwnConfiguredHostIsKeptInApp() {
        val click = Uri.parse(UrlRouter.baseUrl())
        assertTrue(UrlRouter.isInternal(click))
        assertEquals(click.toString(), UrlRouter.resolve(click))
    }

    @Test fun deepLinkWithPathAndQuerySurvives() {
        val link = Uri.parse(UrlRouter.baseUrl() + "session/sess_abc?q=1")
        assertEquals(link.toString(), UrlRouter.resolve(link))
    }

    @Test fun deepLinkToForeignHostFallsBack() {
        assertEquals(UrlRouter.baseUrl(), UrlRouter.resolve(Uri.parse("https://ntfy.example/Hermes")))
    }

    @Test fun baseUrlIsWellFormedForWebView() {
        val b = UrlRouter.baseUrl()
        assertTrue("base URL must be http", b.startsWith("http://"))
        assertTrue("base URL must end with /", b.endsWith("/"))
        assertTrue(UrlRouter.PORT > 0)
        assertTrue(UrlRouter.HOST.isNotBlank())
    }
}
