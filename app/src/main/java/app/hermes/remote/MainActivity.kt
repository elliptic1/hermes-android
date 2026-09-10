package app.hermes.remote

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.Gravity
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

/**
 * Thin shell around the Hermes dashboard served by `hermes serve` on the Mac mini.
 * Reachable only over Tailscale. The app runtime is dependency-free (platform
 * only); only the androidTest artifacts bring in androidx.test.
 *
 * Network resilience: instead of a silent black screen when the server is
 * unreachable, the shell surfaces a LOADING / ONLINE / OFFLINE state with a
 * spinner while connecting, plain-language copy explaining the failure, a Retry
 * button, and automatic reconnection when connectivity comes back.
 */
class MainActivity : Activity() {

    // internal (not private) so the instrumented tests can inspect it.
    internal lateinit var web: WebView

    // Status UI, exposed internally so tests can assert on the offline screen.
    internal val offlinePanel: View get() = findViewById(R.id.offline_panel)
    internal val statusTitle: TextView get() = findViewById(R.id.status_title)
    internal val statusDetail: TextView get() = findViewById(R.id.status_detail)
    internal val statusSpinner: ProgressBar get() = findViewById(R.id.status_spinner)
    internal val retryButton: Button get() = findViewById(R.id.retry_button)

    // Special-keys UI (Tab/arrows/Esc), exposed for tests.
    internal val keyBar: View get() = findViewById(R.id.keybar)
    internal val keyboardToggle: Button get() = findViewById(R.id.keyboard_toggle)

    internal enum class ShellState { LOADING, ONLINE, OFFLINE }
    internal var state: ShellState = ShellState.LOADING
        private set

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var targetUrl: String = UrlRouter.baseUrl()
    private var loading = false
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private val handler = Handler(Looper.getMainLooper())

    // Active server address (runtime override from settings, else BuildConfig default).
    private var serverHost: String = UrlRouter.HOST
    private var serverPort: Int = UrlRouter.PORT

    // Share-to-conversation state: an image handed in via another app's share sheet
    // (pendingShare) and an in-flight send once uploaded (pendingSend).
    private data class PendingShare(val uri: Uri, val caption: String)
    private data class PendingSend(val path: String, val caption: String)
    private var pendingShare: PendingShare? = null
    private var pendingSend: PendingSend? = null

    /** If a main-frame load takes longer than this, assume the server isn't answering. */
    private val watchdog = Runnable {
        if (loading) {
            showOffline(
                title = "Connection timed out",
                detail = "Hermes didn\u2019t answer within ${WATCHDOG_MS / 1000} seconds. " +
                    "Your phone has a connection, so the Mac may be asleep or not on your " +
                    "Tailscale network. Retry when it\u2019s back."
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (host, port) = ServerConfig.load(this)
        serverHost = host
        serverPort = port
        targetUrl = UrlRouter.resolve(intent?.data, host, port)
        buildUi()
        registerNetworkCallback()
        loadDashboard()
        handleSendIntent(intent)
    }

    private fun buildUi() {
        web = WebView(this)
        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF041C1C.toInt()) // match the dashboard's dark bg
        }
        root.addView(
            web,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        // The status panel inflates on top of the WebView, so it always wins the
        // z-order and fully covers the (possibly blank) page.
        layoutInflater.inflate(R.layout.offline_panel, root, true)
        // setContentView must precede any findViewById (incl. the panel view
        // getters below), otherwise the activity has no content view to search.
        setContentView(root)
        retryButton.setOnClickListener { loadDashboard() }

        // Collapsible special-keys bar for the embedded terminal (Tab / arrows /
        // Esc / Enter), revealed via the keyboard toggle in the corner.
        buildKeyBar(root)

        // Settings gear to re-point the app at a different Hermes server.
        buildSettingsButton(root)

        // Edge-to-edge: inset both children (WebView + status panel) below the
        // system bars. A WebView ignores its own view padding for its web
        // viewport, so we pad the container, not the WebView.
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        WebView.setWebContentsDebuggingEnabled(true)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true

            // Readability: the dashboard's base font renders small on this panel,
            // so scale it up a notch and let pinching zoom further.
            textZoom = 115
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
        }

        // Keep dashboard navigation in-app; hand anything else to the browser.
        // The WebView client also translates load failures into the offline screen.
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                if (UrlRouter.isInternal(req.url, serverHost, serverPort)) return false
                startActivity(Intent(Intent.ACTION_VIEW, req.url))
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (url != null && UrlRouter.isInternal(Uri.parse(url), serverHost, serverPort)) {
                    beginLoad()
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url != null && UrlRouter.isInternal(Uri.parse(url), serverHost, serverPort)) {
                    injectTouchScrollFix()
                    schedulePendingSend()
                }
                if (loading) {
                    endLoad()
                    setState(ShellState.ONLINE)
                    maybeOpenCompose()
                }
            }

            override fun onReceivedError(
                v: WebView, req: WebResourceRequest, err: WebResourceError
            ) {
                // Only the main frame matters — subresource failures (images, etc.)
                // are cosmetic and must not blow away a working page.
                if (req.isForMainFrame) {
                    endLoad()
                    showOffline(
                        title = "Can\u2019t reach Hermes",
                        detail = ErrorCopy.friendly(
                            err.errorCode,
                            err.description?.toString() ?: ""
                        )
                    )
                }
            }

            override fun onReceivedHttpError(
                v: WebView, req: WebResourceRequest, res: WebResourceResponse
            ) {
                if (req.isForMainFrame) {
                    endLoad()
                    showOffline(
                        title = "Hermes server error",
                        detail = "The server answered but with an error (HTTP ${res.statusCode}). " +
                            "It\u2019s reachable but unhealthy \u2014 Retry in a moment, and check the " +
                            "Mac if it keeps happening."
                    )
                }
            }
        }

        // Lets the dashboard's file-upload control work.
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                v: WebView?,
                cb: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = cb
                return try {
                    startActivityForResult(params!!.createIntent(), FILE_REQ)
                    true
                } catch (e: Exception) {
                    filePathCallback = null
                    false
                }
            }
        }
    }

    /** singleTask: an ntfy tap while already running arrives here, not in onCreate. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.takeIf { UrlRouter.isInternal(it, serverHost, serverPort) }?.let { deep ->
            targetUrl = deep.toString()
            loadDashboard()
        }
        handleSendIntent(intent)
    }

    /** (Re)attempt to reach the dashboard, routing through the status UI. */
    private fun loadDashboard() {
        setState(ShellState.LOADING)
        beginLoad()

        // If there is genuinely no network, don't even load the WebView — it would
        // just sit on a blank page. Show the explanation and wait for a connection
        // (the network callback auto-retries) or a manual Retry.
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (!Connectivity.hasInternet(cm.getNetworkCapabilities(cm.activeNetwork))) {
            showOffline(
                title = "No network connection",
                detail = "Hermes runs on your Mac, which you reach over Tailscale, so this app " +
                    "needs an internet connection. Turn on Wi-Fi or mobile data \u2014 it\u2019ll " +
                    "reconnect automatically \u2014 or tap Retry."
            )
            return
        }

        web.loadUrl(targetUrl)
    }

    /** Register a default-network callback so we can auto-reconnect when connectivity returns. */
    private fun registerNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // Delivered off the main thread; hop back before touching views.
                // Only auto-retry when we're stuck offline (guards against the
                // immediate onAvailable-for-current-network at registration racing
                // the initial load in onCreate, and against re-loading a page that
                // is already up).
                runOnUiThread {
                    if (state == ShellState.OFFLINE) loadDashboard()
                }
            }
        }
        netCallback = cb
        cm.registerDefaultNetworkCallback(cb)
    }

    private fun beginLoad() {
        loading = true
        handler.removeCallbacks(watchdog)
        handler.postDelayed(watchdog, WATCHDOG_MS)
    }

    private fun endLoad() {
        loading = false
        handler.removeCallbacks(watchdog)
    }

    /** Builds the collapsible special-keys bar + the keyboard toggle that reveals it. */
    private fun buildKeyBar(root: FrameLayout) {
        val bar = layoutInflater.inflate(R.layout.keybar, root, false) as View
        root.addView(
            bar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )

        // Small "keyboard" toggle anchored in the corner; reveals/hides the bar.
        val toggle = Button(this).apply {
            id = R.id.keyboard_toggle
            text = getString(R.string.keyboard_toggle)
            contentDescription = getString(R.string.keys_hint)
            textSize = 20f
            setBackgroundColor(0xFF1B3A3A.toInt())
            setTextColor(0xFFE8F3F3.toInt())
        }
        root.addView(
            toggle,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply { setMargins(0, 0, dp(16), dp(16)) }
        )
        toggle.setOnClickListener { toggleKeyBar() }
        findViewById<Button>(R.id.key_hide).setOnClickListener { toggleKeyBar() }

        val wiring = mapOf(
            R.id.key_esc to "Escape",
            R.id.key_tab to "Tab",
            R.id.key_enter to "Enter",
            R.id.key_up to "ArrowUp",
            R.id.key_down to "ArrowDown",
            R.id.key_left to "ArrowLeft",
            R.id.key_right to "ArrowRight"
        )
        for ((buttonId, key) in wiring) {
            findViewById<Button>(buttonId).setOnClickListener { sendSpecialKey(key) }
        }
    }

    private fun toggleKeyBar() {
        val show = keyBar.visibility != View.VISIBLE
        keyBar.visibility = if (show) View.VISIBLE else View.GONE
        keyboardToggle.visibility = if (show) View.GONE else View.VISIBLE
    }

    /** Small gear in the opposite corner that opens the server-address settings dialog. */
    private fun buildSettingsButton(root: FrameLayout) {
        val gear = Button(this).apply {
            id = R.id.settings_toggle
            text = "\u2699"
            contentDescription = "Hermes server settings"
            textSize = 20f
            setBackgroundColor(0xFF1B3A3A.toInt())
            setTextColor(0xFFE8F3F3.toInt())
        }
        root.addView(
            gear,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            ).apply { setMargins(dp(16), 0, 0, dp(16)) }
        )
        gear.setOnClickListener { showServerSettings() }
    }

    /** Persist a new server host/port and reconnect. Exposed for tests. */
    internal fun applyServerConfig(host: String, port: Int) {
        if (host.isBlank()) return
        serverHost = host.trim()
        serverPort = port
        ServerConfig.save(this, serverHost, serverPort)
        targetUrl = UrlRouter.baseUrl(serverHost, serverPort)
        loadDashboard()
    }

    private fun showServerSettings() {
        val hostInput = EditText(this).apply {
            setText(serverHost)
            hint = "Host or IP, e.g. 192.168.1.50"
        }
        val portInput = EditText(this).apply {
            setText(serverPort.toString())
            hint = "Port"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(20), dp(28), 0)
            addView(
                hostInput,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            addView(
                portInput,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        AlertDialog.Builder(this)
            .setTitle("Hermes server")
            .setMessage("Address of the machine running Hermes. Reachable only over " +
                "your network/tunnel (http).")
            .setView(col)
            .setPositiveButton("Save") { _, _ ->
                val port = portInput.text.toString().trim().toIntOrNull() ?: 9119
                applyServerConfig(hostInput.text.toString(), port)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // ── Share image → conversation ──────────────────────────────────────────

    /** Called when the activity is launched by another app's share sheet (ACTION_SEND). */
    private fun handleSendIntent(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        val type = intent.type ?: ""
        if (!type.startsWith("image/")) return
        val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (uri == null) return
        pendingShare = PendingShare(uri, intent.getStringExtra(Intent.EXTRA_TEXT) ?: "")
        maybeOpenCompose()
    }

    /** Show the compose dialog once the dashboard is reachable (its page carries the auth token). */
    private fun maybeOpenCompose() {
        val share = pendingShare ?: return
        if (state != ShellState.ONLINE) return
        showComposeDialog(share)
    }

    /** Read the dashboard's injected auth token + base path so native calls authenticate like the page. */
    private fun readPageAuth(cb: (token: String, basePath: String) -> Unit) {
        web.evaluateJavascript(
            "JSON.stringify({token:(window.__HERMES_SESSION_TOKEN__||''),base:(window.__HERMES_BASE_PATH__||'')})"
        ) { raw ->
            var token = ""; var base = ""
            try {
                val o = org.json.JSONObject(raw ?: "{}")
                token = o.optString("token"); base = o.optString("base")
            } catch (_: Exception) {
            }
            cb(token, base)
        }
    }

    private fun showComposeDialog(share: PendingShare) {
        // The dialog needs the page auth + a live conversation list; read the token from
        // the loaded page and fetch sessions in the background.
        readPageAuth { token, basePath ->
            val base = "http://$serverHost:$serverPort" + (basePath ?: "")
            val cookie = CookieManager.getInstance().getCookie("http://$serverHost:$serverPort/")

            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(28), dp(20), dp(28), 0)
            }
            content.addView(
                ImageView(this).apply {
                    setImageURI(share.uri)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    adjustViewBounds = true
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(180)
                )
            )

            val sessions = ArrayList<ShareComposer.Session>()
            val titles = ArrayList<String>()
            val spinner = Spinner(this).apply {
                adapter = ArrayAdapter(
                    this@MainActivity,
                    android.R.layout.simple_spinner_dropdown_item,
                    titles
                )
            }
            content.addView(
                spinner,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )

            val caption = EditText(this).apply {
                hint = "Add text (optional)"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
            content.addView(
                caption,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )

            val dlg = AlertDialog.Builder(this)
                .setTitle("Send image to conversation")
                .setView(content)
                .setPositiveButton("Send", null)
                .setNegativeButton("Cancel", null)
                .show()
            // Rebinding the positive button keeps the dialog open until a conversation is chosen.
            dlg.setOnShowListener {
                dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                    val sel = sessions.getOrNull(spinner.selectedItemPosition)
                    if (sel == null) {
                        dlg.setMessage("Choose a conversation to send to.")
                    } else {
                        dlg.dismiss()
                        pendingShare = null
                        sendImage(sel.id, share.uri, caption.text.toString(), base, token, cookie)
                    }
                }
            }

            Thread {
                val list = try {
                    ShareComposer.fetchSessions(base, token, cookie)
                } catch (_: Exception) {
                    emptyList()
                }
                runOnUiThread {
                    if (list.isNotEmpty()) {
                        sessions.addAll(list)
                        titles.addAll(list.map { it.title })
                        (spinner.adapter as ArrayAdapter<*>).notifyDataSetChanged()
                    } else {
                        dlg.setMessage("Couldn't load conversations — is the dashboard reachable?")
                    }
                }
            }.start()
        }
    }

    /** Upload the image, then open the chosen conversation and feed `/image <path> <text>` to the terminal. */
    private fun sendImage(
        sessionId: String,
        uri: Uri,
        caption: String,
        base: String,
        token: String,
        cookie: String?,
    ) {
        Thread {
            try {
                val path = ShareComposer.uploadImage(base, token, cookie, uri, this)
                runOnUiThread {
                    targetUrl = base.trimEnd('/') + "/chat?resume=" + Uri.encode(sessionId)
                    pendingSend = PendingSend(path, caption)
                    web.loadUrl(targetUrl)
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Couldn't send image: ${e.message ?: "unknown error"}") }
            }
        }.start()
    }

    /** Once we land in the conversation, wait for the terminal to mount, then type the message. */
    private fun schedulePendingSend() {
        if (pendingSend == null) return
        handler.post(object : Runnable {
            var tries = 0
            override fun run() {
                if (pendingSend == null) return
                web.evaluateJavascript("!!document.querySelector('.xterm-helper-textarea')") { has ->
                    if (has == "true" || has == "1") {
                        injectPendingSend()
                    } else if (tries++ < 40) {
                        handler.postDelayed(this, 400)
                    } else {
                        pendingSend = null
                        toast("Terminal isn't ready — resume the conversation and share again.")
                    }
                }
            }
        })
    }

    private fun injectPendingSend() {
        val ps = pendingSend ?: return
        pendingSend = null
        val text = "/image " + ps.path + (if (ps.caption.isNotBlank()) " " + ps.caption else "")
        injectTerminalText(text)
        sendSpecialKey("Enter")
    }

    /** Insert text into the focused xterm textarea (fires its input handler → PTY). */
    private fun injectTerminalText(text: String) {
        val esc = org.json.JSONObject.quote(text)
        val js = """
            (function(){
              var ta = document.querySelector('.xterm-helper-textarea') || document.activeElement;
              if (!ta) return;
              try { ta.focus(); document.execCommand('insertText', false, $esc); } catch(e) {}
            })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    /**
     * Ensures the terminal's scrollback scrolls with a finger. The Hermes "chat" is
     * an xterm.js terminal, whose scroll container (`.xterm-viewport`) must accept
     * native touch panning on a mobile WebView — by default xterm can capture the
     * touch and leave the page unscrollable. This injects a one-shot stylesheet that
     * forces that container into native vertical pan-y scrolling. Idempotent (checks
     * for its own marker), and injected per page load so it covers SPA navigation to
     * /chat as well as direct deep links.
     */
    private fun injectTouchScrollFix() {
        val js = """
            (function(){
              if (document.getElementById('__hermes_scroll_fix')) return;
              var s = document.createElement('style');
              s.id = '__hermes_scroll_fix';
              s.textContent = [
                '.xterm-viewport{overflow-y:scroll!important;-webkit-overflow-scrolling:touch!important;touch-action:pan-y!important;overscroll-behavior:contain!important}',
                '.xterm{-webkit-overflow-scrolling:touch!important}',
                'html,body{-webkit-overflow-scrolling:touch!important}'
              ].join('\n');
              (document.head || document.documentElement).appendChild(s);
            })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    /**
     * Injects a physical-key press into the embedded page. If focus is already in an
     * editable field (e.g. the dashboard chat input) it dispatches there; otherwise it
     * focuses the xterm hidden textarea (the terminal) and dispatches on it. xterm.js
     * converts the synthetic keydown into the terminal escape sequence and sends it over
     * its PTY socket — the same path a hardware key would take.
     */
    private fun sendSpecialKey(key: String) {
        val js = """
            (function(){
              var ae = document.activeElement;
              var editable = ae && (ae.tagName === 'TEXTAREA' || ae.tagName === 'INPUT' || ae.isContentEditable);
              var el = editable ? ae : (document.querySelector('.xterm-helper-textarea') || ae || document.body);
              if (el && el.focus) { try { el.focus(); } catch (e) {} }
              var opts = { key: '$key', code: '$key', bubbles: true, cancelable: true, composed: true };
              if (el) {
                el.dispatchEvent(new KeyboardEvent('keydown', opts));
                el.dispatchEvent(new KeyboardEvent('keypress', opts));
                el.dispatchEvent(new KeyboardEvent('keyup', opts));
              }
            })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    private fun setState(s: ShellState) {
        state = s
        when (s) {
            ShellState.LOADING -> {
                offlinePanel.visibility = View.VISIBLE
                statusSpinner.visibility = View.VISIBLE
                retryButton.visibility = View.GONE
                statusTitle.text = getString(R.string.connecting)
                statusDetail.text = "Reaching ${UrlRouter.baseUrl(serverHost, serverPort)} over your network — this " +
                    "should take a second or two."
            }
            ShellState.ONLINE -> {
                offlinePanel.visibility = View.GONE
            }
            ShellState.OFFLINE -> Unit // copy is set by showOffline
        }
    }

    private fun showOffline(title: String, detail: String) {
        endLoad()
        state = ShellState.OFFLINE
        offlinePanel.visibility = View.VISIBLE
        statusSpinner.visibility = View.GONE
        retryButton.visibility = View.VISIBLE
        statusTitle.text = title
        statusDetail.text = detail
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == FILE_REQ) {
            filePathCallback?.onReceiveValue(
                WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            )
            filePathCallback = null
        } else {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    /** Flush cookies so the 30-day session survives the app being killed. */
    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        netCallback?.let {
            (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
                .unregisterNetworkCallback(it)
        }
        netCallback = null
        endLoad()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ponytail: uses the deprecated onBackPressed rather than OnBackPressedCallback,
    // which would pull in AndroidX for one callback. Ceiling: predictive-back
    // animations won't work. Upgrade path: add androidx.activity and swap to
    // onBackPressedDispatcher if that ever matters.
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    companion object {
        const val FILE_REQ = 1001

        /** Give a main-frame load this long before assuming the server isn't answering. */
        const val WATCHDOG_MS = 20_000L
    }
}
