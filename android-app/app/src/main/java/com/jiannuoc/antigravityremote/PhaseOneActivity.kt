package com.jiannuoc.antigravityremote

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.TreeMap
import kotlin.math.max

class PhaseOneActivity : AppCompatActivity() {
    private lateinit var state: TunnelState
    private lateinit var recycler: RecyclerView
    private lateinit var titleView: TextView
    private lateinit var statusView: TextView
    private lateinit var progress: ProgressBar
    private lateinit var olderButton: TextView
    private lateinit var liveButton: TextView
    private lateinit var refreshButton: TextView

    private val conversationAdapter = ConversationListAdapter { openConversation(it) }
    private val timelineAdapter = TimelineAdapter()
    private val steps = TreeMap<Int, LsStep>()

    private var conversations: List<LsConversationSummary> = emptyList()
    private var active: LsConversationSummary? = null
    private var loadJob: Job? = null
    private var streamHandle: LsStreamHandle? = null
    private var streamGeneration = 0
    private var loadingOlder = false
    private var renderJob: Job? = null
    private var renderRequested = false
    private var renderDebounce = false
    private var pendingScrollToBottom = false
    private var pendingAfterSubmit: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView)?.let { controller ->
            controller.isAppearanceLightStatusBars = true
            controller.isAppearanceLightNavigationBars = true
        }
        state = TunnelRepository.snapshot()
        buildUi()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (active != null) {
                    showConversationList()
                } else {
                    finish()
                }
            }
        })

        if (!state.isRunning || state.socksPort <= 0) {
            showStatus("隧道未连接，请先回到主界面完成连接")
            return
        }
        loadConversations()
    }

    override fun onDestroy() {
        streamGeneration++
        loadJob?.cancel()
        renderJob?.cancel()
        streamHandle?.cancel()
        streamHandle = null
        super.onDestroy()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.agy_bg))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundColor(color(R.color.agy_surface))
        }
        val back = action("‹ 返回") {
            if (active != null) showConversationList() else finish()
        }
        titleView = TextView(this).apply {
            text = "只读会话"
            textSize = 15f
            setTextColor(color(R.color.agy_text))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(8), 0, dp(8), 0)
        }
        olderButton = action("更早") { loadOlder() }.apply { visibility = View.GONE }
        liveButton = action("实时: 关") { toggleStream() }.apply { visibility = View.GONE }
        refreshButton = action("刷新") { refreshCurrent() }

        topBar.addView(back)
        topBar.addView(
            titleView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        topBar.addView(olderButton)
        topBar.addView(liveButton)
        topBar.addView(refreshButton)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(3)
            )
        }

        statusView = TextView(this).apply {
            text = "初始化…"
            textSize = 11.5f
            setTextColor(color(R.color.agy_text_muted))
            setPadding(dp(14), dp(7), dp(14), dp(7))
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
        }

        recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@PhaseOneActivity)
            adapter = conversationAdapter
            setPadding(dp(12), dp(4), dp(12), dp(20))
            clipToPadding = false
            itemAnimator = null
            setHasFixedSize(false)
        }

        root.addView(topBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(progress)
        root.addView(statusView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(recycler, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun loadConversations() {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            setLoading(true)
            showStatus("加载会话列表…")
            LsRpcClient.listConversations(state)
                .onSuccess { list ->
                    conversations = list
                    conversationAdapter.submitList(list)
                    showStatus(
                        if (list.isEmpty()) "没有找到会话"
                        else "共 ${list.size} 个会话 · 选择一项查看结构化内容"
                    )
                }
                .onFailure { showError("加载会话列表失败", it) }
            setLoading(false)
        }
    }

    private fun openConversation(conversation: LsConversationSummary) {
        streamGeneration++
        loadJob?.cancel()
        resetRenderQueue()
        streamHandle?.cancel()
        streamHandle = null
        loadingOlder = false
        liveButton.text = "实时: 关"
        active = conversation
        steps.clear()
        timelineAdapter.clearExpansion()
        titleView.text = conversation.title
        olderButton.visibility = View.VISIBLE
        liveButton.visibility = View.VISIBLE
        recycler.adapter = timelineAdapter
        timelineAdapter.submitList(emptyList())

        val startIndex = max(0, conversation.stepCount - TAIL_STEPS)
        loadJob = lifecycleScope.launch {
            setLoading(true)
            showStatus("加载最近 $TAIL_STEPS 步…")
            LsRpcClient.getSteps(state, conversation.id, startIndex)
                .onSuccess { page ->
                    page.steps.forEach { steps[it.index] = it }
                    renderTimeline(scrollToBottom = true)
                    showStatus(
                        "已加载 ${steps.size} 步" +
                            if (startIndex > 0) " · 点“更早”加载历史" else ""
                    )
                }
                .onFailure { showError("加载会话步骤失败", it) }
            setLoading(false)
        }
    }

    private fun loadOlder() {
        val conversation = active ?: return
        if (loadingOlder) return
        val first = steps.firstEntry()?.key ?: return
        if (first <= 0) {
            showStatus("已经到最早一步")
            return
        }
        val offset = max(0, first - TAIL_STEPS)
        val layout = recycler.layoutManager as LinearLayoutManager
        val firstPos = layout.findFirstVisibleItemPosition()
        val anchorId = timelineAdapter.currentList.getOrNull(firstPos)?.id
        val anchorTop = layout.findViewByPosition(firstPos)?.top ?: 0

        loadingOlder = true
        loadJob = lifecycleScope.launch {
            try {
                setLoading(true)
                showStatus("加载更早的 $TAIL_STEPS 步…")
                LsRpcClient.getSteps(state, conversation.id, offset)
                    .onSuccess { page ->
                        page.steps.forEach { steps[it.index] = it }
                        renderTimeline(scrollToBottom = false) {
                            if (!anchorId.isNullOrBlank()) {
                                val newPos = timelineAdapter.currentList.indexOfFirst { it.id == anchorId }
                                if (newPos >= 0) layout.scrollToPositionWithOffset(newPos, anchorTop)
                            }
                        }
                        showStatus("已加载更早 ${page.steps.size} 步 · 当前 ${steps.size} 步")
                    }
                    .onFailure { showError("加载更早步骤失败", it) }
            } finally {
                loadingOlder = false
                setLoading(false)
            }
        }
    }

    private fun refreshCurrent() {
        val conversation = active
        if (conversation == null) {
            loadConversations()
        } else {
            openConversation(conversation)
        }
    }

    private fun toggleStream() {
        val conversation = active ?: return
        val existing = streamHandle
        if (existing != null) {
            streamGeneration++
            existing.cancel()
            streamHandle = null
            liveButton.text = "实时: 关"
            showStatus("已停止实时更新")
            return
        }

        val generation = ++streamGeneration
        val conversationId = conversation.id
        liveButton.text = "实时: 开"
        val startIndex = max(0, conversation.stepCount - TAIL_STEPS)
        showStatus("订阅实时更新…")
        try {
            streamHandle = LsRpcClient.streamAgentStateUpdates(
                state = state,
                cascadeId = conversation.id,
                startIndex = startIndex,
                onUpdate = { frame ->
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (generation != streamGeneration || active?.id != conversationId) {
                            return@runOnUiThread
                        }
                        applyStreamFrame(frame)
                    }
                },
                onError = { message ->
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (generation != streamGeneration || active?.id != conversationId) {
                            return@runOnUiThread
                        }
                        streamHandle = null
                        liveButton.text = "实时: 关"
                        showStatus("实时更新断开：$message")
                    }
                },
                onClosed = {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (generation != streamGeneration || active?.id != conversationId) {
                            return@runOnUiThread
                        }
                        streamHandle = null
                        liveButton.text = "实时: 关"
                        showStatus("实时更新已结束")
                    }
                }
            )
        } catch (t: Throwable) {
            streamHandle = null
            liveButton.text = "实时: 关"
            showStatus("实时更新启动失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun applyStreamFrame(frame: LsStreamFrame) {
        if (frame.steps.isNotEmpty()) {
            frame.steps.forEach { steps[it.index] = it }
            scheduleTimelineRender(scrollToBottom = isNearBottom())
        }
        val status = streamStatusLabel(frame.status, frame.fullyIdle)
        showStatus("实时更新 · $status · 当前 ${steps.size} 步")
    }

    private fun scheduleTimelineRender(scrollToBottom: Boolean) {
        requestRender(scrollToBottom, debounce = true)
    }

    private fun streamStatusLabel(raw: String, fullyIdle: Boolean): String {
        if (fullyIdle) return "空闲"
        return when {
            raw.contains("RUNNING") -> "运行中"
            raw.contains("IDLE") -> "空闲"
            raw.contains("ERROR") -> "失败"
            else -> raw.removePrefix("CASCADE_RUN_STATUS_").lowercase().ifBlank { "更新中" }
        }
    }

    private fun renderTimeline(
        scrollToBottom: Boolean,
        afterSubmit: (() -> Unit)? = null
    ) {
        requestRender(scrollToBottom, debounce = false, afterSubmit = afterSubmit)
    }

    private fun requestRender(
        scrollToBottom: Boolean,
        debounce: Boolean,
        afterSubmit: (() -> Unit)? = null
    ) {
        pendingScrollToBottom = pendingScrollToBottom || scrollToBottom
        if (afterSubmit != null) pendingAfterSubmit = afterSubmit
        renderDebounce = debounce
        renderRequested = true
        if (renderJob?.isActive == true) return
        renderJob = lifecycleScope.launch {
            while (isActive && renderRequested) {
                if (renderDebounce) delay(STREAM_RENDER_INTERVAL_MS)
                renderRequested = false
                val shouldStick = pendingScrollToBottom
                pendingScrollToBottom = false
                val after = pendingAfterSubmit
                pendingAfterSubmit = null
                val snapshot = steps.values.toList()
                val generation = streamGeneration
                val conversationId = active?.id
                val items = withContext(Dispatchers.Default) { StepMapper.map(snapshot) }
                if (!isActive || generation != streamGeneration || active?.id != conversationId) {
                    return@launch
                }
                timelineAdapter.submitList(items) {
                    if (shouldStick && items.isNotEmpty()) {
                        recycler.scrollToPosition(items.lastIndex)
                    }
                    after?.invoke()
                }
            }
        }
    }

    private fun resetRenderQueue() {
        renderJob?.cancel()
        renderJob = null
        renderRequested = false
        renderDebounce = false
        pendingScrollToBottom = false
        pendingAfterSubmit = null
    }

    private fun showConversationList() {
        streamGeneration++
        loadJob?.cancel()
        resetRenderQueue()
        streamHandle?.cancel()
        streamHandle = null
        loadingOlder = false
        active = null
        steps.clear()
        timelineAdapter.clearExpansion()
        olderButton.visibility = View.GONE
        liveButton.visibility = View.GONE
        liveButton.text = "实时: 关"
        titleView.text = "只读会话"
        recycler.adapter = conversationAdapter
        conversationAdapter.submitList(conversations) {
            recycler.scrollToPosition(0)
        }
        showStatus("选择一项会话查看结构化内容")
        setLoading(false)
    }

    private fun isNearBottom(): Boolean {
        val layout = recycler.layoutManager as? LinearLayoutManager ?: return false
        val last = layout.findLastVisibleItemPosition()
        return last < 0 || last >= timelineAdapter.itemCount - 3
    }

    private fun setLoading(loading: Boolean) {
        progress.visibility = if (loading) View.VISIBLE else View.GONE
        refreshButton.isEnabled = !loading
        olderButton.isEnabled = !loading && !loadingOlder && steps.isNotEmpty()
        liveButton.isEnabled = !loading
    }

    private fun showStatus(text: String) {
        statusView.text = text
    }

    private fun showError(prefix: String, error: Throwable) {
        val raw = error.message ?: error.javaClass.simpleName
        val lower = raw.lowercase()
        val hint = if (
            lower.contains("unauthenticated") ||
            lower.contains("csrf") ||
            lower.contains("grpc-status: 16")
        ) {
            "（登录态可能失效，请回主界面重新登录）"
        } else {
            ""
        }
        showStatus("$prefix：$raw$hint")
    }

    private fun action(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12f
            setTextColor(color(R.color.agy_text_2))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(9), dp(7), dp(9), dp(7))
            setBackgroundResource(R.drawable.bg_pill_surface2)
            setOnClickListener { onClick() }
        }
    }

    private fun color(resId: Int): Int = ContextCompat.getColor(this, resId)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val TAIL_STEPS = 36
        private const val STREAM_RENDER_INTERVAL_MS = 250L
    }
}
