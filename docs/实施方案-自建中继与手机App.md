# 实施方案：桌面 Antigravity + 自建账号中继 + 手机 App

> 目标：复刻 WorkBuddy"同账号远程"效果——手机与桌面共看/共驱动 **任务 · 项目(空间) · 会话 · 产物**，含审批与推送；账号与中继**完全自建**，不经腾讯云 / Google 中继；手机零 VPN。  
> 范围：不含 IM 聊天通道（微信客服/公众号/企微/元宝）、不含远程桌面 Beta。  
> 依据：[Antigravity-远程访问方案.md](Antigravity-远程访问方案.md) §2/§4/§16 的实测与调研结论。  
> 版本：v1.0（2026-11-16）。本文所有配置/脚本均为可直接落地的模板；`REPLACE_*` 为需替换占位符。

---

## 0. 里程碑总表

| 阶段 | 交付 | 人日 | 退出标准 |
|---|---|---|---|
| P0 基线验证 | 端口/token 发现脚本、WS 101 探针、`agy-server doctor` 全绿 | 0.5 | 探针 101；doctor 无 red |
| P1 桌面侧 | agy-server 常驻 + 自启 + hub watchdog | 0.5–1 | 本机 `https://127.0.0.1:8765` 登录后可用 |
| P2 中继侧 | 国内 VPS(备案域名)+frp 或 WG；边缘 Caddy TLS+认证 | 1–2 | 手机 4G 打开域名可登录 |
| P3 手机 PWA | manifest/SW/图标注入、A2HS、强制 WS | 1–2 | 主屏图标全屏启动；会话/审批/产物可用 |
| P4 推送 | hooks→ntfy 最小版；Connect 流订阅 bridge；查看抑制/去抖 | 2–3 | 关屏收到 完成/待审批 通知 |
| P5 离线与产物桥（可选） | MinIO + 签名 URL + 只读快照缓存 | 3–5 | 桌面关机后手机可看任务列表与产物 |
| P6 原生壳（可选） | WKWebView/WebView + APNs/前台长连 + 文件桥 | 12–21 | TestFlight/sideload 可装 |
| P7 形态 2 全量 parity（可选） | 自托管 Centrifugo + 账号/令牌 + presence/outbox | 25–45 | 多设备任务列表/跨设备一致 |

**推荐顺序：P0→P1→P2→P3（4–8 人日拿到核心平替）→P4→按需求选 P5/P6/P7。**

组件与版本基线：

| 组件 | 版本/来源 | 作用 |
|---|---|---|
| Antigravity | 2.32.1（钉住；升级前跑 doctor） | 执行面：LS + 官方 Web UI |
| agy-server | AFSlayer/antigravity-server v0.2.70+（Apache-2.0） | 桌面代理：认证/会话/限流/移动补丁/WS 帧泵/分块上传/PWA 图标 |
| Caddy | v2.8+ | 边缘 TLS + h2 + 流式反代 + PWA 注入 |
| frp | v0.60+（或 WireGuard） | 桌面出站隧道，免公网 IP |
| ntfy | 自托管（同 VPS） | Android/通用推送；iOS 用 Bark/APNs/WebPush |
| MinIO（P5） | 最新稳定 | 产物/图片对象缓存，替代腾讯 COS/SMH |
| Centrifugo（P7） | v5（开源可自托管） | 与 WorkBuddy 同构的 pub/sub + presence + 历史恢复 |

---

## 1. 目标架构

### 1.1 形态 1（MVP，P0–P4）

```text
手机 PWA/WebView（官方 UI 移动布局，?useWebSocket=true）
   │ HTTPS + WSS（agy.example.com，TLS1.3，h2）
   ▼
边缘 Caddy（国内 VPS / 或家里 LAN）
   │  ├─ TLS 终止 + 可选 mTLS/basic 第二层
   │  ├─ PWA 注入（manifest/SW/apple meta）
   │  └─ reverse_proxy 127.0.0.1:18765（flush_interval -1）
   ▼  frp TCP（桌面出站，TLS+token）或 WireGuard
桌面 agy-server（127.0.0.1:8765）
   │  ├─ 密码/PBKDF2 + 会话 cookie + 限流 + QR enrollment
   │  ├─ bundle 补丁（origin/移动 UX/WS-default/liveness）
   │  ├─ /connect-websocket 不透明帧泵（deflate/ping/close code）
   │  └─ Host/Origin/CSRF 规范化 → LS
   ▼
Antigravity LS（127.0.0.1:<httpsPort>/<httpPort>，hub 文件发现）
   └─ 模型调用仍走桌面现有代理直连 Google（不出中继）
```

要点：

- **账号层**：一期单用户 = agy-server 密码 + 会话 + 设备撤销；"同账号"语义由边缘域名 + 会话 cookie 承担；多用户/多设备见 P7。
- **认证边界**：CSRF token **不是认证**；真正认证是 agy-server 会话（+边缘 mTLS 可选）。relay/边缘被攻破 ≈ 桌面 shell，按 §10 加固。
- **桌面在线约束**：与 WorkBuddy 一致，实时驱动需 LS 运行；离线可见性见 P5。

### 1.2 形态 2（P7，全量 parity）

在形态 1 之上把"列表/presence/推送"换成自托管 Centrifugo pub/sub（与 WorkBuddy 同构），UI RPC 仍走 WS 帧泵隧道：

```text
手机 ── Centrifugo WSS（JWT，按 uid 频道）── 自建 relay
桌面 connector ── 出站 WSS ── relay（订阅 executor:{deviceId}，发布 convmsg:{uid}）
                 └─ 同时维持 /connect-websocket 帧泵隧道供 UI RPC
relay ── MinIO（产物/图片）── ntfy/APNs（推送）── 账号/令牌服务（替代 /edge-cloud/credentials）
```

---

## 2. P0 基线验证（0.5 人日）

### 2.1 环境清单

- Windows 11 桌面，Antigravity 2.32.1 已登录、可正常跑 Agent。
- 设置 → 开启 **Keep In Menu Bar / runInBackground**（关窗不杀 LS）；电源计划"插电不休眠"。
- 国内 VPS（已备案域名）或 HK VPS（免备案）或纯 LAN；域名 `agy.example.com` 解析到 VPS。
- 手机：iOS 16.4+（WebPush）或 Android（ntfy/前台长连）。
- 工具：Caddy、frp（或 WireGuard）、Node 22+（P4 bridge）、PowerShell 7。

### 2.2 端口与 token 发现脚本 `discover-ls.ps1`

```powershell
# 只打印端口/pid；token 单独写入受 ACL 保护的本地文件，绝不进日志
$hub = Get-ChildItem "$env:USERPROFILE\.gemini\antigravity\daemon\hub_*.json" |
  Sort-Object LastWriteTime -Descending |
  Where-Object { Get-Process -Id (Get-Content $_.FullName -Raw | ConvertFrom-Json).pid -ErrorAction SilentlyContinue } |
  Select-Object -First 1
if (-not $hub) { throw "no live hub file; start Antigravity first" }
$j = Get-Content $hub.FullName -Raw | ConvertFrom-Json
"httpsPort=$($j.httpsPort) httpPort=$($j.httpPort) pid=$($j.pid) ver=$($j.lsVersion)"
# 注意：固定 JETSKI_LS_PORT 时 httpPort 不一定 = httpsPort+1，一律以本文件为准
$tok = $j.csrfToken
if (-not $tok) {  # 字段缺失时回退抓 HTML
  $tok = (Invoke-WebRequest -Uri "https://127.0.0.1:$($j.httpsPort)/" -SkipCertificateCheck).Content |
    Select-String -Pattern '"csrfToken":"([^"]+)"' | ForEach-Object { $_.Matches[0].Groups[1].Value }
}
$dst = "$env:USERPROFILE\.agy-remote\ls-token.txt"
Set-Content -Path $dst -Value $tok -NoNewline
icacls $dst /inheritance:r /grant:r "$env:USERNAME:(R,W)" | Out-Null
"token written to $dst (ACL restricted)"
```

### 2.3 WS 通道探针 `probe-ws.ps1`（期望 101）

```powershell
$tok = Get-Content "$env:USERPROFILE\.agy-remote\ls-token.txt" -Raw
$p = (./discover-ls.ps1 | Select-String 'httpsPort=(\d+)').Matches[0].Groups[1].Value
curl.exe -sk -m 8 -i -o - `
  -H "Connection: Upgrade" -H "Upgrade: websocket" `
  -H "Sec-WebSocket-Version: 13" -H "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==" `
  -H "x-codeium-csrf-token: $tok" -H "Origin: https://127.0.0.1:$p" `
  "https://127.0.0.1:$p/connect-websocket" | Select-Object -First 6
# 期望首行: HTTP/1.1 101 Switching Protocols
```

### 2.4 agy-server 安装与 doctor

```powershell
irm https://raw.githubusercontent.com/AFSlayer/antigravity-server/main/scripts/install-desktop.ps1 | iex
# 或手动: releases/latest -> agy-server_windows_amd64.zip -> 解压 -> Unblock-File
agy-server doctor     # 全绿才继续；补丁失配项记录并用 --disable-patch 隔离
agy-server passwd     # 设置强密码（>=16 字符随机）
```

**P0 验收**：探针 101；doctor 无 red；`agy-server` 启动后本机浏览器 `https://127.0.0.1:8765`（或 http，见 P1）登录可见会话列表。

---

## 3. P1 桌面侧（0.5–1 人日）

### 3.1 配置 `~/.agy-remote/config.json`

```json
{
  "port": 8765,
  "bind_addr": "127.0.0.1",
  "public_url": "https://agy.example.com",
  "workspace_root": "D:\\",
  "session_days": 30,
  "trusted_proxies": ["127.0.0.1/32"],
  "mobile_ux": true
}
```

- `bind_addr=127.0.0.1`：只经 frp/WG/边缘 Caddy 暴露，**不直接监听公网/LAN**。
- LAN-only 变体：边缘 Caddy 跑在本机（§4.4），`public_url` 改 `https://<LAN_IP>:8443`。
- 不要加 `--no-mobile-patches`；WS 帧泵保持开启（默认）。仅当边缘网络破坏压缩帧时才 `AGY_WS_RELAY=off`。

### 3.2 启动与自启

```powershell
# 交互首跑（会开 loopback 控制面板 + QR）
agy-server
# 自启：任务计划程序，登录时触发，最高权限否
schtasks /Create /TN "AgyServer" /TR "\"$env:LOCALAPPDATA\Programs\agy-server\agy-server.exe\"" /SC ONLOGON /RL LIMITED /F
```

- Antigravity 本体 likewise 登录自启（托盘常驻）。agy-server 本地模式会附着已运行 LS；未运行时它会拉起桌面 App。
- **已知副作用**：agy-server 会把 `~/.gemini/config/config.json` 的 `remoteControlEnabled` 置 true（官方 Google 桥可能同时建连）。若要求"桌面也不连 Google RC"：启动后在设置关闭 Remote Control 并回归测试；若 UI 异常则接受并存或改手工代理（方案.md §4）。

### 3.3 hub watchdog `watch-ls.ps1`（LS 重启/换端口时重启 agy-server）

```powershell
$state = "$env:USERPROFILE\.agy-remote\watch.pid"
while ($true) {
  $live = Get-ChildItem "$env:USERPROFILE\.gemini\antigravity\daemon\hub_*.json" |
    Sort-Object LastWriteTime -Descending |
    ForEach-Object { (Get-Content $_.FullName -Raw | ConvertFrom-Json) } |
    Where-Object { Get-Process -Id $_.pid -ErrorAction SilentlyContinue } | Select-Object -First 1
  if ($live) {
    $old = if (Test-Path $state) { Get-Content $state -Raw } else { "" }
    if ("$($live.pid):$($live.httpsPort)" -ne $old) {
      Set-Content $state "$($live.pid):$($live.httpsPort)"
      if ($old) { Restart-Service AgyServer -ErrorAction SilentlyContinue; schtasks /End /TN "AgyServer"; schtasks /Run /TN "AgyServer" }
    }
  }
  Start-Sleep -Seconds 5
}
```

（若把 agy-server 注册为 Windows 服务则用 `Restart-Service`；否则用 schtasks 结束+运行。）

### 3.4 防火墙

- 入站仅允许：边缘 Caddy 端口（LAN 变体 8443，作用域=专用网络）。
- **不**放行 8765/58380/58381 到 LAN/公网；不开 UPnP；不做路由器端口映射。

**P1 验收**：重启 LS（或重启 Antigravity）后 60s 内 agy-server 自动恢复；本机登录态不掉（CSRF 由 agy-server 持久化规范化）。

---

## 4. P2 中继侧（1–2 人日）

三选一：**A 国内 VPS+frp（推荐，延迟最低）**、B WireGuard、C 纯 LAN。模型流量不出中继，故国内 VPS 完全可行。

### 4.1 A：frp 隧道

`frps.toml`（VPS）：

```toml
bindPort = 7000
proxyBindAddr = "127.0.0.1"   # 转发端口只绑 loopback，公网不可直连
auth.method = "token"
auth.token = "REPLACE_LONG_RANDOM"
transport.tls.force = true
```

`frpc.toml`（桌面）：

```toml
serverAddr = "REPLACE_VPS_IP_OR_DOMAIN"
serverPort = 7000
auth.method = "token"
auth.token = "REPLACE_LONG_RANDOM"
transport.tls.enable = true

[[proxies]]
name = "agy"
type = "tcp"
localIP = "127.0.0.1"
localPort = 8765
remotePort = 18765

[[proxies]]
name = "agy-push"          # P4 查看抑制心跳回传
type = "tcp"
localIP = "127.0.0.1"
localPort = 8790
remotePort = 18790
```

VPS 防火墙：仅 80/443（Caddy）+ 7000（frps，最好限源 IP）；18765 不对外。
桌面 frpc 自启：`schtasks /Create /TN "AgyFrpc" /TR "C:\tools\frp\frpc.exe -c C:\tools\frp\frpc.toml" /SC ONLOGON /F`。

### 4.2 B：WireGuard 替代 frp

VPS `/etc/wireguard/wg0.conf`：

```ini
[Interface]
Address = 10.8.0.1/24
ListenPort = 51820
PrivateKey = REPLACE_VPS_KEY
[Peer]
PublicKey = REPLACE_DESKTOP_KEY
AllowedIPs = 10.8.0.2/32
```

桌面 wg0：`Address=10.8.0.2/24`，`Endpoint=VPS:51820`，`AllowedIPs=10.8.0.1/32`，`PersistentKeepalive=25`。
边缘 Caddy 上游改 `10.8.0.2:8765`；agy-server `trusted_proxies` 加 `10.8.0.1/32`。

### 4.3 边缘 Caddy（VPS）`/etc/caddy/Caddyfile`

```caddyfile
{
    email you@example.com
}

agy.example.com {
    encode zstd gzip

    # 可选第二层：mTLS（推荐公网暴露时）或 basic_auth 二选一
    # tls {
    #     client_auth {
    #         mode require_and_verify
    #         trust_pool file /etc/caddy/client-ca.crt
    #     }
    # }

    # PWA 静态件（manifest/SW/图标/离线壳）
    handle_path /_pwa/* {
        header Service-Worker-Allowed /
        root * /var/www/agy-pwa
        file_server
    }

    # P4：PWA 查看心跳 → 桌面 push-bridge（经第二条 frp 隧道；剥前缀）
    handle_path /__push/* {
        reverse_proxy 127.0.0.1:18790 {
            transport http { versions 1.1 }
        }
    }

    # 其余全部 → 桌面 agy-server；PWA 注入仅作用于 HTML，不缓冲 RPC 流
    handle {
        @html path / /index.html
        replace @html `<head>` `<head><link rel="manifest" href="/_pwa/manifest.webmanifest"><meta name="apple-mobile-web-app-capable" content="yes"><meta name="apple-mobile-web-app-status-bar-style" content="black-translucent"><meta name="theme-color" content="#111111">`
        replace @html `</body>` `<script>if('serviceWorker' in navigator)navigator.serviceWorker.register('/_pwa/sw.js',{scope:'/'})</script></body>`
        reverse_proxy 127.0.0.1:18765 {
            flush_interval -1
            transport http { versions 1.1 }
            header_up X-Forwarded-Host {host}
            header_up X-Forwarded-Proto {scheme}
        }
    }

    log {
        output file /var/log/caddy/agy.access.log
        format json
    }
}
```

注意：

- `flush_interval -1` 必须；**不要**对 `application/grpc-web` 开 gzip（Caddy 默认不压上游流；`encode` 只压可压缩类型，若发现流异常改 `encode zstd gzip` 为仅 html/css/js  mime 白名单）。
- 保留 Host / X-Forwarded-Host / Origin：agy-server 的 `sameOriginUpgrade` 依赖它们做 WS Origin 校验。
- 访问日志**不得**记录 Cookie/Authorization/请求体；`/_pwa/` 与 sidecar capability URL 不入共享日志。
- fail2ban jail 匹配 Caddy json 日志 401/403 爆发；或 Caddy 限流插件。

### 4.4 C：纯 LAN 变体

本机 Caddy：

```caddyfile
https://192.168.5.3:8443 {
    tls internal
    reverse_proxy 127.0.0.1:8765 {
        flush_interval -1
        transport http { versions 1.1 }
    }
}
```

手机安装并信任 Caddy 根证书（`caddy trust` 导出 `pki/authorities/local/root.crt`；iOS 还需"设置→通用→关于本机→证书信任设置"启用完全信任），否则麦克风/剪贴板/WebPush 等 secure-context 能力受限。

**P2 验收**：手机 4G（关 Wi-Fi）打开 `https://agy.example.com` → agy-server 登录页 → 登录后会话列表可见；`curl -I https://agy.example.com` 证书链有效、h2 协商成功。

---

## 5. P3 手机 PWA（1–2 人日）

### 5.1 边缘静态目录 `/var/www/agy-pwa/`

`manifest.webmanifest`：

```json
{
  "name": "Antigravity Remote",
  "short_name": "Antigravity",
  "start_url": "/?useWebSocket=true",
  "scope": "/",
  "display": "standalone",
  "background_color": "#111111",
  "theme_color": "#111111",
  "icons": [
    { "src": "/_pwa/icon-192.png", "sizes": "192x192", "type": "image/png" },
    { "src": "/_pwa/icon-512.png", "sizes": "512x512", "type": "image/png" }
  ]
}
```

`sw.js`（network-first，保升级正确性；仅离线回退壳）：

```js
const V = 'agy-pwa-v1';
self.addEventListener('install', e => self.skipWaiting());
self.addEventListener('activate', e => e.waitUntil(clients.claim()));
self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET') return;                 // RPC/上传一律直连网络
  e.respondWith((async () => {
    try {
      const fresh = await fetch(req);
      if (req.mode === 'navigate' || /\.(js|css|png|svg|woff2?)$/.test(new URL(req.url).pathname)) {
        const c = await caches.open(V); c.put(req, fresh.clone());
      }
      return fresh;
    } catch (err) {
      const hit = await caches.match(req);
      if (hit) return hit;
      if (req.mode === 'navigate') return caches.match('/_pwa/offline.html');
      throw err;
    }
  })());
});
```

`offline.html`：极简提示"桌面离线或网络中断，重连后自动恢复"。
图标：192/512 PNG 自置（或从 agy-server 安装目录 `internal/assets` 提取后放此处）。

### 5.2 强制 WS 传输

- `start_url` 已带 `?useWebSocket=true`；A2HS 后从主屏进入即纯 WS RPC（绕开 h2 长流在移动网络的 6 连接/缓冲问题）。
- 浏览器直开时也建议带该参数；保留 fetch 回退（`?wsTransport=3`）作对照排障。
- agy-server 侧已含 WS-default/liveness 30s/head 提前拨号补丁；若 doctor 显示失配，用 `--disable-patch websocket-transport-default` 回退并记录。

### 5.3 添加到主屏

- iOS Safari：分享 → 添加到主屏幕 → 从主屏图标启动（standalone、无地址栏）。
- Android Chrome：菜单 → 安装应用 / 添加到主屏幕。
- 首次登录用 agy-server 控制面板 QR（单次 enrollment token，10 分钟）或密码；会话 30 天。

**P3 验收**：主屏图标全屏启动；打开会话流式输出不断；审批按钮可点；Artifacts 文本/图片可见；上传 >1MB 文件成功（agy-server 分块）；切后台 5 分钟回前台自动重连。

---

## 6. P4 推送（2–3 人日）

### 6.1 最小版：hooks → ntfy（0.5 人日）

`~/.gemini/config/hooks.json`：

```json
{
  "push-stop": {
    "Stop": [ { "type": "command", "command": "powershell -NoProfile -File C:\\tools\\agy-push\\notify.ps1" } ]
  }
}
```

`notify.ps1`（读 stdin JSON，脱敏后发 ntfy）：

```powershell
$raw = [Console]::In.ReadToEnd()
try { $j = $raw | ConvertFrom-Json } catch { $j = $null }
$title = "Antigravity 任务结束"
$body  = if ($j.conversation_id) { "会话 $($j.conversation_id) 已完成" } else { "执行循环结束" }
curl.exe -s -X POST "https://ntfy.example.com/agy" `
  -H "Authorization: Bearer REPLACE_NTFY_TOKEN" `
  -H "Title: $title" -H "Priority: default" -H "Tags: white_check_mark" `
  -d $body | Out-Null
```

ntfy 自托管（同 VPS，docker）：

```yaml
# docker-compose.yml
services:
  ntfy:
    image: binwiederhier/ntfy
    command: serve
    environment:
      NTFY_BASE_URL: https://ntfy.example.com
      NTFY_AUTH_DEFAULT_ACCESS: deny-all
      NTFY_AUTH_FILE: /var/lib/ntfy/auth.db
      NTFY_CACHE_FILE: /var/lib/ntfy/cache.db
    volumes: [ ntfy-data:/var/lib/ntfy ]
    ports: [ "127.0.0.1:8090:80" ]
volumes: { ntfy-data: {} }
```

初始化鉴权（deny-all 后必须建用户/令牌，否则发布 403）：

```bash
docker compose exec ntfy ntfy user add --role=admin agy
docker compose exec ntfy ntfy token add agy          # 输出 tk_... 供 bridge/hooks 使用
docker compose exec ntfy ntfy access agy agy rw      # topic agy 读写
```

bridge/hooks 发布时带 `Authorization: Bearer tk_...`；手机 ntfy App 用同一用户登录订阅 `agy`。

边缘 Caddy 加 `ntfy.example.com { reverse_proxy 127.0.0.1:8090 }`；手机装 ntfy App 订阅 topic `agy`（token 鉴权）。iOS 可改用 Bark：`curl https://api.day.app/<key>/标题/内容`。

### 6.2 完整版：Connect 流订阅 bridge（1.5–2.5 人日）

订阅 LS 的 server-streaming RPC，检测 `status/fully_idle` 与待决交互，发"完成/失败/待审批/待回答"四类事件（对标 WorkBuddy `task_finished/task_failed/wait_question/wait_approval`）。

`push-bridge.mjs`（Node 22，跑在桌面；Connect 信封解析）：

```js
import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';

const HUB_DIR = os.homedir() + '/.gemini/antigravity/daemon';
const NTFY = process.env.NTFY_URL || 'https://ntfy.example.com/agy';
const seen = new Map();            // 去抖/去重：eventId -> ts
const viewing = new Map();         // 会话 -> 最后查看 ts（由 PWA 心跳上报，60s TTL）

function liveHub() {
  const files = fs.readdirSync(HUB_DIR).filter(f => f.startsWith('hub_'))
    .map(f => ({ f, t: fs.statSync(HUB_DIR + '/' + f).mtimeMs }))
    .sort((a, b) => b.t - a.t);
  for (const { f } of files) {
    const j = JSON.parse(fs.readFileSync(HUB_DIR + '/' + f, 'utf8'));
    try { process.kill(j.pid, 0); return j; } catch {}
  }
  throw new Error('no live LS');
}

// Connect server-streaming over HTTP：5 字节信封 = 1 flag + 4 BE length
function subscribe(path, body, onMsg) {
  const hub = liveHub();
  const tok = fs.readFileSync(os.homedir() + '/.agy-remote/ls-token.txt', 'utf8');
  const req = http.request({
    host: '127.0.0.1', port: hub.httpPort, path, method: 'POST',
    headers: {
      'Host': `localhost:${hub.httpPort}`,          // LS 强制 loopback Host
      'Content-Type': 'application/json',
      'x-codeium-csrf-token': tok,
      'Connect-Protocol-Version': '1',
    },
  }, res => {
    let buf = Buffer.alloc(0);
    res.on('data', d => {
      buf = Buffer.concat([buf, d]);
      while (buf.length >= 5) {
        const flag = buf[0], len = buf.readUInt32BE(1);
        if (buf.length < 5 + len) break;
        const frame = buf.subarray(5, 5 + len); buf = buf.subarray(5 + len);
        if (flag === 0x00) onMsg(JSON.parse(frame.toString('utf8')));
        else if (flag === 0x02) { /* end trailer: 含 error 时重连 */ setTimeout(() => subscribe(path, body, onMsg), 3000); }
      }
    });
    res.on('end', () => setTimeout(() => subscribe(path, body, onMsg), 3000));
  });
  req.on('error', () => setTimeout(() => subscribe(path, body, onMsg), 5000));
  req.end(JSON.stringify(body));
}

function notify(kind, convId, extra) {
  const key = kind + ':' + convId;
  const now = Date.now();
  if (now - (seen.get(key) || 0) < 10_000) return;      // 10s 去抖（对标 WorkBuddy）
  seen.set(key, now);
  if (now - (viewing.get(convId) || 0) < 60_000) return; // 正在查看则抑制
  const titles = { finished: '任务完成', failed: '任务失败', approval: '等待审批', question: '等待回答' };
  fetch(NTFY, { method: 'POST', headers: {
    Authorization: 'Bearer ' + (process.env.NTFY_TOKEN || 'REPLACE_NTFY_TOKEN'),
    Title: titles[kind] || kind,
    Priority: kind === 'approval' || kind === 'question' ? 'high' : 'default',
    Click: `https://agy.example.com/c/${convId}`,
    Tags: kind === 'approval' ? 'warning' : 'robot',
  }, body: JSON.stringify({ kind, convId, ...extra }) }).catch(() => {});
}

// 全局摘要流：跨会话状态变化（字段以 taskC_mobile/proto_surface.json 为准）
subscribe('/exa.language_server_pb.LanguageServerService/StreamCascadeSummariesReactiveUpdates',
  { protocol_version: 1, id: 'push-bridge', subscriber_id: 'push-bridge' },
  m => {
    const u = m.update || m;
    const conv = u.conversation_id || u.cascade_id;
    const st = u.status ?? u.cascade_status;
    if (!conv) return;
    if (st === 'CASCADE_RUN_STATUS_IDLE' || u.fully_idle) notify('finished', conv);
    // 待审批/待回答：摘要含 pending interaction 标记时触发；否则按 conv 订阅状态流细化
    if (u.pending_interaction || u.waiting_for_user) notify('approval', conv);
  });

// 单会话状态流（审批细节）：对活跃会话按需订阅
// subscribe('/exa.language_server_pb.LanguageServerService/StreamAgentStateUpdates',
//   { conversation_id: CONV, subscriber_id: 'push-bridge', disable_rehydration: true },
//   m => { const u = m.update || {}; ... 检测 main_trajectory_update 中 request_permission/ask_question ... });

// 查看抑制心跳接收端（仅 loopback；由边缘 /__push/* 经 frp 转发进来）
http.createServer((req, res) => {
  if (req.method === 'POST' && req.url === '/viewing') {
    let b = ''; req.on('data', d => b += d); req.on('end', () => {
      try { const { convId } = JSON.parse(b); if (convId) viewing.set(convId, Date.now()); } catch {}
      res.writeHead(204); res.end();
    });
    return;
  }
  res.writeHead(404); res.end();
}).listen(8790, '127.0.0.1');

console.log('push-bridge running');
```

PWA 侧心跳（注入脚本或壳内执行，进入/停留会话页时每 20s 一次）：

```js
setInterval(() => {
  const m = location.pathname.match(/^\/c\/([^/?]+)/);
  if (m) fetch('/__push/viewing', { method: 'POST', body: JSON.stringify({ convId: m[1] }) }).catch(() => {});
}, 20_000);
```

> 字段名/枚举值以离线导出的 `Temp/taskC_mobile/proto_surface.json`、`rpc_surface.txt` 为准（107 proto / 374 LSS 方法）；`StreamAgentStateUpdatesRequest` 含 `conversation_id/subscriber_id/initial_steps_page_bounds/trajectory_verbosity/disable_rehydration`；`AgentStateUpdate` 含 `status/fully_idle/main_trajectory_update/artifact_snapshots_update`。首帧过大时按导出补 `initial_steps_page_bounds`（把 startIndex 设大以跳过历史）。
> PWA 侧加一个心跳： viewing 会话时 POST relay `/__push/viewing`（带会话 cookie），bridge 读取以抑制通知（对标 WorkBuddy `session.viewing` 60s TTL）。

自启：`schtasks /Create /TN "AgyPushBridge" /TR "node C:\tools\agy-push\push-bridge.mjs" /SC ONLOGON /F`。

**P4 验收**：桌面跑一个长任务 → 手机关屏收到"任务完成"；制造一个需审批的工具调用 → 收到"等待审批"高优先级通知且点击深链直达会话；正在查看该会话时不重复推送。

---

## 7. P5 离线与产物桥（可选，3–5 人日）

对标 WorkBuddy 云缓存边界：**任务列表元数据 + 产物字节**可离线；会话正文不缓存（与 WorkBuddy 一致）。

1. **MinIO**（同 VPS）：`docker run -p 127.0.0.1:9000:9000 minio/minio server /data`；边缘 Caddy 加 `s3.example.com` 反代；bucket `agy-artifacts` 私有。
2. **产物上传桥**（桌面 connector 内）：监听 `artifact_snapshots_update` → 对新增/变更产物按 `path+mtime+size` 判重 → 上传 MinIO → 生成 **1h 签名 URL** 写入 relay 的 SQLite 缓存表（对标 WorkBuddy SMH/createShare）；100MB 上限 + `..` 穿越防护 + 白名单项目目录。
3. **任务列表缓存**：relay 定时/事件驱动拉 `GetAllCascadeTrajectories`（`exclude_subtrajectories:true`）存元数据（id/title/status/workspace/pin/archive/mtime）；手机离线时回 stale 列表 + 显著"离线快照"标识 + **禁写**。
4. **会话正文**：离线仅回 `ConvertTrajectoryToMarkdown` 的最近一次快照（可选），重连按 `ProjectUpdatesStream` 失效。
5. 手机 PWA：SW 离线壳展示缓存列表/产物链接；写操作按钮离线禁用。

**P5 验收**：关闭桌面 Antigravity → 手机仍能看到任务列表与产物下载（签名 URL 有效期内）；发起会话按钮置灰并提示"桌面离线"。

---

## 8. P6 原生壳（可选，12–21 人日）

- iOS：WKWebView 壳加载 `https://agy.example.com/?useWebSocket=true`；注入 apple meta；**APNs p8 直发**（大陆可用）由 relay 推送网关触发；文件分享扩展接收图片/文件 → 走 agy-server 分块上传；保活：前台 WS + 后台 APNs 唤醒刷新。
- Android：WebView + **前台服务长连**（ntfy WebSocket 或自有 WS）保活；厂商通道（华为/OPPO/vivo）多需企业资质，个人主体优先前台服务 + ntfy。
- 壳内实现：QR 配对页、设备列表/解绑、通知点击深链 `/c/<id>`、证书 pinning（边缘证书 SPKI）。
- 分发：TestFlight / 企业内分发 / sideload；**避免纯 WebView 壳上架 App Store（指南 4.2 风险）**。
- 推送 payload 建议**镜像 WorkBuddy 的审批 JSON**（见附录 C），便于按钮渲染复用：`{type:"PERMISSION_REQUEST", msgId:"perm-<reqId>", metadata:{sessionId,requestId,state:"pending",toolCall:{toolCallId,toolName,rawInput},options:[{optionId:"allow",label:"允许"},{optionId:"allow_always",label:"始终允许"},{optionId:"reject",label:"拒绝"}]}}`；回传 `{msgType:"permission_response", requestId, selectedOption:{optionId}}` → bridge 调 LS 审批 RPC。

**P6 验收**：关屏审批通知 → 点通知进壳内会话 → 点"允许" → 桌面工具继续执行。

---

## 9. P7 形态 2 全量 parity（可选，25–45 人日）

自托管 **Centrifugo v5** 替代"列表/presence/推送"的自建部分（协议与 WorkBuddy 同构：offset/epoch 恢复、presence、历史重放）；UI RPC 仍走形态 1 的 WS 帧泵隧道。

`centrifugo.json`（关键项，以 v5 文档为准）：

```json
{
  "token_hmac_secret_key": "REPLACE_HMAC_SECRET",
  "api_key": "REPLACE_API_KEY",
  "admin_password": "REPLACE_ADMIN_PW",
  "admin_secret": "REPLACE_ADMIN_SECRET",
  "allowed_origins": ["https://agy.example.com"],
  "channel": {
    "namespaces": [
      { "name": "convmsg",  "presence": true, "history_size": 100, "history_ttl": "30s", "force_recovery": true },
      { "name": "user",     "presence": true },
      { "name": "executor", "presence": true }
    ]
  }
}
```

频道命名对标 WorkBuddy：`convmsg:{uid}`、`user:{uid}:conversations`、`user:{uid}:devices`、`executor:{deviceId}`。

- **账号/令牌服务**：替代 `/edge-cloud/credentials`；签发连接 JWT（`sub=uid`）与订阅 JWT（`channel=...`）；设备注册/在线列表/`remote_view_flag` 等价开关（对标 WorkBuddy 云端单一来源闸门）。
- **桌面 connector**：Centrifugo client 订阅 `executor:{deviceId}`；收到 `prompt.submit/permission.grant/...` 后**二选一**执行面：
  - (a) **UI-WS 桥（推荐）**：把命令翻译成对 LS 的 Connect RPC（`SendUserCascadeMessage`/审批 RPC），事件经 `StreamAgentStateUpdates` 回 publish 到 `convmsg:{uid}`；
  - (b) ACP 翻译层：实现 ACP server 面（`session/prompt`、`session/request_permission`…）映射到 LSS RPC，仅当需要与 WorkBuddy 命令面完全兼容时做。
- **加密**：逐频道 AES-GCM + HMAC 信封（对标 WorkBuddy），密钥由令牌服务下发；relay 不可全信时启用 E2E，并接受压缩/补丁/缓存解析降级到 connector。
- **outbox/去重**：connector 侧 Outbox(500/30s) + DedupCache(eventId) + RingBuffer 重放，Centrifugo recovery 兜底。
- 多桌面：每桌面一个 `executor:{deviceId}`；任务列表云缓存（P5）升级为跨设备合并视图。

**P7 验收**：两台桌面 + 一台手机同账号；手机任务列表含两桌面会话并带在线标记；任一桌面发起/审批，手机与另一桌面实时一致；断网 30s 恢复后无丢事件（epoch/offset 恢复）。

---

## 10. 安全加固总清单

- [ ] 边缘 TLS1.3 + 真证书；公网暴露加 mTLS 或 Cloudflare Access 等价物；agy-server 密码 ≥16 随机。
- [ ] `trusted_proxies` 只列自己控制的 CIDR；**CSRF 不作认证**；管理面 loopback-only。
- [ ] 会话 cookie 仅存哈希、HttpOnly/SameSite=Lax/Secure；QR enrollment 单次/短 TTL；设备逐撤销 + 全撤。
- [ ] 登录限流（agy-server 内置 5 次/5min 指数退避）+ 边缘 fail2ban。
- [ ] 上传防穿越、限项目目录；sidecar/loopback-fetch 端口白名单 + 登录 + 同源（agy-server 已具）。
- [ ] 日志脱敏：不记 Cookie/Authorization/CSRF/请求体；sidecar capability URL 不入共享日志。
- [ ] connector↔relay mTLS；relay 被攻破 ≈ 桌面 shell 写入用户文档；敏感项目考虑 E2E（P7）。
- [ ] RPC 方法级审计：写/执行类（run_command/write_file/SendUserCascadeMessage）单独审计日志。
- [ ] Antigravity 以普通用户运行；启用其 permissions/sandbox；不 `--dangerously-skip-permissions`。
- [ ] 备份 `~/.agy-remote`、Caddyfile、frpc.toml、hooks.json；密码/token 不进 Git。
- [ ] 紧急关闭脚本：停 AgyServer/AgyFrpc/AgyPushBridge 任务 + 边缘 Caddy reload 撤站点。

---

## 11. 运维与升级

- 自启链：Antigravity(托盘) → AgyServer → AgyFrpc/WG → AgyPushBridge → watch-ls.ps1；全部 ONLOGON 任务，失败重试 3 次。
- **升级门禁**：Antigravity 升级前 `agy-server doctor`；补丁失配 → 钉回旧版或 `--disable-patch` 隔离；WS 帧泵层（bundle 原生）视为稳定层，正则补丁层视为易碎层单独管理；自 fork 补丁预算 0.5–2 人日/版本。
- 监控：边缘 5xx/401 爆发告警；bridge 重连次数；LS pid 变化次数；ntfy 投递失败率。
- 回滚：保留上一版 agy-server 二进制与 Caddyfile；`schtasks /End` + 换二进制 + `/Run`；边缘 `caddy reload` 原子生效。
- 不重新分发 Google 二进制；agy-server 更新仅从其官方 release 拉取。

---

## 12. 风险登记与回滚预案

| 风险 | 概率 | 影响 | 缓解/回滚 |
|---|---|---|---|
| relay/边缘被攻破 | 中 | 桌面 shell 失陷 | mTLS+限流+审计；紧急关闭脚本；最小权限 |
| Antigravity 升级破坏补丁 | 高 | UI 白屏/流断 | doctor 门禁+钉版本+fail-closed 回退直通 |
| 移动网络长流抖动 | 中 | spinner/断流 | WS-default+30s liveness+帧泵参数+重连 |
| 桌面离线 | 高 | 实时不可用 | P5 离线快照；常开小主机/防休眠 |
| iOS 后台 WS 挂起 | 高 | 推送外实时断 | 前台重连+APNs/ntfy 兜底 |
| Android 保活被杀 | 高 | 推送不达 | 前台服务+电池白名单引导+ntfy 兜底 |
| ToS/账号风控 | 中 | 账号暂停 | 个人自用不分享；重要账号评估后决定 |
| 国内 VPS 备案/端口 | 中 | 443 不可用 | 已备案域名；或 HK+高位端口；或 LAN |

---

## 13. 验收总表（命令 → 期望）

| # | 命令/操作 | 期望 |
|---|---|---|
| 1 | `./discover-ls.ps1` | 打印 live httpsPort/httpPort/pid |
| 2 | `./probe-ws.ps1` | `HTTP/1.1 101 Switching Protocols` |
| 3 | `agy-server doctor` | 无 red |
| 4 | 手机 4G 开 `https://agy.example.com` | 登录页→会话列表 |
| 5 | 主屏图标启动 | standalone 全屏、`?useWebSocket=true` |
| 6 | 打开会话发消息 | 流式输出、可停止 |
| 7 | 触发需审批工具 | 手机审批按钮可用→桌面继续 |
| 8 | 上传 5MB 文件 | 成功（分块） |
| 9 | 关屏跑长任务 | ntfy/Bark/APNs 收到完成通知 |
| 10 | 正在查看时完成任务 | 不推送（抑制） |
| 11 | 重启 Antigravity | 60s 内恢复、登录态不掉 |
| 12 | 断网 30s 恢复 | 无丢事件、无重复推送 |
| 13 | （P5）关桌面 | 离线列表+产物可看、写禁用 |
| 14 | （P7）双桌面+手机 | 跨设备列表/审批一致 |

---

## 附录 A：与 WorkBuddy 基线对照（本轮新证据）

- 实测 `cfWsUrl = wss://www.workbuddy.cn/cf-connect/websocket`（Centrifugo）；IM 链路频道 `copilot_workbuddy:<uid>_<hostId>_<workspaceId>`，凭证 `POST /v2/agentos/localagent/registerWorkspace`。
- 一个开关（`claw:wechatmp-enabled`）驱动两条出站链路；云端 `t_conversation_devices.remote_view_flag` 为授权单一来源（2=拒绝）。
- 审批交互：`PERMISSION_REQUEST` / `permission_response` 结构化 JSON（options: allow/allow_always/reject），小程序渲染按钮；本方案 P6 推送 payload 镜像该 schema。
- 产物回传：`/v2/as/netdisk/upload`(createShare) → downloadUrl 随 `COPILOT_RESPONSE` 下发；本方案 P5 用 MinIO 签名 URL 等价替代。
- 推送：`/console/as/conversation-sync/notify/push`，10s 去抖 + 60s 查看抑制；本方案 P4 对标。
- Remote Desktop(Beta) = 签名校验下载的原生 xdesk 守护进程（Windows 含 VHidUMDF2 虚拟 HID 驱动），本地命名管道 + `xdesk.control.v1` protobuf + HMAC 双向认证；**不在本方案范围**。
- 澄清：`https://miniprogram/` 是桌面内小程序预览模拟器合成 URL；task-transfer 是会话→项目 TODO 交接；connector-device-code-modal 属 MCP 连接器 OAuth 设备码流程——均与手机配对无关。

## 附录 B：协议速查

- WS RPC：`wss://<host>/connect-websocket`；Upgrade 需 `x-codeium-csrf-token`；Origin 校验对 Host/X-Forwarded-Host/public URL；帧泵参数：读上限 256MiB(上)/16MiB(下)、permessage-deflate context-takeover、ping 30s/超时 15s、写超时 2min、close code 透传；`GET /connect-websocket` 回 200 满足 priming fetch。
- HTTP RPC：Connect/gRPC-Web(JSON) over h2；Host 必须 `localhost/127.0.0.1/[::1]`；认证仅 `x-codeium-csrf-token`（错→HTTP 200 + grpc-status 16）；无 cookie/CORS 头。
- 端口发现：`~/.gemini/antigravity/daemon/hub_<httpPort>.json` = `{pid, httpsPort, httpPort, lsVersion, csrfToken?}`；固定端口时 httpPort≠httpsPort+1。
- 传输开关：`?useWebSocket=true`（纯 WS）/ `?wsTransport=3`（WS+fetch 回退）。
- 产物：HTML 注入 `isRemoteControl:true` → 走 ReadFile RPC（`uri/conversation_id/user_initiated`）。
- 关键 RPC：`SendUserCascadeMessage`(cascade_id/items/delivery_strategy…)、`StreamAgentStateUpdates`(conversation_id/subscriber_id/disable_rehydration…)、`StreamCascadeSummariesReactiveUpdates`(protocol_version/id/subscriber_id)、`GetAllCascadeTrajectories`(exclude_subtrajectories)、`GetCascadeTrajectorySteps`(cascade_id/step_offset/verbosity)、`ConvertTrajectoryToMarkdown`(conversation_id/trajectory)、`ReadFile`(uri/conversation_id/user_initiated)。schema 全量见 `Temp/taskC_mobile/proto_surface.json`。

## 附录 C：工作量汇总

P0 0.5 + P1 0.5–1 + P2 1–2 + P3 1–2 = **3–5.5 人日核心平替**；+P4 2–3 = 5–8.5；+P5 3–5；+P6 12–21；+P7 25–45。与评估结论（R1 4–8 人日 MVP、全量 parity 25–45 人日）一致。
