package com.jiannuoc.antigravityremote

import org.json.JSONObject

enum class PermissionPreset(
    val rpcValue: String,
    val shortLabel: String,
    val fullLabel: String,
    val description: String
) {
    AUTO(
        rpcValue = "AGENT_PERMISSION_PRESET_AUTO",
        shortLabel = "自动",
        fullLabel = "自动（推荐）",
        description = "常规操作自动执行，高风险命令或越界文件访问时请求确认"
    ),
    REQUEST_REVIEW(
        rpcValue = "AGENT_PERMISSION_PRESET_REQUEST_REVIEW",
        shortLabel = "确认",
        fullLabel = "逐项确认",
        description = "所有终端命令、文件写入与外部调用前均弹出审批浮卡"
    ),
    TURBO(
        rpcValue = "AGENT_PERMISSION_PRESET_TURBO",
        shortLabel = "极速",
        fullLabel = "极速全自动",
        description = "尽可能自动执行工具调用与命令，适合受信任的本地仓库"
    );

    companion object {
        fun fromRpc(raw: String?): PermissionPreset {
            val upper = raw?.trim()?.uppercase().orEmpty()
            return when {
                upper.contains("REQUEST_REVIEW") || upper == "REVIEW" -> REQUEST_REVIEW
                upper.contains("TURBO") -> TURBO
                else -> AUTO
            }
        }
    }
}

sealed class AgyDeepLink {
    data class Conversation(val cascadeId: String) : AgyDeepLink()
    object Settings : AgyDeepLink()
}

data class SignInStatusResult(
    val signedIn: Boolean,
    val needsSignIn: Boolean,
    val available: Boolean
)

data class SignInBeginResult(
    val signedIn: Boolean,
    val authUrl: String,
    val mode: String
)

data class LoopbackPreviewResult(
    val statusCode: Int,
    val contentType: String,
    val bodyText: String,
    val noListener: Boolean
)

data class UploadedFileResult(
    val fileName: String,
    val relativePath: String,
    val fullPath: String,
    val size: Long
)

data class RemoteModelGroup(
    val id: String,
    val label: String,
    val provider: String,
    val badge: String,
    val quotaPct: String,
    val supportedEfforts: List<String>,
    val defaultEffort: String,
    val defaultModelId: String,
    val supportsImages: Boolean,
    val modelIdByEffort: Map<String, String> = emptyMap(),
    val exactLabelsByEffort: Map<String, String> = emptyMap(),
    val supportsImagesByEffort: Map<String, Boolean> = emptyMap()
) {
    fun modelIdForEffort(effort: String?): String {
        val key = effort?.trim().orEmpty()
        if (key.isNotEmpty()) {
            modelIdByEffort[key]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return modelIdByEffort[defaultEffort]?.takeIf { it.isNotBlank() } ?: defaultModelId
    }

    fun supportsImagesForEffort(effort: String?): Boolean {
        val key = effort?.trim().orEmpty()
        if (key.isNotEmpty() && supportsImagesByEffort.containsKey(key)) {
            return supportsImagesByEffort[key] == true
        }
        return supportsImages
    }

    val hasMultipleEfforts: Boolean
        get() = supportedEfforts.size > 1
}

data class RemoteUserStatus(
    val email: String,
    val planName: String,
    val models: List<RemoteModelGroup>,
    val fetchedAtMs: Long
)

data class LocalUserInfo(
    val homeDirPath: String,
    val username: String,
    val machineType: String = ""
)

data class LsProjectEnv(
    val id: String,
    val name: String,
    val folderPath: String = ""
)

data class LsProject(
    val id: String,
    val name: String,
    val primaryPath: String,
    val primaryUri: String,
    val defaultBranch: String,
    val environments: List<LsProjectEnv> = emptyList()
)

data class LsDirEntry(
    val name: String,
    val path: String,
    val uri: String,
    val isDirectory: Boolean
)

data class LsSearchFileResult(
    val absoluteUri: String,
    val path: String,
    val relativePath: String
)

data class LsConversationAnnotations(
    val title: String = "",
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val markedAsUnread: Boolean = false,
    val permissionPreset: String = ""
)

data class LsConversationSummary(
    val id: String,
    val trajectoryId: String,
    val title: String,
    val stepCount: Int,
    val lastModifiedTime: String,
    val createdTime: String = "",
    val status: String,
    val notFullyIdle: Boolean = false,
    val workspacePath: String,
    val workspaceUri: String = "",
    val branch: String,
    val projectId: String = "",
    val environmentId: String = "",
    val parentConversationId: String = "",
    val backgroundTaskCount: Int = 0,
    val hasRunningSubagents: Boolean = false,
    val waitingCount: Int = 0,
    val annotations: LsConversationAnnotations = LsConversationAnnotations()
) {
    val displayTitle: String
        get() = annotations.title.trim().ifBlank { title.trim() }.ifBlank { "会话 ${id.take(8)}" }

    val isRunning: Boolean
        get() {
            val s = status.uppercase()
            return s.contains("RUNNING") || s.contains("BUSY") || notFullyIdle
        }

    val hasWaitingApproval: Boolean
        get() = waitingCount > 0
}

data class LsSummaryStreamEvent(
    val updates: Map<String, LsConversationSummary>,
    val deletes: List<String>
)

data class LsConversationSearchResult(
    val cascadeId: String,
    val title: String,
    val workspaceName: String,
    val snippet: String,
    val lastModifiedTime: String,
    val needsAttention: Boolean,
    val archived: Boolean
)

data class LsStep(
    val index: Int,
    val type: String,
    val status: String,
    val createdAt: String,
    val completedAt: String = "",
    val raw: JSONObject
)

data class LsStepPage(
    val steps: List<LsStep>
)

data class LsArtifactSnapshot(
    val index: Int,
    val name: String,
    val absoluteUri: String,
    val path: String,
    val content: String,
    val summary: String = "",
    val userFacing: Boolean = true
)

data class LsFileDiff(
    val index: Int,
    val uri: String,
    val path: String,
    val originalContent: String,
    val modifiedContent: String,
    val isArtifactFile: Boolean = false,
    val isNoop: Boolean = false
)

data class LsBackgroundTask(
    val conversationId: String,
    val taskId: String,
    val toolName: String,
    val toolSummary: String,
    val description: String,
    val stepIndex: Int,
    val logUri: String,
    val isDaemon: Boolean
)

data class LsSubtrajectoryState(
    val id: String,
    val title: String,
    val role: String,
    val status: String,
    val fullyIdle: Boolean,
    val steps: Map<Int, LsStep>
)

data class LsAgentStateFrame(
    val conversationId: String,
    val trajectoryId: String,
    val status: String,
    val fullyIdle: Boolean,
    val hasMainTrajectoryUpdate: Boolean = true,
    val steps: List<LsStep>,
    val waitingSteps: List<LsStep>,
    val artifactUpdates: Map<Int, LsArtifactSnapshot> = emptyMap(),
    val artifactTotalLength: Int = -1,
    val fileDiffUpdates: Map<Int, LsFileDiff> = emptyMap(),
    val fileDiffTotalLength: Int = -1,
    val backgroundTaskUpdates: Map<Int, LsBackgroundTask> = emptyMap(),
    val backgroundTaskTotalLength: Int = -1,
    val subtrajectoryUpdates: Map<String, LsSubtrajectoryState> = emptyMap()
)

data class AskQuestionOption(
    val id: String,
    val text: String
)

data class AskQuestionItem(
    val question: String,
    val isMultiSelect: Boolean,
    val options: List<AskQuestionOption>
)

data class AskQuestionAnswer(
    val question: String,
    val options: List<AskQuestionOption>,
    val isMultiSelect: Boolean,
    val selectedOptionIds: List<String>,
    val writeInResponse: String
)

sealed class PendingInteraction {
    abstract val trajectoryId: String
    abstract val stepIndex: Int
    abstract val title: String
    abstract val detail: String

    data class Permission(
        override val trajectoryId: String,
        override val stepIndex: Int,
        override val title: String,
        override val detail: String,
        val action: String,
        val target: String,
        val reason: String,
        val shellName: String,
        val suggestedPersistPattern: String
    ) : PendingInteraction()

    data class RunCommand(
        override val trajectoryId: String,
        override val stepIndex: Int,
        override val title: String,
        override val detail: String,
        val proposedCommandLine: String,
        val cwd: String
    ) : PendingInteraction()

    data class FilePermission(
        override val trajectoryId: String,
        override val stepIndex: Int,
        override val title: String,
        override val detail: String,
        val absolutePathUri: String,
        val isDirectory: Boolean
    ) : PendingInteraction()

    data class AskQuestion(
        override val trajectoryId: String,
        override val stepIndex: Int,
        override val title: String,
        override val detail: String,
        val questions: List<AskQuestionItem>
    ) : PendingInteraction()

    data class Approval(
        override val trajectoryId: String,
        override val stepIndex: Int,
        override val title: String,
        override val detail: String
    ) : PendingInteraction()

    data class Mcp(
        override val trajectoryId: String,
        override val stepIndex: Int,
        override val title: String,
        override val detail: String,
        val serverName: String,
        val toolName: String
    ) : PendingInteraction()

    data class Elicitation(
        override val trajectoryId: String,
        override val stepIndex: Int,
        override val title: String,
        override val detail: String,
        val serverName: String,
        val mode: String,
        val url: String
    ) : PendingInteraction()
}

sealed class InteractionDecision {
    data class Permission(
        val allow: Boolean,
        val scope: String = "PERMISSION_SCOPE_ONCE",
        val denyInstruction: String = ""
    ) : InteractionDecision()

    data class RunCommand(
        val confirm: Boolean,
        val proposedCommandLine: String,
        val submittedCommandLine: String
    ) : InteractionDecision()

    data class FilePermission(
        val allow: Boolean,
        val scope: String = "PERMISSION_SCOPE_ONCE",
        val absolutePathUri: String
    ) : InteractionDecision()

    data class AskQuestion(
        val responses: List<AskQuestionAnswer>,
        val cancelled: Boolean = false
    ) : InteractionDecision()

    data class Approval(val confirm: Boolean) : InteractionDecision()
    data class Mcp(val confirm: Boolean) : InteractionDecision()
    data class Elicitation(val action: String, val contentJson: String = "{}") : InteractionDecision()
}

data class LsSlashCommand(
    val name: String,
    val displayName: String,
    val title: String,
    val description: String
)

data class LsRuleItem(
    val id: String,
    val title: String,
    val absolutePath: String,
    val category: String,
    val content: String,
    val isEditable: Boolean
)

data class LsSkillItem(
    val path: String,
    val name: String,
    val displayName: String,
    val description: String,
    val content: String,
    val pluginName: String,
    val isBuiltin: Boolean
)

data class LsWorkflowItem(
    val path: String,
    val name: String,
    val description: String,
    val content: String
)

data class LsPluginItem(
    val name: String,
    val displayName: String,
    val description: String,
    val version: String,
    val disabled: Boolean,
    val isBuiltin: Boolean,
    val authRequired: Boolean,
    val isAuthenticated: Boolean
)

data class LsMcpServerState(
    val serverName: String,
    val pluginName: String,
    val disabled: Boolean,
    val status: String,
    val error: String,
    val toolCount: Int
)

data class LsAgentScriptItem(
    val id: String,
    val name: String,
    val description: String,
    val path: String,
    val isGlobal: Boolean,
    val isBuiltin: Boolean,
    val rawItem: JSONObject
)

data class LsSidecarItem(
    val sidecarId: String,
    val displayName: String,
    val description: String,
    val status: String,
    val webPort: Int,
    val baseUrl: String,
    val pluginPath: String,
    val hasWebUi: Boolean,
    val restartPolicy: String
) {
    val isRunning: Boolean
        get() = status.uppercase().contains("RUNNING") || status == "1"

    val isAutomation: Boolean
        get() = !hasWebUi && pluginPath.isBlank()

    val isWebPreview: Boolean
        get() = hasWebUi || webPort > 0
}

data class LsTerminalInfo(
    val terminalId: String,
    val pid: Int,
    val title: String,
    val cwd: String,
    val workspaceUri: String
)

data class LsTerminalOutputFrame(
    val text: String,
    val exitCode: Int? = null,
    val title: String = "",
    val cwd: String = ""
)

data class LsRevertPreview(
    val codeEditCount: Int,
    val affectedFiles: List<String>
)

sealed class ComposerAttachment {
    abstract val id: String
    abstract val label: String

    data class InlineImage(
        override val id: String,
        override val label: String,
        val base64Data: String,
        val mimeType: String,
        val byteSize: Int
    ) : ComposerAttachment()

    data class FileReference(
        override val id: String,
        override val label: String,
        val absoluteUri: String,
        val displayPath: String
    ) : ComposerAttachment()

    data class ArtifactCommentChip(
        override val id: String,
        override val label: String,
        val artifactUri: String,
        val artifactName: String
    ) : ComposerAttachment()
}

sealed class TimelineItem {
    abstract val id: String
    abstract val stepIndex: Int

    data class User(
        override val stepIndex: Int,
        val text: String,
        val time: String,
        val attachments: List<String> = emptyList(),
        val isOptimistic: Boolean = false
    ) : TimelineItem() {
        override val id: String = "user:$stepIndex"
    }

    data class Assistant(
        override val stepIndex: Int,
        val text: String,
        val thinking: String,
        val thinkingDurationLabel: String = "",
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
        val status: String,
        val isDiff: Boolean = false,
        val artifactUri: String = ""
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
