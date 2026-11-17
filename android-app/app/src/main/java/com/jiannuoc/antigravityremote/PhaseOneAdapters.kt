package com.jiannuoc.antigravityremote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

class ConversationListAdapter(
    private val onClick: (LsConversationSummary) -> Unit
) : ListAdapter<LsConversationSummary, ConversationListAdapter.Holder>(Diff) {

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = getItem(position).id.hashCode().toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val context = parent.context
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
            setBackgroundResource(R.drawable.bg_card_24)
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = context.dp(5)
                bottomMargin = context.dp(5)
            }
        }
        val title = TextView(context).apply {
            textSize = 15f
            setTextColor(context.color(R.color.agy_text))
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val subtitle = TextView(context).apply {
            textSize = 11.5f
            setTextColor(context.color(R.color.agy_text_muted))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, context.dp(5), 0, 0)
        }
        root.addView(title, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(subtitle, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return Holder(root, title, subtitle)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = getItem(position)
        holder.title.text = item.title
        holder.subtitle.text = buildString {
            append(item.stepCount).append(" 步")
            if (item.workspacePath.isNotBlank()) {
                val name = item.workspacePath.substringAfterLast('\\')
                    .substringAfterLast('/')
                    .ifBlank { item.workspacePath }
                append(" · ").append(name)
            }
            if (item.branch.isNotBlank()) append(" · ").append(item.branch)
            if (item.lastModifiedTime.isNotBlank()) {
                append(" · ").append(formatLocalDateTime(item.lastModifiedTime))
            }
        }
        holder.root.setOnClickListener { onClick(item) }
    }

    class Holder(
        val root: LinearLayout,
        val title: TextView,
        val subtitle: TextView
    ) : RecyclerView.ViewHolder(root)

    private object Diff : DiffUtil.ItemCallback<LsConversationSummary>() {
        override fun areItemsTheSame(oldItem: LsConversationSummary, newItem: LsConversationSummary): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: LsConversationSummary, newItem: LsConversationSummary): Boolean {
            return oldItem == newItem
        }
    }
}

class TimelineAdapter : ListAdapter<TimelineItem, RecyclerView.ViewHolder>(TimelineDiff) {
    private val expandedTools = mutableSetOf<String>()
    private val expandedThinking = mutableSetOf<String>()

    fun clearExpansion() {
        expandedTools.clear()
        expandedThinking.clear()
    }

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = getItem(position).id.hashCode().toLong()

    override fun getItemViewType(position: Int): Int {
        return when (getItem(position)) {
            is TimelineItem.User -> TYPE_USER
            is TimelineItem.Assistant -> TYPE_ASSISTANT
            is TimelineItem.Tool -> TYPE_TOOL
            is TimelineItem.Note -> TYPE_NOTE
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val context = parent.context
        return when (viewType) {
            TYPE_USER -> {
                val wrapper = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.END
                    layoutParams = itemParams(context)
                }
                val bubble = TextView(context).apply {
                    textSize = 14f
                    setTextColor(context.color(R.color.agy_on_primary))
                    setLineSpacing(context.dp(3).toFloat(), 1f)
                    setTextIsSelectable(true)
                    setBackgroundResource(R.drawable.bg_user_bubble)
                    setPadding(context.dp(13), context.dp(9), context.dp(13), context.dp(9))
                    maxWidth = (context.resources.displayMetrics.widthPixels * 0.86f).toInt()
                }
                wrapper.addView(bubble, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ))
                val time = TextView(context).apply {
                    textSize = 10.5f
                    setTextColor(context.color(R.color.agy_text_muted))
                    setPadding(0, context.dp(3), context.dp(2), 0)
                }
                wrapper.addView(time, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ))
                UserHolder(wrapper, bubble, time)
            }

            TYPE_ASSISTANT -> {
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
                    setBackgroundResource(R.drawable.bg_card_24)
                    layoutParams = itemParams(context)
                }
                val thinkingHeader = TextView(context).apply {
                    text = "思考过程"
                    textSize = 11.5f
                    setTextColor(context.color(R.color.agy_text_muted))
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, 0, 0, context.dp(4))
                }
                val thinkingView = MarkdownView(context).apply {
                    visibility = View.GONE
                }
                val markdown = MarkdownView(context)
                val time = TextView(context).apply {
                    textSize = 10.5f
                    setTextColor(context.color(R.color.agy_text_muted))
                    gravity = Gravity.END
                    setPadding(0, context.dp(5), 0, 0)
                }
                card.addView(thinkingHeader, matchWidth())
                card.addView(thinkingView, matchWidth())
                card.addView(markdown, matchWidth())
                card.addView(time, matchWidth())
                AssistantHolder(card, thinkingHeader, thinkingView, markdown, time)
            }

            TYPE_TOOL -> {
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
                    setBackgroundResource(R.drawable.bg_step_card)
                    layoutParams = itemParams(context)
                }
                val header = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val title = TextView(context).apply {
                    textSize = 13.5f
                    setTextColor(context.color(R.color.agy_text))
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val status = TextView(context).apply {
                    textSize = 10.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(context.dp(7), context.dp(3), context.dp(7), context.dp(3))
                }
                header.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                header.addView(status, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = context.dp(8) })

                val subtitle = TextView(context).apply {
                    textSize = 10.5f
                    setTextColor(context.color(R.color.agy_text_muted))
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, context.dp(4), 0, context.dp(4))
                }
                val body = TextView(context).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 11.5f
                    setTextColor(context.color(R.color.agy_code_text))
                    setTextIsSelectable(true)
                    setPadding(context.dp(9), context.dp(7), context.dp(9), context.dp(7))
                    setBackgroundResource(R.drawable.bg_code_16)
                    maxLines = 8
                    ellipsize = TextUtils.TruncateAt.END
                }
                val actions = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, context.dp(5), 0, 0)
                }
                val toggle = TextView(context).apply {
                    textSize = 11.5f
                    setTextColor(context.color(R.color.agy_accent_text))
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, context.dp(3), context.dp(14), context.dp(3))
                }
                val copy = TextView(context).apply {
                    text = "复制全文"
                    textSize = 11.5f
                    setTextColor(context.color(R.color.agy_accent_text))
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, context.dp(3), 0, context.dp(3))
                }
                actions.addView(toggle)
                actions.addView(copy)

                card.addView(header, matchWidth())
                card.addView(subtitle, matchWidth())
                card.addView(body, matchWidth())
                card.addView(actions, matchWidth())
                ToolHolder(card, title, status, subtitle, body, toggle, copy)
            }

            else -> {
                val text = TextView(context).apply {
                    textSize = 12f
                    setTextColor(context.color(R.color.agy_text_muted))
                    setLineSpacing(context.dp(3).toFloat(), 1f)
                    setTextIsSelectable(true)
                    setPadding(context.dp(10), context.dp(8), context.dp(10), context.dp(8))
                    setBackgroundResource(R.drawable.bg_surface2_18)
                    layoutParams = itemParams(context)
                }
                NoteHolder(text)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = getItem(position)
        when {
            holder is UserHolder && item is TimelineItem.User -> {
                holder.bubble.text = item.text
                holder.time.text = item.time
                holder.time.visibility = if (item.time.isBlank()) View.GONE else View.VISIBLE
            }

            holder is AssistantHolder && item is TimelineItem.Assistant -> {
                val showThinking = item.thinking.isNotBlank()
                holder.thinkingHeader.visibility = if (showThinking) View.VISIBLE else View.GONE
                val thinkingExpanded = showThinking && expandedThinking.contains(item.id)
                holder.thinkingView.visibility = if (thinkingExpanded) View.VISIBLE else View.GONE
                holder.thinkingHeader.text = if (thinkingExpanded) {
                    "思考过程（点击收起）"
                } else {
                    "思考过程（点击展开）"
                }
                holder.thinkingHeader.setOnClickListener {
                    if (!showThinking) return@setOnClickListener
                    if (expandedThinking.contains(item.id)) {
                        expandedThinking.remove(item.id)
                    } else {
                        expandedThinking.add(item.id)
                    }
                    val pos = holder.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos)
                }
                if (thinkingExpanded) {
                    holder.thinkingView.setMarkdown(item.thinking, forceExpanded = true)
                }
                holder.markdown.setMarkdown(item.text)
                holder.time.text = item.time
                holder.time.visibility = if (item.time.isBlank()) View.GONE else View.VISIBLE
            }

            holder is ToolHolder && item is TimelineItem.Tool -> {
                holder.title.text = item.title
                holder.subtitle.text = item.subtitle
                holder.subtitle.visibility = if (item.subtitle.isBlank()) View.GONE else View.VISIBLE
                bindStatus(holder.status, item)
                val isExpanded = expandedTools.contains(item.id)
                holder.body.maxLines = if (isExpanded) {
                    if (item.body.length > MAX_EXPANDED_BODY) EXPANDED_PREVIEW_LINES else Int.MAX_VALUE
                } else {
                    COLLAPSED_PREVIEW_LINES
                }
                holder.body.ellipsize = TextUtils.TruncateAt.END
                holder.body.text = if (item.body.length > MAX_EXPANDED_BODY) {
                    val preview = if (isExpanded) MAX_EXPANDED_BODY else COLLAPSED_BODY
                    item.body.take(preview) +
                        "\n\n… 内容过长，列表内仅显示前 $preview 字符；复制全文可获取完整内容。"
                } else {
                    item.body
                }
                holder.toggle.text = if (isExpanded) "收起" else "展开"
                holder.toggle.setOnClickListener {
                    if (expandedTools.contains(item.id)) {
                        expandedTools.remove(item.id)
                    } else {
                        expandedTools.add(item.id)
                    }
                    val pos = holder.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos)
                }
                holder.copy.setOnClickListener {
                    copyToClipboard(holder.itemView.context, item.body)
                }
            }

            holder is NoteHolder && item is TimelineItem.Note -> {
                holder.text.text = item.text
            }
        }
    }

    private fun bindStatus(view: TextView, item: TimelineItem.Tool) {
        val status = item.status
        val (bg, fg) = when {
            status == "完成" -> R.drawable.bg_pill_green_soft to R.color.agy_green
            status == "运行中" || status == "等待" -> R.drawable.bg_pill_amber to R.color.agy_amber
            status == "失败" -> R.drawable.bg_pill_red_soft to R.color.agy_error
            else -> R.drawable.bg_pill_surface2 to R.color.agy_text_muted
        }
        view.text = status
        view.setBackgroundResource(bg)
        view.setTextColor(view.context.color(fg))
    }

    class UserHolder(
        root: View,
        val bubble: TextView,
        val time: TextView
    ) : RecyclerView.ViewHolder(root)

    class AssistantHolder(
        root: View,
        val thinkingHeader: TextView,
        val thinkingView: MarkdownView,
        val markdown: MarkdownView,
        val time: TextView
    ) : RecyclerView.ViewHolder(root)

    class ToolHolder(
        root: View,
        val title: TextView,
        val status: TextView,
        val subtitle: TextView,
        val body: TextView,
        val toggle: TextView,
        val copy: TextView
    ) : RecyclerView.ViewHolder(root)

    class NoteHolder(
        val text: TextView
    ) : RecyclerView.ViewHolder(text)

    private object TimelineDiff : DiffUtil.ItemCallback<TimelineItem>() {
        override fun areItemsTheSame(oldItem: TimelineItem, newItem: TimelineItem): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: TimelineItem, newItem: TimelineItem): Boolean {
            return oldItem == newItem
        }
    }

    companion object {
        private const val TYPE_USER = 1
        private const val TYPE_ASSISTANT = 2
        private const val TYPE_TOOL = 3
        private const val TYPE_NOTE = 4
        private const val COLLAPSED_BODY = 2_000
        private const val MAX_EXPANDED_BODY = 80_000
        private const val COLLAPSED_PREVIEW_LINES = 8
        private const val EXPANDED_PREVIEW_LINES = 400
    }
}

private fun itemParams(context: Context): RecyclerView.LayoutParams {
    return RecyclerView.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = context.dp(5)
        bottomMargin = context.dp(5)
    }
}

private fun matchWidth(): LinearLayout.LayoutParams {
    return LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
}

private fun copyToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    manager.setPrimaryClip(ClipData.newPlainText("Antigravity content", text))
}

private fun formatLocalDateTime(raw: String): String {
    return runCatching {
        val instant = java.time.Instant.parse(raw)
        java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(java.time.ZoneId.systemDefault())
            .format(instant)
    }.getOrDefault(raw.take(16).replace('T', ' '))
}

private fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

private fun Context.color(resId: Int): Int = ContextCompat.getColor(this, resId)
