package com.jiannuoc.antigravityremote

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.SystemClock
import android.provider.OpenableColumns
import android.security.KeyChain
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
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
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

class MainActivity : AppCompatActivity() {

    // Layer 1: Login views
    private lateinit var rootContainer: FrameLayout
    private lateinit var loginScreen: NestedScrollView
    private lateinit var loginUsernameInput: EditText
    private lateinit var loginPasswordInput: EditText
    private lateinit var togglePwdVisibilityBtn: TextView
    private lateinit var loginProgressBox: LinearLayout
    private lateinit var loginProgressLabel: TextView
    private lateinit var loginProgressStep: TextView
    private lateinit var loginProgressBar: ProgressBar
    private lateinit var loginErrorText: TextView
    private lateinit var loginSubmitBtn: TextView
    private lateinit var toggleServerBtn: LinearLayout
    private lateinit var toggleServerArrow: TextView
    private lateinit var serverConfigBody: LinearLayout
    private lateinit var serverAddrInput: EditText

    // Layer 2: Workspace views
    private lateinit var workspaceScreen: LinearLayout
    private lateinit var btnOpenDrawer: FrameLayout
    private lateinit var drawerPendingBadge: TextView
    private lateinit var headerTitleArea: LinearLayout
    private lateinit var headerSessionTitle: TextView
    private lateinit var headerPinBadge: TextView
    private lateinit var headerWorkspaceSubtitle: TextView
    private lateinit var btnPcSelector: LinearLayout
    private lateinit var pcOnlineDot: View
    private lateinit var headerPcName: TextView
    private lateinit var btnOpenWorkbench: FrameLayout
    private lateinit var workbenchBadge: TextView
    private lateinit var btnOpenConvMore: TextView

    private lateinit var inChatFindBar: LinearLayout
    private lateinit var inChatFindInput: EditText
    private lateinit var inChatFindCount: TextView
    private lateinit var btnFindNext: TextView
    private lateinit var btnCloseFindBar: TextView

    private lateinit var webView: WebView
    private lateinit var streamLoadingBar: ProgressBar
    private lateinit var streamErrorCard: LinearLayout
    private lateinit var streamErrorMessage: TextView
    private lateinit var btnRetryStream: TextView
    private lateinit var btnErrorSwitchPc: TextView

    private lateinit var approvalDockContainer: LinearLayout
    private lateinit var modeAskBtn: TextView
    private lateinit var modePlanBtn: TextView
    private lateinit var modeCraftBtn: TextView
    private lateinit var btnOpenModelSheet: TextView
    private lateinit var uploadProgressRow: LinearLayout
    private lateinit var uploadProgressText: TextView
    private lateinit var uploadProgressPct: TextView
    private lateinit var composerChipsScroll: HorizontalScrollView
    private lateinit var composerChipsContainer: LinearLayout
    private lateinit var composerEditText: EditText
    private lateinit var btnToggleAttach: TextView
    private lateinit var btnOpenMention: TextView
    private lateinit var btnOpenSlash: TextView
    private lateinit var btnSendOrStop: TextView
    private lateinit var attachTrayGrid: LinearLayout
    private lateinit var btnAttachGallery: LinearLayout
    private lateinit var btnAttachCamera: LinearLayout
    private lateinit var btnAttachFile: LinearLayout
    private lateinit var btnAttachClipboard: LinearLayout

    // Layer 3 & 4: Drawer & Toast
    private lateinit var drawerOverlay: FrameLayout
    private lateinit var drawerScrim: View
    private lateinit var drawerPanel: LinearLayout
    private lateinit var drawerAccountSubtitle: TextView
    private lateinit var btnCloseDrawer: TextView
    private lateinit var drawerTabChats: TextView
    private lateinit var drawerTabAutomations: TextView
    private lateinit var drawerTabExtensions: TextView
    private lateinit var drawerContentContainer: LinearLayout
    private lateinit var topToastText: TextView

    // State
    private var currentState = TunnelState()
    private var bridgeSnapshot = WebBridgeSnapshot()
    private var appliedProxyPort = 0
    private var pendingDeepLinkPath: String? = null
    private var mainFrameHadError = false
    private var passwordVisible = false
    private var activeMode = "craft" // "ask" | "plan" | "craft"
    private var selectedModel = "Gemini 3.1 Pro"
    private var selectedEffort = "深度"
    private var selectedAgent = "默认"
    private var activeDrawerTab = "chats" // "chats" | "automations" | "extensions"
    private var drawerFilterQuery = ""
    private var activeWorkbenchTab = "artifacts" // "artifacts" | "diff" | "preview" | "tasks"
    private val selectedChips = mutableListOf<String>()
    private var pendingAskSelectedIndices = mutableSetOf(0)
    private var lastAskKey = ""
    private var oauthDraftUrl = ""
    private var cachedGoogleSignedIn: Boolean? = null

    // Rule editor state inside drawer
    private var expandedRulePath: String? = null
    private var expandedRuleContent: String = ""

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingCameraUri: Uri? = null
    private var activeSheet: BottomSheetDialog? = null
    private var toastHideJob: Job? = null
    private var pauseJob: Job? = null
    private var lastStoppedAtMs: Long = 0L
    private var isPausedForBg = false

    private val webBridge = AgyWebBridge(
        onStateChanged = { snap ->
            runOnUiThread { applyBridgeSnapshot(snap) }
        },
        onBridgeToast = { msg ->
            runOnUiThread { showToast(msg) }
        }
    )

    private val webFileChooserLauncher = registerForActivityResult(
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

    private val composerUploadPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        uploadPickedUris(uris)
    }

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (success && uri != null) {
            uploadPickedUris(listOf(uri))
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
        setupLoginInteractions()
        setupWorkspaceInteractions()
        configureWebView()
        setupBackNavigation()
        handleDeepLinkIntent(intent)

        lifecycleScope.launch {
            if (TunnelRepository.hasSavedConfig(this@MainActivity)) {
                val started = TunnelRepository.startSaved(this@MainActivity)
                if (started.hasConfig && started.socksPort > 0) {
                    renderTunnelState(started, loadWeb = true)
                    refreshGoogleSignInStatus()
                } else {
                    renderTunnelState(started.copy(hasConfig = false), loadWeb = false)
                }
            } else {
                renderTunnelState(TunnelState(hasConfig = false), loadWeb = false)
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
                refreshGoogleSignInStatus()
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
        activeSheet?.dismiss()
        activeSheet = null
        super.onDestroy()
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)

        loginScreen = findViewById(R.id.loginScreen)
        loginUsernameInput = findViewById(R.id.loginUsernameInput)
        loginPasswordInput = findViewById(R.id.loginPasswordInput)
        togglePwdVisibilityBtn = findViewById(R.id.togglePwdVisibilityBtn)
        loginProgressBox = findViewById(R.id.loginProgressBox)
        loginProgressLabel = findViewById(R.id.loginProgressLabel)
        loginProgressStep = findViewById(R.id.loginProgressStep)
        loginProgressBar = findViewById(R.id.loginProgressBar)
        loginErrorText = findViewById(R.id.loginErrorText)
        loginSubmitBtn = findViewById(R.id.loginSubmitBtn)
        toggleServerBtn = findViewById(R.id.toggleServerBtn)
        toggleServerArrow = findViewById(R.id.toggleServerArrow)
        serverConfigBody = findViewById(R.id.serverConfigBody)
        serverAddrInput = findViewById(R.id.serverAddrInput)

        workspaceScreen = findViewById(R.id.workspaceScreen)
        btnOpenDrawer = findViewById(R.id.btnOpenDrawer)
        drawerPendingBadge = findViewById(R.id.drawerPendingBadge)
        headerTitleArea = findViewById(R.id.headerTitleArea)
        headerSessionTitle = findViewById(R.id.headerSessionTitle)
        headerPinBadge = findViewById(R.id.headerPinBadge)
        headerWorkspaceSubtitle = findViewById(R.id.headerWorkspaceSubtitle)
        btnPcSelector = findViewById(R.id.btnPcSelector)
        pcOnlineDot = findViewById(R.id.pcOnlineDot)
        headerPcName = findViewById(R.id.headerPcName)
        btnOpenWorkbench = findViewById(R.id.btnOpenWorkbench)
        workbenchBadge = findViewById(R.id.workbenchBadge)
        btnOpenConvMore = findViewById(R.id.btnOpenConvMore)

        inChatFindBar = findViewById(R.id.inChatFindBar)
        inChatFindInput = findViewById(R.id.inChatFindInput)
        inChatFindCount = findViewById(R.id.inChatFindCount)
        btnFindNext = findViewById(R.id.btnFindNext)
        btnCloseFindBar = findViewById(R.id.btnCloseFindBar)

        webView = findViewById(R.id.webView)
        streamLoadingBar = findViewById(R.id.streamLoadingBar)
        streamErrorCard = findViewById(R.id.streamErrorCard)
        streamErrorMessage = findViewById(R.id.streamErrorMessage)
        btnRetryStream = findViewById(R.id.btnRetryStream)
        btnErrorSwitchPc = findViewById(R.id.btnErrorSwitchPc)

        approvalDockContainer = findViewById(R.id.approvalDockContainer)
        modeAskBtn = findViewById(R.id.modeAskBtn)
        modePlanBtn = findViewById(R.id.modePlanBtn)
        modeCraftBtn = findViewById(R.id.modeCraftBtn)
        btnOpenModelSheet = findViewById(R.id.btnOpenModelSheet)
        uploadProgressRow = findViewById(R.id.uploadProgressRow)
        uploadProgressText = findViewById(R.id.uploadProgressText)
        uploadProgressPct = findViewById(R.id.uploadProgressPct)
        composerChipsScroll = findViewById(R.id.composerChipsScroll)
        composerChipsContainer = findViewById(R.id.composerChipsContainer)
        composerEditText = findViewById(R.id.composerEditText)
        btnToggleAttach = findViewById(R.id.btnToggleAttach)
        btnOpenMention = findViewById(R.id.btnOpenMention)
        btnOpenSlash = findViewById(R.id.btnOpenSlash)
        btnSendOrStop = findViewById(R.id.btnSendOrStop)
        attachTrayGrid = findViewById(R.id.attachTrayGrid)
        btnAttachGallery = findViewById(R.id.btnAttachGallery)
        btnAttachCamera = findViewById(R.id.btnAttachCamera)
        btnAttachFile = findViewById(R.id.btnAttachFile)
        btnAttachClipboard = findViewById(R.id.btnAttachClipboard)

        drawerOverlay = findViewById(R.id.drawerOverlay)
        drawerScrim = findViewById(R.id.drawerScrim)
        drawerPanel = findViewById(R.id.drawerPanel)
        drawerAccountSubtitle = findViewById(R.id.drawerAccountSubtitle)
        btnCloseDrawer = findViewById(R.id.btnCloseDrawer)
        drawerTabChats = findViewById(R.id.drawerTabChats)
        drawerTabAutomations = findViewById(R.id.drawerTabAutomations)
        drawerTabExtensions = findViewById(R.id.drawerTabExtensions)
        drawerContentContainer = findViewById(R.id.drawerContentContainer)
        topToastText = findViewById(R.id.topToastText)

        // Size drawer cleanly to 84% of screen width on phone
        val widthPx = (resources.displayMetrics.widthPixels * 0.84f).toInt().coerceAtMost(dp(340))
        drawerPanel.layoutParams = (drawerPanel.layoutParams as FrameLayout.LayoutParams).apply {
            width = widthPx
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
                when {
                    drawerOverlay.visibility == View.VISIBLE -> closeDrawer()
                    inChatFindBar.visibility == View.VISIBLE -> closeFindBar()
                    attachTrayGrid.visibility == View.VISIBLE -> attachTrayGrid.visibility = View.GONE
                    workspaceScreen.visibility == View.VISIBLE && webView.canGoBack() -> webView.goBack()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })
    }

    private fun setupLoginInteractions() {
        val lastUser = SecureConfigStore.loadLastUsername(this)
        if (lastUser.isNotEmpty()) {
            loginUsernameInput.setText(lastUser)
        }
        serverAddrInput.setText(SecureConfigStore.loadLastServerAddr(this))

        togglePwdVisibilityBtn.setOnClickListener {
            passwordVisible = !passwordVisible
            val sel = loginPasswordInput.selectionEnd.coerceAtLeast(0)
            loginPasswordInput.inputType = if (passwordVisible) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            loginPasswordInput.setSelection(sel.coerceAtMost(loginPasswordInput.text?.length ?: 0))
            togglePwdVisibilityBtn.text = if (passwordVisible) "隐藏" else "显示"
        }

        toggleServerBtn.setOnClickListener {
            val open = serverConfigBody.visibility != View.VISIBLE
            serverConfigBody.visibility = if (open) View.VISIBLE else View.GONE
            toggleServerArrow.text = if (open) "▾" else "▸"
        }

        loginSubmitBtn.setOnClickListener {
            val user = loginUsernameInput.text?.toString().orEmpty().trim()
            val pass = loginPasswordInput.text?.toString().orEmpty()
            val srv = serverAddrInput.text?.toString().orEmpty().trim()
                .ifEmpty { SecureConfigStore.loadLastServerAddr(this) }

            loginErrorText.visibility = View.GONE
            loginSubmitBtn.isEnabled = false
            loginSubmitBtn.text = "连接中..."
            loginProgressBox.visibility = View.VISIBLE
            loginProgressStep.text = "1/3"
            loginProgressBar.progress = 35

            lifecycleScope.launch {
                val state = TunnelRepository.loginAccount(
                    context = this@MainActivity,
                    serverAddr = srv,
                    username = user,
                    password = pass
                ) { step, label ->
                    loginProgressStep.text = "$step/3"
                    loginProgressLabel.text = label
                    loginProgressBar.progress = when (step) {
                        1 -> 35
                        2 -> 72
                        else -> 100
                    }
                }

                loginSubmitBtn.isEnabled = true
                loginSubmitBtn.text = "登录并一键连接"
                loginProgressBox.visibility = View.GONE

                if (state.isRunning) {
                    loginPasswordInput.setText("")
                    renderTunnelState(state, loadWeb = true)
                    refreshGoogleSignInStatus()
                    showToast("已连接 ${currentPcDisplayName(state)}")
                } else {
                    loginErrorText.text = state.lastError ?: "登录失败，请检查账号密码或协调器地址。"
                    loginErrorText.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun setupWorkspaceInteractions() {
        btnOpenDrawer.setOnClickListener { openDrawer("chats") }
        btnCloseDrawer.setOnClickListener { closeDrawer() }
        drawerScrim.setOnClickListener { closeDrawer() }
        drawerTabChats.setOnClickListener { activeDrawerTab = "chats"; renderDrawerTab() }
        drawerTabAutomations.setOnClickListener { activeDrawerTab = "automations"; renderDrawerTab() }
        drawerTabExtensions.setOnClickListener { activeDrawerTab = "extensions"; renderDrawerTab() }

        headerTitleArea.setOnClickListener { showConversationActionsSheet() }
        btnOpenConvMore.setOnClickListener { showConversationActionsSheet() }
        btnPcSelector.setOnClickListener { showPcSwitcherSheet() }
        btnOpenWorkbench.setOnClickListener { showWorkbenchSheet() }

        btnRetryStream.setOnClickListener {
            streamErrorCard.visibility = View.GONE
            lifecycleScope.launch {
                val refreshed = TunnelRepository.refreshOnForeground(this@MainActivity)
                renderTunnelState(refreshed, loadWeb = true)
            }
        }
        btnErrorSwitchPc.setOnClickListener { showPcSwitcherSheet() }

        // In-chat find bar
        webView.setFindListener { activeOrdinal, count, _ ->
            inChatFindCount.text = if (count > 0) "${activeOrdinal + 1}/$count" else "0/0"
        }
        inChatFindInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                if (q.isEmpty()) {
                    webView.clearMatches()
                    inChatFindCount.text = "0/0"
                } else {
                    webView.findAllAsync(q)
                }
            }
        })
        inChatFindInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                webView.findNext(true)
                true
            } else false
        }
        btnFindNext.setOnClickListener { webView.findNext(true) }
        btnCloseFindBar.setOnClickListener { closeFindBar() }

        // Mode segmented controls
        modeAskBtn.setOnClickListener { setComposerMode("ask") }
        modePlanBtn.setOnClickListener { setComposerMode("plan") }
        modeCraftBtn.setOnClickListener { setComposerMode("craft") }
        btnOpenModelSheet.setOnClickListener { showModelAndAgentSheet() }

        // Composer actions & triggers
        btnToggleAttach.setOnClickListener {
            attachTrayGrid.visibility = if (attachTrayGrid.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        btnAttachGallery.setOnClickListener {
            attachTrayGrid.visibility = View.GONE
            composerUploadPickerLauncher.launch(arrayOf("image/*"))
        }
        btnAttachCamera.setOnClickListener {
            attachTrayGrid.visibility = View.GONE
            launchCameraUpload()
        }
        btnAttachFile.setOnClickListener {
            attachTrayGrid.visibility = View.GONE
            composerUploadPickerLauncher.launch(arrayOf("*/*"))
        }
        btnAttachClipboard.setOnClickListener {
            attachTrayGrid.visibility = View.GONE
            attachClipboardSnippet()
        }

        btnOpenMention.setOnClickListener { showMentionSheet() }
        btnOpenSlash.setOnClickListener { showSlashCommandSheet() }
        btnSendOrStop.setOnClickListener {
            if (bridgeSnapshot.streaming) {
                AgyWebBridge.stopGeneration(webView)
                showToast("已发送停止请求")
            } else {
                submitComposerMessage()
            }
        }

        composerEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val txt = s?.toString().orEmpty()
                if (txt.endsWith("@") && txt.length == 1) {
                    s?.clear()
                    showMentionSheet()
                } else if (txt == "/") {
                    showSlashCommandSheet()
                }
            }
        })

        renderComposerState()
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

        webView.addJavascriptInterface(webBridge, AgyWebBridge.BRIDGE_NAME)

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
                streamErrorCard.visibility = View.GONE
                streamLoadingBar.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                streamLoadingBar.visibility = View.GONE
                CookieManager.getInstance().flush()
                if (!mainFrameHadError) {
                    streamErrorCard.visibility = View.GONE
                    AgyWebBridge.install(webView)
                    val pending = pendingDeepLinkPath
                    if (!pending.isNullOrBlank() && url != null && !url.contains("/__agy/sso")) {
                        pendingDeepLinkPath = null
                        val clean = if (pending.startsWith('/')) pending else "/$pending"
                        view?.loadUrl(currentState.targetUrl.trimEnd('/') + clean)
                    }
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame != true) return
                mainFrameHadError = true
                streamLoadingBar.visibility = View.GONE
                val desc = error?.description?.toString()?.ifBlank { null } ?: "无法连接内网 Antigravity 服务"
                showStreamError("$desc (code=${error?.errorCode ?: -1})")
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                val targetHost = Uri.parse(currentState.targetUrl).host
                val errorHost = error?.url?.let { runCatching { Uri.parse(it).host }.getOrNull() }
                val effectivePem = currentState.rootCaPem.ifBlank {
                    SecureConfigStore.loadEmbeddedRootCA(this@MainActivity)
                }
                if (!errorHost.isNullOrBlank() &&
                    errorHost.equals(targetHost, ignoreCase = true) &&
                    TunnelRepository.verifySslCertAgainstRootPem(error?.certificate, targetHost, effectivePem)
                ) {
                    handler?.proceed()
                    return
                }
                handler?.cancel()
                mainFrameHadError = true
                streamLoadingBar.visibility = View.GONE
                showStreamError("TLS 证书校验失败 (${error?.primaryError ?: -1})。请检查服务端 PKI 根证书或重新登录账号。")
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
                    webFileChooserLauncher.launch(Intent.createChooser(baseIntent, "选择要上传的文件"))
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
        if (!state.hasConfig || state.socksPort <= 0) {
            workspaceScreen.visibility = View.GONE
            drawerOverlay.visibility = View.GONE
            loginScreen.visibility = View.VISIBLE
            if (!state.lastError.isNullOrBlank()) {
                loginErrorText.text = state.lastError
                loginErrorText.visibility = View.VISIBLE
            }
            return
        }

        loginScreen.visibility = View.GONE
        loginErrorText.visibility = View.GONE
        workspaceScreen.visibility = View.VISIBLE
        renderWorkspaceHeader()

        try {
            ensureWebViewProxy(state.socksPort)
            if (loadWeb || webView.url.isNullOrBlank() || webView.url == "about:blank") {
                webView.loadUrl(buildTargetLoadUrl(state))
            }
        } catch (t: Throwable) {
            showStreamError(t.message ?: "无法设置 WebView SOCKS5 代理")
        }
    }

    private suspend fun ensureWebViewProxy(port: Int) {
        if (appliedProxyPort == port) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            throw IllegalStateException("系统 Android System WebView 版本过低，不支持应用内代理 (PROXY_OVERRIDE)。")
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
                if (cont.isActive) cont.resume(Unit)
            }
        }
    }

    private fun buildTargetLoadUrl(state: TunnelState): String {
        val initial = state.initialLoadUrl.trim()
        if (initial.contains("/__agy/sso")) return initial
        val cleanBase = state.targetUrl.trimEnd('/')
        val path = pendingDeepLinkPath
        pendingDeepLinkPath = null
        return if (!path.isNullOrBlank()) {
            cleanBase + (if (path.startsWith('/')) path else "/$path")
        } else if (initial.isNotEmpty()) {
            initial
        } else {
            "$cleanBase/"
        }
    }

    private fun showStreamError(message: String) {
        streamErrorMessage.text = message
        streamErrorCard.visibility = View.VISIBLE
    }

    private fun applyBridgeSnapshot(snap: WebBridgeSnapshot) {
        bridgeSnapshot = snap
        renderWorkspaceHeader()
        renderApprovalDock()
        renderComposerState()
        if (drawerOverlay.visibility == View.VISIBLE && activeDrawerTab == "chats") {
            renderDrawerTab()
        }
    }

    private fun currentPcDisplayName(state: TunnelState = currentState): String {
        val pc = state.pcs.firstOrNull { it.id == state.selectedPcId }
            ?: state.pcs.firstOrNull { it.online }
            ?: state.pcs.firstOrNull()
        return pc?.name?.ifBlank { pc.ip } ?: "桌面端"
    }

    private fun renderWorkspaceHeader() {
        headerSessionTitle.text = bridgeSnapshot.title.ifBlank { "Antigravity 会话" }
        val ws = bridgeSnapshot.workspace.ifBlank {
            SecureConfigStore.loadSavedWorkspaces(this).firstOrNull().orEmpty()
        }
        val pc = currentState.pcs.firstOrNull { it.id == currentState.selectedPcId } ?: currentState.pcs.firstOrNull()
        val statusLabel = when {
            pc == null -> "已连 ECS"
            pc.online && pc.lsReady -> "LS 就绪 · ${pc.ip}"
            pc.online -> "PC 在线 · 等待 LS"
            else -> "PC 离线"
        }
        headerWorkspaceSubtitle.text = if (ws.isNotEmpty()) "$ws · $statusLabel" else statusLabel
        headerPcName.text = currentPcDisplayName()

        val pinned = SecureConfigStore.loadPinnedSessionIds(this).contains(bridgeSnapshot.route)
        headerPinBadge.visibility = if (pinned) View.VISIBLE else View.GONE

        val artCount = bridgeSnapshot.artifacts.size
        if (artCount > 0) {
            workbenchBadge.visibility = View.VISIBLE
            workbenchBadge.text = artCount.toString()
        } else {
            workbenchBadge.visibility = View.GONE
        }

        if (bridgeSnapshot.blocker != null) {
            drawerPendingBadge.visibility = View.VISIBLE
            drawerPendingBadge.text = "1"
        } else {
            drawerPendingBadge.visibility = View.GONE
        }
    }

    private fun renderComposerState() {
        modeAskBtn.setBackgroundResource(if (activeMode == "ask") R.drawable.bg_pill_surface else 0)
        modeAskBtn.setTextColor(getColor(if (activeMode == "ask") R.color.agy_text else R.color.agy_text_muted))
        modePlanBtn.setBackgroundResource(if (activeMode == "plan") R.drawable.bg_pill_purple else 0)
        modePlanBtn.setTextColor(getColor(if (activeMode == "plan") R.color.agy_on_primary else R.color.agy_text_muted))
        modeCraftBtn.setBackgroundResource(if (activeMode == "craft") R.drawable.bg_pill_accent else 0)
        modeCraftBtn.setTextColor(getColor(if (activeMode == "craft") R.color.agy_on_primary else R.color.agy_text_muted))

        composerEditText.hint = when (activeMode) {
            "ask" -> "Ask 问答：仅分析解答，不改动桌面文件..."
            "plan" -> "Plan 规划：先输出步骤方案供确认后再执行..."
            else -> "⚡ 实干：直接下达任务（Enter 换行，@ 引用，/ 指令）"
        }

        val liveModel = bridgeSnapshot.activeModel.ifBlank { selectedModel }
        btnOpenModelSheet.text = "$liveModel · $selectedAgent ▾"

        if (bridgeSnapshot.streaming) {
            btnSendOrStop.text = "停止 ■"
            btnSendOrStop.setBackgroundResource(R.drawable.bg_pill_red_soft)
            btnSendOrStop.setTextColor(getColor(R.color.agy_error))
        } else {
            btnSendOrStop.text = "发送 ↑"
            btnSendOrStop.setBackgroundResource(if (activeMode == "plan") R.drawable.bg_pill_purple else R.drawable.bg_pill_accent)
            btnSendOrStop.setTextColor(getColor(R.color.agy_on_primary))
        }

        composerChipsContainer.removeAllViews()
        if (selectedChips.isEmpty()) {
            composerChipsScroll.visibility = View.GONE
        } else {
            composerChipsScroll.visibility = View.VISIBLE
            selectedChips.forEachIndexed { idx, chip ->
                val pill = TextView(this).apply {
                    text = "$chip  ×"
                    setBackgroundResource(R.drawable.bg_pill_surface2)
                    setTextColor(getColor(R.color.agy_accent_text))
                    textSize = 12f
                    setPadding(dp(12), dp(5), dp(12), dp(5))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        selectedChips.removeAt(idx)
                        renderComposerState()
                    }
                }
                composerChipsContainer.addView(pill)
            }
        }
    }

    private fun setComposerMode(mode: String) {
        activeMode = mode
        renderComposerState()
        val mapped = when (mode) {
            "ask" -> "Ask"
            "plan" -> "Planning"
            else -> "Fast"
        }
        AgyWebBridge.setExecutionMode(webView, mapped)
    }

    private fun submitComposerMessage() {
        val rawText = composerEditText.text?.toString().orEmpty().trim()
        if (rawText.isEmpty() && selectedChips.isEmpty()) {
            showToast("请输入内容或附加文件/指令引用")
            return
        }
        val prefix = if (selectedChips.isNotEmpty()) selectedChips.joinToString(" ") + "\n" else ""
        val modeHint = when {
            activeMode == "plan" && !rawText.startsWith("/plan") -> "/plan "
            else -> ""
        }
        val payload = prefix + modeHint + rawText
        composerEditText.setText("")
        selectedChips.clear()
        attachTrayGrid.visibility = View.GONE
        renderComposerState()
        AgyWebBridge.sendMessage(webView, payload)
    }

    private fun addComposerChip(chip: String) {
        val clean = chip.trim()
        if (clean.isNotEmpty() && !selectedChips.contains(clean)) {
            selectedChips.add(clean)
            renderComposerState()
        }
    }

    // ================= STICKY 4-TYPE PENDING APPROVAL DOCK =================
    private fun renderApprovalDock() {
        val blocker = bridgeSnapshot.blocker
        approvalDockContainer.removeAllViews()
        if (blocker == null) {
            approvalDockContainer.visibility = View.GONE
            return
        }
        approvalDockContainer.visibility = View.VISIBLE

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setBackgroundResource(
                when (blocker.kind) {
                    "cmd" -> R.drawable.bg_approval_amber
                    "ask" -> R.drawable.bg_approval_purple
                    "oauth" -> R.drawable.bg_approval_green
                    else -> R.drawable.bg_approval_blue
                }
            )
        }

        val badgeColorRes = when (blocker.kind) {
            "cmd" -> R.drawable.bg_pill_amber
            "ask" -> R.drawable.bg_pill_purple
            "oauth" -> R.drawable.bg_pill_green
            else -> R.drawable.bg_pill_accent
        }
        val badgeLabel = when (blocker.kind) {
            "cmd" -> "待授权终端命令"
            "ask" -> "AI 提问 (${if (blocker.isMultiSelect) "可多选" else "单选"} + 手写)"
            "oauth" -> "远程 OAuth / Google 登录"
            else -> "Plan 方案待确认"
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(TextView(this).apply {
            text = badgeLabel
            setBackgroundResource(badgeColorRes)
            setTextColor(getColor(R.color.agy_on_primary))
            textSize = 11f
            setPadding(dp(10), dp(3), dp(10), dp(3))
        })
        headerRow.addView(TextView(this).apply {
            text = blocker.title.ifBlank { blocker.subtitle }
            setTextColor(getColor(R.color.agy_text))
            textSize = 12f
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            }
        })
        card.addView(headerRow)

        when (blocker.kind) {
            "plan" -> {
                if (blocker.subtitle.isNotBlank()) {
                    card.addView(TextView(this).apply {
                        text = blocker.subtitle
                        setTextColor(getColor(R.color.agy_text_2))
                        textSize = 12f
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(8) }
                    })
                }
                val btnRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                }
                btnRow.addView(pillAction("修改意见", R.drawable.bg_pill_surface, R.color.agy_text, 1f, 0) {
                    composerEditText.setText("针对当前方案的修改意见：")
                    composerEditText.setSelection(composerEditText.text?.length ?: 0)
                    composerEditText.requestFocus()
                })
                btnRow.addView(pillAction("确认并执行", R.drawable.bg_pill_accent, R.color.agy_on_primary, 1f, dp(8)) {
                    AgyWebBridge.resolveBlocker(webView, "plan", blocker.buttons.firstOrNull() ?: "proceed")
                })
                card.addView(btnRow)
            }

            "cmd" -> {
                if (blocker.commandText.isNotBlank()) {
                    card.addView(TextView(this).apply {
                        text = blocker.commandText
                        setBackgroundResource(R.drawable.bg_code_16)
                        setTextColor(getColor(R.color.agy_text))
                        textSize = 12f
                        typeface = android.graphics.Typeface.MONOSPACE
                        setPadding(dp(12), dp(9), dp(12), dp(9))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(8) }
                    })
                }
                val btnRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                }
                btnRow.addView(pillAction("拒绝", R.drawable.bg_pill_surface, R.color.agy_error, 1f, 0) {
                    AgyWebBridge.resolveBlocker(webView, "cmd", "reject")
                })
                btnRow.addView(pillAction("允许本次", R.drawable.bg_pill_surface, R.color.agy_text, 1f, dp(6)) {
                    AgyWebBridge.resolveBlocker(webView, "cmd", "run")
                })
                btnRow.addView(pillAction("本会话允许", R.drawable.bg_pill_green, R.color.agy_on_primary, 1f, dp(6)) {
                    AgyWebBridge.resolveBlocker(webView, "cmd", "always allow")
                })
                card.addView(btnRow)
            }

            "ask" -> {
                val key = blocker.title + ":" + blocker.options.joinToString("|") { it.label }
                if (key != lastAskKey) {
                    lastAskKey = key
                    pendingAskSelectedIndices = blocker.options.mapIndexedNotNull { idx, opt ->
                        if (opt.checked) idx else null
                    }.toMutableSet()
                    if (pendingAskSelectedIndices.isEmpty() && blocker.options.isNotEmpty()) {
                        pendingAskSelectedIndices.add(0)
                    }
                }

                blocker.options.forEachIndexed { idx, opt ->
                    val selected = pendingAskSelectedIndices.contains(idx)
                    card.addView(TextView(this).apply {
                        text = (if (selected) "✓  " else "○  ") + opt.label
                        setBackgroundResource(if (selected) R.drawable.bg_surface2_18 else R.drawable.bg_pill_surface)
                        setTextColor(getColor(R.color.agy_text))
                        textSize = 12f
                        setPadding(dp(12), dp(8), dp(12), dp(8))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(6) }
                        setOnClickListener {
                            if (blocker.isMultiSelect) {
                                if (!pendingAskSelectedIndices.add(idx)) pendingAskSelectedIndices.remove(idx)
                            } else {
                                pendingAskSelectedIndices = mutableSetOf(idx)
                            }
                            renderApprovalDock()
                        }
                    })
                }

                val writeIn = EditText(this).apply {
                    hint = "或者手写自定义要求 (Write-in)..."
                    setBackgroundResource(R.drawable.bg_pill_surface)
                    setTextColor(getColor(R.color.agy_text))
                    setHintTextColor(getColor(R.color.agy_text_muted))
                    textSize = 12f
                    setPadding(dp(14), dp(9), dp(14), dp(9))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                }
                card.addView(writeIn)

                card.addView(pillAction("提交回答", R.drawable.bg_pill_purple, R.color.agy_on_primary, 0f, 0) {
                    val custom = writeIn.text?.toString().orEmpty().trim()
                    AgyWebBridge.resolveBlocker(
                        webView,
                        "ask",
                        "submit",
                        custom,
                        pendingAskSelectedIndices.toList()
                    )
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                })
            }

            "oauth" -> {
                card.addView(TextView(this).apply {
                    text = "点「打开授权页」登录后，将浏览器跳转到 localhost 的回调链接或授权码贴入下方完成验证。"
                    setTextColor(getColor(R.color.agy_text_2))
                    textSize = 12f
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                })
                val inputRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                }
                val openBtn = TextView(this).apply {
                    text = "🌐 打开授权"
                    setBackgroundResource(R.drawable.bg_pill_surface)
                    setTextColor(getColor(R.color.agy_text))
                    textSize = 12f
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                }
                val callbackInput = EditText(this).apply {
                    hint = "http://localhost:.../callback?code=... 或授权码"
                    setText(oauthDraftUrl)
                    setBackgroundResource(R.drawable.bg_pill_surface)
                    setTextColor(getColor(R.color.agy_text))
                    setHintTextColor(getColor(R.color.agy_text_muted))
                    textSize = 12f
                    typeface = android.graphics.Typeface.MONOSPACE
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(6)
                    }
                }
                openBtn.setOnClickListener {
                    lifecycleScope.launch {
                        AgyApiClient.beginSignIn(currentState).onSuccess { res ->
                            if (res.signedIn) {
                                cachedGoogleSignedIn = true
                                showToast("桌面端已完成登录")
                                webView.reload()
                            } else if (res.authUrl.isNotEmpty()) {
                                openExternalUri(Uri.parse(res.authUrl))
                            }
                        }.onFailure { err ->
                            showToast(err.message ?: "无法获取登录链接")
                        }
                    }
                }
                inputRow.addView(openBtn)
                inputRow.addView(callbackInput)
                card.addView(inputRow)

                card.addView(pillAction("提交完成 OAuth 授权", R.drawable.bg_pill_green, R.color.agy_on_primary, 0f, 0) {
                    val pasted = callbackInput.text?.toString().orEmpty().trim()
                    if (pasted.isEmpty()) {
                        showToast("请先粘贴回调链接或授权码")
                        return@pillAction
                    }
                    oauthDraftUrl = pasted
                    lifecycleScope.launch {
                        val res = if (pasted.startsWith("http://localhost", ignoreCase = true) &&
                            !pasted.contains("state=", ignoreCase = true)
                        ) {
                            AgyApiClient.submitOAuthCallback(currentState, pasted).map { Unit }
                        } else {
                            AgyApiClient.completeSignIn(currentState, pasted)
                        }
                        res.onSuccess {
                            oauthDraftUrl = ""
                            cachedGoogleSignedIn = true
                            showToast("远程 OAuth 授权成功")
                            webView.reload()
                        }.onFailure {
                            // Fallback try the alternate endpoint automatically
                            val alt = AgyApiClient.submitOAuthCallback(currentState, pasted)
                            alt.onSuccess {
                                oauthDraftUrl = ""
                                cachedGoogleSignedIn = true
                                showToast("远程 OAuth 回调投递成功")
                                webView.reload()
                            }.onFailure { altErr ->
                                showToast(altErr.message ?: "授权提交失败")
                            }
                        }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                })
            }
        }

        approvalDockContainer.addView(card)
    }

    // ================= 3-TAB SLIDE-OVER DRAWER =================
    private fun openDrawer(tab: String) {
        activeDrawerTab = tab
        drawerAccountSubtitle.text = "账号：${currentState.username.ifBlank { "-" }} · ${currentPcDisplayName()}"
        drawerOverlay.visibility = View.VISIBLE
        renderDrawerTab()
    }

    private fun closeDrawer() {
        drawerOverlay.visibility = View.GONE
    }

    private fun renderDrawerTab() {
        drawerTabChats.setBackgroundResource(if (activeDrawerTab == "chats") R.drawable.bg_pill_surface else 0)
        drawerTabChats.setTextColor(getColor(if (activeDrawerTab == "chats") R.color.agy_text else R.color.agy_text_muted))
        drawerTabAutomations.setBackgroundResource(if (activeDrawerTab == "automations") R.drawable.bg_pill_surface else 0)
        drawerTabAutomations.setTextColor(getColor(if (activeDrawerTab == "automations") R.color.agy_text else R.color.agy_text_muted))
        drawerTabExtensions.setBackgroundResource(if (activeDrawerTab == "extensions") R.drawable.bg_pill_surface else 0)
        drawerTabExtensions.setTextColor(getColor(if (activeDrawerTab == "extensions") R.color.agy_text else R.color.agy_text_muted))

        drawerContentContainer.removeAllViews()
        when (activeDrawerTab) {
            "chats" -> renderDrawerChats()
            "automations" -> renderDrawerAutomations()
            "extensions" -> renderDrawerExtensions()
        }
    }

    private fun renderDrawerChats() {
        val searchBox = EditText(this).apply {
            hint = "筛选会话标题或目录..."
            setText(drawerFilterQuery)
            setBackgroundResource(R.drawable.bg_pill_surface2)
            setTextColor(getColor(R.color.agy_text))
            setHintTextColor(getColor(R.color.agy_text_muted))
            textSize = 12f
            setPadding(dp(14), dp(9), dp(14), dp(9))
        }
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                drawerFilterQuery = s?.toString().orEmpty()
                renderDrawerConversationList()
            }
        })
        drawerContentContainer.addView(searchBox)

        val newBtn = pillAction("+ 选择工作区 / 新建对话", R.drawable.bg_pill_accent, R.color.agy_on_primary, 0f, 0) {
            closeDrawer()
            showWorkspaceNewConvSheet()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        drawerContentContainer.addView(newBtn)

        val undoLastBtn = pillAction("↩ 撤回上一条消息重编", R.drawable.bg_pill_surface2, R.color.agy_text_2, 0f, 0) {
            closeDrawer()
            AgyWebBridge.undoLastUserMessage(webView)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        drawerContentContainer.addView(undoLastBtn)

        val convListHolder = LinearLayout(this).apply {
            id = View.generateViewId()
            orientation = LinearLayout.VERTICAL
            tag = "conv_holder"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        drawerContentContainer.addView(convListHolder)
        renderDrawerConversationList()
    }

    private fun renderDrawerConversationList() {
        val holder = (0 until drawerContentContainer.childCount)
            .map { drawerContentContainer.getChildAt(it) }
            .firstOrNull { it.tag == "conv_holder" } as? LinearLayout ?: return
        holder.removeAllViews()

        val kw = drawerFilterQuery.trim().lowercase()
        val pinnedIds = SecureConfigStore.loadPinnedSessionIds(this)
        val filtered = bridgeSnapshot.conversations.filter {
            kw.isEmpty() || it.title.lowercase().contains(kw) || it.group.lowercase().contains(kw)
        }

        if (bridgeSnapshot.blocker != null) {
            holder.addView(TextView(this).apply {
                text = "🔔 待你审批"
                setTextColor(getColor(R.color.agy_amber))
                textSize = 12f
            })
            holder.addView(TextView(this).apply {
                text = bridgeSnapshot.title + " · 等待操作"
                setBackgroundResource(R.drawable.bg_approval_amber)
                setTextColor(getColor(R.color.agy_text))
                textSize = 12f
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6); bottomMargin = dp(10) }
                setOnClickListener { closeDrawer() }
            })
        }

        if (filtered.isEmpty()) {
            holder.addView(TextView(this).apply {
                text = "请先通过上方按钮新建对话，或在桌面端打开任意工作区会话"
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                setPadding(dp(6), dp(12), dp(6), dp(12))
            })
            return
        }

        val sorted = filtered.sortedByDescending { pinnedIds.contains(it.href) }
        for (conv in sorted) {
            val isPinned = pinnedIds.contains(conv.href)
            holder.addView(TextView(this).apply {
                text = (if (isPinned) "📌 " else "") + conv.title
                setBackgroundResource(if (conv.active) R.drawable.bg_pill_accent_soft else R.drawable.bg_surface2_18)
                setTextColor(getColor(R.color.agy_text))
                textSize = 12f
                maxLines = 1
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
                setOnClickListener {
                    closeDrawer()
                    AgyWebBridge.openConversation(webView, conv.href)
                }
            })
        }
    }

    private fun renderDrawerAutomations() {
        drawerContentContainer.addView(TextView(this).apply {
            text = "定时与后台自动化 (Automations)"
            setTextColor(getColor(R.color.agy_text_muted))
            textSize = 12f
        })
        drawerContentContainer.addView(pillAction("打开桌面端自动化管理页", R.drawable.bg_pill_surface2, R.color.agy_text, 0f, 0) {
            closeDrawer()
            AgyWebBridge.openConversation(webView, "/automations")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        })
        drawerContentContainer.addView(pillAction("+ 插入 /schedule 创建定时任务", R.drawable.bg_pill_accent, R.color.agy_on_primary, 0f, 0) {
            closeDrawer()
            composerEditText.setText("/schedule ")
            composerEditText.setSelection(composerEditText.text?.length ?: 0)
            composerEditText.requestFocus()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        })
    }

    private fun renderDrawerExtensions() {
        drawerContentContainer.addView(TextView(this).apply {
            text = "Rules 在线编辑 (/__agy/api/rules)"
            setTextColor(getColor(R.color.agy_text_muted))
            textSize = 12f
        })

        val addPathRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val pathInput = EditText(this).apply {
            hint = "添加规则路径 (如 d:\\...\\.agent\\rules\\r.md)"
            setBackgroundResource(R.drawable.bg_pill_surface2)
            setTextColor(getColor(R.color.agy_text))
            setHintTextColor(getColor(R.color.agy_text_muted))
            textSize = 11f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val addBtn = TextView(this).apply {
            text = "添加"
            setBackgroundResource(R.drawable.bg_pill_accent)
            setTextColor(getColor(R.color.agy_on_primary))
            textSize = 11f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
            setOnClickListener {
                val p = pathInput.text?.toString().orEmpty().trim()
                if (p.isNotEmpty()) {
                    SecureConfigStore.addSavedRulePath(this@MainActivity, p)
                    renderDrawerTab()
                }
            }
        }
        addPathRow.addView(pathInput)
        addPathRow.addView(addBtn)
        drawerContentContainer.addView(addPathRow)

        for (rulePath in SecureConfigStore.loadSavedRulePaths(this)) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_surface2_18)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(this).apply {
                text = rulePath
                setTextColor(getColor(R.color.agy_text))
                textSize = 11f
                typeface = android.graphics.Typeface.MONOSPACE
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val isEditing = expandedRulePath == rulePath
            val editBtn = TextView(this).apply {
                text = if (isEditing) "收起" else "编辑"
                setBackgroundResource(R.drawable.bg_pill_surface)
                setTextColor(getColor(R.color.agy_accent_text))
                textSize = 11f
                setPadding(dp(10), dp(4), dp(10), dp(4))
                setOnClickListener {
                    if (isEditing) {
                        expandedRulePath = null
                        renderDrawerTab()
                    } else {
                        lifecycleScope.launch {
                            AgyApiClient.readRule(currentState, rulePath).onSuccess { content ->
                                expandedRulePath = rulePath
                                expandedRuleContent = content
                                renderDrawerTab()
                            }.onFailure { err ->
                                showToast(err.message ?: "无法读取规则文件")
                            }
                        }
                    }
                }
            }
            top.addView(editBtn)
            card.addView(top)

            if (isEditing) {
                val editor = EditText(this).apply {
                    setText(expandedRuleContent)
                    setBackgroundResource(R.drawable.bg_code_16)
                    setTextColor(getColor(R.color.agy_text))
                    textSize = 11f
                    typeface = android.graphics.Typeface.MONOSPACE
                    minLines = 5
                    maxLines = 10
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                }
                card.addView(editor)
                card.addView(pillAction("保存规则到桌面端", R.drawable.bg_pill_accent, R.color.agy_on_primary, 0f, 0) {
                    val newContent = editor.text?.toString().orEmpty()
                    lifecycleScope.launch {
                        AgyApiClient.saveRule(currentState, rulePath, newContent).onSuccess {
                            expandedRulePath = null
                            showToast("规则已保存到电脑端")
                            renderDrawerTab()
                        }.onFailure { err ->
                            showToast(err.message ?: "保存失败")
                        }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                })
            }
            drawerContentContainer.addView(card)
        }

        drawerContentContainer.addView(pillAction("打开 Skills / MCP / Customizations 设置", R.drawable.bg_pill_surface2, R.color.agy_text, 0f, 0) {
            closeDrawer()
            AgyWebBridge.openConversation(webView, "/settings?settingsScreen=Customizations")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        })
    }

    // ================= BOTTOM SHEETS =================
    private fun showRoundedBottomSheet(title: String, builder: (LinearLayout) -> Unit) {
        activeSheet?.dismiss()
        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_AntigravityRemote_BottomSheet)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_sheet_top32)
            setPadding(dp(18), dp(10), dp(18), dp(22))
        }

        // Top drag handle pill
        val handle = View(this).apply {
            setBackgroundResource(R.drawable.bg_pill_surface3)
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
        }
        root.addView(handle)

        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        hdr.addView(TextView(this).apply {
            text = title
            setTextColor(getColor(R.color.agy_text))
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        hdr.addView(TextView(this).apply {
            text = "✕"
            setBackgroundResource(R.drawable.bg_pill_surface2)
            setTextColor(getColor(R.color.agy_text_muted))
            textSize = 12f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(hdr)

        val scroll = NestedScrollView(this).apply {
            isVerticalScrollBarEnabled = false
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        builder(body)
        scroll.addView(body)
        root.addView(scroll)

        dialog.setContentView(root)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        dialog.setOnShowListener {
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                ?.setBackgroundColor(Color.TRANSPARENT)
        }
        dialog.setOnDismissListener {
            if (activeSheet === dialog) activeSheet = null
        }
        activeSheet = dialog
        dialog.show()
    }

    private fun showPcSwitcherSheet() {
        showRoundedBottomSheet("账号状态与目标电脑切换") { body ->
            val accountCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_surface2_24)
                setPadding(dp(14), dp(14), dp(14), dp(14))
            }
            accountCard.addView(TextView(this).apply {
                text = "v3 账号：${currentState.username.ifBlank { "-" }}  ·  本机隧道 ${currentState.assignedIp}"
                setTextColor(getColor(R.color.agy_text))
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            val gRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_pill_surface)
                setPadding(dp(12), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            val gLabel = when (cachedGoogleSignedIn) {
                true -> "桌面 Google 账号：已登录"
                false -> "桌面 Google 账号：未登录（点击授权）"
                null -> "桌面 Google 账号：检测中..."
            }
            gRow.addView(TextView(this).apply {
                text = gLabel
                setTextColor(getColor(R.color.agy_text_2))
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            gRow.addView(TextView(this).apply {
                text = "Google 登录"
                setBackgroundResource(R.drawable.bg_pill_accent_soft)
                setTextColor(getColor(R.color.agy_accent_text))
                textSize = 11f
                setPadding(dp(10), dp(5), dp(10), dp(5))
                setOnClickListener {
                    activeSheet?.dismiss()
                    AgyWebBridge.openConversation(webView, "/__agy/signin")
                }
            })
            accountCard.addView(gRow)
            body.addView(accountCard)

            body.addView(TextView(this).apply {
                text = "选择要操控的电脑（多电脑一键切换）"
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12); bottomMargin = dp(6) }
            })

            if (currentState.pcs.isEmpty()) {
                body.addView(TextView(this).apply {
                    text = "等待同账号电脑启动 AntigravityRemote.exe..."
                    setTextColor(getColor(R.color.agy_text_muted))
                    textSize = 12f
                })
            } else {
                for (pc in currentState.pcs) {
                    val selected = pc.id == currentState.selectedPcId || (currentState.selectedPcId.isEmpty() && currentState.pcs.size == 1)
                    body.addView(TextView(this).apply {
                        text = (if (selected) "● " else "○ ") + "${pc.name} (${pc.ip}) · " +
                            (if (pc.online) (if (pc.lsReady) "在线 · LS 就绪" else "在线") else "离线")
                        setBackgroundResource(if (selected) R.drawable.bg_approval_blue else R.drawable.bg_surface2_18)
                        setTextColor(getColor(if (pc.online) R.color.agy_text else R.color.agy_text_muted))
                        textSize = 12f
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(6) }
                        setOnClickListener {
                            if (selected) {
                                activeSheet?.dismiss()
                                return@setOnClickListener
                            }
                            lifecycleScope.launch {
                                val next = TunnelRepository.switchPc(this@MainActivity, pc.id)
                                activeSheet?.dismiss()
                                renderTunnelState(next, loadWeb = true)
                                showToast("已切换到 ${pc.name}")
                            }
                        }
                    })
                }
            }

            val bottomRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(14) }
            }
            bottomRow.addView(pillAction("刷新重连", R.drawable.bg_pill_surface2, R.color.agy_text, 1f, 0) {
                lifecycleScope.launch {
                    val refreshed = TunnelRepository.refreshOnForeground(this@MainActivity)
                    activeSheet?.dismiss()
                    renderTunnelState(refreshed, loadWeb = true)
                }
            })
            bottomRow.addView(pillAction("退出账号", R.drawable.bg_pill_red_soft, R.color.agy_error, 1f, dp(8)) {
                lifecycleScope.launch {
                    appliedProxyPort = 0
                    val cleared = TunnelRepository.clearAndStop(this@MainActivity)
                    CookieManager.getInstance().removeAllCookies(null)
                    CookieManager.getInstance().flush()
                    webView.loadUrl("about:blank")
                    activeSheet?.dismiss()
                    renderTunnelState(cleared, loadWeb = false)
                }
            })
            body.addView(bottomRow)

            if (currentState.rootCaPem.isNotBlank()) {
                body.addView(pillAction("导出并安装 ECS 根证书 (可选)", R.drawable.bg_pill_surface2, R.color.agy_text_muted, 0f, 0) {
                    val caBytes = currentState.rootCaPem.toByteArray(Charsets.UTF_8)
                    val certIntent = KeyChain.createInstallIntent().apply {
                        putExtra(KeyChain.EXTRA_NAME, "Antigravity ECS Root CA")
                        putExtra(KeyChain.EXTRA_CERTIFICATE, caBytes)
                    }
                    runCatching { startActivity(certIntent) }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                })
            }
        }
    }

    private fun showModelAndAgentSheet() {
        val models = listOf("Gemini 3.1 Pro", "Claude Sonnet 4.6", "Gemini 3 Flash")
        val efforts = listOf("快速", "标准", "深度")
        val agents = listOf("默认", "research", "browser", "firestore-rules-author")

        showRoundedBottomSheet("模型 · 思考深度 · 自定义智能体") { body ->
            body.addView(TextView(this).apply {
                text = "模型"
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
            })
            for (m in models) {
                val active = selectedModel == m
                body.addView(TextView(this).apply {
                    text = if (active) "$m   ✓" else m
                    setBackgroundResource(if (active) R.drawable.bg_approval_blue else R.drawable.bg_surface2_18)
                    setTextColor(getColor(R.color.agy_text))
                    textSize = 12f
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                    setOnClickListener {
                        selectedModel = m
                        AgyWebBridge.selectModelOrAgent(webView, m)
                        renderComposerState()
                        showModelAndAgentSheet()
                    }
                })
            }

            body.addView(TextView(this).apply {
                text = "思考深度"
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12); bottomMargin = dp(6) }
            })
            val effRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            efforts.forEachIndexed { idx, ef ->
                val active = selectedEffort == ef
                effRow.addView(pillAction(
                    ef,
                    if (active) R.drawable.bg_pill_accent_soft else R.drawable.bg_pill_surface2,
                    if (active) R.color.agy_accent_text else R.color.agy_text,
                    1f,
                    if (idx == 0) 0 else dp(6)
                ) {
                    selectedEffort = ef
                    renderComposerState()
                    showToast("已设思考强度：$ef")
                    showModelAndAgentSheet()
                })
            }
            body.addView(effRow)

            body.addView(TextView(this).apply {
                text = "自定义智能体 (Custom Agents)"
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            })
            for (ag in agents) {
                val active = selectedAgent == ag
                body.addView(TextView(this).apply {
                    text = if (active) "$ag   ✓" else ag
                    setBackgroundResource(if (active) R.drawable.bg_approval_purple else R.drawable.bg_surface2_18)
                    setTextColor(getColor(R.color.agy_text))
                    textSize = 12f
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                    setOnClickListener {
                        selectedAgent = ag
                        AgyWebBridge.selectModelOrAgent(webView, ag)
                        renderComposerState()
                        activeSheet?.dismiss()
                        showToast("已选择智能体：$ag")
                    }
                })
            }
        }
    }

    private fun showMentionSheet() {
        val items = listOf(
            Triple("文件", "@MainActivity.kt", "当前工作区文件"),
            Triple("目录", "@folder:d:\\Antigravity远程", "指定项目/工作区目录"),
            Triple("终端", "@terminal:latest", "引用桌面最近终端输出"),
            Triple("插件", "@plugin:", "调用 MCP / 已安装插件")
        )
        showRoundedBottomSheet("@ 引用（文件 / 目录 / 终端 / 插件）") { body ->
            val customInput = EditText(this).apply {
                hint = "输入自定义引用 (例如 @src/App.kt)..."
                setBackgroundResource(R.drawable.bg_pill_surface2)
                setTextColor(getColor(R.color.agy_text))
                setHintTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            body.addView(customInput)
            body.addView(pillAction("添加自定义 @ 引用", R.drawable.bg_pill_accent, R.color.agy_on_primary, 0f, 0) {
                val raw = customInput.text?.toString().orEmpty().trim()
                if (raw.isNotEmpty()) {
                    addComposerChip(if (raw.startsWith("@")) raw else "@$raw")
                    activeSheet?.dismiss()
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8); bottomMargin = dp(10) }
            })

            for ((cat, tok, desc) in items) {
                body.addView(TextView(this).apply {
                    text = "[$cat]  $tok  ·  $desc"
                    setBackgroundResource(R.drawable.bg_surface2_18)
                    setTextColor(getColor(R.color.agy_text))
                    textSize = 12f
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                    setOnClickListener {
                        addComposerChip(tok)
                        activeSheet?.dismiss()
                    }
                })
            }
        }
    }

    private fun showSlashCommandSheet() {
        val cmds = listOf(
            "/plan" to "切换规划模式，先拆解确认后再执行",
            "/boost" to "高深度思考与严谨验证模式",
            "/goal" to "长程自主目标模式，持续执行直到达标",
            "/grill-me" to "通过多轮交互问答卡确认设计分歧",
            "/teamwork" to "启动多智能体 Swarm 协同任务",
            "/compact" to "压缩当前会话上下文",
            "/schedule" to "创建定时自动化任务",
            "/browser" to "唤起内置浏览器子智能体操作网页"
        )
        showRoundedBottomSheet("/ Antigravity 斜杠指令") { body ->
            for ((cmd, desc) in cmds) {
                body.addView(TextView(this).apply {
                    text = "$cmd  ·  $desc"
                    setBackgroundResource(R.drawable.bg_surface2_18)
                    setTextColor(getColor(R.color.agy_accent_text))
                    textSize = 12f
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                    setOnClickListener {
                        val existing = composerEditText.text?.toString().orEmpty().replace(Regex("^/\\S*\\s*"), "")
                        composerEditText.setText("$cmd $existing")
                        composerEditText.setSelection(composerEditText.text?.length ?: 0)
                        if (cmd == "/plan") setComposerMode("plan")
                        activeSheet?.dismiss()
                        composerEditText.requestFocus()
                    }
                })
            }
        }
    }

    private fun showWorkspaceNewConvSheet() {
        showRoundedBottomSheet("选择工作区目录新建对话") { body ->
            val pathInput = EditText(this).apply {
                hint = "输入电脑工作区目录 (例如 d:\\Project)"
                setBackgroundResource(R.drawable.bg_pill_surface2)
                setTextColor(getColor(R.color.agy_text))
                setHintTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                typeface = android.graphics.Typeface.MONOSPACE
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            body.addView(pathInput)
            body.addView(pillAction("使用该目录新建对话", R.drawable.bg_pill_accent, R.color.agy_on_primary, 0f, 0) {
                val dir = pathInput.text?.toString().orEmpty().trim()
                if (dir.isNotEmpty()) {
                    SecureConfigStore.addSavedWorkspace(this, dir)
                    activeSheet?.dismiss()
                    AgyWebBridge.startNewConversation(webView, dir)
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8); bottomMargin = dp(8) }
            })

            for (ws in SecureConfigStore.loadSavedWorkspaces(this)) {
                body.addView(TextView(this).apply {
                    text = "📁  $ws"
                    setBackgroundResource(R.drawable.bg_surface2_18)
                    setTextColor(getColor(R.color.agy_text))
                    textSize = 12f
                    typeface = android.graphics.Typeface.MONOSPACE
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                    setOnClickListener {
                        activeSheet?.dismiss()
                        AgyWebBridge.startNewConversation(webView, ws)
                    }
                })
            }

            body.addView(pillAction("💬 发起独立对话 (不绑定目录)", R.drawable.bg_pill_surface2, R.color.agy_text, 0f, 0) {
                activeSheet?.dismiss()
                AgyWebBridge.startNewConversation(webView, "outside-of-project")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            })
        }
    }

    private fun showConversationActionsSheet() {
        val route = bridgeSnapshot.route
        val isPinned = SecureConfigStore.loadPinnedSessionIds(this).contains(route)

        showRoundedBottomSheet("会话操作") { body ->
            val grid = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            grid.addView(pillAction("🔍 会话内查找", R.drawable.bg_pill_surface2, R.color.agy_text, 1f, 0) {
                activeSheet?.dismiss()
                openFindBar()
            })
            grid.addView(pillAction(if (isPinned) "📌 取消置顶" else "📌 置顶会话", R.drawable.bg_pill_surface2, R.color.agy_text, 1f, dp(8)) {
                SecureConfigStore.togglePinnedSession(this, route)
                activeSheet?.dismiss()
                renderWorkspaceHeader()
                showToast(if (isPinned) "已取消置顶" else "已置顶该会话")
            })
            body.addView(grid)

            val grid2 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            grid2.addView(pillAction("✏️ 重命名", R.drawable.bg_pill_surface2, R.color.agy_text, 1f, 0) {
                activeSheet?.dismiss()
                AgyWebBridge.triggerConvAction(webView, "rename")
            })
            grid2.addView(pillAction("🔗 复制会话链接", R.drawable.bg_pill_surface2, R.color.agy_text, 1f, dp(8)) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val share = "agy://${route.trimStart('/')}"
                cm.setPrimaryClip(ClipData.newPlainText("Antigravity Session", share))
                activeSheet?.dismiss()
                showToast("已复制深链: $share")
            })
            body.addView(grid2)

            body.addView(pillAction("🗑️ 删除当前会话", R.drawable.bg_pill_red_soft, R.color.agy_error, 0f, 0) {
                activeSheet?.dismiss()
                AgyWebBridge.triggerConvAction(webView, "delete")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            })
        }
    }

    private fun showWorkbenchSheet() {
        showRoundedBottomSheet("工作台（产物 · Diff · 预览 · 后台）") { body ->
            val tabRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundResource(R.drawable.bg_pill_surface2)
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            val tabs = listOf("artifacts" to "📄 产物", "diff" to "± Diff", "preview" to "🌐 端口/Swarm", "tasks" to "💻 后台")
            tabs.forEach { (id, label) ->
                val act = activeWorkbenchTab == id
                tabRow.addView(TextView(this).apply {
                    text = label
                    gravity = Gravity.CENTER
                    setBackgroundResource(if (act) R.drawable.bg_pill_surface else 0)
                    setTextColor(getColor(if (act) R.color.agy_text else R.color.agy_text_muted))
                    textSize = 11f
                    setPadding(dp(4), dp(7), dp(4), dp(7))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        activeWorkbenchTab = id
                        showWorkbenchSheet()
                    }
                })
            }
            body.addView(tabRow)

            val spacerParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }

            when (activeWorkbenchTab) {
                "artifacts" -> {
                    if (bridgeSnapshot.artifacts.isEmpty()) {
                        body.addView(TextView(this).apply {
                            text = "当前对话流暂无检测到独立产物标签，可在对话产生文档或计划卡片后在此快速打开并添加 💬 批注。"
                            setTextColor(getColor(R.color.agy_text_muted))
                            textSize = 12f
                            layoutParams = spacerParams
                        })
                    } else {
                        for (art in bridgeSnapshot.artifacts) {
                            val row = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setBackgroundResource(R.drawable.bg_surface2_18)
                                setPadding(dp(12), dp(10), dp(12), dp(10))
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { topMargin = dp(8) }
                            }
                            row.addView(TextView(this).apply {
                                text = art.title
                                setTextColor(getColor(R.color.agy_text))
                                textSize = 12f
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                                setOnClickListener {
                                    activeSheet?.dismiss()
                                    AgyWebBridge.openArtifact(webView, art.index)
                                }
                            })
                            row.addView(TextView(this).apply {
                                text = "💬 批注"
                                setBackgroundResource(R.drawable.bg_pill_surface)
                                setTextColor(getColor(R.color.agy_accent_text))
                                textSize = 11f
                                setPadding(dp(10), dp(5), dp(10), dp(5))
                                setOnClickListener {
                                    addComposerChip("💬 批注: ${art.title}")
                                    activeSheet?.dismiss()
                                    composerEditText.requestFocus()
                                    showToast("已挂载批注上下文")
                                }
                            })
                            body.addView(row)
                        }
                    }
                }

                "diff" -> {
                    body.addView(TextView(this).apply {
                        text = "快速查看或要求智能体总结当前工作区代码变更 Diff："
                        setTextColor(getColor(R.color.agy_text_2))
                        textSize = 12f
                        layoutParams = spacerParams
                    })
                    body.addView(pillAction("让 Antigravity 展示 git diff 摘要", R.drawable.bg_pill_accent, R.color.agy_on_primary, 0f, 0) {
                        activeSheet?.dismiss()
                        AgyWebBridge.sendMessage(webView, "请用简洁移动端格式列出当前工作区最近改动的文件与关键 diff。")
                    }.apply {
                        layoutParams = spacerParams
                    })
                }

                "preview" -> {
                    body.addView(TextView(this).apply {
                        text = "本地端口代理探测 (/__agy/api/loopback-fetch)"
                        setTextColor(getColor(R.color.agy_text_2))
                        textSize = 12f
                        layoutParams = spacerParams
                    })
                    val portInput = EditText(this).apply {
                        setText("5173")
                        inputType = InputType.TYPE_CLASS_NUMBER
                        hint = "桌面端口 (如 5173 / 3000 / 8080)"
                        setBackgroundResource(R.drawable.bg_pill_surface2)
                        setTextColor(getColor(R.color.agy_text))
                        textSize = 12f
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(8) }
                    }
                    body.addView(portInput)

                    val resultBox = TextView(this).apply {
                        setBackgroundResource(R.drawable.bg_code_16)
                        setTextColor(getColor(R.color.agy_text_2))
                        textSize = 11f
                        typeface = android.graphics.Typeface.MONOSPACE
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        visibility = View.GONE
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(8) }
                    }

                    body.addView(pillAction("抓取桌面 localhost 服务预览", R.drawable.bg_pill_accent, R.color.agy_on_primary, 0f, 0) {
                        val port = portInput.text?.toString()?.trim()?.toIntOrNull() ?: 5173
                        lifecycleScope.launch {
                            AgyApiClient.fetchLoopbackPreview(currentState, port, "/").onSuccess { res ->
                                resultBox.visibility = View.VISIBLE
                                resultBox.text = if (res.noListener) {
                                    "桌面端 127.0.0.1:$port 当前未启动监听服务。"
                                } else {
                                    "HTTP ${res.statusCode} (${res.contentType})\n\n${res.bodyText.take(600)}"
                                }
                            }.onFailure { err ->
                                showToast(err.message ?: "探测失败")
                            }
                        }
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(8) }
                    })
                    body.addView(resultBox)
                }

                "tasks" -> {
                    body.addView(TextView(this).apply {
                        text = "向桌面智能体查询后台任务与 Swarm 状态："
                        setTextColor(getColor(R.color.agy_text_2))
                        textSize = 12f
                        layoutParams = spacerParams
                    })
                    body.addView(pillAction("查询当前后台任务与 Subagents 状态", R.drawable.bg_pill_accent, R.color.agy_on_primary, 0f, 0) {
                        activeSheet?.dismiss()
                        AgyWebBridge.sendMessage(webView, "请列出当前所有运行中或已完成的后台任务、终端进程和 subagents 状态。")
                    }.apply {
                        layoutParams = spacerParams
                    })
                }
            }
        }
    }

    // ================= UPLOADS & DEEP LINKS & HELPERS =================
    private fun uploadPickedUris(uris: List<Uri>) {
        val ws = bridgeSnapshot.workspace.ifBlank {
            SecureConfigStore.loadSavedWorkspaces(this).firstOrNull().orEmpty()
        }
        lifecycleScope.launch {
            uploadProgressRow.visibility = View.VISIBLE
            for (uri in uris) {
                val name = resolveFileName(uri)
                uploadProgressText.text = "正在流式上传 $name..."
                uploadProgressPct.text = "0%"
                val res = AgyApiClient.uploadStream(this@MainActivity, currentState, uri, name, ws) { pct ->
                    uploadProgressPct.text = "$pct%"
                }
                res.onSuccess { uploaded ->
                    val ref = uploaded.relativePath.ifBlank { uploaded.fullPath }.ifBlank { uploaded.fileName }
                    addComposerChip("@$ref")
                    showToast("已上传：${uploaded.fileName}")
                }.onFailure { err ->
                    showToast(err.message ?: "上传失败")
                }
            }
            uploadProgressRow.visibility = View.GONE
        }
    }

    private fun attachClipboardSnippet() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        val txt = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        if (txt.isBlank()) {
            showToast("剪贴板为空")
            return
        }
        if (txt.length <= 240) {
            val cur = composerEditText.text?.toString().orEmpty()
            composerEditText.setText(if (cur.isEmpty()) txt else "$cur\n$txt")
            composerEditText.setSelection(composerEditText.text?.length ?: 0)
            showToast("已粘贴到输入框")
            return
        }
        val ws = bridgeSnapshot.workspace.ifBlank {
            SecureConfigStore.loadSavedWorkspaces(this).firstOrNull().orEmpty()
        }
        lifecycleScope.launch {
            uploadProgressRow.visibility = View.VISIBLE
            uploadProgressText.text = "正在上传剪贴板片段..."
            uploadProgressPct.text = "20%"
            val res = AgyApiClient.uploadBytes(
                state = currentState,
                bytes = txt.toByteArray(Charsets.UTF_8),
                fileName = "clipboard-${System.currentTimeMillis() / 1000}.txt",
                projectPath = ws
            ) { pct ->
                uploadProgressPct.text = "$pct%"
            }
            uploadProgressRow.visibility = View.GONE
            res.onSuccess { uploaded ->
                val ref = uploaded.relativePath.ifBlank { uploaded.fileName }
                addComposerChip("@$ref")
                showToast("长剪贴板已上传为工作区文件")
            }.onFailure { err ->
                showToast(err.message ?: "剪贴板上传失败")
            }
        }
    }

    private fun launchCameraUpload() {
        val dir = File(cacheDir, ".").apply { mkdirs() }
        val photoFile = File.createTempFile("agy_cam_", ".jpg", dir)
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", photoFile)
        pendingCameraUri = uri
        runCatching {
            cameraLauncher.launch(uri)
        }.onFailure {
            pendingCameraUri = null
            showToast("未找到可用系统相机应用")
        }
    }

    private fun resolveFileName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val v = cursor.getString(idx)
                    if (!v.isNullOrBlank()) return v
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "upload-${System.currentTimeMillis()}.bin"
    }

    private fun refreshGoogleSignInStatus() {
        if (!currentState.isRunning || currentState.socksPort <= 0) return
        lifecycleScope.launch {
            AgyApiClient.getSignInStatus(currentState).onSuccess { status ->
                cachedGoogleSignedIn = status.signedIn
            }
        }
    }

    private fun openFindBar() {
        inChatFindBar.visibility = View.VISIBLE
        inChatFindInput.requestFocus()
    }

    private fun closeFindBar() {
        inChatFindBar.visibility = View.GONE
        inChatFindInput.setText("")
        webView.clearMatches()
    }

    private fun handleDeepLinkIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        handleDeepLinkUri(uri)
    }

    private fun handleDeepLinkUri(uri: Uri) {
        if (uri.scheme?.lowercase() != "agy") return
        val host = uri.host?.lowercase().orEmpty()
        if (host == "settings") {
            showPcSwitcherSheet()
            return
        }
        val segments = mutableListOf<String>()
        if (host.isNotEmpty()) segments.add(host)
        uri.pathSegments.filter { it.isNotEmpty() }.forEach { segments.add(it) }
        val combined = "/" + segments.joinToString("/")
        if (combined == "/") return

        if (currentState.isRunning && currentState.socksPort > 0 && appliedProxyPort == currentState.socksPort) {
            webView.loadUrl(currentState.targetUrl.trimEnd('/') + combined)
        } else {
            pendingDeepLinkPath = combined
        }
    }

    private fun openExternalUri(uri: Uri) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
    }

    private fun showToast(message: String) {
        topToastText.text = message
        topToastText.visibility = View.VISIBLE
        toastHideJob?.cancel()
        toastHideJob = lifecycleScope.launch {
            delay(2400L)
            topToastText.visibility = View.GONE
        }
    }

    private fun pillAction(
        label: String,
        bgRes: Int,
        textColorRes: Int,
        weight: Float,
        marginStartPx: Int,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setBackgroundResource(bgRes)
            setTextColor(getColor(textColorRes))
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = if (weight > 0f) {
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight).apply {
                    marginStart = marginStartPx
                }
            } else {
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = marginStartPx }
            }
            setOnClickListener { onClick() }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
