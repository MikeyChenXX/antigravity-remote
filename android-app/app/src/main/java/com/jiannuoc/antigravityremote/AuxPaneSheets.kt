package com.jiannuoc.antigravityremote

import android.content.Context
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.TreeMap
import java.util.UUID

object AuxPaneSheets {

    fun showAuxPane(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        controller: WorkspaceController,
        onAttachArtifactComment: (LsArtifactSnapshot) -> Unit,
        onAttachFileRef: (String, String) -> Unit,
        onToast: (String) -> Unit
    ) {
        val dialog = BottomSheetDialog(activity)
        val state = controller.currentState()
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "辅助面板",
            subtitle = state.activeTitle,
            rightActionLabel = "刷新",
            onRightAction = {
                controller.refreshSidecars()
                controller.refreshBackgroundTasks()
                onToast("已刷新辅助面板数据")
            }
        )

        val searchBox = EditText(activity).apply {
            hint = "筛选工具、产物或后台任务..."
            typeface = AgyStyle.interRegular(activity)
            textSize = 13f
            setTextColor(AgyStyle.color(activity, R.color.agy_text))
            setHintTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
            setBackgroundResource(R.drawable.bg_card_surface)
            setPadding(AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 9), AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 9))
            setSingleLine(true)
        }
        body.addView(
            searchBox,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = AgyStyle.dp(activity, 10)
            }
        )

        val listContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.66f).toInt()
            )
            addView(listContainer)
        }
        body.addView(scroll)

        fun renderList(filter: String) {
            val q = filter.trim()
            listContainer.removeAllViews()

            data class EngAction(val iconRes: Int, val title: String, val sub: String, val badge: String, val onClick: () -> Unit)
            val actions = listOf(
                EngAction(
                    R.drawable.ic_diff,
                    "代码变更审阅",
                    "查看当前会话涉及的所有文件 Unified Diff",
                    if (state.fileDiffs.isNotEmpty()) state.fileDiffs.size.toString() else ""
                ) {
                    dialog.dismiss()
                    showDiffReviewer(activity, scope, controller, onToast)
                },
                EngAction(
                    R.drawable.ic_file_code,
                    "查看源码文件",
                    "浏览桌面工作区目录并阅读源码或 @ 引用",
                    ""
                ) {
                    dialog.dismiss()
                    showFileBrowser(activity, scope, controller, onAttachFileRef, onToast)
                },
                EngAction(
                    R.drawable.ic_terminal,
                    "桌面实时终端",
                    "直连桌面端交互式终端流与实时输入",
                    ""
                ) {
                    dialog.dismiss()
                    showLiveTerminal(activity, scope, controller, onToast)
                },
                EngAction(
                    R.drawable.ic_globe,
                    "本地端口预览",
                    "访问 Web Sidecar 服务或探测 localhost 端口",
                    if (state.webSidecars.isNotEmpty()) state.webSidecars.size.toString() else ""
                ) {
                    dialog.dismiss()
                    showPortPreview(activity, scope, controller, onToast)
                },
                EngAction(
                    R.drawable.ic_chat_side,
                    "旁路临时追问",
                    "不打断主对话流，发起独立轻量子对话",
                    ""
                ) {
                    dialog.dismiss()
                    showSideQuestion(activity, scope, controller, onToast)
                }
            ).filter { q.isEmpty() || it.title.contains(q, ignoreCase = true) || it.sub.contains(q, ignoreCase = true) }

            if (actions.isNotEmpty()) {
                listContainer.addView(AgyStyle.createSectionTitle(activity, "工程工具"))
                actions.forEach { a ->
                    listContainer.addView(buildActionRow(activity, a.iconRes, a.title, a.sub, a.badge, a.onClick))
                }
            }

            // Artifacts
            val artifacts = state.artifacts.filter {
                q.isEmpty() || it.name.contains(q, ignoreCase = true) || it.summary.contains(q, ignoreCase = true)
            }
            if (artifacts.isNotEmpty()) {
                listContainer.addView(AgyStyle.createSectionTitle(activity, "产物文档 (${artifacts.size})"))
                artifacts.forEachIndexed { idx, snap ->
                    listContainer.addView(
                        buildActionRow(
                            activity,
                            R.drawable.ic_file_text,
                            snap.name,
                            snap.summary.ifBlank { snap.path },
                            "阅读"
                        ) {
                            dialog.dismiss()
                            showArtifactReader(
                                activity = activity,
                                scope = scope,
                                state = state,
                                artifacts = state.artifacts,
                                initialIndex = state.artifacts.indexOf(snap).coerceAtLeast(idx),
                                onAttachArtifactComment = onAttachArtifactComment,
                                onToast = onToast
                            )
                        }
                    )
                }
            }

            // Subagents
            val subs = state.subtrajectories.filter {
                q.isEmpty() || it.title.contains(q, ignoreCase = true) || it.role.contains(q, ignoreCase = true)
            }
            if (subs.isNotEmpty()) {
                listContainer.addView(AgyStyle.createSectionTitle(activity, "子智能体 (${subs.size})"))
                subs.forEach { sub ->
                    val statusBadge = if (sub.fullyIdle) "完成" else "运行中"
                    listContainer.addView(
                        buildActionRow(
                            activity,
                            R.drawable.ic_cpu,
                            sub.title,
                            "${sub.role} · ${sub.steps.size} 步",
                            statusBadge
                        ) {
                            dialog.dismiss()
                            showSubagentTimeline(activity, sub, onToast)
                        }
                    )
                }
            }

            // Background Tasks
            val tasks = state.backgroundTasks.filter {
                q.isEmpty() || it.toolSummary.contains(q, ignoreCase = true) || it.description.contains(q, ignoreCase = true)
            }
            if (tasks.isNotEmpty()) {
                listContainer.addView(AgyStyle.createSectionTitle(activity, "后台任务 (${tasks.size})"))
                tasks.forEach { task ->
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setBackgroundResource(R.drawable.bg_card_surface)
                        setPadding(AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 10))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = AgyStyle.dp(activity, 6) }
                        setOnClickListener {
                            dialog.dismiss()
                            showBackgroundTaskLog(activity, scope, controller, task, onToast)
                        }
                    }
                    row.addView(AgyStyle.icon(activity, R.drawable.ic_terminal, 16, R.color.agy_text_2))
                    val col = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = AgyStyle.dp(activity, 10)
                            marginEnd = AgyStyle.dp(activity, 8)
                        }
                    }
                    col.addView(
                        TextView(activity).apply {
                            text = task.toolSummary.ifBlank { task.toolName.ifBlank { "后台任务" } }
                            typeface = AgyStyle.interSemiBold(activity)
                            textSize = 13f
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            setTextColor(AgyStyle.color(activity, R.color.agy_text))
                        }
                    )
                    if (task.description.isNotBlank()) {
                        col.addView(
                            TextView(activity).apply {
                                text = task.description
                                typeface = AgyStyle.monoRegular(activity)
                                textSize = 11f
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
                            }
                        )
                    }
                    row.addView(col)
                    if (task.stepIndex >= 0) {
                        row.addView(
                            AgyStyle.createPillButton(activity, "停止", destructive = true) {
                                controller.stopBackgroundTask(task)
                                dialog.dismiss()
                            }
                        )
                    }
                    listContainer.addView(row)
                }
            }
        }

        renderList("")
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                renderList(s?.toString().orEmpty())
            }
        })

        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.show()
    }

    // ================= 1. CODE DIFF REVIEWER =================

    fun showDiffReviewer(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        controller: WorkspaceController,
        onToast: (String) -> Unit
    ) {
        val state = controller.currentState()
        val cid = state.activeCascadeId
        if (cid.isNullOrBlank()) {
            onToast("当前为新会话，尚无代码变更")
            return
        }

        val dialog = BottomSheetDialog(activity)
        var currentDiffText = ""
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "代码变更审阅",
            subtitle = state.activeTitle,
            rightActionLabel = "复制 Diff",
            onRightAction = {
                if (currentDiffText.isNotBlank()) {
                    AgyStyle.copyToClipboard(activity, "diff", currentDiffText)
                    onToast("已复制当前文件 Diff")
                }
            }
        )

        val tabsScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = AgyStyle.dp(activity, 8) }
        }
        val tabsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        tabsScroll.addView(tabsRow)
        body.addView(tabsScroll)

        val pathHeader = TextView(activity).apply {
            typeface = AgyStyle.monoMedium(activity)
            textSize = 11.5f
            setTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
            setPadding(AgyStyle.dp(activity, 2), 0, 0, AgyStyle.dp(activity, 6))
        }
        body.addView(pathHeader)

        val diffTextView = TextView(activity).apply {
            text = "正在加载代码变更..."
            typeface = AgyStyle.monoRegular(activity)
            textSize = 11.5f
            setTextColor(AgyStyle.color(activity, R.color.agy_code_text))
            setLineSpacing(AgyStyle.dp(activity, 2).toFloat(), 1.05f)
            setTextIsSelectable(true)
            setHorizontallyScrolling(true)
        }
        val hScroll = HorizontalScrollView(activity).apply {
            addView(diffTextView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val vScroll = ScrollView(activity).apply {
            setBackgroundResource(R.drawable.bg_code_block)
            setPadding(AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 8), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.62f).toInt()
            )
            addView(hScroll)
        }
        body.addView(vScroll)

        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.show()

        scope.launch {
            val diffs = LsRpcClient.getTrajectoryFileDiffs(state.tunnelState, cid)
                .getOrDefault(state.fileDiffs)
                .filterNot { it.isNoop }
            if (diffs.isEmpty()) {
                diffTextView.text = "当前会话暂无记录到的文件改动。"
                return@launch
            }
            var selectedIdx = 0
            fun renderSelected() {
                tabsRow.removeAllViews()
                diffs.forEachIndexed { idx, diff ->
                    val shortName = diff.path.substringAfterLast('\\').substringAfterLast('/').ifBlank { "文件 #${idx + 1}" }
                    val active = idx == selectedIdx
                    tabsRow.addView(
                        TextView(activity).apply {
                            text = shortName
                            typeface = if (active) AgyStyle.monoMedium(activity) else AgyStyle.monoRegular(activity)
                            textSize = 11.5f
                            setBackgroundResource(if (active) R.drawable.bg_pill_graphite else R.drawable.bg_pill_surface)
                            setTextColor(AgyStyle.color(activity, if (active) R.color.agy_on_primary else R.color.agy_text_2))
                            setPadding(AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 5), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 5))
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { marginEnd = AgyStyle.dp(activity, 6) }
                            setOnClickListener {
                                selectedIdx = idx
                                renderSelected()
                            }
                        }
                    )
                }
                val item = diffs[selectedIdx]
                pathHeader.text = item.path.ifBlank { item.uri }
                val unified = StepMapper.computeUnifiedDiff(item.originalContent, item.modifiedContent)
                currentDiffText = unified
                if (unified.isBlank()) {
                    diffTextView.text = "（无文本行差异）"
                } else {
                    diffTextView.setText(AgyStyle.buildDiffSpannable(activity, unified), TextView.BufferType.SPANNABLE)
                }
            }
            renderSelected()
        }
    }

    // ================= 2. SOURCE FILE BROWSER & READER =================

    fun showFileBrowser(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        controller: WorkspaceController,
        onAttachFileRef: (String, String) -> Unit,
        onToast: (String) -> Unit
    ) {
        val state = controller.currentState()
        val startDir = state.activeWorkspacePath.ifBlank {
            state.projects.firstOrNull()?.primaryPath.orEmpty()
        }.ifBlank {
            state.localUserInfo?.homeDirPath.orEmpty()
        }
        if (startDir.isBlank()) {
            onToast("未找到可浏览的工作区目录")
            return
        }

        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "查看源码文件",
            subtitle = startDir,
            rightActionLabel = "关闭",
            onRightAction = { dialog.dismiss() }
        )

        val pathBanner = TextView(activity).apply {
            text = startDir
            typeface = AgyStyle.monoRegular(activity)
            textSize = 11.5f
            setTextColor(AgyStyle.color(activity, R.color.agy_text_2))
            setBackgroundResource(R.drawable.bg_card_subtle)
            setPadding(AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 7), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 7))
        }
        body.addView(
            pathBanner,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = AgyStyle.dp(activity, 8)
            }
        )

        val entriesContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.62f).toInt()
            )
            addView(entriesContainer)
        }
        body.addView(scroll)

        fun loadDir(dirPath: String) {
            pathBanner.text = dirPath
            entriesContainer.removeAllViews()
            entriesContainer.addView(
                TextView(activity).apply {
                    text = "正在读取目录..."
                    typeface = AgyStyle.interRegular(activity)
                    textSize = 12.5f
                    setTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
                    setPadding(AgyStyle.dp(activity, 8), AgyStyle.dp(activity, 10), 0, 0)
                }
            )
            scope.launch {
                val res = LsRpcClient.readDir(state.tunnelState, dirPath, state.activeCascadeId.orEmpty())
                entriesContainer.removeAllViews()
                val parent = parentPathOf(dirPath)
                if (parent != null && parent != dirPath) {
                    entriesContainer.addView(
                        buildActionRow(activity, R.drawable.ic_chevron_left, "..", "返回上级目录", "") {
                            loadDir(parent)
                        }
                    )
                }
                res.onSuccess { entries ->
                    if (entries.isEmpty()) {
                        entriesContainer.addView(
                            TextView(activity).apply {
                                text = "空目录"
                                setTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
                                setPadding(AgyStyle.dp(activity, 8), AgyStyle.dp(activity, 8), 0, 0)
                            }
                        )
                    } else {
                        entries.forEach { entry ->
                            entriesContainer.addView(
                                buildActionRow(
                                    activity,
                                    if (entry.isDirectory) R.drawable.ic_folder else R.drawable.ic_file_code,
                                    entry.name,
                                    if (entry.isDirectory) "目录" else "文件",
                                    ""
                                ) {
                                    if (entry.isDirectory) {
                                        loadDir(entry.path)
                                    } else {
                                        showFileViewer(activity, scope, state, entry, onAttachFileRef, onToast)
                                    }
                                }
                            )
                        }
                    }
                }.onFailure { err ->
                    entriesContainer.addView(
                        TextView(activity).apply {
                            text = "读取目录失败：${err.message}"
                            setTextColor(AgyStyle.color(activity, R.color.agy_error))
                            setPadding(AgyStyle.dp(activity, 8), AgyStyle.dp(activity, 8), 0, 0)
                        }
                    )
                }
            }
        }

        loadDir(startDir)
        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.show()
    }

    private fun showFileViewer(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        state: WorkspaceUiState,
        entry: LsDirEntry,
        onAttachFileRef: (String, String) -> Unit,
        onToast: (String) -> Unit
    ) {
        val dialog = BottomSheetDialog(activity)
        var loadedText = ""
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = entry.name,
            subtitle = entry.path,
            rightActionLabel = "@ 引用",
            onRightAction = {
                onAttachFileRef(entry.uri.ifBlank { AgyApiClient.pathToFileUri(entry.path) }, entry.path)
                onToast("已附加 @${entry.name}")
                dialog.dismiss()
            }
        )

        val codeTv = TextView(activity).apply {
            text = "正在读取文件..."
            typeface = AgyStyle.monoRegular(activity)
            textSize = 11.5f
            setTextColor(AgyStyle.color(activity, R.color.agy_code_text))
            setLineSpacing(AgyStyle.dp(activity, 2).toFloat(), 1.05f)
            setTextIsSelectable(true)
            setHorizontallyScrolling(true)
        }
        val hScroll = HorizontalScrollView(activity).apply {
            addView(codeTv, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val vScroll = ScrollView(activity).apply {
            setBackgroundResource(R.drawable.bg_code_block)
            setPadding(AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 8), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.62f).toInt()
            )
            addView(hScroll)
        }
        body.addView(vScroll)

        val copyRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, AgyStyle.dp(activity, 8), 0, 0)
        }
        copyRow.addView(
            AgyStyle.createPillButton(activity, "复制全文") {
                if (loadedText.isNotEmpty()) {
                    AgyStyle.copyToClipboard(activity, entry.name, loadedText)
                    onToast("已复制文件内容")
                }
            }
        )
        body.addView(copyRow)

        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.show()

        scope.launch {
            LsRpcClient.readFile(state.tunnelState, entry.path, state.activeCascadeId.orEmpty())
                .onSuccess { content ->
                    loadedText = content
                    codeTv.text = if (content.length > 80_000) {
                        content.take(80_000) + "\n… 文件较大，仅显示前 80,000 字符"
                    } else {
                        content.ifEmpty { "(空文件)" }
                    }
                }
                .onFailure { err ->
                    codeTv.text = "读取文件失败：${err.message}"
                }
        }
    }

    // ================= 3. TABBED ARTIFACT READER =================

    fun showArtifactReader(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        state: WorkspaceUiState,
        artifacts: List<LsArtifactSnapshot>,
        initialIndex: Int = 0,
        fallbackUri: String = "",
        onAttachArtifactComment: (LsArtifactSnapshot) -> Unit,
        onToast: (String) -> Unit
    ) {
        val baseList = artifacts.toMutableList()
        var resolvedIndex = initialIndex
        if (fallbackUri.isNotBlank()) {
            val targetPath = AgyApiClient.fileUriToPath(fallbackUri)
            val existingIdx = baseList.indexOfFirst {
                it.absoluteUri.equals(fallbackUri, ignoreCase = true) ||
                    (targetPath.isNotBlank() && AgyApiClient.fileUriToPath(it.absoluteUri).equals(targetPath, ignoreCase = true))
            }
            if (existingIdx >= 0) {
                resolvedIndex = existingIdx
            } else {
                baseList.add(
                    LsArtifactSnapshot(
                        index = baseList.size,
                        name = targetPath.substringAfterLast('\\').substringAfterLast('/').ifBlank { "产物文档" },
                        absoluteUri = fallbackUri,
                        path = targetPath,
                        content = ""
                    )
                )
                resolvedIndex = baseList.lastIndex
            }
        }
        val list = baseList.toList()
        if (list.isEmpty()) {
            onToast("当前会话暂无产物文档")
            return
        }

        val dialog = BottomSheetDialog(activity)
        var selectedIdx = resolvedIndex.coerceIn(0, list.lastIndex)
        val contentCache = HashMap<String, String>()

        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "产物文档",
            subtitle = list[selectedIdx].name,
            rightActionLabel = "挂入批注",
            onRightAction = {
                val cur = list[selectedIdx]
                onAttachArtifactComment(cur)
                onToast("已将「${cur.name}」挂入输入框批注")
                dialog.dismiss()
            }
        )

        val tabsScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            visibility = if (list.size > 1) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = AgyStyle.dp(activity, 8) }
        }
        val tabsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        tabsScroll.addView(tabsRow)
        body.addView(tabsScroll)

        val mdView = MarkdownView(activity)
        val vScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.65f).toInt()
            )
            addView(mdView)
        }
        body.addView(vScroll)

        fun renderTab() {
            tabsRow.removeAllViews()
            list.forEachIndexed { idx, item ->
                val active = idx == selectedIdx
                tabsRow.addView(
                    TextView(activity).apply {
                        text = item.name
                        typeface = if (active) AgyStyle.interSemiBold(activity) else AgyStyle.interRegular(activity)
                        textSize = 12f
                        setBackgroundResource(if (active) R.drawable.bg_pill_graphite else R.drawable.bg_pill_surface)
                        setTextColor(AgyStyle.color(activity, if (active) R.color.agy_on_primary else R.color.agy_text_2))
                        setPadding(AgyStyle.dp(activity, 11), AgyStyle.dp(activity, 5), AgyStyle.dp(activity, 11), AgyStyle.dp(activity, 5))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = AgyStyle.dp(activity, 6) }
                        setOnClickListener {
                            selectedIdx = idx
                            renderTab()
                        }
                    }
                )
            }
            val current = list[selectedIdx]
            val cached = contentCache[current.absoluteUri] ?: current.content
            if (cached.isNotBlank()) {
                mdView.setMarkdown(cached, forceExpanded = true)
            } else {
                mdView.setMarkdown("正在加载产物内容...", forceExpanded = true)
                scope.launch {
                    LsRpcClient.readFile(state.tunnelState, current.absoluteUri, state.activeCascadeId.orEmpty())
                        .onSuccess { text ->
                            contentCache[current.absoluteUri] = text
                            if (list[selectedIdx].absoluteUri == current.absoluteUri) {
                                mdView.setMarkdown(text.ifBlank { "(空文档)" }, forceExpanded = true)
                            }
                        }
                        .onFailure { err ->
                            mdView.setMarkdown("读取产物失败：${err.message}", forceExpanded = true)
                        }
                }
            }
        }

        renderTab()
        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.show()
    }

    // ================= 4. LIVE DESKTOP TERMINAL =================

    fun showLiveTerminal(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        controller: WorkspaceController,
        onToast: (String) -> Unit
    ) {
        val state = controller.currentState()
        val ts = state.tunnelState
        val dialog = BottomSheetDialog(activity)

        var activeTerminalId = ""
        var createdByUs = false
        val inputStreamId = UUID.randomUUID().toString()
        var inputOffset = 0L
        val inputMutex = Mutex()
        var streamHandle: LsStreamHandle? = null
        val outputBuf = StringBuilder()

        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "桌面实时终端",
            subtitle = state.activeWorkspacePath.ifBlank { "桌面默认目录" },
            rightActionLabel = "关闭终端",
            onRightAction = {
                val tid = activeTerminalId
                dialog.dismiss()
                if (tid.isNotBlank() && createdByUs) {
                    scope.launch { LsRpcClient.closeTerminal(ts, tid) }
                }
            }
        )

        val outputTv = TextView(activity).apply {
            text = "正在连接桌面终端..."
            typeface = AgyStyle.monoRegular(activity)
            textSize = 11.5f
            setTextColor(AgyStyle.color(activity, R.color.agy_code_text))
            setLineSpacing(AgyStyle.dp(activity, 2).toFloat(), 1.05f)
            setTextIsSelectable(true)
        }
        val outputScroll = ScrollView(activity).apply {
            setBackgroundResource(R.drawable.bg_code_block)
            setPadding(AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.48f).toInt()
            ).apply { bottomMargin = AgyStyle.dp(activity, 8) }
            addView(outputTv)
        }
        body.addView(outputScroll)

        fun sendRaw(raw: String) {
            val tid = activeTerminalId
            if (tid.isBlank()) return
            scope.launch {
                inputMutex.withLock {
                    LsRpcClient.sendTerminalInput(ts, tid, inputStreamId, inputOffset, raw)
                        .onSuccess { newOffset -> inputOffset = newOffset }
                        .onFailure { err -> onToast("发送终端输入失败：${err.message}") }
                }
            }
        }

        // Quick keys row
        val quickRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = AgyStyle.dp(activity, 8) }
        }
        listOf(
            "Ctrl+C" to "\u0003",
            "Tab" to "\t",
            "Enter" to "\r",
            "清屏" to "clear\r"
        ).forEach { (label, seq) ->
            quickRow.addView(
                AgyStyle.createPillButton(activity, label) {
                    if (label == "清屏") {
                        outputBuf.setLength(0)
                        outputTv.text = ""
                    }
                    sendRaw(seq)
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = AgyStyle.dp(activity, 6)
                }
            )
        }
        body.addView(quickRow)

        val inputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cmdInput = EditText(activity).apply {
            hint = "输入命令后点击发送..."
            typeface = AgyStyle.monoRegular(activity)
            textSize = 13f
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEND
            setTextColor(AgyStyle.color(activity, R.color.agy_text))
            setHintTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
            setBackgroundResource(R.drawable.bg_card_surface)
            setPadding(AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 9), AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = AgyStyle.dp(activity, 8)
            }
        }
        fun submitCmd() {
            val txt = cmdInput.text?.toString().orEmpty()
            cmdInput.setText("")
            sendRaw("$txt\r")
        }
        cmdInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitCmd()
                true
            } else {
                false
            }
        }
        inputRow.addView(cmdInput)
        inputRow.addView(AgyStyle.createPillButton(activity, "发送", primary = true) { submitCmd() })
        body.addView(inputRow)

        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.setOnDismissListener {
            streamHandle?.cancel()
            streamHandle = null
        }
        dialog.show()

        scope.launch {
            val existing = LsRpcClient.listTerminals(ts, state.activeCascadeId.orEmpty(), state.activeWorkspacePath)
                .getOrDefault(emptyList())
                .firstOrNull()
            val term = if (existing != null) {
                existing
            } else {
                createdByUs = true
                LsRpcClient.createTerminal(ts, state.activeWorkspacePath, state.activeCascadeId.orEmpty())
                    .getOrElse { err ->
                        outputTv.text = "无法创建桌面终端：${err.message}"
                        return@launch
                    }
            }
            activeTerminalId = term.terminalId
            outputTv.text = "已连接终端 (${term.title} · PID ${term.pid})\n"
            outputBuf.append(outputTv.text)

            streamHandle = LsRpcClient.streamTerminalOutput(
                state = ts,
                terminalId = term.terminalId,
                onFrame = { frame ->
                    activity.runOnUiThread {
                        if (frame.text.isNotEmpty()) {
                            if (outputBuf.length > 120_000) outputBuf.delete(0, outputBuf.length - 80_000)
                            outputBuf.append(StepMapper.stripAnsi(frame.text))
                            outputTv.text = outputBuf.toString()
                            outputScroll.post { outputScroll.fullScroll(View.FOCUS_DOWN) }
                        }
                        if (frame.exitCode != null) {
                            outputBuf.append("\n[进程退出，exit=${frame.exitCode}]\n")
                            outputTv.text = outputBuf.toString()
                        }
                    }
                },
                onError = { err ->
                    activity.runOnUiThread {
                        outputBuf.append("\n[终端流中断: $err]\n")
                        outputTv.text = outputBuf.toString()
                    }
                },
                onClosed = {}
            )
        }
    }

    // ================= 5. LOCAL PORT & WEB SIDECAR PREVIEW =================

    fun showPortPreview(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        controller: WorkspaceController,
        onToast: (String) -> Unit
    ) {
        val state = controller.currentState()
        val ts = state.tunnelState
        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "本地端口预览",
            subtitle = "桌面 localhost 服务与 Web Sidecar",
            rightActionLabel = "关闭",
            onRightAction = { dialog.dismiss() }
        )

        if (state.webSidecars.isNotEmpty()) {
            body.addView(AgyStyle.createSectionTitle(activity, "运行中的 Web Sidecar"))
            state.webSidecars.forEach { sc ->
                body.addView(
                    buildActionRow(
                        activity,
                        R.drawable.ic_globe,
                        sc.displayName,
                        if (sc.webPort > 0) "端口 :${sc.webPort}" else sc.baseUrl,
                        "打开"
                    ) {
                        dialog.dismiss()
                        val target = if (sc.webPort > 0) "/__agy/sidecar/${sc.webPort}/" else sc.baseUrl
                        DedicatedWebSheet.show(
                            activity = activity,
                            scope = scope,
                            tunnelState = ts,
                            title = sc.displayName,
                            subtitle = target,
                            targetUrlOrPath = target,
                            useTunnelProxy = true,
                            onToast = onToast
                        )
                    }
                )
            }
        }

        body.addView(AgyStyle.createSectionTitle(activity, "手动探测桌面 localhost 端口"))
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val portInput = EditText(activity).apply {
            hint = "端口 (如 3000)"
            typeface = AgyStyle.monoRegular(activity)
            textSize = 13f
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setBackgroundResource(R.drawable.bg_card_surface)
            setPadding(AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 8), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 8))
            layoutParams = LinearLayout.LayoutParams(AgyStyle.dp(activity, 108), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = AgyStyle.dp(activity, 6)
            }
        }
        val pathInput = EditText(activity).apply {
            setText("/")
            hint = "/路径"
            typeface = AgyStyle.monoRegular(activity)
            textSize = 13f
            setSingleLine(true)
            setBackgroundResource(R.drawable.bg_card_surface)
            setPadding(AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 8), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = AgyStyle.dp(activity, 6)
            }
        }
        val previewOut = TextView(activity).apply {
            text = "输入端口号后点击探测，将通过 /__agy/api/loopback-fetch 返回响应正文。"
            typeface = AgyStyle.monoRegular(activity)
            textSize = 11.5f
            setTextColor(AgyStyle.color(activity, R.color.agy_code_text))
            setTextIsSelectable(true)
        }
        val probeBtn = AgyStyle.createPillButton(activity, "探测", primary = true) {
            val port = portInput.text?.toString()?.trim()?.toIntOrNull()
            if (port == null || port !in 1..65535) {
                onToast("请输入有效端口号 (1-65535)")
                return@createPillButton
            }
            val p = pathInput.text?.toString()?.trim().orEmpty().ifBlank { "/" }
            previewOut.text = "正在请求 http://127.0.0.1:$port$p ..."
            scope.launch {
                AgyApiClient.fetchLoopbackPreview(ts, port, p)
                    .onSuccess { res ->
                        previewOut.text = if (res.noListener) {
                            "端口 :$port 当前没有监听进程。"
                        } else {
                            "HTTP ${res.statusCode} · ${res.contentType}\n\n${res.bodyText.take(20_000)}"
                        }
                    }
                    .onFailure { err ->
                        previewOut.text = "探测失败：${err.message}"
                    }
            }
        }
        row.addView(portInput)
        row.addView(pathInput)
        row.addView(probeBtn)
        body.addView(row)

        val outScroll = ScrollView(activity).apply {
            setBackgroundResource(R.drawable.bg_code_block)
            setPadding(AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 10), AgyStyle.dp(activity, 10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.36f).toInt()
            ).apply { topMargin = AgyStyle.dp(activity, 10) }
            addView(previewOut)
        }
        body.addView(outScroll)

        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.show()
    }

    // ================= 6. SIDE QUESTION SHEET =================

    fun showSideQuestion(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        controller: WorkspaceController,
        onToast: (String) -> Unit
    ) {
        val state = controller.currentState()
        val ts = state.tunnelState
        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = "旁路临时追问",
            subtitle = "独立于当前主对话的轻量子会话",
            rightActionLabel = "关闭",
            onRightAction = { dialog.dismiss() }
        )

        val adapter = TimelineAdapter(onCopyText = {
            AgyStyle.copyToClipboard(activity, "side-question", it)
            onToast("已复制")
        })
        val recycler = RecyclerView(activity).apply {
            layoutManager = LinearLayoutManager(activity)
            this.adapter = adapter
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.52f).toInt()
            ).apply { bottomMargin = AgyStyle.dp(activity, 8) }
        }
        body.addView(recycler)

        var sideCascadeId: String? = null
        var streamHandle: LsStreamHandle? = null
        val stepMap = TreeMap<Int, LsStep>()

        val inputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val input = EditText(activity).apply {
            hint = "临时追问一个问题，不污染主线上下文..."
            typeface = AgyStyle.interRegular(activity)
            textSize = 13.5f
            setTextColor(AgyStyle.color(activity, R.color.agy_text))
            setHintTextColor(AgyStyle.color(activity, R.color.agy_text_muted))
            setBackgroundResource(R.drawable.bg_card_surface)
            setPadding(AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 9), AgyStyle.dp(activity, 12), AgyStyle.dp(activity, 9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = AgyStyle.dp(activity, 8)
            }
        }
        val sendBtn = AgyStyle.createPillButton(activity, "发送", primary = true) {
            val text = input.text?.toString().orEmpty().trim()
            if (text.isEmpty()) return@createPillButton
            input.setText("")
            scope.launch {
                var cid = sideCascadeId
                if (cid == null) {
                    val created = LsRpcClient.startSideQuestion(
                        state = ts,
                        parentConversationId = state.activeCascadeId.orEmpty(),
                        workspacePath = state.activeWorkspacePath
                    )
                    if (created.isFailure) {
                        onToast("创建旁路对话失败：${created.exceptionOrNull()?.message}")
                        return@launch
                    }
                    cid = created.getOrThrow()
                    sideCascadeId = cid
                    streamHandle = LsRpcClient.streamAgentStateUpdates(
                        state = ts,
                        cascadeId = cid,
                        startIndex = 0,
                        onUpdate = { frame ->
                            synchronized(stepMap) {
                                frame.steps.forEach { stepMap[it.index] = it }
                            }
                            val mapped = synchronized(stepMap) { StepMapper.map(stepMap.values) }
                            activity.runOnUiThread {
                                adapter.submitItems(mapped)
                                if (mapped.isNotEmpty()) recycler.scrollToPosition(mapped.lastIndex)
                            }
                        },
                        onError = {},
                        onClosed = {}
                    )
                }
                LsRpcClient.sendUserCascadeMessage(
                    state = ts,
                    cascadeId = cid,
                    text = text,
                    modelId = state.activeModelId
                ).onFailure { err ->
                    onToast("发送失败：${err.message}")
                }
            }
        }
        inputRow.addView(input)
        inputRow.addView(sendBtn)
        body.addView(inputRow)

        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.setOnDismissListener {
            streamHandle?.cancel()
            streamHandle = null
        }
        dialog.show()
    }

    // ================= 7. SUBAGENT READ-ONLY TIMELINE =================

    fun showSubagentTimeline(
        activity: AppCompatActivity,
        sub: LsSubtrajectoryState,
        onToast: (String) -> Unit
    ) {
        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = sub.title,
            subtitle = "${sub.role} · 只读子时间线",
            rightActionLabel = "关闭",
            onRightAction = { dialog.dismiss() }
        )
        val adapter = TimelineAdapter(onCopyText = {
            AgyStyle.copyToClipboard(activity, sub.title, it)
            onToast("已复制内容")
        })
        val recycler = RecyclerView(activity).apply {
            layoutManager = LinearLayoutManager(activity)
            this.adapter = adapter
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.64f).toInt()
            )
        }
        adapter.submitItems(StepMapper.map(sub.steps.values))
        body.addView(recycler)
        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.show()
    }

    // ================= 8. BACKGROUND TASK LOG =================

    fun showBackgroundTaskLog(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        controller: WorkspaceController,
        task: LsBackgroundTask,
        onToast: (String) -> Unit
    ) {
        val ts = controller.currentState().tunnelState
        val dialog = BottomSheetDialog(activity)
        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = task.toolSummary.ifBlank { "后台任务日志" },
            subtitle = task.description.ifBlank { task.logUri },
            rightActionLabel = if (task.stepIndex >= 0) "停止任务" else "关闭",
            onRightAction = {
                if (task.stepIndex >= 0) controller.stopBackgroundTask(task)
                dialog.dismiss()
            }
        )

        val logTv = TextView(activity).apply {
            text = "正在读取任务日志..."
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
                (activity.resources.displayMetrics.heightPixels * 0.56f).toInt()
            )
            addView(logTv)
        }
        body.addView(scroll)

        fun loadLog() {
            if (task.logUri.isBlank()) {
                logTv.text = "该任务未提供日志文件路径。"
                return
            }
            scope.launch {
                LsRpcClient.readFile(ts, task.logUri, task.conversationId)
                    .onSuccess { raw ->
                        logTv.text = StepMapper.stripAnsi(raw).ifBlank { "(日志为空)" }
                        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                    }
                    .onFailure { err ->
                        logTv.text = "读取日志失败：${err.message}"
                    }
            }
        }
        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, AgyStyle.dp(activity, 8), 0, 0)
        }
        btnRow.addView(AgyStyle.createPillButton(activity, "刷新日志") { loadLog() })
        body.addView(btnRow)

        dialog.setContentView(root)
        expandSheet(dialog)
        dialog.show()
        loadLog()
    }

    // ================= HELPERS =================

    private fun buildActionRow(
        ctx: Context,
        iconRes: Int,
        title: String,
        subtitle: String,
        badge: String,
        onClick: () -> Unit
    ): View {
        val row = LinearLayout(ctx).apply {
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
        row.addView(AgyStyle.icon(ctx, iconRes, 17, R.color.agy_text_2))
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
                setTextColor(AgyStyle.color(ctx, R.color.agy_text))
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
                    setPadding(0, AgyStyle.dp(ctx, 1), 0, 0)
                }
            )
        }
        row.addView(col)
        if (badge.isNotBlank()) {
            row.addView(
                TextView(ctx).apply {
                    text = badge
                    typeface = AgyStyle.interSemiBold(ctx)
                    textSize = 11f
                    AgyStyle.applyTnum(this)
                    setTextColor(AgyStyle.color(ctx, R.color.agy_text_2))
                    setBackgroundResource(R.drawable.bg_pill_subtle)
                    setPadding(AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 3), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 3))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = AgyStyle.dp(ctx, 4) }
                }
            )
        }
        row.addView(AgyStyle.icon(ctx, R.drawable.ic_chevron_right, 14, R.color.agy_text_muted))
        return row
    }

    private fun parentPathOf(path: String): String? {
        val clean = path.trimEnd('\\', '/')
        if (clean.length <= 2) return null
        val sepIdx = maxOf(clean.lastIndexOf('\\'), clean.lastIndexOf('/'))
        if (sepIdx <= 0) return if (clean.startsWith("/")) "/" else null
        val candidate = clean.substring(0, sepIdx)
        return if (candidate.length == 2 && candidate[1] == ':') "$candidate\\" else candidate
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
