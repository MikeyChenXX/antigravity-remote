# Antigravity Remote（v3.1.0 存档版）

> **零信任私网直连 · 独立桌面托盘客户端 · 100% 原生 ConnectRPC 安卓端 · iOS 客户端 · ECS 动态中继**
>
> 不依赖 Google Remote Control 中继、无需公网域名与备案，通过 **自建 ECS WireGuard 私网 + `agy-coord` 账号动态路由 + 进程内 `wireguard-go` 独立 Windows 桌面程序 + Android 原生直连客户端（v3.1.0）/ iOS 客户端**，让手机与多台桌面 Antigravity 安全互通，实时同步会话、产物、代码变更、权限审批与交互式桌面终端。
>
> 本仓库已作为完整项目归档整理：**源码、CI 流水线、文档与所有默认配置均已脱敏**（不含任何实机 IP、证书私钥或本机账号路径），并可通过 **GitHub Releases (`v3.1.0`)** 或以下自动化工作流从零复现四端产物。

---

## 核心特性

- **Android 原生客户端（v3.1.0）**（`android-app/`）
  - **PC Antigravity 石墨浅色视觉**：3 区极简顶栏、PC 同构一级/二级侧边栏（`EdgeDrawerLayout`）、双层嵌套 4 控件输入区、浅灰融合用户气泡、去卡片化 AI 正文、默认折叠为单行摘要的步骤与思考流。
  - **离线内置字体与矢量图标**：离线内置开源 OFL **Inter**（400/500/600/700）与 **JetBrains Mono**（400/500）字体及 72 枚矢量图标，国内无 GMS 机型完整显示。
  - **100% 纯直连 ConnectRPC（移除隐藏 WebView）**：原生通过 SOCKS5 完成 `/__agy/sso` 会话 Cookie 建权与 401/302 自动续期，直连 46 个 Language Server ConnectRPC 接口（含 `JetboxSubscribeToSummaries` 全局实时列表流与 `StreamAgentStateUpdates` 5 字节帧/gzip 实时会话流）；仅 Google OAuth 与 Web Sidecar 按需弹出临时 WebView 并在关闭时销毁。
  - **完整工程与交互闭环**：
    - 粘性审批浮卡（支持命令/文件/计划/MCP/提问/外部验证全类型 `HandleCascadeUserInteraction`，支持跨会话待审批红点提醒）；
    - 模型分组与思考强度（支持 `Low` / `Medium` / `High` / `XHigh`，单变体模型自动隐藏强度条，实时配额与视觉能力识别）；
    - 多模态图片端侧 EXIF 纠偏缩放直传 + 4 MiB 分块文件上传 + `@` 工作区文件搜索 + `/` 斜杠指令；
    - 辅助面板工程套件：原生 Unified Diff 代码审阅、远程源码目录与文件阅览、标签式原生产物阅读器（支持整篇「挂入批注」）、桌面交互式实时终端（`CreateTerminal` / `StreamTerminalOutput` / `SendTerminalInput`）、本地端口与 Web Sidecar 预览、旁路临时追问（`SIDE_QUESTION`）、子智能体只读时间线与后台任务日志/停止；
    - 会话管理与安全撤回：双向同步置顶/重命名/删除、撤回前 `GetRevertPreview` 文件改动预警、Markdown 导出分享与 `agy://c/<cascadeId>` 深链。
- **Windows 独立托盘客户端（v3 Standalone）**（`desktop/`）
  - 基于 `AFSlayer/antigravity-server@c431d4a` 的完整可复现补丁 `desktop/patches/agy-server-v3.patch`：单文件 `AntigravityRemote.exe` 融合进程内 `wireguard-go`（gVisor userspace netstack）、`agy-server`、DPAPI 凭据加密与 Windows 系统托盘。
  - **免管理员提权、免装 Wintun 驱动**，自动避让 Clash/Mihomo TUN 并绑定物理网卡出站，支持睡眠唤醒自动重连。
  - **开机静默附着**：支持 `--autostart`（写入 `HKCU\...\Run`）与 `--no-launch-desktop` 参数，开机静默后台连入中继，既不主动弹出浏览器面板也不自动拉起 Antigravity 桌面客户端（待手动打开 Antigravity 后自动附着）。
- **iOS 客户端与双端共享隧道内核**（`ios-app/`）
  - `ios-app/TunnelCore/`：基于 Go 用户态 `wireguard-go` netstack + SOCKS5 + `Argon2id`/`HKDF`/SSO 鉴权逻辑，通过 `gomobile` 同时产出 iOS `TunnelCore.xcframework` 与 Android `TunnelCore.aar`。
  - `ios-app/AntigravityRemote/`：SwiftUI 客户端（iOS 17+ `WKWebsiteDataStore.proxyConfigurations` 绑定本地 SOCKS5、Keychain 凭据持久化、账号登录/手动 JSON 双模式、多 PC 切换与 `agy://` 深链）。
- **自建 ECS 中继与协调器**（`relay/`）
  - 单一 Go 二进制 `agy-coord` 完成 TLS 1.3 账号认证（`TCP 51821`）、WireGuard Peer（`UDP 51820`）动态分配与回收（`10.8.0.10–250`）、同账号多 PC 动态反代路由（`127.0.0.1:9080`）。
  - 关闭自由注册（仅管理员 CLI 分发账号）、公网关闭 `TCP 80/443`、关闭内核转发 `net.ipv4.ip_forward=0`，Caddy 仅监听 `wg0` 内网 `10.8.0.1:443`。
- **端到端零信任安全模型**
  - 客户端本地使用 `Argon2id + HKDF` 从账号密码派生两把独立密钥：`authKey` 发往 ECS 校验身份；`e2eKey` **永不离端**，仅用于同账号 PC 与手机间签发/校验 90 秒单次有效 HMAC-SHA256 `sso_ticket`，即使 ECS 失陷也无法冒充登录桌面端。

---

## 系统架构

```mermaid
flowchart TB
    subgraph Mobile["手机客户端 (Android v3.1.0 原生 ConnectRPC / iOS SwiftUI)"]
        AppUI["原生工作台 UI / SwiftUI WebView\n(Timeline / Approval Dock / Aux Tools / Live Terminal)"]
        Auth["Argon2id + HKDF\n(authKey -> ECS | e2eKey 仅本地留存)"]
        TC["TunnelCore (进程内 wireguard-go netstack -> 127.0.0.1 SOCKS5)"]
        RPC["AgyApiClient + LsRpcClient\n(原生 /__agy/sso Cookie + 46 ConnectRPC Unary/Stream)"]
        AppUI --> RPC --> TC
        Auth --> TC
    end

    subgraph ECS["自建 ECS 中继 (公网仅开 UDP 51820 / TCP 51821; ip_forward=0)"]
        WG["WireGuard wg0 (10.8.0.1/24)\n动态 Peer 10.8.0.10–250"]
        Coord["agy-coord\n(TLS 1.3 认证 + 动态反代网关 127.0.0.1:9080)"]
        Caddy["Caddy (仅监听 10.8.0.1:443 -> 127.0.0.1:9080)"]
        WG --> Caddy --> Coord
    end

    subgraph Desktop["Windows 桌面端 (AntigravityRemote.exe 单文件零 UAC)"]
        PCWG["进程内 wireguard-go netstack ListenTCP(8765)"]
        AgySrv["agy-server\n(校验 E2E SSO 票据 -> 签发 agy_session -> 注入 CSRF 转发)"]
        LS["本机 Antigravity Language Server\n(LanguageServerService ConnectRPC)"]
        PCWG --> AgySrv --> LS
    end

    TC -- "UDP 51820 (WireGuard) / TCP 51821 (首次登录)" --> WG
    Coord -- "按账号与目标 PC 动态路由至 10.8.0.x:8765" --> PCWG
```

---

## 仓库目录结构

| 目录 / 文件 | 说明 |
|---|---|
| `android-app/` | **Android 原生客户端（v3.1.0）**（Kotlin + AndroidX View + `TunnelCore.aar`），内置离线 Inter / JetBrains Mono 字体、PC 石墨视觉体系、全直连 ConnectRPC 客户端、`ProtocolAndModelsTest` 单测及 `scripts/verify-android-integrity.mjs` 静态校验脚本 |
| `desktop/` | **Windows PC 独立端**：`patches/agy-server-v3.patch`（基于 `AFSlayer/antigravity-server@c431d4a` 的完整 42 文件可复现补丁，含 `cmd/agy-pc` 托盘端、`--autostart`/`--no-launch-desktop` 与 `wgtunnel`/`coordclient`/`systray`）、`scripts/`（`switch-to-standalone.ps1`、`setup-desktop.ps1` 等）、`config/` 与 `winsw/` |
| `relay/` | **ECS 中继与协调器**：`agy-coord/` 完整 Go 源码与测试（v3 多 PC 账号路由、限流、设备吊销）、`setup-ecs.sh` 一键部署脚本、`Caddyfile` 与 `wg0.conf.template` |
| `ios-app/` | **iOS 工程与共享隧道内核**：`TunnelCore/`（Go 用户态 `wireguard-go` netstack + `gomobile` 绑定，供 iOS 与 Android 复用）及 `AntigravityRemote/`（SwiftUI 客户端 + `project.yml`） |
| `.github/workflows/` | 四端自动化构建流水线：`build-pc.yml`、`build-android.yml`、`build-ios.yml`、`build-relay.yml` |
| `docs/` | 架构设计、协议契约、v3 实施手册与历史演进归档（详见下方文档索引） |

> 所有二进制产物（`*.exe`、`*.apk`、`*.ipa`、`*.aar`）、上游克隆目录（`desktop/agy-server-src/`）及证书/私钥（`desktop/bundle/`、`*.pem`、`*.p12`）均通过 `.gitignore` 严格隔离，不进入 Git 源码树。

---

## 从零恢复与部署指南

若将来需要重新启用本方案，既可以直接下载 **GitHub Releases (`v3.1.0`)** 预编译产物，也可以通过 GitHub Actions 或本地环境从源码重新构建四端。

### 1. 部署 ECS 中继与账号协调器

在云安全组放行 `UDP 51820`（WireGuard）、`TCP 51821`（`agy-coord` TLS 1.3）与 `SSH`（**保持公网 `TCP 80/443` 关闭**）。将仓库 `relay/` 上传至 Ubuntu/Debian ECS 服务器后执行：

```bash
# 方式 A：自动检测/安装 Go 1.24 并现场编译 agy-coord
sudo bash /tmp/relay/setup-ecs.sh \
  --public-ip <ECS_PUBLIC_IP> \
  --wg-port 51820 \
  --coord-port 51821

# 方式 B：搭配 Release 中的 agy-coord-linux-amd64（或 arm64）跳过服务器上编译
sudo bash /tmp/relay/setup-ecs.sh \
  --public-ip <ECS_PUBLIC_IP> \
  --wg-port 51820 \
  --coord-port 51821 \
  --coord-bin /tmp/agy-coord-linux-amd64
```

通过管理员 CLI 创建和运维账号（关闭自由注册）：

```bash
sudo agy-coord user add <username> --password "<至少8位强密码>"
sudo agy-coord user list
sudo agy-coord user passwd <username> --revoke-devices
sudo agy-coord device list
sudo agy-coord device revoke <deviceId>
```

> 可选：如需 Android 端预置自签根证书而不依赖系统用户证书导入，可将新服务器 `/etc/agy-coord/pki/root.crt` 内容写入仓库 Secret `AGY_ROOT_CA_PEM` 后重新触发 `Build Android Signed APK`。

### 2. 运行 Windows 桌面端

从 Release `v3.1.0`（或 Actions `Build PC Standalone EXE`）下载 `AntigravityRemote.exe`，放至任意目录直接双击运行（无需管理员权限、无需安装 Wintun）：

1. 首次运行会自动打开本机浏览器 `http://127.0.0.1:<随机端口>/` 登录页；
2. 填入中继服务器地址（`<ECS_PUBLIC_IP>:51821`）与管理员分配的账号密码（可勾选「开机自动启动」）；
3. 凭据通过 Windows DPAPI 加密保存至 `%USERPROFILE%\.agy-remote\account.dpapi`，后续托盘静默运行（开机自启以 `--autostart` 启动，仅后台连网，不弹窗也不主动拉起 Antigravity 桌面端）。

### 3. 安装并登录手机端

- **Android（`AntigravityRemote-android.apk`）**：
  1. 从 Release `v3.1.0`（或 Actions `Build Android Signed APK`）下载安装；
  2. 登录页输入协调服务器地址（`<ECS_PUBLIC_IP>:51821`）与同一账号密码，自动完成 3 步零信任建连与原生 `/__agy/sso` 会话建权；
  3. 左滑边栏管理多项目与会话、自动化 Sidecar 与自定义配置；右上角辅助面板（`◫`）打开 Diff 审阅、源码浏览、产物阅读与批注、桌面实时终端与本地端口预览；底部设置面板支持多台 PC 一键切换。
- **iOS（`AntigravityRemote-unsigned.ipa`）**：
  1. 使用 AltStore / SideStore 或个人开发者证书重签安装；
  2. 在登录页展开「Server & Advanced」填入 `<ECS_PUBLIC_IP>:51821`，点击「Install ECS Root Certificate in Safari」安装根证书并在 **设置 > 通用 > 关于本机 > 证书信任设置** 开启完全信任，随后输入账号密码连接。

---

## CI/CD 构建与本地源码编译

| 工作流 | 触发路径 | 产物 |
|---|---|---|
| [.github/workflows/build-pc.yml](.github/workflows/build-pc.yml) | `desktop/patches/agy-server-v3.patch` | `AntigravityRemote.exe`、`agy-remote-cli.exe`（含全量 Go 单测与 `gofmt` 校验） |
| [.github/workflows/build-android.yml](.github/workflows/build-android.yml) | `android-app/**`、`ios-app/TunnelCore/**` | `TunnelCore.aar` + `apksigner` 验签通过的 `AntigravityRemote-android.apk` |
| [.github/workflows/build-ios.yml](.github/workflows/build-ios.yml) | `ios-app/**` | `TunnelCore.xcframework` + `AntigravityRemote-unsigned.ipa` |
| [.github/workflows/build-relay.yml](.github/workflows/build-relay.yml) | `relay/**` | `agy-coord-linux-amd64`、`agy-coord-linux-arm64`、`SHA256SUMS.txt` |

**可选 GitHub Secrets**：
- `AGY_ROOT_CA_PEM`：将自建 ECS Caddy 根 CA 预置到 Android `@raw/agy_root_ca` 与 `network_security_config.xml`；
- `ANDROID_KEYSTORE_BASE64` / `ANDROID_KEYSTORE_PASSWORD`：固定 Release PKCS12 签名密钥（未配置时自动生成临时密钥）。

**本地源码构建与校验参考**：

```powershell
# 1. 复现并构建 Windows PC 客户端
git -c core.autocrlf=false clone https://github.com/AFSlayer/antigravity-server.git agy-server-src
git -C agy-server-src -c core.autocrlf=false checkout c431d4a
git -C agy-server-src -c core.autocrlf=false apply ..\desktop\patches\agy-server-v3.patch
Push-Location agy-server-src
$env:AGY_SKIP_GEMINI_CONFIG_SYNC = "1"
go test -ldflags="-checklinkname=0" ./cmd/... ./internal/assets ./internal/auth ./internal/config ./internal/coordclient ./internal/httpenc ./internal/loopback ./internal/lsproc ./internal/systray ./internal/ui ./internal/wgtunnel
go build -ldflags="-H=windowsgui -s -w -checklinkname=0" -o AntigravityRemote.exe .\cmd\agy-pc
Pop-Location

# 2. 运行 ECS 协调器与 TunnelCore 单元测试
Push-Location relay/agy-coord; go test -v ./...; Pop-Location
Push-Location ios-app/TunnelCore; go test -v -ldflags="-checklinkname=0" ./...; Pop-Location

# 3. 运行 Android 静态完整性检查
node android-app/scripts/verify-android-integrity.mjs --phase=all
```

---

## 文档索引

- **总体部署手册（v3）**：[docs/实施方案-v3-账号直连与独立客户端.md](docs/实施方案-v3-账号直连与独立客户端.md)
- **Android v3.1.0 UI 重设计与直连架构设计**：[docs/superpowers/specs/2026-11-19-android-redesign-direct-rpc-design.md](docs/superpowers/specs/2026-11-19-android-redesign-direct-rpc-design.md)
- **Android ConnectRPC 字段级协议契约**：[docs/superpowers/specs/2026-11-19-android-direct-rpc-wire-contract.md](docs/superpowers/specs/2026-11-19-android-direct-rpc-wire-contract.md)
- **Android v3.1.0 实施计划**：[docs/superpowers/plans/2026-11-19-android-redesign-direct-rpc.md](docs/superpowers/plans/2026-11-19-android-redesign-direct-rpc.md)
- **早期方案与技术调研**：[docs/Antigravity-远程访问方案.md](docs/Antigravity-远程访问方案.md)、[docs/实施方案-自建中继与手机App.md](docs/实施方案-自建中继与手机App.md)、[docs/实施方案-v2.md](docs/实施方案-v2.md)
