package com.jiannuoc.antigravityremote

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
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
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

data class SignInStatusResult(
    val signedIn: Boolean,
    val needsSignIn: Boolean,
    val available: Boolean
)

data class SignInBeginResult(
    val signedIn: Boolean,
    val authUrl: String,
    val mode: String
)

data class LoopbackPreviewResult(
    val statusCode: Int,
    val contentType: String,
    val bodyText: String,
    val noListener: Boolean
)

data class UploadedFileResult(
    val fileName: String,
    val relativePath: String,
    val fullPath: String,
    val size: Long
)

object AgyApiClient {
    private const val CHUNK_BYTES = 4 * 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 45_000

    suspend fun readRule(state: TunnelState, path: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(path, "UTF-8")
            val (code, body) = requestText(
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
            val (code, body) = requestText(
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
            val (code, body) = requestText(state, "GET", "/__agy/api/signin/status")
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
            val (code, body) = requestText(state, "POST", "/__agy/api/signin/begin", "{}")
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
            val (code, body) = requestText(state, "POST", "/__agy/api/signin/complete", payload)
            if (code !in 200..299) {
                throw IllegalStateException(extractError(body, "提交登录授权失败 ($code)"))
            }
        }
    }

    suspend fun submitOAuthCallback(state: TunnelState, callbackUrl: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply { put("url", callbackUrl.trim()) }.toString()
            val (code, body) = requestText(state, "POST", "/__agy/api/oauth-callback", payload)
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
            val (code, body) = requestText(state, "POST", "/__agy/api/loopback-fetch", payload)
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
                String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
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

        // Read first chunk to decide single-shot vs multi-chunk when totalSize is unknown.
        var offset = 0L
        var chunkIdx = 0
        var lastResp: UploadedFileResult? = null
        var firstChunkLen = readFullyUpTo(input, buffer)
        if (firstChunkLen <= 0) {
            // Empty file upload as 0-byte single chunk
            withContext(Dispatchers.Main) { onProgress(30) }
            val res = postUploadChunk(state, uploadId, 0, 1, 0L, fileName, projectPath, ByteArray(0))
            withContext(Dispatchers.Main) { onProgress(100) }
            return res
        }

        val totalChunks = if (estimatedChunks > 0) {
            estimatedChunks
        } else if (firstChunkLen < buffer.size) {
            1
        } else {
            // Stream via buffered chunks if unknown size spans > 4 MiB
            val allBytes = ByteArrayOutputStream().apply {
                write(buffer, 0, firstChunkLen)
                val rest = input.readBytes()
                write(rest)
            }.toByteArray()
            return uploadChunkedBytes(state, uploadId, allBytes, fileName, projectPath, onProgress)
        }

        while (firstChunkLen > 0) {
            val chunkSlice = if (firstChunkLen == buffer.size) buffer else buffer.copyOf(firstChunkLen)
            lastResp = postUploadChunk(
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
            lastResp = postUploadChunk(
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

    private fun readFullyUpTo(input: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val n = input.read(buf, total, buf.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun postUploadChunk(
        state: TunnelState,
        uploadId: String,
        chunkIndex: Int,
        totalChunks: Int,
        chunkOffset: Long,
        fileName: String,
        projectPath: String,
        data: ByteArray
    ): UploadedFileResult {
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
        val conn = openConnection(state, "POST", "/__agy/api/upload?$qs")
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
        val respText = readConnBody(conn, code)
        val obj = JSONObject(respText)
        if (code !in 200..299 || !obj.optBoolean("success", false)) {
            throw IllegalStateException(obj.optString("error").ifBlank { "上传失败 ($code)" })
        }
        return UploadedFileResult(
            fileName = obj.optString("fileName", fileName),
            relativePath = obj.optString("relativePath", ""),
            fullPath = obj.optString("fullPath", ""),
            size = obj.optLong("size", data.size.toLong())
        )
    }

    private fun requestText(
        state: TunnelState,
        method: String,
        pathAndQuery: String,
        jsonBody: String? = null
    ): Pair<Int, String> {
        val conn = openConnection(state, method, pathAndQuery)
        if (jsonBody != null) {
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.doOutput = true
            val bytes = jsonBody.toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
        }
        val code = conn.responseCode
        return code to readConnBody(conn, code)
    }

    private fun openConnection(state: TunnelState, method: String, pathAndQuery: String): HttpURLConnection {
        check(state.socksPort > 0) { "WireGuard 隧道尚未启动" }
        val base = state.targetUrl.trimEnd('/')
        val path = if (pathAndQuery.startsWith("/")) pathAndQuery else "/$pathAndQuery"
        val url = URL(base + path)
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", state.socksPort))
        val conn = url.openConnection(proxy) as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = CONNECT_TIMEOUT_MS
        conn.readTimeout = READ_TIMEOUT_MS
        conn.useCaches = false
        conn.instanceFollowRedirects = false
        conn.setRequestProperty("Origin", base)
        CookieManager.getInstance().getCookie(base)?.takeIf { it.isNotBlank() }?.let { cookie ->
            conn.setRequestProperty("Cookie", cookie)
        }
        if (conn is HttpsURLConnection) {
            val (factory, _) = TunnelRepository.buildTrustManagerAndSslFactory(state.rootCaPem)
            conn.sslSocketFactory = factory
        }
        return conn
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
            obj.optString("error").ifBlank { fallback }
        }.getOrElse { trimmed.take(200) }
    }
}
