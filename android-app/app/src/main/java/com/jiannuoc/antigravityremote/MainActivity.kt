package com.jiannuoc.antigravityremote

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.SystemClock
import android.provider.OpenableColumns
import android.security.KeyChain
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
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
import android.widget.Space
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebSettingsCompat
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

    private data class AgentPreset(
        val id: String,
        val name: String,
        val short: String,
        val scope: String,
        val desc: String
    )

    // Root swipe-enabled container
    private lateinit var rootContainer: EdgeDrawerLayout

    // Layer 1: Login views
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
    private lateinit var btnOpenAuxPane: FrameLayout
    private lateinit var auxPaneBadge: TextView
    private lateinit var btnOpenConvMore: TextView

    private lateinit var inChatFindBar: LinearLayout
    private lateinit var inChatFindInput: EditText
    private lateinit var inChatFindCount: TextView
    private lateinit var btnFindNext: TextView
    private lateinit var btnCloseFindBar: TextView

    private lateinit var webView: WebView
    private lateinit var nativeEmptyHomeView: NestedScrollView
    private lateinit var emptyHomeTitle: TextView
    private lateinit var emptyHomeSubtitle: TextView
    private lateinit var emptyHomeSuggestionsContainer: LinearLayout
    private lateinit var nativeChatScrollView: NestedScrollView
    private lateinit var btnLoadOlderMessages: TextView
    private lateinit var nativeChatTimelineContainer: LinearLayout
    private lateinit var nativeStreamingFooter: LinearLayout
    private lateinit var nativeStreamingStatusText: TextView
    private lateinit var nativeLoadingStateCard: LinearLayout
    private lateinit var nativeLoadingStateText: TextView
    private lateinit var streamLoadingBar: ProgressBar
    private lateinit var streamErrorCard: LinearLayout
    private lateinit var streamErrorMessage: TextView
    private lateinit var btnRetryStream: TextView
    private lateinit var btnErrorSwitchPc: TextView

    private lateinit var approvalDockContainer: LinearLayout
    private lateinit var newConvContextBar: LinearLayout
    private lateinit var btnCtxProject: TextView
    private lateinit var btnCtxBranch: TextView
    private lateinit var txtCtxWorkspaceMode: TextView
    private lateinit var uploadProgressRow: LinearLayout
    private lateinit var uploadProgressText: TextView
    private lateinit var uploadProgressPct: TextView
    private lateinit var composerChipsScroll: HorizontalScrollView
    private lateinit var composerChipsContainer: LinearLayout
    private lateinit var composerEditText: EditText
    private lateinit var btnToggleAttach: TextView
    private lateinit var btnOpenModelSheet: TextView
    private lateinit var btnActiveAgentChip: TextView
    private lateinit var btnOpenPolicySheet: TextView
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
    private lateinit var drawerRootView: LinearLayout
    private lateinit var drawerSearchInput: EditText
    private lateinit var btnDrawerNewConv: TextView
    private lateinit var drawerMainContainer: LinearLayout
    private lateinit var btnNavAutomations: TextView
    private lateinit var btnNavExtensions: TextView
    private lateinit var btnNavSettings: TextView
    private lateinit var drawerSubView: LinearLayout
    private lateinit var btnDrawerSubBack: TextView
    private lateinit var drawerSubTitle: TextView
    private lateinit var drawerSubContainer: LinearLayout
    private lateinit var topToastText: TextView

    // Live Backend & UI State
    private var currentState = TunnelState()
    private var bridgeSnapshot = WebBridgeSnapshot()
    private var remoteUserStatus: RemoteUserStatus? = null
    private var remoteSidecars: List<RemoteSidecarInfo> = emptyList()
    private var isSyncingModels = false
    private var appliedProxyPort = 0
    private var pendingDeepLinkPath: String? = null
    private var mainFrameHadError = false
    private var passwordVisible = false

    private var selectedModelId = ""
    private var selectedModelLabel = ""
    private var selectedEffort = "High" // Internal RPC key: "Low" | "Medium" | "High"
    private var selectedPolicy = "Auto" // "Auto" | "Confirm" | "Turbo"
    private var selectedAgentId = "default"
    private var draftNewConvProjectPath: String = ""
    private var draftNewConvBranch: String = "main"

    private var drawerFilterQuery = ""
    private var projectSortBy = "last_updated" // "last_updated" | "last_user_prompt"
    private val collapsedProjects = mutableSetOf<String>()
    private var activeDrawerSubView: String? = null // null | "automations" | "extensions"

    private val selectedChips = mutableListOf<String>()
    private var pendingAskSelectedIndices = mutableSetOf(0)
    private var lastAskKey = ""
    private var oauthDraftUrl = ""
    private var cachedGoogleSignedIn: Boolean? = null

    private var expandedRulePath: String? = null
    private var expandedRuleContent: String = ""

    private var isDraftNewConversation = true
    private var activeCascadeId = ""
    private var activeConversationTitleHint = ""
    private var optimisticPendingUserText: String? = null
    private val expandedStepTurnIds = mutableSetOf<String>()
    private var lastRenderedTimelineSignature = ""
    private var isNearBottom = true
    private var inChatSearchQuery = ""
    private val inChatMatchTurnViews = mutableListOf<View>()
    private var inChatCurrentMatchIdx = 0
    private val projectBranchesMap = LinkedHashMap<String, List<String>>()
    private val fetchingBranchesFor = mutableSetOf<String>()
    private var remoteHomeDirPath = ""

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingCameraUri: Uri? = null
    private var activeSheet: BottomSheetDialog? = null
    private var toastHideJob: Job? = null
    private var pauseJob: Job? = null
    private var lastStoppedAtMs: Long = 0L
    private var isPausedForBg = false

    private val builtinAgents = listOf(
        AgentPreset("default", "默认主智能体", "默认", "内置", "全能力通用编码、调试与项目重构"),
        AgentPreset("research", "代码调研智能体", "调研", "内置", "只读全局检索代码架构与调用链"),
        AgentPreset("browser", "浏览器交互智能体", "浏览器", "内置", "自动操控内置浏览器验证页面交互"),
        AgentPreset("firestore-rules-author", "安全规则专家", "安全规则", "工作区", "专注数据库权限与安全规则审查编写")
    )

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
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView)?.let { controller ->
            controller.isAppearanceLightStatusBars = true
            controller.isAppearanceLightNavigationBars = true
        }

        setContentView(R.layout.activity_main)
        bindViews()
        setupEdgeToEdgeInsets()
        setupLoginInteractions()
        setupWorkspaceInteractions()
        configureWebView()
        setupBackNavigation()
        handleDeepLinkIntent(intent)

        draftNewConvProjectPath = SecureConfigStore.loadSavedWorkspaces(this).firstOrNull().orEmpty()

        lifecycleScope.launch {
            if (TunnelRepository.hasSavedConfig(this@MainActivity)) {
                val started = TunnelRepository.startSaved(this@MainActivity)
                if (started.hasConfig && started.socksPort > 0) {
                    renderTunnelState(started, loadWeb = true)
                    refreshDesktopBackendData()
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
                refreshDesktopBackendData()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        CookieManager.getInstance().flush()
        lastStoppedAtMs = SystemClock.elapsedRealtime()
        pauseJob?.cancel()
        pauseJob = lifecycleScope.launch {
            while (true) {
                delay(60_000L)
                if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    continue
                }
                TunnelRepository.pauseForBackground()
                isPausedForBg = true
                break
            }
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
        btnOpenAuxPane = findViewById(R.id.btnOpenAuxPane)
        auxPaneBadge = findViewById(R.id.auxPaneBadge)
        btnOpenConvMore = findViewById(R.id.btnOpenConvMore)

        inChatFindBar = findViewById(R.id.inChatFindBar)
        inChatFindInput = findViewById(R.id.inChatFindInput)
        inChatFindCount = findViewById(R.id.inChatFindCount)
        btnFindNext = findViewById(R.id.btnFindNext)
        btnCloseFindBar = findViewById(R.id.btnCloseFindBar)

        webView = findViewById(R.id.webView)
        nativeEmptyHomeView = findViewById(R.id.nativeEmptyHomeView)
        emptyHomeTitle = findViewById(R.id.emptyHomeTitle)
        emptyHomeSubtitle = findViewById(R.id.emptyHomeSubtitle)
        emptyHomeSuggestionsContainer = findViewById(R.id.emptyHomeSuggestionsContainer)
        nativeChatScrollView = findViewById(R.id.nativeChatScrollView)
        btnLoadOlderMessages = findViewById(R.id.btnLoadOlderMessages)
        nativeChatTimelineContainer = findViewById(R.id.nativeChatTimelineContainer)
        nativeStreamingFooter = findViewById(R.id.nativeStreamingFooter)
        nativeStreamingStatusText = findViewById(R.id.nativeStreamingStatusText)
        nativeLoadingStateCard = findViewById(R.id.nativeLoadingStateCard)
        nativeLoadingStateText = findViewById(R.id.nativeLoadingStateText)
        streamLoadingBar = findViewById(R.id.streamLoadingBar)
        streamErrorCard = findViewById(R.id.streamErrorCard)
        streamErrorMessage = findViewById(R.id.streamErrorMessage)
        btnRetryStream = findViewById(R.id.btnRetryStream)
        btnErrorSwitchPc = findViewById(R.id.btnErrorSwitchPc)

        approvalDockContainer = findViewById(R.id.approvalDockContainer)
        newConvContextBar = findViewById(R.id.newConvContextBar)
        btnCtxProject = findViewById(R.id.btnCtxProject)
        btnCtxBranch = findViewById(R.id.btnCtxBranch)
        txtCtxWorkspaceMode = findViewById(R.id.txtCtxWorkspaceMode)
        uploadProgressRow = findViewById(R.id.uploadProgressRow)
        uploadProgressText = findViewById(R.id.uploadProgressText)
        uploadProgressPct = findViewById(R.id.uploadProgressPct)
        composerChipsScroll = findViewById(R.id.composerChipsScroll)
        composerChipsContainer = findViewById(R.id.composerChipsContainer)
        composerEditText = findViewById(R.id.composerEditText)
        btnToggleAttach = findViewById(R.id.btnToggleAttach)
        btnOpenModelSheet = findViewById(R.id.btnOpenModelSheet)
        btnActiveAgentChip = findViewById(R.id.btnActiveAgentChip)
        btnOpenPolicySheet = findViewById(R.id.btnOpenPolicySheet)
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
        drawerRootView = findViewById(R.id.drawerRootView)
        drawerSearchInput = findViewById(R.id.drawerSearchInput)
        btnDrawerNewConv = findViewById(R.id.btnDrawerNewConv)
        drawerMainContainer = findViewById(R.id.drawerMainContainer)
        btnNavAutomations = findViewById(R.id.btnNavAutomations)
        btnNavExtensions = findViewById(R.id.btnNavExtensions)
        btnNavSettings = findViewById(R.id.btnNavSettings)
        drawerSubView = findViewById(R.id.drawerSubView)
        btnDrawerSubBack = findViewById(R.id.btnDrawerSubBack)
        drawerSubTitle = findViewById(R.id.drawerSubTitle)
        drawerSubContainer = findViewById(R.id.drawerSubContainer)
        topToastText = findViewById(R.id.topToastText)

        // Size drawer cleanly to 84% of phone screen width (capped at 340dp)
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
                    rootContainer.isDrawerOpen && drawerSubView.visibility == View.VISIBLE -> closeDrawerSubView(true)
                    rootContainer.isDrawerOpen -> closeDrawer()
                    inChatFindBar.visibility == View.VISIBLE -> closeFindBar()
                    attachTrayGrid.visibility == View.VISIBLE -> attachTrayGrid.visibility = View.GONE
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
                    refreshDesktopBackendData()
                    showToast("已连接桌面端：${currentPcDisplayName(state)}")
                } else {
                    loginErrorText.text = state.lastError ?: "登录失败，请检查账号密码或协调服务器地址。"
                    loginErrorText.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun setupWorkspaceInteractions() {
        rootContainer.attachViews(
            workspace = workspaceScreen,
            overlay = drawerOverlay,
            scrim = drawerScrim,
            panel = drawerPanel
        ) { opened ->
            if (!opened) closeDrawerSubView(animate = false)
        }
        rootContainer.onWillDragOpen = {
            renderDrawerMeta()
            renderDrawerRoot()
        }

        btnOpenDrawer.setOnClickListener { openDrawer(null) }
        btnCloseDrawer.setOnClickListener { closeDrawer() }
        drawerAccountSubtitle.setOnClickListener {
            closeDrawer()
            showPcSwitcherSheet()
        }

        drawerSearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                drawerFilterQuery = s?.toString().orEmpty()
                renderDrawerRoot()
            }
        })
        btnDrawerNewConv.setOnClickListener {
            startNewConversationAndClose("", "")
        }
        btnNavAutomations.setOnClickListener { openDrawerSubView("automations") }
        btnNavExtensions.setOnClickListener { openDrawerSubView("extensions") }
        btnNavSettings.setOnClickListener {
            closeDrawer()
            showPcSwitcherSheet()
        }
        btnDrawerSubBack.setOnClickListener { closeDrawerSubView(true) }

        headerTitleArea.setOnClickListener { showConversationActionsSheet() }
        btnOpenConvMore.setOnClickListener { showConversationActionsSheet() }
        btnPcSelector.setOnClickListener { showPcSwitcherSheet() }
        btnOpenAuxPane.setOnClickListener { showAuxPaneSheet() }

        btnRetryStream.setOnClickListener {
            streamErrorCard.visibility = View.GONE
            lifecycleScope.launch {
                val refreshed = TunnelRepository.refreshOnForeground(this@MainActivity)
                renderTunnelState(refreshed, loadWeb = true)
                refreshDesktopBackendData()
            }
        }
        btnErrorSwitchPc.setOnClickListener { showPcSwitcherSheet() }

        // Native chat scroller & load-older-messages trigger
        nativeChatScrollView.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { v, _, scrollY, _, _ ->
                val child = v.getChildAt(0)
                if (child != null) {
                    val dist = child.height - (v.height + scrollY)
                    isNearBottom = dist <= dp(96)
                }
            }
        )
        btnLoadOlderMessages.setOnClickListener {
            AgyWebBridge.loadOlderMessages(webView)
            showToast("正在加载更早的消息记录...")
        }

        // Native In-chat find bar
        inChatFindInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                inChatSearchQuery = s?.toString().orEmpty()
                inChatCurrentMatchIdx = 0
                renderNativeMiddleArea(force = true)
                jumpToFindMatch(0)
            }
        })
        inChatFindInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                jumpToNextFindMatch()
                true
            } else false
        }
        btnFindNext.setOnClickListener { jumpToNextFindMatch() }
        btnCloseFindBar.setOnClickListener { closeFindBar() }

        // Adapted Native Composer controls (Project/Branch, Dynamic Model/Effort/Agent, Approval Policy)
        btnCtxProject.setOnClickListener { showCtxProjectPickerSheet() }
        btnCtxBranch.setOnClickListener { showCtxBranchPickerSheet() }
        btnOpenModelSheet.setOnClickListener { showModelAndAgentSheet() }
        btnActiveAgentChip.setOnClickListener { showModelAndAgentSheet() }
        btnOpenPolicySheet.setOnClickListener { showPolicySheet() }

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
                showToast("已中止当前生成")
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
            loadWithOverviewMode = false
            userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
        }
        webView.setInitialScale(100)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, false)
        }

        AgyWebBridge.installDocumentStart(webView)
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
                    refreshDesktopBackendData()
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
                showStreamError("$desc (错误码 ${error?.errorCode ?: -1})")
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
                showStreamError("安全证书校验失败 (${error?.primaryError ?: -1})。请检查服务端根证书或重新登录账号。")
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
        val ready = state.hasConfig && state.socksPort > 0
        rootContainer.isSwipeEnabled = ready

        if (!ready) {
            rootContainer.closeDrawer(animate = false)
            workspaceScreen.visibility = View.GONE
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
        renderComposerState()
        renderNativeMiddleArea(force = true)

        try {
            ensureWebViewProxy(state.socksPort)
            if (loadWeb || webView.url.isNullOrBlank() || webView.url == "about:blank") {
                webView.loadUrl(buildTargetLoadUrl(state))
            }
        } catch (t: Throwable) {
            showStreamError(t.message ?: "无法初始化内置加密隧道代理")
        }
    }

    private suspend fun ensureWebViewProxy(port: Int) {
        if (appliedProxyPort == port) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            throw IllegalStateException("系统 Android System WebView 版本过低，不支持应用内代理。")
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

    // ================= LIVE DESKTOP BACKEND SYNC =================
    private fun refreshDesktopBackendData(forceToast: Boolean = false, onDone: (() -> Unit)? = null) {
        if (!currentState.isRunning || currentState.socksPort <= 0) {
            onDone?.invoke()
            return
        }
        isSyncingModels = true
        lifecycleScope.launch {
            AgyApiClient.fetchUserStatus(currentState).onSuccess { status ->
                remoteUserStatus = status
                reconcileSelectedModel(status.models)
            }
            AgyApiClient.fetchSidecars(currentState).onSuccess { list ->
                remoteSidecars = list
            }
            AgyApiClient.fetchLocalUserInfo(currentState).onSuccess { info ->
                if (info.homeDirPath.isNotBlank()) {
                    remoteHomeDirPath = info.homeDirPath
                }
            }
            AgyApiClient.getSignInStatus(currentState).onSuccess { status ->
                cachedGoogleSignedIn = status.signedIn
                if (status.needsSignIn && bridgeSnapshot.blocker == null) {
                    showToast("桌面端 Google 账号未登录，请在右上角电脑面板重新授权")
                }
            }
            isSyncingModels = false
            AgyWebBridge.refreshSnapshot(webView)
            ensureGitBranchesFetched()
            renderWorkspaceHeader()
            renderComposerState()
            renderNativeMiddleArea()
            if (forceToast) {
                val count = availableModels().size
                showToast(if (count > 0) "已同步桌面端 $count 个可用模型" else "已刷新桌面端连接状态")
            }
            onDone?.invoke()
        }
    }

    private fun ensureGitBranchesFetched() {
        if (!currentState.isRunning || currentState.socksPort <= 0) return
        val candidates = mergedProjects().filter { it.path.isNotBlank() }
        for (proj in candidates) {
            val key = proj.path.trim().lowercase()
            if (projectBranchesMap.containsKey(key) || !fetchingBranchesFor.add(key)) continue
            lifecycleScope.launch {
                try {
                    AgyApiClient.fetchGitBranches(currentState, proj.path).onSuccess { branches ->
                        if (branches.isNotEmpty()) {
                            projectBranchesMap[key] = branches
                            if (draftNewConvProjectPath.equals(proj.path, ignoreCase = true) &&
                                (draftNewConvBranch.isBlank() || !branches.contains(draftNewConvBranch))
                            ) {
                                draftNewConvBranch = branches.first()
                            }
                            renderComposerState()
                            if (rootContainer.isDrawerOpen && activeDrawerSubView == null) {
                                renderDrawerRoot()
                            }
                        }
                    }
                } finally {
                    fetchingBranchesFor.remove(key)
                }
            }
        }
    }

    private fun availableModels(): List<RemoteModelGroup> {
        val rpcModels = remoteUserStatus?.models.orEmpty()
        if (rpcModels.isNotEmpty()) return rpcModels
        return bridgeSnapshot.modelsFromStore
    }

    private fun activeModelGroup(): RemoteModelGroup? {
        val list = availableModels()
        if (list.isEmpty()) return null
        return list.firstOrNull { it.id == selectedModelId || it.label.equals(selectedModelLabel, ignoreCase = true) }
            ?: list.first()
    }

    private fun reconcileSelectedModel(models: List<RemoteModelGroup>) {
        if (models.isEmpty()) return
        val match = models.firstOrNull { it.id == selectedModelId || it.label.equals(selectedModelLabel, ignoreCase = true) }
            ?: models.first()
        selectedModelId = match.id
        selectedModelLabel = match.label
        if (!match.supportedEfforts.contains(selectedEffort)) {
            selectedEffort = match.defaultEffort
        }
    }

    private fun applyBridgeSnapshot(snap: WebBridgeSnapshot) {
        bridgeSnapshot = snap

        if (snap.homeDir.isNotBlank() && remoteHomeDirPath.isBlank()) {
            remoteHomeDirPath = snap.homeDir
        }
        if (snap.cascadeId.isNotBlank()) {
            activeCascadeId = snap.cascadeId
            isDraftNewConversation = false
            activeConversationTitleHint = ""
        } else if (snap.turns.isNotEmpty() || snap.userMessageCount > 0) {
            isDraftNewConversation = false
        }
        val pendingText = optimisticPendingUserText
        if (pendingText != null) {
            val headNeedle = pendingText.trim().take(24)
            val committed = snap.turns.any {
                it.role == "user" && (headNeedle.isEmpty() || it.text.contains(headNeedle))
            }
            if (committed || (snap.cascadeId.isNotBlank() && snap.turns.isNotEmpty())) {
                optimisticPendingUserText = null
            }
        }

        if (snap.modelsFromStore.isNotEmpty() && remoteUserStatus?.models.isNullOrEmpty()) {
            reconcileSelectedModel(snap.modelsFromStore)
        }
        if (snap.activeModel.isNotBlank()) {
            selectedModelLabel = snap.activeModel
            availableModels().firstOrNull { it.label.equals(snap.activeModel, ignoreCase = true) }?.let {
                selectedModelId = it.id
            }
        }
        if (snap.activeEffort.isNotBlank()) {
            val low = snap.activeEffort.lowercase()
            selectedEffort = when {
                low.contains("low") || low.contains("fast") || low.contains("minimal") -> "Low"
                low.contains("med") -> "Medium"
                else -> "High"
            }
        }
        if (snap.activePolicy.isNotBlank()) {
            selectedPolicy = snap.activePolicy
        }
        if (snap.workspace.isNotBlank()) {
            draftNewConvProjectPath = snap.workspace
        }
        if (snap.branch.isNotBlank()) {
            draftNewConvBranch = snap.branch
        }
        if (snap.activeAgent.isNotBlank()) {
            allAvailableAgents().firstOrNull {
                it.id.equals(snap.activeAgent, ignoreCase = true) ||
                    it.name.equals(snap.activeAgent, ignoreCase = true)
            }?.let { selectedAgentId = it.id }
        }

        ensureGitBranchesFetched()
        renderWorkspaceHeader()
        renderApprovalDock()
        renderComposerState()
        renderNativeMiddleArea()
        if (rootContainer.isDrawerOpen && activeDrawerSubView == null) {
            renderDrawerMeta()
            renderDrawerRoot()
        }
    }

    private fun isNewConversationContext(): Boolean {
        if (optimisticPendingUserText != null) return false
        if (isDraftNewConversation) return true
        val r = bridgeSnapshot.route
        return (r == "/" || r.startsWith("/?")) &&
            bridgeSnapshot.turns.isEmpty() &&
            bridgeSnapshot.userMessageCount == 0 &&
            !bridgeSnapshot.isConversationLoading
    }

    private fun mergedProjects(): List<WebProjectSummary> {
        val map = LinkedHashMap<String, WebProjectSummary>()
        fun addProj(name: String, path: String, branches: List<String>) {
            val cleanPath = path.trim()
            val cleanName = name.ifBlank { cleanPath.substringAfterLast('\\').substringAfterLast('/') }
            if (cleanName.isBlank() && cleanPath.isBlank()) return
            if (cleanName == "outside-of-project" || cleanPath == "outside-of-project") return

            val key = (cleanPath.ifBlank { cleanName }).lowercase()
            var existingKey: String? = if (map.containsKey(key)) key else null
            if (existingKey == null && cleanPath.isBlank()) {
                existingKey = map.entries.firstOrNull {
                    it.value.name.equals(cleanName, ignoreCase = true)
                }?.key
            } else if (existingKey == null && cleanPath.isNotBlank() && map.containsKey(cleanName.lowercase())) {
                val moved = map.remove(cleanName.lowercase())
                if (moved != null) {
                    map[key] = moved.copy(id = cleanPath, path = cleanPath)
                    existingKey = key
                }
            }

            val cachedBranches = if (cleanPath.isNotBlank()) projectBranchesMap[cleanPath.lowercase()].orEmpty() else emptyList()
            val prev = existingKey?.let { map[it] }
            if (prev == null) {
                map[key] = WebProjectSummary(
                    id = cleanPath.ifBlank { cleanName },
                    name = cleanName,
                    path = cleanPath,
                    branches = (cachedBranches + branches).distinct().ifEmpty { listOf("main") }
                )
            } else {
                val mergedBranches = (cachedBranches + prev.branches + branches).distinct()
                map[existingKey!!] = prev.copy(
                    path = prev.path.ifBlank { cleanPath },
                    name = prev.name.ifBlank { cleanName },
                    branches = mergedBranches.ifEmpty { listOf("main") }
                )
            }
        }

        bridgeSnapshot.projects.forEach { addProj(it.name, it.path, it.branches) }
        bridgeSnapshot.conversations.forEach { c ->
            if (c.projectName.isNotBlank() || c.projectPath.isNotBlank()) {
                addProj(c.projectName, c.projectPath, if (c.branch.isNotBlank()) listOf(c.branch) else emptyList())
            }
        }
        SecureConfigStore.loadSavedWorkspaces(this).forEach { ws ->
            addProj("", ws, listOf("main"))
        }
        return map.values.toList()
    }

    private fun allAvailableAgents(): List<AgentPreset> {
        val list = builtinAgents.toMutableList()
        bridgeSnapshot.agents.forEach { wa ->
            if (list.none { it.id.equals(wa.id, ignoreCase = true) || it.name.equals(wa.name, ignoreCase = true) }) {
                list.add(
                    AgentPreset(
                        id = wa.id,
                        name = wa.name,
                        short = wa.name.take(4),
                        scope = wa.scope,
                        desc = wa.description.ifBlank { "工作区自定义智能体" }
                    )
                )
            }
        }
        return list
    }

    private fun effortZh(effortKey: String): String = when (effortKey.lowercase()) {
        "low", "minimal", "fast" -> "低"
        "medium", "standard" -> "中"
        "high", "thinking", "deep" -> "高"
        else -> effortKey
    }

    private fun policyZh(policyKey: String): String = when (policyKey.lowercase()) {
        "confirm" -> "确认"
        "turbo" -> "极速"
        else -> "自动"
    }

    private fun blockerTypeZh(kind: String): String = when (kind) {
        "cmd" -> "命令待授权"
        "plan" -> "计划待确认"
        "ask" -> "等待回答"
        "oauth" -> "等待授权"
        else -> "待确认"
    }

    private fun currentPcDisplayName(state: TunnelState = currentState): String {
        val pc = state.pcs.firstOrNull { it.id == state.selectedPcId }
            ?: state.pcs.firstOrNull { it.online }
            ?: state.pcs.firstOrNull()
        return pc?.name?.ifBlank { pc.ip } ?: "桌面端"
    }

    private fun pcStatusLabel(): String {
        val pc = currentState.pcs.firstOrNull { it.id == currentState.selectedPcId } ?: currentState.pcs.firstOrNull()
        return when {
            pc == null -> "已连云端"
            pc.online && pc.lsReady -> "服务就绪"
            pc.online -> "电脑在线 · 启动中"
            else -> "电脑离线"
        }
    }

    private fun renderWorkspaceHeader() {
        val matchedConv = bridgeSnapshot.conversations.firstOrNull {
            it.active || (activeCascadeId.isNotBlank() && it.id == activeCascadeId)
        }
        val activeProj = mergedProjects().firstOrNull {
            val ws = bridgeSnapshot.workspace.ifBlank { draftNewConvProjectPath }
            it.path.equals(ws, ignoreCase = true) || it.name.equals(ws, ignoreCase = true)
        }
        val projDisplay = activeProj?.name
            ?: matchedConv?.projectName?.takeIf { it.isNotBlank() }
            ?: bridgeSnapshot.workspace.substringAfterLast('\\').substringAfterLast('/')

        headerSessionTitle.text = if (isDraftNewConversation && optimisticPendingUserText == null) {
            if (projDisplay.isNotBlank()) "新对话 · $projDisplay" else "Antigravity 会话"
        } else {
            bridgeSnapshot.title.takeIf { it.isNotBlank() && it != "Antigravity" }
                ?: matchedConv?.title?.takeIf { it.isNotBlank() }
                ?: activeConversationTitleHint.ifBlank { "Antigravity 会话" }
        }

        val statusLabel = pcStatusLabel()
        val branchDisplay = bridgeSnapshot.branch.ifBlank {
            if (projDisplay.isNotBlank()) draftNewConvBranch else ""
        }
        headerWorkspaceSubtitle.text = when {
            projDisplay.isNotBlank() && branchDisplay.isNotBlank() ->
                "$projDisplay · $branchDisplay · $statusLabel"
            projDisplay.isNotBlank() ->
                "$projDisplay · $statusLabel"
            else ->
                "独立对话 · $statusLabel"
        }

        headerPcName.text = currentPcDisplayName()
        val pinned = SecureConfigStore.loadPinnedSessionIds(this).contains(bridgeSnapshot.route)
        headerPinBadge.visibility = if (pinned) View.VISIBLE else View.GONE

        val auxCount = bridgeSnapshot.artifacts.size + bridgeSnapshot.bgTasks.size
        if (auxCount > 0) {
            auxPaneBadge.visibility = View.VISIBLE
            auxPaneBadge.text = auxCount.toString()
        } else {
            auxPaneBadge.visibility = View.GONE
        }

        if (bridgeSnapshot.blocker != null) {
            drawerPendingBadge.visibility = View.VISIBLE
            drawerPendingBadge.text = "1"
        } else {
            drawerPendingBadge.visibility = View.GONE
        }
    }

    private fun renderComposerState() {
        val isNew = isNewConversationContext()
        if (isNew) {
            newConvContextBar.visibility = View.VISIBLE
            val proj = mergedProjects().firstOrNull {
                it.path.equals(draftNewConvProjectPath, ignoreCase = true) ||
                    it.name.equals(draftNewConvProjectPath, ignoreCase = true)
            }
            if (proj != null) {
                btnCtxProject.text = "${proj.name} ▾"
                btnCtxBranch.visibility = View.VISIBLE
                val br = draftNewConvBranch.ifBlank { proj.branches.firstOrNull() ?: "main" }
                btnCtxBranch.text = "$br ▾"
                txtCtxWorkspaceMode.text = "本地工作区"
            } else {
                btnCtxProject.text = "独立对话 ▾"
                btnCtxBranch.visibility = View.GONE
                txtCtxWorkspaceMode.text = "未绑定目录"
            }
        } else {
            newConvContextBar.visibility = View.GONE
        }

        // Dynamic Model + Chinese Thinking Effort capsule
        val modelObj = activeModelGroup()
        val modelText = when {
            isSyncingModels && modelObj == null -> "正在同步模型..."
            modelObj != null -> "${modelObj.label} · ${effortZh(selectedEffort)} ▾"
            selectedModelLabel.isNotBlank() -> "$selectedModelLabel · ${effortZh(selectedEffort)} ▾"
            else -> "同步模型 ▾"
        }
        btnOpenModelSheet.text = modelText

        // Custom Agent chip (only shown in new conversation when non-default agent is chosen)
        val agObj = allAvailableAgents().firstOrNull { it.id == selectedAgentId }
        if (isNew && agObj != null && agObj.id != "default") {
            btnActiveAgentChip.visibility = View.VISIBLE
            btnActiveAgentChip.text = "@${agObj.short}"
        } else {
            btnActiveAgentChip.visibility = View.GONE
        }

        // Native Execution Policy pill (自动 / 确认 / 极速)
        btnOpenPolicySheet.text = "${policyZh(selectedPolicy)} ▾"
        btnOpenPolicySheet.setTextColor(
            getColor(
                when (selectedPolicy.lowercase()) {
                    "turbo" -> R.color.agy_amber
                    "confirm" -> R.color.agy_accent_text
                    else -> R.color.agy_text_2
                }
            )
        )

        // Send / Stop
        if (bridgeSnapshot.streaming) {
            btnSendOrStop.text = "■"
            btnSendOrStop.setBackgroundResource(R.drawable.bg_pill_red_soft)
            btnSendOrStop.setTextColor(getColor(R.color.agy_error))
        } else {
            btnSendOrStop.text = "↑"
            btnSendOrStop.setBackgroundResource(R.drawable.bg_pill_accent)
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
                    setBackgroundResource(R.drawable.bg_pill_surface)
                    setTextColor(getColor(R.color.agy_accent_text))
                    textSize = 11.5f
                    setPadding(dp(11), dp(5), dp(11), dp(5))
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

    private fun submitComposerMessage() {
        val rawText = composerEditText.text?.toString().orEmpty().trim()
        if (rawText.isEmpty() && selectedChips.isEmpty()) {
            showToast("请输入任务描述或引用上下文")
            return
        }
        val prefix = if (selectedChips.isNotEmpty()) selectedChips.joinToString(" ") + "\n" else ""
        val payload = prefix + rawText
        composerEditText.setText("")
        selectedChips.clear()
        attachTrayGrid.visibility = View.GONE
        optimisticPendingUserText = payload
        isDraftNewConversation = false
        isNearBottom = true
        renderWorkspaceHeader()
        renderComposerState()
        renderNativeMiddleArea(force = true)
        AgyWebBridge.sendMessage(webView, payload)
    }

    // ================= 100% NATIVE CENTER CONVERSATION & WELCOME RENDERER =================
    private fun renderNativeMiddleArea(force: Boolean = false) {
        val hasTurns = bridgeSnapshot.turns.isNotEmpty()
        val hasPending = !optimisticPendingUserText.isNullOrBlank()
        val showEmpty = !hasPending && (
            isDraftNewConversation ||
                (!hasTurns && !bridgeSnapshot.isConversationLoading && activeCascadeId.isBlank())
            )
        val showLoading = !showEmpty && !hasTurns && !hasPending

        if (showEmpty) {
            nativeEmptyHomeView.visibility = View.VISIBLE
            nativeChatScrollView.visibility = View.GONE
            nativeLoadingStateCard.visibility = View.GONE
            renderNativeEmptyHome()
            return
        }

        if (showLoading) {
            nativeEmptyHomeView.visibility = View.GONE
            nativeChatScrollView.visibility = View.GONE
            nativeLoadingStateCard.visibility = View.VISIBLE
            nativeLoadingStateText.text = if (activeConversationTitleHint.isNotBlank()) {
                "正在同步「${activeConversationTitleHint.take(18)}」..."
            } else {
                "正在同步对话记录..."
            }
            return
        }

        nativeEmptyHomeView.visibility = View.GONE
        nativeLoadingStateCard.visibility = View.GONE
        nativeChatScrollView.visibility = View.VISIBLE
        btnLoadOlderMessages.visibility = if (bridgeSnapshot.hasOlderMessages) View.VISIBLE else View.GONE

        val isStreamingNow = bridgeSnapshot.streaming || hasPending
        nativeStreamingFooter.visibility = if (isStreamingNow) View.VISIBLE else View.GONE
        nativeStreamingStatusText.text = if (hasPending && !bridgeSnapshot.streaming) {
            "正在发送至桌面端..."
        } else {
            "正在思考与生成回复..."
        }

        val sigBuilder = StringBuilder()
        sigBuilder.append(bridgeSnapshot.cascadeId).append('|')
            .append(bridgeSnapshot.turns.size).append('|')
            .append(optimisticPendingUserText.orEmpty()).append('|')
            .append(inChatSearchQuery).append('|')
            .append(expandedStepTurnIds.sorted().joinToString(",")).append('|')
            .append(bridgeSnapshot.streaming).append('|')
            .append(bridgeSnapshot.activeModel).append('|')
            .append(selectedAgentId)
        for (t in bridgeSnapshot.turns) {
            sigBuilder.append('#').append(t.id).append(':').append(t.text.length).append(':')
                .append(t.steps.size).append(':').append(t.blocks.size).append(':')
                .append(t.artifacts.size).append(':').append(t.queued)
        }
        val sig = sigBuilder.toString()
        if (!force && sig == lastRenderedTimelineSignature) {
            return
        }
        lastRenderedTimelineSignature = sig

        nativeChatTimelineContainer.removeAllViews()
        inChatMatchTurnViews.clear()
        val kw = inChatSearchQuery.trim()
        val kwLower = kw.lowercase()
        val modelMetaLabel = activeModelGroup()?.label ?: selectedModelLabel.ifBlank { "Antigravity" }
        val agObj = allAvailableAgents().firstOrNull { it.id == selectedAgentId }
        val agentSuffix = if (agObj != null && agObj.id != "default") agObj.name else modelMetaLabel

        for (turn in bridgeSnapshot.turns) {
            val turnView = if (turn.role == "user") {
                buildNativeUserTurnView(turn, kw)
            } else {
                buildNativeAssistantTurnView(turn, agentSuffix, kw)
            }
            if (kwLower.isNotEmpty() && turn.text.lowercase().contains(kwLower)) {
                inChatMatchTurnViews.add(turnView)
            }
            nativeChatTimelineContainer.addView(turnView)
        }

        val pending = optimisticPendingUserText
        if (!pending.isNullOrBlank()) {
            val optTurn = WebConversationTurn(
                id = "optimistic-user",
                role = "user",
                text = pending,
                time = "发送中",
                userTurnIndex = -1
            )
            nativeChatTimelineContainer.addView(buildNativeUserTurnView(optTurn, kw, optimistic = true))
        }

        inChatFindCount.text = if (kwLower.isEmpty()) "0 处" else "${inChatMatchTurnViews.size} 处"

        if (isNearBottom && kwLower.isEmpty()) {
            nativeChatScrollView.post {
                nativeChatScrollView.fullScroll(View.FOCUS_DOWN)
            }
        }
    }

    private fun renderNativeEmptyHome() {
        emptyHomeTitle.text = "今天准备构建什么？"
        val projs = mergedProjects()
        val boundProj = projs.firstOrNull {
            it.path.equals(draftNewConvProjectPath, ignoreCase = true) ||
                it.name.equals(draftNewConvProjectPath, ignoreCase = true)
        }
        emptyHomeSubtitle.text = if (boundProj != null) {
            val br = draftNewConvBranch.ifBlank { boundProj.branches.firstOrNull() ?: "main" }
            "将在 ${boundProj.name} ($br) 上启动新对话"
        } else {
            "独立对话 · 不绑定工作区目录"
        }

        emptyHomeSuggestionsContainer.removeAllViews()
        val suggestions = listOf(
            "梳理当前项目的未提交改动并生成审查清单",
            "排查当前仓库中的编译或运行时问题并修复",
            "/plan 规划新功能实现步骤与验证方案"
        )
        for (sg in suggestions) {
            emptyHomeSuggestionsContainer.addView(TextView(this).apply {
                text = sg
                setBackgroundResource(R.drawable.bg_card_24)
                setTextColor(getColor(R.color.agy_text_2))
                textSize = 12.5f
                setPadding(dp(14), dp(11), dp(14), dp(11))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                setOnClickListener {
                    composerEditText.setText(sg)
                    composerEditText.setSelection(sg.length)
                    composerEditText.requestFocus()
                }
            })
        }

        if (projs.isNotEmpty()) {
            emptyHomeSuggestionsContainer.addView(TextView(this).apply {
                text = "快速切换绑定项目："
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 11.5f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(16); bottomMargin = dp(6) }
            })
            val hScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            row.addView(TextView(this).apply {
                val active = boundProj == null
                text = "独立对话"
                setBackgroundResource(if (active) R.drawable.bg_pill_accent_soft else R.drawable.bg_pill_surface)
                setTextColor(getColor(if (active) R.color.agy_accent_text else R.color.agy_text_2))
                textSize = 11.5f
                if (active) setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener {
                    startNewConversationAndClose("", "")
                }
            })
            for (p in projs.take(8)) {
                val active = boundProj?.id == p.id
                row.addView(TextView(this).apply {
                    text = p.name
                    setBackgroundResource(if (active) R.drawable.bg_pill_accent_soft else R.drawable.bg_pill_surface)
                    setTextColor(getColor(if (active) R.color.agy_accent_text else R.color.agy_text_2))
                    textSize = 11.5f
                    if (active) setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        startNewConversationAndClose(p.path.ifBlank { p.name }, p.branches.firstOrNull() ?: "main")
                    }
                })
            }
            hScroll.addView(row)
            emptyHomeSuggestionsContainer.addView(hScroll)
        }
    }

    private fun buildNativeUserTurnView(
        turn: WebConversationTurn,
        query: String,
        optimistic: Boolean = false
    ): View {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10); bottomMargin = dp(4) }
        }

        val maxBubbleW = (resources.displayMetrics.widthPixels * 0.84f).toInt()
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_user_bubble)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(44) }
        }

        if (turn.chips.isNotEmpty()) {
            val chipText = TextView(this).apply {
                text = turn.chips.joinToString("  ")
                setTextColor(0xFFE0ECFF.toInt())
                textSize = 11f
                typeface = Typeface.MONOSPACE
                maxWidth = maxBubbleW
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4) }
            }
            bubble.addView(chipText)
        }

        val bodyTv = TextView(this).apply {
            text = formatUserHighlight(turn.text, query)
            setTextColor(Color.WHITE)
            textSize = 14f
            setLineSpacing(dp(2).toFloat(), 1.0f)
            setTextIsSelectable(true)
            maxWidth = maxBubbleW
        }
        bubble.addView(bodyTv)
        wrapper.addView(bubble)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(5); marginEnd = dp(4) }
        }
        if (turn.queued) {
            actionRow.addView(TextView(this).apply {
                text = "排队中"
                setBackgroundResource(R.drawable.bg_pill_amber)
                setTextColor(Color.WHITE)
                textSize = 10f
                setPadding(dp(7), dp(2), dp(7), dp(2))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
            })
        }
        if (!optimistic && turn.userTurnIndex >= 0) {
            actionRow.addView(TextView(this).apply {
                text = "撤回重编"
                setBackgroundResource(R.drawable.bg_pill_surface)
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 10.5f
                setPadding(dp(9), dp(3), dp(9), dp(3))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener {
                    composerEditText.setText(turn.text)
                    composerEditText.setSelection(turn.text.length)
                    composerEditText.requestFocus()
                    AgyWebBridge.undoTurnAt(webView, turn.userTurnIndex)
                    showToast("已撤回至输入框，可修改后重新发送")
                }
            })
        }
        actionRow.addView(TextView(this).apply {
            text = "复制"
            setBackgroundResource(R.drawable.bg_pill_surface)
            setTextColor(getColor(R.color.agy_text_muted))
            textSize = 10.5f
            setPadding(dp(9), dp(3), dp(9), dp(3))
            setOnClickListener {
                copyTextToClipboard("Antigravity User Message", turn.text, "已复制消息全文")
            }
        })
        if (turn.time.isNotBlank()) {
            actionRow.addView(TextView(this).apply {
                text = turn.time
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 10f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(6) }
            })
        }
        wrapper.addView(actionRow)
        return wrapper
    }

    private fun buildNativeAssistantTurnView(
        turn: WebConversationTurn,
        metaModelLabel: String,
        query: String
    ): View {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8); bottomMargin = dp(10) }
        }

        // 1. Collapsible Steps & Thinking Card
        if (turn.steps.isNotEmpty()) {
            val isExpanded = expandedStepTurnIds.contains(turn.id)
            val stepCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_step_card)
                setPadding(dp(12), dp(9), dp(12), dp(9))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            val latestRunning = turn.steps.lastOrNull { !it.done }?.title
            val hdrLabel = if (!latestRunning.isNullOrBlank()) {
                "$latestRunning · 共 ${turn.steps.size} 步"
            } else {
                "思考与执行过程 · ${turn.steps.size} 步"
            }
            val hdrRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener {
                    if (!expandedStepTurnIds.add(turn.id)) {
                        expandedStepTurnIds.remove(turn.id)
                    }
                    renderNativeMiddleArea(force = true)
                }
            }
            hdrRow.addView(TextView(this).apply {
                text = "●  $hdrLabel"
                setTextColor(getColor(R.color.agy_accent_text))
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            hdrRow.addView(TextView(this).apply {
                text = if (isExpanded) "▾" else "▸"
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
            })
            stepCard.addView(hdrRow)

            if (isExpanded) {
                for (st in turn.steps) {
                    val sRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.TOP
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(6) }
                    }
                    sRow.addView(TextView(this).apply {
                        text = if (st.done) "✓" else "●"
                        setTextColor(getColor(if (st.done) R.color.agy_green else R.color.agy_accent))
                        textSize = 11.5f
                        setTypeface(typeface, Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(7) }
                    })
                    val sCol = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    sCol.addView(TextView(this).apply {
                        text = st.title
                        setTextColor(getColor(R.color.agy_text))
                        textSize = 12f
                    })
                    if (st.detail.isNotBlank()) {
                        sCol.addView(TextView(this).apply {
                            text = st.detail
                            setTextColor(getColor(R.color.agy_text_muted))
                            textSize = 11f
                            typeface = Typeface.MONOSPACE
                            maxLines = 2
                        })
                    }
                    sRow.addView(sCol)
                    stepCard.addView(sRow)
                }
            }
            wrapper.addView(stepCard)
        }

        // 2. Native Structured Markdown Blocks
        val blocks = if (turn.blocks.isNotEmpty()) turn.blocks else parseFallbackMarkdownBlocks(turn.text)
        for (blk in blocks) {
            when (blk.type) {
                "heading" -> {
                    wrapper.addView(TextView(this).apply {
                        text = formatInlineSpannable(blk.text, query)
                        setTextColor(getColor(R.color.agy_text))
                        textSize = when {
                            blk.level <= 1 -> 16.5f
                            blk.level == 2 -> 15.2f
                            else -> 14.2f
                        }
                        setTypeface(typeface, Typeface.BOLD)
                        setTextIsSelectable(true)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(8); bottomMargin = dp(4) }
                    })
                }
                "code" -> {
                    val codeCard = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setBackgroundResource(R.drawable.bg_code_16)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(6); bottomMargin = dp(6) }
                    }
                    val topBar = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(12), dp(7), dp(10), dp(4))
                    }
                    topBar.addView(TextView(this).apply {
                        text = blk.lang.ifBlank { "code" }
                        setTextColor(getColor(R.color.agy_text_muted))
                        textSize = 10.5f
                        typeface = Typeface.MONOSPACE
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    topBar.addView(TextView(this).apply {
                        text = "复制代码"
                        setBackgroundResource(R.drawable.bg_pill_surface)
                        setTextColor(getColor(R.color.agy_accent_text))
                        textSize = 10.5f
                        setPadding(dp(9), dp(3), dp(9), dp(3))
                        setOnClickListener {
                            copyTextToClipboard("Code Snippet", blk.text, "已复制代码片段")
                        }
                    })
                    codeCard.addView(topBar)

                    val hScroll = HorizontalScrollView(this).apply {
                        isHorizontalScrollBarEnabled = true
                    }
                    hScroll.addView(TextView(this).apply {
                        text = formatUserHighlight(blk.text, query)
                        setTextColor(getColor(R.color.agy_code_text))
                        textSize = 12f
                        typeface = Typeface.MONOSPACE
                        setPadding(dp(12), dp(4), dp(12), dp(10))
                        setTextIsSelectable(true)
                    })
                    codeCard.addView(hScroll)
                    wrapper.addView(codeCard)
                }
                "list" -> {
                    val listCol = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(3); bottomMargin = dp(5) }
                    }
                    val items = if (blk.items.isNotEmpty()) blk.items else blk.text.lines().filter { it.isNotBlank() }
                    items.forEachIndexed { idx, itText ->
                        val prefix = if (blk.ordered) "${idx + 1}.  " else "•  "
                        listCol.addView(TextView(this).apply {
                            text = SpannableStringBuilder(prefix).append(formatInlineSpannable(itText, query))
                            setTextColor(getColor(R.color.agy_text))
                            textSize = 13.8f
                            setLineSpacing(dp(3).toFloat(), 1.0f)
                            setTextIsSelectable(true)
                            setPadding(dp(4), dp(2), dp(2), dp(2))
                        })
                    }
                    wrapper.addView(listCol)
                }
                "quote" -> {
                    val qRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setBackgroundResource(R.drawable.bg_surface2_18)
                        setPadding(dp(10), dp(8), dp(12), dp(8))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(5); bottomMargin = dp(5) }
                    }
                    qRow.addView(View(this).apply {
                        setBackgroundColor(getColor(R.color.agy_accent))
                        layoutParams = LinearLayout.LayoutParams(dp(3), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                            marginEnd = dp(9)
                        }
                    })
                    qRow.addView(TextView(this).apply {
                        text = formatInlineSpannable(blk.text, query)
                        setTextColor(getColor(R.color.agy_text_2))
                        textSize = 13f
                        setLineSpacing(dp(3).toFloat(), 1.0f)
                        setTextIsSelectable(true)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    wrapper.addView(qRow)
                }
                else -> {
                    wrapper.addView(TextView(this).apply {
                        text = formatInlineSpannable(blk.text, query)
                        setTextColor(getColor(R.color.agy_text))
                        textSize = 14f
                        setLineSpacing(dp(4).toFloat(), 1.0f)
                        setTextIsSelectable(true)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(3); bottomMargin = dp(5) }
                    })
                }
            }
        }

        // 3. Turn Artifacts / Sidecar Pills
        if (turn.artifacts.isNotEmpty()) {
            val hArts = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            }
            val artRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (art in turn.artifacts) {
                artRow.addView(TextView(this).apply {
                    text = "${art.title}  ›"
                    setBackgroundResource(R.drawable.bg_turn_artifact)
                    setTextColor(getColor(R.color.agy_accent_text))
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        showAuxPaneSheet(art.title)
                    }
                })
            }
            hArts.addView(artRow)
            wrapper.addView(hArts)
        }

        // 4. Turn Footer Meta
        val footerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        footerRow.addView(TextView(this).apply {
            val tm = if (turn.time.isNotBlank()) " · ${turn.time}" else ""
            text = "Antigravity · $metaModelLabel$tm"
            setTextColor(getColor(R.color.agy_text_muted))
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (turn.text.isNotBlank()) {
            footerRow.addView(TextView(this).apply {
                text = "复制全文"
                setBackgroundResource(R.drawable.bg_pill_surface)
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 10.5f
                setPadding(dp(9), dp(3), dp(9), dp(3))
                setOnClickListener {
                    copyTextToClipboard("Antigravity Reply", turn.text, "已复制回复全文")
                }
            })
        }
        wrapper.addView(footerRow)
        return wrapper
    }

    private fun parseFallbackMarkdownBlocks(raw: String): List<WebContentBlock> {
        val text = raw.replace("\r\n", "\n").trim()
        if (text.isEmpty()) return emptyList()
        val blocks = mutableListOf<WebContentBlock>()
        val lines = text.split("\n")
        val paraBuf = StringBuilder()
        val listItems = mutableListOf<String>()
        var listOrdered = false

        fun flushPara() {
            val s = paraBuf.toString().trim()
            paraBuf.setLength(0)
            if (s.isNotEmpty()) blocks.add(WebContentBlock("paragraph", s))
        }

        fun flushList() {
            if (listItems.isNotEmpty()) {
                blocks.add(WebContentBlock("list", listItems.joinToString("\n"), ordered = listOrdered, items = listItems.toList()))
                listItems.clear()
            }
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.startsWith("```")) {
                flushPara()
                flushList()
                val lang = trimmed.removePrefix("```").trim()
                val codeBuf = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                    codeBuf.append(lines[i])
                    i++
                }
                blocks.add(WebContentBlock("code", codeBuf.toString(), lang = lang))
                i++
                continue
            }
            if (trimmed.isEmpty()) {
                flushPara()
                flushList()
                i++
                continue
            }
            val hdrMatch = Regex("^(#{1,6})\\s+(.+)$").matchEntire(trimmed)
            if (hdrMatch != null) {
                flushPara()
                flushList()
                blocks.add(WebContentBlock("heading", hdrMatch.groupValues[2].trim(), level = hdrMatch.groupValues[1].length))
                i++
                continue
            }
            if (trimmed.startsWith("> ")) {
                flushPara()
                flushList()
                blocks.add(WebContentBlock("quote", trimmed.removePrefix("> ").trim()))
                i++
                continue
            }
            val ulMatch = Regex("^[-*]\\s+(.+)$").matchEntire(trimmed)
            val olMatch = Regex("^\\d+\\.\\s+(.+)$").matchEntire(trimmed)
            if (ulMatch != null || olMatch != null) {
                flushPara()
                val orderedNow = olMatch != null
                if (listItems.isNotEmpty() && listOrdered != orderedNow) flushList()
                listOrdered = orderedNow
                listItems.add((ulMatch?.groupValues?.get(1) ?: olMatch!!.groupValues[1]).trim())
                i++
                continue
            }
            flushList()
            if (paraBuf.isNotEmpty()) paraBuf.append('\n')
            paraBuf.append(line)
            i++
        }
        flushPara()
        flushList()
        return blocks
    }

    private fun formatInlineSpannable(raw: String, searchQuery: String): CharSequence {
        val sb = SpannableStringBuilder()
        var idx = 0
        val tokenRe = Regex("`([^`]+)`|\\*\\*(.+?)\\*\\*")
        for (m in tokenRe.findAll(raw)) {
            if (m.range.first > idx) {
                sb.append(raw.substring(idx, m.range.first))
            }
            val codeBody = m.groups[1]?.value
            val boldBody = m.groups[2]?.value
            val start = sb.length
            if (codeBody != null) {
                sb.append(codeBody)
                sb.setSpan(BackgroundColorSpan(getColor(R.color.agy_surface_3)), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (boldBody != null) {
                sb.append(boldBody)
                sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            idx = m.range.last + 1
        }
        if (idx < raw.length) {
            sb.append(raw.substring(idx))
        }
        applySearchHighlight(sb, searchQuery)
        return sb
    }

    private fun formatUserHighlight(raw: String, searchQuery: String): CharSequence {
        val clean = searchQuery.trim()
        if (clean.isEmpty()) return raw
        val sb = SpannableStringBuilder(raw)
        applySearchHighlight(sb, clean)
        return sb
    }

    private fun applySearchHighlight(sb: SpannableStringBuilder, searchQuery: String) {
        val q = searchQuery.trim()
        if (q.isEmpty()) return
        val fullLower = sb.toString().lowercase()
        val qLower = q.lowercase()
        var pos = 0
        while (pos < fullLower.length) {
            val found = fullLower.indexOf(qLower, pos)
            if (found < 0) break
            sb.setSpan(BackgroundColorSpan(0xFFFEF08A.toInt()), found, found + qLower.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            pos = found + qLower.length
        }
    }

    private fun jumpToNextFindMatch() {
        if (inChatMatchTurnViews.isEmpty()) return
        jumpToFindMatch((inChatCurrentMatchIdx + 1) % inChatMatchTurnViews.size)
    }

    private fun jumpToFindMatch(targetIdx: Int) {
        if (inChatMatchTurnViews.isEmpty()) {
            inChatFindCount.text = if (inChatSearchQuery.isBlank()) "0 处" else "0/0"
            return
        }
        val safeIdx = targetIdx.coerceIn(0, inChatMatchTurnViews.size - 1)
        inChatCurrentMatchIdx = safeIdx
        inChatFindCount.text = "${safeIdx + 1}/${inChatMatchTurnViews.size}"
        val targetView = inChatMatchTurnViews[safeIdx]
        nativeChatScrollView.post {
            nativeChatScrollView.smoothScrollTo(0, targetView.top)
        }
    }

    private fun copyTextToClipboard(label: String, content: String, toastMsg: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, content))
        showToast(toastMsg)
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
            "cmd" -> "终端命令待授权"
            "ask" -> "智能体提问（${if (blocker.isMultiSelect) "可多选" else "单选"}）"
            "oauth" -> "远程账号与插件授权"
            else -> "实施计划待确认"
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
            setTypeface(typeface, android.graphics.Typeface.BOLD)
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
                    composerEditText.setText("对当前计划的修改意见：")
                    composerEditText.setSelection(composerEditText.text?.length ?: 0)
                    composerEditText.requestFocus()
                })
                btnRow.addView(pillAction("确认执行", R.drawable.bg_pill_accent, R.color.agy_on_primary, 1f, dp(8)) {
                    AgyWebBridge.resolveBlocker(webView, "plan", blocker.buttons.firstOrNull() ?: "proceed")
                })
                card.addView(btnRow)
            }

            "cmd" -> {
                if (blocker.commandText.isNotBlank()) {
                    card.addView(TextView(this).apply {
                        text = blocker.commandText
                        setBackgroundResource(R.drawable.bg_code_16)
                        setTextColor(getColor(R.color.agy_code_text))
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
                btnRow.addView(pillAction("始终允许", R.drawable.bg_pill_green, R.color.agy_on_primary, 1f, dp(6)) {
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
                        setBackgroundResource(if (selected) R.drawable.bg_pill_surface else R.drawable.bg_surface2_18)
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
                    hint = "或在此输入其他补充说明..."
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
                    text = "点击打开授权页完成登录后，将跳转到的回调链接或授权码贴入下方："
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
                    text = "打开授权页"
                    setBackgroundResource(R.drawable.bg_pill_surface)
                    setTextColor(getColor(R.color.agy_text))
                    textSize = 12f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                }
                val callbackInput = EditText(this).apply {
                    hint = "http://localhost:.../callback?code=..."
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
                                showToast("桌面端已完成账号授权")
                                webView.reload()
                            } else if (res.authUrl.isNotEmpty()) {
                                openExternalUri(Uri.parse(res.authUrl))
                            }
                        }.onFailure { err ->
                            showToast(err.message ?: "无法获取授权链接")
                        }
                    }
                }
                inputRow.addView(openBtn)
                inputRow.addView(callbackInput)
                card.addView(inputRow)

                card.addView(pillAction("提交完成授权", R.drawable.bg_pill_green, R.color.agy_on_primary, 0f, 0) {
                    val pasted = callbackInput.text?.toString().orEmpty().trim()
                    if (pasted.isEmpty()) {
                        showToast("请先贴入回调链接或授权码")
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
                            showToast("远程账号授权成功")
                            webView.reload()
                        }.onFailure {
                            val alt = AgyApiClient.submitOAuthCallback(currentState, pasted)
                            alt.onSuccess {
                                oauthDraftUrl = ""
                                cachedGoogleSignedIn = true
                                showToast("远程回调投递成功")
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

    // ================= ANIMATED LEFT SIDEBAR DRAWER (PROJECTS + BRANCHES + CONVERSATIONS) =================
    private fun openDrawer(subView: String? = null) {
        activeDrawerSubView = subView
        renderDrawerMeta()
        renderDrawerRoot()
        if (subView != null) {
            drawerSubView.visibility = View.VISIBLE
            drawerSubView.translationX = 0f
            renderDrawerSubView()
        } else {
            drawerSubView.visibility = View.GONE
            drawerRootView.alpha = 1f
            drawerRootView.translationX = 0f
        }
        rootContainer.openDrawer(animate = true)
    }

    private fun closeDrawer(animate: Boolean = true) {
        rootContainer.closeDrawer(animate = animate)
    }

    private fun openDrawerSubView(subView: String) {
        activeDrawerSubView = subView
        renderDrawerSubView()
        val widthPx = (drawerPanel.width.takeIf { it > 0 } ?: dp(320)).toFloat()
        drawerSubView.visibility = View.VISIBLE
        drawerSubView.translationX = widthPx
        drawerSubView.animate()
            .translationX(0f)
            .setDuration(240L)
            .start()
        drawerRootView.animate()
            .translationX(-widthPx * 0.18f)
            .alpha(0.35f)
            .setDuration(240L)
            .start()
    }

    private fun closeDrawerSubView(animate: Boolean) {
        activeDrawerSubView = null
        val widthPx = (drawerPanel.width.takeIf { it > 0 } ?: dp(320)).toFloat()
        if (!animate) {
            drawerSubView.visibility = View.GONE
            drawerSubView.translationX = 0f
            drawerRootView.translationX = 0f
            drawerRootView.alpha = 1f
            return
        }
        drawerRootView.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(220L)
            .start()
        drawerSubView.animate()
            .translationX(widthPx)
            .setDuration(220L)
            .withEndAction {
                drawerSubView.visibility = View.GONE
                drawerSubView.translationX = 0f
            }
            .start()
    }

    private fun renderDrawerMeta() {
        drawerAccountSubtitle.text = "${currentPcDisplayName()} · ${pcStatusLabel()}"
    }

    private fun renderDrawerRoot() {
        drawerMainContainer.removeAllViews()
        val kw = drawerFilterQuery.trim().lowercase()
        val pinnedIds = SecureConfigStore.loadPinnedSessionIds(this)
        val projs = mergedProjects()
        val convs = bridgeSnapshot.conversations

        // 1. Pending confirmation banner
        val blocker = bridgeSnapshot.blocker
        if (blocker != null) {
            drawerMainContainer.addView(TextView(this).apply {
                text = "待处理确认 (1)"
                setTextColor(getColor(R.color.agy_amber))
                textSize = 11.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(2), dp(8), dp(2), dp(5))
            })
            val pendingCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_approval_amber)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setOnClickListener { closeDrawer() }
            }
            pendingCard.addView(TextView(this).apply {
                text = bridgeSnapshot.title.ifBlank { "当前会话" }
                setTextColor(getColor(R.color.agy_text))
                textSize = 12f
                maxLines = 1
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            pendingCard.addView(TextView(this).apply {
                text = blockerTypeZh(blocker.kind)
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2) }
            })
            drawerMainContainer.addView(pendingCard)
        }

        // 2. Projects Section Header (Sort toggle + Open Remote Directory)
        val projHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10); bottomMargin = dp(6) }
        }
        projHeaderRow.addView(TextView(this).apply {
            text = "项目"
            setTextColor(getColor(R.color.agy_text_muted))
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        projHeaderRow.addView(TextView(this).apply {
            text = if (projectSortBy == "last_updated") "最近更新" else "最近提问"
            setBackgroundResource(R.drawable.bg_pill_surface2)
            setTextColor(getColor(R.color.agy_text_2))
            textSize = 10.5f
            setPadding(dp(9), dp(4), dp(9), dp(4))
            setOnClickListener {
                projectSortBy = if (projectSortBy == "last_updated") "last_user_prompt" else "last_updated"
                renderDrawerRoot()
                showToast("项目排序：${if (projectSortBy == "last_updated") "最近更新" else "最近提问"}")
            }
        })
        projHeaderRow.addView(TextView(this).apply {
            text = "+ 目录"
            setBackgroundResource(R.drawable.bg_pill_surface2)
            setTextColor(getColor(R.color.agy_accent_text))
            textSize = 10.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
            setOnClickListener {
                closeDrawer()
                showRemoteFolderPickerSheet()
            }
        })
        drawerMainContainer.addView(projHeaderRow)

        val orderedProjects = if (projectSortBy == "last_user_prompt") projs.reversed() else projs
        for (proj in orderedProjects) {
            val childConvs = convs.filter { c ->
                val sameProj = (proj.path.isNotBlank() && c.projectPath.equals(proj.path, ignoreCase = true)) ||
                    (proj.name.isNotBlank() && c.projectName.equals(proj.name, ignoreCase = true))
                val matchesKw = kw.isEmpty() ||
                    c.title.lowercase().contains(kw) ||
                    c.branch.lowercase().contains(kw) ||
                    proj.name.lowercase().contains(kw)
                sameProj && matchesKw
            }.sortedByDescending { pinnedIds.contains(it.href) }

            val projMatchesKw = kw.isEmpty() ||
                proj.name.lowercase().contains(kw) ||
                proj.path.lowercase().contains(kw) ||
                childConvs.isNotEmpty()
            if (!projMatchesKw) continue

            val collapsed = collapsedProjects.contains(proj.id) && kw.isEmpty()
            val pRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(6), dp(2), dp(4))
            }
            pRow.addView(TextView(this).apply {
                text = (if (collapsed) "▸  " else "▾  ") + proj.name + "  (${childConvs.size})"
                setTextColor(getColor(R.color.agy_text_2))
                textSize = 12.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (!collapsedProjects.add(proj.id)) collapsedProjects.remove(proj.id)
                    renderDrawerRoot()
                }
            })
            pRow.addView(TextView(this).apply {
                text = "+"
                setBackgroundResource(R.drawable.bg_pill_surface2)
                setTextColor(getColor(R.color.agy_text))
                textSize = 13f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
                setOnClickListener {
                    startNewConversationAndClose(proj.path.ifBlank { proj.name }, proj.branches.firstOrNull() ?: "main")
                }
            })
            drawerMainContainer.addView(pRow)

            if (!collapsed) {
                if (childConvs.isEmpty()) {
                    drawerMainContainer.addView(TextView(this).apply {
                        text = "${proj.path} · 点击右侧 + 新建对话"
                        setTextColor(getColor(R.color.agy_text_muted))
                        textSize = 11f
                        maxLines = 1
                        setPadding(dp(16), dp(2), dp(6), dp(6))
                        setOnClickListener {
                            startNewConversationAndClose(proj.path.ifBlank { proj.name }, proj.branches.firstOrNull() ?: "main")
                        }
                    })
                } else {
                    for (conv in childConvs) {
                        drawerMainContainer.addView(buildDrawerConvRow(conv, pinnedIds.contains(conv.href), indentDp = 12))
                    }
                }
            }
        }

        // 3. Standalone Conversations Section
        val freeHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12); bottomMargin = dp(6) }
        }
        freeHeaderRow.addView(TextView(this).apply {
            text = "独立对话"
            setTextColor(getColor(R.color.agy_text_muted))
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        freeHeaderRow.addView(TextView(this).apply {
            text = "+"
            setBackgroundResource(R.drawable.bg_pill_surface2)
            setTextColor(getColor(R.color.agy_text))
            textSize = 13f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
            setOnClickListener {
                startNewConversationAndClose("", "")
            }
        })
        drawerMainContainer.addView(freeHeaderRow)

        val freeConvs = convs.filter { c ->
            val noProj = c.projectName.isBlank() && c.projectPath.isBlank()
            val matchesKw = kw.isEmpty() || c.title.lowercase().contains(kw)
            noProj && matchesKw
        }.sortedByDescending { pinnedIds.contains(it.href) }

        if (freeConvs.isEmpty()) {
            drawerMainContainer.addView(TextView(this).apply {
                text = if (convs.isEmpty()) "暂无已加载历史对话，点击右上角「+ 新对话」开始" else "暂无匹配的独立对话"
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 11.5f
                setPadding(dp(4), dp(6), dp(4), dp(8))
            })
        } else {
            for (conv in freeConvs) {
                drawerMainContainer.addView(buildDrawerConvRow(conv, pinnedIds.contains(conv.href), indentDp = 0))
            }
        }
    }

    private fun buildDrawerConvRow(
        conv: WebConversationSummary,
        isPinned: Boolean,
        indentDp: Int
    ): View {
        val isActive = conv.active || (activeCascadeId.isNotBlank() && conv.id == activeCascadeId)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(if (isActive) R.drawable.bg_pill_accent_soft else R.drawable.bg_surface2_18)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(indentDp)
                topMargin = dp(4)
            }
            setOnClickListener {
                activeCascadeId = conv.id
                activeConversationTitleHint = conv.title
                isDraftNewConversation = false
                optimisticPendingUserText = null
                lastRenderedTimelineSignature = ""
                if (conv.projectPath.isNotBlank()) draftNewConvProjectPath = conv.projectPath
                if (conv.branch.isNotBlank()) draftNewConvBranch = conv.branch
                closeDrawer()
                renderWorkspaceHeader()
                renderComposerState()
                renderNativeMiddleArea(force = true)
                AgyWebBridge.openConversation(webView, conv.id, conv.href)
            }
        }
        row.addView(TextView(this).apply {
            val prefix = when {
                conv.unread -> "● "
                isPinned || conv.pinned -> "[置顶] "
                else -> ""
            }
            text = prefix + conv.title
            setTextColor(getColor(if (isActive) R.color.agy_accent_text else R.color.agy_text))
            textSize = 12f
            if (isActive) setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
        })
        if (conv.branch.isNotBlank() || conv.updatedTime.isNotBlank()) {
            row.addView(TextView(this).apply {
                text = listOfNotNull(
                    conv.branch.takeIf { it.isNotBlank() }?.let { "分支：$it" },
                    conv.updatedTime.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 10.5f
                typeface = android.graphics.Typeface.MONOSPACE
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2) }
            })
        }
        return row
    }

    private fun startNewConversationAndClose(workspacePath: String, branch: String) {
        isDraftNewConversation = true
        activeCascadeId = ""
        activeConversationTitleHint = ""
        optimisticPendingUserText = null
        lastRenderedTimelineSignature = ""
        draftNewConvProjectPath = workspacePath
        draftNewConvBranch = branch.ifBlank { "main" }
        closeDrawer()
        val agentArg = if (selectedAgentId == "default") "" else selectedAgentId
        AgyWebBridge.startNewConversation(webView, workspacePath, draftNewConvBranch, agentArg)
        renderWorkspaceHeader()
        renderComposerState()
        renderNativeMiddleArea(force = true)
    }

    private fun renderDrawerSubView() {
        drawerSubContainer.removeAllViews()
        if (activeDrawerSubView == "automations") {
            drawerSubTitle.text = "定时自动化"
            drawerSubContainer.addView(TextView(this).apply {
                text = "管理定时与后台自动化任务："
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
            })
            drawerSubContainer.addView(pillAction("打开桌面端自动化管理页", R.drawable.bg_pill_surface2, R.color.agy_text, 0f, 0) {
                closeDrawer()
                openDedicatedWebSheet("定时自动化管理", "/automations")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            })
            drawerSubContainer.addView(pillAction("+ 插入 /schedule 创建定时任务", R.drawable.bg_pill_accent, R.color.agy_on_primary, 0f, 0) {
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
            return
        }

        drawerSubTitle.text = "规则与扩展配置"
        drawerSubContainer.addView(TextView(this).apply {
            text = "规则文件在线编辑"
            setTextColor(getColor(R.color.agy_text_muted))
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })

        val addPathRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val pathInput = EditText(this).apply {
            hint = "添加规则路径（如 d:\\...\\.agent\\rules\\r.md）"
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
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
            setOnClickListener {
                val p = pathInput.text?.toString().orEmpty().trim()
                if (p.isNotEmpty()) {
                    SecureConfigStore.addSavedRulePath(this@MainActivity, p)
                    renderDrawerSubView()
                }
            }
        }
        addPathRow.addView(pathInput)
        addPathRow.addView(addBtn)
        drawerSubContainer.addView(addPathRow)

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
                        renderDrawerSubView()
                    } else {
                        lifecycleScope.launch {
                            AgyApiClient.readRule(currentState, rulePath).onSuccess { content ->
                                expandedRulePath = rulePath
                                expandedRuleContent = content
                                renderDrawerSubView()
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
                    setTextColor(getColor(R.color.agy_code_text))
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
                card.addView(pillAction("保存到电脑", R.drawable.bg_pill_accent, R.color.agy_on_primary, 0f, 0) {
                    val newContent = editor.text?.toString().orEmpty()
                    lifecycleScope.launch {
                        AgyApiClient.saveRule(currentState, rulePath, newContent).onSuccess {
                            expandedRulePath = null
                            showToast("规则已保存到电脑端")
                            renderDrawerSubView()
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
            drawerSubContainer.addView(card)
        }

        drawerSubContainer.addView(pillAction("打开桌面端技能、插件与个性化设置", R.drawable.bg_pill_surface2, R.color.agy_text, 0f, 0) {
            closeDrawer()
            openDedicatedWebSheet("技能、插件与个性化设置", "/settings?settingsScreen=Customizations")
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

    private fun showModelAndAgentSheet() {
        val models = availableModels()
        val activeM = activeModelGroup()
        val isNew = isNewConversationContext()
        val planTier = remoteUserStatus?.planName ?: "Antigravity 桌面实时状态"
        val sourceLine = if (remoteUserStatus != null) {
            "已同步 · ${remoteUserStatus?.email?.ifBlank { "当前账户" }}"
        } else if (bridgeSnapshot.modelsFromStore.isNotEmpty()) {
            "来自 Web 会话实时状态"
        } else {
            "等待连接桌面端模型配置"
        }

        showRoundedBottomSheet("模型 · 思考深度 · 智能体") { body ->
            // Status + Refresh Banner
            val statusCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_surface2_18)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val metaCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            metaCol.addView(TextView(this).apply {
                text = planTier
                setTextColor(getColor(R.color.agy_text))
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            metaCol.addView(TextView(this).apply {
                text = sourceLine
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 11f
            })
            statusCard.addView(metaCol)
            statusCard.addView(TextView(this).apply {
                text = if (isSyncingModels) "同步中..." else "刷新列表"
                setBackgroundResource(R.drawable.bg_pill_surface)
                setTextColor(getColor(R.color.agy_accent_text))
                textSize = 11f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener {
                    refreshDesktopBackendData(forceToast = true) {
                        if (activeSheet != null) showModelAndAgentSheet()
                    }
                }
            })
            body.addView(statusCard)

            body.addView(TextView(this).apply {
                text = "可用模型"
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12); bottomMargin = dp(4) }
            })

            if (models.isEmpty()) {
                body.addView(TextView(this).apply {
                    text = "暂未读取到模型列表，请确保桌面端服务已启动后点击上方「刷新列表」。"
                    setBackgroundResource(R.drawable.bg_surface2_18)
                    setTextColor(getColor(R.color.agy_text_muted))
                    textSize = 12f
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                })
            } else {
                for (m in models) {
                    val act = activeM?.id == m.id
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setBackgroundResource(if (act) R.drawable.bg_approval_blue else R.drawable.bg_surface2_18)
                        setPadding(dp(13), dp(10), dp(13), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(6) }
                        setOnClickListener {
                            selectedModelId = m.id
                            selectedModelLabel = m.label
                            if (!m.supportedEfforts.contains(selectedEffort)) {
                                selectedEffort = m.defaultEffort
                            }
                            val exact = m.exactLabelsByEffort[selectedEffort].orEmpty()
                            AgyWebBridge.selectModelAndEffort(webView, m.label, exact, selectedEffort)
                            renderComposerState()
                            showModelAndAgentSheet()
                        }
                    }
                    val leftCol = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val titleRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    titleRow.addView(TextView(this).apply {
                        text = m.label
                        setTextColor(getColor(R.color.agy_text))
                        textSize = 12.5f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    })
                    if (m.badge.isNotBlank()) {
                        titleRow.addView(TextView(this).apply {
                            text = m.badge
                            setBackgroundResource(R.drawable.bg_pill_surface)
                            setTextColor(getColor(R.color.agy_text_muted))
                            textSize = 10f
                            setPadding(dp(6), dp(2), dp(6), dp(2))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { marginStart = dp(6) }
                        })
                    }
                    leftCol.addView(titleRow)

                    val quotaSeg = if (m.quotaPct.isNotBlank()) " · 余量 ${m.quotaPct}" else ""
                    leftCol.addView(TextView(this).apply {
                        text = "${m.provider} · 档位: ${m.supportedEfforts.joinToString("/") { effortZh(it) }}$quotaSeg"
                        setTextColor(getColor(R.color.agy_text_muted))
                        textSize = 11f
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(2) }
                    })
                    card.addView(leftCol)
                    if (act) {
                        card.addView(TextView(this).apply {
                            text = "✓"
                            setTextColor(getColor(R.color.agy_accent_text))
                            textSize = 14f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                        })
                    }
                    body.addView(card)
                }
            }

            // Per-model Thinking Effort Selector
            val supportedEfforts = activeM?.supportedEfforts ?: listOf("Low", "Medium", "High")
            body.addView(TextView(this).apply {
                text = "思考深度（支持：${supportedEfforts.joinToString(" / ") { effortZh(it) }}）"
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12); bottomMargin = dp(6) }
            })
            val effRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val allEfforts = listOf("Low", "Medium", "High")
            allEfforts.forEachIndexed { idx, efKey ->
                val isSupported = supportedEfforts.contains(efKey)
                val isAct = selectedEffort == efKey
                val label = if (isSupported) effortZh(efKey) else "${effortZh(efKey)}（不支持）"
                val pill = pillAction(
                    label,
                    if (isAct && isSupported) R.drawable.bg_pill_accent_soft else R.drawable.bg_pill_surface2,
                    if (!isSupported) R.color.agy_text_muted else if (isAct) R.color.agy_accent_text else R.color.agy_text,
                    1f,
                    if (idx == 0) 0 else dp(6)
                ) {
                    if (!isSupported) return@pillAction
                    selectedEffort = efKey
                    val targetModel = activeM?.label ?: selectedModelLabel
                    val exact = activeM?.exactLabelsByEffort?.get(efKey).orEmpty()
                    AgyWebBridge.selectModelAndEffort(webView, targetModel, exact, efKey)
                    renderComposerState()
                    showToast("已设置 $targetModel · ${effortZh(efKey)}")
                    showModelAndAgentSheet()
                }
                if (!isSupported) {
                    pill.alpha = 0.45f
                    pill.isEnabled = false
                }
                effRow.addView(pill)
            }
            body.addView(effRow)

            // Custom Agents section (new-conversation only per native Antigravity behavior)
            val agHdr = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(14); bottomMargin = dp(4) }
            }
            agHdr.addView(TextView(this).apply {
                text = "专属智能体"
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            agHdr.addView(TextView(this).apply {
                text = if (isNew) "新对话可选" else "当前对话已锁定"
                setTextColor(getColor(if (isNew) R.color.agy_purple_text else R.color.agy_text_muted))
                textSize = 11f
            })
            body.addView(agHdr)

            if (!isNew) {
                val curAg = allAvailableAgents().firstOrNull { it.id == selectedAgentId }?.name ?: "默认主智能体"
                val lockBox = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.bg_surface2_18)
                    setPadding(dp(12), dp(11), dp(12), dp(11))
                }
                val lCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                lCol.addView(TextView(this).apply {
                    text = "当前对话智能体：$curAg"
                    setTextColor(getColor(R.color.agy_text))
                    textSize = 12f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                })
                lCol.addView(TextView(this).apply {
                    text = "仅可在新建对话首条发送前切换专属智能体。"
                    setTextColor(getColor(R.color.agy_text_muted))
                    textSize = 11f
                })
                lockBox.addView(lCol)
                lockBox.addView(TextView(this).apply {
                    text = "新建对话切换"
                    setBackgroundResource(R.drawable.bg_pill_purple_soft)
                    setTextColor(getColor(R.color.agy_purple_text))
                    textSize = 11f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    setOnClickListener {
                        activeSheet?.dismiss()
                        startNewConversationAndClose(draftNewConvProjectPath, draftNewConvBranch)
                        lifecycleScope.launch {
                            delay(240L)
                            showModelAndAgentSheet()
                        }
                    }
                })
                body.addView(lockBox)
            } else {
                for (ag in allAvailableAgents()) {
                    val act = selectedAgentId == ag.id
                    val agCard = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setBackgroundResource(if (act) R.drawable.bg_approval_purple else R.drawable.bg_surface2_18)
                        setPadding(dp(13), dp(10), dp(13), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(6) }
                        setOnClickListener {
                            selectedAgentId = ag.id
                            if (ag.id != "default") {
                                AgyWebBridge.selectCustomAgent(webView, ag.id)
                            }
                            renderComposerState()
                            activeSheet?.dismiss()
                            showToast("已选择智能体：${ag.name}")
                        }
                    }
                    val leftCol = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val row1 = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    row1.addView(TextView(this).apply {
                        text = ag.name
                        setTextColor(getColor(R.color.agy_text))
                        textSize = 12f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    })
                    row1.addView(TextView(this).apply {
                        text = ag.scope
                        setBackgroundResource(R.drawable.bg_pill_surface)
                        setTextColor(getColor(R.color.agy_text_muted))
                        textSize = 10f
                        setPadding(dp(6), dp(2), dp(6), dp(2))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginStart = dp(6) }
                    })
                    leftCol.addView(row1)
                    leftCol.addView(TextView(this).apply {
                        text = ag.desc
                        setTextColor(getColor(R.color.agy_text_muted))
                        textSize = 11f
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(2) }
                    })
                    agCard.addView(leftCol)
                    if (act) {
                        agCard.addView(TextView(this).apply {
                            text = "✓"
                            setTextColor(getColor(R.color.agy_purple_text))
                            textSize = 14f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                        })
                    }
                    body.addView(agCard)
                }
            }
        }
    }

    private fun showPolicySheet() {
        val policies = listOf(
            Triple("Auto", "自动审批（推荐）", "安全只读与常规工具自动执行；高风险终端命令先弹出授权确认"),
            Triple("Confirm", "逐次确认", "每次文件改动或终端指令均暂停等待手机端点击允许"),
            Triple("Turbo", "全自动放行", "跳过常规命令拦截（危险操作除外），适合长程无人值守")
        )
        showRoundedBottomSheet("命令与工具审批策略") { body ->
            for ((key, title, desc) in policies) {
                val act = selectedPolicy.equals(key, ignoreCase = true)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(if (act) R.drawable.bg_approval_blue else R.drawable.bg_surface2_18)
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                    setOnClickListener {
                        selectedPolicy = key
                        AgyWebBridge.setExecutionPolicy(webView, key)
                        renderComposerState()
                        activeSheet?.dismiss()
                        showToast("已切换审批策略：${policyZh(key)}")
                    }
                }
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(TextView(this).apply {
                    text = title
                    setTextColor(getColor(R.color.agy_text))
                    textSize = 12.5f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                })
                col.addView(TextView(this).apply {
                    text = desc
                    setTextColor(getColor(R.color.agy_text_muted))
                    textSize = 11f
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(2) }
                })
                row.addView(col)
                if (act) {
                    row.addView(TextView(this).apply {
                        text = "✓"
                        setTextColor(getColor(R.color.agy_accent_text))
                        textSize = 14f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    })
                }
                body.addView(row)
            }
        }
    }

    private fun showCtxProjectPickerSheet() {
        val projects = mergedProjects()
        showRoundedBottomSheet("选择新对话绑定项目") { body ->
            for (p in projects) {
                val targetPath = p.path.ifBlank { p.name }
                val act = draftNewConvProjectPath.equals(targetPath, ignoreCase = true)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(if (act) R.drawable.bg_approval_blue else R.drawable.bg_surface2_18)
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                    setOnClickListener {
                        draftNewConvProjectPath = targetPath
                        draftNewConvBranch = p.branches.firstOrNull() ?: "main"
                        activeSheet?.dismiss()
                        startNewConversationAndClose(targetPath, draftNewConvBranch)
                    }
                }
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(TextView(this).apply {
                    text = p.name
                    setTextColor(getColor(R.color.agy_text))
                    textSize = 12.5f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                })
                if (p.path.isNotBlank()) {
                    col.addView(TextView(this).apply {
                        text = p.path
                        setTextColor(getColor(R.color.agy_text_muted))
                        textSize = 11f
                        typeface = android.graphics.Typeface.MONOSPACE
                    })
                }
                row.addView(col)
                if (act) {
                    row.addView(TextView(this).apply {
                        text = "✓"
                        setTextColor(getColor(R.color.agy_accent_text))
                        textSize = 14f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    })
                }
                body.addView(row)
            }

            body.addView(TextView(this).apply {
                val act = draftNewConvProjectPath.isBlank()
                text = "独立对话（不绑定工作区目录）" + if (act) "   ✓" else ""
                setBackgroundResource(if (act) R.drawable.bg_approval_blue else R.drawable.bg_surface2_18)
                setTextColor(getColor(R.color.agy_text))
                textSize = 12.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                setOnClickListener {
                    activeSheet?.dismiss()
                    startNewConversationAndClose("", "")
                }
            })

            body.addView(pillAction("+ 浏览或添加电脑项目目录", R.drawable.bg_pill_surface2, R.color.agy_accent_text, 0f, 0) {
                showRemoteFolderPickerSheet()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            })
        }
    }

    private fun showCtxBranchPickerSheet() {
        val proj = mergedProjects().firstOrNull {
            it.path.equals(draftNewConvProjectPath, ignoreCase = true) ||
                it.name.equals(draftNewConvProjectPath, ignoreCase = true)
        }
        val branches = (proj?.branches ?: listOf("main")).ifEmpty { listOf("main") }
        showRoundedBottomSheet("切换分支与工作树 · ${proj?.name ?: "项目"}") { body ->
            for (br in branches) {
                val act = draftNewConvBranch.equals(br, ignoreCase = true)
                body.addView(TextView(this).apply {
                    text = if (act) "$br   ✓" else br
                    setBackgroundResource(if (act) R.drawable.bg_approval_blue else R.drawable.bg_surface2_18)
                    setTextColor(getColor(R.color.agy_text))
                    textSize = 12f
                    typeface = android.graphics.Typeface.MONOSPACE
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                    setOnClickListener {
                        draftNewConvBranch = br
                        activeSheet?.dismiss()
                        startNewConversationAndClose(draftNewConvProjectPath, br)
                        showToast("已切换目标分支：$br")
                    }
                })
            }
        }
    }

    private fun showRemoteFolderPickerSheet(initialDir: String = remoteHomeDirPath.ifBlank { "D:\\" }) {
        showRoundedBottomSheet("打开电脑项目目录") { body ->
            val pathInput = EditText(this).apply {
                hint = "输入电脑工作区路径（例如 d:\\Project）"
                setBackgroundResource(R.drawable.bg_pill_surface2)
                setTextColor(getColor(R.color.agy_text))
                setHintTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                typeface = android.graphics.Typeface.MONOSPACE
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            body.addView(pathInput)
            body.addView(pillAction("打开并新建对话", R.drawable.bg_pill_accent, R.color.agy_on_primary, 0f, 0) {
                val dir = pathInput.text?.toString().orEmpty().trim()
                if (dir.isNotEmpty()) {
                    SecureConfigStore.addSavedWorkspace(this, dir)
                    activeSheet?.dismiss()
                    startNewConversationAndClose(dir, "main")
                    showToast("已添加项目：$dir")
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8); bottomMargin = dp(10) }
            })

            val remoteHolder = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val statusTxt = TextView(this).apply {
                text = "正在读取桌面端目录 $initialDir ..."
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 11.5f
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            remoteHolder.addView(statusTxt)
            body.addView(remoteHolder)

            lifecycleScope.launch {
                val res = AgyApiClient.fetchDirectoryEntries(currentState, initialDir)
                remoteHolder.removeAllViews()
                res.onSuccess { entries ->
                    val dirs = entries.filter { it.isDirectory }.take(15)
                    if (dirs.isEmpty()) {
                        remoteHolder.addView(TextView(this@MainActivity).apply {
                            text = "该目录下未发现子目录"
                            setTextColor(getColor(R.color.agy_text_muted))
                            textSize = 11.5f
                        })
                    } else {
                        remoteHolder.addView(TextView(this@MainActivity).apply {
                            text = "桌面目录：$initialDir"
                            setTextColor(getColor(R.color.agy_text_muted))
                            textSize = 11.5f
                            setPadding(dp(4), dp(2), dp(4), dp(4))
                        })
                        for (ent in dirs) {
                            val row = LinearLayout(this@MainActivity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setBackgroundResource(R.drawable.bg_surface2_18)
                                setPadding(dp(12), dp(10), dp(12), dp(10))
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { topMargin = dp(6) }
                            }
                            row.addView(TextView(this@MainActivity).apply {
                                text = ent.name
                                setTextColor(getColor(R.color.agy_text))
                                textSize = 12f
                                typeface = android.graphics.Typeface.MONOSPACE
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                                setOnClickListener {
                                    showRemoteFolderPickerSheet(ent.path)
                                }
                            })
                            row.addView(TextView(this@MainActivity).apply {
                                text = "打开"
                                setBackgroundResource(R.drawable.bg_pill_accent)
                                setTextColor(getColor(R.color.agy_on_primary))
                                textSize = 11f
                                setTypeface(typeface, android.graphics.Typeface.BOLD)
                                setPadding(dp(10), dp(5), dp(10), dp(5))
                                setOnClickListener {
                                    SecureConfigStore.addSavedWorkspace(this@MainActivity, ent.path)
                                    activeSheet?.dismiss()
                                    startNewConversationAndClose(ent.path, "main")
                                    showToast("已挂载桌面项目：${ent.name}")
                                }
                            })
                            remoteHolder.addView(row)
                        }
                    }
                }.onFailure {
                    remoteHolder.addView(TextView(this@MainActivity).apply {
                        text = "已保存的电脑工作区："
                        setTextColor(getColor(R.color.agy_text_muted))
                        textSize = 11.5f
                        setPadding(dp(4), dp(2), dp(4), dp(4))
                    })
                    for (ws in SecureConfigStore.loadSavedWorkspaces(this@MainActivity)) {
                        remoteHolder.addView(TextView(this@MainActivity).apply {
                            text = ws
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
                                startNewConversationAndClose(ws, "main")
                            }
                        })
                    }
                }
            }
        }
    }

    private fun showPcSwitcherSheet() {
        showRoundedBottomSheet("多电脑切换 · 账号状态") { body ->
            val accountCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_surface2_24)
                setPadding(dp(14), dp(14), dp(14), dp(14))
            }
            accountCard.addView(TextView(this).apply {
                text = "当前账号：${currentState.username.ifBlank { "-" }}  ·  隧道地址 ${currentState.assignedIp.ifBlank { "-" }}"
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
            val emailMeta = bridgeSnapshot.userEmail.ifBlank { remoteUserStatus?.email.orEmpty() }
            val gLabel = when (cachedGoogleSignedIn) {
                true -> if (emailMeta.isNotBlank()) "桌面账号：$emailMeta" else "桌面账号：已登录"
                false -> "桌面账号：未登录（点击重新授权）"
                null -> "桌面账号：正在检查状态..."
            }
            gRow.addView(TextView(this).apply {
                text = gLabel
                setTextColor(getColor(R.color.agy_text_2))
                textSize = 12f
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            gRow.addView(TextView(this).apply {
                text = "重新授权"
                setBackgroundResource(R.drawable.bg_pill_accent_soft)
                setTextColor(getColor(R.color.agy_accent_text))
                textSize = 11f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                setOnClickListener {
                    activeSheet?.dismiss()
                    openDedicatedWebSheet("桌面端 Google 账号授权", "/__agy/signin")
                }
            })
            accountCard.addView(gRow)
            body.addView(accountCard)

            body.addView(TextView(this).apply {
                text = "同账号在线电脑"
                setTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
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
                            (if (pc.online) (if (pc.lsReady) "服务就绪" else "在线 · 启动中") else "离线")
                        setBackgroundResource(if (selected) R.drawable.bg_approval_blue else R.drawable.bg_surface2_18)
                        setTextColor(getColor(if (pc.online) R.color.agy_text else R.color.agy_text_muted))
                        textSize = 12f
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(6) }
                        setOnClickListener {
                            if (!pc.online) {
                                showToast("${pc.name} 当前离线")
                                return@setOnClickListener
                            }
                            if (selected) {
                                activeSheet?.dismiss()
                                return@setOnClickListener
                            }
                            lifecycleScope.launch {
                                val next = TunnelRepository.switchPc(this@MainActivity, pc.id)
                                activeSheet?.dismiss()
                                renderTunnelState(next, loadWeb = true)
                                refreshDesktopBackendData()
                                showToast("已切换目标电脑：${pc.name}")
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
                    refreshDesktopBackendData()
                }
            })
            bottomRow.addView(pillAction("退出账号并断开隧道", R.drawable.bg_pill_red_soft, R.color.agy_error, 1f, dp(8)) {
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
                body.addView(pillAction("安装服务端根证书（可选）", R.drawable.bg_pill_surface2, R.color.agy_text_muted, 0f, 0) {
                    val caBytes = currentState.rootCaPem.toByteArray(Charsets.UTF_8)
                    val certIntent = KeyChain.createInstallIntent().apply {
                        putExtra(KeyChain.EXTRA_NAME, "Antigravity Root CA")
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

    private fun showMentionSheet() {
        val wsPath = draftNewConvProjectPath.ifBlank {
            SecureConfigStore.loadSavedWorkspaces(this).firstOrNull().orEmpty()
        }
        val items = listOf(
            Triple("文件", "@MainActivity.kt", "引用工作区源码文件"),
            Triple("目录", if (wsPath.isNotBlank()) "@folder:$wsPath" else "@folder:", "引用项目根目录"),
            Triple("终端", "@terminal:latest", "引用桌面最近终端输出"),
            Triple("插件", "@plugin:", "调用已安装插件工具")
        )
        showRoundedBottomSheet("@ 引用工作区上下文") { body ->
            val customInput = EditText(this).apply {
                hint = "输入自定义引用（例如 @src/App.kt）..."
                setBackgroundResource(R.drawable.bg_pill_surface2)
                setTextColor(getColor(R.color.agy_text))
                setHintTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            body.addView(customInput)
            body.addView(pillAction("添加上下文引用", R.drawable.bg_pill_accent, R.color.agy_on_primary, 0f, 0) {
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
            "/plan" to "进入规划模式，输出实施计划供确认后再执行",
            "/boost" to "高深度思考与多角度严谨验证模式",
            "/goal" to "长程自主目标模式，持续执行直到达标",
            "/grill-me" to "通过交互式问答卡一次问清设计分歧",
            "/teamwork" to "启动多智能体协同任务",
            "/compact" to "压缩当前对话上下文摘要",
            "/schedule" to "创建定时后台自动化任务",
            "/browser" to "调用内置浏览器操作网页并核对状态"
        )
        showRoundedBottomSheet("/ 斜杠指令") { body ->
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
                        activeSheet?.dismiss()
                        composerEditText.requestFocus()
                    }
                })
            }
        }
    }

    private fun showConversationActionsSheet() {
        val route = bridgeSnapshot.route
        val isPinned = SecureConfigStore.loadPinnedSessionIds(this).contains(route)

        showRoundedBottomSheet("会话操作") { body ->
            val grid = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            grid.addView(pillAction("会话内查找", R.drawable.bg_pill_surface2, R.color.agy_text, 1f, 0) {
                activeSheet?.dismiss()
                openFindBar()
            })
            grid.addView(pillAction(if (isPinned) "取消置顶" else "置顶会话", R.drawable.bg_pill_surface2, R.color.agy_text, 1f, dp(8)) {
                SecureConfigStore.togglePinnedSession(this, route)
                activeSheet?.dismiss()
                renderWorkspaceHeader()
                showToast(if (isPinned) "已取消置顶" else "已置顶")
            })
            body.addView(grid)

            val grid2 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            grid2.addView(pillAction("重命名", R.drawable.bg_pill_surface2, R.color.agy_text, 1f, 0) {
                activeSheet?.dismiss()
                AgyWebBridge.triggerConvAction(webView, "rename")
            })
            grid2.addView(pillAction("复制深链", R.drawable.bg_pill_surface2, R.color.agy_text, 1f, dp(8)) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val share = "agy://${route.trimStart('/')}"
                cm.setPrimaryClip(ClipData.newPlainText("Antigravity Session", share))
                activeSheet?.dismiss()
                showToast("已复制深链：$share")
            })
            body.addView(grid2)

            body.addView(pillAction("撤回上一条消息重编", R.drawable.bg_pill_surface2, R.color.agy_text_2, 0f, 0) {
                activeSheet?.dismiss()
                AgyWebBridge.undoLastUserMessage(webView)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            })

            body.addView(pillAction("只读会话查看器 (POC)", R.drawable.bg_pill_surface2, R.color.agy_text_2, 0f, 0) {
                activeSheet?.dismiss()
                startActivity(Intent(this@MainActivity, PhaseOneActivity::class.java))
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            })

            body.addView(pillAction("删除此会话", R.drawable.bg_pill_red_soft, R.color.agy_error, 0f, 0) {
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

    private fun showAuxPaneSheet(initialFilter: String = "") {
        showRoundedBottomSheet("辅助面板") { body ->
            val filterInput = EditText(this).apply {
                setText(initialFilter)
                hint = "搜索面板、生成产物或后台任务..."
                setBackgroundResource(R.drawable.bg_surface2_18)
                setTextColor(getColor(R.color.agy_text))
                setHintTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                setPadding(dp(13), dp(9), dp(13), dp(9))
            }
            body.addView(filterInput)

            val listHolder = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            body.addView(listHolder)

            fun renderAuxContent(query: String) {
                listHolder.removeAllViews()
                val kw = query.trim().lowercase()

                val firstSidecarPort = remoteSidecars.firstOrNull { it.port > 0 }?.port
                val tools = listOf(
                    Triple("review", "代码变更审阅", "打开桌面代码 Diff 视图"),
                    Triple("openFile", "查看源码文件", "打开工作区源码阅览器"),
                    Triple("terminal", "桌面实时终端", if (bridgeSnapshot.bgTasks.isNotEmpty()) "${bridgeSnapshot.bgTasks.size} 个活跃" else ""),
                    Triple("sideQuestion", "旁路临时追问", "不打断主对话流"),
                    Triple("loopback", "本地服务预览", if (firstSidecarPort != null) "端口 $firstSidecarPort" else "端口 5173")
                ).filter { kw.isEmpty() || it.second.lowercase().contains(kw) || it.third.lowercase().contains(kw) }

                for ((id, label, badge) in tools) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setBackgroundResource(R.drawable.bg_surface2_18)
                        setPadding(dp(13), dp(11), dp(13), dp(11))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(6) }
                        setOnClickListener {
                            if (id == "loopback") {
                                showLoopbackPreviewSheet(firstSidecarPort ?: 5173)
                            } else {
                                activeSheet?.dismiss()
                                AgyWebBridge.openAuxPaneItem(webView, id)
                            }
                        }
                    }
                    row.addView(TextView(this).apply {
                        text = label
                        setTextColor(getColor(R.color.agy_text))
                        textSize = 13f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    if (badge.isNotBlank()) {
                        row.addView(TextView(this).apply {
                            text = badge
                            setTextColor(getColor(R.color.agy_text_muted))
                            textSize = 11f
                        })
                    }
                    row.addView(TextView(this).apply {
                        text = " ›"
                        setTextColor(getColor(R.color.agy_text_muted))
                        textSize = 15f
                    })
                    listHolder.addView(row)
                }

                val filteredArts = bridgeSnapshot.artifacts.filter {
                    kw.isEmpty() || it.title.lowercase().contains(kw)
                }
                listHolder.addView(TextView(this).apply {
                    text = "生成产物 (${filteredArts.size})"
                    setTextColor(getColor(R.color.agy_text_muted))
                    textSize = 11.5f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(12); bottomMargin = dp(4) }
                })
                if (filteredArts.isEmpty()) {
                    listHolder.addView(TextView(this).apply {
                        text = "当前会话暂无独立产物文件"
                        setTextColor(getColor(R.color.agy_text_muted))
                        textSize = 11.5f
                        setPadding(dp(4), dp(4), dp(4), dp(4))
                    })
                } else {
                    for (art in filteredArts) {
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setBackgroundResource(R.drawable.bg_surface2_18)
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { topMargin = dp(5) }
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
                            text = "批注"
                            setBackgroundResource(R.drawable.bg_pill_surface)
                            setTextColor(getColor(R.color.agy_accent_text))
                            textSize = 11f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            setPadding(dp(10), dp(5), dp(10), dp(5))
                            setOnClickListener {
                                addComposerChip("批注:${art.title}")
                                activeSheet?.dismiss()
                                composerEditText.requestFocus()
                                showToast("批注已挂入输入框上下文")
                            }
                        })
                        listHolder.addView(row)
                    }
                }

                if (bridgeSnapshot.subagents.isNotEmpty()) {
                    listHolder.addView(TextView(this).apply {
                        text = "协作子智能体 (${bridgeSnapshot.subagents.size})"
                        setTextColor(getColor(R.color.agy_text_muted))
                        textSize = 11.5f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(12); bottomMargin = dp(4) }
                    })
                    for (sa in bridgeSnapshot.subagents) {
                        val sRow = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setBackgroundResource(R.drawable.bg_surface2_18)
                            setPadding(dp(12), dp(9), dp(12), dp(9))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { topMargin = dp(5) }
                        }
                        val col = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        }
                        col.addView(TextView(this).apply {
                            text = sa.name
                            setTextColor(getColor(R.color.agy_text))
                            textSize = 12f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                        })
                        if (sa.role.isNotBlank() || sa.model.isNotBlank()) {
                            col.addView(TextView(this).apply {
                                text = listOf(sa.role, sa.model).filter { it.isNotBlank() }.joinToString(" · ")
                                setTextColor(getColor(R.color.agy_text_muted))
                                textSize = 11f
                            })
                        }
                        sRow.addView(col)
                        sRow.addView(TextView(this).apply {
                            text = sa.stateZh
                            setBackgroundResource(if (sa.stateZh == "已完成") R.drawable.bg_pill_green_soft else R.drawable.bg_pill_accent_soft)
                            setTextColor(getColor(if (sa.stateZh == "已完成") R.color.agy_green else R.color.agy_accent_text))
                            textSize = 10.5f
                            setPadding(dp(8), dp(3), dp(8), dp(3))
                        })
                        listHolder.addView(sRow)
                    }
                }

                if (bridgeSnapshot.bgTasks.isNotEmpty()) {
                    listHolder.addView(TextView(this).apply {
                        text = "后台运行任务 (${bridgeSnapshot.bgTasks.size})"
                        setTextColor(getColor(R.color.agy_text_muted))
                        textSize = 11.5f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(12); bottomMargin = dp(4) }
                    })
                    for (tk in bridgeSnapshot.bgTasks) {
                        listHolder.addView(TextView(this).apply {
                            text = tk.title
                            setBackgroundResource(R.drawable.bg_surface2_18)
                            setTextColor(getColor(R.color.agy_text))
                            textSize = 12f
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { topMargin = dp(5) }
                            setOnClickListener {
                                activeSheet?.dismiss()
                                AgyWebBridge.openAuxPaneItem(webView, "terminal")
                            }
                        })
                    }
                }
            }

            filterInput.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    renderAuxContent(s?.toString().orEmpty())
                }
            })
            renderAuxContent(initialFilter)
        }
    }

    private fun showLoopbackPreviewSheet(defaultPort: Int = 5173) {
        showRoundedBottomSheet("桌面本地端口预览") { body ->
            if (remoteSidecars.isNotEmpty()) {
                body.addView(TextView(this).apply {
                    text = "桌面活跃后台服务"
                    setTextColor(getColor(R.color.agy_text_muted))
                    textSize = 11.5f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                })
                for (sc in remoteSidecars) {
                    val sRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setBackgroundResource(R.drawable.bg_surface2_18)
                        setPadding(dp(12), dp(9), dp(12), dp(9))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(5) }
                    }
                    sRow.addView(TextView(this).apply {
                        text = if (sc.port > 0) "${sc.name} (127.0.0.1:${sc.port})" else sc.name
                        setTextColor(getColor(R.color.agy_text))
                        textSize = 12f
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    sRow.addView(TextView(this).apply {
                        text = if (sc.active) "打开视图 ›" else "空闲"
                        setBackgroundResource(if (sc.active) R.drawable.bg_pill_green_soft else R.drawable.bg_pill_surface)
                        setTextColor(getColor(if (sc.active) R.color.agy_green else R.color.agy_text_muted))
                        textSize = 10.5f
                        setPadding(dp(8), dp(3), dp(8), dp(3))
                        if (sc.active && sc.port > 0) {
                            setOnClickListener {
                                activeSheet?.dismiss()
                                openDedicatedWebSheet(sc.name, "/__agy/sidecar/${sc.port}/")
                            }
                        }
                    })
                    body.addView(sRow)
                }
            }

            val portInput = EditText(this).apply {
                setText(defaultPort.toString())
                inputType = InputType.TYPE_CLASS_NUMBER
                hint = "输入桌面监听端口（如 5173 / 3000 / 8080）"
                setBackgroundResource(R.drawable.bg_pill_surface2)
                setTextColor(getColor(R.color.agy_text))
                setHintTextColor(getColor(R.color.agy_text_muted))
                textSize = 12f
                typeface = android.graphics.Typeface.MONOSPACE
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            body.addView(portInput)

            val resultBox = TextView(this).apply {
                setBackgroundResource(R.drawable.bg_code_16)
                setTextColor(getColor(R.color.agy_code_text))
                textSize = 11f
                typeface = android.graphics.Typeface.MONOSPACE
                setPadding(dp(12), dp(10), dp(12), dp(10))
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }

            body.addView(pillAction("请求桌面本地服务内容", R.drawable.bg_pill_accent, R.color.agy_on_primary, 0f, 0) {
                val port = portInput.text?.toString()?.trim()?.toIntOrNull() ?: 5173
                lifecycleScope.launch {
                    AgyApiClient.fetchLoopbackPreview(currentState, port, "/").onSuccess { res ->
                        resultBox.visibility = View.VISIBLE
                        resultBox.text = if (res.noListener) {
                            "桌面端 127.0.0.1:$port 当前未启动监听服务。"
                        } else {
                            "HTTP ${res.statusCode} (${res.contentType})\n\n${res.bodyText.take(800)}"
                        }
                    }.onFailure { err ->
                        showToast(err.message ?: "请求本地端口失败")
                    }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            })
            body.addView(resultBox)

            body.addView(pillAction("← 返回辅助面板", R.drawable.bg_pill_surface2, R.color.agy_text_2, 0f, 0) {
                showAuxPaneSheet()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            })
        }
    }

    // ================= UPLOADS & DEEP LINKS & HELPERS =================
    private fun uploadPickedUris(uris: List<Uri>) {
        val ws = draftNewConvProjectPath.ifBlank {
            bridgeSnapshot.workspace.ifBlank {
                SecureConfigStore.loadSavedWorkspaces(this).firstOrNull().orEmpty()
            }
        }
        lifecycleScope.launch {
            uploadProgressRow.visibility = View.VISIBLE
            for (uri in uris) {
                val name = resolveFileName(uri)
                uploadProgressText.text = "正在分片上传 $name..."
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
        val ws = draftNewConvProjectPath.ifBlank {
            bridgeSnapshot.workspace.ifBlank {
                SecureConfigStore.loadSavedWorkspaces(this).firstOrNull().orEmpty()
            }
        }
        lifecycleScope.launch {
            uploadProgressRow.visibility = View.VISIBLE
            uploadProgressText.text = "正在分片上传剪贴板片段..."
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
                showToast("长剪贴板已上传至工作区")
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

    private fun openFindBar() {
        inChatFindBar.visibility = View.VISIBLE
        inChatFindInput.requestFocus()
    }

    private fun closeFindBar() {
        inChatFindBar.visibility = View.GONE
        inChatSearchQuery = ""
        inChatCurrentMatchIdx = 0
        inChatFindInput.setText("")
        inChatFindCount.text = "0 处"
        renderNativeMiddleArea(force = true)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openDedicatedWebSheet(title: String, pathOrUrl: String) {
        if (!currentState.isRunning || currentState.socksPort <= 0) {
            showToast("桌面加密隧道尚未连接")
            return
        }
        val cleanBase = currentState.targetUrl.trimEnd('/')
        val fullUrl = if (pathOrUrl.startsWith("http://", ignoreCase = true) ||
            pathOrUrl.startsWith("https://", ignoreCase = true)
        ) {
            pathOrUrl
        } else {
            cleanBase + (if (pathOrUrl.startsWith('/')) pathOrUrl else "/$pathOrUrl")
        }

        activeSheet?.dismiss()
        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_AntigravityRemote_BottomSheet)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_sheet_top32)
            setPadding(dp(12), dp(8), dp(12), dp(12))
        }

        val handle = View(this).apply {
            setBackgroundResource(R.drawable.bg_pill_surface3)
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(8)
            }
        }
        root.addView(handle)

        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(8))
        }
        hdr.addView(TextView(this).apply {
            text = title
            setTextColor(getColor(R.color.agy_text))
            textSize = 14.5f
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        hdr.addView(TextView(this).apply {
            text = "✕"
            setBackgroundResource(R.drawable.bg_pill_surface2)
            setTextColor(getColor(R.color.agy_text_muted))
            textSize = 12f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(hdr)

        val modalWeb = WebView(this).apply {
            val hPx = (resources.displayMetrics.heightPixels * 0.72f).toInt().coerceAtLeast(dp(380))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, hPx)
            setBackgroundColor(getColor(R.color.agy_bg))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false)
            }
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun onReceivedSslError(v: WebView?, handler: SslErrorHandler?, error: SslError?) {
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
                    } else {
                        handler?.cancel()
                    }
                }
            }
        }
        root.addView(modalWeb)

        dialog.setContentView(root)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        dialog.setOnShowListener {
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                ?.setBackgroundColor(Color.TRANSPARENT)
        }
        dialog.setOnDismissListener {
            runCatching {
                modalWeb.stopLoading()
                modalWeb.destroy()
            }
            if (activeSheet === dialog) activeSheet = null
            refreshDesktopBackendData()
        }
        activeSheet = dialog
        dialog.show()
        modalWeb.loadUrl(fullUrl)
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
