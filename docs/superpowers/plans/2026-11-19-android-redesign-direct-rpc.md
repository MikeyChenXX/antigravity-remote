# Antigravity Android UI Redesign & Direct ConnectRPC Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Completely redesign the Android client UI to match PC Antigravity's Graphite aesthetic (Inter + JetBrains Mono offline fonts, soft-grey blended user bubbles, unboxed AI prose, 3-zone top bar, Level-1/Level-2 drawer, 4-control 2-layer composer) and migrate 100% of read/write/streaming/approval/terminal/diff/customization features to direct ConnectRPC + `/__agy/api/*`, removing the hidden 1080dp WebView and JS DOM bridge.

**Architecture:** Clean layered Kotlin + AndroidX View architecture (`com.jiannuoc.antigravityremote`) over the existing `TunnelCore.aar` WireGuard SOCKS5 tunnel. `AgyApiClient` handles native `/__agy/sso` cookie establishment and auto-reauth retry; `LsRpcClient` speaks unary and 5-byte framed ConnectRPC streams; `StepMapper` maps steps, pending approvals, unified diffs, and revert boundaries as pure testable logic; `WorkspaceController` coordinates active/global streams and state; modular UI controllers (`TimelineAdapter`, `MarkdownView`, `DrawerController`, `ApprovalDockView`, `AuxPaneSheets`, `ComposerAndSettingsSheets`, `DedicatedWebSheet`) assemble inside a lean `MainActivity` (< 650 lines).

**Tech Stack:** Kotlin 1.9+, AndroidX View / `RecyclerView` / `Material3` / `VectorDrawable`, `org.json`, `kotlinx-coroutines-android`, `TunnelCore.aar` (WireGuard SOCKS5), OFL Inter & JetBrains Mono bundled TTF fonts, JUnit 4 + `org.json` JVM unit tests.

**Spec:** [2026-11-19-android-redesign-direct-rpc-design.md](file:///d:/Antigravity远程/docs/superpowers/specs/2026-11-19-android-redesign-direct-rpc-design.md) and [2026-11-19-android-direct-rpc-wire-contract.md](file:///d:/Antigravity远程/docs/superpowers/specs/2026-11-19-android-direct-rpc-wire-contract.md)

## Global Constraints

- Target ONLY `android-app/`; do NOT modify `desktop/agy-server-src`, `relay/agy-coord`, or `ios-app/`.
- Keep AndroidX View / `RecyclerView` / `VectorDrawable` (no Jetpack Compose migration).
- Offline-bundled OFL fonts (`Inter` 400/500/600/700 + `JetBrains Mono` 400/500) in `res/font/`; zero GMS / Google Fonts Downloadable Fonts dependency.
- PC Antigravity Light Graphite palette: shell `#ECEDF2`, canvas `#F7F8FA`, surface `#FFFFFF`, soft-grey user bubble `#EFF0F4` + hairline border, primary action `#34394A`; zero residual `#2563EB` blue primary accents.
- Zero Unicode substitute icons (`☰`, `◫`, `⋯`, `▸`, `▾`, `✕`) in UI chrome; use 1.75dp `VectorDrawable` icons.
- Zero persistent background/headless WebView (`HeadlessDesktopWebContainer.kt` and `AgyWebBridge.kt` MUST be deleted); `DedicatedWebSheet` is created strictly on-demand for `/__agy/signin` and `/__agy/sidecar/<port>/` and destroyed on dismiss.
- Local Windows host lacks JDK / Android SDK / `TunnelCore.aar`; release APK build & JVM JUnit execution run in `.github/workflows/build-android.yml`. Every task MUST verify via automated Node/Python static integrity checks + syntax/resource/contract validation, and JVM JUnit tests are added so CI runs them.

## Review Focus

1. **Approval detection on empty `waitingSteps`**: `StreamAgentStateUpdates` frequently delivers waiting approvals only inside `mainTrajectoryUpdate.stepsUpdate.steps[i]` (`status == "CORTEX_STEP_STATUS_WAITING"` + `requestedInteraction`), with `waitingSteps` omitted or empty — `StepMapper.extractPendingInteractions` MUST scan both and deduplicate by `stepIndex`.
2. **Revert off-by-one & `k == 0` guard**: `RevertToCascadeStep` keeps `0..stepIndex` inclusive; undoing a user message at `k` MUST pass `k - 1`, and `k == 0` MUST NOT call `RevertToCascadeStep(-1)` (prefills composer and offers new chat instead).
3. **SSO session expiry & concurrent 401/302 recovery**: If `agy_session` expires mid-session or after PC switch, `AgyApiClient` MUST synchronize re-auth (`Mutex`), issue a fresh single-use SSO ticket via `TunnelRepository.buildFreshLaunchUrl()`, update both memory cache and `CookieManager`, and retry the failed request once without infinite loops.
4. **Windows file URI roundtrip with Chinese characters & spaces**: `fileUriToPath` and `pathToFileUri` MUST handle `file:///d%3A/Antigravity%E8%BF%9C%E7%A8%8B/foo bar.kt`, UNC paths, and POSIX paths cleanly without depending on `android.net.Uri` in pure logic.
5. **Single-variant models & `XHigh` effort**: `parseModelConfigArray` MUST parse `XHigh` (`MODEL_PLACEHOLDER_M535`), store exact `modelIdByEffort`, preserve `supportsImages`, and leave single-variant models (`Orchestrator (Neon)`, `GPT-OSS 120B (Medium)`) with `supportedEfforts.size <= 1` so UI hides the effort strip instead of fabricating `Low/Medium/High`.

---

### Task 1: Offline Typography, Graphite Design Tokens, Vector Icons & Clean Layout

**Files:**
- Create: `android-app/app/src/main/res/font/inter_regular.ttf`, `inter_medium.ttf`, `inter_semibold.ttf`, `inter_bold.ttf`, `jetbrains_mono_regular.ttf`, `jetbrains_mono_medium.ttf`, `inter_sans.xml`, `jetbrains_mono.xml`
- Create: `android-app/app/src/main/assets/licenses/FONTS_OFL.txt`
- Create: 1.75dp `VectorDrawable` icons (`ic_*.xml`) and Graphite shape drawables (`bg_*.xml`) in `android-app/app/src/main/res/drawable/`
- Modify: `android-app/app/src/main/res/values/colors.xml`, `themes.xml`, `strings.xml`
- Modify: `android-app/app/src/main/res/layout/activity_main.xml`
- Modify: `android-app/app/src/main/AndroidManifest.xml` (remove `PhaseOneActivity`)
- Modify: `android-app/app/build.gradle.kts` (add JUnit + `org.json` test deps)
- Delete: obsolete blue/heavy legacy drawables in `res/drawable/`
- Create: `android-app/scripts/verify-android-integrity.mjs` (static XML, font header, resource-ref, banned-token, and wire-contract checker)

**Interfaces:**
- Produces: Resource IDs `R.color.agy_*`, `R.font.inter_sans`, `R.font.jetbrains_mono`, `R.drawable.ic_*`, `R.drawable.bg_*`, and all layout view IDs in `activity_main.xml` consumed by `MainActivity`, `DrawerController`, `ApprovalDockView`, `TimelineAdapter`, `AuxPaneSheets`, `ComposerAndSettingsSheets`, and `AgyStyle`.

- [ ] **Step 1: Download official OFL Inter v4.1 and JetBrains Mono v2.304 static TTFs + OFL licenses into `res/font/` and `assets/licenses/FONTS_OFL.txt`, create font-family XMLs**
- [ ] **Step 2: Create `android-app/scripts/verify-android-integrity.mjs` checking valid TTF magic headers, XML well-formedness, zero `#2563EB` in colors/drawables, zero missing `R.*` refs, zero deleted-class refs, and zero banned Unicode icons**
- [ ] **Step 3: Run integrity script to confirm current repo fails on legacy `#2563EB` colors & missing new resources (RED)**
- [ ] **Step 4: Replace `colors.xml`, `themes.xml`, `strings.xml`, `AndroidManifest.xml`, `build.gradle.kts`, create all Graphite `bg_*.xml` & 1.75dp `ic_*.xml` drawables, delete legacy drawables, and write the new `activity_main.xml`**
- [ ] **Step 5: Run `node android-app/scripts/verify-android-integrity.mjs --phase=resources` and confirm PASS**
- [ ] **Step 6: Commit**

---

### Task 2: Unified Protocol Models, Native SSO Gateway & Complete ConnectRPC Client

**Files:**
- Modify: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/TunnelRepository.kt` (add `buildFreshLaunchUrl`)
- Modify: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/SecureConfigStore.kt` (add model/effort/preset/workspace preferences)
- Create: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/LsModels.kt`
- Modify: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/AgyApiClient.kt`
- Modify: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/LsRpcClient.kt`
- Create: `android-app/app/src/test/java/com/jiannuoc/antigravityremote/ProtocolAndModelsTest.kt`

**Interfaces:**
- Consumes: `TunnelRepository`, `TunnelState`, `SecureConfigStore`
- Produces:
  - `TunnelRepository.buildFreshLaunchUrl(pcId: String = ""): String`
  - `AgyApiClient.establishSessionCookie(state: TunnelState, forceRefresh: Boolean = false): Result<String>`, `clearSessionCookie()`, `callConnectRpc(state, method, bodyObj)`, `openAuthenticatedConnection(state, method, pathAndQuery)`, `parseModelConfigArray(arr)`, `fileUriToPath(raw)`, `pathToFileUri(path)`, `parseDeepLink(rawUri)`, `formatDeepLink(cascadeId)`, plus `/__agy/api/*` upload/rules/signin/oauth/loopback methods
  - `LsRpcClient`: all unary & streaming ConnectRPC methods from the wire contract (`getAuthStatus`, `getUserStatus`, `getLocalUserInfo`, `listProjects`, `readProjects`, `addTrackedWorkspace`, `readDir`, `fetchDirectoryContents`, `readFile`, `writeFile`, `searchFiles`, `listConversations`, `subscribeToSummaries`, `searchConversations`, `startCascade`, `startSideQuestion`, `sendUserCascadeMessage`, `getSteps`, `streamAgentStateUpdates`, `handleCascadeUserInteraction`, `cancelCascadeInvocation`, `cancelCascadeSteps`, `getRevertPreview`, `revertToCascadeStep`, `updateConversationAnnotations`, `deleteCascadeTrajectory`, `convertToMarkdown`, `getPermissionSettings`, `updatePermissionSettings`, `getSlashCommands`, `getArtifactSnapshots`, `getTrajectoryFileDiffs`, `listBackgroundTasks`, `listTerminals`, `createTerminal`, `streamTerminalOutput`, `sendTerminalInput`, `closeTerminal`, `getAllRules`, `getAllSkills`, `getAllWorkflows`, `getAllPlugins`, `getMcpServerStates`, `toggleMcpServer`, `getAgentScripts`, `getSidecars`, `manageSidecar`, `streamSidecarLogs`)

- [ ] **Step 1: Write `ProtocolAndModelsTest.kt` covering all Review Focus cases (model `XHigh` + single-variant + `supportsImages`, Windows/Chinese URI roundtrip, deep-link parsing, project filtering, Connect 5-byte framing + gzip + EndStream error)**
- [ ] **Step 2: Implement `TunnelRepository.buildFreshLaunchUrl`, `SecureConfigStore` preference helpers, `LsModels.kt`, refactored `AgyApiClient.kt`, and expanded `LsRpcClient.kt`**
- [ ] **Step 3: Run `node android-app/scripts/verify-android-integrity.mjs --phase=protocol` verifying every ConnectRPC method name against `proto_surface.json` and checking Kotlin syntax/balanced delimiters**
- [ ] **Step 4: Commit**

---

### Task 3: StepMapper Upgrade & WorkspaceController State Coordinator

**Files:**
- Modify: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/StepMapper.kt`
- Create: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/WorkspaceController.kt`
- Modify: `android-app/app/src/test/java/com/jiannuoc/antigravityremote/ProtocolAndModelsTest.kt` (add `StepMapper` tests for approval extraction with empty `waitingSteps`, revert `k-1` and `k==0`, unified diff generation, ANSI stripping)

**Interfaces:**
- Consumes: `LsModels.kt`, `LsRpcClient`, `AgyApiClient`, `TunnelRepository`, `SecureConfigStore`
- Produces:
  - `StepMapper.map(steps)`, `extractPendingInteractions(trajectoryId, steps, explicitWaitingSteps)`, `computeUnifiedDiff(original, modified)`, `stripAnsi(raw)`, `findLastUserStep(steps)`, `computeRevertTargetIndex(userStepIndex)`, `formatRelativeTime(isoTime, nowMs)`
  - `WorkspaceController(context, scope, listener)`: single owner of global summary stream (`JetboxSubscribeToSummaries`), active conversation stream (`StreamAgentStateUpdates`), 250ms throttled mapping, pagination, projects/branches, models/effort/policy/agents/slash-commands, send/queue/stop/revert/approve/rename/pin/delete actions, and lifecycle pause/resume.

- [ ] **Step 1: Add `StepMapper` tests (empty `waitingSteps` approval detection, revert `k-1` & `k==0`, LCS unified diff, ANSI stripping) to `ProtocolAndModelsTest.kt`**
- [ ] **Step 2: Upgrade `StepMapper.kt` and implement `WorkspaceController.kt`**
- [ ] **Step 3: Verify via `node android-app/scripts/verify-android-integrity.mjs --phase=domain`**
- [ ] **Step 4: Commit**

---

### Task 4: Graphite Typography/Style Helpers, Upgraded MarkdownView & TimelineAdapter

**Files:**
- Create: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/AgyStyle.kt`
- Modify: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/MarkdownView.kt`
- Create: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/TimelineAdapter.kt`

**Interfaces:**
- Consumes: `R.font.*`, `R.color.*`, `R.drawable.*`, `TimelineItem` from `LsModels.kt`
- Produces:
  - `AgyStyle`: `interRegular/Medium/SemiBold/Bold(context)`, `monoRegular/Medium(context)`, `applyTnum(tv)`, `iconView(...)`, `createPill(...)`, `createDivider(...)`, `prepareInlineImage(context, uri): Result<PreparedInlineImage>` (resize `<= 1920px`, JPEG compress `<= 1.5MB`, EXIF-aware)
  - `MarkdownView.setMarkdown(text, forceExpanded, highlightQuery)` with real scrollable `TableLayout`, lavender inline code chips (`#EBEDF5`/`#434966`), Diff coloring, copy button, keyword highlight
  - `TimelineAdapter(onCopyText, onOpenArtifactUri)` with `submitItems(items, highlightQuery)`, soft-grey user bubble, unboxed AI prose, collapsed single-line steps preserving expanded IDs across streaming frames

- [ ] **Step 1: Implement `AgyStyle.kt`, upgrade `MarkdownView.kt`, and create `TimelineAdapter.kt`**
- [ ] **Step 2: Verify resource references & Kotlin consistency via `node android-app/scripts/verify-android-integrity.mjs --phase=ui-core`**
- [ ] **Step 3: Commit**

---

### Task 5: DrawerController (Level-1 & Level-2), ApprovalDockView & DedicatedWebSheet

**Files:**
- Create: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/DrawerController.kt`
- Create: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/ApprovalDockView.kt`
- Create: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/DedicatedWebSheet.kt`

**Interfaces:**
- Consumes: `WorkspaceController`, `AgyStyle`, `EdgeDrawerLayout`, `LsModels.kt`, `TunnelRepository`, `AgyApiClient`, `LsRpcClient`
- Produces:
  - `DrawerController`: renders Level-1 (`+ 新建会话`, `自动化 ›`, `自定义配置 ›`, collapsible `项目` groups with sort/add/branch/2×2 running pulse/amber waiting dot, `独立对话`, bottom `[● PC名 · 状态]` + `[⚙]`) and Level-2 (`自动化` via `GetSidecars`/`ManageSidecar`/`GetSidecarLogs`, `自定义配置` with Rules editor, Skills, Workflows, Plugins & toggleable MCP, Agents from `GetAgentScripts`)
  - `ApprovalDockView`: binds `List<PendingInteraction>` + OAuth sign-in banner, submits structured `InteractionDecision` back to `WorkspaceController`
  - `DedicatedWebSheet.show(activity, state, title, pathOrUrl, onDismiss)` — ephemeral on-demand WebView ONLY for `/__agy/signin` and `/__agy/sidecar/<port>/`

- [ ] **Step 1: Implement `DrawerController.kt`, `ApprovalDockView.kt`, and `DedicatedWebSheet.kt`**
- [ ] **Step 2: Verify via `node android-app/scripts/verify-android-integrity.mjs --phase=chrome`**
- [ ] **Step 3: Commit**

---

### Task 6: Auxiliary Pane Engineering Sheets & Composer/Settings Sheets

**Files:**
- Create: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/AuxPaneSheets.kt`
- Create: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/ComposerAndSettingsSheets.kt`

**Interfaces:**
- Consumes: `WorkspaceController`, `AgyStyle`, `MarkdownView`, `TimelineAdapter`, `DedicatedWebSheet`, `LsModels.kt`, `StepMapper`
- Produces:
  - `AuxPaneSheets`: `showAuxPane(...)`, `showDiffReviewer(...)`, `showFileBrowser(...)`, `showArtifactReader(...)` (tabbed reader + whole-doc `ArtifactComment(fullFile={})` chip), `showLiveTerminal(...)` (full `CreateTerminal`/`StreamTerminalOutput`/`SendTerminalInput` UUID+byte-offset/`CloseTerminal`), `showPortPreview(...)`, `showSideQuestion(...)`, `showSubagentTimeline(...)`, `showBackgroundTaskLog(...)`
  - `ComposerAndSettingsSheets`: `showPlusMenu(...)` (media/file/clipboard + `@` live `SearchFiles` + `/` live `GetSlashCommands`), `showModelAndEffortSheet(...)` (hides effort bar when `<= 1` variant; supports `XHigh`; agent bound on new chat & read-only in active chat), `showPermissionPolicySheet(...)`, `showProjectBranchSheet(...)`, `showAddWorkspaceBrowser(...)`, `showConversationActionsSheet(...)` (find, export Markdown, pin, rename, revert with `GetRevertPreview` confirm dialog defaulting to `conversationOnly=true`, copy `agy://c/<id>`, delete), `showPcAndSettingsSheet(...)`

- [ ] **Step 1: Implement `AuxPaneSheets.kt` and `ComposerAndSettingsSheets.kt`**
- [ ] **Step 2: Verify via `node android-app/scripts/verify-android-integrity.mjs --phase=sheets`**
- [ ] **Step 3: Commit**

---

### Task 7: Lean MainActivity Assembly, Legacy WebView Removal & Full Integrity Verification

**Files:**
- Modify: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/MainActivity.kt` (target < 650 lines)
- Delete: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/HeadlessDesktopWebContainer.kt`
- Delete: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/AgyWebBridge.kt`
- Delete: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/PhaseOneActivity.kt`
- Delete: `android-app/app/src/main/java/com/jiannuoc/antigravityremote/PhaseOneAdapters.kt`

**Interfaces:**
- Consumes: All modules from Tasks 1–6
- Produces: Complete end-to-end redesigned Android app with zero headless WebView, deep-link routing (`agy://c/<id>` / `agy://conversation/<id>` / `agy://settings`), generating-state Stop / Stop+Queue dual button behavior, top-bar `[◧]` amber dot for other-conversation approvals, 2×2 pulse animation, gallery/camera/file upload & inline image dispatch.

- [ ] **Step 1: Rewrite `MainActivity.kt` cleanly (< 650 lines) and delete the 4 legacy files**
- [ ] **Step 2: Run full `node android-app/scripts/verify-android-integrity.mjs --phase=all` confirming 0 errors (all XML valid, all `R.*` refs resolved, all fonts valid TTF, zero banned blue/Unicode icons, zero legacy WebView references, all RPC methods exist in `proto_surface.json`, `MainActivity.kt < 650` lines)**
- [ ] **Step 3: Commit**

---

### Task 8: Whole-Branch Code Review via Carbon (`gemini-4-carbon-high`) + Fix Pass

**Files:**
- Review range: `4d51eca..HEAD` (or merge-base to HEAD)

- [ ] **Step 1: Spawn a fresh `gemini-4-carbon-high` reviewer via `swarm` (`action: "add"`, `model: "gemini-4-carbon-high"`) with the spec, wire contract, Review Focus list, and full diff scope**
- [ ] **Step 2: Triage and re-grade Carbon's findings; fix all Critical & Important issues in a clean fix pass, re-run `verify-android-integrity.mjs --phase=all`, and commit fixes**
- [ ] **Step 3: Report exhaustive summary, verification scope (explicitly noting CI needed for Gradle APK/JUnit execution), rulings, and deferred minors to user**
