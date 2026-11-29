package io.github.aixtin.nyrallite

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.aixtin.nyrallite.contract.ApiConfigStore
import io.github.aixtin.nyrallite.kernel.get
import io.github.aixtin.nyrallite.plugins.system.SearchPrefs
import io.github.aixtin.nyrallite.plugins.system.SshPrefs

/** 设置主页：模型、搜索与关于三个入口。 */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(v.paddingLeft, bars.top, v.paddingRight, bars.bottom)
            insets
        }
        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<View>(R.id.entry_model).setOnClickListener {
            startActivity(Intent(this, ModelConfigActivity::class.java))
        }
        findViewById<View>(R.id.entry_search).setOnClickListener {
            startActivity(Intent(this, SearchConfigActivity::class.java))
        }
        findViewById<View>(R.id.entry_ssh).setOnClickListener {
            startActivity(Intent(this, SshConfigActivity::class.java))
        }
        findViewById<View>(R.id.entry_about).setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        renderSummaries()
    }

    /** 入口的当前值摘要，从子页返回后自动刷新。 */
    private fun renderSummaries() {
        val api = kernel.services.get<ApiConfigStore>().load()
        findViewById<TextView>(R.id.summary_model).text =
            if (api.model.isBlank() && api.baseUrl.isBlank()) {
                getString(R.string.settings_unset)
            } else {
                getString(R.string.settings_model_on, api.model.ifBlank { "—" }, api.baseUrl)
            }
        findViewById<TextView>(R.id.summary_search).text =
            SearchPrefs.load(this).searxngEndpoint
        findViewById<TextView>(R.id.summary_ssh).text =
            SshPrefs.aliases(this).joinToString("、").ifBlank { getString(R.string.settings_unset) }
    }
}
