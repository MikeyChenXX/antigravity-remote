# Antigravity Android Direct ConnectRPC Wire Contract

- **Companion to**：[2026-11-19-android-redesign-direct-rpc-design.md](file:///d:/Antigravity远程/docs/superpowers/specs/2026-11-19-android-redesign-direct-rpc-design.md)
- **Source**：Decoded directly from local running Antigravity Language Server (`/main.js`, 101 `FileDescriptorProto`s, 377 `LanguageServerService` RPCs) and live-verified on 2026-11-19.
- **Service Prefix**：`/exa.language_server_pb.LanguageServerService/<MethodName>`
- **Unary Headers**：`Content-Type: application/json; charset=utf-8`, `Connect-Protocol-Version: 1`, `Origin: <base>`, `Cookie: agy_session=<token>`
- **Server-Stream Headers**：`Content-Type: application/connect+json`, `Connect-Protocol-Version: 1`, `Origin: <base>`, `Cookie: agy_session=<token>`, body = 5-byte envelope (`[flags=0, uint32BE len]` + UTF-8 JSON). Response frames: `flags & 0x01` = gzip, `flags & 0x02` = EndStream (`{ "error"?: { "code", "message" } }`).

---

## 1. Auth, User Status & Models

### 1.1 Native SSO Session (`/__agy/sso`)
- `GET <TunnelState.initialLoadUrl>` (`https://10.8.0.1/__agy/sso?ticket=...`), `instanceFollowRedirects = false`.
- Expected: `302 Found`, `Location: /?useWebSocket=true` (not `/__agy/login`), `Set-Cookie: agy_session=<token>; ...`.
- Store `agy_session=<token>` in memory and sync to `CookieManager`. On any `401`/`403` or `302 -> /__agy/login`, call `TunnelRepository.buildFreshLaunchUrl()` and re-run SSO once.

### 1.2 `GetAuthStatus` (Unary)
- REQ: `{}`
- RES: `{ "authResult": { "hasValidAuth": true } }`

### 1.3 `GetUserStatus` (Unary)
- REQ: `{}`
- RES:
```json
{
  "userStatus": {
    "email": "user@example.com",
    "planStatus": { "planInfo": { "planName": "Pro" } },
    "cascadeModelConfigData": {
      "clientModelConfigs": [
        {
          "label": "Gemini 4 Neon (XHigh)",
          "modelOrAlias": { "model": "MODEL_PLACEHOLDER_M535" },
          "disabled": false,
          "supportsImages": true,
          "isRecommended": false,
          "tagTitle": "New",
          "quotaInfo": { "remainingFraction": 0.93, "resetTime": "..." }
        }
      ]
    }
  }
}
```
- **Effort Parsing Rule**: Suffix regex `\\s*\\((Low|Medium|High|XHigh|Minimal|Thinking|Fast|Deep)\\)\\s*$`. Group by base label; store `modelIdByEffort: Map<String, String>` mapping normalized effort (`Low`/`Medium`/`High`/`XHigh`) → exact `modelOrAlias.model`. For single-entry models (e.g. `Orchestrator (Neon)`, `GPT-OSS 120B (Medium)`), `supportedEfforts.size <= 1` and the UI hides the effort selector.

### 1.4 `GetLocalUserInfo` (Unary)
- REQ: `{}`
- RES: `{ "username": "...", "homeDirUri": "file:///C:/Users/...", "machineType": "..." }`

---

## 2. Projects, Workspaces, Files & Conversations List

### 2.1 `ListProjects` & `ReadProjects` (Unary)
- `ListProjects` REQ: `{ "backend": "BACKEND_TYPE_LOCAL" }` -> RES: `{ "projectIds": ["uuid", ...] }`
- `ReadProjects` REQ: `{ "ids": ["uuid", ...] }` -> RES:
```json
{
  "projects": [
    {
      "id": "uuid",
      "name": "Antigravity远程",
      "archived": false,
      "sidecar": null,
      "projectResources": {
        "resources": [
          { "folderUri": "file:///d%3A/path" },
          { "gitFolder": { "folderUri": "file:///d%3A/repo", "defaultBranch": "main" } }
        ]
      },
      "environments": {
        "environments": [
          { "id": "env-uuid", "name": "branch_or_worktree_name", "resources": { "resources": [{ "folderUri": "..." }] } }
        ]
      },
      "projectConversations": { "conversations": [...] }
    }
  ]
}
```
- **Filter**: Exclude entries where `sidecar != null`, `archived == true`, or `id == "outside-of-project"`.

### 2.2 `AddTrackedWorkspace` (Unary)
- REQ: `{ "workspace": "d:\\path\\to\\dir" }` (or `file:///` URI) -> RES: `{}`

### 2.3 `ReadDir` & `FetchDirectoryContents` (Unary)
- `ReadDir` REQ: `{ "uri": "file:///d:/dir", "conversationId": "", "userInitiated": true }`
- `ReadDir` RES: `{ "entries": [{ "uri": "file:///...", "fileType": "FILE_TYPE_DIRECTORY" | "FILE_TYPE_FILE" | "FILE_TYPE_SYMLINK" }] }`
- `FetchDirectoryContents` REQ: `{ "directoryPath": "d:\\dir", "path": "d:\\dir" }` -> kept as fallback for raw Windows paths & `.git/refs/heads` branch scanning.

### 2.4 `ReadFile` & `WriteFile` (Unary)
- `ReadFile` REQ: `{ "uri": "file:///...", "conversationId": "<optional>", "userInitiated": true }`
- `ReadFile` RES: `{ "content": "<base64 bytes>", "language": "LANGUAGE_MARKDOWN", "truncated": false }`
- `WriteFile` REQ: `{ "uri": "file:///...", "content": "<base64 bytes>", "overwrite": true }` -> RES: `{}`

### 2.5 `SearchFiles` (Unary)
- REQ: `{ "query": "LsRpc", "workspaceUri": "file:///...", "maxResults": 20, "includeDirectories": false, "conversationId": "<optional>" }`
- RES: `{ "results": [{ "absoluteUri": "file:///...", "workspaceUrisToRelativePaths": { "<wsUri>": "rel/path.kt" } }] }`

### 2.6 `GetAllCascadeTrajectories` (Unary)
- REQ: `{ "excludeSubtrajectories": true }`
- RES: `{ "trajectorySummaries": { "<cascadeId>": CascadeTrajectorySummary } }`
- `CascadeTrajectorySummary` fields:
  - `summary` (string), `stepCount` (uint32), `lastModifiedTime` (RFC3339), `createdTime`, `trajectoryId`, `status` (`CASCADE_RUN_STATUS_IDLE | RUNNING | CANCELING | BUSY`), `notFullyIdle` (bool), `backgroundTaskCount` (uint32), `hasRunningSubagents` (bool)
  - `waitingSteps`: `[{ "step": Step, "stepIndex": uint32 }]`
  - `workspaces`: `[{ "workspaceFolderAbsoluteUri": "file:///...", "branchName": "main" }]`
  - `annotations`: `{ "title"?: string, "pinned"?: bool, "archived"?: bool, "markedAsUnread"?: bool, "permissionPreset"?: AgentPermissionPreset }`
  - `trajectoryMetadata`: `{ "projectId"?: string, "environmentId"?: string, "parentConversationId"?: string, "workspaceUris"?: [string] }`

### 2.7 `JetboxSubscribeToSummaries` (Server Stream — Real-time Global Sidebar Sync)
- REQ: `{ "backend": "BACKEND_TYPE_LOCAL" }`
- RES frames: `{ "updates": { "<cascadeId>": CascadeTrajectorySummary }, "deletes": ["<cascadeId>"] }`
- Merge `updates` by key into local summary map; remove any ID in `deletes`. Reconnect with exponential backoff (1s → 2s → 4s → max 15s) while app is foregrounded.

### 2.8 `SearchConversations` (Unary)
- REQ: `{ "query": "...", "limit": 20 }`
- RES: `{ "results": [{ "cascadeId": "...", "title": "...", "workspaceName": "...", "snippet": "...", "lastModifiedTime": "...", "needsAttention": false, "archived": false }] }`

---

## 3. Conversation Lifecycle, Streaming & Interactions

### 3.1 `StartCascade` (Unary)
- Standard conversation REQ:
```json
{
  "source": "CORTEX_TRAJECTORY_SOURCE_INTERACTIVE_CASCADE",
  "workspaceUris": ["file:///d:/Antigravity%E8%BF%9C%E7%A8%8B"],
  "projectEnvConfig": { "projectId": "<optional>", "environmentId": "<optional>" },
  "agentScriptItem": { "...optional verbatim object from GetAgentScripts..." }
}
```
- Side Question REQ:
```json
{
  "source": "CORTEX_TRAJECTORY_SOURCE_INTERACTIVE_CASCADE",
  "trajectoryType": "CORTEX_TRAJECTORY_TYPE_SIDE_QUESTION",
  "parentConversationId": "<activeCascadeId>",
  "workspaceUris": ["file:///..."]
}
```
- RES: `{ "cascadeId": "<uuid>" }`

### 3.2 `SendUserCascadeMessage` (Unary)
- REQ:
```json
{
  "cascadeId": "<uuid>",
  "items": [
    { "text": "用户消息正文" },
    { "item": { "file": { "absoluteUri": "file:///d:/path/file.kt" } } }
  ],
  "images": [
    { "base64Data": "<raw base64 no data: prefix>", "mimeType": "image/jpeg", "caption": "photo.jpg" }
  ],
  "artifactComments": [
    { "artifactUri": "file:///.../plan.md", "fullFile": {}, "comment": "批注说明" }
  ],
  "cascadeConfig": {
    "plannerConfig": {
      "conversational": { "agenticMode": true },
      "requestedModel": { "model": "MODEL_PLACEHOLDER_M535" }
    }
  },
  "deliveryStrategy": "MESSAGE_DELIVERY_STRATEGY_WHEN_IDLE"
}
```
- Omit `images`, `artifactComments`, and `deliveryStrategy` when unused (only pass `deliveryStrategy: "MESSAGE_DELIVERY_STRATEGY_WHEN_IDLE"` when sending a queued follow-up while agent status is `RUNNING`).
- RES: `{}`

### 3.3 `GetCascadeTrajectorySteps` (Unary)
- REQ: `{ "cascadeId": "<uuid>", "stepOffset": 0 }`
- RES: `{ "steps": [ Step, ... ] }`

### 3.4 `StreamAgentStateUpdates` (Server Stream)
- REQ:
```json
{
  "conversationId": "<cascadeId>",
  "subscriberId": "<random-uuid>",
  "disableRehydration": true,
  "initialStepsPageBounds": { "startIndex": 0 }
}
```
- RES frame: `{ "update": AgentStateUpdate }` where `AgentStateUpdate` contains:
  - `conversationId`, `trajectoryId` (store this `trajectoryId` — required for `HandleCascadeUserInteraction`!)
  - `status` (`CASCADE_RUN_STATUS_*`), `fullyIdle` (bool)
  - `mainTrajectoryUpdate`:
    - `stepsUpdate`: `{ "indices": [uint32], "steps": [Step] }` — indexed patch into `TreeMap<Int, LsStep>`
    - `waitingSteps`: `[{ "step": Step, "stepIndex": uint32 }]`
  - `subtrajectoryUpdates`: map `{ "<subId>": TrajectoryUpdate }` (each entry has `status`, `fullyIdle`, `stepsUpdate`, `metadata`)
  - `artifactSnapshotsUpdate`: `{ "indices": [uint32], "artifactSnapshots": [ArtifactSnapshot], "totalLength": uint32 }` — indexed upsert into `TreeMap<Int, ArtifactSnapshot>`, trim keys `>= totalLength` when `totalLength > 0`
  - `trajectoryFileDiffsUpdate`: `{ "indices": [uint32], "trajectoryFileDiffs": [TrajectoryFileDiff], "totalLength": uint32 }` — indexed upsert + trim
  - `backgroundTasksUpdate`: `{ "indices": [uint32], "backgroundTasks": [BackgroundTask], "totalLength": uint32 }` — indexed upsert + trim

### 3.5 `HandleCascadeUserInteraction` (Unary — Live Verified!)
- **Detection**: Scan BOTH `mainTrajectoryUpdate.waitingSteps` AND merged `TreeMap<Int, LsStep>` for any step with `status == "CORTEX_STEP_STATUS_WAITING"` and non-null `requestedInteraction`.
- **Incoming `Step.requestedInteraction` oneofs**:
  - `permission`: `{ "resource": { "action": "command|file|...", "target": "..." }, "actionDescription"?: "...", "reason"?: "...", "shellName"?: "...", "suggestedPersistPattern"?: "..." }`
  - `askQuestion`: `{ "questions": [{ "question": "...", "isMultiSelect": false, "options": [{ "id": "...", "text": "..." }] }] }`
  - `runCommand`: `{}` (command line is in `step.runCommand` or `step.generic.args`)
  - `filePermission`: `{ "absolutePathUri": "file:///...", "isDirectory": false }`
  - `approvalInteraction`: `{}` (plan/artifact approval)
  - `mcp`: `{}` (server/tool in `step.mcpTool`)
  - `elicitation`: `{ "serverName": "...", "mode": "...", "message": "...", "url": "..." }`
- **Outgoing REQ**:
```json
{
  "cascadeId": "<uuid>",
  "interaction": {
    "trajectoryId": "<trajectoryId from AgentStateUpdate or summary, fallback cascadeId>",
    "stepIndex": 4,
    // EXACTLY ONE of the following matching the incoming requestedInteraction key:
    "permission": { "allow": true, "scope": "PERMISSION_SCOPE_ONCE | PERMISSION_SCOPE_CONVERSATION | PERMISSION_SCOPE_WORKSPACE", "userDenyInstruction": "" },
    "askQuestion": {
      "responses": [{
        "question": "...",
        "options": [{ "id": "...", "text": "..." }],
        "isMultiSelect": false,
        "selectedOptionIds": ["opt-id"],
        "writeInResponse": ""
      }],
      "cancelled": false
    },
    "runCommand": { "confirm": true, "proposedCommandLine": "...", "submittedCommandLine": "..." },
    "filePermission": { "allow": true, "scope": "PERMISSION_SCOPE_ONCE", "absolutePathUri": "file:///..." },
    "approvalInteraction": { "confirm": true },
    "mcp": { "confirm": true }
  }
}
```
- RES: `{}`

### 3.6 `CancelCascadeInvocation` & `CancelCascadeSteps` (Unary)
- `CancelCascadeInvocation` REQ: `{ "cascadeId": "<uuid>", "killBackgroundTasks": false }` -> RES: `{}`
- `CancelCascadeSteps` REQ: `{ "cascadeId": "<uuid>", "stepIndices": [97] }` -> RES: `{}` (used to stop a running background task!)

### 3.7 `GetRevertPreview` & `RevertToCascadeStep` (Unary — Live Verified!)
- `GetRevertPreview` REQ: `{ "cascadeId": "<uuid>", "stepIndex": <lastKeptStepIndex> }` -> RES: `{ "codeEditPreviews": [...] }`
- `RevertToCascadeStep` REQ: `{ "cascadeId": "<uuid>", "stepIndex": <lastKeptStepIndex>, "conversationOnly": true | false }` -> RES: `{}`
- **Live-verified boundary**: `stepIndex` is **inclusive of kept steps** (`0..stepIndex` are preserved; steps `> stepIndex` are removed). To undo a `USER_INPUT` step at index `k`, pass `stepIndex = k - 1` (for `k > 0`). If `k == 0`, prefill the user text into composer and offer starting a new conversation instead.

### 3.8 `UpdateConversationAnnotations` (Unary — Live Verified!)
- REQ:
```json
{
  "cascadeId": "<uuid>",
  "annotations": {
    "title": "新标题",
    "pinned": true,
    "archived": false,
    "markedAsUnread": false,
    "permissionPreset": "AGENT_PERMISSION_PRESET_AUTO"
  },
  "mergeAnnotations": true
}
```
- Include ONLY the fields being changed; protobuf optional bools (`pinned`, `archived`, `markedAsUnread`) explicitly serialize `false` when present in `annotations` and clear the flag under `mergeAnnotations: true`.
- RES: `{}`

### 3.9 `DeleteCascadeTrajectory` & `ConvertTrajectoryToMarkdown` (Unary)
- `DeleteCascadeTrajectory` REQ: `{ "cascadeId": "<uuid>" }` -> RES: `{}`
- `ConvertTrajectoryToMarkdown` REQ: `{ "conversationId": "<uuid>" }` -> RES: `{ "markdown": "..." }`

---

## 4. Permissions, Slash Commands, Customizations & Engineering Tools

### 4.1 `GetPermissionSettings` & `UpdatePermissionSettings` (Unary)
- `GetPermissionSettings` REQ: `{}` -> RES: `{ "globalPreset": "AGENT_PERMISSION_PRESET_AUTO | REQUEST_REVIEW | TURBO", "globalArtifactReviewMode": "..." }`
- `UpdatePermissionSettings` REQ: `{ "preset": "AGENT_PERMISSION_PRESET_AUTO | AGENT_PERMISSION_PRESET_REQUEST_REVIEW | AGENT_PERMISSION_PRESET_TURBO" }` -> RES: `{}`

### 4.2 `GetSlashCommands` (Unary — Live Verified!)
- REQ: `{ "workspaceUris": ["file:///..."], "cascadeConfig": { "plannerConfig": { "requestedModel": { "model": "<activeModelEnum>" } } } }`
- RES: `{ "commands": [{ "info": { "name": "plan", "displayName": "..." }, "title": "...", "description": "..." }] }`

### 4.3 `GetArtifactSnapshots` & `GetTrajectoryFileDiffs` (Unary)
- `GetArtifactSnapshots` REQ: `{ "cascadeId": "<uuid>" }` -> RES: `{ "artifactSnapshots": [{ "artifactName": "...", "artifactAbsoluteUri": "file:///...", "content": "...", "artifactMetadata": { "summary": "...", "userFacing": true } }] }`
- `GetTrajectoryFileDiffs` REQ: `{ "conversationId": "<uuid>" }` -> RES: `{ "diffs": [{ "uri": "file:///...", "originalContent": "...", "modifiedContent": "...", "isArtifactFile": false, "isNoop": false }] }`

### 4.4 Terminals & Background Tasks (Unary + Stream — Live Verified!)
- `ListTerminals` REQ: `{ "conversationId": "<optional>", "workspaceUri": "<optional>" }` -> RES: `{ "terminals": [{ "terminalId", "pid", "title", "cwd", "workspaceUri" }] }`
- `CreateTerminal` REQ: `{ "workspaceUri": "file:///...", "conversationId": "<optional>" }` -> RES: `{ "terminal": { "terminalId", "pid", "title", ... } }`
- `StreamTerminalOutput` (Server Stream) REQ: `{ "terminalId": "<uuid>" }` -> RES frames: `{ "output": "<base64 bytes>", "exitCode"?: int32, "title"?: "...", "cwd"?: "..." }`
- `SendTerminalInput` REQ: `{ "terminalId": "<uuid>", "inputStreamId": "<per-session-uuid>", "inputOffset": "<cumulative bytes sent so far as string>", "input": "<base64 bytes>" }` -> RES: `{ "ackedOffset": "..." }`
- `CloseTerminal` REQ: `{ "terminalId": "<uuid>" }` -> RES: `{}`
- `ListBackgroundTasks` REQ: `{}` -> RES: `{ "tasks": [{ "conversationId": "...", "task": { "taskId", "toolName", "toolSummary", "description", "stepIndex", "logUri", "isDaemon" } }] }`

### 4.5 Customizations (`GetAllRules`, `GetAllSkills`, `GetAllWorkflows`, `GetAllPlugins`, `GetMcpServerStates`, `ToggleMcpServer`, `GetAgentScripts`)
- `GetAllRules` REQ: `{ "workspaceUris": [...] }` -> RES: `{ "memories": [{ "memoryId", "title", "absolutePath", "discoveryCategory", "textMemory": { "content": "..." } }] }`
- `GetAllSkills` REQ: `{ "workspaceUris": [...] }` -> RES: `{ "skills": [{ "path", "name", "displayName", "description", "content", "pluginName", "isBuiltin" }] }`
- `GetAllWorkflows` REQ: `{ "workspaceUris": [...] }` -> RES: `{ "workflows": [{ "path", "name", "description", "content" }] }`
- `GetAllPlugins` REQ: `{ "workspaceUris": [...] }` -> RES: `{ "plugins": [{ "name", "displayName", "description", "disabled", "version", "isBuiltin", "authRequired", "isAuthenticated" }] }`
- `GetMcpServerStates` REQ: `{}` -> RES: `{ "states": [{ "spec": { "serverName", "disabled", "pluginName" }, "status": "MCP_SERVER_STATUS_READY|ERROR|PENDING", "error": "", "tools": [...] }] }`
- `ToggleMcpServer` REQ: `{ "serverName": "...", "enabled": true }` -> RES: `{}`
- `GetAgentScripts` REQ: `{ "workspaceUris": [...] }` -> RES: `{ "agentScripts": [AgentScriptItem], "agentCustomizations": [{ "path", "agent": AgentScriptItem, "isGlobal", "isBuiltin" }] }`

### 4.6 Automations & Sidecars (`GetSidecars`, `ManageSidecar`, `GetSidecarLogs`)
- `GetSidecars` REQ: `{}` -> RES: `{ "sidecars": [{ "sidecarId", "status": "SIDECAR_STATUS_RUNNING|...", "webPort": int, "baseUrl": "...", "pluginPath": "...", "config": { "displayName", "description", "hasWebUi": bool, "restartPolicy", "mode": ... } }] }`
  - **Automations filter**: `!config.hasWebUi && pluginPath.isBlank()`
  - **Web Sidecars filter**: `config.hasWebUi || webPort > 0`
- `ManageSidecar` REQ: `{ "sidecarId": "...", "action": "SIDECAR_ACTION_ENABLE | SIDECAR_ACTION_DISABLE | SIDECAR_ACTION_RESTART | SIDECAR_ACTION_RUN_NOW" }` -> RES: `{}`
- `GetSidecarLogs` (Server Stream) REQ: `{ "sidecarId": "...", "tailLines": 200 }` -> RES frames: `{ "logs": "..." }`

---

## 5. `agy-server` HTTP APIs (Retained from `AgyApiClient.kt`)
- `POST /__agy/api/upload?uploadId=...&chunkIndex=...&totalChunks=...&chunkOffset=...&fileName=...&projectPath=...` (4 MiB chunked multipart upload)
- `GET /__agy/api/rules/read?path=...` & `POST /__agy/api/rules/save` (fallback alongside ConnectRPC `ReadFile`/`WriteFile`)
- `GET /__agy/api/signin/status`, `POST /__agy/api/signin/begin`, `POST /__agy/api/signin/complete`, `POST /__agy/api/oauth-callback`
- `POST /__agy/api/loopback-fetch`
- On-demand WebView only: `/__agy/signin` & `/__agy/sidecar/<port>/`
