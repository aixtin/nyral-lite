package io.github.aixtin.nyrallite.plugins.system

import android.content.Context
import io.github.aixtin.nyrallite.plugins.storageprefs.KeyProtector

/**
 * SSH 连接配置的存取：落在 system-tools 同一 prefs 文件里，按别名分键。
 *
 * 秘密（密码 / 私钥）经 [KeyProtector] 加密后落盘；模型只能看到别名，
 * 主机、凭据等细节永远不进模型上下文。
 * 首次连接记录的主机指纹（TOFU）也存这里，后续连接校验防劫持。
 * [Connection.via] 指向另一条连接的别名作为跳板，可递归多层。
 */
object SshPrefs {

    private const val PREFS_NAME = "nyral_lite_plugin_config"
    private const val NS = "ssh"
    private const val KEY_ALIASES = "$NS/aliases"

    const val AUTH_PASSWORD = "password"
    const val AUTH_KEY = "key"

    /** 一条 SSH 连接配置。secret 是解密后的明文，只在内存中短暂存在。 */
    data class Connection(
        val alias: String,
        val host: String,
        val port: Int,
        val user: String,
        val authType: String,
        val secret: String,
        /** 跳板连接的别名；空串表示直连。 */
        val via: String = "",
        val hostKeyFingerprint: String = "",
    )

    fun aliases(context: Context): List<String> {
        val sp = prefs(context)
        return ArrayList(sp.getStringSet(KEY_ALIASES, emptySet())).sorted()
    }

    fun load(context: Context, alias: String): Connection? {
        val sp = prefs(context)
        val base = "$NS/$alias"
        val host = sp.getString("$base/host", null) ?: return null
        val encSecret = sp.getString("$base/secret", null) ?: return null
        val secret = KeyProtector.decrypt(encSecret) ?: encSecret
        return Connection(
            alias = alias,
            host = host,
            port = sp.getInt("$base/port", 22),
            user = sp.getString("$base/user", "root") ?: "root",
            authType = sp.getString("$base/auth", AUTH_PASSWORD) ?: AUTH_PASSWORD,
            secret = secret,
            via = sp.getString("$base/via", "").orEmpty(),
            hostKeyFingerprint = sp.getString("$base/hostkey", "").orEmpty(),
        )
    }

    fun save(context: Context, conn: Connection) {
        val sp = prefs(context)
        val base = "$NS/${conn.alias}"
        val encSecret = KeyProtector.encrypt(conn.secret) ?: conn.secret
        sp.edit()
            .putString("$base/host", conn.host.trim())
            .putInt("$base/port", conn.port)
            .putString("$base/user", conn.user.trim())
            .putString("$base/auth", conn.authType)
            .putString("$base/secret", encSecret)
            .putString("$base/via", conn.via.trim())
            .putString("$base/hostkey", conn.hostKeyFingerprint)
            .apply()
        val aliases = HashSet(sp.getStringSet(KEY_ALIASES, emptySet()))
        aliases.add(conn.alias)
        sp.edit().putStringSet(KEY_ALIASES, aliases).apply()
    }

    fun delete(context: Context, alias: String) {
        val sp = prefs(context)
        val base = "$NS/$alias"
        sp.edit()
            .remove("$base/host")
            .remove("$base/port")
            .remove("$base/user")
            .remove("$base/auth")
            .remove("$base/secret")
            .remove("$base/via")
            .remove("$base/hostkey")
            .apply()
        val aliases = HashSet(sp.getStringSet(KEY_ALIASES, emptySet()))
        aliases.remove(alias)
        sp.edit().putStringSet(KEY_ALIASES, aliases).apply()
    }

    /** 首次连接成功后记录主机指纹（TOFU），后续连接逐条比对。 */
    fun saveHostKey(context: Context, alias: String, fingerprint: String) {
        prefs(context).edit()
            .putString("$NS/$alias/hostkey", fingerprint)
            .apply()
    }

    /** 别名同时用作 prefs 键名，只放行安全字符。 */
    fun validAlias(alias: String): Boolean =
        alias.matches(Regex("[A-Za-z0-9_-]{1,32}"))

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
