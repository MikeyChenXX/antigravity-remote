package com.jiannuoc.antigravityremote

import android.app.AlertDialog
import android.content.Context
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class DrawerController(
    private val activity: AppCompatActivity,
    private val scope: CoroutineScope,
    private val drawerLayout: EdgeDrawerLayout,
    private val controller: WorkspaceController,
    private val onOpenAddWorkspace: () -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onInsertSlashCommand: (String) -> Unit,
    private val onToast: (String) -> Unit
) {
    private enum class Level2Mode { NONE, AUTOMATIONS, CUSTOMIZATIONS }
    private enum class CustomTab(val label: String) {
        RULES("规则"),
        SKILLS("技能"),
        WORKFLOWS("工作流"),
        PLUGINS_MCP("插件 / MCP"),
        AGENTS("智能体")
    }

    private val level1: View = activity.findViewById(R.id.drawerLevel1)
    private val level2: View = activity.findViewById(R.id.drawerLevel2)
    private val searchRow: View = activity.findViewById(R.id.drawerSearchRow)
    private val searchInput: EditText = activity.findViewById(R.id.drawerSearchInput)
    private val automationsCount: TextView = activity.findViewById(R.id.drawerAutomationsCount)
    private val projectsContainer: LinearLayout = activity.findViewById(R.id.drawerProjectsContainer)
    private val standaloneContainer: LinearLayout = activity.findViewById(R.id.drawerStandaloneContainer)
    private val pcDot: View = activity.findViewById(R.id.drawerPcStatusDot)
    private val pcNameText: TextView = activity.findViewById(R.id.drawerPcNameText)
    private val pcStatusText: TextView = activity.findViewById(R.id.drawerPcStatusText)

    private val level2Title: TextView = activity.findViewById(R.id.drawerLevel2Title)
    private val level2ActionBtn: TextView = activity.findViewById(R.id.drawerLevel2ActionBtn)
    private val level2Tabs: View = activity.findViewById(R.id.drawerLevel2Tabs)
    private val level2TabsContainer: LinearLayout = activity.findViewById(R.id.drawerLevel2TabsContainer)
    private val level2Content: LinearLayout = activity.findViewById(R.id.drawerLevel2Content)

    private var level2Mode = Level2Mode.NONE
    private var activeCustomTab = CustomTab.RULES
    private val collapsedProjects = HashSet<String>()
    private var searchQuery: String = ""
    private var remoteSearchResults: List<LsConversationSearchResult> = emptyList()
    private var searchJob: Job? = null
    private var lastRenderedState: WorkspaceUiState? = null

    init {
        activity.findViewById<View>(R.id.drawerCollapseBtn).setOnClickListener {
            drawerLayout.closeDrawer(animate = true)
        }
        activity.findViewById<View>(R.id.drawerSearchToggleBtn).setOnClickListener {
            if (searchRow.visibility == View.VISIBLE) {
                searchInput.setText("")
                searchRow.visibility = View.GONE
            } else {
                searchRow.visibility = View.VISIBLE
                searchInput.requestFocus()
            }
        }
        activity.findViewById<View>(R.id.drawerSearchClearBtn).setOnClickListener {
            searchInput.setText("")
            searchQuery = ""
            remoteSearchResults = emptyList()
            lastRenderedState?.let { renderLevel1Lists(it) }
        }
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty().trim()
                searchQuery = q
                lastRenderedState?.let { renderLevel1Lists(it) }
                searchJob?.cancel()
                if (q.length >= 2) {
                    searchJob = scope.launch {
                        delay(300L)
                        val ts = controller.currentState().tunnelState
                        if (ts.isRunning) {
                            LsRpcClient.searchConversations(ts, q, 20).onSuccess { res ->
                                if (searchQuery == q) {
                                    remoteSearchResults = res
                                    lastRenderedState?.let { renderLevel1Lists(it) }
                                }
                            }
                        }
                    }
                } else {
                    remoteSearchResults = emptyList()
                }
            }
        })

        activity.findViewById<View>(R.id.drawerNewChatBtn).setOnClickListener {
            controller.startNewConversation()
            drawerLayout.closeDrawer(animate = true)
        }
        activity.findViewById<View>(R.id.drawerNavAutomations).setOnClickListener {
            openLevel2(Level2Mode.AUTOMATIONS)
        }
        activity.findViewById<View>(R.id.drawerNavCustomizations).setOnClickListener {
            openLevel2(Level2Mode.CUSTOMIZATIONS)
        }
        activity.findViewById<View>(R.id.drawerProjectSortBtn).setOnClickListener {
            controller.toggleProjectSortOrder()
            onToast(if (controller.currentState().sortProjectsByName) "已按名称排序项目" else "已按最近活跃排序项目")
        }
        activity.findViewById<View>(R.id.drawerAddWorkspaceBtn).setOnClickListener {
            drawerLayout.closeDrawer(animate = true)
            onOpenAddWorkspace()
        }
        activity.findViewById<View>(R.id.drawerNewStandaloneBtn).setOnClickListener {
            controller.startNewConversation(workspacePath = "", projectId = "", branch = "main")
            drawerLayout.closeDrawer(animate = true)
        }
        activity.findViewById<View>(R.id.drawerPcRow).setOnClickListener {
            drawerLayout.closeDrawer(animate = true)
            onOpenSettings()
        }
        activity.findViewById<View>(R.id.drawerSettingsBtn).setOnClickListener {
            drawerLayout.closeDrawer(animate = true)
            onOpenSettings()
        }
        activity.findViewById<View>(R.id.drawerLevel2BackBtn).setOnClickListener {
            closeLevel2()
        }
    }

    fun handleBackPress(): Boolean {
        if (level2Mode != Level2Mode.NONE) {
            closeLevel2()
            return true
        }
        if (drawerLayout.isDrawerOpen) {
            drawerLayout.closeDrawer(animate = true)
            return true
        }
        return false
    }

    fun onDrawerOpened() {
        if (level2Mode == Level2Mode.AUTOMATIONS) {
            loadAutomationsContent()
        }
    }

    fun render(state: WorkspaceUiState) {
        lastRenderedState = state
        automationsCount.text = if (state.automations.isNotEmpty()) state.automations.size.toString() else ""
        AgyStyle.applyTnum(automationsCount)

        val pc = state.activePcNode
        pcNameText.text = pc?.name?.ifBlank { "桌面节点" } ?: "未连接桌面"
        when {
            !state.tunnelState.isRunning -> {
                pcDot.setBackgroundResource(R.drawable.bg_dot_red)
                pcStatusText.text = "· 已断开"
            }
            pc != null && pc.online && pc.lsReady -> {
                pcDot.setBackgroundResource(R.drawable.bg_dot_green)
                pcStatusText.text = "· 在线"
            }
            pc != null && pc.online -> {
                pcDot.setBackgroundResource(R.drawable.bg_dot_amber)
                pcStatusText.text = "· 等待 LS"
            }
            else -> {
                pcDot.setBackgroundResource(R.drawable.bg_dot_green)
                pcStatusText.text = "· 已连隧道"
            }
        }

        renderLevel1Lists(state)
    }

    private fun renderLevel1Lists(state: WorkspaceUiState) {
        val ctx = activity
        projectsContainer.removeAllViews()
        standaloneContainer.removeAllViews()

        val q = searchQuery.trim()
        if (q.isNotEmpty()) {
            renderSearchResults(ctx, state, q)
            return
        }

        val summariesByProject = LinkedHashMap<String, MutableList<LsConversationSummary>>()
        state.projects.forEach { summariesByProject[it.primaryPath.lowercase()] = mutableListOf() }
        val standalone = mutableListOf<LsConversationSummary>()

        for (s in state.summaries) {
            val matchedProject = state.projects.firstOrNull { p ->
                (s.projectId.isNotBlank() && p.id == s.projectId) ||
                    (s.workspacePath.isNotBlank() && p.primaryPath.equals(s.workspacePath, ignoreCase = true))
            }
            if (matchedProject != null) {
                summariesByProject.getOrPut(matchedProject.primaryPath.lowercase()) { mutableListOf() }.add(s)
            } else if (s.workspacePath.isNotBlank()) {
                summariesByProject.getOrPut(s.workspacePath.lowercase()) { mutableListOf() }.add(s)
            } else {
                standalone.add(s)
            }
        }

        val projectList = if (state.sortProjectsByName) {
            state.projects.sortedBy { it.name.lowercase() }
        } else {
            state.projects.sortedByDescending { p ->
                summariesByProject[p.primaryPath.lowercase()]?.firstOrNull()?.lastModifiedTime.orEmpty()
            }
        }

        if (projectList.isEmpty()) {
            projectsContainer.addView(emptyHintText(ctx, "暂无已跟踪项目，点右上角 + 添加目录"))
        } else {
            for (project in projectList) {
                val convs = summariesByProject[project.primaryPath.lowercase()].orEmpty()
                projectsContainer.addView(buildProjectGroupView(ctx, state, project, convs))
            }
        }

        if (standalone.isEmpty()) {
            standaloneContainer.addView(emptyHintText(ctx, "暂无独立对话"))
        } else {
            standalone.forEach { conv ->
                standaloneContainer.addView(buildConversationRow(ctx, conv, conv.id == state.activeCascadeId, indentDp = 4))
            }
        }
    }

    private fun renderSearchResults(ctx: Context, state: WorkspaceUiState, q: String) {
        val localMatches = state.summaries.filter {
            it.displayTitle.contains(q, ignoreCase = true) ||
                it.workspacePath.contains(q, ignoreCase = true) ||
                it.branch.contains(q, ignoreCase = true)
        }
        val seenIds = HashSet<String>()
        if (localMatches.isEmpty() && remoteSearchResults.isEmpty()) {
            projectsContainer.addView(emptyHintText(ctx, "未找到包含 \"$q\" 的会话"))
            return
        }
        for (conv in localMatches) {
            seenIds.add(conv.id)
            projectsContainer.addView(buildConversationRow(ctx, conv, conv.id == state.activeCascadeId, indentDp = 4))
        }
        for (res in remoteSearchResults) {
            if (seenIds.contains(res.cascadeId)) continue
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 8))
                setOnClickListener {
                    controller.openConversation(res.cascadeId)
                    drawerLayout.closeDrawer(animate = true)
                }
            }
            row.addView(
                TextView(ctx).apply {
                    text = res.title
                    typeface = AgyStyle.interMedium(ctx)
                    textSize = 13f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(AgyStyle.color(ctx, R.color.agy_text))
                }
            )
            if (res.snippet.isNotBlank()) {
                row.addView(
                    TextView(ctx).apply {
                        text = res.snippet
                        typeface = AgyStyle.interRegular(ctx)
                        textSize = 11.5f
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
                    }
                )
            }
            projectsContainer.addView(row)
        }
    }

    private fun buildProjectGroupView(
        ctx: Context,
        state: WorkspaceUiState,
        project: LsProject,
        conversations: List<LsConversationSummary>
    ): View {
        val group = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val isCollapsed = collapsedProjects.contains(project.id)

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(AgyStyle.dp(ctx, 6), AgyStyle.dp(ctx, 7), AgyStyle.dp(ctx, 4), AgyStyle.dp(ctx, 7))
            setOnClickListener {
                if (!collapsedProjects.add(project.id)) collapsedProjects.remove(project.id)
                renderLevel1Lists(state)
            }
        }
        header.addView(
            AgyStyle.icon(
                ctx,
                if (isCollapsed) R.drawable.ic_chevron_right else R.drawable.ic_chevron_down,
                13,
                R.color.agy_text_muted
            )
        )
        header.addView(
            AgyStyle.icon(ctx, R.drawable.ic_folder, 15, R.color.agy_text_2),
            LinearLayout.LayoutParams(AgyStyle.dp(ctx, 15), AgyStyle.dp(ctx, 15)).apply {
                marginStart = AgyStyle.dp(ctx, 5)
            }
        )
        header.addView(
            TextView(ctx).apply {
                text = project.name
                typeface = AgyStyle.interSemiBold(ctx)
                textSize = 13f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(AgyStyle.color(ctx, R.color.agy_text))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = AgyStyle.dp(ctx, 7)
                }
            }
        )
        val addBtn = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_plus)
            setColorFilter(AgyStyle.color(ctx, R.color.agy_text_muted))
            setBackgroundResource(R.drawable.bg_icon_btn_ripple)
            setPadding(AgyStyle.dp(ctx, 5), AgyStyle.dp(ctx, 5), AgyStyle.dp(ctx, 5), AgyStyle.dp(ctx, 5))
            contentDescription = "在 ${project.name} 下新建会话"
            layoutParams = LinearLayout.LayoutParams(AgyStyle.dp(ctx, 26), AgyStyle.dp(ctx, 26))
            setOnClickListener {
                controller.startNewConversation(
                    workspacePath = project.primaryPath,
                    projectId = project.id,
                    branch = project.defaultBranch
                )
                drawerLayout.closeDrawer(animate = true)
            }
        }
        header.addView(addBtn)
        group.addView(header)

        if (!isCollapsed) {
            if (conversations.isEmpty()) {
                group.addView(
                    TextView(ctx).apply {
                        text = "暂无会话，点击右侧 + 开始"
                        typeface = AgyStyle.interRegular(ctx)
                        textSize = 11.5f
                        setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
                        setPadding(AgyStyle.dp(ctx, 28), AgyStyle.dp(ctx, 3), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 6))
                    }
                )
            } else {
                conversations.forEach { conv ->
                    group.addView(buildConversationRow(ctx, conv, conv.id == state.activeCascadeId, indentDp = 18))
                }
            }
        }
        return group
    }

    private fun buildConversationRow(
        ctx: Context,
        conv: LsConversationSummary,
        isActive: Boolean,
        indentDp: Int
    ): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            if (isActive) setBackgroundResource(R.drawable.bg_card_surface)
            setPadding(
                AgyStyle.dp(ctx, indentDp),
                AgyStyle.dp(ctx, 7),
                AgyStyle.dp(ctx, 10),
                AgyStyle.dp(ctx, 7)
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = AgyStyle.dp(ctx, 2) }
            setOnClickListener {
                controller.openConversation(conv.id)
                drawerLayout.closeDrawer(animate = true)
            }
            setOnLongClickListener {
                showConversationQuickMenu(conv)
                true
            }
        }

        val topLine = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (conv.annotations.pinned) {
            topLine.addView(
                AgyStyle.icon(ctx, R.drawable.ic_pin, 11, R.color.agy_text_muted),
                LinearLayout.LayoutParams(AgyStyle.dp(ctx, 11), AgyStyle.dp(ctx, 11)).apply {
                    marginEnd = AgyStyle.dp(ctx, 4)
                }
            )
        }
        topLine.addView(
            TextView(ctx).apply {
                text = conv.displayTitle
                typeface = if (isActive) AgyStyle.interSemiBold(ctx) else AgyStyle.interRegular(ctx)
                textSize = 13f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(AgyStyle.color(ctx, if (isActive) R.color.agy_text else R.color.agy_text_2))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        )

        if (conv.hasWaitingApproval) {
            topLine.addView(
                View(ctx).apply {
                    setBackgroundResource(R.drawable.bg_dot_amber)
                    layoutParams = LinearLayout.LayoutParams(AgyStyle.dp(ctx, 7), AgyStyle.dp(ctx, 7)).apply {
                        marginStart = AgyStyle.dp(ctx, 6)
                    }
                }
            )
        } else if (conv.isRunning) {
            topLine.addView(
                View(ctx).apply {
                    setBackgroundResource(R.drawable.bg_dot_green)
                    layoutParams = LinearLayout.LayoutParams(AgyStyle.dp(ctx, 6), AgyStyle.dp(ctx, 6)).apply {
                        marginStart = AgyStyle.dp(ctx, 6)
                    }
                }
            )
        } else {
            val rel = StepMapper.formatRelativeTime(conv.lastModifiedTime)
            if (rel.isNotBlank()) {
                topLine.addView(
                    TextView(ctx).apply {
                        text = rel
                        typeface = AgyStyle.interRegular(ctx)
                        textSize = 10.5f
                        AgyStyle.applyTnum(this)
                        setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
                        setPadding(AgyStyle.dp(ctx, 6), 0, 0, 0)
                    }
                )
            }
        }
        row.addView(topLine)

        if (conv.branch.isNotBlank()) {
            val subLine = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, AgyStyle.dp(ctx, 2), 0, 0)
            }
            subLine.addView(AgyStyle.icon(ctx, R.drawable.ic_branch, 10, R.color.agy_text_muted))
            subLine.addView(
                TextView(ctx).apply {
                    text = conv.branch
                    typeface = AgyStyle.monoRegular(ctx)
                    textSize = 10.5f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
                    setPadding(AgyStyle.dp(ctx, 4), 0, 0, 0)
                }
            )
            row.addView(subLine)
        }
        return row
    }

    private fun showConversationQuickMenu(conv: LsConversationSummary) {
        val pinLabel = if (conv.annotations.pinned) "取消置顶" else "置顶会话"
        AlertDialog.Builder(activity)
            .setTitle(conv.displayTitle)
            .setItems(arrayOf(pinLabel, "重命名", "删除会话")) { _, which ->
                when (which) {
                    0 -> controller.togglePinConversation(conv.id)
                    1 -> promptRename(conv)
                    2 -> confirmDelete(conv)
                }
            }
            .show()
    }

    private fun promptRename(conv: LsConversationSummary) {
        val input = EditText(activity).apply {
            setText(conv.displayTitle)
            setSelection(text.length)
        }
        AlertDialog.Builder(activity)
            .setTitle("重命名会话")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                controller.renameConversation(conv.id, input.text.toString())
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmDelete(conv: LsConversationSummary) {
        AlertDialog.Builder(activity)
            .setTitle("删除会话")
            .setMessage("确定永久删除「${conv.displayTitle}」吗？")
            .setPositiveButton("删除") { _, _ -> controller.deleteConversation(conv.id) }
            .setNegativeButton("取消", null)
            .show()
    }

    // ================= LEVEL 2: AUTOMATIONS & CUSTOMIZATIONS =================

    private fun openLevel2(mode: Level2Mode) {
        level2Mode = mode
        level1.visibility = View.GONE
        level2.visibility = View.VISIBLE
        when (mode) {
            Level2Mode.AUTOMATIONS -> {
                level2Title.text = "自动化"
                level2Tabs.visibility = View.GONE
                level2ActionBtn.text = "刷新"
                level2ActionBtn.setOnClickListener { loadAutomationsContent() }
                loadAutomationsContent()
            }
            Level2Mode.CUSTOMIZATIONS -> {
                level2Title.text = "自定义配置"
                level2Tabs.visibility = View.VISIBLE
                renderCustomTabs()
                loadCustomTabContent(activeCustomTab)
            }
            Level2Mode.NONE -> closeLevel2()
        }
    }

    private fun closeLevel2() {
        level2Mode = Level2Mode.NONE
        level2.visibility = View.GONE
        level1.visibility = View.VISIBLE
    }

    private fun loadAutomationsContent() {
        val ctx = activity
        val ts = controller.currentState().tunnelState
        level2Content.removeAllViews()
        level2Content.addView(emptyHintText(ctx, "正在加载桌面端自动化服务..."))

        scope.launch {
            val res = LsRpcClient.getSidecars(ts)
            level2Content.removeAllViews()

            // Quick /schedule entry card
            level2Content.addView(
                LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.bg_card_surface)
                    setPadding(AgyStyle.dp(ctx, 12), AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 12), AgyStyle.dp(ctx, 10))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = AgyStyle.dp(ctx, 10) }
                    setOnClickListener {
                        closeLevel2()
                        drawerLayout.closeDrawer(animate = true)
                        onInsertSlashCommand("/schedule ")
                    }
                    addView(AgyStyle.icon(ctx, R.drawable.ic_clock, 16, R.color.agy_text))
                    addView(
                        TextView(ctx).apply {
                            text = "用 /schedule 创建定时自动化"
                            typeface = AgyStyle.interSemiBold(ctx)
                            textSize = 13f
                            setTextColor(AgyStyle.color(ctx, R.color.agy_text))
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginStart = AgyStyle.dp(ctx, 8)
                            }
                        }
                    )
                    addView(AgyStyle.icon(ctx, R.drawable.ic_chevron_right, 14, R.color.agy_text_muted))
                }
            )

            val items = res.getOrDefault(emptyList()).filter { it.isAutomation }
            if (items.isEmpty()) {
                level2Content.addView(emptyHintText(ctx, "当前桌面端没有运行中的后台自动化 Sidecar。"))
                return@launch
            }
            for (item in items) {
                level2Content.addView(buildAutomationCard(ctx, ts, item))
            }
        }
    }

    private fun buildAutomationCard(ctx: Context, ts: TunnelState, item: LsSidecarItem): View {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card_surface)
            setPadding(AgyStyle.dp(ctx, 12), AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 12), AgyStyle.dp(ctx, 10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = AgyStyle.dp(ctx, 8) }
        }
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(
            View(ctx).apply {
                setBackgroundResource(if (item.isRunning) R.drawable.bg_dot_green else R.drawable.bg_dot_graphite)
                layoutParams = LinearLayout.LayoutParams(AgyStyle.dp(ctx, 7), AgyStyle.dp(ctx, 7)).apply {
                    marginEnd = AgyStyle.dp(ctx, 7)
                }
            }
        )
        top.addView(
            TextView(ctx).apply {
                text = item.displayName
                typeface = AgyStyle.interSemiBold(ctx)
                textSize = 13f
                setTextColor(AgyStyle.color(ctx, R.color.agy_text))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        top.addView(
            TextView(ctx).apply {
                text = if (item.isRunning) "运行中" else "已停止"
                typeface = AgyStyle.interMedium(ctx)
                textSize = 11f
                setTextColor(AgyStyle.color(ctx, if (item.isRunning) R.color.agy_green_text else R.color.agy_text_muted))
            }
        )
        card.addView(top)

        if (item.description.isNotBlank()) {
            card.addView(
                TextView(ctx).apply {
                    text = item.description
                    typeface = AgyStyle.interRegular(ctx)
                    textSize = 12f
                    setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
                    setPadding(0, AgyStyle.dp(ctx, 4), 0, 0)
                }
            )
        }

        val actions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, AgyStyle.dp(ctx, 8), 0, 0)
        }
        val toggleAction = if (item.isRunning) "SIDECAR_ACTION_DISABLE" else "SIDECAR_ACTION_ENABLE"
        val toggleLabel = if (item.isRunning) "停用" else "启用"
        actions.addView(
            AgyStyle.createPillButton(ctx, toggleLabel) {
                scope.launch {
                    LsRpcClient.manageSidecar(ts, item.sidecarId, toggleAction)
                        .onSuccess {
                            onToast("已$toggleLabel ${item.displayName}")
                            loadAutomationsContent()
                            controller.refreshSidecars()
                        }
                        .onFailure { onToast("操作失败：${it.message}") }
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = AgyStyle.dp(ctx, 6)
            }
        )
        actions.addView(
            AgyStyle.createPillButton(ctx, "立即运行") {
                scope.launch {
                    LsRpcClient.manageSidecar(ts, item.sidecarId, "SIDECAR_ACTION_RUN_NOW")
                        .onSuccess { onToast("已触发 ${item.displayName}") }
                        .onFailure { onToast("触发失败：${it.message}") }
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = AgyStyle.dp(ctx, 6)
            }
        )
        actions.addView(
            AgyStyle.createPillButton(ctx, "日志") {
                showSidecarLogsSheet(ts, item)
            }
        )
        card.addView(actions)
        return card
    }

    private fun showSidecarLogsSheet(ts: TunnelState, item: LsSidecarItem) {
        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "${item.displayName} · 日志",
            subtitle = item.sidecarId,
            rightActionLabel = "关闭",
            onRightAction = { dialog.dismiss() }
        )
        val logText = TextView(activity).apply {
            text = "正在拉取日志..."
            typeface = AgyStyle.monoRegular(activity)
            textSize = 11.5f
            setTextColor(AgyStyle.color(activity, R.color.agy_code_text))
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(activity).apply {
            setBackgroundResource(R.drawable.bg_code_block)
            setPadding(AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.52f).toInt()
            )
            addView(logText)
        }
        body.addView(scroll)
        dialog.setContentView(root)

        val buf = StringBuilder()
        val handle = LsRpcClient.streamSidecarLogs(
            state = ts,
            sidecarId = item.sidecarId,
            tailLines = 200,
            onLogs = { chunk ->
                activity.runOnUiThread {
                    if (buf.length > 100_000) buf.delete(0, buf.length - 60_000)
                    buf.append(StepMapper.stripAnsi(chunk))
                    logText.text = buf.toString()
                    scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                }
            },
            onError = { err ->
                activity.runOnUiThread {
                    if (buf.isEmpty()) logText.text = "读取日志失败：$err"
                }
            },
            onClosed = {}
        )
        dialog.setOnDismissListener { handle.cancel() }
        dialog.show()
    }

    private fun renderCustomTabs() {
        val ctx = activity
        level2TabsContainer.removeAllViews()
        for (tab in CustomTab.values()) {
            val active = tab == activeCustomTab
            level2TabsContainer.addView(
                TextView(ctx).apply {
                    text = tab.label
                    typeface = if (active) AgyStyle.interSemiBold(ctx) else AgyStyle.interMedium(ctx)
                    textSize = 12f
                    isClickable = true
                    isFocusable = true
                    setBackgroundResource(if (active) R.drawable.bg_pill_graphite else R.drawable.bg_pill_surface)
                    setTextColor(AgyStyle.color(ctx, if (active) R.color.agy_on_primary else R.color.agy_text_2))
                    setPadding(AgyStyle.dp(ctx, 11), AgyStyle.dp(ctx, 5), AgyStyle.dp(ctx, 11), AgyStyle.dp(ctx, 5))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = AgyStyle.dp(ctx, 6) }
                    setOnClickListener {
                        activeCustomTab = tab
                        renderCustomTabs()
                        loadCustomTabContent(tab)
                    }
                }
            )
        }
    }

    private fun loadCustomTabContent(tab: CustomTab) {
        val ctx = activity
        val cur = controller.currentState()
        val ts = cur.tunnelState
        val wsPaths = buildList {
            if (cur.activeWorkspacePath.isNotBlank()) add(cur.activeWorkspacePath)
            cur.projects.forEach { add(it.primaryPath) }
        }.distinct()

        level2ActionBtn.text = if (tab == CustomTab.RULES) "+ 新建" else "刷新"
        level2ActionBtn.setOnClickListener {
            if (tab == CustomTab.RULES) showNewRuleDialog(ts, cur.activeWorkspacePath)
            else loadCustomTabContent(tab)
        }

        level2Content.removeAllViews()
        level2Content.addView(emptyHintText(ctx, "正在加载 ${tab.label}..."))

        scope.launch {
            when (tab) {
                CustomTab.RULES -> {
                    val rules = LsRpcClient.getAllRules(ts, wsPaths).getOrDefault(emptyList())
                    level2Content.removeAllViews()
                    if (rules.isEmpty()) {
                        level2Content.addView(emptyHintText(ctx, "未发现规则文件，可点击右上角「+ 新建」。"))
                        return@launch
                    }
                    val editable = rules.filter { it.isEditable }
                    val readonly = rules.filterNot { it.isEditable }
                    if (editable.isNotEmpty()) {
                        level2Content.addView(AgyStyle.createSectionTitle(ctx, "用户与项目规则（可编辑）"))
                        editable.forEach { rule ->
                            level2Content.addView(
                                buildSimpleListCard(ctx, rule.title, rule.absolutePath, "编辑") {
                                    openRuleEditorSheet(ts, rule.title, rule.absolutePath, rule.content, editable = true)
                                }
                            )
                        }
                    }
                    if (readonly.isNotEmpty()) {
                        level2Content.addView(AgyStyle.createSectionTitle(ctx, "内置与插件规则（只读）"))
                        readonly.forEach { rule ->
                            level2Content.addView(
                                buildSimpleListCard(ctx, rule.title, rule.category.ifBlank { rule.absolutePath }, "只读") {
                                    openRuleEditorSheet(ts, rule.title, rule.absolutePath, rule.content, editable = false)
                                }
                            )
                        }
                    }
                }

                CustomTab.SKILLS -> {
                    val skills = LsRpcClient.getAllSkills(ts, wsPaths).getOrDefault(emptyList())
                    level2Content.removeAllViews()
                    if (skills.isEmpty()) {
                        level2Content.addView(emptyHintText(ctx, "暂无可用技能。"))
                        return@launch
                    }
                    skills.forEach { sk ->
                        val badge = if (sk.isBuiltin) "内置" else sk.pluginName.ifBlank { "本地" }
                        level2Content.addView(
                            buildSimpleListCard(ctx, sk.displayName, sk.description.ifBlank { sk.path }, badge) {
                                openReadOnlyMarkdownSheet(sk.displayName, sk.path, sk.content.ifBlank { sk.description })
                            }
                        )
                    }
                }

                CustomTab.WORKFLOWS -> {
                    val workflows = LsRpcClient.getAllWorkflows(ts, wsPaths).getOrDefault(emptyList())
                    level2Content.removeAllViews()
                    if (workflows.isEmpty()) {
                        level2Content.addView(emptyHintText(ctx, "暂无工作流定义。"))
                        return@launch
                    }
                    workflows.forEach { wf ->
                        level2Content.addView(
                            buildSimpleListCard(ctx, wf.name, wf.description.ifBlank { wf.path }, "只读") {
                                openReadOnlyMarkdownSheet(wf.name, wf.path, wf.content.ifBlank { wf.description })
                            }
                        )
                    }
                }

                CustomTab.PLUGINS_MCP -> {
                    val mcpList = LsRpcClient.getMcpServerStates(ts).getOrDefault(emptyList())
                    val plugins = LsRpcClient.getAllPlugins(ts, wsPaths).getOrDefault(emptyList())
                    level2Content.removeAllViews()

                    level2Content.addView(AgyStyle.createSectionTitle(ctx, "MCP 服务器 (${mcpList.size})"))
                    if (mcpList.isEmpty()) {
                        level2Content.addView(emptyHintText(ctx, "未配置 MCP 服务器"))
                    } else {
                        mcpList.forEach { mcp ->
                            level2Content.addView(buildMcpServerCard(ctx, ts, mcp))
                        }
                    }

                    level2Content.addView(AgyStyle.createSectionTitle(ctx, "已安装插件 (${plugins.size})"))
                    if (plugins.isEmpty()) {
                        level2Content.addView(emptyHintText(ctx, "未发现已安装插件"))
                    } else {
                        plugins.forEach { p ->
                            val badge = when {
                                p.disabled -> "已禁用"
                                p.authRequired && !p.isAuthenticated -> "待登录"
                                else -> p.version.ifBlank { "已启用" }
                            }
                            level2Content.addView(
                                buildSimpleListCard(ctx, p.displayName, p.description.ifBlank { p.name }, badge) {}
                            )
                        }
                    }
                }

                CustomTab.AGENTS -> {
                    val agents = LsRpcClient.getAgentScripts(ts, wsPaths).getOrDefault(emptyList())
                    level2Content.removeAllViews()
                    if (agents.isEmpty()) {
                        level2Content.addView(emptyHintText(ctx, "桌面端暂无自定义智能体脚本。"))
                        return@launch
                    }
                    agents.forEach { ag ->
                        val active = cur.selectedNewChatAgent?.id == ag.id
                        level2Content.addView(
                            buildSimpleListCard(
                                ctx,
                                ag.name,
                                ag.description.ifBlank { ag.path },
                                if (active) "已选" else if (ag.isGlobal) "全局" else "项目"
                            ) {
                                controller.selectAgentForNewChat(if (active) null else ag)
                                closeLevel2()
                                drawerLayout.closeDrawer(animate = true)
                            }
                        )
                    }
                }
            }
        }
    }

    private fun buildMcpServerCard(ctx: Context, ts: TunnelState, mcp: LsMcpServerState): View {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_card_surface)
            setPadding(AgyStyle.dp(ctx, 12), AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = AgyStyle.dp(ctx, 6) }
        }
        val infoCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        infoCol.addView(
            TextView(ctx).apply {
                text = mcp.serverName
                typeface = AgyStyle.interSemiBold(ctx)
                textSize = 13f
                setTextColor(AgyStyle.color(ctx, R.color.agy_text))
            }
        )
        val statusSub = buildString {
            append(if (mcp.disabled) "已停用" else mcp.status.removePrefix("MCP_SERVER_STATUS_").lowercase())
            if (mcp.toolCount > 0) append(" · ${mcp.toolCount} 工具")
            if (mcp.error.isNotBlank()) append(" · ${mcp.error.take(40)}")
        }
        infoCol.addView(
            TextView(ctx).apply {
                text = statusSub
                typeface = AgyStyle.interRegular(ctx)
                textSize = 11.5f
                setTextColor(
                    AgyStyle.color(
                        ctx,
                        if (mcp.error.isNotBlank()) R.color.agy_error else R.color.agy_text_muted
                    )
                )
            }
        )
        card.addView(infoCol)

        card.addView(
            AgyStyle.createPillButton(ctx, if (mcp.disabled) "启用" else "停用", primary = mcp.disabled) {
                scope.launch {
                    LsRpcClient.toggleMcpServer(ts, mcp.serverName, enabled = mcp.disabled)
                        .onSuccess {
                            onToast("已${if (mcp.disabled) "启用" else "停用"} ${mcp.serverName}")
                            loadCustomTabContent(CustomTab.PLUGINS_MCP)
                        }
                        .onFailure { onToast("切换 MCP 失败：${it.message}") }
                }
            }
        )
        return card
    }

    private fun showNewRuleDialog(ts: TunnelState, activeWorkspace: String) {
        val defaultPath = if (activeWorkspace.isNotBlank()) {
            val sep = if (activeWorkspace.contains('\\')) "\\" else "/"
            "${activeWorkspace.trimEnd('\\', '/')}${sep}.agent${sep}rules${sep}custom.md"
        } else {
            "~/.gemini/GEMINI.md"
        }
        val input = EditText(activity).apply {
            setText(defaultPath)
            typeface = AgyStyle.monoRegular(activity)
            textSize = 12.5f
        }
        AlertDialog.Builder(activity)
            .setTitle("新建规则文件路径")
            .setView(input)
            .setPositiveButton("创建并编辑") { _, _ ->
                val p = input.text.toString().trim()
                if (p.isNotEmpty()) {
                    openRuleEditorSheet(ts, p.substringAfterLast('\\').substringAfterLast('/'), p, "", editable = true)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun openRuleEditorSheet(
        ts: TunnelState,
        title: String,
        path: String,
        initialContent: String,
        editable: Boolean
    ) {
        val dialog = BottomSheetDialog(activity)
        val editor = EditText(activity).apply {
            setText(initialContent)
            typeface = AgyStyle.monoRegular(activity)
            textSize = 12.5f
            isEnabled = editable
            gravity = Gravity.TOP or Gravity.START
            setBackgroundResource(R.drawable.bg_code_block)
            setTextColor(AgyStyle.color(activity, R.color.agy_code_text))
            setPadding(AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 10))
            minLines = 12
        }

        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = title,
            subtitle = path.ifBlank { if (editable) "用户规则" else "只读规则" },
            rightActionLabel = if (editable) "保存" else "复制",
            onRightAction = {
                if (!editable) {
                    AgyStyle.copyToClipboard(activity, title, editor.text.toString())
                    onToast("已复制规则内容")
                    return@createSheetShell
                }
                val content = editor.text.toString()
                scope.launch {
                    val rpcRes = LsRpcClient.writeFile(ts, path, content, overwrite = true)
                    val finalRes = if (rpcRes.isSuccess) rpcRes else AgyApiClient.saveRule(ts, path, content)
                    finalRes.onSuccess {
                        onToast("规则已保存")
                        dialog.dismiss()
                        loadCustomTabContent(CustomTab.RULES)
                    }.onFailure { err ->
                        onToast("保存规则失败：${err.message}")
                    }
                }
            }
        )

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.56f).toInt()
            )
            addView(editor)
        }
        body.addView(scroll)
        dialog.setContentView(root)
        dialog.show()

        if (initialContent.isBlank() && path.isNotBlank()) {
            scope.launch {
                val content = LsRpcClient.readFile(ts, path)
                    .getOrElse { AgyApiClient.readRule(ts, path).getOrDefault("") }
                if (content.isNotBlank()) editor.setText(content)
            }
        }
    }

    private fun openReadOnlyMarkdownSheet(title: String, subtitle: String, markdown: String) {
        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = title,
            subtitle = subtitle,
            rightActionLabel = "复制",
            onRightAction = {
                AgyStyle.copyToClipboard(activity, title, markdown)
                onToast("已复制内容")
            }
        )
        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.6f).toInt()
            )
        }
        val mdView = MarkdownView(activity).apply {
            setMarkdown(markdown, forceExpanded = true)
        }
        scroll.addView(mdView)
        body.addView(scroll)
        dialog.setContentView(root)
        dialog.show()
    }

    private fun buildSimpleListCard(
        ctx: Context,
        title: String,
        subtitle: String,
        badge: String,
        onClick: () -> Unit
    ): View {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setBackgroundResource(R.drawable.bg_card_surface)
            setPadding(AgyStyle.dp(ctx, 12), AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = AgyStyle.dp(ctx, 6) }
            setOnClickListener { onClick() }
        }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(
            TextView(ctx).apply {
                text = title
                typeface = AgyStyle.interSemiBold(ctx)
                textSize = 13f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(AgyStyle.color(ctx, R.color.agy_text))
            }
        )
        if (subtitle.isNotBlank()) {
            col.addView(
                TextView(ctx).apply {
                    text = subtitle
                    typeface = AgyStyle.interRegular(ctx)
                    textSize = 11.5f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
                    setPadding(0, AgyStyle.dp(ctx, 2), 0, 0)
                }
            )
        }
        card.addView(col)
        if (badge.isNotBlank()) {
            card.addView(
                TextView(ctx).apply {
                    text = badge
                    typeface = AgyStyle.interMedium(ctx)
                    textSize = 10.5f
                    setTextColor(AgyStyle.color(ctx, R.color.agy_text_2))
                    setBackgroundResource(R.drawable.bg_pill_subtle)
                    setPadding(AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 3), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 3))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = AgyStyle.dp(ctx, 8) }
                }
            )
        }
        return card
    }

    private fun emptyHintText(ctx: Context, msg: String): TextView {
        return TextView(ctx).apply {
            text = msg
            typeface = AgyStyle.interRegular(ctx)
            textSize = 12f
            setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
            setPadding(AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 8))
        }
    }
}
