package com.jiannuoc.antigravityremote

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView

class TimelineAdapter(
    private val onCopyText: (String) -> Unit,
    private val onOpenArtifactUri: (String) -> Unit = {}
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val TYPE_USER = 1
        private const val TYPE_ASSISTANT = 2
        private const val TYPE_TOOL = 3
        private const val TYPE_NOTE = 4
    }

    private var items: List<TimelineItem> = emptyList()
    private var highlightQuery: String = ""
    private val expandedIds = HashSet<String>()

    fun submitItems(newItems: List<TimelineItem>, query: String = highlightQuery) {
        val queryChanged = query != highlightQuery
        val oldItems = items
        highlightQuery = query
        if (queryChanged) {
            items = newItems
            notifyDataSetChanged()
            return
        }
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldItems.size
            override fun getNewListSize(): Int = newItems.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                oldItems[oldItemPosition].id == newItems[newItemPosition].id

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                oldItems[oldItemPosition] == newItems[newItemPosition]
        })
        items = newItems
        diff.dispatchUpdatesTo(this)
    }

    fun findMatchPositions(query: String): List<Int> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return items.mapIndexedNotNull { idx, item ->
            val searchable = when (item) {
                is TimelineItem.User -> item.text
                is TimelineItem.Assistant -> "${item.text}\n${item.thinking}"
                is TimelineItem.Tool -> "${item.title} ${item.subtitle}\n${item.body}"
                is TimelineItem.Note -> item.text
            }
            if (searchable.contains(q, ignoreCase = true)) idx else null
        }
    }

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is TimelineItem.User -> TYPE_USER
        is TimelineItem.Assistant -> TYPE_ASSISTANT
        is TimelineItem.Tool -> TYPE_TOOL
        is TimelineItem.Note -> TYPE_NOTE
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val ctx = parent.context
        return when (viewType) {
            TYPE_USER -> UserViewHolder(ctx)
            TYPE_ASSISTANT -> AssistantViewHolder(ctx)
            TYPE_TOOL -> ToolViewHolder(ctx)
            else -> NoteViewHolder(ctx)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is TimelineItem.User -> (holder as UserViewHolder).bind(item)
            is TimelineItem.Assistant -> (holder as AssistantViewHolder).bind(item)
            is TimelineItem.Tool -> (holder as ToolViewHolder).bind(item)
            is TimelineItem.Note -> (holder as NoteViewHolder).bind(item)
        }
    }

    private inner class UserViewHolder(ctx: Context) : RecyclerView.ViewHolder(
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(AgyStyle.dp(ctx, 42), AgyStyle.dp(ctx, 6), 0, AgyStyle.dp(ctx, 10))
        }
    ) {
        private val root = itemView as LinearLayout
        private val bubble = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_user_bubble)
            setPadding(
                AgyStyle.dp(ctx, 14),
                AgyStyle.dp(ctx, 10),
                AgyStyle.dp(ctx, 14),
                AgyStyle.dp(ctx, 10)
            )
        }
        private val attachmentsRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(0, 0, 0, AgyStyle.dp(ctx, 5))
        }
        private val bodyText = TextView(ctx).apply {
            typeface = AgyStyle.interRegular(ctx)
            textSize = 14.5f
            setTextColor(AgyStyle.color(ctx, R.color.agy_text))
            setLineSpacing(AgyStyle.dp(ctx, 3).toFloat(), 1.05f)
            setTextIsSelectable(true)
        }
        private val timeText = TextView(ctx).apply {
            typeface = AgyStyle.interRegular(ctx)
            textSize = 10.5f
            setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
            AgyStyle.applyTnum(this)
            setPadding(0, AgyStyle.dp(ctx, 3), AgyStyle.dp(ctx, 4), 0)
        }

        init {
            bubble.addView(attachmentsRow)
            bubble.addView(bodyText)
            root.addView(
                bubble,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            root.addView(timeText)
        }

        fun bind(item: TimelineItem.User) {
            val ctx = itemView.context
            attachmentsRow.removeAllViews()
            if (item.attachments.isNotEmpty()) {
                attachmentsRow.visibility = View.VISIBLE
                item.attachments.take(4).forEach { att ->
                    attachmentsRow.addView(
                        TextView(ctx).apply {
                            text = att
                            typeface = AgyStyle.monoRegular(ctx)
                            textSize = 11f
                            setTextColor(AgyStyle.color(ctx, R.color.agy_inline_code_text))
                            setBackgroundResource(R.drawable.bg_inline_chip)
                            setPadding(AgyStyle.dp(ctx, 6), AgyStyle.dp(ctx, 2), AgyStyle.dp(ctx, 6), AgyStyle.dp(ctx, 2))
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { marginEnd = AgyStyle.dp(ctx, 4) }
                        }
                    )
                }
            } else {
                attachmentsRow.visibility = View.GONE
            }

            bodyText.visibility = if (item.text.isBlank()) View.GONE else View.VISIBLE
            bodyText.text = highlightSpan(ctx, item.text, highlightQuery)
            bubble.alpha = if (item.isOptimistic) 0.78f else 1f
            bubble.setOnLongClickListener {
                if (item.text.isNotBlank()) onCopyText(item.text)
                true
            }
            timeText.visibility = if (item.time.isBlank()) View.GONE else View.VISIBLE
            timeText.text = if (item.isOptimistic) "发送中…" else item.time
        }
    }

    private inner class AssistantViewHolder(ctx: Context) : RecyclerView.ViewHolder(
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(AgyStyle.dp(ctx, 2), AgyStyle.dp(ctx, 6), AgyStyle.dp(ctx, 2), AgyStyle.dp(ctx, 14))
        }
    ) {
        private val root = itemView as LinearLayout

        private val thinkingHeader = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(0, AgyStyle.dp(ctx, 2), 0, AgyStyle.dp(ctx, 6))
            visibility = View.GONE
        }
        private val thinkingChevron = AgyStyle.icon(ctx, R.drawable.ic_chevron_right, 13, R.color.agy_text_muted)
        private val thinkingLabel = TextView(ctx).apply {
            typeface = AgyStyle.interMedium(ctx)
            textSize = 12f
            setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
            setPadding(AgyStyle.dp(ctx, 4), 0, 0, 0)
        }
        private val thinkingBody = TextView(ctx).apply {
            typeface = AgyStyle.interRegular(ctx)
            textSize = 12.5f
            setTextColor(AgyStyle.color(ctx, R.color.agy_text_2))
            setLineSpacing(AgyStyle.dp(ctx, 3).toFloat(), 1.05f)
            setBackgroundResource(R.drawable.bg_card_subtle)
            setPadding(AgyStyle.dp(ctx, 11), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 11), AgyStyle.dp(ctx, 8))
            setTextIsSelectable(true)
            visibility = View.GONE
        }

        private val markdownView = MarkdownView(ctx)

        private val footerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, AgyStyle.dp(ctx, 2), 0, 0)
        }
        private val timeText = TextView(ctx).apply {
            typeface = AgyStyle.interRegular(ctx)
            textSize = 10.5f
            setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
            AgyStyle.applyTnum(this)
        }
        private val copyBtn = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 3), AgyStyle.dp(ctx, 6), AgyStyle.dp(ctx, 3))
        }

        init {
            thinkingHeader.addView(thinkingChevron)
            thinkingHeader.addView(thinkingLabel)
            root.addView(thinkingHeader)
            root.addView(
                thinkingBody,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = AgyStyle.dp(ctx, 8) }
            )
            root.addView(markdownView)

            copyBtn.addView(AgyStyle.icon(ctx, R.drawable.ic_copy, 12, R.color.agy_text_muted))
            copyBtn.addView(
                TextView(ctx).apply {
                    text = "复制"
                    typeface = AgyStyle.interMedium(ctx)
                    textSize = 11f
                    setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
                    setPadding(AgyStyle.dp(ctx, 4), 0, 0, 0)
                }
            )
            footerRow.addView(timeText)
            footerRow.addView(copyBtn)
            root.addView(footerRow)
        }

        fun bind(item: TimelineItem.Assistant) {
            val ctx = itemView.context
            val thinkKey = "${item.id}:think"
            if (item.thinking.isNotBlank()) {
                thinkingHeader.visibility = View.VISIBLE
                thinkingLabel.text = item.thinkingDurationLabel.ifBlank { "思考过程" }
                val isExp = expandedIds.contains(thinkKey)
                thinkingChevron.setImageResource(if (isExp) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right)
                thinkingBody.visibility = if (isExp) View.VISIBLE else View.GONE
                if (isExp) {
                    thinkingBody.text = highlightSpan(ctx, item.thinking, highlightQuery)
                }
                thinkingHeader.setOnClickListener {
                    if (!expandedIds.add(thinkKey)) expandedIds.remove(thinkKey)
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos)
                }
            } else {
                thinkingHeader.visibility = View.GONE
                thinkingBody.visibility = View.GONE
            }

            markdownView.setMarkdown(item.text, forceExpanded = false, highlightQuery = highlightQuery)

            val hasCopyable = item.text.isNotBlank()
            footerRow.visibility = if (hasCopyable || item.time.isNotBlank()) View.VISIBLE else View.GONE
            timeText.text = item.time
            copyBtn.visibility = if (hasCopyable) View.VISIBLE else View.GONE
            copyBtn.setOnClickListener { onCopyText(item.text) }
        }
    }

    private inner class ToolViewHolder(ctx: Context) : RecyclerView.ViewHolder(
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, AgyStyle.dp(ctx, 2), 0, AgyStyle.dp(ctx, 4))
        }
    ) {
        private val root = itemView as LinearLayout
        private val headerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(AgyStyle.dp(ctx, 4), AgyStyle.dp(ctx, 5), AgyStyle.dp(ctx, 4), AgyStyle.dp(ctx, 5))
        }
        private val chevron = AgyStyle.icon(ctx, R.drawable.ic_chevron_right, 13, R.color.agy_text_muted)
        private val kindIcon = AgyStyle.icon(ctx, R.drawable.ic_terminal, 14, R.color.agy_text_2)
        private val titleText = TextView(ctx).apply {
            typeface = AgyStyle.interMedium(ctx)
            textSize = 12.5f
            setTextColor(AgyStyle.color(ctx, R.color.agy_text_2))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(AgyStyle.dp(ctx, 6), 0, AgyStyle.dp(ctx, 6), 0)
        }
        private val subtitleText = TextView(ctx).apply {
            typeface = AgyStyle.monoRegular(ctx)
            textSize = 11.5f
            setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        private val statusText = TextView(ctx).apply {
            typeface = AgyStyle.interMedium(ctx)
            textSize = 10.5f
            setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
            setPadding(AgyStyle.dp(ctx, 6), 0, 0, 0)
        }

        private val expandedCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_code_block)
            setPadding(AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 8))
            visibility = View.GONE
        }
        private val expandedToolbar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 0, 0, AgyStyle.dp(ctx, 4))
        }
        private val openArtifactBtn = TextView(ctx).apply {
            text = "查看产物"
            typeface = AgyStyle.interSemiBold(ctx)
            textSize = 11f
            setTextColor(AgyStyle.color(ctx, R.color.agy_text))
            setPadding(AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 2), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 2))
            visibility = View.GONE
        }
        private val copyBtn = TextView(ctx).apply {
            text = "复制"
            typeface = AgyStyle.interMedium(ctx)
            textSize = 11f
            setTextColor(AgyStyle.color(ctx, R.color.agy_text_2))
            setPadding(AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 2), AgyStyle.dp(ctx, 2), AgyStyle.dp(ctx, 2))
        }
        private val bodyText = TextView(ctx).apply {
            typeface = AgyStyle.monoRegular(ctx)
            textSize = 11.5f
            setTextColor(AgyStyle.color(ctx, R.color.agy_code_text))
            setLineSpacing(AgyStyle.dp(ctx, 2).toFloat(), 1.05f)
            setTextIsSelectable(true)
            setHorizontallyScrolling(true)
        }

        init {
            headerRow.addView(chevron)
            headerRow.addView(
                kindIcon,
                LinearLayout.LayoutParams(AgyStyle.dp(ctx, 14), AgyStyle.dp(ctx, 14)).apply {
                    marginStart = AgyStyle.dp(ctx, 4)
                }
            )
            headerRow.addView(titleText)
            headerRow.addView(subtitleText)
            headerRow.addView(statusText)
            root.addView(headerRow)

            expandedToolbar.addView(openArtifactBtn)
            expandedToolbar.addView(copyBtn)
            expandedCard.addView(expandedToolbar)
            val scroll = HorizontalScrollView(ctx).apply {
                isFillViewport = false
                addView(
                    bodyText,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            expandedCard.addView(scroll)
            root.addView(
                expandedCard,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = AgyStyle.dp(ctx, 2)
                    bottomMargin = AgyStyle.dp(ctx, 4)
                }
            )
        }

        fun bind(item: TimelineItem.Tool) {
            val ctx = itemView.context
            val isExp = expandedIds.contains(item.id)
            chevron.setImageResource(if (isExp) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right)
            kindIcon.setImageResource(
                when (item.kind) {
                    "command" -> R.drawable.ic_terminal
                    "diff" -> R.drawable.ic_diff
                    "file" -> R.drawable.ic_file_code
                    "mcp" -> R.drawable.ic_plug
                    "artifact" -> R.drawable.ic_file_text
                    else -> R.drawable.ic_sparkles
                }
            )
            titleText.text = item.title
            subtitleText.text = item.subtitle
            statusText.text = item.status
            statusText.setTextColor(
                when {
                    item.status.contains("失败") -> AgyStyle.color(ctx, R.color.agy_error)
                    item.status.contains("等待") -> AgyStyle.color(ctx, R.color.agy_amber)
                    item.status.contains("运行") -> AgyStyle.color(ctx, R.color.agy_text)
                    else -> AgyStyle.color(ctx, R.color.agy_text_muted)
                }
            )

            expandedCard.visibility = if (isExp) View.VISIBLE else View.GONE
            if (isExp) {
                val previewBody = if (item.body.length > 24_000) {
                    item.body.take(24_000) + "\n… 输出过长，请点击右上角「复制」获取全文"
                } else {
                    item.body
                }
                val rendered = if (item.isDiff) {
                    AgyStyle.buildDiffSpannable(ctx, previewBody)
                } else {
                    highlightSpan(ctx, previewBody, highlightQuery)
                }
                bodyText.setText(rendered, TextView.BufferType.SPANNABLE)
                copyBtn.setOnClickListener { onCopyText(item.body) }
                if (item.artifactUri.isNotBlank()) {
                    openArtifactBtn.visibility = View.VISIBLE
                    openArtifactBtn.setOnClickListener { onOpenArtifactUri(item.artifactUri) }
                } else {
                    openArtifactBtn.visibility = View.GONE
                }
            }

            headerRow.setOnClickListener {
                if (!expandedIds.add(item.id)) expandedIds.remove(item.id)
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos)
            }
        }
    }

    private inner class NoteViewHolder(ctx: Context) : RecyclerView.ViewHolder(
        TextView(ctx).apply {
            typeface = AgyStyle.interRegular(ctx)
            textSize = 11.5f
            setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(AgyStyle.dp(ctx, 6), AgyStyle.dp(ctx, 4), AgyStyle.dp(ctx, 6), AgyStyle.dp(ctx, 4))
        }
    ) {
        fun bind(item: TimelineItem.Note) {
            (itemView as TextView).text = item.text
        }
    }

    private fun highlightSpan(ctx: Context, raw: String, query: String): CharSequence {
        val q = query.trim()
        if (q.isEmpty() || raw.isEmpty()) return raw
        val builder = SpannableStringBuilder(raw)
        val bg = AgyStyle.color(ctx, R.color.agy_find_highlight)
        var start = 0
        while (start < raw.length) {
            val idx = raw.indexOf(q, start, ignoreCase = true)
            if (idx < 0) break
            builder.setSpan(BackgroundColorSpan(bg), idx, idx + q.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            start = idx + q.length
        }
        return builder
    }
}
