package com.jiannuoc.antigravityremote

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

sealed class TimelineItem {
    abstract val id: String
    abstract val stepIndex: Int

    data class User(
        override val stepIndex: Int,
        val text: String,
        val time: String
    ) : TimelineItem() {
        override val id: String = "user:$stepIndex"
    }

    data class Assistant(
        override val stepIndex: Int,
        val text: String,
        val thinking: String,
        val time: String
    ) : TimelineItem() {
        override val id: String = "assistant:$stepIndex"
    }

    data class Tool(
        override val stepIndex: Int,
        val kind: String,
        val title: String,
        val subtitle: String,
        val body: String,
        val status: String
    ) : TimelineItem() {
        override val id: String = "tool:$stepIndex:$kind"
    }

    data class Note(
        override val stepIndex: Int,
        val text: String
    ) : TimelineItem() {
        override val id: String = "note:$stepIndex"
    }
}

object StepMapper {
    private const val MAX_TOOL_BODY = 300_000
    private const val MAX_NOTE_BODY = 40_000

    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        .withZone(ZoneId.systemDefault())

    fun map(steps: Collection<LsStep>): List<TimelineItem> {
        return steps.sortedBy { it.index }.mapNotNull { mapStep(it) }
    }

    private fun mapStep(step: LsStep): TimelineItem? {
        val raw = step.raw
        val time = shortTime(step.createdAt)
        return when (step.type.uppercase(Locale.ROOT)) {
            "CORTEX_STEP_TYPE_USER_INPUT" -> {
                val text = extractUserText(raw)
                if (text.isBlank()) null else TimelineItem.User(step.index, text, time)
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
                    TimelineItem.Assistant(step.index, text, thinking, time)
                }
            }

            "CORTEX_STEP_TYPE_GENERIC" -> mapGeneric(step)

            "CORTEX_STEP_TYPE_RUN_COMMAND" -> mapCommand(step, raw.optJSONObject("runCommand"))

            "CORTEX_STEP_TYPE_VIEW_FILE" -> mapFile(step, raw.optJSONObject("viewFile"))

            "CORTEX_STEP_TYPE_MCP_TOOL" -> mapMcp(step)

            "CORTEX_STEP_TYPE_CODE_ACTION" -> {
                val action = raw.optJSONObject("codeAction")
                if (action == null) {
                    TimelineItem.Note(step.index, "文件修改\n${compactJson(raw)}")
                } else {
                    val path = extractActionPath(action.optJSONObject("actionSpec"))
                    val diff = extractUnifiedDiff(action)
                    val body = diff.ifBlank { compactJson(action) }
                    TimelineItem.Tool(
                        step.index,
                        "diff",
                        "文件修改",
                        path.ifBlank { statusLabel(step.status) },
                        clipped(body, MAX_TOOL_BODY),
                        statusLabel(step.status)
                    )
                }
            }

            "CORTEX_STEP_TYPE_SYSTEM_MESSAGE" -> {
                mapSystemMessage(step)
            }

            else -> TimelineItem.Note(
                step.index,
                "${step.type.ifBlank { "UNKNOWN_STEP" }}\n${compactJson(raw)}"
            )
        }
    }

    private fun mapGeneric(step: LsStep): TimelineItem {
        val raw = step.raw
        val generic = raw.optJSONObject("generic")
            ?: return TimelineItem.Tool(
                step.index,
                "step",
                "未识别步骤",
                step.type,
                clipped(compactJson(raw), MAX_NOTE_BODY),
                statusLabel(step.status)
            )
        val toolCall = raw.optJSONObject("metadata")?.optJSONObject("toolCall")
        val args = generic.optJSONObject("args")
            ?: parseObject(toolCall?.optString("argumentsJson").orEmpty())
        val result = generic.optJSONObject("result")
        val name = toolCall?.optString("name").orEmpty().trim()
        if (name == "run_command" || args?.has("CommandLine") == true || args?.has("commandLine") == true) {
            return mapCommand(step, args, result)
        }
        if (name.contains("mcp", ignoreCase = true)) {
            return mapGenericTool(step, name, args, result, raw)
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
        val terminal = firstTerminal(result)
        val payload = result?.optJSONObject("payload")
        val command = args?.optString("CommandLine").orEmpty().trim()
            .ifBlank { args?.optString("commandLine").orEmpty().trim() }
            .ifBlank { args?.optString("proposedCommandLine").orEmpty().trim() }
            .ifBlank { args?.optString("command").orEmpty().trim() }
            .ifBlank { terminal?.optString("command").orEmpty().trim() }
            .ifBlank { payload?.optString("commandLine").orEmpty().trim() }
            .ifBlank { payload?.optString("proposedCommandLine").orEmpty().trim() }
        val output = terminal?.optString("output").orEmpty()
            .ifBlank { combinedOutputText(result) }
            .ifBlank { result?.optString("result").orEmpty() }
            .ifBlank { result?.optString("output").orEmpty() }
            .ifBlank { payloadText(payload) }
            .ifBlank { raw.optJSONObject("taskDetails")?.optString("progress").orEmpty() }
        val shell = args?.optString("shellName").orEmpty().trim()
            .ifBlank { payload?.optString("shellName").orEmpty().trim() }
        val cwd = args?.optString("cwd").orEmpty().trim()
            .ifBlank { terminal?.optString("cwd").orEmpty().trim() }
            .ifBlank { payload?.optString("cwd").orEmpty().trim() }
        val exitCode = intOrNull(terminal, "exitCode")
            ?: intOrNull(payload, "exitCode")
            ?: intOrNull(args, "exitCode")
        val fullOutputUri = result?.optString("fullOutputUri").orEmpty().trim()
            .ifBlank { terminal?.optString("fullOutputUri").orEmpty().trim() }
            .ifBlank { payload?.optString("fullOutputUri").orEmpty().trim() }
        val summary = args?.optString("toolSummary").orEmpty().trim()
            .ifBlank { firstTitlePart(result) }
        val subtitle = buildList {
            if (shell.isNotBlank()) add(shell)
            if (exitCode != null) add("exit $exitCode")
            if (summary.isNotBlank()) add(summary)
        }.joinToString(" · ")
        val body = buildString {
            append("$ ").append(command.ifBlank { "(无命令)" })
            if (cwd.isNotBlank()) append("\n\n工作目录: ").append(cwd)
            if (output.isNotBlank()) append("\n\n").append(output)
            if (fullOutputUri.isNotBlank()) append("\n\n完整输出: ").append(fullOutputUri)
        }
        return TimelineItem.Tool(
            step.index,
            "command",
            "终端命令",
            subtitle.ifBlank { statusLabel(step.status) },
            clipped(body, MAX_TOOL_BODY),
            statusLabel(step.status)
        )
    }

    private fun mapFile(step: LsStep, view: JSONObject?): TimelineItem {
        if (view == null) {
            return unknownStep(step)
        }
        val path = AgyApiClient.fileUriToPath(
            view.optString("absolutePathUri").orEmpty()
                .ifBlank { view.optString("path").orEmpty() }
        ).ifBlank { "(未知路径)" }
        val content = view.optString("content").orEmpty()
        val meta = buildString {
            if (view.has("numLines")) append(view.optInt("numLines")).append(" 行")
            if (view.has("numBytes")) {
                if (isNotEmpty()) append(" · ")
                append(view.optLong("numBytes")).append(" bytes")
            }
        }
        return TimelineItem.Tool(
            step.index,
            "file",
            "读取文件",
            path + if (meta.isBlank()) "" else " · $meta",
            clipped(content.ifBlank { "(空文件或二进制内容)" }, MAX_TOOL_BODY),
            statusLabel(step.status)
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
            step.index,
            "mcp",
            "MCP · ${server.ifBlank { "server" }}/${name.ifBlank { "tool" }}",
            statusLabel(step.status),
            clipped(body, MAX_TOOL_BODY),
            statusLabel(step.status)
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
            .ifBlank { args?.optString("reason").orEmpty().trim() }
        val argsText = args?.let { clipped(it.toString(), MAX_TOOL_BODY) }.orEmpty()
        val resultText = extractResultText(result, raw)
        val body = buildString {
            if (argsText.isNotBlank()) append("参数:\n").append(argsText)
            if (resultText.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append("结果:\n").append(resultText)
            }
            if (isEmpty()) append(compactJson(raw))
        }
        return TimelineItem.Tool(
            step.index,
            name.ifBlank { "tool" },
            title,
            summary.ifBlank { statusLabel(step.status) },
            clipped(body, MAX_TOOL_BODY),
            statusLabel(step.status)
        )
    }

    private fun mapSystemMessage(step: LsStep): TimelineItem? {
        val system = step.raw.optJSONObject("systemMessage") ?: return null
        val renderInfo = system.optJSONObject("renderInfo")
        if (renderInfo?.optBoolean("hidden", false) == true) return null
        val terminal = firstTerminalBlock(renderInfo)
            ?: firstTerminalBlock(system)
        val text = system.optString("message").orEmpty().trim()
            .ifBlank { system.optString("text").orEmpty().trim() }
        val title = renderInfo?.optString("title").orEmpty().trim()
            .ifBlank { "系统消息" }
        val command = terminal?.optString("command").orEmpty().trim()
            .ifBlank { terminal?.optString("commandLine").orEmpty().trim() }
        val cwd = terminal?.optString("cwd").orEmpty().trim()
        val output = terminal?.optString("output").orEmpty()
            .ifBlank { combinedOutputText(terminal) }
        val fullOutputUri = terminal?.optString("fullOutputUri").orEmpty().trim()
            .ifBlank { renderInfo?.optString("fullOutputUri").orEmpty().trim() }
        val exitCode = intOrNull(terminal, "exitCode")
        val body = buildString {
            if (command.isNotBlank()) append("$ ").append(command)
            if (cwd.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append("工作目录: ").append(cwd)
            }
            if (output.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append(output)
            }
            if (fullOutputUri.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append("完整输出: ").append(fullOutputUri)
            }
            if (text.isNotBlank() && !text.contains(output)) {
                if (isNotEmpty()) append("\n\n")
                append(text)
            }
        }.trim()
        if (body.isBlank()) return null
        val subtitle = buildList {
            system.optString("eventType").orEmpty().trim()
                .takeIf { it.isNotBlank() }?.let(::add)
            if (exitCode != null) add("exit $exitCode")
        }.joinToString(" · ")
        return TimelineItem.Tool(
            step.index,
            "system",
            title,
            subtitle.ifBlank { statusLabel(step.status) },
            clipped(body, MAX_NOTE_BODY),
            statusLabel(step.status)
        )
    }

    private fun unknownStep(step: LsStep): TimelineItem {
        return TimelineItem.Tool(
            step.index,
            "step",
            "未识别步骤",
            step.type,
            clipped(compactJson(step.raw), MAX_NOTE_BODY),
            statusLabel(step.status)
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

    private fun firstTerminal(result: JSONObject?): JSONObject? {
        return firstTerminalBlock(result)
    }

    private fun firstTerminalBlock(source: JSONObject?): JSONObject? {
        if (source == null) return null
        val blocks = source.optJSONObject("stepRenderInfo")?.optJSONArray("contentBlocks")
            ?: source.optJSONArray("contentBlocks")
            ?: return null
        return firstTerminalBlock(blocks)
    }

    private fun firstTerminalBlock(blocks: JSONArray?): JSONObject? {
        if (blocks == null) return null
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

            is JSONArray -> combined.joinText()
            else -> ""
        }
    }

    private fun JSONArray.joinText(): String {
        val parts = mutableListOf<String>()
        for (i in 0 until length()) {
            val part = when (val value = opt(i)) {
                is String -> value.trim()
                is JSONObject -> combinedOutputText(value)
                else -> ""
            }
            if (part.isNotBlank()) parts.add(part)
        }
        return parts.joinToString("\n")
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
        val parts = result?.optJSONObject("stepRenderInfo")?.optJSONArray("titleParts")
            ?: return ""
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
            "write_to_file", "replace_file_content", "multi_replace_file_content", "edit_file" -> "文件修改"
            "search_web", "search" -> "网页搜索"
            "enter_plan_mode" -> "进入计划模式"
            "exit_plan_mode" -> "结束计划模式"
            else -> if (name.isBlank()) "工具调用" else "工具 · $name"
        }
    }

    private fun clipped(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        return text.take(maxChars) +
            "\n… 已省略 ${text.length - maxChars} 字符；复制内容也仅保留当前部分。"
    }

    private fun extractUserText(raw: JSONObject): String {
        val userInput = raw.optJSONObject("userInput")
        val items = userInput?.optJSONArray("items")
        val parts = mutableListOf<String>()
        if (items != null) {
            for (i in 0 until items.length()) {
                val item = items.opt(i)
                val text = when (item) {
                    is String -> item
                    is JSONObject -> {
                        item.optString("text").orEmpty()
                            .ifBlank { item.optJSONObject("item")?.optString("text").orEmpty() }
                            .ifBlank {
                                val file = item.optJSONObject("file")
                                val uri = file?.optString("absoluteUri").orEmpty()
                                if (uri.isBlank()) "" else "@" + AgyApiClient.fileUriToPath(uri)
                            }
                    }

                    else -> ""
                }
                if (text.isNotBlank()) parts.add(text.trim())
            }
        }
        return parts.joinToString("\n")
            .ifBlank { userInput?.optString("userResponse").orEmpty().trim() }
            .ifBlank { raw.optString("text").orEmpty().trim() }
    }

    private fun extractActionPath(spec: JSONObject?): String {
        if (spec == null) return ""
        val keys = listOf(
            "createFile",
            "editFile",
            "writeFile",
            "deleteFile",
            "renameFile",
            "moveFile"
        )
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
                text = line
                type = ""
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
            if (prefix.isNotEmpty() && !text.startsWith(prefix)) {
                builder.append(prefix)
            }
            builder.append(text)
        }
        return builder.toString()
    }

    private fun compactJson(obj: JSONObject, maxChars: Int = 4000): String {
        val text = obj.toString()
        return if (text.length > maxChars) {
            text.take(maxChars) + "\n… 已省略 ${text.length - maxChars} 字符"
        } else {
            text
        }
    }

    private fun statusLabel(status: String): String {
        return when {
            status.endsWith("DONE") -> "完成"
            status.endsWith("RUNNING") -> "运行中"
            status.endsWith("PENDING") -> "等待"
            status.endsWith("WAITING") -> "等待"
            status.endsWith("ERROR") || status.endsWith("FAILED") -> "失败"
            status.endsWith("CANCELED") || status.endsWith("CANCELLED") -> "已取消"
            else -> status.removePrefix("CORTEX_STEP_STATUS_").lowercase().ifBlank { "未知" }
        }
    }

    private fun shortTime(raw: String): String {
        if (raw.isBlank()) return ""
        return runCatching {
            timeFormatter.format(Instant.parse(raw))
        }.getOrDefault("")
    }
}
