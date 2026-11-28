package io.github.aixtin.nyrallite.plugins.system

import android.content.Context

/**
 * 搜索配置的存取：落在 system-tools 插件的命名空间里（同一 prefs 文件同一 key），
 * 设置页经 [SearchPrefs] 直接读写，插件侧每次调用时重新加载，改完即生效。
 */
object SearchPrefs {

    private const val PREFS_NAME = "nyral_lite_plugin_config"
    private const val NS = "system-tools"
    private const val KEY_ENDPOINT = "$NS/searxng_endpoint"
    private const val KEY_TAVILY_KEY = "$NS/tavily_key"

    /** SearXNG 默认公共实例；用户可在设置里换成自建端点 */
    const val DEFAULT_SEARXNG_ENDPOINT = "https://searx.be"

    fun load(context: Context): SearchConfig {
        val sp = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return SearchConfig(
            searxngEndpoint = sp.getString(KEY_ENDPOINT, null) ?: DEFAULT_SEARXNG_ENDPOINT,
            tavilyKey = sp.getString(KEY_TAVILY_KEY, null).orEmpty(),
        )
    }

    fun save(context: Context, config: SearchConfig) {
        val sp = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        sp.edit()
            .putString(KEY_ENDPOINT, config.searxngEndpoint.trim())
            .putString(KEY_TAVILY_KEY, config.tavilyKey.trim())
            .apply()
    }
}

/** 搜索后端配置：SearXNG 端点 + Tavily 密钥。 */
data class SearchConfig(
    val searxngEndpoint: String = SearchPrefs.DEFAULT_SEARXNG_ENDPOINT,
    val tavilyKey: String = "",
)
