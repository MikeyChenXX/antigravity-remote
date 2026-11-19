# Antigravity Android 客户端 UI 重设计与全直连 ConnectRPC 架构设计

- **日期**：2026-11-19
- **分支**：`codex/android-session-viewer-poc`
- **状态**：待评审确认（已完成全量后端接口实测验证）

---

## 1. 背景与目标（Intent & Why）

现有 Android 客户端（`MainActivity.kt` 4,646 行 + `AgyWebBridge.kt` 2,658 行）存在三类核心问题：

1. **交互层级混乱、按钮拥挤**：顶栏同时塞入 5 个控件（抽屉、标题、电脑节点胶囊、辅助面板、更多），标题与 `⋯` 动作重复；左侧栏把搜索框与新建按钮挤在一行，却把「自动化 / 扩展配置 / 设置」压成底部三个等宽灰胶囊；底部输入栏单行挤入 7 个按钮，且新建会话上下文条漂浮在外。
2. **视觉不够精致**：大面积高饱和亮蓝（`#2563EB`）胶囊按钮、外层白卡片包裹每条 AI 回复、以及大量字符符号替代图标（`☰` `◫` `⋯` `▸` `▾`），与 PC 端 Antigravity 克制的石墨中性风格落差明显。
3. **底层 WebView DOM 抓取脆弱**：依赖隐藏的 1080dp 桌面 WebView（`HeadlessDesktopWebContainer`）通过 JS 注入爬 React Fiber/DOM 并模拟点击。实测 `agy-remote-cli.exe doctor` 已出现 9 处前端补丁失配（含 `mobile-new-conversation-button`），前端每次升级都会破坏手机端功能。

Codex 在提交 `9179475` 中验证了只读直连 ConnectRPC 查看器（`PhaseOneActivity` + `LsRpcClient` + `StepMapper` + `MarkdownView`）。本设计在此基础上，**彻底移除隐藏 WebView 与 DOM 抓取桥接**，将整套 Android 客户端重做为 **PC 端 Antigravity 视觉与交互风格 + 100% 原生直连 ConnectRPC / `/__agy/api/*`** 的完整客户端。

---

## 2. 目标、非目标与反目标

### 目标（Goals）
- **交互层级对齐 PC 端 Antigravity**：3 区精简顶栏、PC 同构一级/二级左侧边栏、4 控件双层嵌套输入区、职责分明的辅助面板（`◫`）与会话菜单（`⋮`）。
- **视觉与字体对齐 PC 端 Antigravity**：石墨冷中性配色、浅灰融合用户气泡、去卡片化对话流、默认折叠为单行轻摘要的工具/思考步骤、统一 1.75dp 矢量线图标，以及与 PC 端一致的 **Inter** 正文字体 + **JetBrains Mono** 代码字体。
- **全量原生接口直连（方案 B）**：移除 `HeadlessDesktopWebContainer` 与 `AgyWebBridge`，通过 WireGuard SOCKS5 隧道直接完成 `/__agy/sso` 会话建权与全部读写/流式/审批/终端/Diff/产物/自定义配置 ConnectRPC。
- **模块化代码结构**：拆分原 4,646 行单文件 `MainActivity.kt`，将 Codex 的 `PhaseOneActivity` 能力合并为主界面。

### 非目标（Non-Goals）
- 不修改 PC 端 `desktop/agy-server-src`、中继端 `relay/agy-coord` 或 `ios-app/`。
- 不引入 Jetpack Compose 重写全套 UI 依赖（继续沿用 AndroidX View / `RecyclerView` / `VectorDrawable`，保证现有 GitHub Actions 构建链稳定、包体可控）。
- 本轮不接入云端企业版专属 RPC（如 `ListTriggers` 云端触发器）及语音转写/播报（`StreamAudioTranscription` / `StartNarration`）。

### 反目标（Anti-Goals）
- 禁止高饱和亮蓝胶囊满屏、重投影和大块彩色审批卡片。
- 禁止使用 Unicode 字符代替功能图标（`☰` `◫` `⋯` `▸` `▾` `✕`）。
- 禁止给每条 AI 文本回复套厚重外框卡片。
- 禁止后台常驻隐藏 WebView 抓取 DOM 或模拟点击。
- 禁止依赖 Google Play Services / Google Fonts 在线下载字体（国内无 GMS 机型必须离线正常显示）。

---

## 3. 技术约束与环境事实

1. **网络与鉴权链路**：所有请求经进程内 `TunnelCore.aar`（`wireguard-go` netstack）暴露的本地 `127.0.0.1:<socksPort>` SOCKS5 代理发往 `https://10.8.0.1`（信任内置/配置的自定义根 CA），由 PC 端 `agy-server` 验证 `agy_session` Cookie 并自动向本机 Language Server 注入 `Host: 127.0.0.1` 与 `x-codeium-csrf-token`。
2. **离线字体约束**：PC 端 Antigravity 实测 CSS 定义为 `--font-sans: "Inter", ...` 与 `--font-mono: ui-monospace, ...`。Android 端将开源 OFL 字体文件（Inter Regular/Medium/SemiBold/Bold 与 JetBrains Mono Regular/Medium）内置于 `res/font/`，零网络依赖。
3. **构建与验证环境**：当前 Windows 工作机未安装 JDK / Android SDK / `TunnelCore.aar`，APK 编译与签名由 [.github/workflows/build-android.yml](file:///d:/Antigravity远程/.github/workflows/build-android.yml) 完成；同时保持核心协议解析/映射逻辑（`StepMapper`、JSON 解析、状态转换）为纯 Kotlin 无 Android 强耦合代码，并在合并前通过静态检查与 CI Release 构建验证。

---

## 4. 方案对比与选定结论

| 方案 | 核心做法 | 主要权衡 | 结论 |
|---|---|---|---|
| 方案 A：读直连 + 写操作薄桥接 | 读链路走 ConnectRPC，写操作与审批继续保留瘦身后的隐藏 WebView 桥接 | 实现快、零字段猜测风险，但仍常驻隐藏 WebView 且持续受 Web 前端改版破坏 | 放弃 |
| **方案 B：全量纯直连 ConnectRPC（已选）** | 彻底移除隐藏 WebView 与 `AgyWebBridge`；原生完成 `/__agy/sso` 换 Cookie，所有读写/流式/审批/终端/Diff/产物/自定义配置直调 ConnectRPC 与 `/__agy/api/*`（仅 Google OAuth 与 Web UI Sidecar 按需弹临时 WebView） | 架构最干净、启动最快、内存最低、不受 Web DOM 改版影响；前提是所有写/审批接口经实测跑通 | **用户选定，且全部核心接口已实测通过** |
| 方案 C：PC 端 `agy-server` 增加聚合 REST 层 | 在 Go 服务端封装 `/__agy/api/v1/*` 供移动端调用 | 长期利于双端复用，但需同步改版并重发 PC 端二进制，周期过长 | 放弃 |

---

## 5. 实测验证通过的接口清单与协议契约（方案 B 核心依据）

已从本机运行中的 Antigravity Language Server（`/main.js` 内嵌 101 份 `FileDescriptorProto`，377 个 `LanguageServerService` 方法）解码精确 Protobuf-JSON schema，并对运行中 LS 完成端到端实测（含创建临时会话 → 发消息 → 流式收帧 → 真实命令待授权审批放行 → 撤回边界验证 → 删会话，以及全局摘要流与真实终端输入输出回显）。

> **完整字段级协议契约**（所有请求/响应字段名、`oneof` 键名、枚举值与增量合并语义）见配套文档：[2026-11-19-android-direct-rpc-wire-contract.md](file:///d:/Antigravity远程/docs/superpowers/specs/2026-11-19-android-direct-rpc-wire-contract.md)。

### 5.1 认证与会话 Cookie（去 WebView 建权）
- **原链路**：由隐藏 WebView 加载 `https://10.8.0.1/__agy/sso?ticket=<e2e_hmac>` 获取 `agy_session`。
- **新链路**：`AgySessionAuth.establishSession(state)` 直接通过 SOCKS5 发 `GET <initialLoadUrl>`（`instanceFollowRedirects = false`），解析响应头 `Set-Cookie` 提取 `agy_session=...`，同时存入内存缓存与 `CookieManager`（供按需打开的 OAuth / Sidecar WebView 复用）。
- **自动续期**：若任一 ConnectRPC 或 `/__agy/api/*` 返回 `401`、`403` 或 `302 -> /__agy/login`，自动通过 `TunnelRepository.buildFreshLaunchUrl()` 重新签发单次 SSO 票据换取新 Cookie 并重试一次请求。

### 5.2 ConnectRPC 接口契约与实测关键结论（均已在本地 LS 实测通过）

| 能力域 | ConnectRPC 方法 | 实测关键请求/响应约定与注意事项 |
|---|---|---|
| 认证/模型/用户 | `GetAuthStatus`、`GetUserStatus`、`GetLocalUserInfo`、`GetAvailableModels` | `GetUserStatus` 返回 `email`、`planStatus.planInfo.planName`、`cascadeModelConfigData.clientModelConfigs[]`；每个 config 含 `label`（如 `"Gemini 4 Neon (XHigh)"`）、`modelOrAlias.model`（精确 `Model` 枚举名，如 `"MODEL_PLACEHOLDER_M535"`）、`supportsImages`、`quotaInfo.remainingFraction`、`tagTitle`。<br>**实测结论**：思考强度支持 **`Low` / `Medium` / `High` / `XHigh`**（低/中/高/极高），**完全由选择对应的 `modelOrAlias.model` 枚举值编码**；分组保存 `modelIdByEffort: Map<String, String>`；对于单变体模型（如 `Orchestrator (Neon)`、`GPT-OSS 120B (Medium)`）隐藏思考强度切换条，不再伪造 Low/Medium/High。 |
| 项目与工作区 | `ListProjects`、`ReadProjects`、`AddTrackedWorkspace`、`ReadDir`、`FetchDirectoryContents` | `ListProjects(backend="BACKEND_TYPE_LOCAL")` + `ReadProjects(ids)` 返回项目列表。**关键过滤**：排除 `sidecar != null`、`archived == true` 与 `id == "outside-of-project"`；真实项目目录取 `projectResources.resources[*].gitFolder.folderUri` 或 `folderUri`，分支取 `environments.environments[*].name` 并结合 `.git/refs/heads` 扫描补齐。 |
| 全局会话列表与实时同步 | `GetAllCascadeTrajectories`、`JetboxSubscribeToSummaries`、`SearchConversations` | 首次启动拉取 `GetAllCascadeTrajectories(excludeSubtrajectories=true)`，同时开启单条常驻 `JetboxSubscribeToSummaries(backend="BACKEND_TYPE_LOCAL")` 实时流（实测推送全量 `updates` 与 `deletes`，断线按 1s→15s 指数退避重连），驱动侧边栏 2×2 运行动画点与跨会话待审批红点。 |
| 新建与发消息 | `StartCascade`、`SendUserCascadeMessage` | `StartCascade` 传 `{ source: "CORTEX_TRAJECTORY_SOURCE_INTERACTIVE_CASCADE", workspaceUris, projectEnvConfig?, agentScriptItem? }` 返回 `{ cascadeId }`。<br>`SendUserCascadeMessage` 传 `{ cascadeId, items, images?, artifactComments?, cascadeConfig: { plannerConfig: { conversational: { agenticMode: true }, requestedModel: { model } } }, deliveryStrategy? }`。<br>**图片与文件分工 `[设计裁定]`**：若当前模型 `supportsImages == true`，相册/拍照图片在端侧缩放重压缩（最长边 ≤ 1920px、JPEG 85%、≤ 1.5MB）后走 `images: [{ base64Data, mimeType, caption }]`；普通文件或不支持图片的模型走 `/__agy/api/upload` 分块上传并附 `items: [{ item: { file: { absoluteUri } } }]`。 |
| 历史分页与实时流 | `GetCascadeTrajectorySteps`、`StreamAgentStateUpdates` | 首次打开加载尾部 `36` 步并立即开启 `StreamAgentStateUpdates`（`application/connect+json` 5 字节帧 + gzip），合并 `mainTrajectoryUpdate.stepsUpdate`、`artifactSnapshotsUpdate`、`trajectoryFileDiffsUpdate`、`backgroundTasksUpdate`、`subtrajectoryUpdates`、`status`/`fullyIdle` 与 `trajectoryId`。 |
| 停止/撤回/管理 | `CancelCascadeInvocation`、`CancelCascadeSteps`、`GetRevertPreview`、`RevertToCascadeStep`、`UpdateConversationAnnotations`、`DeleteCascadeTrajectory`、`ConvertTrajectoryToMarkdown` | **重命名 / 置顶 / 归档 / 已读 / 会话级策略** 全部走 `UpdateConversationAnnotations({ cascadeId, annotations: {...}, mergeAnnotations: true })`（与 PC 端双向同步）。<br>**撤回边界实测结论**：`RevertToCascadeStep` 的 `stepIndex` 为**保留的最后一步**（`0..stepIndex` 保留，之后步骤删除），故撤回位于 `k` 的用户消息须传 `stepIndex = k - 1`（`k == 0` 时直接将文本填回输入框并提示新建会话）。撤回前先调 `GetRevertPreview` 弹出确认框，默认推荐「仅撤回对话记录（`conversationOnly: true`）」，若有代码变更则提供「同时回滚文件改动（`conversationOnly: false`）」选项 `[设计裁定]`。 |
| **审批交互闭环** | `HandleCascadeUserInteraction` | **实测关键发现**：待授权步骤实时到达在 `StreamAgentStateUpdates` 的 `mainTrajectoryUpdate.stepsUpdate.steps[i]` 中（`status == "CORTEX_STEP_STATUS_WAITING"` 且含 `requestedInteraction`），须同时扫描 `waitingSteps` 与步骤表。回传 `{ cascadeId, interaction: { trajectoryId, stepIndex, permission \| runCommand \| askQuestion \| filePermission \| approvalInteraction \| mcp \| elicitation } }`。 |
| 执行策略 | `GetPermissionSettings`、`UpdatePermissionSettings` | 全局策略枚举：`AGENT_PERMISSION_PRESET_AUTO`（自动）、`AGENT_PERMISSION_PRESET_REQUEST_REVIEW`（确认）、`AGENT_PERMISSION_PRESET_TURBO`（极速）。切换时同步更新全局策略与当前活跃会话 `annotations.permissionPreset`。 |
| 斜杠指令与文件检索 | `GetSlashCommands`、`SearchFiles` | **实测关键发现**：`GetSlashCommands` 必须携带 `cascadeConfig.plannerConfig.requestedModel.model`（已实测返回 53 条真实指令）。`SearchFiles(query, workspaceUri, maxResults)` 驱动 `@` 文件引用搜索。 |
| 产物与源码查看 | `GetArtifactSnapshots`、`ReadFile`、`WriteFile`、`ReadDir` | `GetArtifactSnapshots(cascadeId)` 返回会话产物列表；若 `content` 为空或浏览源码文件时调用 `ReadFile(uri, conversationId, userInitiated=true)` 并 Base64 解码。 |
| 代码变更审阅 | `GetTrajectoryFileDiffs`、`GetTurnDiff` | 实测 `GetVersionControlState` 在本地 standalone LS 返回 `{}`，而 `GetTrajectoryFileDiffs(conversationId)` 稳定返回所有改动文件的 `uri`、`originalContent`、`modifiedContent`、`isArtifactFile`。原生 Diff 审阅器以 `GetTrajectoryFileDiffs` 为数据源计算 Unified Diff 着色展示。 |
| 桌面实时终端与后台任务 | `ListTerminals`、`CreateTerminal`、`StreamTerminalOutput`、`SendTerminalInput`、`CloseTerminal`、`ListBackgroundTasks` | **实测关键发现**：`SendTerminalInput` 必须携带会话级 `inputStreamId`（UUID）、按累计发送字节数递增的 `inputOffset`（字符串）及 Base64 `input`；已实测 `echo AGY_TERM_OK` 完整回显。后台任务 `ListBackgroundTasks` 返回的 `task.logUri` 直接走 `ReadFile` 读日志，停止任务走 `CancelCascadeSteps({ cascadeId: conversationId, stepIndices: [task.stepIndex] })`。 |
| 自定义配置 | `GetAllRules`、`GetAllSkills`、`GetAllWorkflows`、`GetAllPlugins`、`GetMcpServerStates`、`ToggleMcpServer`、`GetAgentScripts` | **规则读写 `[设计裁定]`**：为避免受 `agy-server` 单工作区 `allowedRoots` 403 限制，多项目用户规则统一走 ConnectRPC `ReadFile` / `WriteFile`（失败时回退 `/__agy/api/rules/{read,save}`），`builtin`/`plugins` 来源规则只读；技能/工作流/插件为只读阅览，MCP 支持启停开关（`ToggleMcpServer`）。<br>**自定义智能体 `[设计裁定]`**：移除旧版硬编码 `builtinAgents`，完全以 `GetAgentScripts` 返回项为准；智能体在 `StartCascade` 绑定，已有会话内仅只读显示当前智能体，切换智能体将新建会话。 |
| 自动化与本地服务预览 | `GetSidecars`、`ManageSidecar`、`GetSidecarLogs` | **实测关键发现**：本地 `ListTriggers` 返回 501 `unimplemented`；PC 端「自动化」来自 `GetSidecars` 中 `!config.hasWebUi && pluginPath.isBlank()` 的条目，通过 `ManageSidecar`（`ENABLE/DISABLE/RESTART/RUN_NOW`）启停与 `GetSidecarLogs` 看日志；带 Web UI 的 sidecar 通过按需 WebView 打开 `/__agy/sidecar/<port>/`，手动端口探测走 `/__agy/api/loopback-fetch`。 |
| 旁路临时追问 | `StartCascade`（`SIDE_QUESTION`）+ `SendUserCascadeMessage` + `StreamAgentStateUpdates` | 在辅助面板内创建 `trajectoryType = "CORTEX_TRAJECTORY_TYPE_SIDE_QUESTION"`、`parentConversationId = activeCascadeId` 的轻量子会话，在底部 Sheet 内独立流式问答。 |
| 附件上传与远程 Google 授权 | `/__agy/api/upload`、`/__agy/api/signin/*`、`/__agy/api/oauth-callback` | 保留 4MB 分块上传与远程 OAuth 流程。 |
| 深链路由 `[设计裁定]` | `agy://c/<cascadeId>`、`agy://settings` | 「复制深链」统一生成与 Web / iOS 兼容的 `agy://c/<cascadeId>`；入站 Intent 同时兼容解析 `agy://c/<id>`、`agy://conversation/<id>` 与 `agy://settings`（未完成连接前缓存 `pendingCascadeId`，建连后直达）。 |

---

## 6. UI 与交互规范（已与用户原型确认）

视觉与交互严格遵循已确认原型 [antigravity-android-redesign-preview.html](file:///C:/Users/陈荐锘/.gemini/antigravity/brain/3595c31e-5863-4a0c-b951-98380c1eb293/antigravity-android-redesign-preview.html) 及用户补充要求：

### 6.1 视觉令牌与字体系统
- **色板（PC Antigravity 浅色石墨中性）**：
  - 壳体/侧边栏/输入外框：`#ECEDF2`（`agy_shell`）
  - 主画布/底部弹层底色：`#F7F8FA`（`agy_canvas`）
  - 抬升表面（输入内卡、新建会话按钮、弹层条目）：`#FFFFFF`（`agy_surface`）
  - 浅灰融合面（用户气泡、行内芯片、折叠条悬停）：`#EFF0F4`（`agy_surface_subtle`）
  - 细描边：`#171C202E`（`1dp`，`agy_border`）、强调描边：`#291C202E`（`agy_border_strong`）
  - 文字：`#1E212B`（主墨）、`#4B5263`（次墨）、`#848B9C`（弱化/时间戳）
  - 主操作按钮与角标：`#34394A`（深石墨，`agy_graphite`），白字 `#FFFFFF`
  - 行内代码芯片：底 `#EBEDF5`、字 `#434966`
  - 语义点缀（克制低饱和）：在线绿 `#16A34A` / `#15803D`、待审批琥珀 `#B45309`、停止/危险红 `#DC2626`、Diff 增行 `#166534` on `#1A16A34A`、Diff 删行 `#991B1B` on `#17DC2626`
- **用户气泡**：用户已确认采用 **浅灰融合风格**（`#EFF0F4` 底 + `1dp` 细描边 + `#1E212B` 深色文字，靠右圆角 `18dp`/`6dp`）。
- **字体**：在 `res/font/` 内置 **Inter**（400/500/600/700）与 **JetBrains Mono**（400/500），通过 `AgyTheme` / `AgyTypography` 统一应用于 XML 主题与动态 View（中文字符自然回退系统黑体，西文/数字/代码与 PC 端保持完全一致，数字开启 `tnum` 等宽对齐）。
- **图标**：全部使用 1.75dp 描边 `VectorDrawable`（`ic_panel_left`, `ic_panel_right`, `ic_more_vert`, `ic_search`, `ic_plus`, `ic_clock`, `ic_sliders`, `ic_folder`, `ic_folder_plus`, `ic_sort`, `ic_branch`, `ic_shield`, `ic_arrow_up`, `ic_chevron_right`, `ic_chevron_down`, `ic_chevron_left`, `ic_settings`, `ic_monitor`, `ic_terminal`, `ic_file_code`, `ic_file_text`, `ic_diff`, `ic_chat_side`, `ic_check`, `ic_close`, `ic_copy`, `ic_refresh`），零 Unicode 符号凑数。

### 6.2 页面结构与一级/二级导航分层
1. **登录页（Screen 1）**：沿用 v3 零信任 3 步连接流（`TunnelRepository.loginAccount` + 可折叠协调服务器设置），换肤为 PC Antigravity 石墨浅色风格（去蓝底按钮，改深石墨主按钮）。
2. **主工作区（Screen 2）**：
   - **顶栏（3 区）**：左 `[◧ 侧栏]`（有**其他非当前会话**待审批时右上角亮琥珀点，当前会话直接通过底部审批浮卡提示 `[设计裁定]`）· 中 `[单行标题 + 项目·分支细灰副标题]` · 右 `[⋮ 会话操作]` `[◫ 辅助面板]`（带产物+后台任务数字角标）。电脑节点状态**移出顶栏**；仅当目标 PC 离线或连接中断时，在顶栏下方滑出轻提示条（含「重试」与「切换电脑」）。
   - **对话中区**：
     - 新对话空态：居中浮雕 Antigravity 标志 + `"今天准备构建什么？"` + 当前绑定工作区/分支提示 + 2~3 条极简快捷启动语。
     - 活跃对话流：原生 `RecyclerView`（`TimelineAdapter`），支持顶部「查看更早记录」分页（`GetCascadeTrajectorySteps`）、会话内查找高亮跳转、底部 2×2 脉冲点运行状态行。
     - AI 正文直接排版在 `#F7F8FA` 画布上，升级 `MarkdownView` 支持真实多列 `TableLayout` 表格（可横向滑动）、紫灰行内代码芯片、代码块复制、图片/链接展示；思考过程、读文件、改代码 Diff、终端命令、MCP、系统消息默认折叠为一行轻摘要，点击平滑展开查看高亮 Unified Diff 或完整输出与复制全文。
   - **审批浮卡（粘附输入框上方）**：干净白底细边卡，支持命令/工具权限（拒绝 / 允许本次 / 当前会话允许 / 始终允许）、提问单选/多选+自定义输入、计划确认、文件权限与远程 Google OAuth 授权。
   - **底部双层嵌套输入区（4 控件）**：
     - 外层 `#ECEDF2` 托盘：新建会话时顶部集成 `[📁 项目 ▾]` `[⎇ 分支 ▾]` 与右侧 `[🖥 目标电脑]` 图标；已有会话时自动收起顶条。
     - 内层白卡：多行输入框 + 底部仅 4 个控件：`[+]`（弹底部面板：相册/拍照/文件/剪贴板 + `@` 实时文件搜索 + `/` 真实斜杠指令，同时保留输入 `@` 或 `/` 自动唤起）、`[模型 · 强度 ▾]`（底部面板选思考强度/真实模型配额/自定义智能体）、`[🛡 策略 ▾]`（自动/确认/极速）、深石墨圆 `[↑]`。**运行中追问行为 `[设计裁定]`**：生成中输入框为空时主按钮显示白底红方块 `[■]` 停止；输入框有内容时并排显示紧凑 `[■]` 停止与 `[↑]` 排队发送（传 `deliveryStrategy = "MESSAGE_DELIVERY_STRATEGY_WHEN_IDLE"`），与 PC 端保持一致。
3. **左侧边栏抽屉（`EdgeDrawerLayout`，支持边缘右滑）**：
   - **一级视图**：顶部 `Antigravity` 字标 + `[🔍 搜索]`（展开输入并合并本地过滤 + `SearchConversations`）+ `[◧ 收起]` → 通栏白底 `+ 新建会话` 卡片 → 一级平铺行 `自动化 ›`、`自定义配置 ›` → `项目` 分组（排序 + 添加目录；每个项目可折叠、右侧 `+` 在该项目下新建会话；子会话展示标题、`⎇ branch`、相对时间或 2×2 运行中动画点/琥珀待审批点）→ `独立对话` 分组（右侧 `+`）→ 底部固定单行 `[● 电脑名 · 状态]` + `[⚙ 设置]`。
   - **二级滑入视图（带 `‹ 返回`）**：
     - `自动化`：展示本机后台/定时自动化（`GetSidecars`），支持启停/重启（`ManageSidecar`）、查看日志（`GetSidecarLogs`）与快捷发起 `/schedule`。
     - `自定义配置`：分组展示 **规则**（`GetAllRules`，用户规则点击进入原生编辑保存，`builtin`/`plugins` 只读）、**技能**（`GetAllSkills`，只读阅览）、**工作流**（`GetAllWorkflows`，只读阅览）、**插件与 MCP**（`GetAllPlugins`、`GetMcpServerStates` 含启停开关 `ToggleMcpServer`）、**智能体**（`GetAgentScripts`）。
4. **辅助面板（`◫` 底部弹层，对应官方 `mobile-side-panel.png`）**：
   - 顶部搜索框 + 5 项工程入口：`代码变更审阅`（原生 Diff 视图）、`查看源码文件`（原生目录+代码阅览器）、`桌面实时终端`（原生流式终端交互 Sheet）、`本地端口预览`（Sidecar Web UI 列表 + 手动端口 `loopback-fetch`）、`旁路临时追问`（原生子会话轻对话 Sheet）。
   - 分区列表：`产物文档`（点击打开原生标签式 Markdown 阅览器，支持表格、复制与整篇文档「挂入批注」`ArtifactComment(fullFile={})` `[设计裁定]`）、`子智能体`（`subtrajectoryUpdates` / `GetAgentTeamMetadata`，点击复用 `TimelineAdapter` 打开只读子时间线 `[设计裁定]`）、`后台任务`（`ListBackgroundTasks`，支持点击 `ReadFile(logUri)` 查看日志与 `[■]` 调用 `CancelCascadeSteps` 停止）。
5. **会话操作菜单（`⋮` 底部弹层）**：会话内查找、导出 Markdown 全文（原生预览/复制/系统分享）、置顶/取消置顶、重命名、撤回上一条消息重编、复制 `agy://` 深链、删除此会话（二次确认）。
6. **目标电脑与连接设置弹层（侧栏底部入口）**：多 PC 列表切换（切换后自动重建 SSO Cookie 并全量刷新）、桌面端 Google 账号授权状态与远程 OAuth、手动刷新同步、退出登录。

---

## 7. Android 代码模块化架构

彻底拆除 `HeadlessDesktopWebContainer.kt`、`AgyWebBridge.kt`、`PhaseOneActivity.kt` 与 `PhaseOneAdapters.kt`（其成熟能力全部吸收重组），按职责划分为清晰模块（包名保持 `com.jiannuoc.antigravityremote`）：

- **数据与协议层**：
  - `TunnelRepository.kt`：保留并补充 `buildFreshLaunchUrl()`（无副作用重新生成单次 SSO 票据）。
  - `SecureConfigStore.kt`：保留加密凭据、已保存工作区/规则路径与上次选中模型/策略偏好。
  - `AgyApiClient.kt`：重构为纯原生 HTTP 网关，内置 `establishSessionCookie()`、自动 401/302 SSO 续期重试，并保留上传/规则/登录/OAuth/loopback 接口。
  - `LsRpcClient.kt`：完整 ConnectRPC 客户端（Unary + Connect 5 字节流式 framing/gzip），覆盖第 5 节全部实测接口。
  - `LsModels.kt`：统一数据模型（项目、会话摘要、步骤、时间线条目、待审批交互、产物、Diff、终端、规则/技能/插件/MCP/自动化）。
- **状态与映射层**：
  - `StepMapper.kt`：升级映射所有常见 `CortexStepType`、思考耗时、高亮 Diff、产物引用、以及从 `CORTEX_STEP_STATUS_WAITING` 提取结构化 `PendingInteraction`。
  - `WorkspaceController.kt`：集中管理会话列表、项目树、活跃会话分页与实时流（250ms 后台线程映射节流）、乐观发送、审批队列与全局状态回调，避免生命周期泄漏。
- **界面与组件层**：
  - `AgyStyle.kt`：统一字体（Inter / JetBrains Mono）、色板、圆角与通用组件构造辅助。
  - `MarkdownView.kt`：升级为支持真表格、紫灰行内代码芯片、代码块复制、Diff 着色、以及查找关键字高亮。
  - `TimelineAdapter.kt`：PC 风格对话流 `RecyclerView.Adapter`（浅灰用户气泡、去框 AI 正文、折叠式步骤行、展开 Diff/终端卡片）。
  - `DrawerController.kt`：一级/二级左侧边栏与 `EdgeDrawerLayout` 交互。
  - `ApprovalDockView.kt`：全类型审批浮卡（`permission` / `runCommand` / `filePermission` / `askQuestion` / `approvalInteraction` / `mcp` / `oauth`）。
  - `AuxPaneSheets.kt`：辅助面板、原生产物阅览器、原生 Diff 审阅器、远程文件浏览器、原生实时终端 Sheet、旁路追问 Sheet、本地端口预览 Sheet。
  - `ComposerAndSettingsSheets.kt`：模型/强度/智能体选择、策略选择、`+` 附件/`@`/`/` 面板、项目/分支选择、会话操作菜单、电脑切换与设置面板。
  - `DedicatedWebSheet.kt`：按需打开的轻量临时 WebView Sheet，**仅**用于 `/__agy/signin` 网页授权与 `/__agy/sidecar/<port>/` Web UI 预览。
  - `MainActivity.kt`：精简为顶层生命周期与组件组装协调器（目标 < 650 行）。

---

## 8. 交由实现阶段自行敲定的细节（Left to the Builder）

- 具体的 Kotlin 数据类字段命名、Diff 算法（LCS/Myers 行级 Diff 实现细节）、ANSI 转义码清理正则、以及单测桩数据构造。
- Inter / JetBrains Mono TTF 字体子集或标准权重文件的获取方式（从官方 OFL 发行包拉取并放入 `res/font/`，附 LICENSE 声明）。
- 列表局部刷新优化（如 `DiffUtil` Payload、流式输出时保持已展开项不闪烁、滚动锚定阈值）。
- 长输出与大文件保护阈值（如代码/终端输出超长截断预览 + 复制全文）。
