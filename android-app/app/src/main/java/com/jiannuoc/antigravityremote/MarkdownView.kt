package com.jiannuoc.antigravityremote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.core.content.ContextCompat

class MarkdownView(context: Context) : LinearLayout(context) {
    private var fullText: String = ""
    private var expanded: Boolean = false

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    fun setMarkdown(text: String, forceExpanded: Boolean = false) {
        val normalized = text.trimEnd()
        if (normalized == fullText && childCount > 0 && (!forceExpanded || expanded)) return
        if (normalized != fullText && !normalized.startsWith(fullText)) expanded = false
        fullText = normalized
        if (forceExpanded) expanded = true
        render()
    }

    private fun render() {
        removeAllViews()
        if (fullText.isBlank()) {
            visibility = View.GONE
            return
        }
        visibility = View.VISIBLE

        val limit = if (expanded) EXPANDED_LIMIT else COLLAPSED_LIMIT
        val visible = if (fullText.length > limit) fullText.take(limit) else fullText
        renderBlocks(visible)

        if (fullText.length > COLLAPSED_LIMIT) {
            addControls(
                showExpand = !expanded,
                showCollapse = expanded,
                truncated = fullText.length > limit
            )
        }
    }

    private fun renderBlocks(text: String) {
        val lines = text.split('\n')
        val paragraph = StringBuilder()
        val table = mutableListOf<String>()
        val code = StringBuilder()
        var codeLang = ""
        var inCode = false

        fun flushParagraph() {
            val value = paragraph.toString().trim()
            paragraph.setLength(0)
            if (value.isNotEmpty()) addParagraph(value)
        }

        fun flushTable() {
            if (table.isEmpty()) return
            addTable(table.toList())
            table.clear()
        }

        fun flushCode() {
            addCode(codeLang, code.toString().trimEnd())
            code.setLength(0)
            codeLang = ""
        }

        for (line in lines) {
            val trimmed = line.trim()
            if (inCode) {
                if (trimmed.startsWith("```")) {
                    inCode = false
                    flushCode()
                } else {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(line)
                }
                continue
            }

            if (trimmed.startsWith("```")) {
                flushParagraph()
                flushTable()
                inCode = true
                codeLang = trimmed.removePrefix("```").trim()
                continue
            }

            if (trimmed.startsWith("|")) {
                flushParagraph()
                table.add(trimmed)
                continue
            } else {
                flushTable()
            }

            if (trimmed.isEmpty()) {
                flushParagraph()
                addSpacer()
                continue
            }

            val heading = HEADING_RE.matchEntire(trimmed)
            if (heading != null) {
                flushParagraph()
                val level = heading.groupValues[1].length
                addHeading(level, heading.groupValues[2])
                continue
            }

            val bullet = BULLET_RE.matchEntire(trimmed)
            if (bullet != null) {
                flushParagraph()
                addBullet(bullet.groupValues[1])
                continue
            }

            if (NUMBERED_RE.matches(trimmed)) {
                flushParagraph()
                addNumbered(trimmed)
                continue
            }

            if (paragraph.isNotEmpty()) paragraph.append('\n')
            paragraph.append(line.trimEnd())
        }

        if (inCode && code.isNotEmpty()) flushCode()
        flushParagraph()
        flushTable()
    }

    private fun addParagraph(text: String) {
        if (text.isBlank()) return
        val chunks = chunkText(text, 8000)
        for (chunk in chunks) {
            val view = TextView(context).apply {
                setText(inline(chunk), TextView.BufferType.SPANNABLE)
                textSize = 14.5f
                setTextColor(color(R.color.agy_text))
                setLineSpacing(dp(4).toFloat(), 1f)
                setTextIsSelectable(true)
                movementMethod = LinkMovementMethod.getInstance()
                setPadding(0, dp(2), 0, dp(6))
            }
            addView(view, matchWidth())
        }
    }

    private fun addHeading(level: Int, text: String) {
        val view = TextView(context).apply {
            setText(inline(stripInlineCode(text)), TextView.BufferType.SPANNABLE)
            setTextColor(color(R.color.agy_text))
            setTypeface(typeface, Typeface.BOLD)
            textSize = when (level) {
                1 -> 20f
                2 -> 18f
                3 -> 16f
                else -> 15f
            }
            setPadding(0, dp(8), 0, dp(4))
            setTextIsSelectable(true)
        }
        addView(view, matchWidth())
    }

    private fun addBullet(text: String) {
        val view = TextView(context).apply {
            setText(inline("•  $text"), TextView.BufferType.SPANNABLE)
            textSize = 14f
            setTextColor(color(R.color.agy_text_2))
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(8), dp(1), 0, dp(3))
            setTextIsSelectable(true)
            movementMethod = LinkMovementMethod.getInstance()
        }
        addView(view, matchWidth())
    }

    private fun addNumbered(text: String) {
        val view = TextView(context).apply {
            setText(inline(text), TextView.BufferType.SPANNABLE)
            textSize = 14f
            setTextColor(color(R.color.agy_text_2))
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(8), dp(1), 0, dp(3))
            setTextIsSelectable(true)
            movementMethod = LinkMovementMethod.getInstance()
        }
        addView(view, matchWidth())
    }

    private fun addTable(lines: List<String>) {
        if (lines.isEmpty()) return
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        val codeView = TextView(context).apply {
            text = lines.joinToString("\n")
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            setTextColor(color(R.color.agy_code_text))
            setTextIsSelectable(true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundResource(R.drawable.bg_code_16)
        }
        row.addView(
            codeView,
            LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        val scroll = HorizontalScrollView(context).apply {
            isFillViewport = false
            addView(row)
        }
        addView(scroll, matchWidthWithBottom(dp(8)))
    }

    private fun addCode(lang: String, code: String) {
        if (code.isBlank()) return
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            setBackgroundResource(R.drawable.bg_code_16)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val langView = TextView(context).apply {
            text = lang.ifBlank { "code" }
            textSize = 10.5f
            setTextColor(color(R.color.agy_text_muted))
            setTypeface(typeface, Typeface.BOLD)
        }
        val copyView = TextView(context).apply {
            text = "复制"
            textSize = 10.5f
            setTextColor(color(R.color.agy_accent_text))
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(10), dp(2), 0, dp(2))
            setOnClickListener { copyToClipboard(code) }
        }
        header.addView(langView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(copyView)
        card.addView(header, matchWidth())

        val codeView = TextView(context).apply {
            text = code
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            setTextColor(color(R.color.agy_code_text))
            setTextIsSelectable(true)
            setHorizontallyScrolling(true)
            setPadding(0, dp(6), dp(6), 0)
        }
        val scroll = HorizontalScrollView(context).apply {
            isFillViewport = false
            addView(
                codeView,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        card.addView(scroll, matchWidth())
        addView(card, matchWidthWithBottom(dp(8)))
    }

    private fun addControls(showExpand: Boolean, showCollapse: Boolean, truncated: Boolean) {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        if (showExpand) {
            row.addView(action("展开全文") {
                expanded = true
                render()
            })
        }
        if (showCollapse) {
            row.addView(action("收起") {
                expanded = false
                render()
            })
        }
        row.addView(action("复制全文") { copyToClipboard(fullText) })
        addView(row, matchWidth())
        if (truncated) {
            val note = TextView(context).apply {
                text = "内容过长，当前仅显示前 ${if (expanded) EXPANDED_LIMIT else COLLAPSED_LIMIT} 字符；复制全文可获取完整内容。"
                textSize = 11f
                setTextColor(color(R.color.agy_amber))
                setPadding(0, 0, 0, dp(4))
            }
            addView(note, matchWidth())
        }
    }

    private fun action(label: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            textSize = 11.5f
            setTextColor(color(R.color.agy_accent_text))
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(4), dp(14), dp(4))
            setOnClickListener { onClick() }
        }
    }

    private fun addSpacer() {
        addView(Space(context), LayoutParams(LayoutParams.MATCH_PARENT, dp(4)))
    }

    private fun inline(text: String): CharSequence {
        val builder = SpannableStringBuilder(text)
        applyPattern(builder, INLINE_CODE_RE, 0, 1) { start, end ->
            builder.setSpan(
                TypefaceSpan("monospace"),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            builder.setSpan(
                BackgroundColorSpan(color(R.color.agy_code_bg)),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        applyPattern(builder, BOLD_RE, 0, 1) { start, end ->
            builder.setSpan(
                StyleSpan(Typeface.BOLD),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        applyImagePattern(builder)
        applyLinkPattern(builder)
        return builder
    }

    private fun applyPattern(
        builder: SpannableStringBuilder,
        regex: Regex,
        fullGroup: Int,
        contentGroup: Int,
        apply: (Int, Int) -> Unit
    ) {
        val matches = regex.findAll(builder.toString()).toList()
        for (match in matches.reversed()) {
            val content = match.groups[contentGroup] ?: continue
            val full = match.groups[fullGroup] ?: continue
            if (content.range.isEmpty()) continue
            builder.replace(full.range.first, full.range.last + 1, content.value)
            val start = full.range.first
            val end = start + content.value.length
            apply(start, end)
        }
    }

    private fun applyLinkPattern(builder: SpannableStringBuilder) {
        val matches = LINK_RE.findAll(builder.toString()).toList()
        for (match in matches.reversed()) {
            val label = match.groups[1]?.value ?: continue
            val url = match.groups[2]?.value ?: continue
            val full = match.groups[0] ?: continue
            builder.replace(full.range.first, full.range.last + 1, label)
            val start = full.range.first
            val end = start + label.length
            builder.setSpan(
                URLSpan(url),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    private fun applyImagePattern(builder: SpannableStringBuilder) {
        val imageMatches = IMAGE_RE.findAll(builder.toString()).toList()
        for (match in imageMatches.reversed()) {
            val alt = match.groups[1]?.value.orEmpty()
            val url = match.groups[2]?.value.orEmpty()
            val full = match.groups[0] ?: continue
            val label = if (alt.isBlank()) "[图片]" else "[图片: $alt]"
            builder.replace(full.range.first, full.range.last + 1, label)
            if (url.isNotBlank()) {
                builder.setSpan(
                    URLSpan(url),
                    full.range.first,
                    full.range.first + label.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
    }

    private fun stripInlineCode(text: String): String {
        return text.replace("`", "")
    }

    private fun chunkText(text: String, maxChars: Int): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + maxChars, text.length)
            if (end < text.length) {
                val newline = text.lastIndexOf('\n', end)
                if (newline > start + maxChars / 2) end = newline
            }
            chunks.add(text.substring(start, end))
            start = end
        }
        return chunks
    }

    private fun copyToClipboard(text: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("Antigravity content", text))
    }

    private fun matchWidth(): LayoutParams {
        return LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
    }

    private fun matchWidthWithBottom(bottom: Int): LayoutParams {
        return LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = bottom
        }
    }

    private fun color(resId: Int): Int = ContextCompat.getColor(context, resId)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val COLLAPSED_LIMIT = 16_000
        private const val EXPANDED_LIMIT = 80_000
        private val HEADING_RE = Regex("^(#{1,4})\\s+(.+)$")
        private val BULLET_RE = Regex("^[-*]\\s+(.+)$")
        private val NUMBERED_RE = Regex("^\\d+[.)]\\s+.*$")
        private val BOLD_RE = Regex("\\*\\*(.+?)\\*\\*")
        private val INLINE_CODE_RE = Regex("`([^`\\n]+)`")
        private val LINK_RE = Regex("\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)")
        private val IMAGE_RE = Regex("!\\[([^\\]]*)\\]\\((https?://[^)\\s]+)\\)")
    }
}
