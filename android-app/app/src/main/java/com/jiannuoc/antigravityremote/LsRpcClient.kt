package com.jiannuoc.antigravityremote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.HttpURLConnection
import java.util.UUID
import java.util.zip.GZIPInputStream

data class LsConversationSummary(
    val id: String,
    val trajectoryId: String,
    val title: String,
    val stepCount: Int,
    val lastModifiedTime: String,
    val status: String,
    val workspacePath: String,
    val branch: String
)

data class LsStep(
    val index: Int,
    val type: String,
    val status: String,
    val createdAt: String,
    val raw: JSONObject
)

data class LsStepPage(
    val steps: List<LsStep>
)

data class LsStreamFrame(
    val steps: List<LsStep>,
    val fullyIdle: Boolean,
    val status: String
)

class LsStreamHandle internal constructor() {
    @Volatile
    internal var connection: HttpURLConnection? = null

    @Volatile
    internal var input: InputStream? = null

    @Volatile
    internal var closed: Boolean = false

    fun cancel() {
        closed = true
        runCatching { input?.close() }
        runCatching { connection?.disconnect() }
        input = null
        connection = null
    }
}

object LsRpcClient {
    private const val SERVICE_PATH = "/exa.language_server_pb.LanguageServerService"
    private const val MAX_FRAME_BYTES = 32 * 1024 * 1024
    private const val MAX_DECODED_BYTES = 32 * 1024 * 1024

    suspend fun listConversations(state: TunnelState): Result<List<LsConversationSummary>> =
        withContext(Dispatchers.IO) {
            AgyApiClient.callConnectRpc(
                state = state,
                method = "GetAllCascadeTrajectories",
                bodyObj = JSONObject().put("excludeSubtrajectories", true)
            ).mapCatching { parseConversations(it) }
        }

    suspend fun getSteps(
        state: TunnelState,
        cascadeId: String,
        stepOffset: Int
    ): Result<LsStepPage> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(
            state = state,
            method = "GetCascadeTrajectorySteps",
            bodyObj = JSONObject()
                .put("cascadeId", cascadeId)
                .put("stepOffset", stepOffset.coerceAtLeast(0))
        ).mapCatching { parseStepPage(it, stepOffset.coerceAtLeast(0)) }
    }

    suspend fun convertToMarkdown(
        state: TunnelState,
        cascadeId: String
    ): Result<String> = withContext(Dispatchers.IO) {
        AgyApiClient.callConnectRpc(
            state = state,
            method = "ConvertTrajectoryToMarkdown",
            bodyObj = JSONObject().put("conversationId", cascadeId)
        ).mapCatching { it.optString("markdown").trim() }
    }

    fun streamAgentStateUpdates(
        state: TunnelState,
        cascadeId: String,
        startIndex: Int,
        onUpdate: (LsStreamFrame) -> Unit,
        onError: (String) -> Unit,
        onClosed: () -> Unit
    ): LsStreamHandle {
        val handle = LsStreamHandle()
        val bodyBytes = frameConnectRequest(
            JSONObject()
                .put("conversationId", cascadeId)
                .put("subscriberId", UUID.randomUUID().toString())
                .put("disableRehydration", true)
                .put("initialStepsPageBounds", JSONObject().put("startIndex", startIndex.coerceAtLeast(0)))
        )

        val thread = Thread({
            runStreamThread(state, bodyBytes, handle, onUpdate, onError, onClosed)
        }, "agy-ls-stream")
        thread.isDaemon = true
        thread.start()
        return handle
    }

    private fun runStreamThread(
        state: TunnelState,
        bodyBytes: ByteArray,
        handle: LsStreamHandle,
        onUpdate: (LsStreamFrame) -> Unit,
        onError: (String) -> Unit,
        onClosed: () -> Unit
    ) {
        var localInput: InputStream? = null
        var localConnection: HttpURLConnection? = null
        try {
            val conn = AgyApiClient.openConnection(
                state = state,
                method = "POST",
                pathAndQuery = "$SERVICE_PATH/StreamAgentStateUpdates"
            )
            localConnection = conn
            handle.connection = conn
            if (handle.closed) return
            conn.connectTimeout = 15_000
            conn.readTimeout = 0
            conn.setRequestProperty("Content-Type", "application/connect+json")
            conn.setRequestProperty("Connect-Protocol-Version", "1")
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(bodyBytes.size)
            if (handle.closed) return
            conn.outputStream.use { it.write(bodyBytes) }

            val code = conn.responseCode
            if (code !in 200..299) {
                val errorBody = (conn.errorStream ?: conn.inputStream)
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
                    .orEmpty()
                throw IllegalStateException(
                    errorBody.trim().ifBlank { "流式订阅失败 ($code)" }
                )
            }

            val input = BufferedInputStream(conn.inputStream)
            localInput = input
            handle.input = input
            if (handle.closed) return
            val errored = readConnectFrames(input, handle, onUpdate, onError)
            if (!errored && !handle.closed) {
                onClosed()
            }
        } catch (t: Throwable) {
            if (!handle.closed) {
                onError(t.message ?: t.javaClass.simpleName)
            }
        } finally {
            runCatching { localInput?.close() }
            runCatching { localConnection?.disconnect() }
        }
    }

    private fun readConnectFrames(
        input: InputStream,
        handle: LsStreamHandle,
        onUpdate: (LsStreamFrame) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        val header = ByteArray(5)
        while (!handle.closed) {
            if (!readFully(input, header)) return false
            val flags = header[0].toInt() and 0xFF
            val length = ((header[1].toInt() and 0xFF) shl 24) or
                ((header[2].toInt() and 0xFF) shl 16) or
                ((header[3].toInt() and 0xFF) shl 8) or
                (header[4].toInt() and 0xFF)
            if (length < 0 || length > MAX_FRAME_BYTES) {
                throw IllegalStateException("流式帧过大: $length bytes")
            }
            if (length == 0) continue

            val payload = ByteArray(length)
            if (!readFully(input, payload)) return false
            val compressed = (flags and 0x01) != 0
            val endStream = (flags and 0x02) != 0
            val decoded = if (compressed) gunzip(payload) else payload
            val text = String(decoded, Charsets.UTF_8)

            if (endStream) {
                val endObj = runCatching { JSONObject(text) }.getOrNull()
                val error = endObj?.optJSONObject("error")
                if (error != null) {
                    val message = error.optString("message").ifBlank { error.toString() }
                    onError(message)
                    return true
                }
                return false
            }

            val obj = runCatching { JSONObject(text) }.getOrElse {
                onError("流式帧解析失败: ${it.message}")
                return true
            }
            val update = obj.optJSONObject("update") ?: obj
            val steps = parseStepsUpdate(update)
            onUpdate(
                LsStreamFrame(
                    steps = steps,
                    fullyIdle = update.optBoolean("fullyIdle", false),
                    status = update.optString("status").trim()
                )
            )
        }
        return false
    }

    private fun parseConversations(resp: JSONObject): List<LsConversationSummary> {
        val summaries = resp.optJSONObject("trajectorySummaries") ?: return emptyList()
        val result = mutableListOf<LsConversationSummary>()
        val keys = summaries.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val obj = summaries.optJSONObject(id) ?: continue
            val workspaces = obj.optJSONArray("workspaces")
            val workspace = workspaces?.optJSONObject(0)
            val workspacePath = AgyApiClient.fileUriToPath(
                workspace?.optString("workspaceFolderAbsoluteUri").orEmpty()
            )
            result.add(
                LsConversationSummary(
                    id = id,
                    trajectoryId = obj.optString("trajectoryId").trim(),
                    title = obj.optString("summary")
                        .trim()
                        .ifBlank { obj.optString("title").trim() }
                        .ifBlank { "会话 ${id.take(8)}" },
                    stepCount = obj.optInt("stepCount", 0),
                    lastModifiedTime = obj.optString("lastModifiedTime").trim(),
                    status = obj.optString("status").trim(),
                    workspacePath = workspacePath,
                    branch = workspace?.optString("branchName").orEmpty().trim()
                )
            )
        }
        return result.sortedByDescending { it.lastModifiedTime }
    }

    private fun parseStepPage(resp: JSONObject, offset: Int): LsStepPage {
        val steps = resp.optJSONArray("steps") ?: JSONArray()
        return LsStepPage(parseSteps(steps, offset))
    }

    private fun parseStepsUpdate(update: JSONObject): List<LsStep> {
        val mainUpdate = update.optJSONObject("mainTrajectoryUpdate") ?: return emptyList()
        val stepsUpdate = mainUpdate.optJSONObject("stepsUpdate") ?: return emptyList()
        val indices = stepsUpdate.optJSONArray("indices") ?: JSONArray()
        val steps = stepsUpdate.optJSONArray("steps") ?: JSONArray()
        if (steps.length() == 0) return emptyList()

        val result = mutableListOf<LsStep>()
        val count = minOf(indices.length(), steps.length())
        if (count == 0) {
            return parseSteps(steps, 0)
        }
        for (i in 0 until count) {
            val raw = steps.optJSONObject(i) ?: continue
            val fallbackIndex = indices.optInt(i, i)
            result.add(parseStep(raw, fallbackIndex))
        }
        return result
    }

    private fun parseSteps(array: JSONArray, offset: Int): List<LsStep> {
        val result = mutableListOf<LsStep>()
        for (i in 0 until array.length()) {
            val raw = array.optJSONObject(i) ?: continue
            result.add(parseStep(raw, offset + i))
        }
        return result
    }

    private fun parseStep(raw: JSONObject, fallbackIndex: Int): LsStep {
        val metadata = raw.optJSONObject("metadata")
        val sourceInfo = metadata?.optJSONObject("sourceTrajectoryStepInfo")
        val index = sourceInfo?.optInt("stepIndex", fallbackIndex) ?: fallbackIndex
        val createdAt = metadata?.optString("createdAt").orEmpty()
            .ifBlank { metadata?.optString("completedAt").orEmpty() }
        return LsStep(
            index = index,
            type = raw.optString("type").trim(),
            status = raw.optString("status").trim(),
            createdAt = createdAt.trim(),
            raw = raw
        )
    }

    private fun frameConnectRequest(obj: JSONObject): ByteArray {
        val payload = obj.toString().toByteArray(Charsets.UTF_8)
        val frame = ByteArray(5 + payload.size)
        frame[0] = 0
        frame[1] = ((payload.size ushr 24) and 0xFF).toByte()
        frame[2] = ((payload.size ushr 16) and 0xFF).toByte()
        frame[3] = ((payload.size ushr 8) and 0xFF).toByte()
        frame[4] = (payload.size and 0xFF).toByte()
        payload.copyInto(frame, 5)
        return frame
    }

    private fun readFully(input: InputStream, target: ByteArray): Boolean {
        var read = 0
        while (read < target.size) {
            val n = input.read(target, read, target.size - read)
            if (n < 0) {
                if (read == 0) return false
                throw EOFException("流式帧被截断")
            }
            read += n
        }
        return true
    }

    private fun gunzip(payload: ByteArray): ByteArray {
        GZIPInputStream(payload.inputStream()).use { gzip ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = gzip.read(buffer)
                if (n < 0) break
                total += n
                if (total > MAX_DECODED_BYTES) {
                    throw IllegalStateException("流式帧解压后过大: $total bytes")
                }
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }
    }
}
