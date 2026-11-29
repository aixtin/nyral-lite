package io.github.aixtin.nyrallite.plugins.system

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SshPrefsTest {

    @Test
    fun `alias allows letters digits underscore dash`() {
        assertTrue(SshPrefs.validAlias("atin"))
        assertTrue(SshPrefs.validAlias("home_server-01"))
        assertTrue(SshPrefs.validAlias("A_b-C9"))
    }

    @Test
    fun `alias rejects unsafe or oversized names`() {
        assertFalse(SshPrefs.validAlias(""))
        assertFalse(SshPrefs.validAlias("a b"))
        assertFalse(SshPrefs.validAlias("../etc"))
        assertFalse(SshPrefs.validAlias("中文名"))
        assertFalse(SshPrefs.validAlias("a".repeat(33)))
    }
}
