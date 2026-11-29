package io.github.aixtin.nyrallite.plugins.system

import android.content.Context
import android.util.Base64
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.IOUtils
import net.schmizz.sshj.connection.channel.direct.DirectConnection
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Security
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import org.bouncycastle.jce.provider.BouncyCastleProvider

/**
 * SSH 执行器：sshj 封装，提供远程命令执行、文件读写与 SFTP 取文件。
 *
 * 主机指纹采用 TOFU 策略：首次连接记录，之后逐次比对，不匹配立即拒绝。
 * 支持 via 跳板链：按别名递归展开，逐跳建 DirectConnection 隧道。
 */
object SshExecutor {

    init {
        // 安卓自带的精简版 BC 不支持 curve25519 密钥交换（Ed25519 主机密钥的服务器会报
        // "no such algorithm: X25519 for provider BC"），换成完整版 BouncyCastle。
        // App 内其余加密走 AndroidKeyStore / KeyProtector，不依赖 "BC" 这个 provider 名。
        runCatching { Security.removeProvider("BC") }
        Security.addProvider(BouncyCastleProvider())
    }

    data class ExecResult(
        val exitStatus: Int?,
        val stdout: String,
        val stderr: String,
    )

    /** 范围读结果：[content] 带行号，[truncatedBytes] 表示文件超出读取上限。 */
    data class FileRead(val content: String, val truncatedBytes: Boolean)

    /** grep 结果：行号从 1 开始。 */
    data class GrepResult(val matches: List<Pair<Long, String>>, val truncatedBytes: Boolean)

    /** 执行远程命令，timeoutSeconds 到点未结束视为超时。 */
    fun exec(
        context: Context,
        conn: SshPrefs.Connection,
        command: String,
        timeoutSeconds: Int,
    ): ExecResult {
        val (client, all) = connect(context, conn)
        try {
            val session = client.startSession()
            val cmd = session.exec(command)
            cmd.join(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            val stdout = IOUtils.readFully(cmd.inputStream).toString()
            val stderr = IOUtils.readFully(cmd.errorStream).toString()
            return ExecResult(exitStatus = cmd.exitStatus, stdout = stdout, stderr = stderr)
        } finally {
            disconnectAll(all)
        }
    }

    /**
     * 范围读远端文本文件：读前 [MAX_READ_BYTES] 字节，返回 [startLine] 起的 [numLines] 行，
     * 每行带绝对行号。文件超出上限时 [FileRead.truncatedBytes] 为 true。
     */
    fun readFile(
        context: Context,
        conn: SshPrefs.Connection,
        remotePath: String,
        startLine: Int,
        numLines: Int,
    ): FileRead {
        val (bytes, total) = readRemoteBytes(context, conn, remotePath, MAX_READ_BYTES)
        val truncated = total > MAX_READ_BYTES
        val lines = String(bytes, Charsets.UTF_8).split("\n")
        val from = (startLine - 1).coerceAtLeast(0)
        if (from >= lines.size) return FileRead("", truncated)
        val width = (from + numLines).toString().length
        val sb = StringBuilder()
        lines.drop(from).take(numLines).forEachIndexed { i, line ->
            sb.append((from + i + 1).toString().padStart(width)).append("| ").append(line).append('\n')
        }
        return FileRead(sb.toString(), truncated)
    }

    /** 正则搜索远端文本文件，返回带行号的匹配行，最多 [maxMatches] 条。 */
    fun grep(
        context: Context,
        conn: SshPrefs.Connection,
        remotePath: String,
        pattern: Regex,
        maxMatches: Int,
    ): GrepResult {
        val (bytes, total) = readRemoteBytes(context, conn, remotePath, MAX_READ_BYTES)
        val truncated = total > MAX_READ_BYTES
        val matches = mutableListOf<Pair<Long, String>>()
        String(bytes, Charsets.UTF_8).split("\n").forEachIndexed { idx, line ->
            if (matches.size >= maxMatches) return@forEachIndexed
            if (pattern.containsMatchIn(line)) matches.add((idx + 1).toLong() to line)
        }
        return GrepResult(matches, truncated)
    }

    /** 整文件写入远端（覆盖原内容）。父目录不存在时由 SFTP 报错。 */
    fun writeFile(context: Context, conn: SshPrefs.Connection, remotePath: String, content: String) {
        val (client, all) = connect(context, conn)
        try {
            val sftp = client.newSFTPClient()
            val tmp = java.io.File.createTempFile("nyral_ssh_w", ".tmp")
            try {
                tmp.writeText(content, Charsets.UTF_8)
                sftp.put(tmp.absolutePath, remotePath)
            } finally {
                tmp.delete()
                sftp.close()
            }
        } finally {
            disconnectAll(all)
        }
    }

    /**
     * SFTP 拉取远端文件字节，用于注册成会话附件。
     * 文件超过 [maxBytes] 直接抛错，不落盘。
     */
    fun fetchBytes(context: Context, conn: SshPrefs.Connection, remotePath: String, maxBytes: Long): ByteArray {
        val (client, all) = connect(context, conn)
        try {
            val sftp = client.newSFTPClient()
            sftp.use {
                val attrs = it.stat(remotePath)
                if (attrs.size > maxBytes) {
                    throw IllegalStateException("文件大小 ${attrs.size} 字节，超过附件上限 $maxBytes 字节")
                }
                val rf = it.open(remotePath, EnumSet.of(OpenMode.READ))
                val out = ByteArrayOutputStream(maxOf(attrs.size, 1).toInt())
                val buf = ByteArray(READ_CHUNK)
                var offset = 0L
                while (out.size() < attrs.size) {
                    val n = rf.read(offset, buf, 0, buf.size)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    offset += n
                }
                return out.toByteArray()
            }
        } finally {
            disconnectAll(all)
        }
    }

    /** 按文件扩展名猜 MIME：图片类给精确值，其余按二进制处理。 */
    fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "application/octet-stream"
    }

    /** 超长输出按头 maxPerPart + 尾 maxPerPart 拼接，中间用省略说明替代。 */
    fun clip(text: String, maxPerPart: Int = CLIP_PART): String {
        if (text.length <= maxPerPart * 2 + 40) return text
        val omitted = text.length - maxPerPart * 2
        return text.take(maxPerPart) + "\n…（中间省略 $omitted 字符）…\n" + text.takeLast(maxPerPart)
    }

    /** OpenSSH 风格指纹：SHA256 + base64url（无填充）。 */
    fun fingerprint(key: PublicKey): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.encoded)
        return "SHA256:" + Base64.encodeToString(digest, Base64.NO_WRAP or Base64.URL_SAFE)
            .trimEnd('=')
    }

    /**
     * 建立到目标的连接链：把 via 递归展开成 [最外层跳板 → … → 目标]，
     * 逐跳 DirectConnection 隧道 + 认证。返回最终客户端与全部客户端（统一断开）。
     */
    private fun connect(
        context: Context,
        conn: SshPrefs.Connection,
    ): Pair<SSHClient, List<SSHClient>> {
        val chain = resolveChain(context, conn)
        val clients = mutableListOf<SSHClient>()
        try {
            var client = newClient(context, chain.first())
            client.connect(chain.first().host, chain.first().port)
            auth(client, chain.first())
            clients.add(client)
            for (hop in chain.drop(1)) {
                val direct: DirectConnection = client.newDirectConnection(hop.host, hop.port)
                val next = newClient(context, hop)
                next.connectVia(direct)
                next.connect(hop.host, hop.port)
                auth(next, hop)
                clients.add(next)
                client = next
            }
            return client to clients
        } catch (e: Exception) {
            disconnectAll(clients)
            throw e
        }
    }

    /** via 字段是跳板别名，递归展开并检测环路；返回从最外层跳板到目标的顺序。 */
    private fun resolveChain(context: Context, target: SshPrefs.Connection): List<SshPrefs.Connection> {
        val hops = mutableListOf<SshPrefs.Connection>()
        val seen = mutableSetOf(target.alias)
        var via = target.via.trim()
        while (via.isNotBlank()) {
            if (!seen.add(via)) throw IllegalStateException("跳板链存在环路：$via")
            val hop = SshPrefs.load(context, via)
                ?: throw IllegalStateException("跳板别名不存在：$via")
            hops.add(hop)
            via = hop.via.trim()
        }
        return hops.reversed() + target
    }

    /** 部分读取远端文件前 maxBytes 字节；返回字节与文件总大小。 */
    private fun readRemoteBytes(
        context: Context,
        conn: SshPrefs.Connection,
        remotePath: String,
        maxBytes: Int,
    ): Pair<ByteArray, Long> {
        val (client, all) = connect(context, conn)
        try {
            val sftp = client.newSFTPClient()
            sftp.use {
                val total = it.stat(remotePath).size
                val rf = it.open(remotePath, EnumSet.of(OpenMode.READ))
                val toRead = minOf(total, maxBytes.toLong()).toInt()
                val out = ByteArrayOutputStream(maxOf(toRead, 1))
                val buf = ByteArray(READ_CHUNK)
                var offset = 0L
                while (out.size() < toRead) {
                    val len = minOf(buf.size.toLong(), (toRead - out.size()).toLong()).toInt()
                    val n = rf.read(offset, buf, 0, len)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    offset += n
                }
                return out.toByteArray() to total
            }
        } finally {
            disconnectAll(all)
        }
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

    private fun disconnectAll(clients: List<SSHClient>) {
        clients.forEach { runCatching { it.disconnect() } }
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

    /** 文本类部分读取上限：读文件和 grep 都只看前 2MB。 */
    const val MAX_READ_BYTES = 2 * 1024 * 1024

    /** 附件拉取上限：10MB。 */
    const val MAX_FETCH_BYTES = 10L * 1024 * 1024

    private const val READ_CHUNK = 32 * 1024
    private const val CLIP_PART = 2048
}
