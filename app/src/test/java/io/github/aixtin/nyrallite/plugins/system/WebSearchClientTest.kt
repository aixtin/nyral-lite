package io.github.aixtin.nyrallite.plugins.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 搜索客户端解析逻辑的单元测试：两个后端响应结构一致，缺字段跳过、坏输入返回空。 */
class WebSearchClientTest {

    @Test
    fun `searxng 解析标准响应`() {
        val json = """
            {"query":"linux","results":[
                {"title":"Kernel.org","url":"https://www.kernel.org/","content":"The Linux Kernel Archives"},
                {"title":"GitHub","url":"https://github.com/torvalds/linux","content":"Linux kernel source tree"}
            ]}
        """.trimIndent()
        val hits = WebSearchClient.parseSearxng(json)
        assertEquals(2, hits.size)
        assertEquals("Kernel.org", hits[0].title)
        assertEquals("https://www.kernel.org/", hits[0].url)
        assertEquals("The Linux Kernel Archives", hits[0].snippet)
    }

    @Test
    fun `searxng 缺 url 的条目被跳过`() {
        val json = """
            {"results":[
                {"title":"no url","content":"..."},
                {"title":"ok","url":"https://example.com","content":"fine"}
            ]}
        """.trimIndent()
        val hits = WebSearchClient.parseSearxng(json)
        assertEquals(1, hits.size)
        assertEquals("https://example.com", hits[0].url)
    }

    @Test
    fun `searxng 超过上限只保留前 8 条`() {
        val items = (1..12).joinToString(",") {
            """{"title":"t$it","url":"https://e.com/$it","content":"c$it"}"""
        }
        val hits = WebSearchClient.parseSearxng("""{"results":[$items]}""")
        assertEquals(8, hits.size)
        assertEquals("https://e.com/1", hits[0].url)
        assertEquals("https://e.com/8", hits[7].url)
    }

    @Test
    fun `searxng 空结果与坏 JSON 返回空列表`() {
        assertTrue(WebSearchClient.parseSearxng("""{"results":[]}""").isEmpty())
        assertTrue(WebSearchClient.parseSearxng("not json at all").isEmpty())
        assertTrue(WebSearchClient.parseSearxng("""{"error":"rate limited"}""").isEmpty())
    }

    @Test
    fun `tavily 解析标准响应`() {
        val json = """
            {"query":"kotlin","results":[
                {"title":"Kotlin Lang","url":"https://kotlinlang.org","content":"Kotlin programming language"}
            ]}
        """.trimIndent()
        val hits = WebSearchClient.parseTavily(json)
        assertEquals(1, hits.size)
        assertEquals("Kotlin Lang", hits[0].title)
        assertEquals("https://kotlinlang.org", hits[0].url)
    }

    @Test
    fun `tavily 空结果与坏 JSON 返回空列表`() {
        assertTrue(WebSearchClient.parseTavily("""{"results":[]}""").isEmpty())
        assertTrue(WebSearchClient.parseTavily("""{"detail":"Unauthorized"}""").isEmpty())
    }
}
