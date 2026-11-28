package io.github.aixtin.nyrallite.plugins.system

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 网页搜索客户端：SearXNG JSON 与 Tavily 双后端。
 * 纯 JVM 实现，便于单测；网络层用 HttpURLConnection，不引第三方依赖。
 *
 * 端点与密钥来自应用设置（见 [SearchPrefs]）：
 * - SearXNG：GET {endpoint}/search?q=...&format=json，端点用户可配，默认公共实例；
 * - Tavily：POST https://api.tavily.com/search，需要用户自己的 API Key。
 */
internal object WebSearchClient {

    /** 单条搜索结果：给模型看的标题、链接与摘要。 */
    data class SearchHit(val title: String, val url: String, val snippet: String)

    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 15_000

    /** 交付给模型的结果条数上限：再多只会稀释上下文 */
    private const val MAX_HITS = 8

    /** 搜索端点普遍要求浏览器式 UA（SearXNG 限流器同理），默认 UA 会被拒 */
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    /** SearXNG JSON 搜索。endpoint 形如 https://host/searxng（不带末尾斜杠）。 */
    fun searchSearxng(endpoint: String, query: String): List<SearchHit> {
        val base = endpoint.trim().trimEnd('/')
        require(base.startsWith("https://")) { "SearXNG 端点必须是 https 地址" }
        val url = "$base/search?q=${URLEncoder.encode(query, "UTF-8")}&format=json"
        return parseSearxng(http(url, method = "GET", body = null))
    }

    /** Tavily 搜索。apiKey 为用户自己的密钥，缺失时直接报错提示配置。 */
    fun searchTavily(apiKey: String, query: String): List<SearchHit> {
        if (apiKey.isBlank()) {
            throw IllegalStateException("Tavily 未配置 API Key，请在设置中填写，或改用 searxng")
        }
        val payload = JSONObject()
            .put("api_key", apiKey.trim())
            .put("query", query)
            .put("max_results", MAX_HITS)
            .toString()
        return parseTavily(http("https://api.tavily.com/search", method = "POST", body = payload))
    }

    /** SearXNG JSON 响应解析：results[].{title,url,content}，缺字段跳过。 */
    internal fun parseSearxng(json: String): List<SearchHit> = parseHits(json)

    /** Tavily 响应解析：results[].{title,url,content}，缺字段跳过。 */
    internal fun parseTavily(json: String): List<SearchHit> = parseHits(json)

    /** 两个后端的响应结构一致：results 数组 + title/url/content 字段 */
    private fun parseHits(json: String): List<SearchHit> {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val arr = obj.optJSONArray("results") ?: return emptyList()
        val hits = ArrayList<SearchHit>(MAX_HITS)
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val url = item.optString("url")
            if (url.isBlank()) continue
            hits += SearchHit(
                title = item.optString("title"),
                url = url,
                snippet = item.optString("content"),
            )
            if (hits.size >= MAX_HITS) break
        }
        return hits
    }

    private fun http(url: String, method: String, body: String?): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.requestMethod = method
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code: ${text.take(200)}")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }
}
