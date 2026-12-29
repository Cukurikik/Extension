package id.cukurikik.core.extractor

import id.cukurikik.core.model.ChallengeSignal
import id.cukurikik.core.network.CloudflareChallengeException
import id.cukurikik.core.network.CoreCloudflareDetector
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Live extractor for BioskopKeren's puterin.biz player.
 * Protocol verified from `/assets/px.js`:
 *  1. Embed page contains `window.__PX = { "n": "<nonce>", "d": "<base64(12B IV || ciphertext+GCM tag)>" }`.
 *  2. `GET <origin>/api/pk?n=<nonce>` returns a 64-char hex AES-256 key.
 *  3. AES-256-GCM decryption yields the JWPlayer config JSON (`file`, optional `sources`/`tracks`).
 */
class PuterinExtractor : CoreVideoExtractor {

    override val name: String = "Puterin"

    private val pxRegex = Regex("""window\.__PX\s*=\s*(\{.*?\})\s*;""", setOf(RegexOption.DOT_MATCHES_ALL))
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override fun canHandle(url: String): Boolean {
        val host = LiveHostExtractorUtils.hostOf(url)
        return host.contains("puterin") || host.contains("putarin")
    }

    override fun extract(
        url: String,
        referer: String,
        client: OkHttpClient,
        baseHeaders: Headers,
    ): CoreExtractorResult {
        val sessionClient = LiveHostExtractorUtils.withSessionCookieJarIfMissing(client)
        val origin = LiveHostExtractorUtils.originOf(url)
        val host = LiveHostExtractorUtils.hostOf(url)
        val embedHeaders = baseHeaders.newBuilder().set("Referer", referer).build()

        val html = try {
            sessionClient.newCall(Request.Builder().url(url).headers(embedHeaders).build())
                .execute()
                .use { response ->
                    val body = response.body?.string().orEmpty()
                    if (CoreCloudflareDetector.isChallenge(response.code, response.header("cf-mitigated"), body)) {
                        return CoreExtractorResult(
                            challenge = ChallengeSignal(
                                host = host,
                                statusCode = response.code,
                                reason = "Cloudflare challenge pada $name",
                                fallbackUrl = url,
                            ),
                        )
                    }
                    if (!response.isSuccessful) {
                        return CoreExtractorResult(
                            challenge = ChallengeSignal(
                                host = host,
                                statusCode = response.code,
                                reason = "Gagal memuat halaman embed $name (HTTP ${response.code})",
                                fallbackUrl = url,
                            ),
                        )
                    }
                    body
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
            return CoreExtractorResult()
        }

        val pxRaw = pxRegex.find(html)?.groupValues?.getOrNull(1)
            ?: return CoreExtractorResult(
                challenge = ChallengeSignal(
                    host = host,
                    statusCode = 200,
                    reason = "Payload window.__PX tidak ditemukan di $name (gunakan fallback WebView)",
                    fallbackUrl = url,
                ),
            )

        val pxObj = runCatching { json.parseToJsonElement(pxRaw).jsonObject }.getOrNull()
        val nonce = pxObj?.get("n")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val encData = pxObj?.get("d")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        if (nonce == null || encData == null) {
            return CoreExtractorResult(
                challenge = ChallengeSignal(
                    host = host,
                    statusCode = 200,
                    reason = "Struktur window.__PX berubah di $name",
                    fallbackUrl = url,
                ),
            )
        }

        val encodedNonce = URLEncoder.encode(nonce, "UTF-8")
        val keyUrl = "$origin/api/pk?n=$encodedNonce"
        val keyHeaders = baseHeaders.newBuilder()
            .set("Referer", url)
            .set("Origin", origin)
            .set("Accept", "*/*")
            .build()

        val keyHex = runCatching {
            sessionClient.newCall(Request.Builder().url(keyUrl).headers(keyHeaders).build())
                .execute()
                .use { response ->
                    if (!response.isSuccessful) return@use null
                    response.body?.string()?.trim()
                }
        }.getOrNull()

        if (keyHex.isNullOrBlank() || keyHex.length < 64) {
            return CoreExtractorResult(
                challenge = ChallengeSignal(
                    host = host,
                    statusCode = 403,
                    reason = "Kunci AES /api/pk gagal diambil dari $name (gunakan fallback WebView)",
                    fallbackUrl = url,
                ),
            )
        }

        val decryptedJson = decryptAesGcm(keyHex, encData)
            ?: return CoreExtractorResult(
                challenge = ChallengeSignal(
                    host = host,
                    statusCode = 200,
                    reason = "Dekripsi AES-256-GCM gagal di $name (gunakan fallback WebView)",
                    fallbackUrl = url,
                ),
            )

        val playerObj = runCatching { json.parseToJsonElement(decryptedJson).jsonObject }.getOrNull()
            ?: return CoreExtractorResult(
                challenge = ChallengeSignal(
                    host = host,
                    statusCode = 200,
                    reason = "Config player JSON tidak valid dari $name",
                    fallbackUrl = url,
                ),
            )

        val streamHeaders = LiveHostExtractorUtils.streamHeaders(
            referer = "$origin/",
            baseHeaders = baseHeaders,
            includeOrigin = true,
        )
        val streams = LiveHostExtractorUtils.parseSourcesFromPlayerObject(
            obj = playerObj,
            pageUrl = url,
            serverLabel = name,
            headers = streamHeaders,
        )

        return CoreExtractorResult(
            streams = streams,
            challenge = if (streams.isEmpty()) {
                ChallengeSignal(
                    host = host,
                    statusCode = 200,
                    reason = "Config player $name tidak memuat sumber video",
                    fallbackUrl = url,
                )
            } else null,
        )
    }

    internal fun decryptAesGcm(keyHex: String, base64Payload: String): String? = runCatching {
        val keyBytes = CoreJsUnpacker.decodeHexBytes(keyHex) ?: return null
        if (keyBytes.size != 32 && keyBytes.size != 16 && keyBytes.size != 24) return null
        val combined = CoreJsUnpacker.decodeBase64Bytes(base64Payload) ?: return null
        if (combined.size <= 28) return null // 12-byte IV + at least 16-byte GCM tag
        val iv = combined.copyOfRange(0, 12)
        val cipherAndTag = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val plain = cipher.doFinal(cipherAndTag)
        String(plain, Charsets.UTF_8)
    }.getOrNull()
}
