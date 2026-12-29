package id.cukurikik.core.extractor

import id.cukurikik.core.model.ChallengeSignal
import id.cukurikik.core.model.StreamSource
import id.cukurikik.core.network.CloudflareChallengeException
import id.cukurikik.core.network.CoreCloudflareDetector
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Live extractor for Rebahin LK21's Morencius / VidHide-EarnVids family.
 * Unpacks Dean Edwards p,a,c,k,e,d JS and parses `var links = {"hls4": ..., "hls3": ..., "hls2": ...}`.
 */
class MorenciusExtractor : CoreVideoExtractor {

    override val name: String = "Morencius"

    private val hosts = listOf(
        "morencius",
        "earnvids",
        "vidhide",
        "smoothpre",
        "dhtpre",
        "peytonepre",
        "movearnpre",
    )

    private val linksJsonRegex = Regex("""var\s+links\s*=\s*(\{[^{}]+\})""")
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
        val reqHeaders = baseHeaders.newBuilder().set("Referer", referer).build()
        val html = try {
            client.newCall(Request.Builder().url(url).headers(reqHeaders).build())
                .execute()
                .use { response ->
                    val body = response.body?.string().orEmpty()
                    if (CoreCloudflareDetector.isChallenge(response.code, response.header("cf-mitigated"), body)) {
                        return CoreExtractorResult(
                            challenge = ChallengeSignal(
                                host = LiveHostExtractorUtils.hostOf(url),
                                statusCode = response.code,
                                reason = "Cloudflare challenge pada host $name",
                                fallbackUrl = url,
                            ),
                        )
                    }
                    if (!response.isSuccessful) return CoreExtractorResult(
                        challenge = if (response.code == 403) {
                            ChallengeSignal(
                                host = LiveHostExtractorUtils.hostOf(url),
                                statusCode = response.code,
                                reason = "Akses ditolak (HTTP 403) di $name",
                                fallbackUrl = url,
                            )
                        } else null,
                    )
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

        val blobs = listOf(html) + CoreJsUnpacker.detectAndUnpackAll(html)
        val subtitles = blobs.flatMap { LiveHostExtractorUtils.parseSubtitlesFromText(it, url) }.distinctBy { it.url }
        val streamHeaders = LiveHostExtractorUtils.streamHeaders(
            referer = LiveHostExtractorUtils.originOf(url) + "/",
            baseHeaders = baseHeaders,
            includeOrigin = true,
        )

        val streams = mutableListOf<StreamSource>()
        val priorityKeys = listOf("hls4", "hls3", "hls2", "hls")
        for (blob in blobs) {
            val match = linksJsonRegex.find(blob)?.groupValues?.getOrNull(1) ?: continue
            val obj = runCatching { json.parseToJsonElement(match).jsonObject }.getOrNull() ?: continue
            for (key in priorityKeys) {
                val raw = obj[key]?.jsonPrimitive?.contentOrNull ?: continue
                val resolved = LiveHostExtractorUtils.normalizeUrl(raw, url) ?: continue
                val kind = LiveHostExtractorUtils.mediaKind(resolved)
                streams.add(
                    StreamSource(
                        url = resolved,
                        quality = "$name - ${key.uppercase()} ($kind)",
                        headers = streamHeaders,
                        subtitles = subtitles,
                        sourceHost = LiveHostExtractorUtils.hostOf(url),
                    ),
                )
            }
        }

        if (streams.isEmpty()) {
            for (blob in blobs) {
                for (mediaUrl in LiveHostExtractorUtils.parseGenericMediaUrls(blob)) {
                    val kind = LiveHostExtractorUtils.mediaKind(mediaUrl)
                    streams.add(
                        StreamSource(
                            url = mediaUrl,
                            quality = "$name ($kind)",
                            headers = streamHeaders,
                            subtitles = subtitles,
                            sourceHost = LiveHostExtractorUtils.hostOf(url),
                        ),
                    )
                }
            }
        }

        return CoreExtractorResult(
            streams = streams.distinctBy { it.url },
            challenge = if (streams.isEmpty()) {
                ChallengeSignal(
                    host = LiveHostExtractorUtils.hostOf(url),
                    statusCode = 200,
                    reason = "Tidak ada tautan HLS/MP4 yang terurai dari $name",
                    fallbackUrl = url,
                )
            } else null,
        )
    }
}
