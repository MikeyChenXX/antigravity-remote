package com.jiannuoc.antigravityremote

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

object AgyApiClient {
    private const val CHUNK_BYTES = 4 * 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 45_000

    private val EFFORT_SUFFIX_RE = Regex(
        """\s*\((Low|Medium|High|XHigh|Minimal|Thinking|Fast|Deep)\)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val WINDOWS_DRIVE_RE = Regex("^([a-zA-Z]):(.*)$")
    private val URI_WINDOWS_DRIVE_RE = Regex("^/([a-zA-Z]):(.*)$")

    private val authMutex = Mutex()
    private val cookieSyncLock = Any()

    @Volatile
    private var cachedSessionCookie: String = ""

    @Volatile
    private var cachedScopeKey: String = ""

    fun clearSessionCookie() {
        cachedSessionCookie = ""
        cachedScopeKey = ""
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
    }

    fun currentSessionCookie(): String = cachedSessionCookie

    private fun scopeKeyFor(state: TunnelState): String =
        "${state.targetUrl.trimEnd('/')}|${state.selectedPcId.trim()}"

    suspend fun establishSessionCookie(
        state: TunnelState,
        forceRefresh: Boolean = false,
        failedCookie: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        authMutex.withLock {
            runCatching {
                val scopeKey = scopeKeyFor(state)
                val cachedValid = cachedSessionCookie.isNotBlank() && cachedScopeKey == scopeKey
                if (cachedValid && (!forceRefresh || (failedCookie != null && cachedSessionCookie != failedCookie))) {
                    return@runCatching cachedSessionCookie
                }

                if (!forceRefresh && state.initialLoadUrl.isNotBlank()) {
                    val firstTry = runCatching {
                        establishSessionCookieSync(state, state.initialLoadUrl, scopeKey)
                    }
                    if (firstTry.isSuccess) return@runCatching firstTry.getOrThrow()
                }

                val freshUrl = TunnelRepository.buildFreshLaunchUrl(state.selectedPcId)
                    .ifBlank { state.initialLoadUrl }
                check(freshUrl.isNotBlank()) { "缺少单点登录地址，请重新连接隧道" }
                establishSessionCookieSync(state, freshUrl, scopeKey)
            }
        }
    }

    internal fun establishSessionCookieSync(
        state: TunnelState,
        launchUrl: String,
        scopeKey: String = scopeKeyFor(state)
    ): String {
        synchronized(cookieSyncLock) {
            check(state.socksPort > 0) { "WireGuard 隧道尚未启动" }
            val parsed = URL(launchUrl)
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", state.socksPort))
            val conn = parsed.openConnection(proxy) as HttpURLConnection
            try {
                conn.requestMethod = "GET"
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = 15_000
                conn.useCaches = false
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("Origin", state.targetUrl.trimEnd('/'))
                if (conn is HttpsURLConnection) {
                    val (factory, _) = TunnelRepository.buildTrustManagerAndSslFactory(state.rootCaPem)
                    conn.sslSocketFactory = factory
                }

                val code = conn.responseCode
                val location = conn.getHeaderField("Location").orEmpty()
                val cookiePair = extractAgySessionCookie(conn)
                if (cookiePair.isNotBlank()) {
                    cachedSessionCookie = cookiePair
                    cachedScopeKey = scopeKey
                    syncCookieToWebView(state.targetUrl.trimEnd('/'), cookiePair)
                    return cookiePair
                }
                if (location.contains("/__agy/login", ignoreCase = true)) {
                    throw IllegalStateException("单点登录票据已失效，请重新连接或切换电脑")
                }
                if (code in 200..399 && cachedSessionCookie.isNotBlank() && cachedScopeKey == scopeKey) {
                    return cachedSessionCookie
                }
                val errBody = readConnBody(conn, code)
                throw IllegalStateException(
                    extractError(errBody, "建立桌面会话 Cookie 失败 (HTTP $code)")
                )
            } finally {
                runCatching { conn.disconnect() }
            }
        }
    }

    private fun extractAgySessionCookie(conn: HttpURLConnection): String {
        val headers = conn.headerFields ?: return ""
        for ((key, values) in headers) {
            if (key != null && key.equals("Set-Cookie", ignoreCase = true)) {
                for (raw in values.orEmpty()) {
                    val firstPart = raw.substringBefore(';').trim()
                    if (firstPart.startsWith("agy_session=") && firstPart.length > "agy_session=".length) {
                        return firstPart
                    }
                }
            }
        }
        return ""
    }

    private fun syncCookieToWebView(baseUrl: String, cookiePair: String) {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setCookie(baseUrl, "$cookiePair; Path=/; Secure")
            cm.flush()
        }
    }

    private fun isAuthRejected(code: Int, location: String): Boolean {
        if (code == 401 || code == 403) return true
        if (code in 300..399 && location.contains("/__agy/login", ignoreCase = true)) return true
        return false
    }

    suspend fun callConnectRpc(
        state: TunnelState,
        method: String,
        bodyObj: JSONObject = JSONObject()
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanMethod = method.trim().trimStart('/')
            val (code, body) = requestTextWithAutoAuth(
                state = state,
                method = "POST",
                pathAndQuery = "/exa.language_server_pb.LanguageServerService/$cleanMethod",
                jsonBody = bodyObj.toString(),
                extraHeaders = mapOf("Connect-Protocol-Version" to "1")
            )
            if (code !in 200..299) {
                throw IllegalStateException(extractError(body, "$cleanMethod 请求失败 ($code)"))
            }
            if (body.isBlank()) JSONObject() else JSONObject(body)
        }
    }

    suspend fun requestTextWithAutoAuth(
        state: TunnelState,
        method: String,
        pathAndQuery: String,
        jsonBody: String? = null,
        extraHeaders: Map<String, String> = emptyMap()
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val usedCookie = establishSessionCookie(state, forceRefresh = false).getOrThrow()
        var (code, body, location) = requestTextRaw(state, method, pathAndQuery, jsonBody, extraHeaders)
        if (isAuthRejected(code, location)) {
            establishSessionCookie(state, forceRefresh = true, failedCookie = usedCookie).getOrThrow()
            val retry = requestTextRaw(state, method, pathAndQuery, jsonBody, extraHeaders)
            code = retry.first
            body = retry.second
        }
        code to body
    }

    private fun requestTextRaw(
        state: TunnelState,
        method: String,
        pathAndQuery: String,
        jsonBody: String?,
        extraHeaders: Map<String, String>
    ): Triple<Int, String, String> {
        val conn = openAuthenticatedConnection(state, method, pathAndQuery)
        try {
            extraHeaders.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (jsonBody != null) {
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.doOutput = true
                val bytes = jsonBody.toByteArray(Charsets.UTF_8)
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val location = conn.getHeaderField("Location").orEmpty()
            val body = readConnBody(conn, code)
            return Triple(code, body, location)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    internal fun openAuthenticatedConnection(
        state: TunnelState,
        method: String,
        pathAndQuery: String,
        readTimeoutMs: Int = READ_TIMEOUT_MS
    ): HttpURLConnection {
        check(state.socksPort > 0) { "WireGuard 隧道尚未启动" }
        val base = state.targetUrl.trimEnd('/')
        val path = if (pathAndQuery.startsWith("/")) pathAndQuery else "/$pathAndQuery"
        val url = URL(base + path)
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", state.socksPort))
        val conn = url.openConnection(proxy) as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = CONNECT_TIMEOUT_MS
        conn.readTimeout = readTimeoutMs
        conn.useCaches = false
        conn.instanceFollowRedirects = false
        conn.setRequestProperty("Origin", base)

        val cookie = cachedSessionCookie.ifBlank {
            runCatching { CookieManager.getInstance().getCookie(base).orEmpty() }.getOrDefault("")
        }
        if (cookie.isNotBlank()) {
            conn.setRequestProperty("Cookie", cookie)
        }
        if (conn is HttpsURLConnection) {
            val (factory, _) = TunnelRepository.buildTrustManagerAndSslFactory(state.rootCaPem)
            conn.sslSocketFactory = factory
        }
        return conn
    }

    fun parseModelConfigArray(arr: JSONArray): List<RemoteModelGroup> {
        if (arr.length() == 0) return emptyList()
        data class MutableGroup(
            var id: String,
            val label: String,
            val provider: String,
            var badge: String,
            var quotaPct: String,
            val efforts: LinkedHashSet<String>,
            val modelIdByEffort: LinkedHashMap<String, String>,
            val exactLabelsByEffort: LinkedHashMap<String, String>,
            val supportsImagesByEffort: LinkedHashMap<String, Boolean>,
            var supportsImages: Boolean,
            var recommendedEffort: String,
            var fallbackModelId: String
        )

        val groups = LinkedHashMap<String, MutableGroup>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val rawLabel = item.optString("label", "").trim().ifBlank {
                item.optString("name", "").trim()
            }
            if (rawLabel.isEmpty()) continue
            if (item.optBoolean("disabled", false)) continue

            val suffixMatch = EFFORT_SUFFIX_RE.find(rawLabel)
            val baseLabel = if (suffixMatch != null) {
                rawLabel.substring(0, suffixMatch.range.first).trim()
            } else {
                rawLabel
            }
            val parsedEffort = normalizeEffortKey(suffixMatch?.groupValues?.getOrNull(1))
            val modelId = item.optJSONObject("modelOrAlias")?.optString("model", "")?.trim()
                ?.ifEmpty { null }
                ?: item.optString("id", "").trim().ifEmpty {
                    baseLabel.lowercase().replace(Regex("[^a-z0-9.]+"), "-")
                }

            val supportsImages = item.optBoolean("supportsImages", false)
            val isRecommended = item.optBoolean("isRecommended", false)
            val quotaFrac = item.optJSONObject("quotaInfo")?.optDouble("remainingFraction", -1.0) ?: -1.0
            val quotaStr = if (quotaFrac in 0.0..1.0) "${(quotaFrac * 100).toInt().coerceIn(0, 100)}%" else ""

            val rawBadge = item.optString("tagTitle", "").trim()
            val badgeZh = localizeBadge(rawBadge, isRecommended, baseLabel)
            val provider = inferProvider(baseLabel)

            val existing = groups.getOrPut(baseLabel) {
                MutableGroup(
                    id = modelId,
                    label = baseLabel,
                    provider = provider,
                    badge = badgeZh,
                    quotaPct = quotaStr,
                    efforts = LinkedHashSet(),
                    modelIdByEffort = LinkedHashMap(),
                    exactLabelsByEffort = LinkedHashMap(),
                    supportsImagesByEffort = LinkedHashMap(),
                    supportsImages = supportsImages,
                    recommendedEffort = "",
                    fallbackModelId = modelId
                )
            }
            if (existing.badge.isEmpty() && badgeZh.isNotEmpty()) existing.badge = badgeZh
            if (existing.quotaPct.isEmpty() && quotaStr.isNotEmpty()) existing.quotaPct = quotaStr
            if (supportsImages) existing.supportsImages = true
            if (parsedEffort != null) {
                existing.efforts.add(parsedEffort)
                existing.modelIdByEffort[parsedEffort] = modelId
                existing.exactLabelsByEffort[parsedEffort] = rawLabel
                existing.supportsImagesByEffort[parsedEffort] = supportsImages
                if (isRecommended) existing.recommendedEffort = parsedEffort
            } else if (existing.fallbackModelId.isBlank()) {
                existing.fallbackModelId = modelId
            }
        }

        val effortOrder = listOf("Low", "Medium", "High", "XHigh")
        return groups.values.map { g ->
            val supported = effortOrder.filter { g.efforts.contains(it) } +
                g.efforts.filter { !effortOrder.contains(it) }
            val defaultEffort = when {
                g.recommendedEffort.isNotBlank() && supported.contains(g.recommendedEffort) -> g.recommendedEffort
                g.label.contains("Flash", ignoreCase = true) && supported.contains("Low") -> "Low"
                supported.contains("High") -> "High"
                supported.contains("Medium") -> "Medium"
                supported.isNotEmpty() -> supported.first()
                else -> ""
            }
            val defaultModelId = g.modelIdByEffort[defaultEffort] ?: g.fallbackModelId
            RemoteModelGroup(
                id = g.id,
                label = g.label,
                provider = g.provider,
                badge = g.badge,
                quotaPct = g.quotaPct,
                supportedEfforts = supported,
                defaultEffort = defaultEffort,
                defaultModelId = defaultModelId,
                supportsImages = g.supportsImages,
                modelIdByEffort = g.modelIdByEffort.toMap(),
                exactLabelsByEffort = g.exactLabelsByEffort.toMap(),
                supportsImagesByEffort = g.supportsImagesByEffort.toMap()
            )
        }
    }

    private fun normalizeEffortKey(raw: String?): String? {
        val clean = raw?.trim()?.lowercase().orEmpty()
        return when (clean) {
            "low", "minimal", "fast" -> "Low"
            "medium", "standard", "balanced" -> "Medium"
            "high", "thinking", "deep" -> "High"
            "xhigh", "extra_high", "extrahigh" -> "XHigh"
            else -> null
        }
    }

    private fun inferProvider(label: String): String {
        val low = label.lowercase()
        return when {
            low.contains("claude") -> "Anthropic"
            low.contains("gemini") -> "Google"
            low.contains("gpt") || low.startsWith("o3") || low.startsWith("o4") -> "OpenAI"
            else -> "Antigravity"
        }
    }

    private fun localizeBadge(rawBadge: String, isRecommended: Boolean, label: String): String {
        val low = rawBadge.lowercase()
        return when {
            low == "default" -> "默认"
            low == "recommended" || isRecommended -> "推荐"
            low == "new" -> "新"
            low == "fast" || label.contains("Flash", ignoreCase = true) -> "极速"
            low == "reasoning" -> "深度推理"
            low == "balanced" -> "均衡"
            low == "stable" -> "稳定"
            rawBadge.isNotBlank() -> rawBadge
            else -> ""
        }
    }

    fun fileUriToPath(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (!trimmed.startsWith("file://", ignoreCase = true)) {
            return trimmed
        }
        return runCatching {
            val withoutScheme = trimmed.substring(7)
            val authority: String
            val rawPath: String
            if (withoutScheme.startsWith("/")) {
                authority = ""
                rawPath = withoutScheme
            } else {
                val slashIdx = withoutScheme.indexOf('/')
                if (slashIdx > 0) {
                    authority = withoutScheme.substring(0, slashIdx)
                    rawPath = withoutScheme.substring(slashIdx)
                } else {
                    authority = ""
                    rawPath = "/$withoutScheme"
                }
            }
            val decoded = URLDecoder.decode(rawPath.replace("+", "%2B"), "UTF-8")
            if (authority.isNotEmpty() && !authority.equals("localhost", ignoreCase = true)) {
                "\\\\$authority${decoded.replace('/', '\\')}"
            } else {
                val winMatch = URI_WINDOWS_DRIVE_RE.matchEntire(decoded)
                if (winMatch != null) {
                    val drive = winMatch.groupValues[1].lowercase()
                    val rest = winMatch.groupValues[2].replace('/', '\\').ifEmpty { "\\" }
                    "$drive:$rest"
                } else {
                    decoded.ifEmpty { trimmed }
                }
            }
        }.getOrElse { trimmed }
    }

    fun pathToFileUri(rawPath: String): String {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("file://", ignoreCase = true)) return trimmed
        if (trimmed.startsWith("\\\\")) {
            val normalized = trimmed.removePrefix("\\\\").replace('\\', '/')
            val parts = normalized.split('/')
            if (parts.isNotEmpty()) {
                val host = parts[0]
                val rest = parts.drop(1).joinToString("/") { encodePathSegment(it) }
                return "file://$host/$rest"
            }
        }
        val winMatch = WINDOWS_DRIVE_RE.matchEntire(trimmed)
        if (winMatch != null) {
            val drive = winMatch.groupValues[1].lowercase()
            val rest = winMatch.groupValues[2].replace('\\', '/')
            val encodedRest = rest.split('/').joinToString("/") { seg ->
                if (seg.isEmpty()) "" else encodePathSegment(seg)
            }
            val leading = if (encodedRest.startsWith("/")) encodedRest else "/$encodedRest"
            return "file:///$drive:$leading"
        }
        val normalizedPosix = trimmed.replace('\\', '/')
        val encoded = normalizedPosix.split('/').joinToString("/") { seg ->
            if (seg.isEmpty()) "" else encodePathSegment(seg)
        }
        val leading = if (encoded.startsWith("/")) encoded else "/$encoded"
        return "file://$leading"
    }

    private fun encodePathSegment(segment: String): String {
        return URLEncoder.encode(segment, "UTF-8")
            .replace("+", "%20")
            .replace("%21", "!")
            .replace("%27", "'")
            .replace("%28", "(")
            .replace("%29", ")")
            .replace("%7E", "~")
    }

    fun formatDeepLink(cascadeId: String): String = "agy://c/${cascadeId.trim()}"

    fun parseDeepLink(rawUri: String?): AgyDeepLink? {
        val trimmed = rawUri?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("agy", ignoreCase = true)) return null
        val host = uri.host?.lowercase().orEmpty()
        val pathParts = uri.path.orEmpty().trim('/').split('/').filter { it.isNotBlank() }
        return when (host) {
            "settings" -> AgyDeepLink.Settings
            "c", "conversation" -> {
                val id = pathParts.firstOrNull()?.trim().orEmpty()
                if (id.isNotEmpty()) AgyDeepLink.Conversation(id) else null
            }
            else -> null
        }
    }

    suspend fun readRule(state: TunnelState, path: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(path, "UTF-8")
            val (code, body) = requestTextWithAutoAuth(
                state = state,
                method = "GET",
                pathAndQuery = "/__agy/api/rules/read?path=$encoded"
            )
            if (code !in 200..299) {
                throw IllegalStateException(extractError(body, "读取规则失败 ($code)"))
            }
            JSONObject(body).optString("content", "")
        }
    }

    suspend fun saveRule(state: TunnelState, path: String, content: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply {
                put("path", path)
                put("content", content)
            }.toString()
            val (code, body) = requestTextWithAutoAuth(
                state = state,
                method = "POST",
                pathAndQuery = "/__agy/api/rules/save",
                jsonBody = payload
            )
            if (code !in 200..299) {
                throw IllegalStateException(extractError(body, "保存规则失败 ($code)"))
            }
        }
    }

    suspend fun getSignInStatus(state: TunnelState): Result<SignInStatusResult> = withContext(Dispatchers.IO) {
        runCatching {
            val (code, body) = requestTextWithAutoAuth(state, "GET", "/__agy/api/signin/status")
            if (code !in 200..299) {
                throw IllegalStateException(extractError(body, "获取登录状态失败 ($code)"))
            }
            val obj = JSONObject(body)
            SignInStatusResult(
                signedIn = obj.optBoolean("signedIn", false),
                needsSignIn = obj.optBoolean("needsSignIn", false),
                available = obj.optBoolean("available", false)
            )
        }
    }

    suspend fun beginSignIn(state: TunnelState): Result<SignInBeginResult> = withContext(Dispatchers.IO) {
        runCatching {
            val (code, body) = requestTextWithAutoAuth(state, "POST", "/__agy/api/signin/begin", "{}")
            if (code !in 200..299) {
                throw IllegalStateException(extractError(body, "发起 Google 登录失败 ($code)"))
            }
            val obj = JSONObject(body)
            SignInBeginResult(
                signedIn = obj.optBoolean("signedIn", false),
                authUrl = obj.optString("authUrl", ""),
                mode = obj.optString("mode", "")
            )
        }
    }

    suspend fun completeSignIn(state: TunnelState, pasted: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply { put("pasted", pasted.trim()) }.toString()
            val (code, body) = requestTextWithAutoAuth(state, "POST", "/__agy/api/signin/complete", payload)
            if (code !in 200..299) {
                throw IllegalStateException(extractError(body, "提交登录授权失败 ($code)"))
            }
        }
    }

    suspend fun submitOAuthCallback(state: TunnelState, callbackUrl: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply { put("url", callbackUrl.trim()) }.toString()
            val (code, body) = requestTextWithAutoAuth(state, "POST", "/__agy/api/oauth-callback", payload)
            if (code !in 200..299) {
                throw IllegalStateException(extractError(body, "回调投递失败 ($code)"))
            }
            JSONObject(body).optBoolean("delivered", true)
        }
    }

    suspend fun fetchLoopbackPreview(
        state: TunnelState,
        port: Int,
        path: String = "/"
    ): Result<LoopbackPreviewResult> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply {
                put("port", port)
                put("method", "GET")
                put("path", if (path.startsWith("/")) path else "/$path")
                put("headers", JSONArray())
                put("bodyBase64", "")
            }.toString()
            val (code, body) = requestTextWithAutoAuth(state, "POST", "/__agy/api/loopback-fetch", payload)
            if (code !in 200..299) {
                throw IllegalStateException(extractError(body, "端口预览请求失败 ($code)"))
            }
            val obj = JSONObject(body)
            val noListener = obj.optBoolean("noListener", false)
            val statusCode = obj.optInt("statusCode", 0)
            var contentType = "text/plain"
            val headers = obj.optJSONArray("headers") ?: JSONArray()
            for (i in 0 until headers.length()) {
                val h = headers.optJSONObject(i) ?: continue
                if (h.optString("name").equals("Content-Type", ignoreCase = true)) {
                    contentType = h.optString("value", "text/plain")
                    break
                }
            }
            val b64 = obj.optString("bodyBase64", "")
            val decoded = if (b64.isNotEmpty()) {
                String(Base64.getMimeDecoder().decode(b64), Charsets.UTF_8)
            } else {
                ""
            }
            LoopbackPreviewResult(
                statusCode = statusCode,
                contentType = contentType,
                bodyText = decoded,
                noListener = noListener
            )
        }
    }

    suspend fun uploadStream(
        context: Context,
        state: TunnelState,
        uri: Uri,
        fileName: String,
        projectPath: String,
        onProgress: (Int) -> Unit
    ): Result<UploadedFileResult> = withContext(Dispatchers.IO) {
        runCatching {
            establishSessionCookie(state, forceRefresh = false).getOrThrow()
            val totalSize = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.length
            } ?: -1L
            context.contentResolver.openInputStream(uri)?.use { rawIn ->
                uploadFromInputStream(state, BufferedInputStream(rawIn), totalSize, fileName, projectPath, onProgress)
            } ?: throw IllegalStateException("无法读取所选文件")
        }
    }

    suspend fun uploadBytes(
        state: TunnelState,
        bytes: ByteArray,
        fileName: String,
        projectPath: String,
        onProgress: (Int) -> Unit
    ): Result<UploadedFileResult> = withContext(Dispatchers.IO) {
        runCatching {
            establishSessionCookie(state, forceRefresh = false).getOrThrow()
            uploadFromInputStream(
                state = state,
                input = bytes.inputStream(),
                totalSize = bytes.size.toLong(),
                fileName = fileName,
                projectPath = projectPath,
                onProgress = onProgress
            )
        }
    }

    private suspend fun uploadFromInputStream(
        state: TunnelState,
        input: InputStream,
        totalSize: Long,
        fileName: String,
        projectPath: String,
        onProgress: (Int) -> Unit
    ): UploadedFileResult {
        val uploadId = "and_" + UUID.randomUUID().toString().replace("-", "").take(16)
        val buffer = ByteArray(CHUNK_BYTES)
        val estimatedChunks = if (totalSize > 0) {
            ((totalSize + CHUNK_BYTES - 1) / CHUNK_BYTES).toInt().coerceAtLeast(1)
        } else {
            0
        }

        var offset = 0L
        var chunkIdx = 0
        var lastResp: UploadedFileResult? = null
        var firstChunkLen = readFullyUpTo(input, buffer)
        if (firstChunkLen <= 0) {
            withContext(Dispatchers.Main) { onProgress(30) }
            val res = postUploadChunkWithRetry(state, uploadId, 0, 1, 0L, fileName, projectPath, ByteArray(0))
            withContext(Dispatchers.Main) { onProgress(100) }
            return res
        }

        val totalChunks = if (estimatedChunks > 0) {
            estimatedChunks
        } else if (firstChunkLen < buffer.size) {
            1
        } else {
            val allBytes = ByteArrayOutputStream().apply {
                write(buffer, 0, firstChunkLen)
                write(input.readBytes())
            }.toByteArray()
            return uploadChunkedBytes(state, uploadId, allBytes, fileName, projectPath, onProgress)
        }

        while (firstChunkLen > 0) {
            val chunkSlice = if (firstChunkLen == buffer.size) buffer else buffer.copyOf(firstChunkLen)
            lastResp = postUploadChunkWithRetry(
                state = state,
                uploadId = uploadId,
                chunkIndex = chunkIdx,
                totalChunks = totalChunks,
                chunkOffset = offset,
                fileName = fileName,
                projectPath = projectPath,
                data = chunkSlice
            )
            offset += firstChunkLen
            chunkIdx++
            val pct = if (totalSize > 0) {
                ((offset * 100L) / totalSize).toInt().coerceIn(5, 100)
            } else {
                100
            }
            withContext(Dispatchers.Main) { onProgress(pct) }
            if (chunkIdx >= totalChunks) break
            firstChunkLen = readFullyUpTo(input, buffer)
        }

        return lastResp ?: throw IllegalStateException("上传未返回有效响应")
    }

    private suspend fun uploadChunkedBytes(
        state: TunnelState,
        uploadId: String,
        allBytes: ByteArray,
        fileName: String,
        projectPath: String,
        onProgress: (Int) -> Unit
    ): UploadedFileResult {
        val totalChunks = ((allBytes.size + CHUNK_BYTES - 1) / CHUNK_BYTES).coerceAtLeast(1)
        var lastResp: UploadedFileResult? = null
        for (i in 0 until totalChunks) {
            val start = i * CHUNK_BYTES
            val end = minOf(start + CHUNK_BYTES, allBytes.size)
            val slice = allBytes.copyOfRange(start, end)
            lastResp = postUploadChunkWithRetry(
                state = state,
                uploadId = uploadId,
                chunkIndex = i,
                totalChunks = totalChunks,
                chunkOffset = start.toLong(),
                fileName = fileName,
                projectPath = projectPath,
                data = slice
            )
            val pct = ((end.toLong() * 100L) / allBytes.size).toInt().coerceIn(5, 100)
            withContext(Dispatchers.Main) { onProgress(pct) }
        }
        return lastResp ?: throw IllegalStateException("上传失败")
    }

    private suspend fun postUploadChunkWithRetry(
        state: TunnelState,
        uploadId: String,
        chunkIndex: Int,
        totalChunks: Int,
        chunkOffset: Long,
        fileName: String,
        projectPath: String,
        data: ByteArray
    ): UploadedFileResult {
        val usedCookie = cachedSessionCookie
        val first = postUploadChunkRaw(state, uploadId, chunkIndex, totalChunks, chunkOffset, fileName, projectPath, data)
        if (isAuthRejected(first.code, first.location)) {
            establishSessionCookie(state, forceRefresh = true, failedCookie = usedCookie).getOrThrow()
            val second = postUploadChunkRaw(state, uploadId, chunkIndex, totalChunks, chunkOffset, fileName, projectPath, data)
            return second.toResult(fileName, data.size.toLong())
        }
        return first.toResult(fileName, data.size.toLong())
    }

    private data class UploadRawResp(val code: Int, val location: String, val body: String) {
        fun toResult(fileName: String, sizeFallback: Long): UploadedFileResult {
            val obj = runCatching { JSONObject(body) }.getOrElse { JSONObject() }
            if (code !in 200..299 || !obj.optBoolean("success", false)) {
                throw IllegalStateException(obj.optString("error").ifBlank { "上传失败 ($code)" })
            }
            return UploadedFileResult(
                fileName = obj.optString("fileName", fileName),
                relativePath = obj.optString("relativePath", ""),
                fullPath = obj.optString("fullPath", ""),
                size = obj.optLong("size", sizeFallback)
            )
        }
    }

    private fun postUploadChunkRaw(
        state: TunnelState,
        uploadId: String,
        chunkIndex: Int,
        totalChunks: Int,
        chunkOffset: Long,
        fileName: String,
        projectPath: String,
        data: ByteArray
    ): UploadRawResp {
        val qs = buildString {
            append("uploadId=").append(URLEncoder.encode(uploadId, "UTF-8"))
            append("&chunkIndex=").append(chunkIndex)
            append("&totalChunks=").append(totalChunks)
            append("&chunkOffset=").append(chunkOffset)
            append("&fileName=").append(URLEncoder.encode(fileName, "UTF-8"))
            if (projectPath.isNotBlank() && projectPath != "独立对话") {
                append("&projectPath=").append(URLEncoder.encode(projectPath, "UTF-8"))
            }
        }
        val boundary = "----AgyUpload" + UUID.randomUUID().toString().replace("-", "")
        val conn = openAuthenticatedConnection(state, "POST", "/__agy/api/upload?$qs")
        try {
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.doOutput = true

            val safeFile = fileName.replace("\"", "_")
            val header = "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"$safeFile\"\r\n" +
                "Content-Type: application/octet-stream\r\n\r\n"
            val footer = "\r\n--$boundary--\r\n"
            val headerBytes = header.toByteArray(Charsets.UTF_8)
            val footerBytes = footer.toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(headerBytes.size + data.size + footerBytes.size)

            DataOutputStream(conn.outputStream).use { out ->
                out.write(headerBytes)
                out.write(data)
                out.write(footerBytes)
                out.flush()
            }

            val code = conn.responseCode
            val location = conn.getHeaderField("Location").orEmpty()
            val respText = readConnBody(conn, code)
            return UploadRawResp(code, location, respText)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun readFullyUpTo(input: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val n = input.read(buf, total, buf.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun readConnBody(conn: HttpURLConnection, code: Int): String {
        val stream = if (code in 200..399) conn.inputStream else (conn.errorStream ?: conn.inputStream)
        return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
    }

    private fun extractError(body: String, fallback: String): String {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return fallback
        return runCatching {
            val obj = JSONObject(trimmed)
            obj.optString("message").ifBlank { obj.optString("error") }.ifBlank { fallback }
        }.getOrElse { trimmed.take(200) }
    }
}
