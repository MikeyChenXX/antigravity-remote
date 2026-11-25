# Antigravity 手机远程访问：不依赖 Google 中继的方案

> 版本：2026-11-16  
> 实测环境：Google Antigravity 2.32.1（Windows 11，中文整合包 + 本机 7899 SOCKS5 代理）  
> 状态：方案阶段，未修改 Antigravity 安装文件、配置或应用代码  
> 目标：手机不长期开全局 VPN，也能远程使用桌面上的 Antigravity；数据与会话留在本机，不经过 Google 的 Remote Control 中继

> **如果只做一件事**：下载 `agy-server`（AFSlayer/antigravity-server），运行 `agy-server doctor`；全绿就用它，手机同一 Wi-Fi 扫码/密码访问；外网再加 Caddy/frp。`doctor` 不通过或不想用第三方项目，再按本文第 4 节手工搭建。

---

## 0. 结论（TL;DR）

1. **官方 Remote Control 不适合自建。** 它由两段封闭组件组成：桌面端语言服务器通过 Google WebChannel v2 连到 `jetski-webchannel.googleapis.com`，手机端打开 Google 的伴生站 `antigravity.google.com/r/<instanceId>`（Boq 应用 + Google 登录）。虽然 Language Server 暴露了 `--remote-control-proxy-server-url`、`--remote-control-companion-url` 等改向参数，但要自建，等于重写 WebChannel v2 服务端 + 伴生 Web 应用 + 账号体系，工作量和升级维护风险都不可接受。
2. **真正的机会在 Antigravity 自己身上：它的完整 UI 就是一个本地 Web 应用。** Electron 外壳只是启动 Go 语言服务器，然后在 `https://127.0.0.1:<port>/` 加载 Web UI。这个 UI 本身就带移动端布局（按 User-Agent 识别手机），会话、消息流、表格、侧栏、Artifacts、Subagents、Terminal 等页面都能在普通浏览器里打开。
3. **推荐方案 A：本地 UI + 你自己的网关/隧道。** 给 Antigravity 固定一个本地端口，用 Caddy（或 Nginx）在本机做反向代理与认证，再用香港 VPS + frp/SSH 反向隧道（或 Tailscale/公网 IPv6）把 HTTPS 暴露给手机。手机浏览器直接打开官方 UI，桌面上的会话、项目、Agent 全部保留，不经过 Google。
   - **但在自己写之前，先评估一个现成项目：`AFSlayer/antigravity-server`（agy-server）。** 它就是“方案 A + 移动端补丁 + 密码认证 + PWA”的成品：Go 单二进制、有 Windows 发布、反代 Antigravity 官方本地 UI、61 个移动端运行时补丁，不改 `app.asar`。如果它的 `agy-server doctor` 能通过你当前的 2.32.1，优先用它，能省掉大部分工作。
4. **如果只想“今天就能用”：** 先试 `agy-server` 的 Desktop Companion（同一 Wi-Fi 扫码/密码），或本文的 30 分钟 Caddy MVP；之后再补 HTTPS、外网隧道、推送和 PWA 壳。
5. **如果愿意写代码：** 用 `agy` CLI 的 `--input-format stream-json --output-format stream-json` 或 ACP（`agy acp`）做自己的移动端/聊天机器人，是最干净的自定义路线；但它走的是 CLI 会话，不是桌面 App 的会话，二者数据不共享。
6. **不建议：** 自建官方 Remote Control 中继（方案 E）；**兜底：** RustDesk 自建远程桌面（方案 F），用来处理浏览器里缺失的桌面级操作。

### 一句话选型

| 你的诉求 | 选 |
|---|---|
| 想用手机继续桌面上的 Antigravity 会话，开发量越小越好 | **先试 `agy-server`；不行再用方案 A（手工网关）** |
| 只想要一个手机聊天界面，不需要终端/编辑器 | **`porta`** |
| 你主要用 Antigravity IDE（VS Code 内核），不是 Hub | **`antigravity-link-extension`** |
| 想要接近原生 App 的图标/全屏/推送 | **方案 B（A + PWA/WebView 壳）** |
| 想要一个完全独立的手机 Agent 客户端 | **方案 C（agy CLI / ACP / LS API）** |
| 一点代码都不想写，能接受手机上有规则分流代理 | **方案 G（官方 RC + 只代理 Google 域名）** |
| 需要完整桌面（文件对话框、编辑器、浏览器） | **方案 F（RustDesk / Sunshine+Moonlight）** |
| 想复刻官方 Remote Control | **不建议（方案 E）** |

### 决策树

```text
先问：你愿意用第三方开源项目吗？
├─ 愿意 → 跑 agy-server doctor
│    ├─ 全绿 → 用 agy-server（官方 UI + 移动补丁 + 密码 + PWA）
│    │        外网再加 Caddy/frp/SSH；注意它可能同时开启官方 Google 桥
│    ├─ 补丁不匹配/启动失败 → 升级 agy-server 或等更新；不行转手工方案 A
│    └─ 不能接受它开启官方桥 → 转手工方案 A（不打开 remoteControlEnabled）
└─ 不愿意 → 手工方案 A（本文第 4 节）
     ├─ 只想聊天/看进度 → 也可以看 porta
     ├─ 主要用 IDE → 看 antigravity-link-extension
     └─ 想写原生 App → 看方案 C（agy CLI / ACP）
```

---

## 1. 官方 Remote Control 到底怎么工作（实测）

### 1.1 链路

```text
Antigravity 桌面 App
  └─ language_server.exe（Go，本地 HTTPS/gRPC，127.0.0.1:<随机端口>）
       └─ Remote Control v2 客户端
            └─ https://jetski-webchannel.googleapis.com:443   ← Google WebChannel 中继
                 ▲
                 │ WebChannel / WebRTC DataChannel
                 │
手机浏览器 ── https://antigravity.google.com/r/<instanceId> ── Google 账号登录
              （Boq 伴生 Web 应用，从 www.gstatic.com 加载）
```

### 1.2 证据

- 语言服务器日志在开启远程控制后出现：
  - `[RemoteControl] RemoteControlEnabled value: true`
  - `[RemoteControl] Resolved proxyServerURL: "jetski-webchannel.googleapis.com:443"`
  - `Starting V2 remote control connection to: https://jetski-webchannel.googleapis.com:443`
  - `Connection status: Connected`
- UI 调用的 `GetRemoteControlInfo` 返回：
  ```json
  {"enabled":true,"instanceId":"b3423cf9-...-v2","companionOrigin":"https://antigravity.google.com"}
  ```
- UI 生成的二维码/链接为 `${companionOrigin}/r/${instanceId}`。
- 应用包里存在传输枚举：
  ```js
  RemoteControlDetails_Transport = { UNSPECIFIED: 0, WEB_CHANNEL: 1, WEB_RTC_DATA_CHANNEL: 2 }
  ```
- 语言服务器二进制里存在这些 flag：
  - `--remote-control-proxy-server-url`（默认解析为 `jetski-webchannel.googleapis.com:443`）
  - `--remote-control-companion-url`
  - `--remote-control-webrtc-mesh`
  - `--remote-control-silence-timeout-seconds`
  - `--remote-control`
- 官方文档明确：手机打开 **Antigravity Remote Control Dashboard**，用同一个 Google 账号登录；移动端可以安装为 Web App 并接收推送。

### 1.3 为什么不能“改个地址”就自建

改向 flag 只能让语言服务器去连另一个 WebChannel 服务端，但你还缺：

1. **WebChannel v2 服务端**：会话注册、消息分帧、DataChannel 握手、心跳/重连、鉴权。客户端在 Go 二进制里，协议是 Google 内部实现，没有公开服务端。
2. **伴生 Web 应用**：`antigravity.google.com/r/<id>` 是一个从 gstatic 加载的 Boq 应用，负责 Google 登录、实例列表、iframe 引导、`INITIAL_CONFIG` 注入、MessagePort/WebChannel 传输。它本身是编译产物，无法简单自托管。
3. **账号体系**：官方用 Google 账号把“手机用户”和“桌面实例”绑定；自建需要自己实现设备配对、身份认证、授权。
4. **升级脆弱性**：WebChannel/伴生站随 Antigravity 更新而变，任何逆向实现都会频繁失效。

**结论：不要把时间花在复刻官方 Remote Control 上。** 真正可复用的是 Antigravity 的本地 Web UI。

---

## 2. 关键实测：Antigravity 的本地 UI 可以在普通浏览器里完整使用

### 2.1 结构

- Electron 主进程启动 `language_server.exe`，参数包括：
  - `--standalone`
  - `--https_server_port <port>`（`JETSKI_LS_PORT` 环境变量可固定，默认 0=随机）
  - `--csrf_token <uuid>`
  - `--enable_sidecars`
- UI 由语言服务器在 `https://127.0.0.1:<port>/` 提供；HTML 内联：
  ```js
  window.__APP_CONFIG__ = {"productName":"antigravity","csrfToken":"...","appVersion":"2.32.1",...}
  ```
- 前端是一个 React Web 应用；`main.js` 约 12 MB，另有 `jetbox.css`、`compiled_tailwind.css`、`prism_bundle.js`。
- 前端根据 User-Agent 选择布局：
  ```js
  /android|iphone|ipad|ipod|.../i.test(navigator.userAgent)
    ? (isRemoteControl ? Web.Mobile.RemoteControl : Web.Mobile)
    : (isRemoteControl ? Web.Desktop.RemoteControl : Web.Desktop)
  ```
- 因此，**手机浏览器天然会拿到移动端布局**，不需要额外改 UI。

### 2.2 实测结果（2026-11-16，Chrome headless，iPhone UA，390×844）

- 首页：左侧项目/会话列表、底部输入框、模型选择器正常渲染。
- 直接打开会话 URL `/c/<conversationId>`：消息流、Markdown 表格、代码/文件名链接、Agent 工作状态全部正常。
- 侧栏（`Toggle Side Panel`）：Review、Open File、Terminal、Side Question、Extensions、Artifacts、Subagents、Background Tasks 全部出现。
- Artifacts：点击设计文档后，Markdown 正文、表格、代码样式正常渲染。
- 控制台除 sidecar iframe 的 `INITIAL_CONFIG` 超时噪声外，没有致命异常；主 UI 的 RPC（`GetAllSkills`、`FetchAdminControls`、`ListTerminals` 等）正常返回。
- 证据截图：
  - `evidence/mobile-conversation.png`
  - `evidence/mobile-side-panel.png`
  - `evidence/mobile-artifact.png`
  - `evidence/desktop-browser-ui.png`

> **重要补充（反代路径的额外门槛）**：以上是 `https://127.0.0.1:<port>` 同源下的实测。换到反向代理/域名后，UI→LS 实际走 **HTTP/2 上的 gRPC-Web(JSON)**，页面会长期保持约 10 条 server-streaming POST；LS 强制所有请求的 Host 为 `localhost` / `127.0.0.1` / `[::1]`；bundle 里还可能硬编码 `https://127.0.0.1:<port>` 作为 API 基址。一个“只改 Host/Origin”的最小反代仍可能在首页 200 的情况下卡 spinner。`agy-server` 已经处理了这些；手工方案 A 必须按 4.3/4.4 配置 Host 改写、h2/流式，并可能需要改写 origin。**所以手工 A 的第一步建议先跑 `agy-server doctor`，不要先自己写反代。**

### 2.3 直接调用本地 API 也成立

- 服务：`exa.language_server_pb.LanguageServerService`
- 传输：Connect（JSON/Protobuf）over HTTPS；请求头需要 `x-codeium-csrf-token: <HTML 里的 token>`。
- 实测（只读）：
  - `POST /exa.language_server_pb.LanguageServerService/GetAvailableModels` → 200
  - `POST /exa.language_server_pb.LanguageServerService/GetRemoteControlInfo` → 200
  - 把 `Host` 改成 `localhost:8443`（模拟反代改写后的上游 Host）、`Origin` 改成 `https://localhost:8443` 仍然 200 → 反代只要把 Host 改写成 `localhost`/`127.0.0.1` 就能通。
  - 但直接用 `Host: agy.example.com` 会返回 `401 Unauthorized Host (Localhost only)`；所以公网域名必须在反代层改写 Host。
- 语言服务器还监听了独立的 HTTP 端口（本次实测为 58381，紧邻 HTTPS 的 58380；实际以日志中的 `listening on ... port at <N> for HTTP` 为准）。`language_server.exe agentapi` 可通过：
  ```bash
  ANTIGRAVITY_LS_ADDRESS=127.0.0.1:58381
  ANTIGRAVITY_CSRF_TOKEN=<token>
  language_server.exe agentapi get-conversation-metadata <conversation-id>
  ```
  读取会话元数据（已实测成功）。`agentapi` 只有 `new-conversation`、`send-message`、`get-conversation-metadata` 三个子命令，而且 `send-message` 不是“给当前会话发用户消息”的通用聊天接口；自定义移动端应以 LS 的 Connect RPC（`startCascade` / `sendUserCascadeMessage` / `streamAgentStateUpdates`）为主，`agentapi` 只适合元数据或简单任务。

### 2.4 生命周期与端口

- `JETSKI_LS_PORT` 环境变量可固定 HTTPS UI 端口（源码：`main.js` 中 `Number(process.env.JETSKI_LS_PORT) || DYNAMIC_PORT`）。
- 关闭窗口时，如果设置 `runInBackground=true`（默认开启），Electron 进程和语言服务器继续存活，可从托盘重新打开。
- 完全无窗口模式：`ELECTRON_OZONE_PLATFORM_HINT=headless` 会让 Electron 走 headless 分支，不创建窗口，但语言服务器仍然启动并提供 UI。适合做“无界面的常驻服务器”。（Windows 上未实测；如果 Ozone headless 启动失败，就用正常模式 + 托盘，效果一样。）
- 应用有“防止休眠”设置；远程访问期间应开启，并检查 Windows 电源计划。

### 2.5 重要限制（必须知道）

- 这个本地 UI **不是官方支持的浏览器远程方案**；它是 Electron 外壳的内嵌页面。普通浏览器能跑，但属于“利用未公开的本地 Web 入口”，升级后可能变化。
- 没有 PWA manifest / service worker（实测 HTML 只有 favicon 和 3 个 CSS/JS），所以：
  - iOS/Android 可以“添加到主屏幕”，但只是书签级；
  - 没有官方伴生站那种后台推送；
  - 可以用 hooks + Bark/ntfy 补推送。
- 部分 Electron 专属能力在浏览器里会降级或不可用：原生文件选择器、打开独立编辑器窗口、系统通知、部分拖拽/剪贴板行为。核心的会话、消息、审批、Artifacts、Subagents、Terminal 入口都在。
- 手机页面若在后台被系统挂起，流式输出会暂停；回到前台/刷新即可恢复。
- 语言服务器崩溃重启时端口可能变化；用 `JETSKI_LS_PORT` 固定可规避大部分情况，但极端情况下仍需刷新页面或重启网关。

---

## 2.6 现成开源方案（先评估，可能不用自己写）

> 调研时间：2026-11-16。Star 数与更新时间来自 GitHub API；项目均为第三方，使用前请自行审阅代码/许可证/安全策略。

### 2.6.1 `AFSlayer/antigravity-server`（最贴合，优先试）

- **仓库**：https://github.com/AFSlayer/antigravity-server
- **下载**：https://github.com/AFSlayer/antigravity-server/releases/latest （Windows 选 `agy-server_windows_amd64.zip`）
- **形态**：Go 单二进制；有 Windows/macOS/Linux 发布（v0.2.70，2026-11-14；34 stars；Apache-2.0）。
- **它做什么**：反代 Antigravity 官方的本地 Web UI，加上密码/会话/限流；对桌面 bundle 做 61 个运行时补丁（README 口径；当前 `internal/patches/registry.go` 能看到 86 个补丁 ID，含变体/legacy，以 `agy-server doctor` 输出为准），让手机上的官方 UI 真正好用；不改 `app.asar`。
- **两种模式**：
  - **Desktop Companion（Windows/macOS/Linux 桌面）**：代理本机正在运行的 Antigravity；打开本地控制面板 + 二维码，手机同一局域网扫码/密码访问；默认监听 `0.0.0.0:8765`。
  - **Linux Server**：下载官方 `language_server` 无头运行，适合 VPS/家庭服务器；带自动更新和空闲重启。
- **移动端补丁**（README 摘录）：项目行 `+` 新建会话、会话删除/置顶/归档、触摸端常显 Undo/Copy、iOS 键盘/safe-area/滚动锚定、CJK 输入法修复、文件上传分块流式（绕开 1MB RPC 限制）、WebSocket RPC 默认传输（解决 iOS Safari fetch 流卡死）、断线横幅自动消失、PWA 全屏。
- **安装（Windows PowerShell）**：
  ```powershell
  irm https://raw.githubusercontent.com/AFSlayer/antigravity-server/main/scripts/install-desktop.ps1 | iex
  ```
- **反向代理**：README 提供 Caddy/Nginx 配置；必须放行 `/connect-websocket` 的 Upgrade，关闭缓冲；反代时加 `--trusted-proxies 127.0.0.1/32`。
- **安全**：PBKDF2-SHA256 20 万次、256-bit 会话 token、5 次失败 IP 锁定、上传限制在项目目录、sidecar/loopback 代理都要求登录。
- **注意/待验证**：
  - 它会把 Antigravity 的 `remoteControlEnabled` 打开（官方 RC 用的同一个设置）。README 说“两者可以同时存在”；这**可能**意味着语言服务器仍会连 Google 的 WebChannel。若你要求“桌面也完全不连 Google”，需要确认它的行为或启动后关闭官方 RC（可能导致它的 UI 行为变化）。**这是采用前最需要实测的一点。**
  - Desktop Companion 模式要求 Antigravity 正在运行。
  - **国内下载/更新**：Linux Server 模式的安装器和 `agy-server update` 会从 `storage.googleapis.com` 下载 `language_server`；如果直连失败，给 `agy-server`/PowerShell 设置 `HTTPS_PROXY=http://127.0.0.1:7890`（你本机的 Clash HTTP 端口）再执行。Desktop Companion 模式用已安装的 LS，不需要下载。
  - 先跑 `agy-server doctor`，确认 61 个补丁对 2.32.1 全部匹配；不匹配时用 `--disable-patch` 或等更新。
  - 不要把 8765 直接暴露公网；前面加 Caddy/frp。
- **结论**：如果 `doctor` 通过，这是**最省事、体验最接近官方移动端**的方案；优先于本文的手工方案 A。

### 2.6.2 `L1M80/porta`（纯聊天 PWA，215 stars）

- **仓库**：https://github.com/L1M80/porta
- **形态**：TypeScript；proxy（:3170）+ PWA（:3070）；MIT；Windows Tier 2（README 称在真实硬件上测过，但不如 Linux 充分）。
- **它做什么**：直接桥接 Antigravity Language Server 的会话数据，提供一个**移动友好的聊天 UI**；不是官方 UI，也不是完整 IDE。
- **限制**（README 明说）：Antigravity 必须运行；只能做会话级数据；**没有代码编辑/终端**；单用户。
- **远程**：官方推荐 Cloudflare Pages + Tunnel + Zero Trust；也可以自己用 frp/Caddy 反代（但 README 的默认安全模型是 Cloudflare）。
- **适合**：只想要“手机聊天 + 看进度 + 发消息”，不需要 Artifacts/终端/完整官方 UI；愿意跑 Node/pnpm。
- **注意**：Cloudflare 在中国大陆速度不稳；自建反代要自己补认证；项目活跃但较年轻。

### 2.6.3 `cafeTechne/antigravity-link-extension`（Antigravity IDE 用户，223 stars）

- **仓库**：https://github.com/cafeTechne/antigravity-link-extension
- **形态**：VS Code 扩展（Open VSX / npm）；本地 HTTP/HTTPS 服务器 + 手机 UI；MIT。
- **它做什么**：通过 CDP 发现 Antigravity 目标，把手机端的消息/上传注入到选中的聊天；支持停止生成、9 个 MCP 工具、OpenAPI。
- **适用**：**Antigravity IDE**（VS Code 内核）用户，不是本文截图里的 Hub 应用。如果你平时也用 IDE，这是现成的手机伴侣。
- **注意**：需要 IDE 运行；不同版本的注入目标可能变化；安全和账号策略看 README 的 “Account safety”。

### 2.6.4 `figaro-develop/antigravity-remote-backend` + Antigravity Remote（Android，实验性）

- **仓库**：https://github.com/figaro-develop/antigravity-remote-backend
- **形态**：Node.js 后端 + Google Play 上的 Android App；4 stars；README 写的是 Antigravity 2.6.0。
- **它做什么**：自动发现 LS（端口 + CSRF token）、直连 RPC、`agent.userInput` 发消息、`agent.stateStream`/`agent.cascadeStream` 流式同步；Firebase 发现 + Cloudflare Tunnel + QR/JWT 配对。
- **适合**：愿意折腾的 Android 用户；能 sideload APK、能接受 Cloudflare/Firebase。
- **风险**：版本较旧（2.6.0 vs 你的 2.32.1），可能不兼容；Play 在国内不可用；Cloudflare 速度；项目小，维护不确定。**不作为首选。**

### 2.6.5 官方 `antigravity-cli`

- **仓库**：https://github.com/google-antigravity/antigravity-cli
- **用途**：官方 CLI，支持 headless、stream-json、ACP；适合做自研移动端/机器人（见方案 C），不是现成 UI。
- **安装**：
  ```powershell
  irm https://antigravity.google/cli/install.ps1 | iex
  ```
  安装后运行 `agy`，按提示登录。

### 2.6.6 现成方案对比

| 项目 | 官方 UI | 手机形态 | Windows | 依赖 Google 中继 | 终端/Artifacts | 成熟度 | 建议 |
|---|---|---|---|---|---|---|---|
| **agy-server** | ✅ 官方 UI + 补丁 | PWA/浏览器 | ✅ 有发布 | ⚠️ 可能（需实测） | ✅ | 中（34★，活跃） | **首选试** |
| **porta** | ❌ 自研聊天 UI | PWA | ✅ Tier 2 | ❌ | ❌ | 中（215★，活跃） | 纯聊天替代 |
| **antigravity-link-extension** | ⚠️ IDE 内聊天 | 手机 Web UI | ✅（IDE） | ❌ | ❌ | 中（223★） | IDE 用户 |
| **antigravity-remote-backend** | ❌ 自研 Android | 原生 Android | ✅ 后端 | ⚠️ Cloudflare/Firebase | ❌ | 低（4★，2.6.0） | 实验 |
| **本文方案 A（手工）** | ✅ 官方 UI | 浏览器/PWA | ✅ | ❌ | ✅ | 自己维护 | 可控替代 |
| **方案 C（CLI/ACP）** | ❌ 自研 | 自研 App | ✅ | ❌（桌面仍需代理） | 部分 | 自己维护 | 想写代码 |

---

## 2.7 补充调研（2026-11-16，并行调研结果）

### 2.7.1 官方 RC 的账号/地区门槛（重要）

- 官方 FAQ 的 Asia 可用地区列表**不包含中国大陆/香港/澳门**；V2EX 用户反馈，地区限制按 **Google 账号所属国家**判定，不是按手机 IP。单开 VPN 不能解决，需要账号地区本身可用。
- 官方 RC 还要求同一 Google 账号、账号/组织开启 feature flag；ADC/Agent Platform 认证下可能显示 “Remote control on” 但实例不可用（Issue #1134）。
- 你的截图里 RC 已开启、设备名和二维码都正常，说明**你的账号目前大概率是可用状态**；但这解释了为什么“官方 RC + 手机分流”不是对所有人都成立——它对账号地区/组织策略有硬门槛。

### 2.7.2 ToS 风险

- 官方 FAQ 提到：第三方软件/工具/服务访问 Antigravity 可能违反 ToS，导致账号暂停/终止。`agy-server`、手工反代、CDP 镜像、第三方 Android App 都落在这个灰色地带。
- 个人自用、不公开分享、不经营代理，风险相对可控；如果你很在意账号，优先官方 RC（但需要 Google/地区可用）。
- 这不改变技术可行性，但应该作为决策的一部分。

### 2.7.3 更多现成项目

| 项目 | 路线 | 特点 | 注意 |
|---|---|---|---|
| [Ultimatter](https://github.com/saifmukhtar/ultimatter) | A | 通用“本地 Web 服务移动网关”：自动发现 Antigravity 端口、QR 配对、LAN/Tailscale、HTTPS/PWA；Apache-2.0 | 15 stars，较新；通用网关，不是专门为 Antigravity 的移动 UI 打补丁 |
| [Antigravity-Deck](https://github.com/tysonnbt/Antigravity-Deck) | B | 会话/工作区/Git/终端仪表盘；API key + Cloudflare Tunnel + QR；165 stars | **仓库未声明 license**；自建 UI，不是官方 UI；谨慎 |
| [Antigravity Phone Connect / Shit-Chat](https://github.com/krishnakanthb13/antigravity_phone_chat) | CDP | 用 `--remote-debugging-port` 启动 Antigravity，镜像 Electron 窗口 + ngrok/Cloudflare/Pinggy 隧道；820 stars，GPLv3 | 依赖调试端口和活跃聊天；属于 hack，升级易碎，安全边界差 |
| [khLink](https://github.com/khscience/khlink) | C/F | 开源 Android App + Windows connector + **可自建 relay**；E2EE；支持“反重力（Antigravity）官方应用窗口”；MIT | 通过窗口/桌面方式，不是官方 UI 反代；对 2.32.1 兼容性未独立验证 |
| CodeVibe | C | iOS/Android，托管 relay，支持 Antigravity CLI，E2EE，付费 | 代码/会话经第三方；敏感项目慎用 |
| AvenalJ/AntigravityMobile | C/F | 原生 Android + Tailscale + 全桌面控制 | 项目较小；本质是远程桌面/控制 |
| figaro `antigravity-remote-backend` | C | Android App + Node 后端 + Cloudflare/Firebase | Play Store 链接当前 404；按 2.6.0 写的；不作为首选 |

### 2.7.4 反代路径的实测细节（补充 2.2）

- UI→LS 是 **gRPC-Web(JSON) over HTTP/2**，不是 SSE；页面长期保持约 **10 条 server-streaming POST**。代理必须逐块转发、不能缓冲。
- LS 同时开 HTTPS `<httpsPort>` 和明文 HTTP `<httpPort>`（实测 `httpPort = httpsPort + 1`，以 hub 文件/日志为准）；反代建议指向 HTTP 端口。
- 所有请求（HTML、`main.js`、RPC）都强制 Host 为 `localhost` / `127.0.0.1` / `[::1]`；非 localhost 返回 `401 Unauthorized Host (Localhost only)`。**Host 改写是必须的。**
- RPC 认证只认 `x-codeium-csrf-token`；缺失/错误时返回 HTTP 200 + `Grpc-Status: 16`，不是 401。token 来自 HTML 内联 `window.__APP_CONFIG__.csrfToken`，也会写入 `--csrf_token` 和 `hub_*.json`；每次 App 启动重新生成。
- 不需要 cookie，也没有 `Set-Cookie`；服务端不返回 CORS 头，同源反代即可。
- 手机侧如果只有 HTTP/1.1，约 10 条长流会占满浏览器对同一 origin 的 6 个连接，后续 RPC 排队；**边缘必须给手机 HTTPS+HTTP/2**。
- 一个“只改 Host/Origin”的最小反代仍可能卡 spinner；这也是为什么 `agy-server` 值得优先试——它已经把 Host/Origin/CSRF/WebSocket/h2 长流/移动端补丁一起处理了。

---

## 3. 方案矩阵

> 下表是“自己做”的方案对比；如果你愿意用现成项目，先看 2.6 节的 `agy-server` / `porta` / `antigravity-link-extension`，它们可能直接满足需求。

| # | 方案 | 手机形态 | 保留桌面会话 | 是否依赖 Google（手机侧） | 工作量 | 维护风险 | 推荐度 |
|---|---|---|---|---|---|---|---|
| A | **本地 UI + 自建网关/隧道（手工版）** | Safari/Chrome/PWA | ✅ 完全保留 | ❌ 不依赖 | 0.5–2 人日 | 中（UI 未官方支持浏览器） | ★★★★☆ |
| B | A + 定制 Web Bundle / WebView 壳 / PWA 增强 | 原生壳或独立 PWA | ✅ | ❌ | +2–5 人日 | 中 | ★★★★☆ |
| C1 | **`agy` CLI stream-json + 自建 WebSocket 服务 + 手机 PWA** | 自研聊天 App | ❌ 独立 CLI 会话 | ❌（桌面仍需代理） | 3–7 人日 MVP | 中低（公开协议） | ★★★☆☆ |
| C2 | ACP（`agy acp`）+ ACP 客户端/桥接 | 自研 App | ❌ | ❌ | 5–10 人日 | 中 | ★★★☆☆ |
| C3 | 直接包 LS Connect API / `agentapi` | 自研 App | ✅（可读写桌面会话） | ❌ | 2–4 周 | 高（内部 API） | ★★☆☆☆ |
| D | 插件 / Sidecar 承载移动 UI | App 内页面 + 隧道 | ✅ | ❌ | 5–10 人日 | 中 | ★★☆☆☆ |
| E | 自建官方 RC 中继（WebChannel + 伴生站） | 官方伴生站克隆 | ✅ | ❌（但要重写） | 4–8 周+ | 极高 | ☆☆☆☆☆ |
| F | 远程桌面（RustDesk / Sunshine+Moonlight） | 原生远程桌面 App | ✅（整屏） | ❌ | 0.5–1 人日 | 低 | ★★★☆☆（兜底） |
| G | 官方 RC + 手机端只对 Google 域名分流代理 | 官方 PWA | ✅ | ✅（仅 Google 域名） | 0.1 人日 | 低 | ★★★★☆（零开发） |

> 说明：C1/C2 的“独立 CLI 会话”意味着手机上开的是另一条 Agent 会话，不会出现在桌面 App 的会话列表里；C3 可以读写桌面会话，但依赖内部 API，升级风险最高。

---

## 4. 推荐方案 A：本地 UI + 自建网关/隧道

### 4.1 总体架构

```text
┌─────────────────────┐
│ 手机 Safari / Chrome │
│ （可加到主屏幕）      │
└──────────┬──────────┘
           │ HTTPS + Basic Auth / mTLS
           ▼
┌─────────────────────┐        ┌──────────────────────┐
│ 你的网关             │        │ 可选：香港 VPS        │
│ Caddy / Nginx        │◀───────│ Caddy + frps / sshd   │
│ 本机 127.0.0.1:8080  │  反向   │ 公网 443，真实证书    │
└──────────┬──────────┘  隧道   └──────────────────────┘
           │ https://127.0.0.1:58380（自签，skip verify）
           ▼
┌─────────────────────┐
│ Antigravity LS       │
│ 127.0.0.1:58380      │
│ （Electron 保持运行） │
└──────────┬──────────┘
           ▼
    Agent / 工具 / 项目文件（全部在本机）
```

### 4.2 第一步：固定本地端口（不改任何文件）

在 Windows 上设置用户环境变量，然后重启 Antigravity：

```bat
setx JETSKI_LS_PORT 58380
```

或者做一个启动脚本（推荐，避免影响其他启动方式）：

```bat
@echo off
set JETSKI_LS_PORT=58380
start "" "%USERPROFILE%\AppData\Local\Programs\antigravity\Antigravity.exe"
```

启动后，在电脑浏览器打开 `https://127.0.0.1:58380/`，确认能看到 Antigravity UI。  
如果端口被占用，换一个（例如 58390），并同步修改网关配置。

**拿到 HTTP 端口**：LS 同时开 HTTPS（`JETSKI_LS_PORT`，如 58380）和一个明文 HTTP 端口（实测为 HTTPS+1，如 58381）。反代建议指向 **HTTP 端口**，因为它不需要处理自签证书，Host 改写也更直接。更稳妥的读取方式是从 hub 文件取：

```powershell
$hub = Get-ChildItem "$env:USERPROFILE\.gemini\antigravity\daemon\hub_*.json" |
  Sort-Object LastWriteTime -Descending | Select-Object -First 1
$j = Get-Content $hub.FullName -Raw | ConvertFrom-Json
"httpsPort=$($j.httpsPort) httpPort=$($j.httpPort) pid=$($j.pid)"
```

历史 hub 文件会累积，优先选 PID 仍存活且 `/healthz` 正常的实例；不要打印/记录 `csrfToken`。

> 注意：不要为了这个方案去改 `app.asar`。你现有的中文/代理整合包已经替换过 `app.asar` 和 `version.dll`，再叠加改动会让升级和排障更复杂；`JETSKI_LS_PORT` 已经足够。
>
> 另：你当前的安装目录里有 `app.asar.bak`、`app.asar.usage.bak` 和 `antigravity-cn-proxy` 备份，说明这是“简体中文 + 7899 专线”的整合包。本方案只使用官方代码里的环境变量和本地 HTTPS 端口，不依赖也不修改这些注入；整合包升级覆盖 `app.asar` 后，方案 A 仍然成立，只需重新确认端口和 UI 是否变化。

### 4.3 第二步：本机网关（Caddy，最简单）

Caddy 是单文件、自动处理 WebSocket/HTTP2/流式转发，适合做这个网关。

`Caddyfile`（仅本机/局域网 MVP，HTTPS + h2）：

```caddyfile
{
    admin off
}

https://192.168.5.3:8443 {
    tls internal
    encode zstd gzip

    basic_auth {
        mikey $2a$14$REPLACE_WITH_BCRYPT_HASH
    }

    request_body {
        max_size 200MB
    }

    reverse_proxy http://127.0.0.1:58381 {
        header_up Host localhost:58381
        transport http {
            versions 1.1
        }
        flush_interval -1
    }
}
```

把 `192.168.5.3` 换成本机 LAN IP，把 `58381` 换成上一步的 `httpPort`。

> 为什么不用 `:8080` 的 HTTP？UI→LS 有约 10 条长期 server-streaming POST，浏览器对同一 origin 的 HTTP/1.1 连接上限是 6；用 HTTP/1.1 可能把连接占满，后面的 RPC 排队。手机侧需要 **HTTPS + HTTP/2**。Caddy 的 `tls internal` 会提供 h2，但手机需要安装并信任 Caddy 的根证书（iOS 还要在“关于本机 → 证书信任设置”里启用完全信任）。临时可接受证书告警，但语音/剪贴板等 secure-context 功能会受限。

生成密码哈希：

```bat
caddy hash-password --plaintext "你的强密码"
```

启动：

```bat
caddy run --config Caddyfile
```

手机与电脑在同一 Wi-Fi 下，打开：

```text
https://<电脑局域网IP>:8443
```

输入用户名/密码，即可看到移动版 Antigravity UI。第一次会提示证书；安装 Caddy 根证书后消失。

> 如果你只想快速看一眼，也可以临时用 `:8080` 的 HTTP；但约 10 条长流可能占满 6 个 HTTP/1.1 连接，导致列表/会话卡住。正式使用请用 HTTPS+h2。

### 4.4 第三步：HTTPS 与外网访问（三选一）

#### 方案 4.4.1：香港 VPS + frp（推荐，国内可达性最好）

- 一台 1C1G 的香港 VPS（无需备案），一个域名（可选；没有域名可用 IP + 自签证书，但不推荐）。
- VPS 上装 Caddy + frps；Windows 上装 frpc。
- 手机访问 `https://agy.example.com`，走 VPS 的真实证书；桌面通过 frp 出站连接，不需要公网 IP/端口映射。

`frps.toml`（VPS）：

```toml
bindPort = 7000
auth.method = "token"
auth.token = "REPLACE_WITH_LONG_RANDOM_TOKEN"
```

`frpc.toml`（Windows）：

```toml
serverAddr = "vps.example.com"
serverPort = 7000
auth.method = "token"
auth.token = "REPLACE_WITH_LONG_RANDOM_TOKEN"
transport.tls.enable = true

[[proxies]]
name = "agy-ui"
type = "tcp"
localIP = "127.0.0.1"
localPort = 58381
remotePort = 15831
```

VPS 的 `Caddyfile`：

```caddyfile
agy.example.com {
    encode zstd gzip

    basic_auth {
        mikey $2a$14$REPLACE_WITH_BCRYPT_HASH
    }

    reverse_proxy http://127.0.0.1:15831 {
        header_up Host localhost:58381
        transport http {
            versions 1.1
        }
        flush_interval -1
    }
}
```

> 这里转发的是 LS 的 **HTTP 端口**（58381），不是 HTTPS 端口。frp 只做 TCP 通道；手机侧由 VPS Caddy 提供 HTTPS+h2。若你用 HTTPS 端口，需要在 VPS Caddy 加 `tls_insecure_skip_verify`，并且仍然要 `header_up Host localhost:58380`。

安全要点：
- VPS 防火墙只开放 80/443（Caddy）和 7000（frps，最好限制来源 IP 或改用 frp TLS + token）。
- 不要把 58380/58381 直接暴露到公网。
- 开启 Caddy 访问日志；加 fail2ban 或 Caddy 限流插件防暴力破解。

#### 方案 4.4.2：SSH 反向隧道（比 frp 更轻）

Windows 自带 OpenSSH 客户端：

```bat
ssh -N -R 15831:127.0.0.1:58381 -o ServerAliveInterval=30 -o ExitOnForwardFailure=yes user@vps.example.com
```

VPS 的 Caddy 仍然反代 `http://127.0.0.1:15831`（同上，`header_up Host localhost:58381`）。  
用“计划任务 → 登录时启动”+ 一个 watchdog 脚本保证断线重连；或安装 autossh。

#### 方案 4.4.3：Tailscale / Headscale（最省事，但国内稳定性需实测）

- 电脑和手机加入同一个 tailnet；
- **本机先跑一个 Caddy**，把 Host 改写成 LS 允许的值（Tailscale Serve 会保留入站 Host，直接转发会 401）：

  ```caddyfile
  :8080 {
      reverse_proxy http://127.0.0.1:58381 {
          header_up Host localhost:58381
          flush_interval -1
          transport http { versions 1.1 }
      }
  }
  ```

- `tailscale serve --bg --https=443 http://127.0.0.1:8080`；
- 手机访问 `https://<机器名>.<tailnet>.ts.net`，由 Tailscale 提供真实证书和身份认证，不需要再配 Basic Auth。
- 优点：没有公网端口、身份认证由 tailnet 负责、移动端体验好。
- 风险：中国大陆的 DERP 中继/直连可用性不稳定；官方 DERP 无大陆节点，常 150–300ms；可以自建 Headscale + 国内 DERP，但维护成本上升。先实测再决定。

#### 其他可选

- **Cloudflare Tunnel**：`cloudflared tunnel --url http://127.0.0.1:8080` 或命名隧道并设置 `httpHostHeader=localhost:58381`，配合 Cloudflare Access；有真实证书、无需公网 IP，但国内走境外 edge，速度/稳定性波动较大，且有长流超时限制。
- **公网 IPv6 + DDNS**：如果家宽有公网 IPv6，且手机蜂窝也有 IPv6，可以让 Caddy 监听 `[::]:8443`，路由器放行；用 DNS-01 申请真实证书。省 VPS，但依赖运营商。
- **ZeroTier / WireGuard**：能用，但国内体验和穿透不如“VPS + frp/SSH”可控。

### 4.5 第四步：手机侧体验

1. Safari/Chrome 打开 `https://agy.example.com`，登录 Basic Auth。
2. iOS：分享 → 添加到主屏幕；Android：菜单 → 添加到主屏幕/安装。
3. 手机 UA 会自动触发移动布局；iPad 若想要桌面布局，可用“请求桌面网站”。
4. 常用动作：
   - 打开会话：`/c/<conversationId>`
   - 侧栏：右上角 `Toggle Side Panel`
   - Artifacts / Subagents / Terminal：侧栏内
   - 审批：Agent 暂停时页面会出现操作按钮

### 4.6 第五步：推送（可选，但强烈建议）

本地 UI 没有官方伴生站的推送，但 Antigravity 的 **hooks** 可以在任务结束时调用命令。

`~/.gemini/config/hooks.json`：

```json
{
  "notify-stop": {
    "Stop": [
      {
        "type": "command",
        "command": "%USERPROFILE%\\AppData\\Local\\AntigravityRemote\\notify.cmd"
      }
    ]
  }
}
```

`notify.cmd` 示例（ntfy 自建/公共实例）：

```bat
@echo off
curl -s -X POST "https://ntfy.example.com/agy" -d "Antigravity: 任务结束"
```

iOS 也可以用 Bark：

```bat
curl -s "https://api.day.app/<your-key>/Antigravity任务结束"
```

更精细的做法：hook 从 stdin 读取 JSON（会话 ID、状态等），用 PowerShell/Python 解析后发送“哪个会话、什么状态、是否需要审批”。

> 注意：`Stop` 只在执行循环结束时触发；如果 Agent 停在“等待审批”，它不会触发。审批提醒可以后续用 sidecar/日志监听补，或接受“打开页面看”的方式。

### 4.7 第六步：常驻与自愈

- **Antigravity**：登录时启动；关闭窗口后留在托盘；开启“防止休眠”。
- **Caddy**：用 WinSW/NSSM 注册为 Windows 服务，或计划任务“登录时启动”。
- **frpc / SSH 隧道**：计划任务 + 自动重连；frp 自带重连，SSH 用 autossh 或循环脚本。
- **端口**：`JETSKI_LS_PORT` 固定；如果语言服务器崩溃重启后端口变化，写一个 watchdog 读取 `%APPDATA%\Antigravity\logs\language_server.log` 中的 `listening on ... port at <N> for HTTPS`，更新 Caddy 上游（Caddy admin API）或重启 Caddy。
- **Windows 更新/重启**：设置自动登录 + 启动项；否则手机端会失联。

---

## 5. 方案 B：PWA / WebView 壳（把体验做得更像 App）

在方案 A 之上，按需加一层：

### 5.1 轻量：网关注入 PWA 元数据

用 Caddy 的 `replace` 在 HTML `<head>` 注入：

```html
<meta name="apple-mobile-web-app-capable" content="yes">
<meta name="apple-mobile-web-app-status-bar-style" content="black-translucent">
<meta name="theme-color" content="#111111">
<link rel="manifest" href="/manifest.webmanifest">
```

并在网关提供 `manifest.webmanifest` 和一个空的 service worker（Android 安装条件）。  
优点：不改 Antigravity，1–2 小时；缺点：Caddy 的 HTML 重写要小心，升级后可能需要调整。

### 5.2 中等：WebView/Capacitor 壳

做一个 Android/iOS 壳应用，WebView 加载 `https://agy.example.com`：

- 固定移动 UA、全屏、隐藏浏览器地址栏；
- 处理返回键、文件上传/下载、外部链接；
- 通过原生通知或 WebSocket 接收 hooks/服务端推送；
- iOS 需要签名（免费开发者 7 天，或开发者账号）。

工作量约 2–5 人日；不改变 Antigravity。

### 5.3 重量：`--web_bundle_path` 定制 UI

语言服务器支持：

```text
-web_bundle_path string
    Directory or .zip holding the compiled web UI to serve,
    in preference to the bundle compiled into this binary.
```

这意味着可以在不改二进制的情况下，替换/增强前端 bundle（例如加 manifest、移动端微调、隐藏不需要的入口）。  
但要先抓取完整 bundle（`main.js`、CSS、`prism_bundle.js` 以及动态资源），并承担升级后 bundle 不兼容的风险。建议只作为 Phase 3 的可选项。

---

## 6. 方案 C：自写移动端 / 自定义服务器

如果你想要“自己的 App”，而不是复用官方 Web UI，有三条路：

### 6.1 C1：`agy` CLI 的 stream-json（最推荐的自研路线）

Antigravity CLI 提供长期会话协议：

```bash
agy --input-format stream-json --output-format stream-json
```

- 向 stdin 写入：
  ```json
  {"event":"user","message":{"content":"你的问题"}}
  ```
- 从 stdout 读取：
  - `{"event":"init",...}`（工具、权限模式）
  - `{"event":"step_update",...}`（`text_delta`、工具状态、用量）
  - `{"event":"result",...}`（本轮结果、conversation_id）
- 支持 `--conversation <id>` 恢复会话、`--model`、`--effort`、`--print-timeout`。
- 权限：headless 模式下需要审批的工具会“软拒绝”，可提前在 `~/.gemini/antigravity-cli/settings.json` 配置 `permissions.allow`，或用 `--dangerously-skip-permissions`（不推荐）。

自建架构：

```text
手机 PWA/App ── WebSocket ── 你的 Node/Python 服务 ── stdio ── agy --input-format stream-json
```

服务端按会话维护一个 `agy` 子进程，转发 `step_update` 到手机；手机只渲染文本/工具状态。  
优点：协议公开、稳定、与 Google RC 无关；缺点：会话是 CLI 会话，不在桌面 App 列表里；无 Artifacts/图形化 diff。

> 本机当前没有安装 `agy` CLI；`language_server.exe agentapi` 提供了类似的 `new-conversation` / `send-message` / `get-conversation-metadata`，可作为轻量替代（已实测能读取桌面会话元数据；新建/发送未执行）。

### 6.2 C2：ACP（`agy acp`）

Antigravity CLI 支持 ACP：

```bash
agy acp
```

它是 JSON-RPC over stdio 的 ACP 服务器，支持会话、流式更新、工具调用、交互式权限请求。  
你可以写一个 ACP 客户端（或桥接 ACP 到 WebSocket），手机端实现 ACP 的 UI。  
优点：标准协议、审批交互完整；缺点：工作量比 C1 大，且仍然是 CLI 会话。

### 6.3 C3：直接包 LS Connect API

桌面 LS 暴露 `exa.language_server_pb.LanguageServerService`：

- 可读：`GetAvailableModels`、`GetRemoteControlInfo`、会话/技能/终端列表等；
- 写：`startCascade`、`sendUserCascadeMessage`、`streamAgentStateUpdates`、审批、取消等。

优点：直接操作桌面 App 的会话，数据完全一致；缺点：内部 API、需要 CSRF token、升级易碎，工作量大（2–4 周起）。

---

## 7. 方案 D：插件 / Sidecar

Antigravity 的 sidecar 是跟随 App 生命周期的后台进程，配置在：

- `~/.gemini/config/sidecars/<id>/sidecar.json`
- `~/.gemini/config/plugins/<plugin>/sidecars/<id>/sidecar.json`

它支持 `command`/`args`/`schedule`/`builtin`，由 App 自动启动、崩溃重启。  
本机已有的 sidecar 示例：

- `agy-hangar/workbench` → 网关 `127.0.0.1:53807` → 回环端口 53806
- `desktop-context/context` → 53803 → 53802
- `swarm/swarm_board` → 53796 → 53794

UI 通过 `plugin://<plugin>--<sidecar>-<port>/?token=...` 加载这些页面。  
因此，理论上可以写一个 sidecar：

1. 起一个本地 HTTP 服务，提供移动端聊天 UI；
2. 通过 App 提供的环境变量/token 或 LS API 调用 Agent；
3. 由 App 负责生命周期；
4. 手机通过方案 A 的隧道访问这个 sidecar 的端口。

优点：安装/启动/重启由 Antigravity 管；缺点：仍然要自己写 UI，且 sidecar 的端口/token 机制可能随版本变化。  
**结论：适合作为“插件化分发”的后续形态，不是第一版的最短路径。**

---

## 8. 方案 E：自建官方 Remote Control（不建议）

技术上存在这些钩子：

- `--remote-control-proxy-server-url`
- `--remote-control-companion-url`
- `--remote-control-webrtc-mesh`
- `--remote-control-silence-timeout-seconds`

但如 1.3 所述，缺 WebChannel v2 服务端、伴生 Boq 应用、Google 账号体系。  
除非目标是研究协议/做安全评估，否则投入产出比极低；而且每次 Antigravity 更新都可能推倒重来。

---

## 9. 方案 F：远程桌面兜底

适合“浏览器 UI 里做不了”的桌面操作（原生文件对话框、编辑器窗口、浏览器、拖拽）。

- **RustDesk 自建**：VPS 跑 `hbbs`/`hbbr`，手机装 RustDesk；国内可用性好，免费，支持自建中继。
- **Sunshine + Moonlight**：局域网/低延迟场景最佳；手机装 Moonlight；需要 Nvidia/AMD/Intel 编码。
- **Windows RDP**：iPad/Android 有 RDP 客户端；需要 VPN/Tailscale 或公网端口（不推荐直接暴露 3389）。

建议把 RustDesk 作为“备用通道”，不替代方案 A。

---

## 10. 方案 G：保留官方 RC，只给手机做 Google 域名分流

如果你的核心诉求只是“不要让全局 VPN 影响手机其他 App”，这是零开发方案：

- iOS：Shadowrocket / Surge / sing-box，规则只把以下域名走代理：
  - `*.google.com`
  - `*.googleapis.com`
  - `*.gstatic.com`
  - `*.googleusercontent.com`
  - `antigravity.google.com`
- Android：Clash/sing-box 的规则模式，或 Per-app VPN 只勾选浏览器。

优点：官方移动端 UX、推送、PWA 全部保留；工作量 10 分钟。  
缺点：手机上仍然存在一个 VPN/代理配置；Google 账号与区域限制仍在；代理断了就不能用；对“完全不想碰 Google”的用户不满足。

### 10.1 进阶：不装 VPN App 的 DNS + SNI 透明代理

如果你连“手机上的 VPN 配置”都不想要，可以用 DNS 控制 + SNI 代理，让 `antigravity.google.com` 等 Google 域名在 DNS 层解析到你的 VPS，VPS 再按 SNI 把 TLS 流量原样转发给 Google：

```text
手机（Private DNS / DoT 指向你的 DNS）
  └─ antigravity.google.com → 你的 VPS IP
       └─ VPS: sniproxy / nginx stream（ssl_preread）
            └─ 按 SNI 转发到 Google 真实 IP（TLS 端到端，不 MITM）
```

- Android：设置 → 网络 → 私人 DNS，填你的 DoT 域名；其他 App 不受影响，也没有 VPN 图标。
- iOS：安装一个 DNS over HTTPS/DoT 配置描述文件（比 VPN 描述文件轻），或使用支持自定义 DNS 的浏览器。
- 需要覆盖的域名至少包括：`antigravity.google.com`、`accounts.google.com`、`*.googleapis.com`、`*.gstatic.com`、`*.googleusercontent.com`。
- 优点：无 VPN App、无全局分流、TLS 证书仍是 Google 的，不需要在手机上装 CA。
- 缺点：仍然依赖 Google 的伴生站和中继；DNS 配置比 VPN 更“隐蔽”但仍是系统级改动；SNI 代理要维护 Google 域名列表；Google 登录跳转可能涉及更多域名。

> 这条路线解决的是“VPN 影响手机”，不是“摆脱 Google”。如果你要的是后者，还是走方案 A。

---

## 11. 推荐实施路线（按投入排序）

### Phase -1：先试现成项目（约 30 分钟）

1. 下载 `agy-server` 的 Windows 发布，先跑：
   ```powershell
   agy-server doctor
   ```
2. 如果 doctor 全绿（语言服务器、CSRF、61 个补丁、网络），直接用它：
   ```powershell
   agy-server
   ```
   手机同一 Wi-Fi 扫码/密码访问；确认会话、Artifacts、终端、上传都正常。
3. 如果 doctor 有补丁不匹配/启动失败，记录失败项，再走下面的手工方案 A。  
4. 如果 `agy-server` 会强制开启 Google 官方桥且你无法接受，也走手工方案 A（手工方案不打开官方 RC）。

### Phase 0：30 分钟手工 MVP（家里 Wi-Fi）

1. `setx JETSKI_LS_PORT 58380`，重启 Antigravity。
2. 电脑浏览器确认 `https://127.0.0.1:58380/` 可用。
3. 安装 Caddy，写 4.3 的 `:8080` 配置，`caddy run`。
4. 手机同一 Wi-Fi 打开 `http://<电脑IP>:8080`，登录，打开一个会话。
5. 确认消息流、侧栏、Artifacts 正常；把页面加到主屏幕。

### Phase 1：1 天（可外网使用）

1. 香港 VPS + 域名 + Caddy（真实证书）。
2. frpc 或 SSH 反向隧道把 LS 的 **HTTP 端口**（如 58381）接到 VPS。
3. Basic Auth（或 mTLS/Tailscale）。
4. 手机 4G/5G 测试；确认断线重连。
5. 关掉全局 VPN，确认手机其他 App 不受影响。

### Phase 2：2–4 天（体验补齐）

1. hooks + ntfy/Bark 推送。
2. PWA 元数据/manifest 注入（可选）。
3. WebView 壳（可选）。
4. 端口 watchdog、服务自启、日志与告警。
5. 安全加固：mTLS 或 Tailscale ACL、fail2ban、限流、备份配置。

### Phase 3：可选（自研 App）

1. 评估 C1（CLI stream-json）或 C2（ACP）。
2. 先做“聊天 + 流式 + 审批”MVP，不追求 Artifacts/diff。
3. 如果要与桌面会话互通，再评估 C3（LS API），并接受升级风险。

---

## 12. 安全清单（必须做）

- **不要把 58380/58381 直接暴露到公网。** 它没有登录，只有 CSRF token；拿到页面就等于拿到你电脑的 Shell/文件写权限。
- 网关必须至少有：TLS + 强认证（Basic Auth 长密码 / mTLS / Tailscale 身份 / Cloudflare Access）。
- 公网暴露时加：fail2ban/限流、访问日志、非默认路径（可选）、IP 允许列表（如果手机 IP 固定）。
- Antigravity 以普通用户运行，不要管理员权限；启用其权限/沙箱设置，不要让 Agent 无限制执行。
- 给网关单独设一个强密码，不要复用其他密码；定期轮换。
- 手机丢失时，能远程停掉 Caddy/frpc 或改密码；建议保留一个“紧急关闭”脚本。
- 不要在公共 Wi-Fi 下使用 HTTP MVP；至少用 HTTPS。
- 备份 `Caddyfile`、`frpc.toml`、`hooks.json`，但不要把密码/token 提交到 Git。
- 遵守 Google/Antigravity 的服务条款；本方案不绕过模型计费/配额，模型请求仍然由桌面端发往 Google。**官方 FAQ 提到第三方软件/工具/服务访问 Antigravity 可能违反 ToS，存在账号暂停/终止风险；个人自用、不公开分享，风险相对可控，但请自行评估。**

---

## 13. 风险与待验证

| 风险/未知 | 影响 | 缓解 |
|---|---|---|
| UI 是 Electron 内嵌页面，非官方浏览器支持 | 升级后可能失效 | 锁定 Antigravity 版本；升级前在测试端口验证；保留旧版安装包 |
| 无 PWA manifest/SW | 不能像官方伴生站那样后台推送/全屏 | hooks + Bark/ntfy；WebView 壳 |
| 部分 Electron 功能缺失 | 文件对话框/编辑器窗口/通知不可用 | 用 RustDesk 兜底；或只在手机做聊天/审批 |
| 语言服务器崩溃后端口变化 | 网关 502 | `JETSKI_LS_PORT` 固定；watchdog 读日志更新上游 |
| 电脑休眠/断网 | 手机失联 | 开启防休眠；电源计划；UPS/常开小主机 |
| Google 字体/图标被墙 | 字体回退/图标缺失 | 实测影响；必要时网关代理字体或本地缓存 |
| 公网暴露被扫 | 被入侵/被当跳板 | 强认证 + 限流 + 不暴露 58380 + 日志 |
| 国内 VPS 备案/端口限制 | 443 不可用 | 用香港 VPS；或高位端口 + 域名 |
| 官方 RC 的账号/区域限制 | 官方路线不可用 | 本方案不依赖官方 RC；官方 RC 按 Google 账号地区判定，大陆账号可能不在可用地区 |
| Google ToS / 账号风控 | 第三方访问可能被判定违规，账号暂停/终止 | 个人自用、不公开分享、不经营代理；重要账号优先官方 RC；自行评估 |
| 反代 h2 长流/卡 spinner | 首页 200 但会话一直转圈 | 用 HTTPS+HTTP/2；Host 改写；不缓冲；优先用 agy-server（已处理） |
| 手机浏览器后台挂起 | 流式中断 | 回到前台/刷新；长任务用推送提醒 |

### 待实测项

- [ ] 手机真实 Safari/Chrome（非 headless）下的输入法、滚动、文件上传/下载
- [ ] Agent 审批按钮在手机上的交互
- [ ] Terminal 侧栏的交互
- [ ] 图片/HTML Artifact 的预览
- [ ] 长会话（数百条）滚动性能
- [ ] 断线重连、语言服务器重启后的页面恢复
- [ ] 屏蔽 `fonts.googleapis.com` / `*.gstatic.com` 后的 UI 降级情况
- [ ] Caddy/Nginx 反代完整跑通首页、会话、发送、审批、上传和 10 分钟长流（重点验证 h2 长流与 Host 改写）
- [ ] 手机 4G/5G 下经香港 VPS 的延迟与稳定性
- [ ] `agy-server doctor` 在 Antigravity 2.32.1 上是否全绿（未在本机实际安装）

---

## 14. 附录：关键证据与命令

### 14.1 本机关键路径

- 安装目录：`%USERPROFILE%\AppData\Local\Programs\antigravity`
- 语言服务器：`resources\bin\language_server.exe`
- 应用数据：`%USERPROFILE%\.gemini\antigravity`
- 日志：`%USERPROFILE%\AppData\Roaming\Antigravity\logs\language_server.log`
- UI 端口示例：`https://127.0.0.1:58380/`（以实际为准）

### 14.2 只读验证命令

```bash
# 取 CSRF token
curl -sk https://127.0.0.1:58380/ | grep -o '"csrfToken":"[^"]*"'

# 只读 RPC
curl -sk -X POST https://127.0.0.1:58380/exa.language_server_pb.LanguageServerService/GetRemoteControlInfo \
  -H "Content-Type: application/json" \
  -H "x-codeium-csrf-token: <token>" -d '{}'

# agentapi 读会话元数据
ANTIGRAVITY_LS_ADDRESS=127.0.0.1:58381 \
ANTIGRAVITY_CSRF_TOKEN=<token> \
language_server.exe agentapi get-conversation-metadata <conversation-id>
```

### 14.3 关键源码/二进制线索

- `app.asar/dist/main.js`：
  - `const targetPort = Number(process.env.JETSKI_LS_PORT) || DYNAMIC_PORT;`
  - `const HEADLESS = process.env.ELECTRON_OZONE_PLATFORM_HINT === 'headless';`
  - `window-all-closed` + `runInBackground`
- `app.asar/dist/languageServer.js`：
  - `--https_server_port`、`--csrf_token`、`--enable_sidecars`
- `language_server.exe --help`：
  - `--web_bundle_path`、`--remote-control-*`、`--persistent_mode`、`--api_server_url`
- UI bundle：
  - `window.__APP_CONFIG__`、`isRemoteControl`、`RemoteControlDetails_Transport`、`XChannelTransport`
- 官方文档：
  - `https://antigravity.google/docs/remote-control/`
  - `https://antigravity.google/docs/sidecars/`
  - `https://antigravity.google/docs/plugins/`
  - `https://antigravity.google/docs/hooks/`
  - `https://antigravity.google/docs/cli/headless/`
  - `https://antigravity.google/docs/cli/acp/`

### 14.4 验证截图

- `evidence/mobile-conversation.png`：手机尺寸下的会话视图
- `evidence/mobile-side-panel.png`：侧栏（Artifacts / Subagents / Terminal）
- `evidence/mobile-artifact.png`：Artifact 渲染
- `evidence/desktop-browser-ui.png`：桌面浏览器中的完整 UI

---

## 15. 最终建议

- **先试 `agy-server`。** 它已经把“方案 A + 移动端补丁 + 密码 + PWA”做成了成品，且有 Windows 发布；如果 `agy-server doctor` 在你的 2.32.1 上全绿，这是投入产出比最高的路线。
- **如果 `agy-server` 不兼容，或你不想依赖第三方项目，再走本文的手工方案 A。** 手工方案的优点是每个组件你都能掌控，缺点是移动端体验要自己补。
- **只想要手机聊天/看进度**，可以看 `porta`；**主要用 Antigravity IDE**，可以看 `antigravity-link-extension`。
- **外网访问优先香港 VPS + frp/SSH + Caddy。** 国内手机直达、无需全局 VPN；Tailscale/Cloudflare 作为备选，先实测再选。
- **推送用 hooks + Bark/ntfy**；不要期待本地 UI 有官方伴生站的推送。
- **不要自建官方 Remote Control 中继。** 除非你把它当协议研究项目。
- **把 RustDesk 作为兜底**，处理浏览器里缺失的桌面级操作。
- **如果最终想要原生 App**，从 C1（`agy` stream-json）开始，而不是从复刻官方 UI 开始；C1 的协议是公开的，维护成本最低。

---

> 本文只做方案与验证，不包含对 Antigravity 安装文件/配置的修改。  
> 下一步如果确认走方案 A，我可以按本文的 Phase 0/1 生成可直接运行的 Caddyfile、frpc.toml、启动脚本与 hooks 配置。

---

## 16. WorkBuddy"同账号远程"基线 与 Antigravity+自建中继+手机App 复刻评估（二轮调研）

> 用户目标已收窄：只要 WorkBuddy"同账号远程"那一层（手机与桌面共看/共驱动 任务·项目·会话·产物），账号与中继可自建、不走腾讯云。不评估 IM 聊天通道与远程桌面 Beta。

### 16.1 WorkBuddy 的真实机制（纠正前文表述）

- **云中继是 Centrifugo pub/sub，不是单条 WS 泵**：edge-sync 扩展内嵌 `centrifuge@5.5.3`；按账号 uid 划频道 `convmsg:{uid}`、`user:{uid}:conversations`、`user:{uid}:devices`、`executor:{deviceId}`；凭证 `POST /edge-cloud/credentials` 返回 `apisixPublishUrl`(HTTP publish) + `cfWsUrl`(WS)；小程序走 `wx.connectSocket`。
- **手机↔桌面命令面是 ACP**：channel-sdk 对 web/miniprogram/app 强制 `acpProvider`；映射 `prompt.submit→prompt`、`permission.grant→resolvePermission`、`session.load→loadSession`，流为 `session/update`；SDK 含 `session_new/load/prompt/cancel/request_permission/update`、`fs_read_text_file/fs_write_text_file`。
- **云缓存边界（重要）**：云只缓存**任务列表元数据**（`/console/as/conversations/v2`，`sinceSyncVersion` 增量 + cursor 分页 + `includeOnlineFlag`）与**产物字节**（桌面上传 netdrive SMH/EdgeOne → 签名 downloadUrl TTL 1h，按 path+mtime+size 缓存于 SQLite，100MB 上限 + 路径穿越防护）。**会话正文不云缓存**：本地 JSONL，`get_page` 游标分页 ≤10 轮/页 + `updateSeq` 增量 + 首屏合并在途 chunk 与待决 permission/AskUserQuestion/A2A 审批事件。
- **上传**：手机把图片/文件作为 COS 托管 http(s) URI 放入 prompt；桌面下载 ≤10MB 图片(30s 超时)→base64 内联→sha256 blobId 映射供反查。
- **配对是账号级**：侧栏静态小程序码（所有设备相同），同 uid 登录即进设备列表（`/devices/online` + presence 频道）；电脑之间另有 `migration.*`（tasks/spaces/automations，ZIP 分片 ≤50MB 经 EO）。
- **推送**：桌面 `POST .../notify/push`，事件 `task_finished/task_failed/wait_question/wait_approval`，`targetPlatforms:['all']`（app+小程序双通道），10s 去抖，任一设备正在查看则抑制（`session.viewing` presence 60s TTL）；**桌面须在线才能发出**。
- **断线恢复**：Centrifuge offset/epoch 恢复 + RingBuffer 重放(30s) + DedupCache(eventId) + Outbox(500 项/30s)。
- **安全**：逐频道 AES-GCM 加密；远程开关 + 沙箱/全权限模式。
- **两处澄清**：`workbuddy-baas-v2` 是"小程序工程预览编译器"（`https://miniprogram/` 是预览虚拟导航基址），**不是**远程通道；`task-transfer-popover` 是团队人工交接（`collab.task.handoff`），设备间迁移走 `migration.*`。

### 16.2 对 Antigravity 的含义与前文纠正

- **单机单手机的实时层不需要 pub/sub**：已实测 `/connect-websocket` 带 CSRF 头 Upgrade 返回 **101**；agy-server `wsrelay.go` 证明中继=不透明双向帧泵；官方 bundle 原生 WS 传输（`?useWebSocket=true` / `?wsTransport=3`）+ 移动 UA 布局即可覆盖 任务/会话/产物/审批 的实时看与驱动。
- **纠正 15 节前的 parity 表**：WorkBuddy 离线也**看不到会话正文**；其离线能力 = 任务列表元数据 + 产物签名 URL。因此 Antigravity 直代理路线的真实差距只剩三件：**离线/跨设备任务列表缓存、产物对象缓存（离线下载）、关屏推送**。
- **桥接协议二选一**：写 ACP↔Antigravity LSS RPC 翻译层（对标 WorkBuddy 命令面），或**直接中继 UI 自身 WS RPC 给移动 webview（推荐，更省）**，完全绕开 ACP 并复用已验证的移动布局与审批 UI。
- **桌面在线约束双方一致**：自建中继不能消除"桌面 LS 必须运行"。

### 16.3 参考架构与关键参数

- **形态 1（MVP）**：边缘 Caddy + frp/WireGuard/SSH 出站隧道 + 桌面 agy-server（Apache-2.0，复用其 proxy/wsrelay/patches/loopback/upload/auth）。部署级 1–3 天；含 PWA/WS-default/基本推送 4–8 天。
- **形态 2（产品化/多设备 parity）**：自建 relay（**Centrifugo 开源可自托管**，协议与 WorkBuddy 一致含 presence/历史恢复；或自定义 WS broker）+ 桌面 connector（出站 wss，发现并附着运行中 LS）+ 自建账号/逐频道令牌 + MinIO/S3 产物缓存 + ntfy/UnifiedPush/WebPush 推送。约 25–45 人日。
- **帧泵参数照抄 wsrelay**：读上限上行 256MiB/下行 16MiB；向手机侧 permessage-deflate(context takeover)；ping 30s/超时 15s；单消息写超时 2min；close code 透传映射；`GET /connect-websocket` 回 200 满足 bundle 的 priming fetch；默认 WS + liveness 探针放宽 30s + document head 提前拨号；保留 fetch 回退。
- **CSRF 轮换不断会话**：connector 监测 hub 文件 pid/端口变化重读 token，逐请求覆盖上游 `x-codeium-csrf-token`；relay 自持 `/auth` + 会话 cookie 作为**真正认证**（CSRF 不是认证）；服务的 HTML 注入 `isRemoteControl:true` 使产物走 ReadFile RPC（免独立 artifact 路由）。
- **配对一期单用户**：一次性 QR enrollment token（仅存哈希、短 TTL、单次）+ 256-bit 会话 cookie（仅存哈希、HttpOnly/SameSite=Lax/Secure）+ 设备列表/逐设备撤销/全撤 + loopback-only 管理面 + 登录限流；connector↔relay 上 mTLS。
- **推送一期**：connector 订阅 `StreamAgentStateUpdates`/`ProjectUpdatesStream` → relay → 前台 WS + iOS Bark/APNs/WebPush + Android 自托管 ntfy（同 VPS）；`hooks.json` webhook 作稳态备选；厂商通道/原生壳放二期。
- **离线二期**：relay 只读快照缓存（`GetAllCascadeTrajectories`/`GetCascadeTrajectorySteps`/`ReadFile`/`ConvertTrajectoryToMarkdown`），离线回 stale + 显著标识 + 禁写，重连按 `ProjectUpdatesStream` 失效；可选 VPS 无头 LS 作"常开空间"（明确告知与桌面会话不共享）。
- **产物文件桥**：受认证下载端点，按 `ArtifactSnapshot.artifact_absolute_uri` 白名单到项目目录（借鉴 agy-server 上传防穿越与 sidecar/loopback-fetch），文本产物用内联 content；分享链由 relay 生成短期签名 URL，替代腾讯 COS/SMH。
- **定时任务差距**：LSS 无 cron RPC；relay 侧调度器模拟（cron → `SendUserCascadeMessage`，`delivery_strategy=WHEN_IDLE`）。

### 16.4 手机 App 三路线与工作量

| 路线 | 内容 | 工作量 | 结论 |
|---|---|---|---|
| **R1 PWA/WebView 复用官方 bundle** | relay 注入 manifest(`display:standalone`、`start_url` 带 `?useWebSocket=true`)+apple meta+SW 缓存 bundle；手机 A2HS | **4–8 人日 MVP** | **首选** |
| R3 原生壳+官方 WebView+原生推送/文件桥 | iOS WKWebView+APNs(p8 直发，大陆可用)；Android WebView+前台服务长连或厂商通道；壳内 QR 配对/文件分享/保活重连 | +12–21 人日 | 补推送与后台短板；避免纯壳上架(App Store 4.2)，TestFlight/企业/sideload |
| R2 原生 Connect 客户端 | schema 障碍已消除：离线导出 **107 proto / 3138 消息 / 17 服务 / LSS 374 方法 / 118 步骤类型 / 18 审批交互 / FieldDiff 增量协议**（`Temp/taskC_mobile/proto_surface.json`、`rpc_surface.txt`） | 只读轻量视图 10–15；全量渲染+状态引擎 35–60 | 暂缓；永久落后官方 UI |
| 小程序 | 微信 web-view **个人主体禁用**、业务/服务器域名须 ICP 备案、不能用 IP | — | 个人自建不可行 |

### 16.5 中继选址与推送（大陆现实）

- 中继**只承载手机↔桌面 UI 流量**；模型调用仍由桌面经现有代理直连 Google。因此**国内 VPS + 备案域名 + frp/WireGuard 出站隧道完全可行且延迟最低**；HK 免备案但跨境长连有抖动；纯局域网用 IPv6+DDNS+Let's Encrypt DNS-01 或 Tailscale(自建 DERP)。
- iOS APNs/WebPush 大陆可用；Android FCM 失效 → 厂商通道（多需企业资质）或前台服务长连/ntfy。

### 16.6 与 WorkBuddy 的剩余差距

- 微信订阅消息通知（需小程序，不可复制；APNs/自建长连替代）。
- 产物自动回传分享（Antigravity 产物是桌面本地 URI；需中继文件桥+签名 URL）。
- 远程配置（官方远程 UI 锁定设置；agy-server 部分解锁 Customizations/规则编辑器）。
- 定时任务（无 cron RPC；relay 侧模拟）。
- 多设备/跨设备任务列表（需 pub/sub + 云列表缓存；形态 2）。

### 16.7 风险与待验证

- 风险排序：relay 被攻破 ≈ 桌面 shell；版本漂移破坏补丁（doctor + 钉版本 + fail-closed 回退直通）；真实移动网络传输稳定性；桌面离线体验缺口。
- 待验证：LS 对应用层 `{type:"ping"}` 帧是否回 pong（仅验证到 101）；hub 文件 csrfToken 字段名；桌面+手机+推送订阅三客户端并发 WS 上限；iOS A2HS/WebPush 真机到达率；Windows 关闭桌面后 standalone LS 共享 `~/.gemini` 的接管完整性（浏览器子代理/Artifacts 是否缺失）；`ArtifactSnapshot.content` 对二进制产物是否为空；agy-server `discover_windows.go` 在随机端口场景的发现稳定性。

### 16.8 结论

**能实现。** 推荐 **R1 + 形态 1** 先落地（4–8 人日拿到 WorkBuddy 核心平替：续聊/停止/状态/审批/产物），再按需补推送、离线缓存、原生壳；若要 WorkBuddy 全量多设备 parity 且不走腾讯云，则形态 2（自托管 Centrifugo + MinIO + ntfy + 自建账号/令牌服务，25–45 人日）。全程模型流量留在桌面现有代理，手机零 VPN。
