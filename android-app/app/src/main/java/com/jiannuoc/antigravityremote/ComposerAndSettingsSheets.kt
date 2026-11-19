package com.jiannuoc.antigravityremote

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object ComposerAndSettingsSheets {

    // ================= 1. [+] ACTION SHEET (MEDIA + @FILES + /COMMANDS) =================

    fun showPlusMenu(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        controller: WorkspaceController,
        initialTab: String = "",
        onPickPhoto: () -> Unit,
        onTakePhoto: () -> Unit,
        onPickFile: () -> Unit,
        onPasteClipboard: () -> Unit,
        onInsertSlash: (String) -> Unit,
        onAttachFileRef: (String, String) -> Unit,
        onToast: (String) -> Unit
    ) {
        val state = controller.currentState()
        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "插入附件、文件或指令",
            subtitle = if (state.activeSupportsImages) {
                "当前模型支持视觉图片直传"
            } else {
                "当前模型不支持视觉，图片将自动转为文件上传"
            },
            rightActionLabel = "关闭",
            onRightAction = { dialog.dismiss() }
        )

        // Top 4 quick media/file actions
        val mediaRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = AgyStyle.dp(activity, 12) }
        }
        listOf(
            Triple(R.drawable.ic_image, "相册", { dialog.dismiss(); onPickPhoto() }),
            Triple(R.drawable.ic_camera, "拍照", { dialog.dismiss(); onTakePhoto() }),
            Triple(R.drawable.ic_paperclip, "文件", { dialog.dismiss(); onPickFile() }),
            Triple(R.drawable.ic_clipboard, "剪贴板", { dialog.dismiss(); onPasteClipboard() })
        ).forEachIndexed { idx, (iconRes, label, action) ->
            val tile = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setBackgroundResource(R.drawable.bg_card_surface)
                setPadding(AgyStyle.dp(activity, 6), AgyStyle.dp(activity, 11), AgyStyle.dp(activity, 6), AgyStyle.dp(activity, 11))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 3) marginEnd = AgyStyle.dp(activity, 7)
                }
                setOnClickListener { action() }
            }
            tile.addView(AgyStyle.icon(activity, iconRes, 18, R.color.agy_text))
            tile.addView(
                TextView(activity).apply {
                    text = label
                    typeface = AgyStyle.interMedium(activity)
                    textSize = 11.5f
                    setTextColor(AgyStyle.color(activity, R.color.agy_text_2))
                    setPadding(0, AgyStyle.dp(activity, 5), 0, 0)
                }
            )
            mediaRow.addView(tile)
        }
        body.addView(mediaRow)

        val filterInput = EditText(activity).apply {
            hint = when (initialTab) {
                "@" -> "搜索工作区文件（如 MainActivity）..."
                "/" -> "筛选斜杠指令（如 plan, goal）..."
                else -> "搜索 @ 工作区文件或 / 斜杠指令..."
            }
            typeface = AgyStyle.interRegular(activity)
            textSize = 13f
            setSingleLine(true)
            setTextColor(AgyStyle.color(activity, R.color.agy_text))
            setHintTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
            setBackgroundResource(R.drawable.bg_card_surface)
            setPadding(AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 9), AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 9))
        }
        body.addView(
            filterInput,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = AgyStyle.dp(activity, 8)
            }
        )

        val resultsBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.45f).toInt()
            )
            addView(resultsBox)
        }
        body.addView(scroll)

        var fileResults: List<LsSearchFileResult> = emptyList()
        var searchJob: Job? = null

        fun renderLists(query: String) {
            val clean = query.trim().removePrefix("@").removePrefix("/")
            resultsBox.removeAllViews()

            if (initialTab != "/" && fileResults.isNotEmpty()) {
                resultsBox.addView(AgyStyle.createSectionTitle(activity, "@ 文件引用 (${fileResults.size})"))
                fileResults.forEach { file ->
                    resultsBox.addView(
                        buildRowCard(
                            activity,
                            R.drawable.ic_file_code,
                            file.relativePath,
                            file.path,
                            "附加"
                        ) {
                            onAttachFileRef(file.absoluteUri, file.path)
                            onToast("已附加 @${file.relativePath}")
                            dialog.dismiss()
                        }
                    )
                }
            }

            if (initialTab != "@") {
                val cmds = state.slashCommands.filter {
                    clean.isEmpty() ||
                        it.name.contains(clean, ignoreCase = true) ||
                        it.description.contains(clean, ignoreCase = true)
                }
                resultsBox.addView(AgyStyle.createSectionTitle(activity, "/ 斜杠指令 (${cmds.size})"))
                if (cmds.isEmpty()) {
                    resultsBox.addView(
                        TextView(activity).apply {
                            text = if (state.slashCommands.isEmpty()) "正在加载桌面斜杠指令..." else "无匹配指令"
                            textSize = 12f
                            setTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
                            setPadding(AgyStyle.dp(activity, 6), AgyStyle.dp(activity, 6), 0, 0)
                        }
                    )
                } else {
                    cmds.take(30).forEach { cmd ->
                        resultsBox.addView(
                            buildRowCard(
                                activity,
                                R.drawable.ic_sparkles,
                                "/${cmd.name}",
                                cmd.description.ifBlank { cmd.title },
                                ""
                            ) {
                                onInsertSlash("/${cmd.name} ")
                                dialog.dismiss()
                            }
                        )
                    }
                }
            }
        }

        fun triggerFileSearch(q: String) {
            searchJob?.cancel()
            val clean = q.trim().removePrefix("@")
            if (clean.isEmpty() && initialTab != "@") {
                fileResults = emptyList()
                renderLists(q)
                return
            }
            searchJob = scope.launch {
                delay(220L)
                val ws = state.activeWorkspacePath.ifBlank { state.projects.firstOrNull()?.primaryPath.orEmpty() }
                LsRpcClient.searchFiles(
                    state = state.tunnelState,
                    query = clean,
                    workspacePathOrUri = ws,
                    conversationId = state.activeCascadeId.orEmpty(),
                    maxResults = 20
                ).onSuccess { res ->
                    fileResults = res
                    renderLists(q)
                }
            }
        }

        filterInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val txt = s?.toString().orEmpty()
                renderLists(txt)
                if (initialTab != "/") triggerFileSearch(txt)
            }
        })

        renderLists("")
        if (initialTab == "@") triggerFileSearch("")

        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.show()
    }

    // ================= 2. MODEL, EFFORT & AGENT SHEET =================

    fun showModelAndEffortSheet(
        activity: AppCompatActivity,
        controller: WorkspaceController
    ) {
        val state = controller.currentState()
        val models = state.userStatus?.models.orEmpty()
        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "模型、思考强度与智能体",
            subtitle = state.userStatus?.planName?.ifBlank { "实时同步桌面配额" } ?: "实时同步桌面配额",
            rightActionLabel = "完成",
            onRightAction = { dialog.dismiss() }
        )

        var currentGroup = state.selectedModelGroup ?: models.firstOrNull()
        var currentEffort = state.selectedEffort

        val effortContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = AgyStyle.dp(activity, 8) }
        }
        body.addView(effortContainer)

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.56f).toInt()
            )
            addView(listBox)
        }
        body.addView(scroll)

        fun renderContent() {
            // Effort picker — hidden when <= 1 variant
            effortContainer.removeAllViews()
            val grp = currentGroup
            if (grp != null && grp.hasMultipleEfforts) {
                effortContainer.visibility = View.VISIBLE
                effortContainer.addView(AgyStyle.createSectionTitle(activity, "思考强度 · ${grp.label}"))
                val segRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setBackgroundResource(R.drawable.bg_card_subtle)
                    setPadding(AgyStyle.dp(activity, 4), AgyStyle.dp(activity, 4), AgyStyle.dp(activity, 4), AgyStyle.dp(activity, 4))
                }
                grp.supportedEfforts.forEach { eff ->
                    val active = eff.equals(currentEffort, ignoreCase = true)
                    segRow.addView(
                        TextView(activity).apply {
                            text = WorkspaceUiState.effortZh(eff)
                            typeface = if (active) AgyStyle.interSemiBold(activity) else AgyStyle.interMedium(activity)
                            textSize = 12.5f
                            gravity = Gravity.CENTER
                            isClickable = true
                            isFocusable = true
                            if (active) setBackgroundResource(R.drawable.bg_card_surface)
                            setTextColor(AgyStyle.color(activity, if (active) R.color.agy_text else R.color.agy_text_muted))
                            setPadding(AgyStyle.dp(activity, 6), AgyStyle.dp(activity, 7), AgyStyle.dp(activity, 6), AgyStyle.dp(activity, 7))
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            setOnClickListener {
                                currentEffort = eff
                                controller.selectModelAndEffort(grp, eff)
                                renderContent()
                            }
                        }
                    )
                }
                effortContainer.addView(segRow)
            } else {
                effortContainer.visibility = View.GONE
            }

            listBox.removeAllViews()
            listBox.addView(AgyStyle.createSectionTitle(activity, "可用模型 (${models.size})"))
            if (models.isEmpty()) {
                listBox.addView(
                    TextView(activity).apply {
                        text = "尚未获取到桌面模型列表，请检查连接后刷新。"
                        textSize = 12.5f
                        setTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
                        setPadding(AgyStyle.dp(activity, 6), AgyStyle.dp(activity, 6), 0, 0)
                    }
                )
            } else {
                models.forEach { m ->
                    val selected = currentGroup?.label == m.label
                    val meta = buildList {
                        add(m.provider)
                        if (m.badge.isNotBlank()) add(m.badge)
                        if (m.supportsImages) add("视觉")
                        if (m.quotaPct.isNotBlank()) add("余量 ${m.quotaPct}")
                    }.joinToString(" · ")

                    val card = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        isClickable = true
                        isFocusable = true
                        setBackgroundResource(if (selected) R.drawable.bg_approval_card else R.drawable.bg_card_surface)
                        setPadding(AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 10))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = AgyStyle.dp(activity, 6) }
                        setOnClickListener {
                            currentGroup = m
                            currentEffort = if (m.hasMultipleEfforts && m.supportedEfforts.contains(currentEffort)) {
                                currentEffort
                            } else {
                                m.defaultEffort
                            }
                            controller.selectModelAndEffort(m, currentEffort)
                            renderContent()
                        }
                    }
                    val col = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    col.addView(
                        TextView(activity).apply {
                            text = m.label
                            typeface = AgyStyle.interSemiBold(activity)
                            textSize = 13.5f
                            setTextColor(AgyStyle.color(activity, R.color.agy_text))
                        }
                    )
                    col.addView(
                        TextView(activity).apply {
                            text = meta
                            typeface = AgyStyle.interRegular(activity)
                            textSize = 11.5f
                            AgyStyle.applyTnum(this)
                            setTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
                            setPadding(0, AgyStyle.dp(activity, 2), 0, 0)
                        }
                    )
                    card.addView(col)
                    if (selected) {
                        card.addView(AgyStyle.icon(activity, R.drawable.ic_check, 16, R.color.agy_text))
                    }
                    listBox.addView(card)
                }
            }

            // Custom Agents from GetAgentScripts (ZERO hardcoded builtinAgents!)
            if (state.agentScripts.isNotEmpty()) {
                val isExistingChat = state.activeCascadeId != null
                listBox.addView(
                    AgyStyle.createSectionTitle(
                        activity,
                        if (isExistingChat) "自定义智能体（切换将新建会话）" else "自定义智能体（绑定新会话）"
                    )
                )
                state.agentScripts.forEach { ag ->
                    val active = state.selectedNewChatAgent?.id == ag.id
                    listBox.addView(
                        buildRowCard(
                            activity,
                            R.drawable.ic_cpu,
                            ag.name,
                            ag.description.ifBlank { ag.path },
                            if (active) "已绑定" else ""
                        ) {
                            controller.selectAgentForNewChat(if (active) null else ag)
                            dialog.dismiss()
                        }
                    )
                }
            }
        }

        renderContent()
        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.show()
    }

    // ================= 3. PERMISSION POLICY SHEET =================

    fun showPermissionPolicySheet(
        activity: AppCompatActivity,
        controller: WorkspaceController
    ) {
        val current = controller.currentState().selectedPolicy
        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "执行权限策略",
            subtitle = "同步桌面端全局策略与当前会话策略"
        )

        PermissionPreset.values().forEach { preset ->
            val selected = preset == current
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setBackgroundResource(if (selected) R.drawable.bg_approval_card else R.drawable.bg_card_surface)
                setPadding(AgyStyle.dp(activity, 14), AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 14), AgyStyle.dp(activity, 12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = AgyStyle.dp(activity, 8) }
                setOnClickListener {
                    controller.updatePermissionPreset(preset)
                    dialog.dismiss()
                }
            }
            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(
                TextView(activity).apply {
                    text = preset.fullLabel
                    typeface = AgyStyle.interSemiBold(activity)
                    textSize = 14f
                    setTextColor(AgyStyle.color(activity, R.color.agy_text))
                }
            )
            col.addView(
                TextView(activity).apply {
                    text = preset.description
                    typeface = AgyStyle.interRegular(activity)
                    textSize = 12f
                    setTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
                    setPadding(0, AgyStyle.dp(activity, 3), 0, 0)
                }
            )
            card.addView(col)
            if (selected) card.addView(AgyStyle.icon(activity, R.drawable.ic_check, 17, R.color.agy_text))
            body.addView(card)
        }

        dialog.setContentView(root)
        dialog.show()
    }

    // ================= 4. PROJECT / BRANCH PICKER & ADD WORKSPACE =================

    fun showProjectPickerSheet(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        controller: WorkspaceController,
        onToast: (String) -> Unit
    ) {
        val state = controller.currentState()
        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "选择工作区项目",
            subtitle = "为新会话绑定本地代码仓库",
            rightActionLabel = "+ 添加目录",
            onRightAction = {
                dialog.dismiss()
                showAddWorkspaceBrowser(activity, scope, controller, onToast)
            }
        )

        body.addView(
            buildRowCard(
                activity,
                R.drawable.ic_chat_side,
                "独立对话（不绑定目录）",
                "适合通用问答、创意讨论与临时排查",
                if (state.activeWorkspacePath.isBlank()) "当前" else ""
            ) {
                controller.selectNewChatWorkspace("", "", "main")
                dialog.dismiss()
            }
        )

        state.projects.forEach { proj ->
            val selected = proj.primaryPath.equals(state.activeWorkspacePath, ignoreCase = true)
            body.addView(
                buildRowCard(
                    activity,
                    R.drawable.ic_folder,
                    proj.name,
                    proj.primaryPath,
                    if (selected) "当前" else proj.defaultBranch
                ) {
                    val defBranch = state.branchesByPath[proj.primaryPath]?.firstOrNull() ?: proj.defaultBranch
                    controller.selectNewChatWorkspace(proj.primaryPath, proj.id, defBranch)
                    dialog.dismiss()
                }
            )
        }

        dialog.setContentView(root)
        dialog.show()
    }

    fun showBranchPickerSheet(
        activity: AppCompatActivity,
        controller: WorkspaceController
    ) {
        val state = controller.currentState()
        val ws = state.activeWorkspacePath
        val branches = state.branchesByPath[ws].orEmpty().ifEmpty { listOf("main") }
        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "选择 Git 分支",
            subtitle = ws.ifBlank { "独立对话" }
        )

        branches.forEach { b ->
            val active = b == state.activeBranch
            body.addView(
                buildRowCard(
                    activity,
                    R.drawable.ic_branch,
                    b,
                    "",
                    if (active) "已选" else ""
                ) {
                    controller.selectNewChatWorkspace(ws, state.activeProjectId, b)
                    dialog.dismiss()
                }
            )
        }

        dialog.setContentView(root)
        dialog.show()
    }

    fun showAddWorkspaceBrowser(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        controller: WorkspaceController,
        onToast: (String) -> Unit
    ) {
        val state = controller.currentState()
        val startDir = state.localUserInfo?.homeDirPath?.ifBlank { null }
            ?: state.activeWorkspacePath.ifBlank { null }
            ?: SecureConfigStore.DEFAULT_WORKSPACE

        val dialog = BottomSheetDialog(activity)
        var currentDir = startDir
        lateinit var pathInput: EditText
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "添加桌面项目目录",
            subtitle = "浏览或直接输入绝对路径",
            rightActionLabel = "添加此目录",
            onRightAction = {
                val targetDir = pathInput.text?.toString()?.trim().orEmpty().ifBlank { currentDir }
                if (targetDir.isNotBlank()) {
                    controller.addTrackedWorkspace(targetDir)
                    dialog.dismiss()
                }
            }
        )

        pathInput = EditText(activity).apply {
            setText(currentDir)
            typeface = AgyStyle.monoRegular(activity)
            textSize = 12.5f
            setSingleLine(true)
            setBackgroundResource(R.drawable.bg_card_surface)
            setPadding(AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 8), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 8))
        }
        val goRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = AgyStyle.dp(activity, 8) }
        }
        pathInput.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = AgyStyle.dp(activity, 6)
        }
        val dirList = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        fun loadDir(dir: String) {
            currentDir = dir.trim()
            pathInput.setText(currentDir)
            dirList.removeAllViews()
            scope.launch {
                LsRpcClient.readDir(state.tunnelState, currentDir)
                    .onSuccess { entries ->
                        dirList.removeAllViews()
                        val dirs = entries.filter { it.isDirectory }
                        if (dirs.isEmpty()) {
                            dirList.addView(
                                TextView(activity).apply {
                                    text = "没有子目录，可直接点击右上角「添加此目录」"
                                    textSize = 12f
                                    setTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
                                    setPadding(AgyStyle.dp(activity, 6), AgyStyle.dp(activity, 8), 0, 0)
                                }
                            )
                        } else {
                            dirs.forEach { entry ->
                                dirList.addView(
                                    buildRowCard(activity, R.drawable.ic_folder, entry.name, entry.path, "") {
                                        loadDir(entry.path)
                                    }
                                )
                            }
                        }
                    }
                    .onFailure { err ->
                        onToast("无法读取目录：${err.message}")
                    }
            }
        }

        goRow.addView(pathInput)
        goRow.addView(AgyStyle.createPillButton(activity, "打开") { loadDir(pathInput.text.toString()) })
        body.addView(goRow)

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.48f).toInt()
            )
            addView(dirList)
        }
        body.addView(scroll)

        loadDir(startDir)
        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.show()
    }

    // ================= 5. [⋮] CONVERSATION ACTIONS SHEET =================

    fun showConversationActionsSheet(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        controller: WorkspaceController,
        onOpenFindInChat: () -> Unit,
        onPrefillComposer: (String) -> Unit,
        onToast: (String) -> Unit
    ) {
        val state = controller.currentState()
        val cid = state.activeCascadeId
        if (cid.isNullOrBlank()) {
            onToast("当前为新会话，发送消息后可使用会话操作")
            return
        }
        val summary = state.summaries.firstOrNull { it.id == cid }
        val isPinned = summary?.annotations?.pinned == true

        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "会话操作",
            subtitle = state.activeTitle
        )

        body.addView(
            buildRowCard(activity, R.drawable.ic_search, "会话内查找", "高亮并定位当前对话中的关键词", "") {
                dialog.dismiss()
                onOpenFindInChat()
            }
        )
        body.addView(
            buildRowCard(activity, R.drawable.ic_share, "导出 Markdown 全文", "预览、复制或通过系统分享完整对话记录", "") {
                dialog.dismiss()
                exportMarkdownDialog(activity, scope, state.tunnelState, cid, state.activeTitle, onToast)
            }
        )
        body.addView(
            buildRowCard(
                activity,
                R.drawable.ic_pin,
                if (isPinned) "取消置顶" else "置顶此会话",
                "与桌面端侧边栏双向同步置顶状态",
                ""
            ) {
                dialog.dismiss()
                controller.togglePinConversation(cid)
            }
        )
        body.addView(
            buildRowCard(activity, R.drawable.ic_file_text, "重命名会话", "修改标题并同步至桌面端", "") {
                dialog.dismiss()
                val input = EditText(activity).apply {
                    setText(state.activeTitle)
                    setSelection(text.length)
                }
                AlertDialog.Builder(activity)
                    .setTitle("重命名会话")
                    .setView(input)
                    .setPositiveButton("保存") { _, _ ->
                        controller.renameConversation(cid, input.text.toString())
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        )
        body.addView(
            buildRowCard(activity, R.drawable.ic_undo, "撤回上一条消息重编", "先检查是否涉及文件改动，再安全撤回", "") {
                dialog.dismiss()
                scope.launch {
                    controller.prepareRevertLastUserMessage()
                        .onSuccess { prep ->
                            showRevertConfirmDialog(activity, controller, prep, onPrefillComposer)
                        }
                        .onFailure { err ->
                            onToast(err.message ?: "无法撤回")
                        }
                }
            }
        )
        body.addView(
            buildRowCard(activity, R.drawable.ic_link, "复制会话深链", AgyApiClient.formatDeepLink(cid), "") {
                AgyStyle.copyToClipboard(activity, "deeplink", AgyApiClient.formatDeepLink(cid))
                onToast("已复制深链 ${AgyApiClient.formatDeepLink(cid)}")
                dialog.dismiss()
            }
        )
        body.addView(
            buildRowCard(activity, R.drawable.ic_trash, "删除此会话", "从桌面端永久移除此对话", "", destructive = true) {
                dialog.dismiss()
                AlertDialog.Builder(activity)
                    .setTitle("删除此会话")
                    .setMessage("确定永久删除「${state.activeTitle}」吗？此操作不可撤销。")
                    .setPositiveButton("删除") { _, _ -> controller.deleteConversation(cid) }
                    .setNegativeButton("取消", null)
                    .show()
            }
        )

        dialog.setContentView(root)
        dialog.show()
    }

    private fun showRevertConfirmDialog(
        activity: AppCompatActivity,
        controller: WorkspaceController,
        prep: WorkspaceController.RevertPreparation,
        onPrefillComposer: (String) -> Unit
    ) {
        if (prep.isFirstMessage) {
            AlertDialog.Builder(activity)
                .setTitle("重编第一条消息")
                .setMessage("该消息为本会话首条提问，无法原地截断。将内容填回输入框并新建会话？")
                .setPositiveButton("新建并填入") { _, _ ->
                    controller.executeRevert(prep, conversationOnly = true, onPrefillComposer = onPrefillComposer)
                }
                .setNegativeButton("取消", null)
                .show()
            return
        }

        val hasCodeEdits = prep.preview.codeEditCount > 0
        val msg = buildString {
            append("将撤回上一条用户消息及其后的所有回复，并把原提问填回输入框。\n\n")
            if (hasCodeEdits) {
                append("检测到此后产生了 ${prep.preview.codeEditCount} 处文件改动：\n")
                prep.preview.affectedFiles.take(5).forEach { append("• ").append(it).append('\n') }
            } else {
                append("此后未检测到磁盘代码文件改动。")
            }
        }
        val builder = AlertDialog.Builder(activity)
            .setTitle("撤回上一条消息")
            .setMessage(msg)
            .setPositiveButton("仅撤回对话（推荐）") { _, _ ->
                controller.executeRevert(prep, conversationOnly = true, onPrefillComposer = onPrefillComposer)
            }
            .setNegativeButton("取消", null)

        if (hasCodeEdits) {
            builder.setNeutralButton("同时回滚文件改动") { _, _ ->
                controller.executeRevert(prep, conversationOnly = false, onPrefillComposer = onPrefillComposer)
            }
        }
        builder.show()
    }

    private fun exportMarkdownDialog(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        ts: TunnelState,
        cascadeId: String,
        title: String,
        onToast: (String) -> Unit
    ) {
        val dialog = BottomSheetDialog(activity)
        var mdContent = ""
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "导出 Markdown",
            subtitle = title,
            rightActionLabel = "系统分享",
            onRightAction = {
                if (mdContent.isNotBlank()) {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, title)
                        putExtra(Intent.EXTRA_TEXT, mdContent)
                    }
                    activity.startActivity(Intent.createChooser(share, "分享会话 Markdown"))
                }
            }
        )
        val mdView = MarkdownView(activity).apply {
            setMarkdown("正在生成 Markdown...", forceExpanded = true)
        }
        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.6f).toInt()
            )
            addView(mdView)
        }
        body.addView(scroll)
        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, AgyStyle.dp(activity, 8), 0, 0)
        }
        footer.addView(
            AgyStyle.createPillButton(activity, "复制 Markdown", primary = true) {
                if (mdContent.isNotBlank()) {
                    AgyStyle.copyToClipboard(activity, title, mdContent)
                    onToast("已复制 Markdown 全文")
                }
            }
        )
        body.addView(footer)

        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.show()

        scope.launch {
            LsRpcClient.convertToMarkdown(ts, cascadeId)
                .onSuccess { md ->
                    mdContent = md
                    mdView.setMarkdown(md.ifBlank { "(空会话)" }, forceExpanded = true)
                }
                .onFailure { err ->
                    mdView.setMarkdown("导出失败：${err.message}", forceExpanded = true)
                }
        }
    }

    // ================= 6. TARGET PC & CONNECTION SETTINGS SHEET =================

    fun showPcAndSettingsSheet(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        controller: WorkspaceController,
        onLogout: () -> Unit,
        onToast: (String) -> Unit
    ) {
        val state = controller.currentState()
        val ts = state.tunnelState
        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "目标电脑与连接设置",
            subtitle = "${ts.username.ifBlank { "账号" }} · ${ts.serverAddr}",
            rightActionLabel = "刷新同步",
            onRightAction = {
                dialog.dismiss()
                controller.refreshAll()
            }
        )

        body.addView(AgyStyle.createSectionTitle(activity, "已绑定桌面电脑 (${ts.pcs.size})"))
        if (ts.pcs.isEmpty()) {
            body.addView(
                TextView(activity).apply {
                    text = "暂无在线电脑节点信息"
                    textSize = 12.5f
                    setTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
                    setPadding(AgyStyle.dp(activity, 6), AgyStyle.dp(activity, 6), 0, AgyStyle.dp(activity, 8))
                }
            )
        } else {
            ts.pcs.forEach { pc ->
                val selected = pc.id == ts.selectedPcId
                val statusStr = when {
                    pc.online && pc.lsReady -> "在线 · LS 就绪 · ${pc.ip}"
                    pc.online -> "在线 · 等待 LS · ${pc.ip}"
                    else -> "离线 · ${pc.ip}"
                }
                body.addView(
                    buildRowCard(
                        activity,
                        R.drawable.ic_monitor,
                        pc.name.ifBlank { pc.id },
                        statusStr,
                        if (selected) "当前" else ""
                    ) {
                        if (!selected) {
                            dialog.dismiss()
                            controller.switchPc(pc.id)
                        }
                    }
                )
            }
        }

        body.addView(AgyStyle.createSectionTitle(activity, "桌面端 Google 账号"))
        val accountSubtitle = buildString {
            val email = state.userStatus?.email.orEmpty()
            if (email.isNotBlank()) append(email)
            else if (state.needsDesktopSignIn) append("桌面端未登录 Google 账号")
            else append("已连接桌面账号")
            state.userStatus?.planName?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
        }
        body.addView(
            buildRowCard(
                activity,
                R.drawable.ic_shield,
                "桌面端 Google 授权登录",
                accountSubtitle,
                if (state.needsDesktopSignIn) "待授权" else "正常"
            ) {
                dialog.dismiss()
                startDesktopGoogleSignIn(activity, scope, controller, onToast)
            }
        )

        body.addView(
            LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, AgyStyle.dp(activity, 12), 0, 0)
                addView(
                    AgyStyle.createPillButton(activity, "退出当前账号", destructive = true) {
                        dialog.dismiss()
                        AlertDialog.Builder(activity)
                            .setTitle("退出登录")
                            .setMessage("退出将断开 WireGuard 隧道并清除本机保存的会话密钥。")
                            .setPositiveButton("退出") { _, _ -> onLogout() }
                            .setNegativeButton("取消", null)
                            .show()
                    }
                )
            }
        )

        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.show()
    }

    fun startDesktopGoogleSignIn(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        controller: WorkspaceController,
        onToast: (String) -> Unit
    ) {
        val ts = controller.currentState().tunnelState
        scope.launch {
            val begin = AgyApiClient.beginSignIn(ts)
            begin.onSuccess { res ->
                if (res.signedIn) {
                    onToast("桌面端已完成登录")
                    controller.refreshAll()
                    return@onSuccess
                }
                val target = res.authUrl.ifBlank { "/__agy/signin" }
                DedicatedWebSheet.show(
                    activity = activity,
                    scope = scope,
                    tunnelState = ts,
                    title = "桌面端 Google 授权",
                    subtitle = "完成后自动回传授权票据至桌面",
                    targetUrlOrPath = target,
                    useTunnelProxy = !target.startsWith("http", ignoreCase = true) ||
                        target.startsWith(ts.targetUrl.trimEnd('/'), ignoreCase = true),
                    interceptOAuthCallback = true,
                    onToast = onToast,
                    onDismissed = { controller.refreshAll() }
                )
            }.onFailure { err ->
                onToast("发起桌面授权失败：${err.message}")
            }
        }
    }

    // ================= SHARED HELPER =================

    private fun buildRowCard(
        ctx: Context,
        iconRes: Int,
        title: String,
        subtitle: String,
        badge: String,
        destructive: Boolean = false,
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
        card.addView(
            AgyStyle.icon(ctx, iconRes, 17, if (destructive) R.color.agy_error else R.color.agy_text_2)
        )
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = AgyStyle.dp(ctx, 11)
            }
        }
        col.addView(
            TextView(ctx).apply {
                text = title
                typeface = AgyStyle.interSemiBold(ctx)
                textSize = 13.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(AgyStyle.color(ctx, if (destructive) R.color.agy_error else R.color.agy_text))
            }
        )
        if (subtitle.isNotBlank()) {
            col.addView(
                TextView(ctx).apply {
                    text = subtitle
                    typeface = AgyStyle.interRegular(ctx)
                    textSize = 11.5f
                    maxLines = 1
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
                    typeface = AgyStyle.interSemiBold(ctx)
                    textSize = 11f
                    setTextColor(AgyStyle.color(ctx, R.color.agy_text_2))
                    setBackgroundResource(R.drawable.bg_pill_subtle)
                    setPadding(AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 3), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 3))
                }
            )
        }
        return card
    }

    private fun expandSheet(dialog: BottomSheetDialog) {
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                BottomSheetBehavior.from(sheet).apply {
                    state = BottomSheetBehavior.STATE_EXPANDED
                    skipCollapsed = true
                }
            }
        }
    }
}
