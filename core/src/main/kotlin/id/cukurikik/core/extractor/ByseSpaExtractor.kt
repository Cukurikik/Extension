package id.cukurikik.core.extractor

import id.cukurikik.core.model.ChallengeSignal
import id.cukurikik.core.network.CloudflareChallengeException
import id.cukurikik.core.network.CoreCloudflareDetector
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Live extractor for Muvipro / Byse-Filemoon SPA family (`bysetayico.com` etc.).
 * Probes `/api/videos/<code>/embed/playback` and `/api/videos/<code>/playback`.
 * Parses plain playback JSON or unpermuted AES-256-GCM `{ key_parts, iv, payload }` envelopes,
 * and signals WebView fallback cleanly when anti-bot protection returns HTTP 403 or requires JS execution.
 */
class ByseSpaExtractor : CoreVideoExtractor {

    override val name: String = "Byse"

    private val hosts = listOf(
        "bysetayico",
        "bysebuho",
        "bysezejataos",
        "byse.sx",
        "bysevepoin",
        "bysedikamoum",
    )

    private val codeRegex = Regex("""/(?:e|d|v|videos)/([A-Za-z0-9_-]{6,32})""")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override fun canHandle(url: String): Boolean {
        val host = LiveHostExtractorUtils.hostOf(url)
        return hosts.any { host.contains(it) }
    }

    override fun extract(
        url: String,
        referer: String,
        client: OkHttpClient,
        baseHeaders: Headers,
    ): CoreExtractorResult {
        val origin = LiveHostExtractorUtils.originOf(url)
        val host = LiveHostExtractorUtils.hostOf(url)
        val code = codeRegex.find(url)?.groupValues?.getOrNull(1)
            ?: return CoreExtractorResult(
                challenge = ChallengeSignal(
                    host = host,
                    statusCode = 200,
                    reason = "Kode video tidak ditemukan pada URL $name",
                    fallbackUrl = url,
                ),
            )

        val apiCandidates = listOf(
            "$origin/api/videos/$code/embed/playback",
            "$origin/api/videos/$code/playback",
        )
        val apiHeaders = baseHeaders.newBuilder()
            .set("Referer", url)
            .set("Origin", origin)
            .set("Accept", "application/json, text/plain, */*")
            .set("X-Embed-Parent", referer)
            .build()

        var lastStatus = 0
        for (apiUrl in apiCandidates) {
            val payload = try {
                client.newCall(Request.Builder().url(apiUrl).headers(apiHeaders).build())
                    .execute()
                    .use { response ->
                        lastStatus = response.code
                        val body = response.body?.string().orEmpty()
                        if (CoreCloudflareDetector.isChallenge(response.code, response.header("cf-mitigated"), body)) {
                            return CoreExtractorResult(
                                challenge = ChallengeSignal(
                                    host = host,
                                    statusCode = response.code,
                                    reason = "Cloudflare challenge pada API $name",
                                    fallbackUrl = url,
                                ),
                            )
                        }
                        if (!response.isSuccessful || body.isBlank()) null else body
                    }
            } catch (cf: CloudflareChallengeException) {
                return CoreExtractorResult(
                    challenge = ChallengeSignal(
                        host = cf.host,
                        statusCode = cf.statusCode,
                        reason = cf.message ?: "Cloudflare challenge",
                        fallbackUrl = url,
                    ),
                )
            } catch (_: Throwable) {
                null
            } ?: continue

            val root = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: continue
            val resolvedObj = resolvePlaybackObject(root) ?: continue
            val streamHeaders = LiveHostExtractorUtils.streamHeaders(
                referer = "$origin/",
                baseHeaders = baseHeaders,
                includeOrigin = true,
            )
            val streams = LiveHostExtractorUtils.parseSourcesFromPlayerObject(
                obj = resolvedObj,
                pageUrl = url,
                serverLabel = name,
                headers = streamHeaders,
            )
            if (streams.isNotEmpty()) {
                return CoreExtractorResult(streams = streams)
            }
        }

        val reason = if (lastStatus == 403 || lastStatus == 429) {
            "API playback $name membutuhkan sesi browser (HTTP $lastStatus) — gunakan fallback WebView"
        } else {
            "Host SPA $name belum mengembalikan sumber video langsung — gunakan fallback WebView"
        }
        return CoreExtractorResult(
            challenge = ChallengeSignal(
                host = host,
                statusCode = if (lastStatus == 0) 200 else lastStatus,
                reason = reason,
                fallbackUrl = url,
            ),
        )
    }

    internal fun resolvePlaybackObject(root: JsonObject): JsonObject? {
        if (root["sources"] is JsonArray || root["file"] != null || root["url"] != null) {
            return root
        }
        val nestedPlayback = root["playback"] as? JsonObject ?: return null
        if (nestedPlayback["sources"] is JsonArray || nestedPlayback["file"] != null) {
            return nestedPlayback
        }
        val ivB64 = nestedPlayback["iv"]?.jsonPrimitive?.contentOrNull ?: return null
        val payloadB64 = nestedPlayback["payload"]?.jsonPrimitive?.contentOrNull ?: return null
        val keyParts = nestedPlayback["key_parts"] as? JsonArray ?: return null
        if (keyParts.isEmpty()) return null

        val joinedKeyBytes = joinBase64Parts(keyParts) ?: return null
        val ivBytes = CoreJsUnpacker.decodeBase64Bytes(ivB64) ?: return null
        val cipherBytes = CoreJsUnpacker.decodeBase64Bytes(payloadB64) ?: return null
        val decrypted = decryptEnvelope(joinedKeyBytes, ivBytes, cipherBytes) ?: return null
        return runCatching { json.parseToJsonElement(decrypted).jsonObject }.getOrNull()
    }

    private fun joinBase64Parts(parts: JsonArray): ByteArray? {
        val bytes = mutableListOf<Byte>()
        for (el in parts) {
            val partStr = el.jsonPrimitive.contentOrNull ?: return null
            val decoded = CoreJsUnpacker.decodeBase64Bytes(partStr) ?: return null
            for (b in decoded) bytes.add(b)
        }
        return bytes.toByteArray()
    }

    internal fun decryptEnvelope(keyBytes: ByteArray, ivBytes: ByteArray, cipherAndTag: ByteArray): String? = runCatching {
        if (keyBytes.size !in setOf(16, 24, 32) || ivBytes.isEmpty() || cipherAndTag.size <= 16) return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, ivBytes))
        String(cipher.doFinal(cipherAndTag), Charsets.UTF_8)
    }.getOrNull()
}
