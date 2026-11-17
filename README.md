# Antigravity 手机远程访问（v3 独立客户端 & 账号直连 + v2 兼容）

不依赖 Google Remote Control 中继、无需公网域名与备案，通过 **国内 ECS WireGuard 私网 + `agy-coord` 账号动态路由 + 进程内 `wireguard-go` 独立桌面端 + Android/iOS 原生 App**，让手机与 Windows 桌面靠账号自动打通连接并共享 Antigravity 会话、产物与审批。

## 目录结构

- `desktop/`：
  - `bin/AntigravityRemote.exe`：融合 `wireguard-go`（userspace netstack）、`agy-server`、DPAPI 凭据存储与 Windows 系统托盘的单文件桌面程序（普通用户权限运行，免装 Wintun 驱动）
  - `bin/agy-remote-cli.exe`：命令行诊断工具（含 `doctor` 等子命令）
  - `patches/agy-server-v3.patch`：基于 `AFSlayer/antigravity-server` (`c431d4a`) 的完整可复现补丁
  - `scripts/switch-to-standalone.ps1`：从 v2 WinSW/WireGuard 系统服务平滑切换至单文件独立程序的脚本
- `relay/`：
  - `agy-coord/`：ECS 账号与 WireGuard Peer 协调器 + 按账号动态反代网关
  - `setup-ecs.sh`、`Caddyfile`：Ubuntu/Debian ECS 一键部署脚本与 Caddy 配置
- `ios-app/`：`TunnelCore`（Go 用户态 `wireguard-go` netstack + 本地 SOCKS5 + 账号登录/E2E SSO/多 PC 切换）与 `AntigravityRemote`（iOS 17+ SwiftUI + `WKWebView` 工程）
- `android-app/`：Android 原生壳工程（Kotlin + `AndroidX WebView` `ProxyController` + 账号登录/多 PC 切换，复用 `TunnelCore.aar`）
- `.github/workflows/`：`build-pc.yml`、`build-android.yml`、`build-ios.yml`
- `docs/实施方案-v3-账号直连与独立客户端.md`：v3 完整部署与使用手册（旧版静态密钥手册见 [docs/实施方案-v2.md](docs/实施方案-v2.md)）

## 快速开始（v3 账号版）

详细步骤见 [docs/实施方案-v3-账号直连与独立客户端.md](docs/实施方案-v3-账号直连与独立客户端.md)：

1. **ECS 中继与账号分发**：在云安全组放行 `UDP 51820`、`TCP 51821` 与 `SSH`（关闭公网 `TCP 80/443`），运行 `sudo bash relay/setup-ecs.sh --public-ip <ECS_IP>`，并用 `sudo agy-coord user add <username>` 创建账号。
2. **Windows 桌面端**：直接双击 `desktop\bin\AntigravityRemote.exe`（无需管理员权限），首次启动会自动打开本机登录卡片，输入服务器地址与账号密码即可一键组网；后续开机静默在系统托盘自连。
3. **手机端（Android / iOS）**：在 App 内输入同一账号密码即可自动建连并免二次密码单点登录；同账号多台电脑时可在设置面板一键切换目标电脑。
