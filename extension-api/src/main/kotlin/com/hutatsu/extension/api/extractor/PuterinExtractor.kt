package com.hutatsu.extension.api.extractor

import android.util.Base64
import com.hutatsu.extension.api.model.VideoSourceItem
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Extractor for puterin.biz embeds used by otakudesu/kotakanime.
 *
 * Protocol:
 * 1. Fetch embed HTML (/e/<code>) and parse `window.__PX = { n, d, v }`.
 * 2. Fetch 32-byte hex key from `/api/pk?n=<n>`.
 * 3. Decrypt `d` (base64: iv[12] || ciphertext || tag[16]) using AES-256-GCM.
 * 4. Parse player JSON -> `file` (/api/hls?t=...) as HLS [VideoSourceItem].
 */
object PuterinExtractor {

    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val DEFAULT_REFERER = "https://otakudesu.monster/"
    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_BITS = 128

    private val PX_REGEX = Regex("""window\.__PX\s*=\s*(\{[\s\S]*?\});""")
    private val ORIGIN_REGEX = Regex("""^(https?://[^/]+)""", RegexOption.IGNORE_CASE)

    fun extract(
        embedUrl: String,
        userAgent: String = DEFAULT_USER_AGENT,
        referer: String = DEFAULT_REFERER,
        fetcher: (url: String, ua: String, ref: String) -> String = ::httpGet,
    ): List<VideoSourceItem> {
        val html = runCatching { fetcher(embedUrl, userAgent, referer) }.getOrNull().orEmpty()
        if (html.isBlank()) return emptyList()

        val pxJson = PX_REGEX.find(html)?.groupValues?.getOrNull(1) ?: return emptyList()
        val px = runCatching { JSONObject(pxJson) }.getOrNull() ?: return emptyList()
        val nonce = px.optString("n").trim()
        val dataB64 = px.optString("d").trim()
        if (nonce.isEmpty() || dataB64.isEmpty()) return emptyList()

        val origin = ORIGIN_REGEX.find(embedUrl)?.groupValues?.getOrNull(1) ?: "https://puterin.biz"
        val pkUrl = "$origin/api/pk?n=${URLEncoder.encode(nonce, "UTF-8")}"
        val keyHex = runCatching { fetcher(pkUrl, userAgent, embedUrl) }.getOrNull()?.trim().orEmpty()
        if (keyHex.length < 64) return emptyList()

        val decrypted = runCatching { aesGcmDecrypt(keyHex, dataB64) }.getOrNull() ?: return emptyList()
        val player = runCatching { JSONObject(decrypted) }.getOrNull() ?: return emptyList()
        val rawFile = player.optString("file").trim()
        if (rawFile.isEmpty()) return emptyList()

        val streamUrl = when {
            rawFile.startsWith("http://") || rawFile.startsWith("https://") -> rawFile
            rawFile.startsWith("/") -> "$origin$rawFile"
            else -> "$origin/$rawFile"
        }
        val isHls = player.optString("type").equals("hls", ignoreCase = true) ||
            streamUrl.contains(".m3u8", ignoreCase = true) ||
            streamUrl.contains("/api/hls", ignoreCase = true)

        return listOf(
            VideoSourceItem(
                url = streamUrl,
                quality = "auto",
                isHls = isHls,
                headers = mapOf(
                    "User-Agent" to userAgent,
                    "Referer" to embedUrl,
                ),
            ),
        )
    }

    /**
     * Decrypts AES-256-GCM payload encoded as Base64 (`iv[12] || ciphertext || tag[16]`).
     */
    fun aesGcmDecrypt(keyHex: String, dataB64: String): String {
        val keyBytes = hexToBytes(keyHex.trim())
        val raw = Base64.decode(dataB64.trim(), Base64.DEFAULT)
        require(raw.size > GCM_IV_LENGTH + 16) { "Invalid AES-GCM payload length" }
        val iv = raw.copyOfRange(0, GCM_IV_LENGTH)
        val cipherTextAndTag = raw.copyOfRange(GCM_IV_LENGTH, raw.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(keyBytes, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, iv),
        )
        return String(cipher.doFinal(cipherTextAndTag), Charsets.UTF_8)
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Hex string must have even length" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun httpGet(url: String, userAgent: String, referer: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Referer", referer)
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) "" else conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
