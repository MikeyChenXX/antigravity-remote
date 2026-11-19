package com.jiannuoc.antigravityremote

import android.content.Context
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID

object AttachmentHelper {

    fun handleSelectedImageUri(
        context: Context,
        scope: CoroutineScope,
        controller: WorkspaceController,
        progressView: TextView,
        uri: Uri,
        onToast: (String) -> Unit
    ) {
        val st = controller.currentState()
        val displayName = AgyStyle.queryDisplayName(context, uri, "photo.jpg")
        if (st.activeSupportsImages) {
            progressView.visibility = View.VISIBLE
            progressView.text = "正在压缩图片 $displayName ..."
            scope.launch {
                val prepared = AgyStyle.prepareInlineImage(context, uri, displayName)
                progressView.visibility = View.GONE
                prepared.onSuccess { img ->
                    controller.addComposerAttachment(img)
                    onToast("已附加图片 (${img.byteSize / 1024} KB)")
                }.onFailure { err ->
                    onToast("图片处理失败：${err.message}")
                }
            }
        } else {
            uploadUriAsFileAttachment(context, scope, controller, progressView, uri, onToast)
        }
    }

    fun uploadUriAsFileAttachment(
        context: Context,
        scope: CoroutineScope,
        controller: WorkspaceController,
        progressView: TextView,
        uri: Uri,
        onToast: (String) -> Unit
    ) {
        val st = controller.currentState()
        val fileName = AgyStyle.queryDisplayName(context, uri, "file.bin")
        progressView.visibility = View.VISIBLE
        progressView.text = "正在上传 $fileName (0%)..."
        scope.launch {
            val res = AgyApiClient.uploadStream(
                context = context,
                state = st.tunnelState,
                uri = uri,
                fileName = fileName,
                projectPath = st.activeWorkspacePath,
                onProgress = { pct -> progressView.text = "正在上传 $fileName ($pct%)..." }
            )
            progressView.visibility = View.GONE
            res.onSuccess { uploaded ->
                val targetPath = uploaded.fullPath.ifBlank { uploaded.relativePath }
                attachFileRefChip(controller, AgyApiClient.pathToFileUri(targetPath), targetPath)
                onToast("已上传并附加 ${uploaded.fileName}")
            }.onFailure { err ->
                onToast("上传失败：${err.message}")
            }
        }
    }

    fun attachFileRefChip(controller: WorkspaceController, absoluteUri: String, path: String) {
        val label = "@" + path.substringAfterLast('\\').substringAfterLast('/').ifBlank { "file" }
        controller.addComposerAttachment(
            ComposerAttachment.FileReference(
                id = "file_" + UUID.randomUUID().toString().take(8),
                label = label,
                absoluteUri = absoluteUri,
                displayPath = path
            )
        )
    }

    fun attachArtifactChip(controller: WorkspaceController, snap: LsArtifactSnapshot) {
        controller.addComposerAttachment(
            ComposerAttachment.ArtifactCommentChip(
                id = "art_" + UUID.randomUUID().toString().take(8),
                label = "批注:${snap.name}",
                artifactUri = snap.absoluteUri,
                artifactName = snap.name
            )
        )
    }

    fun renderComposerChips(
        context: Context,
        scrollContainer: View,
        chipsContainer: LinearLayout,
        attachments: List<ComposerAttachment>,
        onRemove: (String) -> Unit
    ) {
        chipsContainer.removeAllViews()
        if (attachments.isEmpty()) {
            scrollContainer.visibility = View.GONE
            return
        }
        scrollContainer.visibility = View.VISIBLE
        attachments.forEach { att ->
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_pill_subtle)
                setPadding(AgyStyle.dp(context, 9), AgyStyle.dp(context, 4), AgyStyle.dp(context, 6), AgyStyle.dp(context, 4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = AgyStyle.dp(context, 6) }
            }
            val iconRes = when (att) {
                is ComposerAttachment.InlineImage -> R.drawable.ic_image
                is ComposerAttachment.FileReference -> R.drawable.ic_file_code
                is ComposerAttachment.ArtifactCommentChip -> R.drawable.ic_file_text
            }
            chip.addView(AgyStyle.icon(context, iconRes, 12, R.color.agy_text_2))
            chip.addView(
                TextView(context).apply {
                    text = att.label
                    typeface = AgyStyle.monoRegular(context)
                    textSize = 11.5f
                    maxLines = 1
                    setTextColor(AgyStyle.color(context, R.color.agy_text))
                    setPadding(AgyStyle.dp(context, 5), 0, AgyStyle.dp(context, 5), 0)
                }
            )
            chip.addView(
                AgyStyle.icon(context, R.drawable.ic_close, 12, R.color.agy_text_muted).apply {
                    setOnClickListener { onRemove(att.id) }
                }
            )
            chipsContainer.addView(chip)
        }
    }

    fun populateEmptyQuickPrompts(
        context: Context,
        container: LinearLayout,
        onSelectPrompt: (String) -> Unit
    ) {
        container.removeAllViews()
        listOf(
            "梳理当前项目结构并列出近期待办",
            "检查当前分支的未提交变更并提出审查建议",
            "帮我设计并实现一个新功能模块"
        ).forEach { prompt ->
            container.addView(
                TextView(context).apply {
                    text = prompt
                    typeface = AgyStyle.interRegular(context)
                    textSize = 12.5f
                    setTextColor(AgyStyle.color(context, R.color.agy_text_2))
                    setBackgroundResource(R.drawable.bg_card_surface)
                    isClickable = true
                    isFocusable = true
                    setPadding(AgyStyle.dp(context, 14), AgyStyle.dp(context, 10), AgyStyle.dp(context, 14), AgyStyle.dp(context, 10))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = AgyStyle.dp(context, 8) }
                    setOnClickListener { onSelectPrompt(prompt) }
                }
            )
        }
    }
}
