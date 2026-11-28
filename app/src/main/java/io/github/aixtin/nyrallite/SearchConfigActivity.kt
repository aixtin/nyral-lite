package io.github.aixtin.nyrallite

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.aixtin.nyrallite.plugins.system.SearchPrefs

/** 搜索设置页：SearXNG 端点与 Tavily API Key。 */
class SearchConfigActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_search_config)
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(v.paddingLeft, bars.top, v.paddingRight, maxOf(bars.bottom, ime.bottom))
            insets
        }
        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }

        val config = SearchPrefs.load(this)
        val inEndpoint = findViewById<EditText>(R.id.in_search_endpoint)
        val inTavilyKey = findViewById<EditText>(R.id.in_search_tavily_key)
        // 端点显示实际生效值（含默认值），密钥只在用户填过时显示
        inEndpoint.setText(config.searxngEndpoint)
        inTavilyKey.setText(config.tavilyKey)

        findViewById<Button>(R.id.btn_search_save).setOnClickListener {
            val endpoint = inEndpoint.text.toString().trim()
                .ifBlank { SearchPrefs.DEFAULT_SEARXNG_ENDPOINT }
            if (!endpoint.startsWith("https://")) {
                Toast.makeText(this, R.string.search_endpoint_invalid, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            SearchPrefs.save(
                this,
                io.github.aixtin.nyrallite.plugins.system.SearchConfig(
                    searxngEndpoint = endpoint,
                    tavilyKey = inTavilyKey.text.toString().trim(),
                ),
            )
            Toast.makeText(this, R.string.search_saved, Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
