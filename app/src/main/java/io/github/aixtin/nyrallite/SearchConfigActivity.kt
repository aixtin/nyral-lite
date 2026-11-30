package io.github.aixtin.nyrallite

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.aixtin.nyrallite.plugins.system.SearchConfig
import io.github.aixtin.nyrallite.plugins.system.SearchPrefs

/** 搜索设置页：Tavily API Key。 */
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
        val inTavilyKey = findViewById<EditText>(R.id.in_search_tavily_key)
        // 密钥只在用户填过时显示
        inTavilyKey.setText(config.tavilyKey)

        findViewById<Button>(R.id.btn_search_save).setOnClickListener {
            SearchPrefs.save(
                this,
                SearchConfig(tavilyKey = inTavilyKey.text.toString().trim()),
            )
            Toast.makeText(this, R.string.search_saved, Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
