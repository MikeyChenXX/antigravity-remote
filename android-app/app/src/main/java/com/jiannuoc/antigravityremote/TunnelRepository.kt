package com.jiannuoc.antigravityremote

import android.content.Context
import android.net.Uri
import com.jiannuoc.antigravityremote.tunnelcore.Manager
import com.jiannuoc.antigravityremote.tunnelcore.Tunnelcore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class TunnelState(
    val isRunning: Boolean = false,
    val socksPort: Int = 0,
    val targetUrl: String = "https://10.8.0.1",
    val hasConfig: Boolean = false,
    val lastError: String? = null
)

object TunnelRepository {
    private val mutex = Mutex()
    private var manager: Manager? = null
    private var currentTargetUrl: String = "https://10.8.0.1"

    fun hasSavedConfig(context: Context): Boolean {
        return SecureConfigStore.loadConfig(context) != null
    }

    suspend fun startSaved(context: Context): TunnelState {
        val saved = SecureConfigStore.loadConfig(context)
            ?: return TunnelState(hasConfig = false)
        return applyAndStart(context, saved)
    }

    suspend fun applyAndStart(context: Context, rawConfigJson: String): TunnelState = mutex.withLock {
        withContext(Dispatchers.IO) {
            val trimmed = rawConfigJson.trim()
            if (trimmed.isEmpty()) {
                return@withContext TunnelState(
                    hasConfig = SecureConfigStore.loadConfig(context) != null,
                    lastError = "隧道配置 JSON 不能为空。"
                )
            }

            try {
                val parsed = JSONObject(trimmed)
                val targetCandidate = parsed.optString("targetURL", "https://10.8.0.1")
                    .trim()
                    .ifEmpty { "https://10.8.0.1" }
                val uri = Uri.parse(targetCandidate)
                val scheme = uri.scheme?.lowercase()
                if (scheme != "https" && scheme != "http") {
                    return@withContext TunnelState(
                        hasConfig = SecureConfigStore.loadConfig(context) != null,
                        lastError = "targetURL 必须使用 https:// 或 http://"
                    )
                }

                val mgr = manager ?: Tunnelcore.newEmptyManager()
                mgr.configure(trimmed)
                val port = mgr.start().toInt()
                if (port <= 0 || port > 65535) {
                    return@withContext TunnelState(
                        hasConfig = SecureConfigStore.loadConfig(context) != null,
                        lastError = "无效的本地 SOCKS5 端口: $port"
                    )
                }

                SecureConfigStore.saveConfig(context, trimmed)
                manager = mgr
                currentTargetUrl = targetCandidate

                TunnelState(
                    isRunning = true,
                    socksPort = port,
                    targetUrl = currentTargetUrl,
                    hasConfig = true,
                    lastError = null
                )
            } catch (t: Throwable) {
                TunnelState(
                    hasConfig = SecureConfigStore.loadConfig(context) != null,
                    targetUrl = currentTargetUrl,
                    lastError = t.message ?: t.javaClass.simpleName
                )
            }
        }
    }

    suspend fun refreshOnForeground(context: Context): TunnelState = mutex.withLock {
        withContext(Dispatchers.IO) {
            val mgr = manager
            if (mgr == null) {
                val saved = SecureConfigStore.loadConfig(context) ?: return@withContext TunnelState(hasConfig = false)
                val newMgr = Tunnelcore.newEmptyManager()
                try {
                    val parsed = JSONObject(saved)
                    currentTargetUrl = parsed.optString("targetURL", "https://10.8.0.1")
                        .trim()
                        .ifEmpty { "https://10.8.0.1" }
                    newMgr.configure(saved)
                    val port = newMgr.start().toInt()
                    manager = newMgr
                    return@withContext TunnelState(
                        isRunning = true,
                        socksPort = port,
                        targetUrl = currentTargetUrl,
                        hasConfig = true
                    )
                } catch (t: Throwable) {
                    return@withContext TunnelState(
                        hasConfig = true,
                        targetUrl = currentTargetUrl,
                        lastError = t.message ?: t.javaClass.simpleName
                    )
                }
            }

            try {
                val port = mgr.refreshOnForeground().toInt()
                TunnelState(
                    isRunning = true,
                    socksPort = port,
                    targetUrl = currentTargetUrl,
                    hasConfig = true
                )
            } catch (t: Throwable) {
                TunnelState(
                    isRunning = false,
                    socksPort = mgr.port().toInt(),
                    targetUrl = currentTargetUrl,
                    hasConfig = true,
                    lastError = t.message ?: t.javaClass.simpleName
                )
            }
        }
    }

    suspend fun pauseForBackground() = mutex.withLock {
        withContext(Dispatchers.IO) {
            manager?.pauseForBackground()
        }
    }

    suspend fun clearAndStop(context: Context): TunnelState = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching { manager?.stop() }
            manager = null
            SecureConfigStore.clearConfig(context)
            TunnelState(hasConfig = false)
        }
    }
}
