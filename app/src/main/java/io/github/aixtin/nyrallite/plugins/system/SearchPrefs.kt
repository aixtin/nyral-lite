package io.github.aixtin.nyrallite.plugins.system

import android.content.Context

/**
 * 搜索配置的存取：落在 system-tools 插件的命名空间里（同一 prefs 文件同一 key），
 * 设置页经 [SearchPrefs] 直接读写，插件侧每次调用时重新加载，改完即生效。
 */
object SearchPrefs {

    private const val PREFS_NAME = "nyral_lite_plugin_config"
    private const val NS = "system-tools"
    private const val KEY_TAVILY_KEY = "$NS/tavily_key"

    fun load(context: Context): SearchConfig {
        val sp = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return SearchConfig(
            tavilyKey = sp.getString(KEY_TAVILY_KEY, null).orEmpty(),
        )
    }

    fun save(context: Context, config: SearchConfig) {
        val sp = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        sp.edit()
            .putString(KEY_TAVILY_KEY, config.tavilyKey.trim())
            .apply()
    }
}

/** 搜索后端配置：Tavily 密钥。没填 key 时 web_search 不注册。 */
data class SearchConfig(
    val tavilyKey: String = "",
)
