package com.jiannuoc.antigravityremote

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class ProtocolAndModelsTest {

    @Test
    fun parseModelConfigArray_handlesXHighSingleVariantAndSupportsImages() {
        val arr = JSONArray(
            """
            [
              {
                "label": "Gemini 4 Neon (Low)",
                "modelOrAlias": { "model": "MODEL_PLACEHOLDER_M532" },
                "supportsImages": true,
                "quotaInfo": { "remainingFraction": 0.93 },
                "tagTitle": "New"
              },
              {
                "label": "Gemini 4 Neon (High)",
                "modelOrAlias": { "model": "MODEL_PLACEHOLDER_M534" },
                "supportsImages": true,
                "isRecommended": true,
                "quotaInfo": { "remainingFraction": 0.93 }
              },
              {
                "label": "Gemini 4 Neon (XHigh)",
                "modelOrAlias": { "model": "MODEL_PLACEHOLDER_M535" },
                "supportsImages": true,
                "quotaInfo": { "remainingFraction": 0.93 }
              },
              {
                "label": "Orchestrator (Neon)",
                "modelOrAlias": { "model": "MODEL_PLACEHOLDER_M600" },
                "supportsImages": true
              },
              {
                "label": "GPT-OSS 120B (Medium)",
                "modelOrAlias": { "model": "MODEL_PLACEHOLDER_M700" },
                "supportsImages": false
              },
              {
                "label": "Disabled Model (High)",
                "modelOrAlias": { "model": "MODEL_DISABLED" },
                "disabled": true
              }
            ]
            """.trimIndent()
        )

        val groups = AgyApiClient.parseModelConfigArray(arr)
        assertEquals(3, groups.size)

        val neon = groups[0]
        assertEquals("Gemini 4 Neon", neon.label)
        assertEquals(listOf("Low", "High", "XHigh"), neon.supportedEfforts)
        assertEquals("MODEL_PLACEHOLDER_M535", neon.modelIdForEffort("XHigh"))
        assertEquals("MODEL_PLACEHOLDER_M534", neon.modelIdForEffort("High"))
        assertEquals("MODEL_PLACEHOLDER_M532", neon.modelIdForEffort("Low"))
        assertTrue(neon.supportsImages)
        assertEquals("93%", neon.quotaPct)

        val orch = groups[1]
        assertEquals("Orchestrator (Neon)", orch.label)
        assertTrue("Single-variant model must not fabricate efforts", orch.supportedEfforts.size <= 1)
        assertEquals("MODEL_PLACEHOLDER_M600", orch.defaultModelId)

        val gptOss = groups[2]
        assertEquals("GPT-OSS 120B", gptOss.label)
        assertEquals(listOf("Medium"), gptOss.supportedEfforts)
        assertFalse(gptOss.supportsImages)
        assertEquals("MODEL_PLACEHOLDER_M700", gptOss.modelIdForEffort("Medium"))
    }

    @Test
    fun fileUriRoundtrip_handlesWindowsChineseAndSpaces() {
        val rawUri = "file:///d%3A/Antigravity%E8%BF%9C%E7%A8%8B/my%20file.kt"
        val path = AgyApiClient.fileUriToPath(rawUri)
        assertEquals("d:\\Antigravity远程\\my file.kt", path)

        val roundtrip = AgyApiClient.pathToFileUri(path)
        assertEquals("file:///d:/Antigravity%E8%BF%9C%E7%A8%8B/my%20file.kt", roundtrip)
        assertEquals(path, AgyApiClient.fileUriToPath(roundtrip))

        assertEquals("/home/dev/app/main.kt", AgyApiClient.fileUriToPath("file:///home/dev/app/main.kt"))
        assertEquals("file:///home/dev/app/main.kt", AgyApiClient.pathToFileUri("/home/dev/app/main.kt"))
    }

    @Test
    fun deepLink_formatsCanonicalAndParsesAllVariants() {
        assertEquals("agy://c/abc-123", AgyApiClient.formatDeepLink("abc-123"))
        assertEquals(AgyDeepLink.Conversation("abc-123"), AgyApiClient.parseDeepLink("agy://c/abc-123"))
        assertEquals(AgyDeepLink.Conversation("abc-123"), AgyApiClient.parseDeepLink("agy://conversation/abc-123/"))
        assertEquals(AgyDeepLink.Settings, AgyApiClient.parseDeepLink("agy://settings"))
        assertNull(AgyApiClient.parseDeepLink("https://example.com"))
    }

    @Test
    fun parseProjects_excludesSidecarsArchivedAndOutsideOfProject() {
        val resp = JSONObject(
            """
            {
              "projects": [
                {
                  "id": "p-real",
                  "name": "Antigravity远程",
                  "archived": false,
                  "projectResources": {
                    "resources": [
                      { "gitFolder": { "folderUri": "file:///d%3A/Antigravity%E8%BF%9C%E7%A8%8B", "defaultBranch": "main" } }
                    ]
                  },
                  "environments": {
                    "environments": [
                      { "id": "env-1", "name": "codex/android-session-viewer-poc" }
                    ]
                  }
                },
                {
                  "id": "p-sidecar",
                  "name": "Internal Sidecar",
                  "sidecar": { "sidecarId": "sc-1" }
                },
                {
                  "id": "outside-of-project",
                  "name": "Outside"
                },
                {
                  "id": "p-archived",
                  "name": "Archived",
                  "archived": true
                }
              ]
            }
            """.trimIndent()
        )
        val projects = LsRpcClient.parseProjects(resp)
        assertEquals(1, projects.size)
        assertEquals("p-real", projects[0].id)
        assertEquals("d:\\Antigravity远程", projects[0].primaryPath)
        assertEquals("main", projects[0].defaultBranch)
        assertEquals(listOf("codex/android-session-viewer-poc"), projects[0].environments.map { it.name })
    }

    @Test
    fun connectStreamFraming_handlesPlainGzipAndEndStreamError() {
        val plainObj = JSONObject().put("hello", "world")
        val plainFrame = LsRpcClient.frameConnectRequest(plainObj)

        val gzipPayload = ByteArrayOutputStream().use { bos ->
            GZIPOutputStream(bos).use { gz ->
                gz.write("""{"compressed":true}""".toByteArray(Charsets.UTF_8))
            }
            bos.toByteArray()
        }
        val gzipFrame = ByteArray(5 + gzipPayload.size).apply {
            this[0] = 0x01
            this[1] = ((gzipPayload.size ushr 24) and 0xFF).toByte()
            this[2] = ((gzipPayload.size ushr 16) and 0xFF).toByte()
            this[3] = ((gzipPayload.size ushr 8) and 0xFF).toByte()
            this[4] = (gzipPayload.size and 0xFF).toByte()
            gzipPayload.copyInto(this, 5)
        }

        val endBytes = """{"error":{"code":"internal","message":"stream closed"}}""".toByteArray(Charsets.UTF_8)
        val endFrame = ByteArray(5 + endBytes.size).apply {
            this[0] = 0x02
            this[1] = ((endBytes.size ushr 24) and 0xFF).toByte()
            this[2] = ((endBytes.size ushr 16) and 0xFF).toByte()
            this[3] = ((endBytes.size ushr 8) and 0xFF).toByte()
            this[4] = (endBytes.size and 0xFF).toByte()
            endBytes.copyInto(this, 5)
        }

        val combined = plainFrame + gzipFrame + endFrame
        val frames = mutableListOf<JSONObject>()
        var capturedError: String? = null
        val handle = LsStreamHandle()
        val errored = LsRpcClient.readConnectJsonFrames(
            input = ByteArrayInputStream(combined),
            handle = handle,
            onJson = { frames.add(it) },
            onError = { capturedError = it }
        )

        assertTrue(errored)
        assertEquals(2, frames.size)
        assertEquals("world", frames[0].optString("hello"))
        assertTrue(frames[1].optBoolean("compressed"))
        assertNotNull(capturedError)
        assertTrue(capturedError!!.contains("stream closed"))
    }
}
