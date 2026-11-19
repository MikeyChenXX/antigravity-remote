package com.jiannuoc.antigravityremote

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

class ApprovalDockView(
    private val container: FrameLayout,
    private val onSubmitDecision: (PendingInteraction, InteractionDecision) -> Unit,
    private val onOpenGoogleSignIn: () -> Unit
) {
    private var lastSignature: String = ""

    fun render(
        interactions: List<PendingInteraction>,
        needsDesktopSignIn: Boolean
    ) {
        val head = interactions.firstOrNull()
        val sig = if (head != null) {
            "int:${head.trajectoryId}:${head.stepIndex}:${interactions.size}:${head.javaClass.simpleName}"
        } else if (needsDesktopSignIn) {
            "oauth_needed"
        } else {
            "empty"
        }
        if (sig == lastSignature) return
        lastSignature = sig

        container.removeAllViews()
        if (head == null && !needsDesktopSignIn) {
            container.visibility = View.GONE
            return
        }

        val ctx = container.context
        container.visibility = View.VISIBLE

        if (head == null && needsDesktopSignIn) {
            container.addView(buildGoogleSignInCard(ctx))
            return
        }

        val interaction = head!!
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_approval_card)
            elevation = AgyStyle.dpF(ctx, 2f)
            setPadding(AgyStyle.dp(ctx, 14), AgyStyle.dp(ctx, 11), AgyStyle.dp(ctx, 14), AgyStyle.dp(ctx, 11))
        }

        // Top badge + title row
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            View(ctx).apply {
                setBackgroundResource(R.drawable.bg_dot_amber)
                layoutParams = LinearLayout.LayoutParams(AgyStyle.dp(ctx, 7), AgyStyle.dp(ctx, 7)).apply {
                    marginEnd = AgyStyle.dp(ctx, 8)
                }
            }
        )
        header.addView(
            TextView(ctx).apply {
                text = interaction.title
                typeface = AgyStyle.interSemiBold(ctx)
                textSize = 13.5f
                setTextColor(AgyStyle.color(ctx, R.color.agy_text))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        if (interactions.size > 1) {
            header.addView(
                TextView(ctx).apply {
                    text = "1 / ${interactions.size}"
                    typeface = AgyStyle.interSemiBold(ctx)
                    textSize = 11f
                    AgyStyle.applyTnum(this)
                    setTextColor(AgyStyle.color(ctx, R.color.agy_amber))
                    setBackgroundResource(R.drawable.bg_pill_amber_soft)
                    setPadding(AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 2), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 2))
                }
            )
        }
        card.addView(header)

        when (interaction) {
            is PendingInteraction.Permission -> bindPermissionCard(ctx, card, interaction)
            is PendingInteraction.RunCommand -> bindRunCommandCard(ctx, card, interaction)
            is PendingInteraction.FilePermission -> bindFilePermissionCard(ctx, card, interaction)
            is PendingInteraction.AskQuestion -> bindAskQuestionCard(ctx, card, interaction)
            is PendingInteraction.Approval -> bindSimpleConfirmCard(ctx, card, interaction, "批准继续") { ok ->
                onSubmitDecision(interaction, InteractionDecision.Approval(confirm = ok))
            }
            is PendingInteraction.Mcp -> bindSimpleConfirmCard(ctx, card, interaction, "允许调用") { ok ->
                onSubmitDecision(interaction, InteractionDecision.Mcp(confirm = ok))
            }
            is PendingInteraction.Elicitation -> bindElicitationCard(ctx, card, interaction)
        }

        container.addView(
            card,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    private fun buildGoogleSignInCard(ctx: Context): View {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_approval_card)
            setPadding(AgyStyle.dp(ctx, 14), AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 12), AgyStyle.dp(ctx, 10))

            addView(
                View(ctx).apply {
                    setBackgroundResource(R.drawable.bg_dot_amber)
                    layoutParams = LinearLayout.LayoutParams(AgyStyle.dp(ctx, 7), AgyStyle.dp(ctx, 7)).apply {
                        marginEnd = AgyStyle.dp(ctx, 8)
                    }
                }
            )
            addView(
                TextView(ctx).apply {
                    text = "桌面端需要完成 Google 账号登录授权"
                    typeface = AgyStyle.interMedium(ctx)
                    textSize = 12.5f
                    setTextColor(AgyStyle.color(ctx, R.color.agy_text))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            addView(
                AgyStyle.createPillButton(ctx, "前往授权", primary = true) {
                    onOpenGoogleSignIn()
                }
            )
        }
    }

    private fun bindPermissionCard(ctx: Context, card: LinearLayout, item: PendingInteraction.Permission) {
        if (item.detail.isNotBlank()) {
            card.addView(buildDetailCodeBox(ctx, item.detail))
        }
        val denyNote = EditText(ctx).apply {
            hint = "拒绝原因（可选）"
            typeface = AgyStyle.interRegular(ctx)
            textSize = 12.5f
            setTextColor(AgyStyle.color(ctx, R.color.agy_text))
            setHintTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
            setBackgroundResource(R.drawable.bg_card_subtle)
            setPadding(AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 7), AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 7))
            visibility = View.GONE
        }
        card.addView(
            denyNote,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = AgyStyle.dp(ctx, 6)
            }
        )

        val actionsScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = AgyStyle.dp(ctx, 10) }
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(
            AgyStyle.createPillButton(ctx, "拒绝", destructive = true) {
                onSubmitDecision(
                    item,
                    InteractionDecision.Permission(
                        allow = false,
                        scope = "PERMISSION_SCOPE_ONCE",
                        denyInstruction = denyNote.text?.toString().orEmpty().trim()
                    )
                )
            },
            marginEndParams(ctx, 6)
        )
        row.addView(
            AgyStyle.createPillButton(ctx, "允许本次", primary = true) {
                onSubmitDecision(item, InteractionDecision.Permission(allow = true, scope = "PERMISSION_SCOPE_ONCE"))
            },
            marginEndParams(ctx, 6)
        )
        row.addView(
            AgyStyle.createPillButton(ctx, "本会话允许") {
                onSubmitDecision(item, InteractionDecision.Permission(allow = true, scope = "PERMISSION_SCOPE_CONVERSATION"))
            },
            marginEndParams(ctx, 6)
        )
        row.addView(
            AgyStyle.createPillButton(ctx, "始终允许") {
                onSubmitDecision(item, InteractionDecision.Permission(allow = true, scope = "PERMISSION_SCOPE_WORKSPACE"))
            }
        )
        actionsScroll.addView(row)
        card.addView(actionsScroll)
    }

    private fun bindRunCommandCard(ctx: Context, card: LinearLayout, item: PendingInteraction.RunCommand) {
        val cmdInput = EditText(ctx).apply {
            setText(item.proposedCommandLine)
            typeface = AgyStyle.monoRegular(ctx)
            textSize = 12f
            setTextColor(AgyStyle.color(ctx, R.color.agy_code_text))
            setBackgroundResource(R.drawable.bg_code_block)
            setPadding(AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 8))
            maxLines = 4
        }
        card.addView(
            cmdInput,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = AgyStyle.dp(ctx, 8)
            }
        )
        if (item.cwd.isNotBlank()) {
            card.addView(
                TextView(ctx).apply {
                    text = "工作目录：${item.cwd}"
                    typeface = AgyStyle.monoRegular(ctx)
                    textSize = 11f
                    setTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
                    setPadding(AgyStyle.dp(ctx, 2), AgyStyle.dp(ctx, 4), 0, 0)
                }
            )
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = AgyStyle.dp(ctx, 10) }
        }
        row.addView(
            AgyStyle.createPillButton(ctx, "拒绝", destructive = true) {
                onSubmitDecision(
                    item,
                    InteractionDecision.RunCommand(
                        confirm = false,
                        proposedCommandLine = item.proposedCommandLine,
                        submittedCommandLine = cmdInput.text?.toString().orEmpty()
                    )
                )
            },
            marginEndParams(ctx, 8)
        )
        row.addView(
            AgyStyle.createPillButton(ctx, "允许执行", primary = true) {
                val submitted = cmdInput.text?.toString().orEmpty().ifBlank { item.proposedCommandLine }
                onSubmitDecision(
                    item,
                    InteractionDecision.RunCommand(
                        confirm = true,
                        proposedCommandLine = item.proposedCommandLine,
                        submittedCommandLine = submitted
                    )
                )
            }
        )
        card.addView(row)
    }

    private fun bindFilePermissionCard(ctx: Context, card: LinearLayout, item: PendingInteraction.FilePermission) {
        card.addView(buildDetailCodeBox(ctx, item.detail))
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = AgyStyle.dp(ctx, 10) }
        }
        row.addView(
            AgyStyle.createPillButton(ctx, "拒绝", destructive = true) {
                onSubmitDecision(
                    item,
                    InteractionDecision.FilePermission(
                        allow = false,
                        scope = "PERMISSION_SCOPE_ONCE",
                        absolutePathUri = item.absolutePathUri
                    )
                )
            },
            marginEndParams(ctx, 6)
        )
        row.addView(
            AgyStyle.createPillButton(ctx, "允许本次", primary = true) {
                onSubmitDecision(
                    item,
                    InteractionDecision.FilePermission(
                        allow = true,
                        scope = "PERMISSION_SCOPE_ONCE",
                        absolutePathUri = item.absolutePathUri
                    )
                )
            },
            marginEndParams(ctx, 6)
        )
        row.addView(
            AgyStyle.createPillButton(ctx, "本会话允许") {
                onSubmitDecision(
                    item,
                    InteractionDecision.FilePermission(
                        allow = true,
                        scope = "PERMISSION_SCOPE_CONVERSATION",
                        absolutePathUri = item.absolutePathUri
                    )
                )
            }
        )
        card.addView(row)
    }

    private fun bindAskQuestionCard(ctx: Context, card: LinearLayout, item: PendingInteraction.AskQuestion) {
        val selectedByQuestion = Array(item.questions.size) { LinkedHashSet<String>() }
        val writeIns = ArrayList<EditText>()

        item.questions.forEachIndexed { qIdx, q ->
            card.addView(
                TextView(ctx).apply {
                    text = q.question
                    typeface = AgyStyle.interMedium(ctx)
                    textSize = 13f
                    setTextColor(AgyStyle.color(ctx, R.color.agy_text))
                    setPadding(0, AgyStyle.dp(ctx, 8), 0, AgyStyle.dp(ctx, 6))
                }
            )

            val optionViews = mutableListOf<Pair<String, TextView>>()
            fun refreshStyles() {
                for ((optId, tv) in optionViews) {
                    val active = selectedByQuestion[qIdx].contains(optId)
                    tv.setBackgroundResource(if (active) R.drawable.bg_pill_graphite else R.drawable.bg_card_subtle)
                    tv.setTextColor(
                        AgyStyle.color(ctx, if (active) R.color.agy_on_primary else R.color.agy_text)
                    )
                }
            }

            q.options.forEach { opt ->
                val tv = TextView(ctx).apply {
                    text = opt.text
                    typeface = AgyStyle.interRegular(ctx)
                    textSize = 12.5f
                    isClickable = true
                    isFocusable = true
                    setBackgroundResource(R.drawable.bg_card_subtle)
                    setTextColor(AgyStyle.color(ctx, R.color.agy_text))
                    setPadding(AgyStyle.dp(ctx, 12), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 12), AgyStyle.dp(ctx, 8))
                    setOnClickListener {
                        val set = selectedByQuestion[qIdx]
                        if (q.isMultiSelect) {
                            if (!set.add(opt.id)) set.remove(opt.id)
                        } else {
                            set.clear()
                            set.add(opt.id)
                        }
                        refreshStyles()
                    }
                }
                optionViews.add(opt.id to tv)
                card.addView(
                    tv,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = AgyStyle.dp(ctx, 5) }
                )
            }

            val input = EditText(ctx).apply {
                hint = "或输入自定义回复..."
                typeface = AgyStyle.interRegular(ctx)
                textSize = 12.5f
                setTextColor(AgyStyle.color(ctx, R.color.agy_text))
                setHintTextColor(AgyStyle.color(ctx, R.color.agy_text_muted))
                setBackgroundResource(R.drawable.bg_card_subtle)
                setPadding(AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 8))
            }
            writeIns.add(input)
            card.addView(
                input,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = AgyStyle.dp(ctx, 2) }
            )
        }

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = AgyStyle.dp(ctx, 10) }
        }
        row.addView(
            AgyStyle.createPillButton(ctx, "取消") {
                onSubmitDecision(item, InteractionDecision.AskQuestion(emptyList(), cancelled = true))
            },
            marginEndParams(ctx, 8)
        )
        row.addView(
            AgyStyle.createPillButton(ctx, "提交回答", primary = true) {
                val answers = item.questions.mapIndexed { idx, q ->
                    AskQuestionAnswer(
                        question = q.question,
                        options = q.options,
                        isMultiSelect = q.isMultiSelect,
                        selectedOptionIds = selectedByQuestion[idx].toList(),
                        writeInResponse = writeIns[idx].text?.toString().orEmpty().trim()
                    )
                }
                onSubmitDecision(item, InteractionDecision.AskQuestion(answers, cancelled = false))
            }
        )
        card.addView(row)
    }

    private fun bindSimpleConfirmCard(
        ctx: Context,
        card: LinearLayout,
        item: PendingInteraction,
        approveLabel: String,
        onResult: (Boolean) -> Unit
    ) {
        if (item.detail.isNotBlank()) {
            card.addView(buildDetailCodeBox(ctx, item.detail))
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = AgyStyle.dp(ctx, 10) }
        }
        row.addView(
            AgyStyle.createPillButton(ctx, "拒绝", destructive = true) { onResult(false) },
            marginEndParams(ctx, 8)
        )
        row.addView(AgyStyle.createPillButton(ctx, approveLabel, primary = true) { onResult(true) })
        card.addView(row)
    }

    private fun bindElicitationCard(ctx: Context, card: LinearLayout, item: PendingInteraction.Elicitation) {
        if (item.detail.isNotBlank()) {
            card.addView(buildDetailCodeBox(ctx, item.detail))
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = AgyStyle.dp(ctx, 10) }
        }
        if (item.url.isNotBlank()) {
            row.addView(
                AgyStyle.createPillButton(ctx, "打开验证链接") {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url))) }
                },
                marginEndParams(ctx, 8)
            )
        }
        row.addView(
            AgyStyle.createPillButton(ctx, "取消", destructive = true) {
                onSubmitDecision(item, InteractionDecision.Elicitation(action = "cancel"))
            },
            marginEndParams(ctx, 8)
        )
        row.addView(
            AgyStyle.createPillButton(ctx, "确认继续", primary = true) {
                onSubmitDecision(item, InteractionDecision.Elicitation(action = "accept"))
            }
        )
        card.addView(row)
    }

    private fun buildDetailCodeBox(ctx: Context, text: String): TextView {
        return TextView(ctx).apply {
            this.text = text.take(600)
            typeface = AgyStyle.monoRegular(ctx)
            textSize = 11.5f
            setTextColor(AgyStyle.color(ctx, R.color.agy_code_text))
            setBackgroundResource(R.drawable.bg_code_block)
            setPadding(AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 8), AgyStyle.dp(ctx, 10), AgyStyle.dp(ctx, 8))
            maxLines = 5
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = AgyStyle.dp(ctx, 8) }
        }
    }

    private fun marginEndParams(ctx: Context, dpVal: Int): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = AgyStyle.dp(ctx, dpVal) }
    }
}
