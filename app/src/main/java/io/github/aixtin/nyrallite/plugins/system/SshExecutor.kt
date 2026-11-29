package io.github.aixtin.nyrallite.plugins.system

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import android.util.Base64
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.IOUtils
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import java.io.File
import java.security.MessageDigest
import java.security.PublicKey
import java.util.concurrent.TimeUnit

/**
 * SSH 执行器：sshj 封装，提供远程命令执行与 SFTP 取文件。
 *
 * 主机指纹采用 TOFU 策略：首次连接记录，之后逐次比对，不匹配立即拒绝。
 */
object SshExecutor {

    data class ExecResult(
        val exitStatus: Int?,
        val stdout: String,
        val stderr: String,
    )

    /** 执行远程命令，timeoutSeconds 到点未结束视为超时。 */
    fun exec(context: Context, conn: SshPrefs.Connection, command: String, timeoutSeconds: Int): ExecResult {
        val client = newClient(context, conn)
        try {
            client.connect(conn.host, conn.port)
            auth(client, conn)
            val session = client.startSession()
            val cmd = session.exec(command)
            cmd.join(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            val stdout = IOUtils.readFully(cmd.inputStream).toString()
            val stderr = IOUtils.readFully(cmd.errorStream).toString()
            return ExecResult(exitStatus = cmd.exitStatus, stdout = stdout, stderr = stderr)
        } finally {
            client.disconnect()
        }
    }

    /**
     * SFTP 拉取远端文件到手机「下载」目录，返回展示用路径。
     * fileName 缺省时取远端文件名。
     */
    fun fetchFile(context: Context, conn: SshPrefs.Connection, remotePath: String, fileName: String?): String {
        val client = newClient(context, conn)
        try {
            client.connect(conn.host, conn.port)
            auth(client, conn)
            val sftp = client.newSFTPClient()
            val tmp = File.createTempFile("nyral_ssh_", ".tmp")
            try {
                sftp.get(remotePath, tmp.absolutePath)
                val name = (fileName ?: remotePath.substringAfterLast('/'))
                    .ifBlank { "remote_file" }
                return saveToDownloads(context, tmp, name)
            } finally {
                tmp.delete()
                sftp.close()
            }
        } finally {
            client.disconnect()
        }
    }

    /** OpenSSH 风格指纹：SHA256 + base64url（无填充）。 */
    fun fingerprint(key: PublicKey): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.encoded)
        return "SHA256:" + Base64.encodeToString(digest, Base64.NO_WRAP or Base64.URL_SAFE)
            .trimEnd('=')
    }

    private fun newClient(context: Context, conn: SshPrefs.Connection): SSHClient {
        val client = SSHClient()
        client.addHostKeyVerifier(TofuVerifier(conn.hostKeyFingerprint) { fp ->
            SshPrefs.saveHostKey(context, conn.alias, fp)
        })
        return client
    }

    private fun auth(client: SSHClient, conn: SshPrefs.Connection) {
        when (conn.authType) {
            SshPrefs.AUTH_KEY ->
                client.authPublickey(conn.user, client.loadKeys(conn.secret, null as String?))
            else -> client.authPassword(conn.user, conn.secret)
        }
    }

    private fun saveToDownloads(context: Context, tmp: File, name: String): String {
        val safeName = name.replace(Regex("[/\\\\]"), "_")
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("无法写入下载目录")
        resolver.openOutputStream(uri)?.use { out ->
            tmp.inputStream().use { it.copyTo(out) }
        } ?: throw IllegalStateException("下载目录写入失败")
        return "下载/$safeName"
    }

    /** TOFU 主机校验：无记录时记录并放行，有记录时严格比对。 */
    private class TofuVerifier(
        private val stored: String,
        private val onFirst: (String) -> Unit,
    ) : HostKeyVerifier {
        override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
            val fp = fingerprint(key)
            if (stored.isBlank()) {
                onFirst(fp)
                return true
            }
            return fp == stored
        }

        override fun findExistingAlgorithms(hostname: String, port: Int): List<String> =
            emptyList()
    }
}
