package app.hermes.remote

import android.net.Uri
import android.view.View
import android.widget.Button
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real-on-device smoke test: launches the app and proves the WebView actually
 * navigates to the Hermes dashboard served on the Mac mini over Tailscale.
 *
 * Environment requirements (all true on Todd's Pixel):
 *  - the Pixel is on the tailnet (wireguard up),
 *  - an `ai.hermes.serve` (Hermes dashboard) instance is running and bound to the
 *    configured server address.
 *
 * It is intentionally tolerant of auth state: whether the session cookie is
 * still valid (dashboard) or has expired (login page), a successful load has
 * the same URL host and a non-blank title. We assert on those, not on content,
 * so the test never depends on the 30-day login cookie.
 */
@RunWith(AndroidJUnit4::class)
class DashboardSmokeTest {

    @get:Rule
    val scenario = ActivityScenarioRule(MainActivity::class.java)

    /** Runs `block` on the UI thread via ActivityScenario (test runs on the instrumentation thread). */
    private fun <T> onActivity(block: (MainActivity) -> T): T {
        var out: T? = null
        scenario.scenario.onActivity { act -> out = block(act) }
        @Suppress("UNCHECKED_CAST")
        return out as T
    }

    private fun await(timeoutMs: Long = 60_000, message: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return
            Thread.sleep(400)
        }
        fail(message)
    }

    /** The activity is up and exposes an enabled WebView (accessed on the UI thread — WebView enforces this). */
    @Test fun activityExposesEnabledWebView() {
        val jsEnabled = onActivity { it.web.settings.javaScriptEnabled }
        assertTrue("WebView JS is not enabled", jsEnabled)
    }

    /** The WebView navigates to the dashboard host and a real page loads (not blank/error). */
    @Test fun appLoadsPageServedByHermesHost() {
        await(message = "WebView never navigated to " + UrlRouter.baseUrl()) {
            onActivity { it.web.url ?: "" }.startsWith(UrlRouter.baseUrl())
        }

        // A successful load — login page or dashboard — has a non-blank title.
        await(message = "loaded page has blank/no title (likely an error page)") {
            onActivity { it.web.title ?: "" }.isNotBlank()
        }
    }

    /** The ntfy tap payload (Click:) must resolve to the in-app host — taps open the app, not Chrome. */
    @Test fun ntfyClickTargetStaysInApp() {
        val click = Uri.parse(UrlRouter.baseUrl())
        assertTrue(UrlRouter.isInternal(click))
        assertEquals(click.toString(), UrlRouter.resolve(click))
    }

    /**
     * The new resilience state machine must not regress the happy path: when the
     * server is reachable the shell transitions LOADING → ONLINE and drops the
     * full-screen status panel so the dashboard is not covered.
     */
    @Test fun reachesOnlineAndHidesStatusPanelWhenServerReachable() {
        await(message = "shell never reached ONLINE with the server reachable") {
            onActivity { it.state == MainActivity.ShellState.ONLINE }
        }
        onActivity {
            assertEquals(View.GONE, it.offlinePanel.visibility)
        }
    }

    /**
     * The special-keys bar starts hidden behind its "keyboard" toggle; tapping the
     * toggle reveals it and the bar's Hide button hides it again.
     */
    @Test fun specialKeysBarTogglesOnAndOff() {
        onActivity {
            assertEquals("keybar should start hidden", View.GONE, it.keyBar.visibility)
            assertEquals("toggle should start visible", View.VISIBLE, it.keyboardToggle.visibility)

            it.keyboardToggle.performClick()
            assertEquals("toggle should reveal the bar", View.VISIBLE, it.keyBar.visibility)
            assertEquals("toggle hides while bar is open", View.GONE, it.keyboardToggle.visibility)

            it.keyBar.findViewById<Button>(R.id.key_hide).performClick()
            assertEquals("Hide should collapse the bar", View.GONE, it.keyBar.visibility)
            assertEquals("toggle returns after hide", View.VISIBLE, it.keyboardToggle.visibility)
        }
    }
}
