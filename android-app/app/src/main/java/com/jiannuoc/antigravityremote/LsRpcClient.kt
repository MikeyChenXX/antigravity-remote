package com.jiannuoc.antigravityremote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.UUID
import java.util.zip.GZIPInputStream

class LsStreamHandle internal constructor() {
    @Volatile
    internal var connection: HttpURLConnection? = null

    @Volatile
    internal var input: InputStream? = null

    @Volatile
    internal var closed: Boolean = false

    fun cancel() {
        closed = true
        runCatching { input?.close() }
        runCatching { connection?.disconnect() }
        input = null
        connection = null
    }
}

object LsRpcClient {
    private const val SERVICE_PATH = "/exa.language_server_pb.LanguageServerService"
    private const val MAX_FRAME_BYTES = 32 * 1024 * 1024
    private const val MAX_DECODED_BYTES = 32 * 1024 * 1024

    // ================= AUTH, USER & MODELS =================

    suspend fun getAuthStatus(state: TunnelState): Result<Boolean> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(state, "GetAuthStatus", JSONObject()).mapCatching { resp ->
            resp.optJSONObject("authResult")?.optBoolean("hasValidAuth", false) ?: false
        }
    }

    suspend fun getUserStatus(state: TunnelState): Result<RemoteUserStatus> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(state, "GetUserStatus", JSONObject()).mapCatching { resp ->
            val root = resp.optJSONObject("userStatus") ?: resp
            val email = root.optString("email", "").trim()
            val rawPlan = root.optJSONObject("planStatus")
                ?.optJSONObject("planInfo")
                ?.optString("planName", "")
                ?.trim()
                .orEmpty()
            val planLabel = if (rawPlan.isNotEmpty()) "$rawPlan · 已激活" else "Antigravity · 已激活"
            val cfgArr = root.optJSONObject("cascadeModelConfigData")
                ?.optJSONArray("clientModelConfigs")
                ?: JSONArray()
            RemoteUserStatus(
                email = email,
                planName = planLabel,
                models = AgyApiClient.parseModelConfigArray(cfgArr),
                fetchedAtMs = System.currentTimeMillis()
            )
        }
    }

    suspend fun getLocalUserInfo(state: TunnelState): Result<LocalUserInfo> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(state, "GetLocalUserInfo", JSONObject()).mapCatching { resp ->
            LocalUserInfo(
                homeDirPath = AgyApiClient.fileUriToPath(resp.optString("homeDirUri", "")),
                username = resp.optString("username", "").trim(),
                machineType = resp.optString("machineType", "").trim()
            )
        }
    }

    // ================= PROJECTS, WORKSPACES & FILES =================

    suspend fun listAndReadProjects(state: TunnelState): Result<List<LsProject>> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(
            state,
            "ListProjects",
            JSONObject().put("backend", "BACKEND_TYPE_LOCAL")
        ).mapCatching { listResp ->
            val ids = listResp.optJSONArray("projectIds") ?: JSONArray()
            if (ids.length() == 0) return@mapCatching emptyList()
            val readResp = AgyApiClient.callConnectRpc(
                state,
                "ReadProjects",
                JSONObject().put("ids", ids)
            ).getOrThrow()
            parseProjects(readResp)
        }
    }

    internal fun parseProjects(resp: JSONObject): List<LsProject> {
        val arr = resp.optJSONArray("projects") ?: return emptyList()
        val result = mutableListOf<LsProject>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            if (id.isEmpty() || id == "outside-of-project") continue
            if (obj.optBoolean("archived", false)) continue
            if (!obj.isNull("sidecar") && obj.optJSONObject("sidecar") != null) continue

            var primaryUri = ""
            var defaultBranch = ""
            val resources = obj.optJSONObject("projectResources")?.optJSONArray("resources")
            if (resources != null) {
                for (r in 0 until resources.length()) {
                    val res = resources.optJSONObject(r) ?: continue
                    val gitFolder = res.optJSONObject("gitFolder")
                    val candidateUri = gitFolder?.optString("folderUri").orEmpty().trim()
                        .ifBlank { res.optString("folderUri").orEmpty().trim() }
                    if (candidateUri.isNotBlank()) {
                        primaryUri = candidateUri
                        defaultBranch = gitFolder?.optString("defaultBranch").orEmpty().trim()
                        break
                    }
                }
            }

            val envs = mutableListOf<LsProjectEnv>()
            val envArr = obj.optJSONObject("environments")?.optJSONArray("environments")
            if (envArr != null) {
                for (e in 0 until envArr.length()) {
                    val envObj = envArr.optJSONObject(e) ?: continue
                    val envId = envObj.optString("id", "").trim()
                    val envName = envObj.optString("name", "").trim()
                    val envRes = envObj.optJSONObject("resources")?.optJSONArray("resources")
                    val envUri = envRes?.optJSONObject(0)?.optString("folderUri").orEmpty().trim()
                    if (envName.isNotEmpty() || envId.isNotEmpty()) {
                        envs.add(
                            LsProjectEnv(
                                id = envId,
                                name = envName.ifBlank { "default" },
                                folderPath = AgyApiClient.fileUriToPath(envUri)
                            )
                        )
                    }
                }
            }

            val primaryPath = AgyApiClient.fileUriToPath(primaryUri)
            val name = obj.optString("name", "").trim().ifBlank {
                primaryPath.substringAfterLast('\\').substringAfterLast('/').ifBlank { id.take(8) }
            }
            if (primaryPath.isNotBlank()) {
                result.add(
                    LsProject(
                        id = id,
                        name = name,
                        primaryPath = primaryPath,
                        primaryUri = primaryUri.ifBlank { AgyApiClient.pathToFileUri(primaryPath) },
                        defaultBranch = defaultBranch.ifBlank { envs.firstOrNull()?.name ?: "main" },
                        environments = envs
                    )
                )
            }
        }
        return result
    }

    suspend fun addTrackedWorkspace(state: TunnelState, workspacePath: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            AgyApiClient.callConnectRpc(
                state,
                "AddTrackedWorkspace",
                JSONObject().put("workspace", workspacePath.trim())
            ).map { }
        }

    suspend fun readDir(
        state: TunnelState,
        dirPathOrUri: String,
        conversationId: String = ""
    ): Result<List<LsDirEntry>> = withContext(Dispatchers.IO) {
        val uri = AgyApiClient.pathToFileUri(dirPathOrUri)
        val req = JSONObject().apply {
            put("uri", uri)
            if (conversationId.isNotBlank()) put("conversationId", conversationId)
            put("userInitiated", true)
        }
        AgyApiClient.callConnectRpc(state, "ReadDir", req).mapCatching { resp ->
            val arr = resp.optJSONArray("entries") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val entryUri = obj.optString("uri", "").trim()
                    val fullPath = AgyApiClient.fileUriToPath(entryUri)
                    val name = fullPath.trimEnd('\\', '/').substringAfterLast('\\').substringAfterLast('/')
                    val ft = obj.optString("fileType", "").uppercase()
                    val isDir = ft.contains("DIRECTORY")
                    if (name.isNotBlank() && fullPath.isNotBlank()) {
                        add(LsDirEntry(name = name, path = fullPath, uri = entryUri, isDirectory = isDir))
                    }
                }
            }.sortedWith(compareByDescending<LsDirEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
        }
    }

    suspend fun fetchGitBranches(state: TunnelState, projectPath: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val clean = projectPath.trim().trimEnd('/', '\\')
                if (clean.isEmpty()) return@runCatching listOf("main")
                val sep = if (clean.contains('\\') || Regex("^[a-zA-Z]:").containsMatchIn(clean)) "\\" else "/"
                val headsPath = "$clean$sep.git${sep}refs${sep}heads"
                val topEntries = readDir(state, headsPath).getOrElse { emptyList() }
                val collected = LinkedHashSet<String>()
                val subDirs = mutableListOf<LsDirEntry>()
                for (entry in topEntries) {
                    if (entry.isDirectory) subDirs.add(entry)
                    else if (entry.name.isNotBlank()) collected.add(entry.name.trim())
                }
                for (dir in subDirs.take(5)) {
                    val subEntries = readDir(state, dir.path).getOrElse { emptyList() }
                    for (sub in subEntries) {
                        if (!sub.isDirectory && sub.name.isNotBlank()) {
                            collected.add("${dir.name}/${sub.name.trim()}")
                        }
                    }
                }
                if (collected.isEmpty()) return@runCatching listOf("main")
                val ordered = mutableListOf<String>()
                if (collected.remove("main")) ordered.add("main")
                if (collected.remove("master")) ordered.add("master")
                ordered.addAll(collected.sorted())
                ordered
            }
        }

    suspend fun readFile(
        state: TunnelState,
        pathOrUri: String,
        conversationId: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        val req = JSONObject().apply {
            put("uri", AgyApiClient.pathToFileUri(pathOrUri))
            if (conversationId.isNotBlank()) put("conversationId", conversationId)
            put("userInitiated", true)
        }
        AgyApiClient.callConnectRpc(state, "ReadFile", req).mapCatching { resp ->
            val b64 = resp.optString("content", "")
            if (b64.isEmpty()) "" else String(Base64.getMimeDecoder().decode(b64), Charsets.UTF_8)
        }
    }

    suspend fun writeFile(
        state: TunnelState,
        pathOrUri: String,
        content: String,
        overwrite: Boolean = true
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val encoded = Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8))
        val req = JSONObject().apply {
            put("uri", AgyApiClient.pathToFileUri(pathOrUri))
            put("content", encoded)
            put("overwrite", overwrite)
        }
        AgyApiClient.callConnectRpc(state, "WriteFile", req).map { }
    }

    suspend fun searchFiles(
        state: TunnelState,
        query: String,
        workspacePathOrUri: String,
        conversationId: String = "",
        maxResults: Int = 25
    ): Result<List<LsSearchFileResult>> = withContext(Dispatchers.IO) {
        val wsUri = AgyApiClient.pathToFileUri(workspacePathOrUri)
        val req = JSONObject().apply {
            put("query", query)
            if (wsUri.isNotBlank()) put("workspaceUri", wsUri)
            put("maxResults", maxResults)
            put("includeDirectories", false)
            if (conversationId.isNotBlank()) put("conversationId", conversationId)
        }
        AgyApiClient.callConnectRpc(state, "SearchFiles", req).mapCatching { resp ->
            val arr = resp.optJSONArray("results") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val absUri = obj.optString("absoluteUri", "").trim()
                    val absPath = AgyApiClient.fileUriToPath(absUri)
                    val relMap = obj.optJSONObject("workspaceUrisToRelativePaths")
                    var relPath = ""
                    if (relMap != null) {
                        val keys = relMap.keys()
                        if (keys.hasNext()) relPath = relMap.optString(keys.next(), "").trim()
                    }
                    if (absUri.isNotBlank()) {
                        add(
                            LsSearchFileResult(
                                absoluteUri = absUri,
                                path = absPath,
                                relativePath = relPath.ifBlank {
                                    absPath.substringAfterLast('\\').substringAfterLast('/')
                                }
                            )
                        )
                    }
                }
            }
        }
    }

    // ================= CONVERSATIONS & GLOBAL STREAM =================

    suspend fun listConversations(state: TunnelState): Result<List<LsConversationSummary>> =
        withContext(Dispatchers.IO) {
            AgyApiClient.callConnectRpc(
                state,
                "GetAllCascadeTrajectories",
                JSONObject().put("excludeSubtrajectories", true)
            ).mapCatching { parseConversations(it) }
        }

    fun subscribeToSummaries(
        state: TunnelState,
        onEvent: (LsSummaryStreamEvent) -> Unit,
        onError: (String) -> Unit,
        onClosed: () -> Unit
    ): LsStreamHandle {
        return openConnectStream(
            state = state,
            method = "JetboxSubscribeToSummaries",
            reqObj = JSONObject().put("backend", "BACKEND_TYPE_LOCAL"),
            threadName = "agy-summary-stream",
            onJson = { obj ->
                val updatesObj = obj.optJSONObject("updates")
                val updates = LinkedHashMap<String, LsConversationSummary>()
                if (updatesObj != null) {
                    val keys = updatesObj.keys()
                    while (keys.hasNext()) {
                        val id = keys.next()
                        val item = updatesObj.optJSONObject(id) ?: continue
                        updates[id] = parseSingleConversationSummary(id, item)
                    }
                }
                val deletesArr = obj.optJSONArray("deletes")
                val deletes = buildList {
                    if (deletesArr != null) {
                        for (i in 0 until deletesArr.length()) {
                            val id = deletesArr.optString(i, "").trim()
                            if (id.isNotEmpty()) add(id)
                        }
                    }
                }
                if (updates.isNotEmpty() || deletes.isNotEmpty()) {
                    onEvent(LsSummaryStreamEvent(updates = updates, deletes = deletes))
                }
            },
            onError = onError,
            onClosed = onClosed
        )
    }

    suspend fun searchConversations(
        state: TunnelState,
        query: String,
        limit: Int = 20
    ): Result<List<LsConversationSearchResult>> = withContext(Dispatchers.IO) {
        val req = JSONObject()
            .put("query", query.trim())
            .put("limit", limit)
        AgyApiClient.callConnectRpc(state, "SearchConversations", req).mapCatching { resp ->
            val arr = resp.optJSONArray("results") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("cascadeId", "").trim()
                    if (id.isEmpty()) continue
                    add(
                        LsConversationSearchResult(
                            cascadeId = id,
                            title = obj.optString("title", "").trim().ifBlank { "会话 ${id.take(8)}" },
                            workspaceName = obj.optString("workspaceName", "").trim(),
                            snippet = obj.optString("snippet", "").trim(),
                            lastModifiedTime = obj.optString("lastModifiedTime", "").trim(),
                            needsAttention = obj.optBoolean("needsAttention", false),
                            archived = obj.optBoolean("archived", false)
                        )
                    )
                }
            }
        }
    }

    suspend fun startCascade(
        state: TunnelState,
        workspacePath: String,
        projectId: String = "",
        environmentId: String = "",
        agentScriptItem: JSONObject? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val req = JSONObject().apply {
            put("source", "CORTEX_TRAJECTORY_SOURCE_INTERACTIVE_CASCADE")
            if (workspacePath.isNotBlank() && workspacePath != "独立对话") {
                put("workspaceUris", JSONArray().put(AgyApiClient.pathToFileUri(workspacePath)))
            }
            if (projectId.isNotBlank() || environmentId.isNotBlank()) {
                put(
                    "projectEnvConfig",
                    JSONObject().apply {
                        if (projectId.isNotBlank()) put("projectId", projectId)
                        if (environmentId.isNotBlank()) put("environmentId", environmentId)
                    }
                )
            }
            if (agentScriptItem != null) {
                put("agentScriptItem", agentScriptItem)
            }
        }
        AgyApiClient.callConnectRpc(state, "StartCascade", req).mapCatching { resp ->
            resp.optString("cascadeId", "").trim().ifBlank {
                throw IllegalStateException("StartCascade 未返回 cascadeId")
            }
        }
    }

    suspend fun startSideQuestion(
        state: TunnelState,
        parentConversationId: String,
        workspacePath: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        val req = JSONObject().apply {
            put("source", "CORTEX_TRAJECTORY_SOURCE_INTERACTIVE_CASCADE")
            put("trajectoryType", "CORTEX_TRAJECTORY_TYPE_SIDE_QUESTION")
            if (parentConversationId.isNotBlank()) put("parentConversationId", parentConversationId)
            if (workspacePath.isNotBlank() && workspacePath != "独立对话") {
                put("workspaceUris", JSONArray().put(AgyApiClient.pathToFileUri(workspacePath)))
            }
        }
        AgyApiClient.callConnectRpc(state, "StartCascade", req).mapCatching { resp ->
            resp.optString("cascadeId", "").trim().ifBlank {
                throw IllegalStateException("创建旁路追问会话失败")
            }
        }
    }

    suspend fun sendUserCascadeMessage(
        state: TunnelState,
        cascadeId: String,
        text: String,
        modelId: String,
        attachments: List<ComposerAttachment> = emptyList(),
        queueWhenIdle: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val items = JSONArray()
        if (text.isNotBlank()) {
            items.put(JSONObject().put("text", text))
        }
        val images = JSONArray()
        val artifactComments = JSONArray()
        for (att in attachments) {
            when (att) {
                is ComposerAttachment.InlineImage -> {
                    images.put(
                        JSONObject()
                            .put("base64Data", att.base64Data)
                            .put("mimeType", att.mimeType)
                            .put("caption", att.label)
                    )
                }
                is ComposerAttachment.FileReference -> {
                    items.put(
                        JSONObject().put(
                            "item",
                            JSONObject().put(
                                "file",
                                JSONObject().put("absoluteUri", att.absoluteUri)
                            )
                        )
                    )
                }
                is ComposerAttachment.ArtifactCommentChip -> {
                    artifactComments.put(
                        JSONObject()
                            .put("artifactUri", att.artifactUri)
                            .put("fullFile", JSONObject())
                            .put("comment", text.ifBlank { "请审阅此产物：${att.artifactName}" })
                    )
                }
            }
        }
        if (items.length() == 0 && images.length() == 0 && artifactComments.length() == 0) {
            return@withContext Result.failure(IllegalArgumentException("消息内容不能为空"))
        }

        val plannerConfig = JSONObject().apply {
            put("conversational", JSONObject().put("agenticMode", true))
            if (modelId.isNotBlank()) {
                put("requestedModel", JSONObject().put("model", modelId))
            }
        }
        val req = JSONObject().apply {
            put("cascadeId", cascadeId)
            put("items", items)
            if (images.length() > 0) put("images", images)
            if (artifactComments.length() > 0) put("artifactComments", artifactComments)
            put("cascadeConfig", JSONObject().put("plannerConfig", plannerConfig))
            if (queueWhenIdle) {
                put("deliveryStrategy", "MESSAGE_DELIVERY_STRATEGY_WHEN_IDLE")
            }
        }
        AgyApiClient.callConnectRpc(state, "SendUserCascadeMessage", req).map { }
    }

    suspend fun getSteps(
        state: TunnelState,
        cascadeId: String,
        stepOffset: Int
    ): Result<LsStepPage> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(
            state,
            "GetCascadeTrajectorySteps",
            JSONObject()
                .put("cascadeId", cascadeId)
                .put("stepOffset", stepOffset.coerceAtLeast(0))
        ).mapCatching { resp ->
            val arr = resp.optJSONArray("steps") ?: JSONArray()
            LsStepPage(parseSteps(arr, stepOffset.coerceAtLeast(0)))
        }
    }

    fun streamAgentStateUpdates(
        state: TunnelState,
        cascadeId: String,
        startIndex: Int,
        onUpdate: (LsAgentStateFrame) -> Unit,
        onError: (String) -> Unit,
        onClosed: () -> Unit
    ): LsStreamHandle {
        val req = JSONObject()
            .put("conversationId", cascadeId)
            .put("subscriberId", UUID.randomUUID().toString())
            .put("disableRehydration", true)
            .put("initialStepsPageBounds", JSONObject().put("startIndex", startIndex.coerceAtLeast(0)))

        return openConnectStream(
            state = state,
            method = "StreamAgentStateUpdates",
            reqObj = req,
            threadName = "agy-ls-stream",
            onJson = { obj ->
                val update = obj.optJSONObject("update") ?: obj
                onUpdate(parseAgentStateFrame(cascadeId, update))
            },
            onError = onError,
            onClosed = onClosed
        )
    }

    suspend fun handleCascadeUserInteraction(
        state: TunnelState,
        cascadeId: String,
        trajectoryId: String,
        stepIndex: Int,
        decision: InteractionDecision
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val interaction = JSONObject().apply {
            put("trajectoryId", trajectoryId.ifBlank { cascadeId })
            put("stepIndex", stepIndex)
            when (decision) {
                is InteractionDecision.Permission -> {
                    put(
                        "permission",
                        JSONObject().apply {
                            put("allow", decision.allow)
                            put("scope", decision.scope)
                            if (decision.denyInstruction.isNotBlank()) {
                                put("userDenyInstruction", decision.denyInstruction)
                            }
                        }
                    )
                }
                is InteractionDecision.RunCommand -> {
                    put(
                        "runCommand",
                        JSONObject()
                            .put("confirm", decision.confirm)
                            .put("proposedCommandLine", decision.proposedCommandLine)
                            .put("submittedCommandLine", decision.submittedCommandLine)
                    )
                }
                is InteractionDecision.FilePermission -> {
                    put(
                        "filePermission",
                        JSONObject()
                            .put("allow", decision.allow)
                            .put("scope", decision.scope)
                            .put("absolutePathUri", decision.absolutePathUri)
                    )
                }
                is InteractionDecision.AskQuestion -> {
                    val responsesArr = JSONArray()
                    for (ans in decision.responses) {
                        val optsArr = JSONArray()
                        for (opt in ans.options) {
                            optsArr.put(JSONObject().put("id", opt.id).put("text", opt.text))
                        }
                        val selectedArr = JSONArray()
                        ans.selectedOptionIds.forEach { selectedArr.put(it) }
                        responsesArr.put(
                            JSONObject()
                                .put("question", ans.question)
                                .put("options", optsArr)
                                .put("isMultiSelect", ans.isMultiSelect)
                                .put("selectedOptionIds", selectedArr)
                                .put("writeInResponse", ans.writeInResponse)
                        )
                    }
                    put(
                        "askQuestion",
                        JSONObject()
                            .put("responses", responsesArr)
                            .put("cancelled", decision.cancelled)
                    )
                }
                is InteractionDecision.Approval -> {
                    put("approvalInteraction", JSONObject().put("confirm", decision.confirm))
                }
                is InteractionDecision.Mcp -> {
                    put("mcp", JSONObject().put("confirm", decision.confirm))
                }
                is InteractionDecision.Elicitation -> {
                    put(
                        "elicitation",
                        JSONObject()
                            .put("action", decision.action)
                            .put("contentJson", decision.contentJson)
                    )
                }
            }
        }
        val req = JSONObject()
            .put("cascadeId", cascadeId)
            .put("interaction", interaction)
        AgyApiClient.callConnectRpc(state, "HandleCascadeUserInteraction", req).map { }
    }

    suspend fun cancelCascadeInvocation(
        state: TunnelState,
        cascadeId: String,
        killBackgroundTasks: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(
            state,
            "CancelCascadeInvocation",
            JSONObject()
                .put("cascadeId", cascadeId)
                .put("killBackgroundTasks", killBackgroundTasks)
        ).map { }
    }

    suspend fun cancelCascadeSteps(
        state: TunnelState,
        cascadeId: String,
        stepIndices: List<Int>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val arr = JSONArray()
        stepIndices.forEach { arr.put(it) }
        AgyApiClient.callConnectRpc(
            state,
            "CancelCascadeSteps",
            JSONObject()
                .put("cascadeId", cascadeId)
                .put("stepIndices", arr)
        ).map { }
    }

    suspend fun getRevertPreview(
        state: TunnelState,
        cascadeId: String,
        lastKeptStepIndex: Int
    ): Result<LsRevertPreview> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(
            state,
            "GetRevertPreview",
            JSONObject()
                .put("cascadeId", cascadeId)
                .put("stepIndex", lastKeptStepIndex.coerceAtLeast(0))
        ).mapCatching { resp ->
            val arr = resp.optJSONArray("codeEditPreviews") ?: JSONArray()
            val files = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val raw = obj.optString("fileUri", "")
                        .ifBlank { obj.optString("uri", "") }
                        .ifBlank { obj.optString("path", "") }
                    if (raw.isNotBlank()) add(AgyApiClient.fileUriToPath(raw))
                }
            }
            LsRevertPreview(codeEditCount = arr.length(), affectedFiles = files)
        }
    }

    suspend fun revertToCascadeStep(
        state: TunnelState,
        cascadeId: String,
        lastKeptStepIndex: Int,
        conversationOnly: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(
            state,
            "RevertToCascadeStep",
            JSONObject()
                .put("cascadeId", cascadeId)
                .put("stepIndex", lastKeptStepIndex.coerceAtLeast(0))
                .put("conversationOnly", conversationOnly)
        ).map { }
    }

    suspend fun updateConversationAnnotations(
        state: TunnelState,
        cascadeId: String,
        title: String? = null,
        pinned: Boolean? = null,
        archived: Boolean? = null,
        markedAsUnread: Boolean? = null,
        permissionPreset: PermissionPreset? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val annotations = JSONObject().apply {
            if (title != null) put("title", title)
            if (pinned != null) put("pinned", pinned)
            if (archived != null) put("archived", archived)
            if (markedAsUnread != null) put("markedAsUnread", markedAsUnread)
            if (permissionPreset != null) put("permissionPreset", permissionPreset.rpcValue)
        }
        val req = JSONObject()
            .put("cascadeId", cascadeId)
            .put("annotations", annotations)
            .put("mergeAnnotations", true)
        AgyApiClient.callConnectRpc(state, "UpdateConversationAnnotations", req).map { }
    }

    suspend fun deleteCascadeTrajectory(state: TunnelState, cascadeId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            AgyApiClient.callConnectRpc(
                state,
                "DeleteCascadeTrajectory",
                JSONObject().put("cascadeId", cascadeId)
            ).map { }
        }

    suspend fun convertToMarkdown(state: TunnelState, cascadeId: String): Result<String> =
        withContext(Dispatchers.IO) {
            AgyApiClient.callConnectRpc(
                state,
                "ConvertTrajectoryToMarkdown",
                JSONObject().put("conversationId", cascadeId)
            ).mapCatching { it.optString("markdown", "").trim() }
        }

    // ================= PERMISSIONS & SLASH COMMANDS =================

    suspend fun getPermissionSettings(state: TunnelState): Result<PermissionPreset> =
        withContext(Dispatchers.IO) {
            AgyApiClient.callConnectRpc(state, "GetPermissionSettings", JSONObject()).mapCatching { resp ->
                PermissionPreset.fromRpc(resp.optString("globalPreset", ""))
            }
        }

    suspend fun updatePermissionSettings(state: TunnelState, preset: PermissionPreset): Result<Unit> =
        withContext(Dispatchers.IO) {
            AgyApiClient.callConnectRpc(
                state,
                "UpdatePermissionSettings",
                JSONObject().put("preset", preset.rpcValue)
            ).map { }
        }

    suspend fun getSlashCommands(
        state: TunnelState,
        workspacePath: String,
        modelId: String
    ): Result<List<LsSlashCommand>> = withContext(Dispatchers.IO) {
        val req = JSONObject().apply {
            if (workspacePath.isNotBlank() && workspacePath != "独立对话") {
                put("workspaceUris", JSONArray().put(AgyApiClient.pathToFileUri(workspacePath)))
            }
            if (modelId.isNotBlank()) {
                put(
                    "cascadeConfig",
                    JSONObject().put(
                        "plannerConfig",
                        JSONObject().put("requestedModel", JSONObject().put("model", modelId))
                    )
                )
            }
        }
        AgyApiClient.callConnectRpc(state, "GetSlashCommands", req).mapCatching { resp ->
            val arr = resp.optJSONArray("commands") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val info = obj.optJSONObject("info")
                    val name = info?.optString("name", "").orEmpty().trim()
                        .ifBlank { obj.optString("name", "").trim() }
                    if (name.isEmpty()) continue
                    val displayName = info?.optString("displayName", "").orEmpty().trim()
                        .ifBlank { "/$name" }
                    add(
                        LsSlashCommand(
                            name = name,
                            displayName = displayName,
                            title = obj.optString("title", "").trim(),
                            description = obj.optString("description", "").trim()
                        )
                    )
                }
            }
        }
    }

    // ================= ARTIFACTS, DIFFS, TASKS & TERMINALS =================

    suspend fun getArtifactSnapshots(
        state: TunnelState,
        cascadeId: String
    ): Result<List<LsArtifactSnapshot>> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(
            state,
            "GetArtifactSnapshots",
            JSONObject().put("cascadeId", cascadeId)
        ).mapCatching { resp ->
            val arr = resp.optJSONArray("artifactSnapshots") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(parseArtifactSnapshot(i, obj))
                }
            }
        }
    }

    suspend fun getTrajectoryFileDiffs(
        state: TunnelState,
        cascadeId: String
    ): Result<List<LsFileDiff>> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(
            state,
            "GetTrajectoryFileDiffs",
            JSONObject().put("conversationId", cascadeId)
        ).mapCatching { resp ->
            val arr = resp.optJSONArray("diffs") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val diff = parseFileDiff(i, obj)
                    if (!diff.isNoop) add(diff)
                }
            }
        }
    }

    suspend fun listBackgroundTasks(state: TunnelState): Result<List<LsBackgroundTask>> =
        withContext(Dispatchers.IO) {
            AgyApiClient.callConnectRpc(state, "ListBackgroundTasks", JSONObject()).mapCatching { resp ->
                val arr = resp.optJSONArray("tasks") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val entry = arr.optJSONObject(i) ?: continue
                        val convId = entry.optString("conversationId", "").trim()
                        val task = entry.optJSONObject("task") ?: entry
                        add(parseBackgroundTask(convId, task))
                    }
                }
            }
        }

    suspend fun listTerminals(
        state: TunnelState,
        conversationId: String = "",
        workspacePath: String = ""
    ): Result<List<LsTerminalInfo>> = withContext(Dispatchers.IO) {
        val req = JSONObject().apply {
            if (conversationId.isNotBlank()) put("conversationId", conversationId)
            if (workspacePath.isNotBlank() && workspacePath != "独立对话") {
                put("workspaceUri", AgyApiClient.pathToFileUri(workspacePath))
            }
        }
        AgyApiClient.callConnectRpc(state, "ListTerminals", req).mapCatching { resp ->
            val arr = resp.optJSONArray("terminals") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    parseTerminalInfo(obj)?.let { add(it) }
                }
            }
        }
    }

    suspend fun createTerminal(
        state: TunnelState,
        workspacePath: String = "",
        conversationId: String = ""
    ): Result<LsTerminalInfo> = withContext(Dispatchers.IO) {
        val req = JSONObject().apply {
            if (workspacePath.isNotBlank() && workspacePath != "独立对话") {
                put("workspaceUri", AgyApiClient.pathToFileUri(workspacePath))
            }
            if (conversationId.isNotBlank()) put("conversationId", conversationId)
        }
        AgyApiClient.callConnectRpc(state, "CreateTerminal", req).mapCatching { resp ->
            val termObj = resp.optJSONObject("terminal") ?: resp
            parseTerminalInfo(termObj) ?: throw IllegalStateException("CreateTerminal 未返回有效终端 ID")
        }
    }

    fun streamTerminalOutput(
        state: TunnelState,
        terminalId: String,
        onFrame: (LsTerminalOutputFrame) -> Unit,
        onError: (String) -> Unit,
        onClosed: () -> Unit
    ): LsStreamHandle {
        return openConnectStream(
            state = state,
            method = "StreamTerminalOutput",
            reqObj = JSONObject().put("terminalId", terminalId),
            threadName = "agy-term-stream",
            onJson = { obj ->
                val b64 = obj.optString("output", "")
                val text = if (b64.isNotEmpty()) {
                    runCatching { String(Base64.getMimeDecoder().decode(b64), Charsets.UTF_8) }
                        .getOrDefault("")
                } else {
                    ""
                }
                val exitCode = if (obj.has("exitCode")) obj.optInt("exitCode") else null
                onFrame(
                    LsTerminalOutputFrame(
                        text = text,
                        exitCode = exitCode,
                        title = obj.optString("title", "").trim(),
                        cwd = obj.optString("cwd", "").trim()
                    )
                )
            },
            onError = onError,
            onClosed = onClosed
        )
    }

    suspend fun sendTerminalInput(
        state: TunnelState,
        terminalId: String,
        inputStreamId: String,
        inputOffsetBytes: Long,
        rawText: String
    ): Result<Long> = withContext(Dispatchers.IO) {
        val bytes = rawText.toByteArray(Charsets.UTF_8)
        val encoded = Base64.getEncoder().encodeToString(bytes)
        val req = JSONObject()
            .put("terminalId", terminalId)
            .put("inputStreamId", inputStreamId)
            .put("inputOffset", inputOffsetBytes.toString())
            .put("input", encoded)
        AgyApiClient.callConnectRpc(state, "SendTerminalInput", req).mapCatching {
            inputOffsetBytes + bytes.size
        }
    }

    suspend fun closeTerminal(state: TunnelState, terminalId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            AgyApiClient.callConnectRpc(
                state,
                "CloseTerminal",
                JSONObject().put("terminalId", terminalId)
            ).map { }
        }

    // ================= CUSTOMIZATIONS & AUTOMATIONS =================

    suspend fun getAllRules(
        state: TunnelState,
        workspacePaths: List<String>
    ): Result<List<LsRuleItem>> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(state, "GetAllRules", buildWorkspaceUrisReq(workspacePaths)).mapCatching { resp ->
            val arr = resp.optJSONArray("memories") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val absPath = AgyApiClient.fileUriToPath(obj.optString("absolutePath", ""))
                    val category = obj.optString("discoveryCategory", "").trim()
                    val catLow = category.lowercase()
                    val pathLow = absPath.lowercase()
                    val readOnly = catLow.contains("builtin") ||
                        catLow.contains("plugin") ||
                        pathLow.contains("\\builtin\\") ||
                        pathLow.contains("/builtin/") ||
                        pathLow.contains("\\plugins\\") ||
                        pathLow.contains("/plugins/")
                    val title = obj.optString("title", "").trim().ifBlank {
                        absPath.substringAfterLast('\\').substringAfterLast('/').ifBlank { "规则 #${i + 1}" }
                    }
                    val content = obj.optJSONObject("textMemory")?.optString("content", "").orEmpty()
                    add(
                        LsRuleItem(
                            id = obj.optString("memoryId", "").ifBlank { absPath.ifBlank { "rule-$i" } },
                            title = title,
                            absolutePath = absPath,
                            category = category,
                            content = content,
                            isEditable = !readOnly && absPath.isNotBlank()
                        )
                    )
                }
            }
        }
    }

    suspend fun getAllSkills(
        state: TunnelState,
        workspacePaths: List<String>
    ): Result<List<LsSkillItem>> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(state, "GetAllSkills", buildWorkspaceUrisReq(workspacePaths)).mapCatching { resp ->
            val arr = resp.optJSONArray("skills") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name", "").trim()
                    val displayName = obj.optString("displayName", "").trim().ifBlank { name }
                    if (displayName.isEmpty()) continue
                    add(
                        LsSkillItem(
                            path = AgyApiClient.fileUriToPath(obj.optString("path", "")),
                            name = name,
                            displayName = displayName,
                            description = obj.optString("description", "").trim(),
                            content = obj.optString("content", ""),
                            pluginName = obj.optString("pluginName", "").trim(),
                            isBuiltin = obj.optBoolean("isBuiltin", false)
                        )
                    )
                }
            }
        }
    }

    suspend fun getAllWorkflows(
        state: TunnelState,
        workspacePaths: List<String>
    ): Result<List<LsWorkflowItem>> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(state, "GetAllWorkflows", buildWorkspaceUrisReq(workspacePaths)).mapCatching { resp ->
            val arr = resp.optJSONArray("workflows") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name", "").trim()
                    if (name.isEmpty()) continue
                    add(
                        LsWorkflowItem(
                            path = AgyApiClient.fileUriToPath(obj.optString("path", "")),
                            name = name,
                            description = obj.optString("description", "").trim(),
                            content = obj.optString("content", "")
                        )
                    )
                }
            }
        }
    }

    suspend fun getAllPlugins(
        state: TunnelState,
        workspacePaths: List<String>
    ): Result<List<LsPluginItem>> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(state, "GetAllPlugins", buildWorkspaceUrisReq(workspacePaths)).mapCatching { resp ->
            val arr = resp.optJSONArray("plugins") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name", "").trim()
                    val displayName = obj.optString("displayName", "").trim().ifBlank { name }
                    if (displayName.isEmpty()) continue
                    add(
                        LsPluginItem(
                            name = name,
                            displayName = displayName,
                            description = obj.optString("description", "").trim(),
                            version = obj.optString("version", "").trim(),
                            disabled = obj.optBoolean("disabled", false),
                            isBuiltin = obj.optBoolean("isBuiltin", false),
                            authRequired = obj.optBoolean("authRequired", false),
                            isAuthenticated = obj.optBoolean("isAuthenticated", false)
                        )
                    )
                }
            }
        }
    }

    suspend fun getMcpServerStates(state: TunnelState): Result<List<LsMcpServerState>> =
        withContext(Dispatchers.IO) {
            AgyApiClient.callConnectRpc(state, "GetMcpServerStates", JSONObject()).mapCatching { resp ->
                val arr = resp.optJSONArray("states") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val spec = obj.optJSONObject("spec") ?: JSONObject()
                        val serverName = spec.optString("serverName", "").trim()
                            .ifBlank { obj.optString("serverName", "").trim() }
                        if (serverName.isEmpty()) continue
                        val tools = obj.optJSONArray("tools")
                        add(
                            LsMcpServerState(
                                serverName = serverName,
                                pluginName = spec.optString("pluginName", "").trim(),
                                disabled = spec.optBoolean("disabled", false),
                                status = obj.optString("status", "").trim(),
                                error = obj.optString("error", "").trim(),
                                toolCount = tools?.length() ?: 0
                            )
                        )
                    }
                }
            }
        }

    suspend fun toggleMcpServer(
        state: TunnelState,
        serverName: String,
        enabled: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(
            state,
            "ToggleMcpServer",
            JSONObject()
                .put("serverName", serverName)
                .put("enabled", enabled)
        ).map { }
    }

    suspend fun getAgentScripts(
        state: TunnelState,
        workspacePaths: List<String>
    ): Result<List<LsAgentScriptItem>> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(state, "GetAgentScripts", buildWorkspaceUrisReq(workspacePaths)).mapCatching { resp ->
            val seen = LinkedHashSet<String>()
            val result = mutableListOf<LsAgentScriptItem>()

            val customs = resp.optJSONArray("agentCustomizations")
            if (customs != null) {
                for (i in 0 until customs.length()) {
                    val cObj = customs.optJSONObject(i) ?: continue
                    val agent = cObj.optJSONObject("agent") ?: continue
                    val name = agent.optString("name", "").trim()
                        .ifBlank { agent.optString("displayName", "").trim() }
                    if (name.isEmpty()) continue
                    val id = agent.optString("id", "").trim().ifBlank { name }
                    if (!seen.add(id)) continue
                    result.add(
                        LsAgentScriptItem(
                            id = id,
                            name = name,
                            description = agent.optString("description", "").trim(),
                            path = AgyApiClient.fileUriToPath(cObj.optString("path", "")),
                            isGlobal = cObj.optBoolean("isGlobal", false),
                            isBuiltin = cObj.optBoolean("isBuiltin", false),
                            rawItem = agent
                        )
                    )
                }
            }

            val scripts = resp.optJSONArray("agentScripts")
            if (scripts != null) {
                for (i in 0 until scripts.length()) {
                    val agent = scripts.optJSONObject(i) ?: continue
                    val name = agent.optString("name", "").trim()
                        .ifBlank { agent.optString("displayName", "").trim() }
                    if (name.isEmpty()) continue
                    val id = agent.optString("id", "").trim().ifBlank { name }
                    if (!seen.add(id)) continue
                    result.add(
                        LsAgentScriptItem(
                            id = id,
                            name = name,
                            description = agent.optString("description", "").trim(),
                            path = AgyApiClient.fileUriToPath(agent.optString("path", "")),
                            isGlobal = false,
                            isBuiltin = false,
                            rawItem = agent
                        )
                    )
                }
            }
            result
        }
    }

    suspend fun getSidecars(state: TunnelState): Result<List<LsSidecarItem>> =
        withContext(Dispatchers.IO) {
            AgyApiClient.callConnectRpc(state, "GetSidecars", JSONObject()).mapCatching { resp ->
                val arr = resp.optJSONArray("sidecars") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val cfg = obj.optJSONObject("config") ?: JSONObject()
                        val sidecarId = obj.optString("sidecarId", "").trim()
                            .ifBlank { obj.optString("name", "").trim() }
                        val baseUrl = obj.optString("baseUrl", "").trim()
                        val rawPort = obj.opt("webPort")
                        var port = (rawPort as? Number)?.toInt()
                            ?: rawPort?.toString()?.trim()?.toIntOrNull()
                            ?: 0
                        if (port <= 0 && baseUrl.isNotEmpty()) {
                            port = runCatching { URL(baseUrl).port }.getOrDefault(0)
                        }
                        val displayName = cfg.optString("displayName", "").trim()
                            .ifBlank { obj.optString("name", "").trim() }
                            .ifBlank { sidecarId.ifBlank { if (port > 0) "本地服务 :$port" else "Sidecar #${i + 1}" } }
                        add(
                            LsSidecarItem(
                                sidecarId = sidecarId.ifBlank { displayName },
                                displayName = displayName,
                                description = cfg.optString("description", "").trim(),
                                status = obj.optString("status", "").trim(),
                                webPort = port,
                                baseUrl = baseUrl,
                                pluginPath = obj.optString("pluginPath", "").trim(),
                                hasWebUi = cfg.optBoolean("hasWebUi", port > 0),
                                restartPolicy = cfg.optString("restartPolicy", "").trim()
                            )
                        )
                    }
                }
            }
        }

    suspend fun manageSidecar(
        state: TunnelState,
        sidecarId: String,
        action: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(
            state,
            "ManageSidecar",
            JSONObject()
                .put("sidecarId", sidecarId)
                .put("action", action)
        ).map { }
    }

    fun streamSidecarLogs(
        state: TunnelState,
        sidecarId: String,
        tailLines: Int = 200,
        onLogs: (String) -> Unit,
        onError: (String) -> Unit,
        onClosed: () -> Unit
    ): LsStreamHandle {
        return openConnectStream(
            state = state,
            method = "GetSidecarLogs",
            reqObj = JSONObject()
                .put("sidecarId", sidecarId)
                .put("tailLines", tailLines),
            threadName = "agy-sidecar-logs",
            onJson = { obj ->
                val chunk = obj.optString("logs", "")
                if (chunk.isNotEmpty()) onLogs(chunk)
            },
            onError = onError,
            onClosed = onClosed
        )
    }

    // ================= STREAM TRANSPORT =================

    private fun openConnectStream(
        state: TunnelState,
        method: String,
        reqObj: JSONObject,
        threadName: String,
        onJson: (JSONObject) -> Unit,
        onError: (String) -> Unit,
        onClosed: () -> Unit
    ): LsStreamHandle {
        val handle = LsStreamHandle()
        val bodyBytes = frameConnectRequest(reqObj)
        val thread = Thread({
            runStreamThread(state, method, bodyBytes, handle, onJson, onError, onClosed)
        }, threadName)
        thread.isDaemon = true
        thread.start()
        return handle
    }

    private fun runStreamThread(
        state: TunnelState,
        method: String,
        bodyBytes: ByteArray,
        handle: LsStreamHandle,
        onJson: (JSONObject) -> Unit,
        onError: (String) -> Unit,
        onClosed: () -> Unit
    ) {
        var localInput: InputStream? = null
        var localConnection: HttpURLConnection? = null
        try {
            var usedCookie = runBlocking {
                AgyApiClient.establishSessionCookie(state, forceRefresh = false)
            }.getOrDefault(AgyApiClient.currentSessionCookie())
            var attempt = 0
            while (!handle.closed) {
                attempt++
                val conn = AgyApiClient.openAuthenticatedConnection(
                    state = state,
                    method = "POST",
                    pathAndQuery = "$SERVICE_PATH/$method",
                    readTimeoutMs = 0
                )
                localConnection = conn
                handle.connection = conn
                if (handle.closed) return

                conn.connectTimeout = 15_000
                conn.readTimeout = 0
                conn.setRequestProperty("Content-Type", "application/connect+json")
                conn.setRequestProperty("Connect-Protocol-Version", "1")
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(bodyBytes.size)
                if (handle.closed) return
                conn.outputStream.use { it.write(bodyBytes) }

                val code = conn.responseCode
                val location = conn.getHeaderField("Location").orEmpty()
                if (attempt == 1 && (code == 401 || code == 403 || (code in 300..399 && location.contains("/__agy/login", ignoreCase = true)))) {
                    runCatching { conn.disconnect() }
                    usedCookie = runBlocking {
                        AgyApiClient.establishSessionCookie(state, forceRefresh = true, failedCookie = usedCookie)
                    }.getOrThrow()
                    continue
                }
                if (code !in 200..299) {
                    val errorBody = (conn.errorStream ?: conn.inputStream)
                        ?.bufferedReader(Charsets.UTF_8)
                        ?.use { it.readText() }
                        .orEmpty()
                    throw IllegalStateException(
                        errorBody.trim().ifBlank { "$method 流式订阅失败 ($code)" }
                    )
                }

                val input = BufferedInputStream(conn.inputStream)
                localInput = input
                handle.input = input
                if (handle.closed) return
                val errored = readConnectJsonFrames(input, handle, onJson, onError)
                if (!errored && !handle.closed) {
                    onClosed()
                }
                return
            }
        } catch (t: Throwable) {
            if (!handle.closed) {
                onError(t.message ?: t.javaClass.simpleName)
            }
        } finally {
            runCatching { localInput?.close() }
            runCatching { localConnection?.disconnect() }
        }
    }

    internal fun readConnectJsonFrames(
        input: InputStream,
        handle: LsStreamHandle,
        onJson: (JSONObject) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        val header = ByteArray(5)
        while (!handle.closed) {
            if (!readFully(input, header)) return false
            val flags = header[0].toInt() and 0xFF
            val length = ((header[1].toInt() and 0xFF) shl 24) or
                ((header[2].toInt() and 0xFF) shl 16) or
                ((header[3].toInt() and 0xFF) shl 8) or
                (header[4].toInt() and 0xFF)
            if (length < 0 || length > MAX_FRAME_BYTES) {
                throw IllegalStateException("流式帧过大: $length bytes")
            }
            if (length == 0) continue

            val payload = ByteArray(length)
            if (!readFully(input, payload)) return false
            val compressed = (flags and 0x01) != 0
            val endStream = (flags and 0x02) != 0
            val decoded = if (compressed) gunzip(payload) else payload
            val text = String(decoded, Charsets.UTF_8)

            if (endStream) {
                val endObj = runCatching { JSONObject(text) }.getOrNull()
                val error = endObj?.optJSONObject("error")
                if (error != null) {
                    val message = error.optString("message").ifBlank { error.toString() }
                    onError(message)
                    return true
                }
                return false
            }

            val obj = runCatching { JSONObject(text) }.getOrElse {
                onError("流式帧解析失败: ${it.message}")
                return true
            }
            onJson(obj)
        }
        return false
    }

    internal fun frameConnectRequest(obj: JSONObject): ByteArray {
        val payload = obj.toString().toByteArray(Charsets.UTF_8)
        val frame = ByteArray(5 + payload.size)
        frame[0] = 0
        frame[1] = ((payload.size ushr 24) and 0xFF).toByte()
        frame[2] = ((payload.size ushr 16) and 0xFF).toByte()
        frame[3] = ((payload.size ushr 8) and 0xFF).toByte()
        frame[4] = (payload.size and 0xFF).toByte()
        payload.copyInto(frame, 5)
        return frame
    }

    // ================= PARSERS =================

    private fun buildWorkspaceUrisReq(workspacePaths: List<String>): JSONObject {
        val uris = JSONArray()
        workspacePaths
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "独立对话" }
            .distinct()
            .forEach { uris.put(AgyApiClient.pathToFileUri(it)) }
        return JSONObject().apply {
            if (uris.length() > 0) put("workspaceUris", uris)
        }
    }

    private fun parseConversations(resp: JSONObject): List<LsConversationSummary> {
        val summaries = resp.optJSONObject("trajectorySummaries") ?: return emptyList()
        val result = mutableListOf<LsConversationSummary>()
        val keys = summaries.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val obj = summaries.optJSONObject(id) ?: continue
            result.add(parseSingleConversationSummary(id, obj))
        }
        return result.sortedByDescending { it.lastModifiedTime }
    }

    internal fun parseSingleConversationSummary(id: String, obj: JSONObject): LsConversationSummary {
        val workspaces = obj.optJSONArray("workspaces")
        val workspace = workspaces?.optJSONObject(0)
        val meta = obj.optJSONObject("trajectoryMetadata")
        val wsUri = workspace?.optString("workspaceFolderAbsoluteUri").orEmpty().trim()
            .ifBlank { meta?.optJSONArray("workspaceUris")?.optString(0, "").orEmpty().trim() }
        val wsPath = AgyApiClient.fileUriToPath(wsUri)
        val annObj = obj.optJSONObject("annotations")
        val annotations = LsConversationAnnotations(
            title = annObj?.optString("title", "").orEmpty().trim(),
            pinned = annObj?.optBoolean("pinned", false) ?: false,
            archived = annObj?.optBoolean("archived", false) ?: false,
            markedAsUnread = annObj?.optBoolean("markedAsUnread", false) ?: false,
            permissionPreset = annObj?.optString("permissionPreset", "").orEmpty().trim()
        )
        val waitingArr = obj.optJSONArray("waitingSteps")
        return LsConversationSummary(
            id = id,
            trajectoryId = obj.optString("trajectoryId", "").trim(),
            title = obj.optString("summary", "").trim()
                .ifBlank { obj.optString("title", "").trim() }
                .ifBlank { "会话 ${id.take(8)}" },
            stepCount = obj.optInt("stepCount", 0),
            lastModifiedTime = obj.optString("lastModifiedTime", "").trim(),
            createdTime = obj.optString("createdTime", "").trim(),
            status = obj.optString("status", "").trim(),
            notFullyIdle = obj.optBoolean("notFullyIdle", false),
            workspacePath = wsPath,
            workspaceUri = wsUri,
            branch = workspace?.optString("branchName", "").orEmpty().trim(),
            projectId = meta?.optString("projectId", "").orEmpty().trim(),
            environmentId = meta?.optString("environmentId", "").orEmpty().trim(),
            parentConversationId = meta?.optString("parentConversationId", "").orEmpty().trim(),
            backgroundTaskCount = obj.optInt("backgroundTaskCount", 0),
            hasRunningSubagents = obj.optBoolean("hasRunningSubagents", false),
            waitingCount = waitingArr?.length() ?: 0,
            annotations = annotations
        )
    }

    internal fun parseAgentStateFrame(fallbackConversationId: String, update: JSONObject): LsAgentStateFrame {
        val convId = update.optString("conversationId", "").trim().ifBlank { fallbackConversationId }
        val trajectoryId = update.optString("trajectoryId", "").trim()
        val mainUpdate = update.optJSONObject("mainTrajectoryUpdate")

        val steps = parseStepsUpdate(mainUpdate?.optJSONObject("stepsUpdate"))
        val waitingSteps = parseWaitingSteps(mainUpdate?.optJSONArray("waitingSteps"))

        val artifactUpdates = LinkedHashMap<Int, LsArtifactSnapshot>()
        var artifactTotal = -1
        update.optJSONObject("artifactSnapshotsUpdate")?.let { au ->
            if (au.has("totalLength")) artifactTotal = au.optInt("totalLength", -1)
            val indices = au.optJSONArray("indices") ?: JSONArray()
            val arr = au.optJSONArray("artifactSnapshots") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val idx = if (i < indices.length()) indices.optInt(i, i) else i
                artifactUpdates[idx] = parseArtifactSnapshot(idx, obj)
            }
        }

        val fileDiffUpdates = LinkedHashMap<Int, LsFileDiff>()
        var fileDiffTotal = -1
        update.optJSONObject("trajectoryFileDiffsUpdate")?.let { du ->
            if (du.has("totalLength")) fileDiffTotal = du.optInt("totalLength", -1)
            val indices = du.optJSONArray("indices") ?: JSONArray()
            val arr = du.optJSONArray("trajectoryFileDiffs") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val idx = if (i < indices.length()) indices.optInt(i, i) else i
                fileDiffUpdates[idx] = parseFileDiff(idx, obj)
            }
        }

        val bgTaskUpdates = LinkedHashMap<Int, LsBackgroundTask>()
        var bgTaskTotal = -1
        update.optJSONObject("backgroundTasksUpdate")?.let { bu ->
            if (bu.has("totalLength")) bgTaskTotal = bu.optInt("totalLength", -1)
            val indices = bu.optJSONArray("indices") ?: JSONArray()
            val arr = bu.optJSONArray("backgroundTasks") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val idx = if (i < indices.length()) indices.optInt(i, i) else i
                bgTaskUpdates[idx] = parseBackgroundTask(convId, obj)
            }
        }

        val subUpdates = LinkedHashMap<String, LsSubtrajectoryState>()
        update.optJSONObject("subtrajectoryUpdates")?.let { suMap ->
            val keys = suMap.keys()
            while (keys.hasNext()) {
                val subId = keys.next()
                val subObj = suMap.optJSONObject(subId) ?: continue
                val subSteps = parseStepsUpdate(subObj.optJSONObject("stepsUpdate"))
                val stepMap = LinkedHashMap<Int, LsStep>()
                subSteps.forEach { stepMap[it.index] = it }
                val meta = subObj.optJSONObject("metadata")
                val role = meta?.optString("role", "").orEmpty().trim()
                    .ifBlank { meta?.optString("typeName", "").orEmpty().trim() }
                    .ifBlank { "子智能体" }
                val title = meta?.optString("title", "").orEmpty().trim()
                    .ifBlank { meta?.optString("summary", "").orEmpty().trim() }
                    .ifBlank { "$role (${subId.take(6)})" }
                subUpdates[subId] = LsSubtrajectoryState(
                    id = subId,
                    title = title,
                    role = role,
                    status = subObj.optString("status", "").trim(),
                    fullyIdle = subObj.optBoolean("fullyIdle", false),
                    steps = stepMap
                )
            }
        }

        return LsAgentStateFrame(
            conversationId = convId,
            trajectoryId = trajectoryId,
            status = update.optString("status", "").trim(),
            fullyIdle = update.optBoolean("fullyIdle", false),
            hasMainTrajectoryUpdate = mainUpdate != null,
            steps = steps,
            waitingSteps = waitingSteps,
            artifactUpdates = artifactUpdates,
            artifactTotalLength = artifactTotal,
            fileDiffUpdates = fileDiffUpdates,
            fileDiffTotalLength = fileDiffTotal,
            backgroundTaskUpdates = bgTaskUpdates,
            backgroundTaskTotalLength = bgTaskTotal,
            subtrajectoryUpdates = subUpdates
        )
    }

    private fun parseStepsUpdate(stepsUpdate: JSONObject?): List<LsStep> {
        if (stepsUpdate == null) return emptyList()
        val indices = stepsUpdate.optJSONArray("indices") ?: JSONArray()
        val steps = stepsUpdate.optJSONArray("steps") ?: JSONArray()
        if (steps.length() == 0) return emptyList()
        if (indices.length() == 0) return parseSteps(steps, 0)
        val count = minOf(indices.length(), steps.length())
        val result = mutableListOf<LsStep>()
        for (i in 0 until count) {
            val raw = steps.optJSONObject(i) ?: continue
            result.add(parseStep(raw, indices.optInt(i, i)))
        }
        return result
    }

    private fun parseWaitingSteps(arr: JSONArray?): List<LsStep> {
        if (arr == null || arr.length() == 0) return emptyList()
        val result = mutableListOf<LsStep>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val stepObj = item.optJSONObject("step") ?: item
            val idx = item.optInt("stepIndex", i)
            result.add(parseStep(stepObj, idx))
        }
        return result
    }

    private fun parseSteps(array: JSONArray, offset: Int): List<LsStep> {
        val result = mutableListOf<LsStep>()
        for (i in 0 until array.length()) {
            val raw = array.optJSONObject(i) ?: continue
            result.add(parseStep(raw, offset + i))
        }
        return result
    }

    internal fun parseStep(raw: JSONObject, fallbackIndex: Int): LsStep {
        val metadata = raw.optJSONObject("metadata")
        val sourceInfo = metadata?.optJSONObject("sourceTrajectoryStepInfo")
        val index = sourceInfo?.optInt("stepIndex", fallbackIndex) ?: fallbackIndex
        val createdAt = metadata?.optString("createdAt", "").orEmpty().trim()
        val completedAt = metadata?.optString("completedAt", "").orEmpty().trim()
        return LsStep(
            index = index,
            type = raw.optString("type", "").trim(),
            status = raw.optString("status", "").trim(),
            createdAt = createdAt.ifBlank { completedAt },
            completedAt = completedAt,
            raw = raw
        )
    }

    private fun parseArtifactSnapshot(index: Int, obj: JSONObject): LsArtifactSnapshot {
        val uri = obj.optString("artifactAbsoluteUri", "").trim()
            .ifBlank { obj.optString("uri", "").trim() }
        val path = AgyApiClient.fileUriToPath(uri)
        val name = obj.optString("artifactName", "").trim().ifBlank {
            path.substringAfterLast('\\').substringAfterLast('/').ifBlank { "产物 #${index + 1}" }
        }
        val meta = obj.optJSONObject("artifactMetadata")
        return LsArtifactSnapshot(
            index = index,
            name = name,
            absoluteUri = uri,
            path = path,
            content = obj.optString("content", ""),
            summary = meta?.optString("summary", "").orEmpty().trim(),
            userFacing = meta?.optBoolean("userFacing", true) ?: true
        )
    }

    private fun parseFileDiff(index: Int, obj: JSONObject): LsFileDiff {
        val uri = obj.optString("uri", "").trim()
        return LsFileDiff(
            index = index,
            uri = uri,
            path = AgyApiClient.fileUriToPath(uri),
            originalContent = obj.optString("originalContent", ""),
            modifiedContent = obj.optString("modifiedContent", ""),
            isArtifactFile = obj.optBoolean("isArtifactFile", false),
            isNoop = obj.optBoolean("isNoop", false)
        )
    }

    private fun parseBackgroundTask(conversationId: String, obj: JSONObject): LsBackgroundTask {
        return LsBackgroundTask(
            conversationId = conversationId,
            taskId = obj.optString("taskId", "").trim(),
            toolName = obj.optString("toolName", "").trim(),
            toolSummary = obj.optString("toolSummary", "").trim(),
            description = obj.optString("description", "").trim(),
            stepIndex = obj.optInt("stepIndex", -1),
            logUri = obj.optString("logUri", "").trim(),
            isDaemon = obj.optBoolean("isDaemon", false)
        )
    }

    private fun parseTerminalInfo(obj: JSONObject): LsTerminalInfo? {
        val id = obj.optString("terminalId", "").trim()
        if (id.isEmpty()) return null
        val wsUri = obj.optString("workspaceUri", "").trim()
        return LsTerminalInfo(
            terminalId = id,
            pid = obj.optInt("pid", 0),
            title = obj.optString("title", "").trim().ifBlank { "终端 ${id.take(6)}" },
            cwd = obj.optString("cwd", "").trim().ifBlank { AgyApiClient.fileUriToPath(wsUri) },
            workspaceUri = wsUri
        )
    }

    private fun readFully(input: InputStream, target: ByteArray): Boolean {
        var read = 0
        while (read < target.size) {
            val n = input.read(target, read, target.size - read)
            if (n < 0) {
                if (read == 0) return false
                throw EOFException("流式帧被截断")
            }
            read += n
        }
        return true
    }

    private fun gunzip(payload: ByteArray): ByteArray {
        GZIPInputStream(payload.inputStream()).use { gzip ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = gzip.read(buffer)
                if (n < 0) break
                total += n
                if (total > MAX_DECODED_BYTES) {
                    throw IllegalStateException("流式帧解压后过大: $total bytes")
                }
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }
    }
}
