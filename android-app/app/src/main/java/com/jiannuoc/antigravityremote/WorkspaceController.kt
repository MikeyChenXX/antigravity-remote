package com.jiannuoc.antigravityremote

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.TreeMap
import java.util.UUID

data class WorkspaceUiState(
    val tunnelState: TunnelState = TunnelState(),
    val userStatus: RemoteUserStatus? = null,
    val localUserInfo: LocalUserInfo? = null,
    val projects: List<LsProject> = emptyList(),
    val branchesByPath: Map<String, List<String>> = emptyMap(),
    val summaries: List<LsConversationSummary> = emptyList(),
    val activeCascadeId: String? = null,
    val activeTrajectoryId: String = "",
    val activeTitle: String = "新会话",
    val activeWorkspacePath: String = "",
    val activeProjectId: String = "",
    val activeBranch: String = "main",
    val timelineItems: List<TimelineItem> = emptyList(),
    val pendingInteractions: List<PendingInteraction> = emptyList(),
    val otherWaitingApprovalCount: Int = 0,
    val artifacts: List<LsArtifactSnapshot> = emptyList(),
    val fileDiffs: List<LsFileDiff> = emptyList(),
    val backgroundTasks: List<LsBackgroundTask> = emptyList(),
    val subtrajectories: List<LsSubtrajectoryState> = emptyList(),
    val isRunning: Boolean = false,
    val hasOlderSteps: Boolean = false,
    val isLoadingOlder: Boolean = false,
    val selectedModelGroup: RemoteModelGroup? = null,
    val selectedEffort: String = "",
    val selectedPolicy: PermissionPreset = PermissionPreset.AUTO,
    val agentScripts: List<LsAgentScriptItem> = emptyList(),
    val selectedNewChatAgent: LsAgentScriptItem? = null,
    val slashCommands: List<LsSlashCommand> = emptyList(),
    val automations: List<LsSidecarItem> = emptyList(),
    val webSidecars: List<LsSidecarItem> = emptyList(),
    val composerAttachments: List<ComposerAttachment> = emptyList(),
    val needsDesktopSignIn: Boolean = false,
    val connectionError: String? = null,
    val sortProjectsByName: Boolean = false
) {
    val activeModelId: String
        get() = selectedModelGroup?.modelIdForEffort(selectedEffort).orEmpty()

    val activeSupportsImages: Boolean
        get() = selectedModelGroup?.supportsImagesForEffort(selectedEffort) ?: true

    val activeModelDisplayLabel: String
        get() {
            val group = selectedModelGroup ?: return "选择模型"
            return if (group.hasMultipleEfforts && selectedEffort.isNotBlank()) {
                "${group.label} · ${effortZh(selectedEffort)}"
            } else {
                group.label
            }
        }

    val activePcNode: PcNodeInfo?
        get() = tunnelState.pcs.firstOrNull { it.id == tunnelState.selectedPcId }
            ?: tunnelState.pcs.firstOrNull { it.online }
            ?: tunnelState.pcs.firstOrNull()

    val auxBadgeCount: Int
        get() = artifacts.size + backgroundTasks.size + fileDiffs.size

    companion object {
        fun effortZh(effort: String): String = when (effort.lowercase()) {
            "low" -> "低"
            "medium" -> "中"
            "high" -> "高"
            "xhigh" -> "极高"
            else -> effort
        }
    }
}

class WorkspaceController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onStateChanged: (WorkspaceUiState) -> Unit,
    private val onToast: (String) -> Unit
) {
    companion object {
        private const val INITIAL_TAIL_STEPS = 36
        private const val OLDER_PAGE_STEPS = 50
        private const val MAP_THROTTLE_MS = 250L
    }

    @Volatile
    private var state = WorkspaceUiState(
        sortProjectsByName = SecureConfigStore.loadProjectSortByName(context),
        activeWorkspacePath = SecureConfigStore.loadSelectedWorkspace(context),
        activeBranch = SecureConfigStore.loadSelectedBranch(context).ifBlank { "main" },
        selectedPolicy = PermissionPreset.fromRpc(SecureConfigStore.loadSelectedPolicy(context))
    )

    private val summaryMap = LinkedHashMap<String, LsConversationSummary>()
    private val stepMap = TreeMap<Int, LsStep>()
    private val artifactMap = TreeMap<Int, LsArtifactSnapshot>()
    private val fileDiffMap = TreeMap<Int, LsFileDiff>()
    private val bgTaskMap = TreeMap<Int, LsBackgroundTask>()
    private val subMap = LinkedHashMap<String, LsSubtrajectoryState>()
    @Volatile
    private var explicitWaitingSteps: List<LsStep> = emptyList()
    @Volatile
    private var optimisticUserItem: TimelineItem.User? = null

    @Volatile
    private var oldestLoadedStepIndex: Int = 0
    private var summaryStreamHandle: LsStreamHandle? = null
    private var summaryReconnectJob: Job? = null
    private var activeStreamHandle: LsStreamHandle? = null
    private var activeReconnectJob: Job? = null
    private var mapThrottleJob: Job? = null
    @Volatile
    private var isForeground: Boolean = true
    private var pendingDeepLinkCascadeId: String? = null

    fun currentState(): WorkspaceUiState = state

    fun markForeground() {
        isForeground = true
    }

    fun queuePendingDeepLink(cascadeId: String) {
        if (state.tunnelState.isRunning && AgyApiClient.currentSessionCookie().isNotBlank()) {
            openConversation(cascadeId)
        } else {
            pendingDeepLinkCascadeId = cascadeId
        }
    }

    fun onTunnelConnected(tunnelState: TunnelState) {
        isForeground = true
        updateState { it.copy(tunnelState = tunnelState, connectionError = null) }
        scope.launch {
            val authRes = AgyApiClient.establishSessionCookie(tunnelState, forceRefresh = false)
            if (authRes.isFailure) {
                val msg = authRes.exceptionOrNull()?.message ?: "无法建立桌面会话"
                updateState { it.copy(connectionError = msg) }
                return@launch
            }
            updateState { it.copy(connectionError = null) }
            bootstrapWorkspaceData(tunnelState)
            startSummaryStream()

            val targetDeepLink = pendingDeepLinkCascadeId
            if (!targetDeepLink.isNullOrBlank()) {
                pendingDeepLinkCascadeId = null
                openConversation(targetDeepLink)
            } else if (!state.activeCascadeId.isNullOrBlank()) {
                openConversation(state.activeCascadeId!!)
            }
        }
    }

    fun refreshAll() {
        val ts = state.tunnelState
        if (!ts.isRunning) return
        scope.launch {
            val auth = AgyApiClient.establishSessionCookie(ts, forceRefresh = false)
            if (auth.isFailure) {
                updateState { it.copy(connectionError = auth.exceptionOrNull()?.message ?: "连接中断") }
                return@launch
            }
            updateState { it.copy(connectionError = null) }
            bootstrapWorkspaceData(ts)
            state.activeCascadeId?.let { openConversation(it, silent = true) }
            onToast("已与桌面端同步")
        }
    }

    private suspend fun bootstrapWorkspaceData(ts: TunnelState) {
        // Load core data concurrently
        val userJob = scope.launch {
            LsRpcClient.getUserStatus(ts).onSuccess { status ->
                applyLoadedUserStatus(status)
                refreshSlashCommands()
            }
        }
        val localInfoJob = scope.launch {
            LsRpcClient.getLocalUserInfo(ts).onSuccess { info ->
                updateState { it.copy(localUserInfo = info) }
            }
        }
        val policyJob = scope.launch {
            LsRpcClient.getPermissionSettings(ts).onSuccess { preset ->
                SecureConfigStore.saveSelectedPolicy(context, preset.rpcValue)
                updateState { it.copy(selectedPolicy = preset) }
            }
        }
        val signInJob = scope.launch {
            AgyApiClient.getSignInStatus(ts).onSuccess { st ->
                updateState { it.copy(needsDesktopSignIn = st.needsSignIn && !st.signedIn) }
            }
        }
        val sidecarJob = scope.launch {
            LsRpcClient.getSidecars(ts).onSuccess { all ->
                updateState {
                    it.copy(
                        automations = all.filter { sc -> sc.isAutomation },
                        webSidecars = all.filter { sc -> sc.isWebPreview }
                    )
                }
            }
        }
        val convJob = scope.launch {
            LsRpcClient.listConversations(ts).onSuccess { list ->
                synchronized(summaryMap) {
                    summaryMap.clear()
                    list.forEach { summaryMap[it.id] = it }
                }
                emitSummaryState()
            }.onFailure { err ->
                updateState { it.copy(connectionError = err.message ?: "无法读取会话列表") }
            }
        }
        val projJob = scope.launch {
            LsRpcClient.listAndReadProjects(ts).onSuccess { projects ->
                val branches = LinkedHashMap<String, List<String>>()
                for (p in projects) {
                    val envBranches = p.environments.map { it.name }.filter { it.isNotBlank() }
                    val gitBranches = LsRpcClient.fetchGitBranches(ts, p.primaryPath).getOrDefault(emptyList())
                    val merged = LinkedHashSet<String>()
                    if (p.defaultBranch.isNotBlank()) merged.add(p.defaultBranch)
                    merged.addAll(envBranches)
                    merged.addAll(gitBranches)
                    branches[p.primaryPath] = merged.toList().ifEmpty { listOf("main") }
                }
                updateState { cur ->
                    val chosenPath = cur.activeWorkspacePath.takeIf { it.isNotBlank() }
                        ?: projects.firstOrNull()?.primaryPath.orEmpty()
                    val matchedProject = projects.firstOrNull { it.primaryPath.equals(chosenPath, ignoreCase = true) }
                    val chosenBranch = cur.activeBranch.takeIf {
                        it.isNotBlank() && (branches[chosenPath]?.contains(it) != false)
                    } ?: matchedProject?.defaultBranch?.ifBlank { "main" } ?: "main"
                    cur.copy(
                        projects = projects,
                        branchesByPath = branches,
                        activeWorkspacePath = if (cur.activeCascadeId == null) chosenPath else cur.activeWorkspacePath,
                        activeProjectId = if (cur.activeCascadeId == null) matchedProject?.id.orEmpty() else cur.activeProjectId,
                        activeBranch = if (cur.activeCascadeId == null) chosenBranch else cur.activeBranch
                    )
                }
                val wsPaths = projects.map { it.primaryPath }
                LsRpcClient.getAgentScripts(ts, wsPaths).onSuccess { scripts ->
                    updateState { it.copy(agentScripts = scripts) }
                }
                refreshSlashCommands()
            }
        }
        val bgJob = scope.launch {
            LsRpcClient.listBackgroundTasks(ts).onSuccess { tasks ->
                updateState { it.copy(backgroundTasks = tasks) }
            }
        }
        listOf(userJob, localInfoJob, policyJob, signInJob, sidecarJob, convJob, projJob, bgJob).forEach { it.join() }
    }

    private fun applyLoadedUserStatus(status: RemoteUserStatus) {
        val savedModelId = SecureConfigStore.loadSelectedModelId(context)
        val savedEffort = SecureConfigStore.loadSelectedEffort(context)
        val models = status.models
        val matchedGroup = models.firstOrNull { g ->
            g.defaultModelId == savedModelId || g.modelIdByEffort.values.contains(savedModelId) || g.id == savedModelId
        } ?: models.firstOrNull { it.badge == "推荐" } ?: models.firstOrNull()

        val matchedEffort = when {
            matchedGroup == null -> ""
            !matchedGroup.hasMultipleEfforts -> matchedGroup.defaultEffort
            savedEffort.isNotBlank() && matchedGroup.supportedEfforts.contains(savedEffort) -> savedEffort
            else -> matchedGroup.defaultEffort
        }
        updateState {
            it.copy(
                userStatus = status,
                selectedModelGroup = matchedGroup,
                selectedEffort = matchedEffort
            )
        }
    }

    fun refreshSlashCommands() {
        val ts = state.tunnelState
        if (!ts.isRunning) return
        val modelId = state.activeModelId
        if (modelId.isBlank()) return
        scope.launch {
            LsRpcClient.getSlashCommands(ts, state.activeWorkspacePath, modelId).onSuccess { cmds ->
                updateState { it.copy(slashCommands = cmds) }
            }
        }
    }

    fun refreshSidecars() {
        val ts = state.tunnelState
        if (!ts.isRunning) return
        scope.launch {
            LsRpcClient.getSidecars(ts).onSuccess { all ->
                updateState {
                    it.copy(
                        automations = all.filter { sc -> sc.isAutomation },
                        webSidecars = all.filter { sc -> sc.isWebPreview }
                    )
                }
            }
        }
    }

    fun refreshBackgroundTasks() {
        val ts = state.tunnelState
        if (!ts.isRunning) return
        scope.launch {
            LsRpcClient.listBackgroundTasks(ts).onSuccess { tasks ->
                updateState { it.copy(backgroundTasks = tasks) }
            }
        }
    }

    // ================= REAL-TIME GLOBAL SUMMARY STREAM =================

    private fun startSummaryStream(backoffMs: Long = 1000L) {
        summaryReconnectJob?.cancel()
        summaryStreamHandle?.cancel()
        val ts = state.tunnelState
        if (!isForeground || !ts.isRunning) return

        summaryStreamHandle = LsRpcClient.subscribeToSummaries(
            state = ts,
            onEvent = { event ->
                synchronized(summaryMap) {
                    event.updates.forEach { (id, summary) -> summaryMap[id] = summary }
                    event.deletes.forEach { summaryMap.remove(it) }
                }
                scope.launch(Dispatchers.Main) {
                    emitSummaryState()
                }
            },
            onError = {
                scheduleSummaryReconnect(backoffMs)
            },
            onClosed = {
                scheduleSummaryReconnect(backoffMs)
            }
        )
    }

    private fun scheduleSummaryReconnect(currentBackoffMs: Long) {
        if (!isForeground || !state.tunnelState.isRunning) return
        summaryReconnectJob?.cancel()
        summaryReconnectJob = scope.launch {
            delay(currentBackoffMs)
            val nextBackoff = (currentBackoffMs * 2L).coerceAtMost(15_000L)
            startSummaryStream(nextBackoff)
        }
    }

    private fun emitSummaryState() {
        val sorted = synchronized(summaryMap) {
            summaryMap.values
                .filter { !it.annotations.archived && it.parentConversationId.isBlank() }
                .sortedWith(
                    compareByDescending<LsConversationSummary> { it.annotations.pinned }
                        .thenByDescending { it.lastModifiedTime }
                )
        }
        val activeId = state.activeCascadeId
        val otherWaiting = sorted.count { it.id != activeId && it.hasWaitingApproval }
        val activeSummary = activeId?.let { id -> synchronized(summaryMap) { summaryMap[id] } }
        updateState { cur ->
            cur.copy(
                summaries = sorted,
                otherWaitingApprovalCount = otherWaiting,
                activeTitle = if (activeSummary != null) activeSummary.displayTitle else cur.activeTitle,
                activeWorkspacePath = if (activeSummary != null && activeSummary.workspacePath.isNotBlank()) {
                    activeSummary.workspacePath
                } else {
                    cur.activeWorkspacePath
                },
                activeBranch = if (activeSummary != null && activeSummary.branch.isNotBlank()) {
                    activeSummary.branch
                } else {
                    cur.activeBranch
                }
            )
        }
    }

    // ================= ACTIVE CONVERSATION STREAM & PAGINATION =================

    fun startNewConversation(
        workspacePath: String? = null,
        projectId: String? = null,
        branch: String? = null
    ) {
        stopActiveStream()
        stepMap.clear()
        artifactMap.clear()
        fileDiffMap.clear()
        bgTaskMap.clear()
        subMap.clear()
        explicitWaitingSteps = emptyList()
        optimisticUserItem = null
        oldestLoadedStepIndex = 0

        val ws = workspacePath ?: state.activeWorkspacePath
        val matchedProject = state.projects.firstOrNull {
            (projectId != null && it.id == projectId) || it.primaryPath.equals(ws, ignoreCase = true)
        }
        val resolvedBranch = branch
            ?: matchedProject?.defaultBranch?.ifBlank { null }
            ?: state.branchesByPath[ws]?.firstOrNull()
            ?: "main"

        updateState { cur ->
            cur.copy(
                activeCascadeId = null,
                activeTrajectoryId = "",
                activeTitle = "新会话",
                activeWorkspacePath = ws,
                activeProjectId = projectId ?: matchedProject?.id.orEmpty(),
                activeBranch = resolvedBranch,
                timelineItems = emptyList(),
                pendingInteractions = emptyList(),
                artifacts = emptyList(),
                fileDiffs = emptyList(),
                subtrajectories = emptyList(),
                isRunning = false,
                hasOlderSteps = false,
                isLoadingOlder = false,
                composerAttachments = emptyList()
            )
        }
        emitSummaryState()
        refreshSlashCommands()
    }

    fun openConversation(cascadeId: String, silent: Boolean = false) {
        val cleanId = cascadeId.trim()
        if (cleanId.isEmpty()) return
        val ts = state.tunnelState
        if (!ts.isRunning) {
            pendingDeepLinkCascadeId = cleanId
            return
        }

        stopActiveStream()
        stepMap.clear()
        artifactMap.clear()
        fileDiffMap.clear()
        bgTaskMap.clear()
        subMap.clear()
        explicitWaitingSteps = emptyList()
        optimisticUserItem = null

        val summary = synchronized(summaryMap) { summaryMap[cleanId] }
        val totalSteps = summary?.stepCount ?: 0
        val startIndex = (totalSteps - INITIAL_TAIL_STEPS).coerceAtLeast(0)
        oldestLoadedStepIndex = startIndex

        updateState { cur ->
            cur.copy(
                activeCascadeId = cleanId,
                activeTrajectoryId = summary?.trajectoryId.orEmpty(),
                activeTitle = summary?.displayTitle ?: "会话 ${cleanId.take(8)}",
                activeWorkspacePath = summary?.workspacePath ?: cur.activeWorkspacePath,
                activeProjectId = summary?.projectId.orEmpty(),
                activeBranch = summary?.branch?.ifBlank { "main" } ?: "main",
                timelineItems = emptyList(),
                pendingInteractions = emptyList(),
                artifacts = emptyList(),
                fileDiffs = emptyList(),
                subtrajectories = emptyList(),
                isRunning = summary?.isRunning ?: false,
                hasOlderSteps = startIndex > 0,
                isLoadingOlder = false
            )
        }
        emitSummaryState()

        scope.launch {
            // Load initial tail page + artifacts + file diffs in parallel
            var effectiveStartIndex = startIndex
            var pageRes = LsRpcClient.getSteps(ts, cleanId, startIndex)
            if (state.activeCascadeId != cleanId) return@launch
            if (pageRes.isSuccess && pageRes.getOrNull()?.steps.isNullOrEmpty() && startIndex > 0) {
                effectiveStartIndex = 0
                oldestLoadedStepIndex = 0
                pageRes = LsRpcClient.getSteps(ts, cleanId, 0)
                if (state.activeCascadeId != cleanId) return@launch
            }
            pageRes.onSuccess { page ->
                synchronized(stepMap) {
                    page.steps.forEach { stepMap[it.index] = it }
                    val minIdx = stepMap.firstKeyOrNull() ?: effectiveStartIndex
                    oldestLoadedStepIndex = minOf(oldestLoadedStepIndex, minIdx)
                }
                remapTimelineNow()
            }.onFailure { err ->
                if (!silent) onToast("加载对话失败：${err.message}")
            }

            launch {
                LsRpcClient.getArtifactSnapshots(ts, cleanId).onSuccess { list ->
                    if (state.activeCascadeId != cleanId) return@onSuccess
                    synchronized(artifactMap) {
                        artifactMap.clear()
                        list.forEachIndexed { i, item -> artifactMap[i] = item }
                    }
                    updateState { it.copy(artifacts = artifactMap.values.toList()) }
                }
            }
            launch {
                LsRpcClient.getTrajectoryFileDiffs(ts, cleanId).onSuccess { list ->
                    if (state.activeCascadeId != cleanId) return@onSuccess
                    synchronized(fileDiffMap) {
                        fileDiffMap.clear()
                        list.forEachIndexed { i, item -> fileDiffMap[i] = item }
                    }
                    updateState { it.copy(fileDiffs = fileDiffMap.values.filter { d -> !d.isNoop }) }
                }
            }

            startActiveConversationStream(cleanId, startIndex)
        }
    }

    private fun startActiveConversationStream(cascadeId: String, startIndex: Int, backoffMs: Long = 1000L) {
        activeReconnectJob?.cancel()
        activeStreamHandle?.cancel()
        val ts = state.tunnelState
        if (!isForeground || !ts.isRunning || state.activeCascadeId != cascadeId) return

        activeStreamHandle = LsRpcClient.streamAgentStateUpdates(
            state = ts,
            cascadeId = cascadeId,
            startIndex = startIndex,
            onUpdate = { frame ->
                if (state.activeCascadeId != cascadeId) return@streamAgentStateUpdates
                applyAgentStateFrame(frame)
            },
            onError = {
                scheduleActiveReconnect(cascadeId, backoffMs)
            },
            onClosed = {
                scheduleActiveReconnect(cascadeId, backoffMs)
            }
        )
    }

    private fun scheduleActiveReconnect(cascadeId: String, currentBackoffMs: Long) {
        if (!isForeground || !state.tunnelState.isRunning || state.activeCascadeId != cascadeId) return
        activeReconnectJob?.cancel()
        activeReconnectJob = scope.launch {
            delay(currentBackoffMs)
            val resumeStart = oldestLoadedStepIndex.coerceAtLeast(0)
            startActiveConversationStream(cascadeId, resumeStart, (currentBackoffMs * 2L).coerceAtMost(15_000L))
        }
    }

    private fun applyAgentStateFrame(frame: LsAgentStateFrame) {
        synchronized(stepMap) {
            frame.steps.forEach { step ->
                stepMap[step.index] = step
                if (step.type.equals("CORTEX_STEP_TYPE_USER_INPUT", ignoreCase = true)) {
                    optimisticUserItem = null
                }
            }
        }
        if (frame.hasMainTrajectoryUpdate) {
            explicitWaitingSteps = frame.waitingSteps
        }

        var artifactsDirty = false
        if (frame.artifactUpdates.isNotEmpty() || frame.artifactTotalLength >= 0) {
            synchronized(artifactMap) {
                frame.artifactUpdates.forEach { (idx, snap) -> artifactMap[idx] = snap }
                if (frame.artifactTotalLength >= 0) {
                    artifactMap.keys.filter { it >= frame.artifactTotalLength }.forEach { artifactMap.remove(it) }
                }
            }
            artifactsDirty = true
        }

        var diffsDirty = false
        if (frame.fileDiffUpdates.isNotEmpty() || frame.fileDiffTotalLength >= 0) {
            synchronized(fileDiffMap) {
                frame.fileDiffUpdates.forEach { (idx, diff) -> fileDiffMap[idx] = diff }
                if (frame.fileDiffTotalLength >= 0) {
                    fileDiffMap.keys.filter { it >= frame.fileDiffTotalLength }.forEach { fileDiffMap.remove(it) }
                }
            }
            diffsDirty = true
        }

        var bgDirty = false
        if (frame.backgroundTaskUpdates.isNotEmpty() || frame.backgroundTaskTotalLength >= 0) {
            synchronized(bgTaskMap) {
                frame.backgroundTaskUpdates.forEach { (idx, task) -> bgTaskMap[idx] = task }
                if (frame.backgroundTaskTotalLength >= 0) {
                    bgTaskMap.keys.filter { it >= frame.backgroundTaskTotalLength }.forEach { bgTaskMap.remove(it) }
                }
            }
            bgDirty = true
        }

        var subDirty = false
        if (frame.subtrajectoryUpdates.isNotEmpty()) {
            synchronized(subMap) {
                frame.subtrajectoryUpdates.forEach { (subId, sub) ->
                    val prev = subMap[subId]
                    val mergedSteps = LinkedHashMap<Int, LsStep>()
                    prev?.steps?.let { mergedSteps.putAll(it) }
                    mergedSteps.putAll(sub.steps)
                    subMap[subId] = sub.copy(steps = mergedSteps)
                }
            }
            subDirty = true
        }

        val hasWaitingStepUpdate = frame.steps.any {
            it.status.equals("CORTEX_STEP_STATUS_WAITING", ignoreCase = true)
        }

        scope.launch(Dispatchers.Main) {
            if (state.activeCascadeId != frame.conversationId) return@launch
            updateState { cur ->
                val runningNow = when {
                    frame.fullyIdle -> false
                    frame.status.isNotBlank() -> {
                        val up = frame.status.uppercase()
                        up.contains("RUNNING") || up.contains("BUSY")
                    }
                    else -> cur.isRunning
                }
                cur.copy(
                    activeTrajectoryId = frame.trajectoryId.ifBlank { cur.activeTrajectoryId },
                    isRunning = runningNow,
                    artifacts = if (artifactsDirty) synchronized(artifactMap) { artifactMap.values.toList() } else cur.artifacts,
                    fileDiffs = if (diffsDirty) synchronized(fileDiffMap) { fileDiffMap.values.filter { !it.isNoop } } else cur.fileDiffs,
                    backgroundTasks = if (bgDirty) synchronized(bgTaskMap) { bgTaskMap.values.toList() } else cur.backgroundTasks,
                    subtrajectories = if (subDirty) synchronized(subMap) { subMap.values.toList() } else cur.subtrajectories
                )
            }
            if (frame.fullyIdle || frame.waitingSteps.isNotEmpty() || hasWaitingStepUpdate) {
                remapTimelineNow()
            } else {
                scheduleThrottledRemap()
            }
        }
    }

    private fun scheduleThrottledRemap() {
        if (mapThrottleJob?.isActive == true) return
        mapThrottleJob = scope.launch {
            delay(MAP_THROTTLE_MS)
            remapTimelineNow()
        }
    }

    private fun remapTimelineNow() {
        mapThrottleJob?.cancel()
        val cascadeId = state.activeCascadeId ?: return
        val trajId = state.activeTrajectoryId.ifBlank { cascadeId }
        val stepsCopy = synchronized(stepMap) { stepMap.values.toList() }
        val explicitCopy = explicitWaitingSteps
        val optimisticCopy = optimisticUserItem

        scope.launch(Dispatchers.Default) {
            val mapped = StepMapper.map(stepsCopy).toMutableList()
            if (optimisticCopy != null) mapped.add(optimisticCopy)
            val interactions = StepMapper.extractPendingInteractions(trajId, stepsCopy, explicitCopy)
            withContext(Dispatchers.Main) {
                if (state.activeCascadeId != cascadeId) return@withContext
                updateState { cur ->
                    cur.copy(
                        timelineItems = mapped,
                        pendingInteractions = interactions,
                        hasOlderSteps = oldestLoadedStepIndex > 0
                    )
                }
            }
        }
    }

    fun loadOlderSteps() {
        val cascadeId = state.activeCascadeId ?: return
        val ts = state.tunnelState
        if (!ts.isRunning || state.isLoadingOlder || oldestLoadedStepIndex <= 0) return

        val nextOffset = (oldestLoadedStepIndex - OLDER_PAGE_STEPS).coerceAtLeast(0)
        updateState { it.copy(isLoadingOlder = true) }
        scope.launch {
            LsRpcClient.getSteps(ts, cascadeId, nextOffset).onSuccess { page ->
                if (state.activeCascadeId != cascadeId) return@onSuccess
                synchronized(stepMap) {
                    page.steps.forEach { step ->
                        if (step.index < oldestLoadedStepIndex || !stepMap.containsKey(step.index)) {
                            stepMap[step.index] = step
                        }
                    }
                }
                oldestLoadedStepIndex = nextOffset
                updateState { it.copy(isLoadingOlder = false, hasOlderSteps = oldestLoadedStepIndex > 0) }
                remapTimelineNow()
            }.onFailure { err ->
                updateState { it.copy(isLoadingOlder = false) }
                onToast("加载更早记录失败：${err.message}")
            }
        }
    }

    // ================= COMPOSER & ACTIONS =================

    fun addComposerAttachment(att: ComposerAttachment) {
        updateState { cur ->
            cur.copy(composerAttachments = cur.composerAttachments + att)
        }
    }

    fun removeComposerAttachment(id: String) {
        updateState { cur ->
            cur.copy(composerAttachments = cur.composerAttachments.filterNot { it.id == id })
        }
    }

    fun sendMessage(rawText: String, onSent: () -> Unit = {}) {
        val text = rawText.trim()
        val attachments = state.composerAttachments
        if (text.isEmpty() && attachments.isEmpty()) return
        val ts = state.tunnelState
        if (!ts.isRunning) {
            onToast("隧道尚未连接，无法发送")
            return
        }

        val queueWhenIdle = state.activeCascadeId != null && state.isRunning
        val modelId = state.activeModelId
        val currentWs = state.activeWorkspacePath
        val currentProjectId = state.activeProjectId
        val selectedAgent = state.selectedNewChatAgent

        updateState { it.copy(composerAttachments = emptyList()) }
        onSent()

        scope.launch {
            var targetId = state.activeCascadeId
            if (targetId == null) {
                val envId = state.projects.firstOrNull { it.id == currentProjectId }
                    ?.environments
                    ?.firstOrNull { it.name == state.activeBranch }
                    ?.id
                    .orEmpty()
                val startRes = LsRpcClient.startCascade(
                    state = ts,
                    workspacePath = currentWs,
                    projectId = currentProjectId,
                    environmentId = envId,
                    agentScriptItem = selectedAgent?.rawItem
                )
                if (startRes.isFailure) {
                    updateState { it.copy(composerAttachments = attachments) }
                    onToast("创建会话失败：${startRes.exceptionOrNull()?.message}")
                    return@launch
                }
                targetId = startRes.getOrThrow()
                oldestLoadedStepIndex = 0
                optimisticUserItem = TimelineItem.User(
                    stepIndex = Int.MAX_VALUE - 1,
                    text = text,
                    time = "刚刚",
                    attachments = attachments.map { it.label },
                    isOptimistic = true
                )
                updateState {
                    it.copy(
                        activeCascadeId = targetId,
                        activeTitle = text.take(28).ifBlank { "新会话" },
                        isRunning = true,
                        timelineItems = listOfNotNull(optimisticUserItem)
                    )
                }
                startActiveConversationStream(targetId, 0)
            } else if (!queueWhenIdle) {
                optimisticUserItem = TimelineItem.User(
                    stepIndex = Int.MAX_VALUE - 1,
                    text = text,
                    time = "刚刚",
                    attachments = attachments.map { it.label },
                    isOptimistic = true
                )
                updateState { it.copy(isRunning = true) }
                remapTimelineNow()
            }

            val sendRes = LsRpcClient.sendUserCascadeMessage(
                state = ts,
                cascadeId = targetId,
                text = text,
                modelId = modelId,
                attachments = attachments,
                queueWhenIdle = queueWhenIdle
            )
            if (sendRes.isFailure) {
                optimisticUserItem = null
                remapTimelineNow()
                onToast("发送失败：${sendRes.exceptionOrNull()?.message}")
            } else if (queueWhenIdle) {
                onToast("已加入排队，将在当前步骤完成后自动发送")
            }
        }
    }

    fun stopGeneration() {
        val cascadeId = state.activeCascadeId ?: return
        val ts = state.tunnelState
        if (!ts.isRunning) return
        scope.launch {
            LsRpcClient.cancelCascadeInvocation(ts, cascadeId, killBackgroundTasks = false)
                .onSuccess { onToast("已发送停止信号") }
                .onFailure { onToast("停止失败：${it.message}") }
        }
    }

    fun submitInteraction(interaction: PendingInteraction, decision: InteractionDecision) {
        val cascadeId = state.activeCascadeId ?: return
        val ts = state.tunnelState
        if (!ts.isRunning) return
        scope.launch {
            LsRpcClient.handleCascadeUserInteraction(
                state = ts,
                cascadeId = cascadeId,
                trajectoryId = interaction.trajectoryId.ifBlank { state.activeTrajectoryId.ifBlank { cascadeId } },
                stepIndex = interaction.stepIndex,
                decision = decision
            ).onSuccess {
                updateState { cur ->
                    cur.copy(
                        pendingInteractions = cur.pendingInteractions.filterNot {
                            it.stepIndex == interaction.stepIndex
                        }
                    )
                }
            }.onFailure { err ->
                onToast("提交审批失败：${err.message}")
            }
        }
    }

    fun selectModelAndEffort(group: RemoteModelGroup, effort: String) {
        val normalizedEffort = if (group.hasMultipleEfforts && group.supportedEfforts.contains(effort)) {
            effort
        } else {
            group.defaultEffort
        }
        val modelId = group.modelIdForEffort(normalizedEffort)
        SecureConfigStore.saveSelectedModelId(context, modelId)
        SecureConfigStore.saveSelectedEffort(context, normalizedEffort)
        updateState {
            it.copy(
                selectedModelGroup = group,
                selectedEffort = normalizedEffort
            )
        }
        refreshSlashCommands()
    }

    fun selectAgentForNewChat(agent: LsAgentScriptItem?) {
        if (state.activeCascadeId != null) {
            startNewConversation()
        }
        updateState { it.copy(selectedNewChatAgent = agent) }
        onToast(if (agent == null) "已切换为默认智能体" else "已绑定智能体：${agent.name}")
    }

    fun updatePermissionPreset(preset: PermissionPreset) {
        val ts = state.tunnelState
        SecureConfigStore.saveSelectedPolicy(context, preset.rpcValue)
        updateState { it.copy(selectedPolicy = preset) }
        if (!ts.isRunning) return
        scope.launch {
            LsRpcClient.updatePermissionSettings(ts, preset).onFailure {
                onToast("同步全局策略失败：${it.message}")
            }
            state.activeCascadeId?.let { cid ->
                LsRpcClient.updateConversationAnnotations(ts, cid, permissionPreset = preset)
            }
        }
    }

    fun selectNewChatWorkspace(workspacePath: String, projectId: String, branch: String) {
        SecureConfigStore.saveSelectedWorkspace(context, workspacePath)
        SecureConfigStore.saveSelectedBranch(context, branch)
        updateState {
            it.copy(
                activeWorkspacePath = workspacePath,
                activeProjectId = projectId,
                activeBranch = branch.ifBlank { "main" }
            )
        }
        refreshSlashCommands()
    }

    fun toggleProjectSortOrder() {
        val next = !state.sortProjectsByName
        SecureConfigStore.saveProjectSortByName(context, next)
        updateState { it.copy(sortProjectsByName = next) }
    }

    fun addTrackedWorkspace(path: String) {
        val ts = state.tunnelState
        if (!ts.isRunning) return
        scope.launch {
            LsRpcClient.addTrackedWorkspace(ts, path).onSuccess {
                SecureConfigStore.addSavedWorkspace(context, path)
                onToast("已添加项目目录")
                bootstrapWorkspaceData(ts)
            }.onFailure { err ->
                onToast("添加项目失败：${err.message}")
            }
        }
    }

    fun togglePinConversation(cascadeId: String) {
        val ts = state.tunnelState
        if (!ts.isRunning) return
        val currentlyPinned = synchronized(summaryMap) { summaryMap[cascadeId]?.annotations?.pinned == true }
        scope.launch {
            LsRpcClient.updateConversationAnnotations(ts, cascadeId, pinned = !currentlyPinned)
                .onSuccess { onToast(if (!currentlyPinned) "已置顶会话" else "已取消置顶") }
                .onFailure { onToast("操作失败：${it.message}") }
        }
    }

    fun renameConversation(cascadeId: String, newTitle: String) {
        val clean = newTitle.trim()
        val ts = state.tunnelState
        if (clean.isEmpty() || !ts.isRunning) return
        scope.launch {
            LsRpcClient.updateConversationAnnotations(ts, cascadeId, title = clean)
                .onSuccess {
                    if (state.activeCascadeId == cascadeId) {
                        updateState { it.copy(activeTitle = clean) }
                    }
                    onToast("已重命名会话")
                }
                .onFailure { onToast("重命名失败：${it.message}") }
        }
    }

    fun deleteConversation(cascadeId: String) {
        val ts = state.tunnelState
        if (!ts.isRunning) return
        scope.launch {
            LsRpcClient.deleteCascadeTrajectory(ts, cascadeId).onSuccess {
                synchronized(summaryMap) { summaryMap.remove(cascadeId) }
                emitSummaryState()
                if (state.activeCascadeId == cascadeId) {
                    startNewConversation()
                }
                onToast("已删除会话")
            }.onFailure { onToast("删除失败：${it.message}") }
        }
    }

    suspend fun prepareRevertLastUserMessage(): Result<RevertPreparation> {
        val cascadeId = state.activeCascadeId
            ?: return Result.failure(IllegalStateException("当前没有活跃会话"))
        val ts = state.tunnelState
        val stepsCopy = synchronized(stepMap) { stepMap.values.toList() }
        val (userIdx, userText) = StepMapper.findLastUserStep(stepsCopy)
            ?: return Result.failure(IllegalStateException("当前加载范围内未找到可撤回的用户消息"))
        val targetIdx = StepMapper.computeRevertTargetIndex(userIdx)
            ?: return Result.success(
                RevertPreparation(
                    cascadeId = cascadeId,
                    isFirstMessage = true,
                    lastKeptStepIndex = -1,
                    prefillText = userText,
                    preview = LsRevertPreview(0, emptyList())
                )
            )
        val preview = LsRpcClient.getRevertPreview(ts, cascadeId, targetIdx)
            .getOrDefault(LsRevertPreview(0, emptyList()))
        return Result.success(
            RevertPreparation(
                cascadeId = cascadeId,
                isFirstMessage = false,
                lastKeptStepIndex = targetIdx,
                prefillText = userText,
                preview = preview
            )
        )
    }

    fun executeRevert(
        prep: RevertPreparation,
        conversationOnly: Boolean,
        onPrefillComposer: (String) -> Unit
    ) {
        if (prep.isFirstMessage) {
            onPrefillComposer(prep.prefillText)
            startNewConversation()
            onToast("第一条消息已填回输入框，可直接发起新会话")
            return
        }
        val ts = state.tunnelState
        scope.launch {
            LsRpcClient.revertToCascadeStep(
                state = ts,
                cascadeId = prep.cascadeId,
                lastKeptStepIndex = prep.lastKeptStepIndex,
                conversationOnly = conversationOnly
            ).onSuccess {
                synchronized(summaryMap) {
                    summaryMap[prep.cascadeId]?.let { existing ->
                        summaryMap[prep.cascadeId] = existing.copy(
                            stepCount = (prep.lastKeptStepIndex + 1).coerceAtLeast(0)
                        )
                    }
                }
                onPrefillComposer(prep.prefillText)
                openConversation(prep.cascadeId, silent = true)
                onToast(if (conversationOnly) "已撤回对话记录" else "已撤回对话并回滚代码改动")
            }.onFailure { err ->
                onToast("撤回失败：${err.message}")
            }
        }
    }

    fun stopBackgroundTask(task: LsBackgroundTask) {
        val ts = state.tunnelState
        if (!ts.isRunning || task.stepIndex < 0) return
        val cid = task.conversationId.ifBlank { state.activeCascadeId.orEmpty() }
        if (cid.isBlank()) return
        scope.launch {
            LsRpcClient.cancelCascadeSteps(ts, cid, listOf(task.stepIndex))
                .onSuccess {
                    onToast("已停止后台任务")
                    refreshBackgroundTasks()
                }
                .onFailure { onToast("停止任务失败：${it.message}") }
        }
    }

    fun switchPc(pcId: String) {
        scope.launch {
            stopAllStreams()
            AgyApiClient.clearSessionCookie()
            val updated = TunnelRepository.switchPc(context, pcId)
            if (updated.lastError != null) {
                onToast("切换电脑失败：${updated.lastError}")
                updateState { it.copy(tunnelState = updated, connectionError = updated.lastError) }
                return@launch
            }
            startNewConversation()
            onTunnelConnected(updated)
            val pcName = updated.pcs.firstOrNull { it.id == pcId }?.name ?: pcId
            onToast("已切换至 $pcName")
        }
    }

    fun pauseStreams() {
        isForeground = false
        stopAllStreams()
    }

    fun resumeStreams(refreshedTunnelState: TunnelState) {
        isForeground = true
        updateState { it.copy(tunnelState = refreshedTunnelState) }
        if (!refreshedTunnelState.isRunning) return
        scope.launch {
            val auth = AgyApiClient.establishSessionCookie(refreshedTunnelState, forceRefresh = false)
            if (auth.isFailure) {
                val retryAuth = AgyApiClient.establishSessionCookie(refreshedTunnelState, forceRefresh = true)
                if (retryAuth.isFailure) {
                    updateState { it.copy(connectionError = retryAuth.exceptionOrNull()?.message) }
                    return@launch
                }
            }
            updateState { it.copy(connectionError = null) }
            startSummaryStream()
            state.activeCascadeId?.let { cid ->
                startActiveConversationStream(cid, oldestLoadedStepIndex.coerceAtLeast(0))
            }
        }
    }

    fun destroy() {
        isForeground = false
        stopAllStreams()
        mapThrottleJob?.cancel()
    }

    private fun stopActiveStream() {
        activeReconnectJob?.cancel()
        activeStreamHandle?.cancel()
        activeStreamHandle = null
    }

    private fun stopAllStreams() {
        summaryReconnectJob?.cancel()
        summaryStreamHandle?.cancel()
        summaryStreamHandle = null
        stopActiveStream()
    }

    private fun updateState(transform: (WorkspaceUiState) -> WorkspaceUiState) {
        val next = transform(state)
        state = next
        if (scope.isActive) {
            onStateChanged(next)
        }
    }

    private fun TreeMap<Int, LsStep>.firstKeyOrNull(): Int? =
        if (isEmpty()) null else firstKey()

    data class RevertPreparation(
        val cascadeId: String,
        val isFirstMessage: Boolean,
        val lastKeptStepIndex: Int,
        val prefillText: String,
        val preview: LsRevertPreview
    )
}
