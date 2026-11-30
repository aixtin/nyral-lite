package io.github.aixtin.nyrallite.plugins.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 搜索客户端解析逻辑的单元测试：缺字段跳过、坏输入返回空。 */
class WebSearchClientTest {

    @Test
    fun `tavily 解析标准响应`() {
        val json = """
            {"query":"kotlin","results":[
                {"title":"Kotlin Lang","url":"https://kotlinlang.org","content":"Kotlin programming language"},
                {"title":"GitHub","url":"https://github.com/torvalds/linux","content":"Linux kernel source tree"}
            ]}
        """
        val hits = WebSearchClient.parseTavily(json)
        assertEquals(2, hits.size)
        assertEquals("Kotlin Lang", hits[0].title)
        assertEquals("https://kotlinlang.org", hits[0].url)
        assertEquals("Kotlin programming language", hits[0].snippet)
    }

    @Test
    fun `tavily 缺 url 的条目被跳过`() {
        val json = """
            {"results":[
                {"title":"no url","content":"..."},
                {"title":"ok","url":"https://example.com","content":"fine"}
            ]}
        """
        val hits = WebSearchClient.parseTavily(json)
        assertEquals(1, hits.size)
        assertEquals("https://example.com", hits[0].url)
    }

    @Test
    fun `tavily 超过上限只保留前 8 条`() {
        val items = (1..12).joinToString(",") {
            """{"title":"t$it","url":"https://e.com/$it","content":"c$it"}"""
        }
        val hits = WebSearchClient.parseTavily("""{"results":[$items]}""")
        assertEquals(8, hits.size)
        assertEquals("https://e.com/1", hits[0].url)
        assertEquals("https://e.com/8", hits[7].url)
    }

    @Test
    fun `tavily 空结果与坏 JSON 返回空列表`() {
        assertTrue(WebSearchClient.parseTavily("""{"results":[]}""").isEmpty())
        assertTrue(WebSearchClient.parseTavily("""{"detail":"Unauthorized"}""").isEmpty())
        assertTrue(WebSearchClient.parseTavily("not json at all").isEmpty())
    }

    @Test
    fun `tavily 未配置 key 直接报错`() {
        val err = runCatching { WebSearchClient.searchTavily("", "q") }.exceptionOrNull()
        assertTrue(err is IllegalStateException)
    }
}
