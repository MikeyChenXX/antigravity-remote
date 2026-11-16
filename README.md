# Antigravity 手机远程访问（v2 自建方案）

不依赖 Google Remote Control 中继、无需公网域名与备案，通过 **国内 ECS WireGuard 私网 + 标准版 Caddy 内网反代 + 定制版 `agy-server` + iOS 免费自签单 App**，让手机与 Windows 桌面共享同一套 Antigravity 2.32.1 会话、产物与审批。

## 目录结构

- `desktop/`：定制编译的 Windows 服务端 `agy-server.exe`、可复现补丁 `patches/agy-server-v2.patch`、配置模板、WinSW 系统服务定义与一键安装/止损脚本
- `relay/`：国内 ECS `setup-ecs.sh` 一键脚本、`Caddyfile` 与 `wg0.conf.template`
- `ios-app/`：`TunnelCore`（Go 用户态 `wireguard-go` netstack + 本地 `127.0.0.1` SOCKS5）与 `AntigravityRemote`（iOS 17+ SwiftUI + `WKWebView` 工程，分配独立 WireGuard IP `10.8.0.3`）
- `android-app/`：Android 原生壳工程（Kotlin + `AndroidX WebView` `ProxyController`，复用 `ios-app/TunnelCore` 编译生成的 `TunnelCore.aar`，分配独立 WireGuard IP `10.8.0.4`）
- `.github/workflows/build-ios.yml`：GitHub Actions（`macos-latest`）自动构建未签名 `.ipa`
- `.github/workflows/build-android.yml`：GitHub Actions（`ubuntu-latest`）自动构建已签名且可内置信任 `root.crt` 的 `.apk`
- `docs/实施方案-v2.md`：完整部署与运维操作手册

## 快速开始

详细步骤见 [docs/实施方案-v2.md](docs/实施方案-v2.md)：

1. **ECS 中继**：在安全组仅放行 `UDP 51820` + `SSH`（关闭 TCP 80/443），在 ECS 上运行 `sudo bash relay/setup-ecs.sh --public-ip <ECS_IP>`，取回 `/root/agy-client-bundle/` 中的 `root.crt`、`desktop-wg0.conf` 和 `ios-tunnel-config.json`。
2. **Windows 桌面端**：导入 `desktop-wg0.conf` 到 WireGuard 并启动，运行 `.\desktop\scripts\setup-desktop.ps1`，再以管理员身份运行 `.\desktop\scripts\install-service.ps1` 注册后台服务与防火墙白名单。
3. **Android 手机端（推荐优先跑通）**：推送至 GitHub 私有仓库触发 `Build Android Signed APK`，下载 `AntigravityRemote-android.apk` 直接安装，导入 `android-tunnel-config.json`（已内置信任 `root.crt` 无需手动安装系统证书）即可使用。
4. **iOS 手机端（保留并支持同时在线）**：推送至 GitHub 私有仓库触发 `Build iOS Unsigned IPA`，下载 `.ipa` 通过 SideStore/AltStore 免费签名安装；在 iPhone 安装并完全信任 `root.crt`，打开 App 粘贴 `ios-tunnel-config.json` 即可全屏使用。
