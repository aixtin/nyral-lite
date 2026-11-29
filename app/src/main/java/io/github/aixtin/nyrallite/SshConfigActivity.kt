package io.github.aixtin.nyrallite

import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.aixtin.nyrallite.plugins.system.SshPrefs

/**
 * SSH 连接设置页：维护连接别名列表（主机 / 端口 / 用户名 / 密码或私钥）。
 * 秘密经 KeyProtector 加密落盘，页面不回显明文。
 */
class SshConfigActivity : AppCompatActivity() {

    private lateinit var spAliases: Spinner
    private lateinit var inAlias: EditText
    private lateinit var inHost: EditText
    private lateinit var inPort: EditText
    private lateinit var inUser: EditText
    private lateinit var spAuth: Spinner
    private lateinit var inSecret: EditText
    private lateinit var tvHostKey: TextView

    private val authTypes = arrayOf(SshPrefs.AUTH_PASSWORD, SshPrefs.AUTH_KEY)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ssh_config)
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(v.paddingLeft, bars.top, v.paddingRight, maxOf(bars.bottom, ime.bottom))
            insets
        }
        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }

        spAliases = findViewById(R.id.sp_ssh_alias)
        inAlias = findViewById(R.id.in_ssh_alias)
        inHost = findViewById(R.id.in_ssh_host)
        inPort = findViewById(R.id.in_ssh_port)
        inUser = findViewById(R.id.in_ssh_user)
        spAuth = findViewById(R.id.sp_ssh_auth)
        inSecret = findViewById(R.id.in_ssh_secret)
        tvHostKey = findViewById(R.id.tv_ssh_hostkey)

        spAliases.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val alias = spAliases.selectedItem as? String ?: return
                if (alias == NEW_ENTRY) {
                    clearForm()
                } else {
                    loadIntoForm(alias)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        findViewById<Button>(R.id.btn_ssh_save).setOnClickListener { onSave() }
        findViewById<Button>(R.id.btn_ssh_delete).setOnClickListener { onDelete() }
        refreshAliasList(null)
    }

    private fun refreshAliasList(select: String?) {
        val aliases = mutableListOf(NEW_ENTRY)
        aliases.addAll(SshPrefs.aliases(this))
        spAliases.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, aliases)
        val idx = select?.let { aliases.indexOf(it) } ?: -1
        if (idx >= 0) spAliases.setSelection(idx)
    }

    private fun loadIntoForm(alias: String) {
        val conn = SshPrefs.load(this, alias) ?: return
        inAlias.setText(conn.alias)
        inHost.setText(conn.host)
        inPort.setText(conn.port.toString())
        inUser.setText(conn.user)
        spAuth.setSelection(if (conn.authType == SshPrefs.AUTH_KEY) 1 else 0)
        // 秘密不回显明文，占位提示已配置；用户重填则覆盖
        inSecret.setText("")
        inSecret.hint = getString(R.string.ssh_secret_configured)
        tvHostKey.text = if (conn.hostKeyFingerprint.isBlank()) {
            getString(R.string.ssh_hostkey_none)
        } else {
            getString(R.string.ssh_hostkey_value, conn.hostKeyFingerprint)
        }
    }

    private fun clearForm() {
        inAlias.setText("")
        inHost.setText("")
        inPort.setText("22")
        inUser.setText("root")
        spAuth.setSelection(0)
        inSecret.setText("")
        inSecret.hint = getString(R.string.ssh_secret_hint)
        tvHostKey.text = getString(R.string.ssh_hostkey_none)
    }

    private fun onSave() {
        val alias = inAlias.text.toString().trim()
        val host = inHost.text.toString().trim()
        val user = inUser.text.toString().trim()
        val port = inPort.text.toString().trim().toIntOrNull() ?: 22
        if (!SshPrefs.validAlias(alias)) {
            Toast.makeText(this, R.string.ssh_alias_invalid, Toast.LENGTH_SHORT).show()
            return
        }
        if (host.isBlank() || user.isBlank()) {
            Toast.makeText(this, R.string.ssh_required_missing, Toast.LENGTH_SHORT).show()
            return
        }
        val existing = SshPrefs.load(this, alias)
        val secretInput = inSecret.text.toString()
        val secret = when {
            secretInput.isNotBlank() -> secretInput
            existing != null -> existing.secret
            else -> {
                Toast.makeText(this, R.string.ssh_required_missing, Toast.LENGTH_SHORT).show()
                return
            }
        }
        val authType = authTypes[spAuth.selectedItemPosition]
        val fingerprint = existing?.hostKeyFingerprint.orEmpty()
        SshPrefs.save(
            this,
            SshPrefs.Connection(alias, host, port, user, authType, secret, fingerprint),
        )
        Toast.makeText(this, R.string.ssh_saved, Toast.LENGTH_SHORT).show()
        refreshAliasList(alias)
    }

    private fun onDelete() {
        val alias = inAlias.text.toString().trim()
        if (alias.isBlank()) return
        if (SshPrefs.load(this, alias) == null) {
            Toast.makeText(this, R.string.ssh_alias_missing, Toast.LENGTH_SHORT).show()
            return
        }
        SshPrefs.delete(this, alias)
        Toast.makeText(this, R.string.ssh_deleted, Toast.LENGTH_SHORT).show()
        clearForm()
        refreshAliasList(null)
    }

    companion object {
        private const val NEW_ENTRY = "＋ 新建连接"
    }
}
