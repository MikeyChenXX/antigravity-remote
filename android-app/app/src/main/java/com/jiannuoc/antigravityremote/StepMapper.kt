package com.jiannuoc.antigravityremote

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object StepMapper {
    private const val MAX_TOOL_BODY = 240_000
    private const val MAX_NOTE_BODY = 40_000
    private const val MAX_LCS_LINES = 900

    private val ANSI_RE = Regex(
        """\u001B(?:\[[0-?]*[ -/]*[@-~]|\][^\u0007\u001B]*(?:\u0007|\u001B\\)|[@-Z\\-_])"""
    )

    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        .withZone(ZoneId.systemDefault())

    fun map(steps: Collection<LsStep>): List<TimelineItem> {
        return steps.sortedBy { it.index }.mapNotNull { mapStep(it) }
    }

    fun findLastUserStep(steps: Collection<LsStep>): Pair<Int, String>? {
        val lastUser = steps
            .filter { it.type.equals("CORTEX_STEP_TYPE_USER_INPUT", ignoreCase = true) }
            .maxByOrNull { it.index }
            ?: return null
        return lastUser.index to extractUserText(lastUser.raw)
    }

    /**
     * Live-verified protocol boundary: RevertToCascadeStep `stepIndex` is INCLUSIVE of kept steps
     * (`0..stepIndex` are kept; steps `> stepIndex` are deleted).
     * To undo USER_INPUT at index `k`, pass `k - 1`. When `k <= 0`, return null (cannot revert below 0).
     */
    fun computeRevertTargetIndex(userStepIndex: Int): Int? {
        return if (userStepIndex > 0) userStepIndex - 1 else null
    }

    fun stripAnsi(raw: String): String {
        if (raw.isEmpty()) return ""
        return ANSI_RE.replace(raw, "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
    }

    fun formatRelativeTime(isoTime: String, nowMs: Long = System.currentTimeMillis()): String {
        val trimmed = isoTime.trim()
        if (trimmed.isEmpty()) return ""
        val instant = runCatching { Instant.parse(trimmed) }.getOrNull() ?: return ""
        val diffSec = ((nowMs - instant.toEpochMilli()) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "刚刚"
            diffSec < 3600L -> "${diffSec / 60L}m"
            diffSec < 86400L -> "${diffSec / 3600L}h"
            diffSec < 86400L * 30L -> "${diffSec / 86400L}d"
            else -> "${diffSec / (86400L * 30L)}mo"
        }
    }

    fun extractPendingInteractions(
        trajectoryId: String,
        steps: Collection<LsStep>,
        explicitWaitingSteps: List<LsStep>
    ): List<PendingInteraction> {
        val byIndex = LinkedHashMap<Int, LsStep>()
        for (step in explicitWaitingSteps) {
            byIndex[step.index] = step
        }
        for (step in steps) {
            val isWaiting = step.status.equals("CORTEX_STEP_STATUS_WAITING", ignoreCase = true)
            val hasReq = step.raw.optJSONObject("requestedInteraction") != null
            if (isWaiting && hasReq) {
                byIndex[step.index] = step
            }
        }
        return byIndex.values
            .sortedBy { it.index }
            .mapNotNull { parsePendingInteraction(trajectoryId, it) }
    }

    private fun parsePendingInteraction(trajectoryId: String, step: LsStep): PendingInteraction? {
        val raw = step.raw
        val req = raw.optJSONObject("requestedInteraction") ?: return null
        val stepIdx = step.index

        req.optJSONObject("permission")?.let { perm ->
            val resource = perm.optJSONObject("resource")
            val action = resource?.optString("action", "").orEmpty().trim()
            val target = resource?.optString("target", "").orEmpty().trim()
            val desc = perm.optString("actionDescription", "").trim()
            val reason = perm.optString("reason", "").trim()
            val shell = perm.optString("shellName", "").trim()
            val pattern = perm.optString("suggestedPersistPattern", "").trim()
            val title = desc.ifBlank {
                when (action.lowercase(Locale.ROOT)) {
                    "command", "run_command" -> "请求执行终端命令"
                    "file", "write", "edit" -> "请求修改文件权限"
                    else -> "请求操作授权"
                }
            }
            val detail = buildString {
                if (target.isNotBlank()) append(target)
                if (reason.isNotBlank()) {
                    if (isNotEmpty()) append("\n")
                    append(reason)
                }
            }.ifBlank { "步骤 #$stepIdx 需要你的确认才能继续执行。" }
            return PendingInteraction.Permission(
                trajectoryId = trajectoryId,
                stepIndex = stepIdx,
                title = title,
                detail = detail,
                action = action,
                target = target,
                reason = reason,
                shellName = shell,
                suggestedPersistPattern = pattern
            )
        }

        req.optJSONObject("askQuestion")?.let { ask ->
            val qArr = ask.optJSONArray("questions") ?: JSONArray()
            val questions = buildList {
                for (i in 0 until qArr.length()) {
                    val qObj = qArr.optJSONObject(i) ?: continue
                    val qText = qObj.optString("question", "").trim()
                    if (qText.isEmpty()) continue
                    val multi = qObj.optBoolean("isMultiSelect", false)
                    val optArr = qObj.optJSONArray("options") ?: JSONArray()
                    val options = buildList {
                        for (j in 0 until optArr.length()) {
                            val opt = optArr.opt(j)
                            when (opt) {
                                is JSONObject -> {
                                    val id = opt.optString("id", "").trim().ifBlank { "opt_$j" }
                                    val label = opt.optString("text", "").trim()
                                        .ifBlank { opt.optString("label", "").trim() }
                                    if (label.isNotEmpty()) add(AskQuestionOption(id, label))
                                }
                                is String -> {
                                    if (opt.isNotBlank()) add(AskQuestionOption("opt_$j", opt.trim()))
                                }
                            }
                        }
                    }
                    add(AskQuestionItem(question = qText, isMultiSelect = multi, options = options))
                }
            }
            if (questions.isNotEmpty()) {
                return PendingInteraction.AskQuestion(
                    trajectoryId = trajectoryId,
                    stepIndex = stepIdx,
                    title = "智能体需要你确认",
                    detail = questions.first().question,
                    questions = questions
                )
            }
        }

        if (req.has("runCommand") && !req.isNull("runCommand")) {
            val runObj = raw.optJSONObject("runCommand") ?: raw.optJSONObject("generic")?.optJSONObject("args")
            val cmd = runObj?.optString("proposedCommandLine", "").orEmpty().trim()
                .ifBlank { runObj?.optString("commandLine", "").orEmpty().trim() }
                .ifBlank { runObj?.optString("CommandLine", "").orEmpty().trim() }
                .ifBlank { runObj?.optString("command", "").orEmpty().trim() }
            val cwd = runObj?.optString("cwd", "").orEmpty().trim()
            return PendingInteraction.RunCommand(
                trajectoryId = trajectoryId,
                stepIndex = stepIdx,
                title = "确认执行命令",
                detail = if (cwd.isNotBlank()) "$cmd\n工作目录: $cwd" else cmd,
                proposedCommandLine = cmd,
                cwd = cwd
            )
        }

        req.optJSONObject("filePermission")?.let { fp ->
            val absUri = fp.optString("absolutePathUri", "").trim()
            val isDir = fp.optBoolean("isDirectory", false)
            val displayPath = AgyApiClient.fileUriToPath(absUri).ifBlank { absUri }
            return PendingInteraction.FilePermission(
                trajectoryId = trajectoryId,
                stepIndex = stepIdx,
                title = if (isDir) "请求访问目录权限" else "请求访问文件权限",
                detail = displayPath,
                absolutePathUri = absUri,
                isDirectory = isDir
            )
        }

        if (req.has("approvalInteraction") && !req.isNull("approvalInteraction")) {
            val notifyMsg = raw.optJSONObject("notifyUser")?.optString("notificationContent", "").orEmpty().trim()
                .ifBlank { raw.optJSONObject("generic")?.optJSONObject("args")?.optString("Message", "").orEmpty().trim() }
                .ifBlank { "智能体已完成阶段性产物或计划，等待你批准后继续执行。" }
            return PendingInteraction.Approval(
                trajectoryId = trajectoryId,
                stepIndex = stepIdx,
                title = "等待审阅与批准",
                detail = notifyMsg
            )
        }

        if (req.has("mcp") && !req.isNull("mcp")) {
            val mcp = raw.optJSONObject("mcpTool")
            val server = mcp?.optString("serverName", "").orEmpty().trim().ifBlank { "MCP" }
            val tool = mcp?.optJSONObject("toolCall")?.optString("name", "").orEmpty().trim().ifBlank { "工具调用" }
            val args = mcp?.optJSONObject("toolCall")?.optString("argumentsJson", "").orEmpty().trim()
            return PendingInteraction.Mcp(
                trajectoryId = trajectoryId,
                stepIndex = stepIdx,
                title = "确认 MCP 调用 · $server/$tool",
                detail = args.take(400).ifBlank { "是否允许调用 MCP 工具 $server/$tool？" },
                serverName = server,
                toolName = tool
            )
        }

        req.optJSONObject("elicitation")?.let { el ->
            val server = el.optString("serverName", "").trim().ifBlank { "外部服务" }
            val mode = el.optString("mode", "").trim()
            val msg = el.optString("message", "").trim()
            val url = el.optString("url", "").trim()
            return PendingInteraction.Elicitation(
                trajectoryId = trajectoryId,
                stepIndex = stepIdx,
                title = "外部服务交互 · $server",
                detail = msg.ifBlank { url }.ifBlank { "需要完成外部验证或输入。" },
                serverName = server,
                mode = mode,
                url = url
            )
        }

        return null
    }

    fun computeUnifiedDiff(original: String, modified: String, maxLines: Int = 2000): String {
        if (original == modified) return ""
        val oldLines = if (original.isEmpty()) emptyList() else original.replace("\r\n", "\n").split('\n')
        val newLines = if (modified.isEmpty()) emptyList() else modified.replace("\r\n", "\n").split('\n')

        if (oldLines.size > MAX_LCS_LINES || newLines.size > MAX_LCS_LINES) {
            return buildSimpleFallbackDiff(oldLines, newLines, maxLines)
        }

        val m = oldLines.size
        val n = newLines.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        data class DiffOp(val tag: Char, val line: String, val oldNum: Int, val newNum: Int)
        val ops = mutableListOf<DiffOp>()
        var i = 0
        var j = 0
        while (i < m && j < n) {
            when {
                oldLines[i] == newLines[j] -> {
                    ops.add(DiffOp(' ', oldLines[i], i + 1, j + 1))
                    i++; j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    ops.add(DiffOp('-', oldLines[i], i + 1, j + 1))
                    i++
                }
                else -> {
                    ops.add(DiffOp('+', newLines[j], i + 1, j + 1))
                    j++
                }
            }
        }
        while (i < m) {
            ops.add(DiffOp('-', oldLines[i], i + 1, j + 1))
            i++
        }
        while (j < n) {
            ops.add(DiffOp('+', newLines[j], i + 1, j + 1))
            j++
        }

        // Emit hunks with 3 lines of context
        val context = 3
        val include = BooleanArray(ops.size)
        for (idx in ops.indices) {
            if (ops[idx].tag != ' ') {
                val from = (idx - context).coerceAtLeast(0)
                val to = (idx + context).coerceAtMost(ops.lastIndex)
                for (k in from..to) include[k] = true
            }
        }

        val out = StringBuilder()
        var emittedLines = 0
        var idx = 0
        while (idx < ops.size && emittedLines < maxLines) {
            if (!include[idx]) {
                idx++
                continue
            }
            val start = idx
            while (idx < ops.size && include[idx]) idx++
            val end = idx
            val slice = ops.subList(start, end)
            val oldStart = slice.first().oldNum
            val newStart = slice.first().newNum
            val oldCount = slice.count { it.tag != '+' }
            val newCount = slice.count { it.tag != '-' }
            if (out.isNotEmpty()) out.append('\n')
            out.append("@@ -").append(oldStart).append(',').append(oldCount)
                .append(" +").append(newStart).append(',').append(newCount).append(" @@")
            emittedLines++
            for (op in slice) {
                if (emittedLines >= maxLines) break
                out.append('\n').append(op.tag).append(op.line)
                emittedLines++
            }
        }
        if (emittedLines >= maxLines) {
            out.append("\n… Diff 过长，已截断前 $maxLines 行")
        }
        return out.toString()
    }

    private fun buildSimpleFallbackDiff(
        oldLines: List<String>,
        newLines: List<String>,
        maxLines: Int
    ): String {
        val out = StringBuilder()
        out.append("@@ -1,${oldLines.size} +1,${newLines.size} @@ (大文件快速对比)")
        var count = 1
        var commonPrefix = 0
        val minSize = minOf(oldLines.size, newLines.size)
        while (commonPrefix < minSize && oldLines[commonPrefix] == newLines[commonPrefix]) {
            commonPrefix++
        }
        var commonSuffix = 0
        while (
            commonSuffix < (minSize - commonPrefix) &&
            oldLines[oldLines.lastIndex - commonSuffix] == newLines[newLines.lastIndex - commonSuffix]
        ) {
            commonSuffix++
        }
        val oldEnd = oldLines.size - commonSuffix
        val newEnd = newLines.size - commonSuffix
        for (i in commonPrefix until oldEnd) {
            if (count++ >= maxLines) break
            out.append('\n').append('-').append(oldLines[i])
        }
        for (j in commonPrefix until newEnd) {
            if (count++ >= maxLines) break
            out.append('\n').append('+').append(newLines[j])
        }
        return out.toString()
    }

    // ================= STEP MAPPING =================

    private fun mapStep(step: LsStep): TimelineItem? {
        val raw = step.raw
        val time = shortTime(step.createdAt)
        return when (step.type.uppercase(Locale.ROOT)) {
            "CORTEX_STEP_TYPE_USER_INPUT" -> {
                val (text, attachments) = extractUserTextAndAttachments(raw)
                if (text.isBlank() && attachments.isEmpty()) null
                else TimelineItem.User(step.index, text, time, attachments)
            }

            "CORTEX_STEP_TYPE_PLANNER_RESPONSE" -> {
                val planner = raw.optJSONObject("plannerResponse")
                val text = planner?.optString("response").orEmpty()
                    .trim()
                    .ifBlank { planner?.optString("modifiedResponse").orEmpty().trim() }
                val thinking = planner?.optString("thinking").orEmpty().trim()
                if (text.isBlank() && thinking.isBlank()) {
                    null
                } else {
                    val durLabel = computeThinkingDuration(step, planner)
                    TimelineItem.Assistant(
                        stepIndex = step.index,
                        text = text,
                        thinking = thinking,
                        thinkingDurationLabel = durLabel,
                        time = time
                    )
                }
            }

            "CORTEX_STEP_TYPE_GENERIC" -> mapGeneric(step)
            "CORTEX_STEP_TYPE_RUN_COMMAND" -> mapCommand(step, raw.optJSONObject("runCommand"))
            "CORTEX_STEP_TYPE_VIEW_FILE" -> mapFile(step, raw.optJSONObject("viewFile"))
            "CORTEX_STEP_TYPE_MCP_TOOL" -> mapMcp(step)
            "CORTEX_STEP_TYPE_CODE_ACTION" -> mapCodeAction(step)
            "CORTEX_STEP_TYPE_NOTIFY_USER" -> mapNotifyUser(step)
            "CORTEX_STEP_TYPE_SYSTEM_MESSAGE" -> mapSystemMessage(step)
            "CORTEX_STEP_TYPE_CHECKPOINT",
            "CORTEX_STEP_TYPE_EPHEMERAL_MESSAGE" -> null
            else -> TimelineItem.Note(
                step.index,
                "${step.type.removePrefix("CORTEX_STEP_TYPE_").ifBlank { "STEP" }} · ${statusLabel(step.status)}"
            )
        }
    }

    private fun computeThinkingDuration(step: LsStep, planner: JSONObject?): String {
        val explicitSec = planner?.optDouble("thinkingDurationSeconds", -1.0) ?: -1.0
        if (explicitSec > 0.0) {
            return "已思考 ${formatSeconds(explicitSec)}"
        }
        if (step.createdAt.isNotBlank() && step.completedAt.isNotBlank()) {
            val sec = runCatching {
                Duration.between(Instant.parse(step.createdAt), Instant.parse(step.completedAt)).toMillis() / 1000.0
            }.getOrDefault(-1.0)
            if (sec >= 0.5 && sec < 3600.0) {
                return "已思考 ${formatSeconds(sec)}"
            }
        }
        return "思考过程"
    }

    private fun formatSeconds(sec: Double): String {
        return if (sec < 60.0) "${sec.toInt().coerceAtLeast(1)}s"
        else "${(sec / 60).toInt()}m ${(sec % 60).toInt()}s"
    }

    private fun mapCodeAction(step: LsStep): TimelineItem {
        val action = step.raw.optJSONObject("codeAction")
        if (action == null) {
            return TimelineItem.Note(step.index, "文件修改")
        }
        val path = extractActionPath(action.optJSONObject("actionSpec"))
        val diff = extractUnifiedDiff(action)
        val body = diff.ifBlank { compactJson(action) }
        val shortName = path.substringAfterLast('\\').substringAfterLast('/').ifBlank { path }
        return TimelineItem.Tool(
            stepIndex = step.index,
            kind = "diff",
            title = "修改文件",
            subtitle = shortName.ifBlank { statusLabel(step.status) },
            body = clipped(body, MAX_TOOL_BODY),
            status = statusLabel(step.status),
            isDiff = diff.isNotBlank()
        )
    }

    private fun mapNotifyUser(step: LsStep): TimelineItem? {
        val notify = step.raw.optJSONObject("notifyUser") ?: return null
        val msg = notify.optString("notificationContent", "").trim()
            .ifBlank { notify.optString("message", "").trim() }
        val paths = notify.optJSONArray("pathsToReview")
        val firstPath = paths?.optString(0, "").orEmpty().trim()
        val artifactUri = if (firstPath.isNotBlank()) AgyApiClient.pathToFileUri(firstPath) else ""
        if (msg.isBlank() && firstPath.isBlank()) return null
        return TimelineItem.Tool(
            stepIndex = step.index,
            kind = "artifact",
            title = "产物通知",
            subtitle = firstPath.substringAfterLast('\\').substringAfterLast('/').ifBlank { statusLabel(step.status) },
            body = clipped(msg.ifBlank { firstPath }, MAX_NOTE_BODY),
            status = statusLabel(step.status),
            artifactUri = artifactUri
        )
    }

    private fun mapGeneric(step: LsStep): TimelineItem {
        val raw = step.raw
        val generic = raw.optJSONObject("generic")
            ?: return unknownStep(step)
        val toolCall = raw.optJSONObject("metadata")?.optJSONObject("toolCall")
        val args = generic.optJSONObject("args")
            ?: parseObject(toolCall?.optString("argumentsJson").orEmpty())
        val result = generic.optJSONObject("result")
        val name = toolCall?.optString("name").orEmpty().trim()
        if (name == "run_command" || args?.has("CommandLine") == true || args?.has("commandLine") == true) {
            return mapCommand(step, args, result)
        }
        if (name == "edit_file" || name == "write_file" || name == "replace_file_content" || name == "multi_replace_file_content") {
            val targetPath = args?.optString("Path", "").orEmpty().trim()
                .ifBlank { args?.optString("TargetFile", "").orEmpty().trim() }
            val shortName = targetPath.substringAfterLast('\\').substringAfterLast('/').ifBlank { targetPath }
            val diffBody = result?.optJSONObject("payload")?.optString("diff").orEmpty()
            val body = diffBody.ifBlank { extractResultText(result, raw) }.ifBlank { args?.toString(2).orEmpty() }
            return TimelineItem.Tool(
                stepIndex = step.index,
                kind = "diff",
                title = "修改文件",
                subtitle = shortName.ifBlank { statusLabel(step.status) },
                body = clipped(body, MAX_TOOL_BODY),
                status = statusLabel(step.status),
                isDiff = diffBody.isNotBlank()
            )
        }
        if (name == "read_file" || name == "view_file") {
            val targetPath = args?.optString("Path", "").orEmpty().trim()
                .ifBlank { args?.optString("AbsolutePath", "").orEmpty().trim() }
            val shortName = targetPath.substringAfterLast('\\').substringAfterLast('/').ifBlank { targetPath }
            val content = extractResultText(result, raw)
            return TimelineItem.Tool(
                stepIndex = step.index,
                kind = "file",
                title = "读取文件",
                subtitle = shortName.ifBlank { statusLabel(step.status) },
                body = clipped(content.ifBlank { targetPath }, MAX_TOOL_BODY),
                status = statusLabel(step.status)
            )
        }
        return mapGenericTool(step, name, args, result, raw)
    }

    private fun mapCommand(step: LsStep, run: JSONObject?): TimelineItem {
        val raw = step.raw
        val generic = raw.optJSONObject("generic")
        val args = run ?: generic?.optJSONObject("args")
        val result = generic?.optJSONObject("result") ?: run
        return mapCommand(step, args, result)
    }

    private fun mapCommand(
        step: LsStep,
        args: JSONObject?,
        result: JSONObject?
    ): TimelineItem {
        val raw = step.raw
        val terminal = firstTerminalBlock(result)
        val payload = result?.optJSONObject("payload")
        val command = args?.optString("CommandLine").orEmpty().trim()
            .ifBlank { args?.optString("commandLine").orEmpty().trim() }
            .ifBlank { args?.optString("proposedCommandLine").orEmpty().trim() }
            .ifBlank { args?.optString("command").orEmpty().trim() }
            .ifBlank { terminal?.optString("command").orEmpty().trim() }
            .ifBlank { payload?.optString("commandLine").orEmpty().trim() }
            .ifBlank { payload?.optString("proposedCommandLine").orEmpty().trim() }
        val output = stripAnsi(
            terminal?.optString("output").orEmpty()
                .ifBlank { combinedOutputText(result) }
                .ifBlank { result?.optString("result").orEmpty() }
                .ifBlank { result?.optString("output").orEmpty() }
                .ifBlank { payloadText(payload) }
                .ifBlank { raw.optJSONObject("taskDetails")?.optString("progress").orEmpty() }
        )
        val cwd = args?.optString("cwd").orEmpty().trim()
            .ifBlank { terminal?.optString("cwd").orEmpty().trim() }
            .ifBlank { payload?.optString("cwd").orEmpty().trim() }
        val exitCode = intOrNull(terminal, "exitCode")
            ?: intOrNull(payload, "exitCode")
            ?: intOrNull(args, "exitCode")
        val summary = args?.optString("toolSummary").orEmpty().trim()
            .ifBlank { firstTitlePart(result) }
            .ifBlank { command.lineSequence().firstOrNull().orEmpty().take(48) }
        val subtitle = buildList {
            if (summary.isNotBlank()) add(summary)
            if (exitCode != null) add("exit $exitCode")
        }.joinToString(" · ")
        val body = buildString {
            append("$ ").append(command.ifBlank { "(无命令)" })
            if (cwd.isNotBlank()) append("\n\n工作目录: ").append(cwd)
            if (output.isNotBlank()) append("\n\n").append(output)
        }
        return TimelineItem.Tool(
            stepIndex = step.index,
            kind = "command",
            title = "终端命令",
            subtitle = subtitle.ifBlank { statusLabel(step.status) },
            body = clipped(body, MAX_TOOL_BODY),
            status = statusLabel(step.status)
        )
    }

    private fun mapFile(step: LsStep, view: JSONObject?): TimelineItem {
        if (view == null) return unknownStep(step)
        val path = AgyApiClient.fileUriToPath(
            view.optString("absolutePathUri").orEmpty()
                .ifBlank { view.optString("path").orEmpty() }
        ).ifBlank { "(未知路径)" }
        val shortName = path.substringAfterLast('\\').substringAfterLast('/').ifBlank { path }
        val content = view.optString("content").orEmpty()
        val meta = if (view.has("numLines")) "${view.optInt("numLines")} 行" else ""
        return TimelineItem.Tool(
            stepIndex = step.index,
            kind = "file",
            title = "读取文件",
            subtitle = if (meta.isBlank()) shortName else "$shortName · $meta",
            body = clipped(content.ifBlank { path }, MAX_TOOL_BODY),
            status = statusLabel(step.status)
        )
    }

    private fun mapMcp(step: LsStep): TimelineItem {
        val mcp = step.raw.optJSONObject("mcpTool") ?: return unknownStep(step)
        val server = mcp.optString("serverName").orEmpty().trim()
        val call = mcp.optJSONObject("toolCall")
        val name = call?.optString("name").orEmpty().trim()
        val args = call?.optString("argumentsJson").orEmpty().trim()
        val result = mcp.optString("resultString").orEmpty().trim()
            .ifBlank { mcp.opt("result")?.toString().orEmpty() }
        val body = buildString {
            append("参数:\n").append(args.ifBlank { "{}" })
            append("\n\n结果:\n").append(result.ifBlank { "(无返回)" })
        }
        return TimelineItem.Tool(
            stepIndex = step.index,
            kind = "mcp",
            title = "MCP",
            subtitle = "${server.ifBlank { "server" }}/${name.ifBlank { "tool" }}",
            body = clipped(body, MAX_TOOL_BODY),
            status = statusLabel(step.status)
        )
    }

    private fun mapGenericTool(
        step: LsStep,
        name: String,
        args: JSONObject?,
        result: JSONObject?,
        raw: JSONObject
    ): TimelineItem {
        val title = toolTitle(name)
        val summary = args?.optString("toolSummary").orEmpty().trim()
            .ifBlank { firstTitlePart(result) }
            .ifBlank { args?.optString("query").orEmpty().trim() }
            .ifBlank { args?.optString("reason").orEmpty().trim() }
        val argsText = args?.let { clipped(it.toString(), MAX_TOOL_BODY) }.orEmpty()
        val resultText = stripAnsi(extractResultText(result, raw))
        val body = buildString {
            if (argsText.isNotBlank()) append("参数:\n").append(argsText)
            if (resultText.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append("结果:\n").append(resultText)
            }
            if (isEmpty()) append(compactJson(raw))
        }
        return TimelineItem.Tool(
            stepIndex = step.index,
            kind = name.ifBlank { "tool" },
            title = title,
            subtitle = summary.ifBlank { statusLabel(step.status) },
            body = clipped(body, MAX_TOOL_BODY),
            status = statusLabel(step.status)
        )
    }

    private fun mapSystemMessage(step: LsStep): TimelineItem? {
        val system = step.raw.optJSONObject("systemMessage") ?: return null
        val renderInfo = system.optJSONObject("renderInfo")
        if (renderInfo?.optBoolean("hidden", false) == true) return null
        val terminal = firstTerminalBlock(renderInfo) ?: firstTerminalBlock(system)
        val text = system.optString("message").orEmpty().trim()
            .ifBlank { system.optString("text").orEmpty().trim() }
        val title = renderInfo?.optString("title").orEmpty().trim().ifBlank { "系统事件" }
        val output = stripAnsi(
            terminal?.optString("output").orEmpty().ifBlank { combinedOutputText(terminal) }
        )
        val body = buildString {
            if (output.isNotBlank()) append(output)
            if (text.isNotBlank() && !text.contains(output)) {
                if (isNotEmpty()) append("\n\n")
                append(text)
            }
        }.trim()
        if (body.isBlank()) return null
        return TimelineItem.Tool(
            stepIndex = step.index,
            kind = "system",
            title = title,
            subtitle = statusLabel(step.status),
            body = clipped(body, MAX_NOTE_BODY),
            status = statusLabel(step.status)
        )
    }

    private fun unknownStep(step: LsStep): TimelineItem {
        return TimelineItem.Tool(
            stepIndex = step.index,
            kind = "step",
            title = "执行步骤",
            subtitle = step.type.removePrefix("CORTEX_STEP_TYPE_").lowercase(),
            body = clipped(compactJson(step.raw), MAX_NOTE_BODY),
            status = statusLabel(step.status)
        )
    }

    private fun extractResultText(result: JSONObject?, raw: JSONObject): String {
        if (result == null) return ""
        val direct = result.optString("result").orEmpty().trim()
            .ifBlank { result.optString("resultString").orEmpty().trim() }
        if (direct.isNotBlank()) return direct
        val payload = result.optJSONObject("payload")
        val payloadText = payload?.optString("output").orEmpty().trim()
            .ifBlank { payload?.optString("result").orEmpty().trim() }
            .ifBlank { payload?.optString("content").orEmpty().trim() }
            .ifBlank { payload?.optString("text").orEmpty().trim() }
            .ifBlank { payload?.optString("diff").orEmpty().trim() }
        if (payloadText.isNotBlank()) return payloadText
        val progress = raw.optJSONObject("taskDetails")?.optString("progress").orEmpty().trim()
        if (progress.isNotBlank()) return progress
        val uri = result.optString("fullOutputUri").orEmpty().trim()
        return if (uri.isBlank()) "" else "完整输出: $uri"
    }

    private fun firstTerminalBlock(source: JSONObject?): JSONObject? {
        if (source == null) return null
        val blocks = source.optJSONObject("stepRenderInfo")?.optJSONArray("contentBlocks")
            ?: source.optJSONArray("contentBlocks")
            ?: return null
        for (i in 0 until blocks.length()) {
            val terminal = blocks.optJSONObject(i)?.optJSONObject("terminal")
            if (terminal != null) return terminal
        }
        return null
    }

    private fun combinedOutputText(source: JSONObject?): String {
        if (source == null) return ""
        val direct = source.optString("full").orEmpty().trim()
            .ifBlank { source.optString("output").orEmpty().trim() }
            .ifBlank { source.optString("text").orEmpty().trim() }
        if (direct.isNotBlank()) return direct
        return when (val combined = source.opt("combinedOutput")) {
            is String -> combined.trim()
            is JSONObject -> combined.optString("full").orEmpty()
                .ifBlank { combined.optString("output").orEmpty() }
                .ifBlank { combined.optString("text").orEmpty() }
                .ifBlank { combined.optString("content").orEmpty() }
            is JSONArray -> buildList {
                for (i in 0 until combined.length()) {
                    val v = combined.opt(i)
                    val p = when (v) {
                        is String -> v.trim()
                        is JSONObject -> combinedOutputText(v)
                        else -> ""
                    }
                    if (p.isNotBlank()) add(p)
                }
            }.joinToString("\n")
            else -> ""
        }
    }

    private fun payloadText(payload: JSONObject?): String {
        if (payload == null) return ""
        return payload.optString("output").orEmpty().trim()
            .ifBlank { payload.optString("result").orEmpty().trim() }
            .ifBlank { payload.optString("content").orEmpty().trim() }
            .ifBlank { payload.optString("text").orEmpty().trim() }
            .ifBlank { combinedOutputText(payload) }
    }

    private fun firstTitlePart(result: JSONObject?): String {
        val parts = result?.optJSONObject("stepRenderInfo")?.optJSONArray("titleParts") ?: return ""
        for (i in 0 until parts.length()) {
            val text = parts.optJSONObject(i)?.optString("text").orEmpty().trim()
            if (text.isNotBlank()) return text
        }
        return ""
    }

    private fun parseObject(raw: String): JSONObject? {
        if (raw.isBlank()) return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private fun intOrNull(obj: JSONObject?, key: String): Int? {
        if (obj == null || !obj.has(key)) return null
        return runCatching { obj.getInt(key) }.getOrNull()
    }

    private fun toolTitle(name: String): String {
        return when (name) {
            "run_command" -> "终端命令"
            "view_file", "read_file" -> "读取文件"
            "write_to_file", "write_file", "replace_file_content", "multi_replace_file_content", "edit_file" -> "修改文件"
            "search_web", "search" -> "网页搜索"
            "grep_search", "find_by_name" -> "检索代码"
            "enter_plan_mode" -> "进入计划模式"
            "exit_plan_mode" -> "结束计划模式"
            "invoke_subagent" -> "调用子智能体"
            else -> if (name.isBlank()) "工具调用" else name
        }
    }

    private fun clipped(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        return text.take(maxChars) + "\n… 已省略 ${text.length - maxChars} 字符"
    }

    private fun extractUserText(raw: JSONObject): String = extractUserTextAndAttachments(raw).first

    private fun extractUserTextAndAttachments(raw: JSONObject): Pair<String, List<String>> {
        val userInput = raw.optJSONObject("userInput")
        val items = userInput?.optJSONArray("items")
        val parts = mutableListOf<String>()
        val attachments = mutableListOf<String>()
        if (items != null) {
            for (i in 0 until items.length()) {
                val item = items.opt(i)
                when (item) {
                    is String -> if (item.isNotBlank()) parts.add(item.trim())
                    is JSONObject -> {
                        val txt = item.optString("text").orEmpty()
                            .ifBlank { item.optJSONObject("item")?.optString("text").orEmpty() }
                        if (txt.isNotBlank()) {
                            parts.add(txt.trim())
                        } else {
                            val fileObj = item.optJSONObject("file")
                                ?: item.optJSONObject("item")?.optJSONObject("file")
                            val uri = fileObj?.optString("absoluteUri").orEmpty()
                            if (uri.isNotBlank()) {
                                val p = AgyApiClient.fileUriToPath(uri)
                                attachments.add("@" + p.substringAfterLast('\\').substringAfterLast('/'))
                            }
                        }
                    }
                }
            }
        }
        val mediaArr = userInput?.optJSONArray("media") ?: raw.optJSONArray("media")
        if (mediaArr != null && mediaArr.length() > 0) {
            attachments.add("图片 ×${mediaArr.length()}")
        }
        val text = parts.joinToString("\n")
            .ifBlank { userInput?.optString("userResponse").orEmpty().trim() }
            .ifBlank { raw.optString("text").orEmpty().trim() }
        return text to attachments
    }

    private fun extractActionPath(spec: JSONObject?): String {
        if (spec == null) return ""
        val keys = listOf("createFile", "editFile", "writeFile", "deleteFile", "renameFile", "moveFile")
        for (key in keys) {
            val action = spec.optJSONObject(key) ?: continue
            val pathObj = action.optJSONObject("path")
            val raw = pathObj?.optString("absoluteUri").orEmpty()
                .ifBlank { pathObj?.optString("uri").orEmpty() }
                .ifBlank { action.optString("path").orEmpty() }
                .ifBlank { action.optString("targetFile").orEmpty() }
                .ifBlank { action.optString("toPath").orEmpty() }
                .ifBlank { action.optString("fromPath").orEmpty() }
            if (raw.isNotBlank()) return AgyApiClient.fileUriToPath(raw)
        }
        return ""
    }

    private fun extractUnifiedDiff(action: JSONObject): String {
        val result = action.optJSONObject("actionResult") ?: return ""
        val edit = result.optJSONObject("edit") ?: return ""
        val diff = edit.optJSONObject("diff") ?: return ""
        return when (val unified = diff.opt("unifiedDiff")) {
            is String -> unified
            is JSONObject -> renderDiffLines(unified.optJSONArray("lines"))
            else -> ""
        }
    }

    private fun renderDiffLines(lines: JSONArray?): String {
        if (lines == null || lines.length() == 0) return ""
        val builder = StringBuilder()
        for (i in 0 until lines.length()) {
            val line = lines.opt(i)
            val text: String
            val type: String
            if (line is String) {
                text = line; type = ""
            } else if (line is JSONObject) {
                text = line.optString("text").orEmpty()
                type = line.optString("type").orEmpty()
            } else {
                continue
            }
            val prefix = when {
                type.contains("INSERT") -> "+"
                type.contains("DELETE") -> "-"
                type.contains("CONTEXT") -> " "
                type.contains("NO_NEWLINE") -> "\\ "
                else -> ""
            }
            if (builder.isNotEmpty()) builder.append('\n')
            if (prefix.isNotEmpty() && !text.startsWith(prefix)) builder.append(prefix)
            builder.append(text)
        }
        return builder.toString()
    }

    private fun compactJson(obj: JSONObject, maxChars: Int = 4000): String {
        val text = obj.toString()
        return if (text.length > maxChars) text.take(maxChars) + "\n… 已省略 ${text.length - maxChars} 字符" else text
    }

    private fun statusLabel(status: String): String {
        return when {
            status.endsWith("DONE") -> "完成"
            status.endsWith("RUNNING") -> "运行中"
            status.endsWith("PENDING") -> "排队中"
            status.endsWith("WAITING") -> "等待确认"
            status.endsWith("ERROR") || status.endsWith("FAILED") -> "失败"
            status.endsWith("CANCELED") || status.endsWith("CANCELLED") -> "已取消"
            else -> status.removePrefix("CORTEX_STEP_STATUS_").lowercase().ifBlank { "" }
        }
    }

    private fun shortTime(raw: String): String {
        if (raw.isBlank()) return ""
        return runCatching { timeFormatter.format(Instant.parse(raw)) }.getOrDefault("")
    }
}
