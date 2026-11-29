package io.github.aixtin.nyrallite.plugins.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SshExecutorTest {

    @Test
    fun `clip keeps short text intact`() {
        val text = "hello world"
        assertEquals(text, SshExecutor.clip(text, 100))
    }

    @Test
    fun `clip keeps head and tail with omission marker`() {
        val text = (1..10_000).joinToString("") { "x" }
        val clipped = SshExecutor.clip(text, 100)
        assertTrue(clipped.length < 300)
        assertTrue(clipped.startsWith("x".repeat(100)))
        assertTrue(clipped.endsWith("x".repeat(100)))
        assertTrue(clipped.contains("中间省略"))
    }

    @Test
    fun `mimeOf maps image extensions and falls back to octet stream`() {
        assertEquals("image/png", SshExecutor.mimeOf("shot.PNG"))
        assertEquals("image/jpeg", SshExecutor.mimeOf("/tmp/a.JPG"))
        assertEquals("image/webp", SshExecutor.mimeOf("b.webp"))
        assertEquals("application/octet-stream", SshExecutor.mimeOf("app.log"))
        assertEquals("application/octet-stream", SshExecutor.mimeOf("noext"))
    }
}
