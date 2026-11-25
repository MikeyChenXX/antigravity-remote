package com.jiannuoc.antigravityremote

import android.content.Context
import android.net.Uri
import android.net.http.SslCertificate
import android.os.Build
import com.jiannuoc.antigravityremote.tunnelcore.Manager
import com.jiannuoc.antigravityremote.tunnelcore.Tunnelcore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

data class PcNodeInfo(
    val id: String,
    val name: String,
    val ip: String,
    val online: Boolean,
    val lsReady: Boolean,
    val lastSeenSec: Long
)

data class TunnelState(
    val isRunning: Boolean = false,
    val socksPort: Int = 0,
    val targetUrl: String = "https://10.8.0.1",
    val initialLoadUrl: String = "https://10.8.0.1/",
    val hasConfig: Boolean = false,
    val username: String = "",
    val serverAddr: String = "",
    val assignedIp: String = "",
    val selectedPcId: String = "",
    val rootCaPem: String = "",
    val pcs: List<PcNodeInfo> = emptyList(),
    val lastError: String? = null
)

object TunnelRepository {
    private val mutex = Mutex()
    private var manager: Manager? = null
    @Volatile
    private var currentState = TunnelState()

    fun hasSavedConfig(context: Context): Boolean {
        val raw = SecureConfigStore.loadConfig(context) ?: return false
        val isAccount = runCatching { JSONObject(raw).optString("mode") == "account" }.getOrDefault(false)
        if (!isAccount) {
            SecureConfigStore.clearConfig(context)
            return false
        }
        return true
    }

    suspend fun startSaved(context: Context): TunnelState {
        val saved = SecureConfigStore.loadConfig(context)
            ?: return TunnelState(hasConfig = false)
        val isAccount = runCatching { JSONObject(saved).optString("mode") == "account" }.getOrDefault(false)
        if (!isAccount) {
            SecureConfigStore.clearConfig(context)
            return TunnelState(hasConfig = false)
        }
        val started = mutex.withLock {
            withContext(Dispatchers.IO) { startConfigLocked(context, saved) }
        }
        if (started.isRunning) {
            return queryPcs(context)
        }
        return started
    }

    suspend fun loginAccount(
        context: Context,
        serverAddr: String,
        username: String,
        password: String,
        onProgress: ((step: Int, label: String) -> Unit)? = null
    ): TunnelState = mutex.withLock {
        withContext(Dispatchers.IO) {
            val cleanServer = serverAddr.trim().ifEmpty { SecureConfigStore.DEFAULT_COORD_SERVER }
            val cleanUser = username.trim()
            if (cleanServer.isEmpty()) {
                return@withContext currentState.copy(
                    hasConfig = false,
                    lastError = "请填写协调服务器地址（IP:51821）。"
                )
            }
            if (cleanUser.isEmpty() || password.isEmpty()) {
                return@withContext currentState.copy(
                    hasConfig = false,
                    lastError = "请填写账号和密码。"
                )
            }

            try {
                onProgress?.let { cb ->
                    withContext(Dispatchers.Main) {
                        cb(1, "正在验证密钥并协商会话...")
                    }
                }

                var existingDeviceId = ""
                var pinnedSpki = ""
                SecureConfigStore.loadConfig(context)?.let { prevRaw ->
                    runCatching {
                        val prev = JSONObject(prevRaw)
                        if (prev.optString("mode") == "account" && prev.optString("serverAddr") == cleanServer) {
                            existingDeviceId = prev.optString("deviceId", "")
                            pinnedSpki = prev.optString("pinnedSPKI", "")
                        }
                    }
                }

                val embeddedRootCA = SecureConfigStore.loadEmbeddedRootCA(context)
                val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifEmpty { "Android" }

                val reqJson = JSONObject().apply {
                    put("serverAddr", cleanServer)
                    put("username", cleanUser)
                    put("password", password)
                    put("deviceType", "android")
                    put("deviceName", deviceName)
                    if (existingDeviceId.isNotEmpty()) put("existingDeviceId", existingDeviceId)
                    if (embeddedRootCA.isNotEmpty()) put("rootCAPEM", embeddedRootCA)
                    if (pinnedSpki.isNotEmpty()) put("pinnedSPKI", pinnedSpki)
                }.toString()

                val stage2Job = launch {
                    delay(260L)
                    onProgress?.let { cb ->
                        withContext(Dispatchers.Main) {
                            cb(2, "正在连接协调服务器 $cleanServer ...")
                        }
                    }
                }

                val enrolledConfigJson = try {
                    Tunnelcore.enrollAccount(reqJson)
                } finally {
                    stage2Job.cancel()
                }

                onProgress?.let { cb ->
                    withContext(Dispatchers.Main) {
                        cb(3, "正在建立加密隧道与单点登录...")
                    }
                }

                SecureConfigStore.saveLastServerAddr(context, cleanServer)
                SecureConfigStore.saveLastUsername(context, cleanUser)

                val state = startConfigLocked(context, enrolledConfigJson)
                if (!state.isRunning) {
                    return@withContext state
                }
                val refreshed = queryPcsLocked(context)
                currentState = refreshed
                refreshed
            } catch (t: Throwable) {
                currentState.copy(
                    hasConfig = SecureConfigStore.loadConfig(context) != null,
                    lastError = t.message ?: t.javaClass.simpleName
                )
            }
        }
    }

    private fun startConfigLocked(context: Context, rawConfigJson: String): TunnelState {
        val trimmed = rawConfigJson.trim()
        if (trimmed.isEmpty()) {
            return TunnelState(hasConfig = false, lastError = "账号会话配置为空，请重新登录。")
        }

        try {
            val parsed = JSONObject(trimmed)
            if (parsed.optString("mode") != "account") {
                SecureConfigStore.clearConfig(context)
                return TunnelState(hasConfig = false, lastError = "旧版静态配置已移除，请使用 v3 账号登录。")
            }

            val targetCandidate = parsed.optString("targetURL", "https://10.8.0.1")
                .trim()
                .ifEmpty { "https://10.8.0.1" }
            val uri = Uri.parse(targetCandidate)
            val scheme = uri.scheme?.lowercase()
            if (scheme != "https" && scheme != "http") {
                return TunnelState(
                    hasConfig = false,
                    lastError = "无效的目标地址: $targetCandidate"
                )
            }

            val mgr = manager ?: Tunnelcore.newEmptyManager()
            mgr.configure(trimmed)
            val port = mgr.start().toInt()
            if (port <= 0 || port > 65535) {
                return TunnelState(
                    hasConfig = true,
                    lastError = "无效的本地 SOCKS5 端口: $port"
                )
            }

            SecureConfigStore.saveConfig(context, trimmed)
            manager = mgr

            val launchUrl = runCatching { mgr.buildLaunchURL("") }
                .getOrElse { targetCandidate.trimEnd('/') + "/" }
            val rootCa = parsed.optString("rootCAPEM", "").trim()
                .ifEmpty { SecureConfigStore.loadEmbeddedRootCA(context) }

            val st = TunnelState(
                isRunning = true,
                socksPort = port,
                targetUrl = targetCandidate,
                initialLoadUrl = launchUrl,
                hasConfig = true,
                username = parsed.optString("username", ""),
                serverAddr = parsed.optString("serverAddr", ""),
                assignedIp = parsed.optString("clientAddress", ""),
                selectedPcId = parsed.optString("selectedPcId", ""),
                rootCaPem = rootCa,
                pcs = currentState.pcs,
                lastError = null
            )
            currentState = st
            return st
        } catch (t: Throwable) {
            return currentState.copy(
                isRunning = false,
                hasConfig = SecureConfigStore.loadConfig(context) != null,
                lastError = t.message ?: t.javaClass.simpleName
            )
        }
    }

    suspend fun queryPcs(context: Context): TunnelState = mutex.withLock {
        withContext(Dispatchers.IO) {
            queryPcsLocked(context)
        }
    }

    private fun queryPcsLocked(context: Context): TunnelState {
        val mgr = manager ?: return currentState
        return try {
            val raw = mgr.queryPCs()
            val obj = JSONObject(raw)
            val selected = obj.optString("selectedPcId", currentState.selectedPcId)
            val arr = obj.optJSONArray("pcs") ?: JSONArray()
            val list = mutableListOf<PcNodeInfo>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                list.add(
                    PcNodeInfo(
                        id = item.optString("id"),
                        name = item.optString("name"),
                        ip = item.optString("ip"),
                        online = item.optBoolean("online"),
                        lsReady = item.optBoolean("lsReady"),
                        lastSeenSec = item.optLong("lastSeenSec")
                    )
                )
            }
            val exported = mgr.exportConfigJSON()
            if (exported.isNotBlank()) {
                SecureConfigStore.saveConfig(context, exported)
            }
            val updated = currentState.copy(
                selectedPcId = selected,
                pcs = list,
                lastError = null
            )
            currentState = updated
            updated
        } catch (_: Throwable) {
            currentState
        }
    }

    suspend fun switchPc(context: Context, pcId: String): TunnelState = mutex.withLock {
        withContext(Dispatchers.IO) {
            val mgr = manager ?: return@withContext currentState.copy(lastError = "隧道未连接")
            try {
                val launchUrl = mgr.switchPC(pcId)
                val exported = mgr.exportConfigJSON()
                if (exported.isNotBlank()) {
                    SecureConfigStore.saveConfig(context, exported)
                }
                currentState = currentState.copy(
                    selectedPcId = pcId,
                    initialLoadUrl = launchUrl,
                    lastError = null
                )
                queryPcsLocked(context)
            } catch (t: Throwable) {
                currentState.copy(lastError = t.message ?: t.javaClass.simpleName)
            }
        }
    }

    suspend fun refreshOnForeground(context: Context): TunnelState = mutex.withLock {
        withContext(Dispatchers.IO) {
            val mgr = manager
            if (mgr == null) {
                val saved = SecureConfigStore.loadConfig(context)
                    ?: return@withContext TunnelState(hasConfig = false)
                val started = startConfigLocked(context, saved)
                return@withContext if (started.isRunning) queryPcsLocked(context) else started
            }

            try {
                val port = mgr.refreshOnForeground().toInt()
                val launchUrl = runCatching { mgr.buildLaunchURL("") }
                    .getOrDefault(currentState.initialLoadUrl)
                currentState = currentState.copy(
                    isRunning = true,
                    socksPort = port,
                    initialLoadUrl = launchUrl,
                    hasConfig = true,
                    lastError = null
                )
                queryPcsLocked(context)
            } catch (t: Throwable) {
                currentState.copy(
                    isRunning = false,
                    socksPort = mgr.port().toInt(),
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
            runCatching { manager?.logoutAccount() }
            manager = null
            SecureConfigStore.clearConfig(context)
            currentState = TunnelState(hasConfig = false)
            currentState
        }
    }

    fun snapshot(): TunnelState = currentState

    suspend fun buildFreshLaunchUrl(pcId: String = ""): String = mutex.withLock {
        withContext(Dispatchers.IO) {
            val mgr = manager ?: return@withContext currentState.initialLoadUrl
            val fresh = runCatching { mgr.buildLaunchURL(pcId) }.getOrNull()
            if (!fresh.isNullOrBlank()) {
                currentState = currentState.copy(initialLoadUrl = fresh)
                fresh
            } else {
                currentState.initialLoadUrl
            }
        }
    }

    fun parseX509Certificates(pem: String): List<X509Certificate> {
        val clean = pem.trim()
        if (clean.isEmpty()) return emptyList()
        return runCatching {
            val cf = CertificateFactory.getInstance("X.509")
            ByteArrayInputStream(clean.toByteArray(Charsets.UTF_8)).use { input ->
                cf.generateCertificates(input).filterIsInstance<X509Certificate>()
            }
        }.getOrDefault(emptyList())
    }

    fun buildTrustManagerAndSslFactory(rootCaPem: String): Pair<SSLSocketFactory, X509TrustManager> {
        val sysTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        sysTmf.init(null as KeyStore?)
        val systemTm = sysTmf.trustManagers.filterIsInstance<X509TrustManager>().first()

        val caCerts = parseX509Certificates(rootCaPem)
        val customTm: X509TrustManager? = if (caCerts.isNotEmpty()) {
            val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                caCerts.forEachIndexed { idx, cert ->
                    setCertificateEntry("agy-ca-$idx", cert)
                }
            }
            val customTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            customTmf.init(ks)
            customTmf.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
        } else {
            null
        }

        val compositeTm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                systemTm.checkClientTrusted(chain, authType)
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                try {
                    systemTm.checkServerTrusted(chain, authType)
                } catch (sysErr: Exception) {
                    if (customTm != null) {
                        customTm.checkServerTrusted(chain, authType)
                    } else {
                        throw sysErr
                    }
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> {
                return systemTm.acceptedIssuers + (customTm?.acceptedIssuers ?: emptyArray())
            }
        }

        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(compositeTm), null)
        return ctx.socketFactory to compositeTm
    }

    fun verifySslCertAgainstRootPem(
        sslCert: SslCertificate?,
        expectedHost: String?,
        rootCaPem: String
    ): Boolean {
        if (sslCert == null || expectedHost.isNullOrBlank()) return false
        val caCerts = parseX509Certificates(rootCaPem)
        if (caCerts.isEmpty()) return false

        val der = SslCertificate.saveState(sslCert)?.getByteArray("x509-certificate") ?: return false
        return runCatching {
            val cf = CertificateFactory.getInstance("X.509")
            val leaf = cf.generateCertificate(ByteArrayInputStream(der)) as? X509Certificate ?: return false
            leaf.checkValidity()

            val sanMatched = leaf.subjectAlternativeNames?.any { entry ->
                if (entry.size >= 2) {
                    val type = (entry[0] as? Number)?.toInt()
                    val value = entry[1]?.toString()?.trim()
                    (type == 7 || type == 2) && value.equals(expectedHost, ignoreCase = true)
                } else {
                    false
                }
            } ?: false
            if (!sanMatched) return false

            caCerts.any { ca ->
                runCatching {
                    ca.checkValidity()
                    leaf.verify(ca.publicKey)
                    true
                }.getOrDefault(false)
            }
        }.getOrDefault(false)
    }
}
