package com.jiannuoc.antigravityremote

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.URLSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import androidx.core.content.ContextCompat

class MarkdownView(context: Context) : LinearLayout(context) {
    private var fullText: String = ""
    private var expanded: Boolean = false
    private var highlightQuery: String = ""

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    fun setMarkdown(
        text: String,
        forceExpanded: Boolean = false,
        highlightQuery: String = ""
    ) {
        val normalized = text.trimEnd()
        val cleanQuery = highlightQuery.trim()
        if (
            normalized == fullText &&
            cleanQuery == this.highlightQuery &&
            childCount > 0 &&
            (!forceExpanded || expanded)
        ) {
            return
        }
        if (normalized != fullText && !normalized.startsWith(fullText)) {
            expanded = false
        }
        fullText = normalized
        this.highlightQuery = cleanQuery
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
        val quote = StringBuilder()
        val code = StringBuilder()
        var codeLang = ""
        var inCode = false

        fun flushParagraph() {
            val value = paragraph.toString().trim()
            paragraph.setLength(0)
            if (value.isNotEmpty()) addParagraph(value)
        }

        fun flushQuote() {
            val value = quote.toString().trim()
            quote.setLength(0)
            if (value.isNotEmpty()) addQuote(value)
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
                flushQuote()
                flushTable()
                inCode = true
                codeLang = trimmed.removePrefix("```").trim()
                continue
            }

            if (trimmed.startsWith("|") && trimmed.contains("|")) {
                flushParagraph()
                flushQuote()
                table.add(trimmed)
                continue
            } else {
                flushTable()
            }

            if (trimmed.startsWith(">")) {
                flushParagraph()
                val content = trimmed.removePrefix(">").trimStart()
                if (quote.isNotEmpty()) quote.append('\n')
                quote.append(content)
                continue
            } else {
                flushQuote()
            }

            if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
                flushParagraph()
                addView(
                    AgyStyle.divider(context),
                    LayoutParams(LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                        topMargin = dp(8)
                        bottomMargin = dp(8)
                    }
                )
                continue
            }

            if (trimmed.isEmpty()) {
                flushParagraph()
                addSpacer()
                continue
            }

            val heading = HEADING_RE.matchEntire(trimmed)
            if (heading != null) {
                flushParagraph()
                addHeading(heading.groupValues[1].length, heading.groupValues[2])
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
        flushQuote()
        flushTable()
    }

    private fun addParagraph(text: String) {
        if (text.isBlank()) return
        for (chunk in chunkText(text, 8000)) {
            val view = TextView(context).apply {
                setText(inline(chunk), TextView.BufferType.SPANNABLE)
                typeface = AgyStyle.interRegular(context)
                textSize = 14.5f
                setTextColor(color(R.color.agy_text))
                setLineSpacing(dp(4).toFloat(), 1.05f)
                setTextIsSelectable(true)
                movementMethod = LinkMovementMethod.getInstance()
                setPadding(0, dp(2), 0, dp(6))
            }
            addView(view, matchWidth())
        }
    }

    private fun addQuote(text: String) {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(0, dp(3), 0, dp(6))
        }
        val bar = View(context).apply {
            setBackgroundColor(color(R.color.agy_border_strong))
            layoutParams = LayoutParams(dp(3), LayoutParams.MATCH_PARENT).apply {
                marginEnd = dp(10)
            }
        }
        val tv = TextView(context).apply {
            setText(inline(text), TextView.BufferType.SPANNABLE)
            typeface = AgyStyle.interRegular(context)
            textSize = 13.5f
            setTextColor(color(R.color.agy_text_2))
            setLineSpacing(dp(3).toFloat(), 1.05f)
            setTextIsSelectable(true)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(bar)
        row.addView(tv)
        addView(row, matchWidth())
    }

    private fun addHeading(level: Int, text: String) {
        val view = TextView(context).apply {
            setText(inline(text), TextView.BufferType.SPANNABLE)
            typeface = AgyStyle.interBold(context)
            setTextColor(color(R.color.agy_text))
            textSize = when (level) {
                1 -> 18.5f
                2 -> 16.5f
                3 -> 15f
                else -> 14.5f
            }
            setPadding(0, dp(10), 0, dp(4))
            setTextIsSelectable(true)
        }
        addView(view, matchWidth())
    }

    private fun addBullet(text: String) {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(dp(4), dp(1), 0, dp(3))
        }
        val dot = TextView(context).apply {
            this.text = "•"
            typeface = AgyStyle.interBold(context)
            textSize = 14f
            setTextColor(color(R.color.agy_text_muted))
            setPadding(0, 0, dp(8), 0)
        }
        val tv = TextView(context).apply {
            setText(inline(text), TextView.BufferType.SPANNABLE)
            typeface = AgyStyle.interRegular(context)
            textSize = 14f
            setTextColor(color(R.color.agy_text))
            setLineSpacing(dp(3).toFloat(), 1.05f)
            setTextIsSelectable(true)
            movementMethod = LinkMovementMethod.getInstance()
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(dot)
        row.addView(tv)
        addView(row, matchWidth())
    }

    private fun addNumbered(text: String) {
        val view = TextView(context).apply {
            setText(inline(text), TextView.BufferType.SPANNABLE)
            typeface = AgyStyle.interRegular(context)
            textSize = 14f
            setTextColor(color(R.color.agy_text))
            setLineSpacing(dp(3).toFloat(), 1.05f)
            setPadding(dp(6), dp(1), 0, dp(3))
            setTextIsSelectable(true)
            movementMethod = LinkMovementMethod.getInstance()
        }
        addView(view, matchWidth())
    }

    private fun addTable(rawLines: List<String>) {
        if (rawLines.isEmpty()) return
        val parsedRows = rawLines
            .filterNot { TABLE_SEP_RE.matches(it) }
            .map { row ->
                row.trim().trim('|').split('|').map { it.trim() }
            }
            .filter { it.isNotEmpty() }
        if (parsedRows.isEmpty()) return

        val colCount = parsedRows.maxOf { it.size }.coerceAtLeast(1)
        val tableLayout = TableLayout(context).apply {
            isShrinkAllColumns = false
            isStretchAllColumns = false
        }

        parsedRows.forEachIndexed { rowIdx, cells ->
            val tr = TableRow(context).apply {
                setBackgroundColor(
                    if (rowIdx == 0) color(R.color.agy_surface_subtle)
                    else color(R.color.agy_surface)
                )
            }
            for (c in 0 until colCount) {
                val cellText = cells.getOrElse(c) { "" }
                val tv = TextView(context).apply {
                    setText(inline(cellText), TextView.BufferType.SPANNABLE)
                    typeface = if (rowIdx == 0) AgyStyle.interSemiBold(context) else AgyStyle.interRegular(context)
                    textSize = 12.5f
                    setTextColor(if (rowIdx == 0) color(R.color.agy_text) else color(R.color.agy_text_2))
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                    maxWidth = dp(240)
                    setTextIsSelectable(true)
                }
                tr.addView(tv)
            }
            tableLayout.addView(tr)
            if (rowIdx < parsedRows.lastIndex) {
                tableLayout.addView(
                    View(context).apply {
                        setBackgroundColor(color(R.color.agy_divider))
                        layoutParams = TableLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            dp(1).coerceAtLeast(1)
                        )
                    }
                )
            }
        }

        val wrapper = HorizontalScrollView(context).apply {
            isFillViewport = false
            setBackgroundResource(R.drawable.bg_card_surface)
            addView(tableLayout)
        }
        addView(wrapper, matchWidthWithBottom(dp(8)))
    }

    private fun addCode(lang: String, code: String) {
        if (code.isBlank()) return
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            setBackgroundResource(R.drawable.bg_code_block)
            setPadding(dp(11), dp(8), dp(11), dp(9))
        }

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val langView = TextView(context).apply {
            text = lang.ifBlank { "code" }
            typeface = AgyStyle.monoMedium(context)
            textSize = 10.5f
            setTextColor(color(R.color.agy_text_muted))
        }
        val copyView = TextView(context).apply {
            text = "复制"
            typeface = AgyStyle.interMedium(context)
            textSize = 11f
            setTextColor(color(R.color.agy_text_2))
            setPadding(dp(10), dp(2), dp(2), dp(2))
            setOnClickListener {
                AgyStyle.copyToClipboard(context, "code", code)
                text = "已复制"
                postDelayed({ text = "复制" }, 1400L)
            }
        }
        header.addView(langView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(copyView)
        card.addView(header, matchWidth())

        val isDiffBlock = lang.equals("diff", ignoreCase = true) || lang.equals("patch", ignoreCase = true)
        val displaySeq: CharSequence = if (isDiffBlock) {
            applyFindHighlight(AgyStyle.buildDiffSpannable(context, code))
        } else {
            applyFindHighlight(SpannableStringBuilder(code))
        }

        val codeView = TextView(context).apply {
            setText(displaySeq, TextView.BufferType.SPANNABLE)
            typeface = AgyStyle.monoRegular(context)
            textSize = 11.5f
            setTextColor(color(R.color.agy_code_text))
            setLineSpacing(dp(2).toFloat(), 1.05f)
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
        row.addView(action("复制全文") { AgyStyle.copyToClipboard(context, "markdown", fullText) })
        addView(row, matchWidth())
        if (truncated) {
            val note = TextView(context).apply {
                text = "内容过长，仅展示前 ${if (expanded) EXPANDED_LIMIT else COLLAPSED_LIMIT} 字符；可点击复制全文。"
                typeface = AgyStyle.interRegular(context)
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
            typeface = AgyStyle.interSemiBold(context)
            textSize = 11.5f
            setTextColor(color(R.color.agy_text_2))
            setPadding(0, dp(4), dp(14), dp(4))
            setOnClickListener { onClick() }
        }
    }

    private fun addSpacer() {
        addView(Space(context), LayoutParams(LayoutParams.MATCH_PARENT, dp(4)))
    }

    private fun inline(text: String): CharSequence {
        val builder = SpannableStringBuilder(text)
        val monoFace = AgyStyle.monoRegular(context)
        val inlineBg = color(context, R.color.agy_inline_code_bg)
        val inlineFg = color(context, R.color.agy_inline_code_text)

        applyPattern(builder, INLINE_CODE_RE, 0, 1) { start, end ->
            builder.setSpan(CustomTypefaceSpan(monoFace), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            builder.setSpan(BackgroundColorSpan(inlineBg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            builder.setSpan(ForegroundColorSpan(inlineFg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        applyPattern(builder, BOLD_RE, 0, 1) { start, end ->
            builder.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        applyImagePattern(builder)
        applyLinkPattern(builder)
        return applyFindHighlight(builder)
    }

    private fun applyFindHighlight(builder: SpannableStringBuilder): SpannableStringBuilder {
        val q = highlightQuery
        if (q.isEmpty()) return builder
        val text = builder.toString()
        val hlBg = color(context, R.color.agy_find_highlight)
        var startIdx = 0
        while (startIdx < text.length) {
            val found = text.indexOf(q, startIdx, ignoreCase = true)
            if (found < 0) break
            builder.setSpan(
                BackgroundColorSpan(hlBg),
                found,
                found + q.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            startIdx = found + q.length
        }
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
            apply(start, start + content.value.length)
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
            builder.setSpan(URLSpan(url), start, start + label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun applyImagePattern(builder: SpannableStringBuilder) {
        val matches = IMAGE_RE.findAll(builder.toString()).toList()
        for (match in matches.reversed()) {
            val alt = match.groups[1]?.value.orEmpty()
            val url = match.groups[2]?.value.orEmpty()
            val full = match.groups[0] ?: continue
            val label = if (alt.isBlank()) "[图片]" else "[图片: $alt]"
            builder.replace(full.range.first, full.range.last + 1, label)
            if (url.isNotBlank()) {
                builder.setSpan(URLSpan(url), full.range.first, full.range.first + label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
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

    private fun matchWidth(): LayoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)

    private fun matchWidthWithBottom(bottom: Int): LayoutParams =
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = bottom }

    private fun color(resId: Int): Int = ContextCompat.getColor(context, resId)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val COLLAPSED_LIMIT = 16_000
        private const val EXPANDED_LIMIT = 80_000
        private val HEADING_RE = Regex("^(#{1,4})\\s+(.+)$")
        private val BULLET_RE = Regex("^[-*]\\s+(.+)$")
        private val NUMBERED_RE = Regex("^\\d+[.)]\\s+.*$")
        private val TABLE_SEP_RE = Regex("^\\|?[\\s:|-]+\\|?$")
        private val BOLD_RE = Regex("\\*\\*(.+?)\\*\\*")
        private val INLINE_CODE_RE = Regex("`([^`\\n]+)`")
        private val LINK_RE = Regex("\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)")
        private val IMAGE_RE = Regex("!\\[([^\\]]*)\\]\\((https?://[^)\\s]+)\\)")
    }
}
