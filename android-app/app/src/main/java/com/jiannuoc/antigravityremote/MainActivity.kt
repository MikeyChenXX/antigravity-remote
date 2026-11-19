package com.jiannuoc.antigravityremote

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: EdgeDrawerLayout
    private lateinit var workspaceScreen: View
    private lateinit var loginController: LoginController

    private lateinit var menuApprovalDot: View
    private lateinit var topTitleText: TextView
    private lateinit var topSubtitleText: TextView
    private lateinit var auxPaneBadge: TextView
    private lateinit var connectionBanner: View
    private lateinit var connectionBannerText: TextView

    private lateinit var chatFindBar: View
    private lateinit var chatFindInput: EditText
    private lateinit var chatFindCount: TextView

    private lateinit var emptyStateScroll: View
    private lateinit var emptyWorkspaceHint: TextView
    private lateinit var emptyQuickPromptsContainer: LinearLayout
    private lateinit var timelineContainer: View
    private lateinit var loadOlderStepsBtn: TextView
    private lateinit var timelineRecycler: RecyclerView
    private lateinit var runningIndicatorRow: View
    private lateinit var runDots: List<View>
    private lateinit var scrollToBottomBtn: View

    private lateinit var newChatContextRow: View
    private lateinit var ctxProjectLabel: TextView
    private lateinit var ctxBranchLabel: TextView
    private lateinit var composerChipsScroll: View
    private lateinit var composerChipsContainer: LinearLayout
    private lateinit var composerUploadProgress: TextView
    private lateinit var composerInput: EditText
    private lateinit var composerModelLabel: TextView
    private lateinit var composerPolicyLabel: TextView
    private lateinit var composerStopBtn: View
    private lateinit var composerSendBtn: View
    private lateinit var toastBanner: TextView

    private lateinit var controller: WorkspaceController
    private lateinit var timelineAdapter: TimelineAdapter
    private lateinit var drawerController: DrawerController
    private lateinit var approvalDockView: ApprovalDockView
    private lateinit var linearLayoutManager: LinearLayoutManager

    private var toastJob: Job? = null
    private var pulseAnimator: AnimatorSet? = null
    private var isNearBottom: Boolean = true
    private var pendingCameraUri: Uri? = null
    private var suppressTriggerWatcher: Boolean = false
    private var findMatchPositions: List<Int> = emptyList()
    private var findCurrentMatchIdx: Int = -1
    private var appWasBackgrounded: Boolean = false
    private var pendingSettingsDeepLink: Boolean = false

    private val processObserver = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) {
            appWasBackgrounded = true
            controller.pauseStreams()
            lifecycleScope.launch { TunnelRepository.pauseForBackground() }
        }

        override fun onStart(owner: LifecycleOwner) {
            controller.markForeground()
            if (!appWasBackgrounded) return
            appWasBackgrounded = false
            if (TunnelRepository.hasSavedConfig(this@MainActivity)) {
                lifecycleScope.launch {
                    val refreshed = TunnelRepository.refreshOnForeground(this@MainActivity)
                    controller.resumeStreams(refreshed)
                }
            }
        }
    }

    private val pickPhotoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            AttachmentHelper.handleSelectedImageUri(this, lifecycleScope, controller, composerUploadProgress, uri, ::showToast)
        }
    }

    private val takePhotoLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (ok && uri != null) {
            AttachmentHelper.handleSelectedImageUri(this, lifecycleScope, controller, composerUploadProgress, uri, ::showToast)
        }
    }

    private val pickFileLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            AttachmentHelper.uploadUriAsFileAttachment(this, lifecycleScope, controller, composerUploadProgress, uri, ::showToast)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupControllers()
        applyWindowInsets()
        setupWorkspaceListeners()
        setupBackNavigation()

        ProcessLifecycleOwner.get().lifecycle.addObserver(processObserver)
        handleIncomingDeepLink(intent)

        if (TunnelRepository.hasSavedConfig(this)) {
            showWorkspaceScreen()
            lifecycleScope.launch {
                val started = TunnelRepository.startSaved(this@MainActivity)
                if (started.isRunning) {
                    controller.onTunnelConnected(started)
                    if (pendingSettingsDeepLink) {
                        pendingSettingsDeepLink = false
                        openSettingsSheet()
                    }
                } else {
                    showLoginScreen(started.lastError)
                }
            }
        } else {
            showLoginScreen(null)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingDeepLink(intent)
    }

    override fun onDestroy() {
        ProcessLifecycleOwner.get().lifecycle.removeObserver(processObserver)
        stopPulseAnimation()
        controller.destroy()
        super.onDestroy()
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        workspaceScreen = findViewById(R.id.workspaceScreen)
        menuApprovalDot = findViewById(R.id.menuApprovalDot)
        topTitleText = findViewById(R.id.topTitleText)
        topSubtitleText = findViewById(R.id.topSubtitleText)
        auxPaneBadge = findViewById(R.id.auxPaneBadge)
        AgyStyle.applyTnum(auxPaneBadge)
        connectionBanner = findViewById(R.id.connectionBanner)
        connectionBannerText = findViewById(R.id.connectionBannerText)
        chatFindBar = findViewById(R.id.chatFindBar)
        chatFindInput = findViewById(R.id.chatFindInput)
        chatFindCount = findViewById(R.id.chatFindCount)
        AgyStyle.applyTnum(chatFindCount)
        emptyStateScroll = findViewById(R.id.emptyStateScroll)
        emptyWorkspaceHint = findViewById(R.id.emptyWorkspaceHint)
        emptyQuickPromptsContainer = findViewById(R.id.emptyQuickPromptsContainer)
        timelineContainer = findViewById(R.id.timelineContainer)
        loadOlderStepsBtn = findViewById(R.id.loadOlderStepsBtn)
        timelineRecycler = findViewById(R.id.timelineRecycler)
        runningIndicatorRow = findViewById(R.id.runningIndicatorRow)
        runDots = listOf(
            findViewById(R.id.runDot1),
            findViewById(R.id.runDot2),
            findViewById(R.id.runDot3),
            findViewById(R.id.runDot4)
        )
        scrollToBottomBtn = findViewById(R.id.scrollToBottomBtn)
        newChatContextRow = findViewById(R.id.newChatContextRow)
        ctxProjectLabel = findViewById(R.id.ctxProjectLabel)
        ctxBranchLabel = findViewById(R.id.ctxBranchLabel)
        composerChipsScroll = findViewById(R.id.composerChipsScroll)
        composerChipsContainer = findViewById(R.id.composerChipsContainer)
        composerUploadProgress = findViewById(R.id.composerUploadProgress)
        composerInput = findViewById(R.id.composerInput)
        composerModelLabel = findViewById(R.id.composerModelLabel)
        composerPolicyLabel = findViewById(R.id.composerPolicyLabel)
        composerStopBtn = findViewById(R.id.composerStopBtn)
        composerSendBtn = findViewById(R.id.composerSendBtn)
        toastBanner = findViewById(R.id.toastBanner)
    }

    private fun setupControllers() {
        loginController = LoginController(this, lifecycleScope) { tunnelState ->
            showWorkspaceScreen()
            controller.onTunnelConnected(tunnelState)
        }
        controller = WorkspaceController(this, lifecycleScope, ::renderWorkspace, ::showToast)

        timelineAdapter = TimelineAdapter(
            onCopyText = { text ->
                AgyStyle.copyToClipboard(this, "message", text)
                showToast("已复制到剪贴板")
            },
            onOpenArtifactUri = { uri ->
                val st = controller.currentState()
                val targetPath = AgyApiClient.fileUriToPath(uri)
                val idx = st.artifacts.indexOfFirst {
                    it.absoluteUri.equals(uri, ignoreCase = true) ||
                        (targetPath.isNotBlank() && AgyApiClient.fileUriToPath(it.absoluteUri).equals(targetPath, ignoreCase = true))
                }
                AuxPaneSheets.showArtifactReader(
                    activity = this,
                    scope = lifecycleScope,
                    state = st,
                    artifacts = st.artifacts,
                    initialIndex = idx.coerceAtLeast(0),
                    fallbackUri = uri,
                    onAttachArtifactComment = { AttachmentHelper.attachArtifactChip(controller, it) },
                    onToast = ::showToast
                )
            }
        )
        linearLayoutManager = LinearLayoutManager(this)
        timelineRecycler.layoutManager = linearLayoutManager
        timelineRecycler.adapter = timelineAdapter
        timelineRecycler.itemAnimator = null
        timelineRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                val total = timelineAdapter.itemCount
                val lastVis = linearLayoutManager.findLastVisibleItemPosition()
                isNearBottom = total == 0 || lastVis >= total - 2
                scrollToBottomBtn.visibility = if (!isNearBottom && total > 3) View.VISIBLE else View.GONE
            }
        })

        drawerController = DrawerController(
            activity = this,
            scope = lifecycleScope,
            drawerLayout = rootContainer,
            controller = controller,
            onOpenAddWorkspace = {
                ComposerAndSettingsSheets.showAddWorkspaceBrowser(this, lifecycleScope, controller, ::showToast)
            },
            onOpenSettings = ::openSettingsSheet,
            onInsertSlashCommand = ::insertTextIntoComposer,
            onToast = ::showToast
        )
        rootContainer.attachViews(
            workspace = workspaceScreen,
            overlay = findViewById(R.id.drawerOverlay),
            scrim = findViewById(R.id.drawerScrim),
            panel = findViewById(R.id.drawerPanel),
            onStateChanged = {}
        )
        rootContainer.onWillDragOpen = { drawerController.onDrawerOpened() }

        approvalDockView = ApprovalDockView(
            container = findViewById(R.id.approvalDockContainer),
            onSubmitDecision = controller::submitInteraction,
            onOpenGoogleSignIn = {
                ComposerAndSettingsSheets.startDesktopGoogleSignIn(this, lifecycleScope, controller, ::showToast)
            }
        )
        AttachmentHelper.populateEmptyQuickPrompts(this, emptyQuickPromptsContainer, ::prefillComposer)
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottomPad = maxOf(sysBars.bottom, ime.bottom)
            workspaceScreen.setPadding(sysBars.left, sysBars.top, sysBars.right, bottomPad)
            loginController.applyInsets(sysBars.left, sysBars.top, sysBars.right, bottomPad)
            findViewById<View>(R.id.drawerPanel).setPadding(0, sysBars.top, 0, sysBars.bottom)
            insets
        }
    }

    private fun setupWorkspaceListeners() {
        findViewById<View>(R.id.menuBtn).setOnClickListener {
            drawerController.onDrawerOpened()
            rootContainer.openDrawer(animate = true)
        }
        findViewById<View>(R.id.moreBtn).setOnClickListener {
            ComposerAndSettingsSheets.showConversationActionsSheet(
                activity = this,
                scope = lifecycleScope,
                controller = controller,
                onOpenFindInChat = ::openFindBar,
                onPrefillComposer = ::prefillComposer,
                onToast = ::showToast
            )
        }
        findViewById<View>(R.id.auxPaneBtn).setOnClickListener {
            AuxPaneSheets.showAuxPane(
                activity = this,
                scope = lifecycleScope,
                controller = controller,
                onAttachArtifactComment = { AttachmentHelper.attachArtifactChip(controller, it) },
                onAttachFileRef = { uri, path -> AttachmentHelper.attachFileRefChip(controller, uri, path) },
                onToast = ::showToast
            )
        }
        findViewById<View>(R.id.connectionRetryBtn).setOnClickListener { controller.refreshAll() }
        findViewById<View>(R.id.connectionSwitchPcBtn).setOnClickListener { openSettingsSheet() }
        loadOlderStepsBtn.setOnClickListener { controller.loadOlderSteps() }
        scrollToBottomBtn.setOnClickListener {
            val count = timelineAdapter.itemCount
            if (count > 0) timelineRecycler.smoothScrollToPosition(count - 1)
        }

        findViewById<View>(R.id.chatFindCloseBtn).setOnClickListener { closeFindBar() }
        findViewById<View>(R.id.chatFindPrevBtn).setOnClickListener { jumpFindMatch(-1) }
        findViewById<View>(R.id.chatFindNextBtn).setOnClickListener { jumpFindMatch(1) }
        chatFindInput.addTextChangedListener(simpleWatcher { applyFindQuery(it) })

        findViewById<View>(R.id.ctxProjectBtn).setOnClickListener {
            ComposerAndSettingsSheets.showProjectPickerSheet(this, lifecycleScope, controller, ::showToast)
        }
        findViewById<View>(R.id.ctxBranchBtn).setOnClickListener {
            ComposerAndSettingsSheets.showBranchPickerSheet(this, controller)
        }
        findViewById<View>(R.id.ctxPcBtn).setOnClickListener { openSettingsSheet() }

        findViewById<View>(R.id.composerPlusBtn).setOnClickListener { openPlusMenu("") }
        findViewById<View>(R.id.composerModelBtn).setOnClickListener {
            ComposerAndSettingsSheets.showModelAndEffortSheet(this, controller)
        }
        findViewById<View>(R.id.composerPolicyBtn).setOnClickListener {
            ComposerAndSettingsSheets.showPermissionPolicySheet(this, controller)
        }
        composerStopBtn.setOnClickListener { controller.stopGeneration() }
        composerSendBtn.setOnClickListener {
            val text = composerInput.text?.toString().orEmpty()
            controller.sendMessage(text) {
                suppressTriggerWatcher = true
                composerInput.setText("")
                suppressTriggerWatcher = false
            }
        }
        composerInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppressTriggerWatcher || count != 1 || before != 0 || s == null) return
                val ch = s[start]
                val prevBoundary = start == 0 || s[start - 1].isWhitespace()
                if (prevBoundary && ch == '@') openPlusMenu("@")
                else if (start == 0 && ch == '/') openPlusMenu("/")
            }
            override fun afterTextChanged(s: Editable?) {
                updateComposerActionButtons(controller.currentState())
            }
        })
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (chatFindBar.visibility == View.VISIBLE) {
                    closeFindBar()
                    return
                }
                if (drawerController.handleBackPress()) return
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
    }

    private fun renderWorkspace(state: WorkspaceUiState) {
        drawerController.render(state)
        menuApprovalDot.visibility = if (state.otherWaitingApprovalCount > 0) View.VISIBLE else View.GONE
        topTitleText.text = state.activeTitle

        val projName = state.projects.firstOrNull {
            it.primaryPath.equals(state.activeWorkspacePath, ignoreCase = true)
        }?.name ?: state.activeWorkspacePath.substringAfterLast('\\').substringAfterLast('/')
        topSubtitleText.visibility = if (projName.isNotBlank()) View.VISIBLE else View.GONE
        if (projName.isNotBlank()) topSubtitleText.text = "$projName · ${state.activeBranch}"

        val auxCount = state.auxBadgeCount
        auxPaneBadge.visibility = if (auxCount > 0) View.VISIBLE else View.GONE
        if (auxCount > 0) auxPaneBadge.text = auxCount.toString()

        connectionBanner.visibility = if (!state.connectionError.isNullOrBlank()) View.VISIBLE else View.GONE
        if (!state.connectionError.isNullOrBlank()) connectionBannerText.text = state.connectionError

        val isNewChat = state.activeCascadeId == null && state.timelineItems.isEmpty()
        emptyStateScroll.visibility = if (isNewChat) View.VISIBLE else View.GONE
        timelineContainer.visibility = if (isNewChat) View.GONE else View.VISIBLE
        newChatContextRow.visibility = if (state.activeCascadeId == null) View.VISIBLE else View.GONE

        ctxProjectLabel.text = projName.ifBlank { "独立对话" }
        ctxBranchLabel.text = state.activeBranch.ifBlank { "main" }
        emptyWorkspaceHint.text = if (projName.isNotBlank()) {
            "当前绑定：$projName · ${state.activeBranch}"
        } else {
            "独立对话 · 可随时在下方切换代码工作区"
        }

        loadOlderStepsBtn.visibility = if (state.hasOlderSteps) View.VISIBLE else View.GONE
        loadOlderStepsBtn.text = if (state.isLoadingOlder) "加载更早记录..." else "查看更早记录"

        val activeQuery = if (chatFindBar.visibility == View.VISIBLE) chatFindInput.text?.toString().orEmpty() else ""
        val prevCount = timelineAdapter.itemCount
        timelineAdapter.submitItems(state.timelineItems, activeQuery)
        if (state.timelineItems.isNotEmpty() && (isNearBottom || prevCount == 0)) {
            timelineRecycler.post {
                val target = timelineAdapter.itemCount - 1
                if (target >= 0) timelineRecycler.scrollToPosition(target)
            }
        }

        if (state.isRunning) {
            runningIndicatorRow.visibility = View.VISIBLE
            startPulseAnimation()
        } else {
            runningIndicatorRow.visibility = View.GONE
            stopPulseAnimation()
        }

        approvalDockView.render(state.pendingInteractions, state.needsDesktopSignIn)
        composerModelLabel.text = state.activeModelDisplayLabel
        composerPolicyLabel.text = state.selectedPolicy.shortLabel
        AttachmentHelper.renderComposerChips(
            context = this,
            scrollContainer = composerChipsScroll,
            chipsContainer = composerChipsContainer,
            attachments = state.composerAttachments,
            onRemove = controller::removeComposerAttachment
        )
        updateComposerActionButtons(state)
    }

    private fun updateComposerActionButtons(state: WorkspaceUiState) {
        val hasInput = composerInput.text?.toString().orEmpty().trim().isNotEmpty() ||
            state.composerAttachments.isNotEmpty()
        if (state.isRunning) {
            composerStopBtn.visibility = View.VISIBLE
            composerSendBtn.visibility = if (hasInput) View.VISIBLE else View.GONE
            composerSendBtn.alpha = 1f
        } else {
            composerStopBtn.visibility = View.GONE
            composerSendBtn.visibility = View.VISIBLE
            composerSendBtn.alpha = if (hasInput) 1f else 0.42f
        }
    }

    private fun openPlusMenu(initialTab: String) {
        ComposerAndSettingsSheets.showPlusMenu(
            activity = this,
            scope = lifecycleScope,
            controller = controller,
            initialTab = initialTab,
            onPickPhoto = { pickPhotoLauncher.launch("image/*") },
            onTakePhoto = {
                val file = File(cacheDir, "camera_${System.currentTimeMillis()}.jpg")
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                pendingCameraUri = uri
                takePhotoLauncher.launch(uri)
            },
            onPickFile = { pickFileLauncher.launch("*/*") },
            onPasteClipboard = {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val text = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
                if (text.isBlank()) showToast("剪贴板为空") else insertTextIntoComposer(text)
            },
            onInsertSlash = ::insertTextIntoComposer,
            onAttachFileRef = { uri, path -> AttachmentHelper.attachFileRefChip(controller, uri, path) },
            onToast = ::showToast
        )
    }

    private fun insertTextIntoComposer(snippet: String) {
        suppressTriggerWatcher = true
        val cur = composerInput.text?.toString().orEmpty()
        val next = when {
            cur.endsWith("@") && snippet.startsWith("@") -> cur.dropLast(1) + snippet
            cur == "/" && snippet.startsWith("/") -> snippet
            else -> cur + snippet
        }
        composerInput.setText(next)
        composerInput.setSelection(next.length)
        suppressTriggerWatcher = false
        composerInput.requestFocus()
    }

    private fun prefillComposer(text: String) {
        suppressTriggerWatcher = true
        composerInput.setText(text)
        composerInput.setSelection(text.length)
        suppressTriggerWatcher = false
        composerInput.requestFocus()
    }

    private fun openSettingsSheet() {
        ComposerAndSettingsSheets.showPcAndSettingsSheet(
            activity = this,
            scope = lifecycleScope,
            controller = controller,
            onLogout = {
                lifecycleScope.launch {
                    controller.pauseStreams()
                    AgyApiClient.clearSessionCookie()
                    TunnelRepository.clearAndStop(this@MainActivity)
                    showLoginScreen(null)
                }
            },
            onToast = ::showToast
        )
    }

    private fun openFindBar() {
        chatFindBar.visibility = View.VISIBLE
        chatFindInput.requestFocus()
        applyFindQuery(chatFindInput.text?.toString().orEmpty())
    }

    private fun closeFindBar() {
        chatFindBar.visibility = View.GONE
        chatFindInput.setText("")
        findMatchPositions = emptyList()
        findCurrentMatchIdx = -1
        chatFindCount.text = ""
        timelineAdapter.submitItems(controller.currentState().timelineItems, "")
    }

    private fun applyFindQuery(query: String) {
        timelineAdapter.submitItems(controller.currentState().timelineItems, query)
        findMatchPositions = timelineAdapter.findMatchPositions(query)
        findCurrentMatchIdx = if (findMatchPositions.isNotEmpty()) 0 else -1
        updateFindCounterAndScroll()
    }

    private fun jumpFindMatch(delta: Int) {
        if (findMatchPositions.isEmpty()) return
        findCurrentMatchIdx = (findCurrentMatchIdx + delta + findMatchPositions.size) % findMatchPositions.size
        updateFindCounterAndScroll()
    }

    private fun updateFindCounterAndScroll() {
        if (findMatchPositions.isEmpty()) {
            chatFindCount.text = if (chatFindInput.text.isNullOrBlank()) "" else "0/0"
            return
        }
        chatFindCount.text = "${findCurrentMatchIdx + 1}/${findMatchPositions.size}"
        timelineRecycler.smoothScrollToPosition(findMatchPositions[findCurrentMatchIdx])
    }

    private fun handleIncomingDeepLink(intent: Intent?) {
        when (val link = AgyApiClient.parseDeepLink(intent?.dataString)) {
            is AgyDeepLink.Conversation -> controller.queuePendingDeepLink(link.cascadeId)
            AgyDeepLink.Settings -> {
                if (workspaceScreen.visibility == View.VISIBLE) openSettingsSheet()
                else pendingSettingsDeepLink = true
            }
            null -> Unit
        }
    }

    private fun showLoginScreen(errorMessage: String?) {
        rootContainer.isSwipeEnabled = false
        rootContainer.closeDrawer(animate = false)
        workspaceScreen.visibility = View.GONE
        loginController.show(errorMessage)
    }

    private fun showWorkspaceScreen() {
        loginController.hide()
        workspaceScreen.visibility = View.VISIBLE
        rootContainer.isSwipeEnabled = true
    }

    private fun startPulseAnimation() {
        if (pulseAnimator?.isRunning == true) return
        val anims = runDots.mapIndexed { idx, dot ->
            ObjectAnimator.ofFloat(dot, View.ALPHA, 0.25f, 1f, 0.25f).apply {
                duration = 960L
                startDelay = idx * 140L
                repeatCount = ValueAnimator.INFINITE
            }
        }
        pulseAnimator = AnimatorSet().apply {
            playTogether(anims)
            start()
        }
    }

    private fun stopPulseAnimation() {
        pulseAnimator?.cancel()
        pulseAnimator = null
    }

    private fun showToast(message: String) {
        toastJob?.cancel()
        toastBanner.text = message
        toastBanner.visibility = View.VISIBLE
        toastJob = lifecycleScope.launch {
            delay(2400L)
            toastBanner.visibility = View.GONE
        }
    }

    private fun simpleWatcher(onChanged: (String) -> Unit): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = onChanged(s?.toString().orEmpty())
    }
}
