package com.jiannuoc.antigravityremote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

class CustomTypefaceSpan(private val customTypeface: Typeface) : MetricAffectingSpan() {
    override fun updateDrawState(tp: TextPaint) {
        tp.typeface = customTypeface
    }

    override fun updateMeasureState(tp: TextPaint) {
        tp.typeface = customTypeface
    }
}

object AgyStyle {
    @Volatile private var cachedInterReg: Typeface? = null
    @Volatile private var cachedInterMed: Typeface? = null
    @Volatile private var cachedInterSemi: Typeface? = null
    @Volatile private var cachedInterBold: Typeface? = null
    @Volatile private var cachedMonoReg: Typeface? = null
    @Volatile private var cachedMonoMed: Typeface? = null

    fun interRegular(context: Context): Typeface =
        cachedInterReg ?: loadFont(context, R.font.inter_regular, Typeface.SANS_SERIF).also { cachedInterReg = it }

    fun interMedium(context: Context): Typeface =
        cachedInterMed ?: loadFont(context, R.font.inter_medium, Typeface.SANS_SERIF).also { cachedInterMed = it }

    fun interSemiBold(context: Context): Typeface =
        cachedInterSemi ?: loadFont(context, R.font.inter_semibold, Typeface.DEFAULT_BOLD).also { cachedInterSemi = it }

    fun interBold(context: Context): Typeface =
        cachedInterBold ?: loadFont(context, R.font.inter_bold, Typeface.DEFAULT_BOLD).also { cachedInterBold = it }

    fun monoRegular(context: Context): Typeface =
        cachedMonoReg ?: loadFont(context, R.font.jetbrains_mono_regular, Typeface.MONOSPACE).also { cachedMonoReg = it }

    fun monoMedium(context: Context): Typeface =
        cachedMonoMed ?: loadFont(context, R.font.jetbrains_mono_medium, Typeface.MONOSPACE).also { cachedMonoMed = it }

    private fun loadFont(context: Context, fontRes: Int, fallback: Typeface): Typeface {
        return runCatching { ResourcesCompat.getFont(context, fontRes) }.getOrNull() ?: fallback
    }

    fun applyTnum(tv: TextView) {
        tv.fontFeatureSettings = "tnum"
    }

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    fun dpF(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    fun color(context: Context, resId: Int): Int = ContextCompat.getColor(context, resId)

    fun icon(
        context: Context,
        resId: Int,
        sizeDp: Int = 18,
        tintColorRes: Int = R.color.agy_text_2
    ): ImageView {
        return ImageView(context).apply {
            setImageResource(resId)
            setColorFilter(color(context, tintColorRes))
            scaleType = ImageView.ScaleType.FIT_CENTER
            val px = dp(context, sizeDp)
            layoutParams = LinearLayout.LayoutParams(px, px)
        }
    }

    fun divider(context: Context, horizontalMarginDp: Int = 0): View {
        return View(context).apply {
            setBackgroundColor(color(context, R.color.agy_divider))
            val margin = dp(context, horizontalMarginDp)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(context, 1).coerceAtLeast(1)
            ).apply {
                marginStart = margin
                marginEnd = margin
            }
        }
    }

    fun createSectionTitle(context: Context, title: String): TextView {
        return TextView(context).apply {
            text = title
            typeface = interSemiBold(context)
            textSize = 11.5f
            setTextColor(color(context, R.color.agy_text_muted))
            setPadding(dp(context, 4), dp(context, 12), dp(context, 4), dp(context, 6))
        }
    }

    fun createPillButton(
        context: Context,
        label: String,
        primary: Boolean = false,
        destructive: Boolean = false,
        onClick: () -> Unit
    ): TextView {
        return TextView(context).apply {
            text = label
            typeface = interSemiBold(context)
            textSize = 12.5f
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8))
            when {
                primary -> {
                    setBackgroundResource(R.drawable.bg_pill_graphite)
                    setTextColor(color(context, R.color.agy_on_primary))
                }
                destructive -> {
                    setBackgroundResource(R.drawable.bg_pill_red_soft)
                    setTextColor(color(context, R.color.agy_error_text))
                }
                else -> {
                    setBackgroundResource(R.drawable.bg_pill_surface)
                    setTextColor(color(context, R.color.agy_text))
                }
            }
            setOnClickListener { onClick() }
        }
    }

    fun createSheetShell(
        context: Context,
        title: String,
        subtitle: String = "",
        rightActionLabel: String = "",
        onRightAction: (() -> Unit)? = null
    ): Pair<LinearLayout, LinearLayout> {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_sheet_top)
            setPadding(0, dp(context, 10), 0, dp(context, 14))
        }

        val handle = View(context).apply {
            setBackgroundResource(R.drawable.bg_pill_subtle)
            layoutParams = LinearLayout.LayoutParams(dp(context, 36), dp(context, 4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(context, 10)
            }
        }
        root.addView(handle)

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 18), dp(context, 4), dp(context, 14), dp(context, 10))
        }

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(
            TextView(context).apply {
                text = title
                typeface = interBold(context)
                textSize = 16f
                setTextColor(color(context, R.color.agy_text))
            }
        )
        if (subtitle.isNotBlank()) {
            titleCol.addView(
                TextView(context).apply {
                    text = subtitle
                    typeface = interRegular(context)
                    textSize = 12f
                    setTextColor(color(context, R.color.agy_text_muted))
                    setPadding(0, dp(context, 2), 0, 0)
                }
            )
        }
        header.addView(titleCol)

        if (rightActionLabel.isNotBlank() && onRightAction != null) {
            header.addView(
                TextView(context).apply {
                    text = rightActionLabel
                    typeface = interSemiBold(context)
                    textSize = 12f
                    setTextColor(color(context, R.color.agy_text))
                    setBackgroundResource(R.drawable.bg_pill_surface)
                    setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6))
                    setOnClickListener { onRightAction() }
                }
            )
        }

        root.addView(header)
        root.addView(divider(context))

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 8))
        }
        root.addView(body)
        return root to body
    }

    fun buildDiffSpannable(context: Context, diffText: String): SpannableStringBuilder {
        val builder = SpannableStringBuilder(diffText)
        val addBg = color(context, R.color.agy_diff_add_bg)
        val addFg = color(context, R.color.agy_diff_add_text)
        val delBg = color(context, R.color.agy_diff_del_bg)
        val delFg = color(context, R.color.agy_diff_del_text)
        val hunkBg = color(context, R.color.agy_diff_hunk_bg)
        val hunkFg = color(context, R.color.agy_diff_hunk_text)

        var pos = 0
        val lines = diffText.split('\n')
        for (line in lines) {
            val end = (pos + line.length).coerceAtMost(builder.length)
            if (end > pos) {
                when {
                    line.startsWith("@@") -> {
                        builder.setSpan(BackgroundColorSpan(hunkBg), pos, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        builder.setSpan(ForegroundColorSpan(hunkFg), pos, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    line.startsWith("+") && !line.startsWith("+++") -> {
                        builder.setSpan(BackgroundColorSpan(addBg), pos, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        builder.setSpan(ForegroundColorSpan(addFg), pos, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    line.startsWith("-") && !line.startsWith("---") -> {
                        builder.setSpan(BackgroundColorSpan(delBg), pos, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        builder.setSpan(ForegroundColorSpan(delFg), pos, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }
            pos = end + 1
        }
        return builder
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun queryDisplayName(context: Context, uri: Uri, fallback: String = "attachment"): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)?.trim().orEmpty()
                        if (name.isNotEmpty()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { fallback } ?: fallback
    }

    suspend fun prepareInlineImage(
        context: Context,
        uri: Uri,
        displayName: String
    ): Result<ComposerAttachment.InlineImage> = withContext(Dispatchers.IO) {
        runCatching {
            val maxEdge = 1920
            val maxBytes = 1_500_000

            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, boundsOpts)
            } ?: throw IllegalStateException("无法读取所选图片")

            val srcW = boundsOpts.outWidth
            val srcH = boundsOpts.outHeight
            check(srcW > 0 && srcH > 0) { "无效图片格式" }

            var sampleSize = 1
            while (max(srcW / sampleSize, srcH / sampleSize) > maxEdge * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: throw IllegalStateException("图片解码失败")

            val orientation = runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            val oriented = try {
                val matrix = Matrix()
                when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                    ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
                    else -> Unit
                }
                if (!matrix.isIdentity) {
                    Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }
            } catch (t: Throwable) {
                decoded.recycle()
                throw t
            }

            val scaled = try {
                val curMax = max(oriented.width, oriented.height)
                if (curMax > maxEdge) {
                    val scale = maxEdge.toFloat() / curMax.toFloat()
                    val dstW = (oriented.width * scale).roundToInt().coerceAtLeast(1)
                    val dstH = (oriented.height * scale).roundToInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(oriented, dstW, dstH, true).also {
                        if (it !== oriented) oriented.recycle()
                    }
                } else {
                    oriented
                }
            } catch (t: Throwable) {
                oriented.recycle()
                throw t
            }

            try {
                var quality = 85
                var jpegBytes = ByteArray(0)
                while (quality >= 45) {
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    jpegBytes = out.toByteArray()
                    if (jpegBytes.size <= maxBytes) break
                    quality -= 10
                }
                val b64 = Base64.getEncoder().encodeToString(jpegBytes)
                ComposerAttachment.InlineImage(
                    id = "img_" + UUID.randomUUID().toString().take(8),
                    label = displayName.ifBlank { "image.jpg" },
                    base64Data = b64,
                    mimeType = "image/jpeg",
                    byteSize = jpegBytes.size
                )
            } finally {
                scaled.recycle()
            }
        }
    }
}
