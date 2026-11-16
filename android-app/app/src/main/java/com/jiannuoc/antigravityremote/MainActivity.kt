package com.jiannuoc.antigravityremote

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.coroutines.resume

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: FrameLayout
    private lateinit var webView: WebView
    private lateinit var emptyStateContainer: LinearLayout
    private lateinit var emptyErrorText: TextView
    private lateinit var openSettingsBtn: MaterialButton
    private lateinit var errorOverlay: LinearLayout
    private lateinit var errorMessageText: TextView
    private lateinit var retryBtn: MaterialButton
    private lateinit var errorSettingsBtn: MaterialButton
    private lateinit var loadingIndicator: ProgressBar
    private lateinit var gearButton: ImageButton

    private var currentState = TunnelState()
    private var appliedProxyPort: Int = 0
    private var pendingDeepLinkPath: String? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var settingsSheet: BottomSheetDialog? = null
    private var sheetConfigInput: EditText? = null
    private var sheetStatusText: TextView? = null
    private var sheetErrorText: TextView? = null

    private var pauseJob: Job? = null
    private var lastStoppedAtMs: Long = 0L
    private var isPausedForBg: Boolean = false
    private var mainFrameHadError: Boolean = false

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback
        filePathCallback = null
        if (callback == null) return@registerForActivityResult

        val data = result.data
        val uris = mutableListOf<Uri>()
        if (result.resultCode == RESULT_OK && data != null) {
            val clip = data.clipData
            if (clip != null && clip.itemCount > 0) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { uris.add(it) }
                }
            } else {
                data.data?.let { uris.add(it) }
            }
        }
        callback.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
    }

    private val jsonConfigPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.openInputStream(uri)?.use { stream ->
                val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
                sheetConfigInput?.setText(text)
                sheetErrorText?.visibility = View.GONE
            }
        } catch (t: Throwable) {
            sheetErrorText?.apply {
                text = "读取配置文件失败: ${t.message}"
                visibility = View.VISIBLE
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView)?.let { controller ->
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }

        setContentView(R.layout.activity_main)
        bindViews()
        setupEdgeToEdgeInsets()
        configureWebView()
        setupBackNavigation()
        handleDeepLinkIntent(intent)

        lifecycleScope.launch {
            if (TunnelRepository.hasSavedConfig(this@MainActivity)) {
                renderTunnelState(TunnelRepository.startSaved(this@MainActivity), loadWeb = true)
            } else {
                renderTunnelState(TunnelState(hasConfig = false), loadWeb = false)
                showSettingsBottomSheet()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLinkIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        pauseJob?.cancel()
        pauseJob = null

        val elapsedMs = if (lastStoppedAtMs > 0L) SystemClock.elapsedRealtime() - lastStoppedAtMs else 0L
        val shouldRefresh = isPausedForBg || (lastStoppedAtMs > 0L && elapsedMs > 30_000L)
        if (shouldRefresh && TunnelRepository.hasSavedConfig(this)) {
            isPausedForBg = false
            lifecycleScope.launch {
                val refreshed = TunnelRepository.refreshOnForeground(this@MainActivity)
                renderTunnelState(refreshed, loadWeb = webView.url.isNullOrBlank())
            }
        }
    }

    override fun onStop() {
        super.onStop()
        CookieManager.getInstance().flush()
        lastStoppedAtMs = SystemClock.elapsedRealtime()
        pauseJob?.cancel()
        pauseJob = lifecycleScope.launch {
            delay(60_000L)
            TunnelRepository.pauseForBackground()
            isPausedForBg = true
        }
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        settingsSheet?.dismiss()
        settingsSheet = null
        super.onDestroy()
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        webView = findViewById(R.id.webView)
        emptyStateContainer = findViewById(R.id.emptyStateContainer)
        emptyErrorText = findViewById(R.id.emptyErrorText)
        openSettingsBtn = findViewById(R.id.openSettingsBtn)
        errorOverlay = findViewById(R.id.errorOverlay)
        errorMessageText = findViewById(R.id.errorMessageText)
        retryBtn = findViewById(R.id.retryBtn)
        errorSettingsBtn = findViewById(R.id.errorSettingsBtn)
        loadingIndicator = findViewById(R.id.loadingIndicator)
        gearButton = findViewById(R.id.gearButton)

        openSettingsBtn.setOnClickListener { showSettingsBottomSheet() }
        errorSettingsBtn.setOnClickListener { showSettingsBottomSheet() }
        gearButton.setOnClickListener { showSettingsBottomSheet() }
        retryBtn.setOnClickListener {
            errorOverlay.visibility = View.GONE
            lifecycleScope.launch {
                val refreshed = TunnelRepository.refreshOnForeground(this@MainActivity)
                renderTunnelState(refreshed, loadWeb = true)
            }
        }
    }

    private fun setupEdgeToEdgeInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.visibility == View.VISIBLE && webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url ?: return false
                val scheme = url.scheme?.lowercase() ?: return false
                if (scheme == "http" || scheme == "https") {
                    val targetHost = Uri.parse(currentState.targetUrl).host
                    if (url.host == targetHost) {
                        return false
                    }
                    openExternalUri(url)
                    return true
                }
                if (scheme == "agy") {
                    handleDeepLinkUri(url)
                    return true
                }
                openExternalUri(url)
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                mainFrameHadError = false
                errorOverlay.visibility = View.GONE
                loadingIndicator.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                loadingIndicator.visibility = View.GONE
                CookieManager.getInstance().flush()
                if (!mainFrameHadError) {
                    errorOverlay.visibility = View.GONE
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame != true) return
                mainFrameHadError = true
                loadingIndicator.visibility = View.GONE
                val desc = error?.description?.toString()?.ifBlank { null } ?: "无法连接内网 Antigravity 服务"
                showWebError("$desc (code=${error?.errorCode ?: -1})")
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                handler?.cancel()
                mainFrameHadError = true
                loadingIndicator.visibility = View.GONE
                showWebError("TLS 证书校验失败 (${error?.primaryError ?: -1})。请确认 APK 已内嵌最新 root.crt 或在系统设置中信任证书。")
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                runOnUiThread { recreate() }
                return true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback

                val baseIntent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                if (fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    baseIntent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }

                return try {
                    fileChooserLauncher.launch(Intent.createChooser(baseIntent, "选择要上传的文件"))
                    true
                } catch (_: Throwable) {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = null
                    false
                }
            }

            override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setMessage(message ?: "")
                    .setPositiveButton("确定") { _, _ -> result?.confirm() }
                    .setOnCancelListener { result?.cancel() }
                    .show()
                return true
            }

            override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setMessage(message ?: "")
                    .setPositiveButton("确认") { _, _ -> result?.confirm() }
                    .setNegativeButton("取消") { _, _ -> result?.cancel() }
                    .setOnCancelListener { result?.cancel() }
                    .show()
                return true
            }

            override fun onJsPrompt(
                view: WebView?,
                url: String?,
                message: String?,
                defaultValue: String?,
                result: JsPromptResult?
            ): Boolean {
                val input = EditText(this@MainActivity).apply { setText(defaultValue ?: "") }
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setMessage(message ?: "")
                    .setView(input)
                    .setPositiveButton("确定") { _, _ -> result?.confirm(input.text?.toString()) }
                    .setNegativeButton("取消") { _, _ -> result?.cancel() }
                    .setOnCancelListener { result?.cancel() }
                    .show()
                return true
            }
        }
    }

    private suspend fun renderTunnelState(state: TunnelState, loadWeb: Boolean) {
        currentState = state
        refreshSheetStatusUi()

        if (!state.hasConfig || state.socksPort <= 0) {
            webView.visibility = View.GONE
            loadingIndicator.visibility = View.GONE
            errorOverlay.visibility = View.GONE
            emptyStateContainer.visibility = View.VISIBLE
            if (!state.lastError.isNullOrBlank()) {
                emptyErrorText.text = state.lastError
                emptyErrorText.visibility = View.VISIBLE
            } else {
                emptyErrorText.visibility = View.GONE
            }
            return
        }

        emptyStateContainer.visibility = View.GONE
        emptyErrorText.visibility = View.GONE
        webView.visibility = View.VISIBLE

        try {
            ensureWebViewProxy(state.socksPort)
            if (loadWeb || webView.url.isNullOrBlank()) {
                val urlToLoad = buildTargetLoadUrl(state.targetUrl)
                webView.loadUrl(urlToLoad)
            }
        } catch (t: Throwable) {
            showWebError(t.message ?: "无法设置 WebView SOCKS5 代理")
        }
    }

    private suspend fun ensureWebViewProxy(port: Int) {
        if (appliedProxyPort == port) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            throw IllegalStateException("当前系统 Android System WebView 版本过低，不支持应用内代理 (PROXY_OVERRIDE)，请更新系统 WebView。")
        }
        val proxyConfig = ProxyConfig.Builder()
            .addProxyRule("socks://127.0.0.1:$port")
            .build()
        val executor = ContextCompat.getMainExecutor(this)
        suspendCancellableCoroutine<Unit> { cont ->
            ProxyController.getInstance().setProxyOverride(
                proxyConfig,
                executor
            ) {
                appliedProxyPort = port
                if (cont.isActive) {
                    cont.resume(Unit)
                }
            }
        }
    }

    private fun buildTargetLoadUrl(baseTargetUrl: String): String {
        val cleanBase = baseTargetUrl.trimEnd('/')
        val path = pendingDeepLinkPath
        pendingDeepLinkPath = null
        return if (!path.isNullOrBlank()) {
            cleanBase + (if (path.startsWith('/')) path else "/$path")
        } else {
            "$cleanBase/"
        }
    }

    private fun showWebError(message: String) {
        errorMessageText.text = message
        errorOverlay.visibility = View.VISIBLE
    }

    private fun handleDeepLinkIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        handleDeepLinkUri(uri)
    }

    private fun handleDeepLinkUri(uri: Uri) {
        if (uri.scheme?.lowercase() != "agy") return
        val host = uri.host?.lowercase().orEmpty()
        if (host == "settings") {
            showSettingsBottomSheet()
            return
        }
        val segments = mutableListOf<String>()
        if (host.isNotEmpty()) segments.add(host)
        uri.pathSegments.filter { it.isNotEmpty() }.forEach { segments.add(it) }
        val combined = "/" + segments.joinToString("/")
        if (combined == "/") return

        if (currentState.isRunning && currentState.socksPort > 0 && appliedProxyPort == currentState.socksPort) {
            val dest = currentState.targetUrl.trimEnd('/') + combined
            webView.loadUrl(dest)
        } else {
            pendingDeepLinkPath = combined
        }
    }

    private fun openExternalUri(uri: Uri) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        }
    }

    private fun showSettingsBottomSheet() {
        settingsSheet?.let {
            if (it.isShowing) {
                refreshSheetStatusUi()
                return
            }
        }

        val dialog = BottomSheetDialog(this)
        val view = LayoutInflater.from(this).inflate(R.layout.sheet_settings, null)
        dialog.setContentView(view)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true

        val configInput = view.findViewById<EditText>(R.id.configJsonInput)
        val pasteBtn = view.findViewById<MaterialButton>(R.id.pasteClipboardBtn)
        val pickFileBtn = view.findViewById<MaterialButton>(R.id.pickFileBtn)
        val statusText = view.findViewById<TextView>(R.id.sheetStatusText)
        val errorText = view.findViewById<TextView>(R.id.sheetErrorText)
        val saveConnectBtn = view.findViewById<MaterialButton>(R.id.saveConnectBtn)
        val reloadBtn = view.findViewById<MaterialButton>(R.id.reloadWebBtn)
        val clearBtn = view.findViewById<MaterialButton>(R.id.clearDisconnectBtn)

        sheetConfigInput = configInput
        sheetStatusText = statusText
        sheetErrorText = errorText

        val existing = SecureConfigStore.loadConfig(this) ?: """
            {
              "endpoint": "47.118.28.43:51820",
              "clientPrivateKey": "",
              "serverPublicKey": "",
              "clientAddress": "10.8.0.4",
              "targetURL": "https://10.8.0.1",
              "preferredPort": 10808,
              "mtu": 1280
            }
        """.trimIndent()
        configInput.setText(existing)
        refreshSheetStatusUi()

        pasteBtn.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip: ClipData? = clipboard.primaryClip
            val pasted = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
            if (!pasted.isNullOrBlank()) {
                configInput.setText(pasted)
                errorText.visibility = View.GONE
            }
        }

        pickFileBtn.setOnClickListener {
            jsonConfigPickerLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }

        saveConnectBtn.setOnClickListener {
            saveConnectBtn.isEnabled = false
            errorText.visibility = View.GONE
            val raw = configInput.text?.toString().orEmpty()
            lifecycleScope.launch {
                val state = TunnelRepository.applyAndStart(this@MainActivity, raw)
                saveConnectBtn.isEnabled = true
                if (state.isRunning) {
                    renderTunnelState(state, loadWeb = true)
                    dialog.dismiss()
                } else {
                    renderTunnelState(state, loadWeb = false)
                    errorText.text = state.lastError ?: "连接失败"
                    errorText.visibility = View.VISIBLE
                }
            }
        }

        reloadBtn.setOnClickListener {
            if (currentState.hasConfig) {
                lifecycleScope.launch {
                    val refreshed = TunnelRepository.refreshOnForeground(this@MainActivity)
                    renderTunnelState(refreshed, loadWeb = false)
                    if (refreshed.isRunning) {
                        webView.reload()
                        dialog.dismiss()
                    }
                }
            }
        }

        clearBtn.setOnClickListener {
            lifecycleScope.launch {
                appliedProxyPort = 0
                val cleared = TunnelRepository.clearAndStop(this@MainActivity)
                webView.loadUrl("about:blank")
                renderTunnelState(cleared, loadWeb = false)
                configInput.setText("")
            }
        }

        dialog.setOnDismissListener {
            sheetConfigInput = null
            sheetStatusText = null
            sheetErrorText = null
            settingsSheet = null
        }

        settingsSheet = dialog
        dialog.show()
    }

    private fun refreshSheetStatusUi() {
        val statusText = sheetStatusText ?: return
        val stateStr = if (currentState.isRunning) "已连接" else "未连接"
        val portStr = if (currentState.socksPort > 0) "127.0.0.1:${currentState.socksPort}" else "-"
        statusText.text = "状态：$stateStr | 本地代理：$portStr | 目标：${currentState.targetUrl}"
    }
}
