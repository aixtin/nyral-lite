package io.github.aixtin.nyrallite.plugins.system

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 受限网络拉取：仅 https、响应体超上限截断头部交付。
 * 明文 http 一律拒绝——URL 来自模型，不放宽到明文。
 *
 * 双路径：
 * - readability（默认，快路径）：直连目标站，HTML 先提取正文再交付（见 [HtmlTextExtractor]），
 *   非 HTML（RSS XML/JSON/纯文本）原样返回；
 * - jina（重路径）：经 r.jina.ai 代理抓取（免费无 key，限速 20 RPM），支持 PDF 和 JS 渲染页面，
 *   返回纯文本/markdown，直接截断交付。第三方公共服务，地址写死，后续如需可换可在设置留口子。
 *
 * offset 可跳过响应体前 N 字节，用于超大响应的分段读取兜底。
 */
internal object HttpFetcher {

    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 5_000

    /** jina 重路径要等远端渲染，超时放宽 */
    private const val JINA_TIMEOUT_MS = 20_000

    private const val JINA_READER_BASE = "https://r.jina.ai/"

    const val EXTRACT_READABILITY = "readability"
    const val EXTRACT_JINA = "jina"

    /**
     * 提取正文前最多读取的原始字节数。HTML 的 head（样式/脚本）可轻松超过 4KB，
     * 若按 RESULT_CAP 截断后再提取，正文根本没进截断范围，提取只剩标题。
     */
    private const val MAX_PAGE_BYTES = 1_000_000

    /** 模型侧工具结果上限：与原插件通道的 RESULT_CAP 一致 */
    private const val RESULT_CAP = 4096

    fun fetch(url: String, offset: Int = 0, extract: String = EXTRACT_READABILITY): ByteArray? {
        if (!url.startsWith("https://")) return null
        return when (extract) {
            EXTRACT_JINA -> fetchViaJina(url, offset)
            else -> fetchDirect(url, offset)
        }
    }

    /** 快路径：直连目标站，HTML 提取正文，非 HTML 原样截断 */
    private fun fetchDirect(url: String, offset: Int): ByteArray? {
        return runCatching {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            // 跟随同协议跳转（如末尾斜杠 301）；跨到明文 http 由 HttpURLConnection 自身拒绝
            conn.instanceFollowRedirects = true
            // 部分站点拒绝默认 UA，带一个常规标识
            conn.setRequestProperty("User-Agent", "NyralLite/0.1 (+https://github.com/aixtin/nyral-lite)")
            conn.setRequestProperty("Accept", "*/*")
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val input = conn.inputStream ?: return@runCatching null
                input.use {
                    // 先读完整页面再提取正文，提取结果才截断到 RESULT_CAP——
                    // 模型侧工具结果本就按 4000 字截断，交付的是提取后的干货
                    val raw = readFrom(it, offset, MAX_PAGE_BYTES)
                    val text = HtmlTextExtractor.extract(raw.decodeToString())
                    when {
                        text != null ->
                            HtmlTextExtractor.truncateUtf8(text, RESULT_CAP)
                                .toByteArray(Charsets.UTF_8)
                        // 非 HTML（RSS XML/JSON/纯文本）：维持头部 4KB 截断交付
                        else -> raw.copyOf(minOf(raw.size, RESULT_CAP))
                    }
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    /** 重路径：经 r.jina.ai 抓取，返回纯文本/markdown，直接按上限截断 */
    private fun fetchViaJina(url: String, offset: Int): ByteArray? {
        return runCatching {
            val conn = URL("$JINA_READER_BASE$url").openConnection() as HttpURLConnection
            conn.connectTimeout = JINA_TIMEOUT_MS
            conn.readTimeout = JINA_TIMEOUT_MS
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "NyralLite/0.1 (+https://github.com/aixtin/nyral-lite)")
            conn.setRequestProperty("Accept", "text/plain")
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val input = conn.inputStream ?: return@runCatching null
                input.use { readFrom(it, offset, RESULT_CAP) }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    /** 跳过前 offset 字节（循环 read，skipNBytes 在部分 Android API 不可靠），最多再读 cap 字节 */
    private fun readFrom(input: InputStream, offset: Int, cap: Int): ByteArray {
        var skipped = 0
        val skipBuf = ByteArray(8192)
        while (skipped < offset) {
            val n = input.read(skipBuf, 0, minOf(skipBuf.size, offset - skipped))
            if (n < 0) break
            skipped += n
        }
        val out = ByteArrayOutputStream(minOf(cap, 8192))
        val buf = ByteArray(8192)
        var total = 0
        while (total < cap) {
            val n = input.read(buf, 0, minOf(buf.size, cap - total))
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }
}
