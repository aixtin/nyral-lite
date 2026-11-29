package io.github.aixtin.nyrallite.plugins.system

import android.content.Context
import io.github.aixtin.nyrallite.contract.AttachmentStores
import io.github.aixtin.nyrallite.contract.ToolResult
import io.github.aixtin.nyrallite.contract.ToolSource
import io.github.aixtin.nyrallite.contract.ToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * SSH 工具来源：连接管理 + 远程执行 + 文件读写 + 取文件。
 *
 * 六个工具：ssh_config / ssh_exec / ssh_read_file / ssh_grep / ssh_write_file / ssh_fetch。
 * 连接配置全部由模型通过 ssh_config 落盘（没有设置页）；模型只能看到别名，
 * 主机、凭据等细节留在本机加密存储，查询结果永不回显秘密。
 * ssh_fetch 取回的文件注册成会话附件，在聊天里直接看。
 */
class SshToolSource(
    private val appContext: Context,
    private val attachmentStores: AttachmentStores?,
) : ToolSource {

    override val sourceId: String = "builtin:ssh"

    override suspend fun list(): List<ToolSpec> = SPECS

    override suspend fun callOrNull(name: String, argumentsJson: String): ToolResult? {
        if (name !in TOOLS) return null
        return runCatching {
            withContext(Dispatchers.IO) { dispatch(name, argumentsJson) }
        }.getOrElse { ToolResult("SSH 调用失败: ${it.message}", isError = true) }
    }

    private fun dispatch(name: String, json: String): ToolResult = when (name) {
        TOOL_CONFIG -> callConfig(json)
        TOOL_EXEC -> callExec(json)
        TOOL_READ -> callRead(json)
        TOOL_GREP -> callGrep(json)
        TOOL_WRITE -> callWrite(json)
        TOOL_FETCH -> callFetch(json)
        else -> null
    } ?: ToolResult("未知工具：$name", isError = true)

    // ---------- ssh_config ----------

    private fun callConfig(json: String): ToolResult {
        val params = parseArgs(json)
        return when (val action = params.optString("action").ifBlank { "list" }) {
            "list" -> listConnections()
            "set" -> saveConnection(params)
            "delete" -> deleteConnection(params)
            "test" -> testConnection(params)
            else -> ToolResult("未知 action：$action，支持 list / set / delete / test", isError = true)
        }
    }

    private fun listConnections(): ToolResult {
        val lines = SshPrefs.aliases(appContext).map { alias ->
            val c = SshPrefs.load(appContext, alias)
            when {
                c == null -> "$alias（配置不完整）"
                else -> buildString {
                    append("$alias → ${c.user}@${c.host}:${c.port}（")
                    append(if (c.authType == SshPrefs.AUTH_KEY) "私钥" else "密码")
                    append("）")
                    if (c.via.isNotBlank()) append("，经跳板 ${c.via}")
                }
            }
        }
        return ToolResult(
            if (lines.isEmpty()) "尚无连接配置。用 action=set 添加（需提供 alias、host、user、secret）。"
            else lines.joinToString("\n"),
        )
    }

    private fun saveConnection(params: JSONObject): ToolResult {
        val alias = params.optString("alias").trim()
        if (!SshPrefs.validAlias(alias)) {
            return ToolResult("别名只能用字母、数字、下划线、短横线，最长 32 位", isError = true)
        }
        val host = params.optString("host").trim()
        val user = params.optString("user").trim()
        val secret = params.optString("secret")
        val via = params.optString("via").trim()
        if (host.isBlank() || user.isBlank() || secret.isBlank()) {
            return ToolResult("host、user、secret 不能为空", isError = true)
        }
        if (via.isNotBlank()) {
            if (via == alias) return ToolResult("跳板不能是连接自己", isError = true)
            if (SshPrefs.load(appContext, via) == null) {
                return ToolResult("跳板别名不存在：$via，请先用 action=set 保存跳板连接", isError = true)
            }
        }
        val auth = params.optString("auth", SshPrefs.AUTH_PASSWORD).ifBlank { SshPrefs.AUTH_PASSWORD }
        if (auth != SshPrefs.AUTH_PASSWORD && auth != SshPrefs.AUTH_KEY) {
            return ToolResult("auth 只支持 password 或 key", isError = true)
        }
        // 更新已有连接时保留原主机指纹，TOFU 记录不因改配置而丢
        val existing = SshPrefs.load(appContext, alias)
        val conn = SshPrefs.Connection(
            alias = alias,
            host = host,
            port = params.optInt("port", 22).coerceIn(1, 65535),
            user = user,
            authType = auth,
            secret = secret,
            via = via,
            hostKeyFingerprint = existing?.hostKeyFingerprint.orEmpty(),
        )
        SshPrefs.save(appContext, conn)
        return ToolResult(
            "已保存连接 $alias（$user@$host:${conn.port}，" +
                (if (auth == SshPrefs.AUTH_KEY) "私钥" else "密码") + "认证" +
                (if (via.isNotBlank()) "，经跳板 $via" else "") +
                "）。凭据已加密存本机，不会回显。",
        )
    }

    private fun deleteConnection(params: JSONObject): ToolResult {
        val alias = params.optString("alias").trim()
        if (SshPrefs.load(appContext, alias) == null) {
            return ToolResult("该别名尚未保存：$alias", isError = true)
        }
        // 还有别的连接把它当跳板时先拒绝，避免留下断链
        val dependents = SshPrefs.aliases(appContext)
            .mapNotNull { SshPrefs.load(appContext, it) }
            .filter { it.via.trim() == alias }
            .map { it.alias }
        if (dependents.isNotEmpty()) {
            return ToolResult("连接 $dependents 仍把 $alias 当跳板，请先改掉或删除它们", isError = true)
        }
        SshPrefs.delete(appContext, alias)
        return ToolResult("已删除连接 $alias")
    }

    private fun testConnection(params: JSONObject): ToolResult {
        val alias = params.optString("alias").trim()
        val conn = SshPrefs.load(appContext, alias)
            ?: return ToolResult("连接别名不存在：$alias。${aliasHint()}", isError = true)
        val result = SshExecutor.exec(appContext, conn, "echo ok", TEST_TIMEOUT_SECONDS)
        return ToolResult("连通正常：exit=${result.exitStatus}，输出=${result.stdout.trim()}")
    }

    // ---------- ssh_exec ----------

    private fun callExec(json: String): ToolResult {
        val params = parseArgs(json)
        val alias = params.optString("alias").orEmpty()
        val command = params.optString("command").orEmpty()
        if (alias.isBlank() || command.isBlank()) {
            return ToolResult("缺少参数 alias 或 command", isError = true)
        }
        val conn = loadConn(alias)
        val timeout = params.optInt("timeout_seconds", DEFAULT_TIMEOUT_SECONDS).coerceIn(1, MAX_TIMEOUT_SECONDS)
        val result = SshExecutor.exec(appContext, conn, command, timeout)
        val sb = StringBuilder("exit=")
        sb.append(result.exitStatus ?: "无（超时）")
        if (result.stdout.isNotBlank()) sb.append("\n--- stdout ---\n").append(SshExecutor.clip(result.stdout))
        if (result.stderr.isNotBlank()) sb.append("\n--- stderr ---\n").append(SshExecutor.clip(result.stderr))
        return ToolResult(sb.toString().trim())
    }

    // ---------- ssh_read_file ----------

    private fun callRead(json: String): ToolResult {
        val params = parseArgs(json)
        val alias = params.optString("alias").orEmpty()
        val path = params.optString("path").orEmpty()
        if (alias.isBlank() || path.isBlank()) {
            return ToolResult("缺少参数 alias 或 path", isError = true)
        }
        val conn = loadConn(alias)
        val start = params.optInt("start_line", 1).coerceAtLeast(1)
        val num = params.optInt("lines", DEFAULT_READ_LINES).coerceIn(1, MAX_READ_LINES)
        val read = SshExecutor.readFile(appContext, conn, path, start, num)
        val body = read.content.ifBlank { "（空文件或范围内无内容）" }
        val note = if (read.truncatedBytes) "\n（文件过大，仅读取前 ${SshExecutor.MAX_READ_BYTES / 1024}KB）" else ""
        return ToolResult(body + note)
    }

    // ---------- ssh_grep ----------

    private fun callGrep(json: String): ToolResult {
        val params = parseArgs(json)
        val alias = params.optString("alias").orEmpty()
        val path = params.optString("path").orEmpty()
        val pattern = params.optString("pattern").orEmpty()
        if (alias.isBlank() || path.isBlank() || pattern.isBlank()) {
            return ToolResult("缺少参数 alias、path 或 pattern", isError = true)
        }
        val conn = loadConn(alias)
        val regex = runCatching { Regex(pattern) }.getOrElse {
            return ToolResult("正则表达式无效：${it.message}", isError = true)
        }
        val max = params.optInt("max_matches", MAX_GREP_MATCHES).coerceIn(1, MAX_GREP_MATCHES)
        val result = SshExecutor.grep(appContext, conn, path, regex, max)
        if (result.matches.isEmpty()) return ToolResult("无匹配")
        val note = if (result.truncatedBytes) "\n（文件过大，仅搜索前 ${SshExecutor.MAX_READ_BYTES / 1024}KB）" else ""
        return ToolResult(
            result.matches.joinToString("\n") { (no, line) -> "$no: $line" } + note,
        )
    }

    // ---------- ssh_write_file ----------

    private fun callWrite(json: String): ToolResult {
        val params = parseArgs(json)
        val alias = params.optString("alias").orEmpty()
        val path = params.optString("path").orEmpty()
        if (alias.isBlank() || path.isBlank()) {
            return ToolResult("缺少参数 alias 或 path", isError = true)
        }
        val conn = loadConn(alias)
        val content = params.optString("content")
        SshExecutor.writeFile(appContext, conn, path, content)
        return ToolResult("已写入 $path（${content.length} 字符，整文件覆盖）。")
    }

    // ---------- ssh_fetch ----------

    private fun callFetch(json: String): ToolResult {
        val params = parseArgs(json)
        val alias = params.optString("alias").orEmpty()
        val remotePath = params.optString("remote_path").orEmpty()
        if (alias.isBlank() || remotePath.isBlank()) {
            return ToolResult("缺少参数 alias 或 remote_path", isError = true)
        }
        val store = attachmentStores
            ?: return ToolResult("附件存储不可用，无法取回文件", isError = true)
        val conn = loadConn(alias)
        val bytes = SshExecutor.fetchBytes(appContext, conn, remotePath, SshExecutor.MAX_FETCH_BYTES)
        val name = params.optString("file_name").ifBlank { null }
            ?: remotePath.substringAfterLast('/').ifBlank { null }
            ?: "remote_file"
        val mime = SshExecutor.mimeOf(name)
        val ref = store.put(bytes, mime, name)
        val sizeText = if (bytes.size < 1024) "${bytes.size}B" else "%.1fKB".format(bytes.size / 1024f)
        return ToolResult(
            content = "已取回 $remotePath（$sizeText），已作为会话附件在聊天里展示" +
                (if (mime.startsWith("image/")) "，可点开看大图。" else "。该类型不支持预览，仅保存引用。"),
            attachments = listOf(ref),
        )
    }

    // ---------- 公共 ----------

    private fun loadConn(alias: String): SshPrefs.Connection =
        SshPrefs.load(appContext, alias) ?: throw IllegalArgumentException(
            "连接别名不存在：$alias。${aliasHint()}",
        )

    private fun aliasHint(): String =
        "可用别名：" + SshPrefs.aliases(appContext).joinToString("、")
            .ifEmpty { "（无，请先用 ssh_config 的 action=set 添加）" }

    private fun parseArgs(json: String): JSONObject =
        runCatching { JSONObject(json) }.getOrElse { JSONObject() }

    companion object {
        const val TOOL_CONFIG = "ssh_config"
        const val TOOL_EXEC = "ssh_exec"
        const val TOOL_READ = "ssh_read_file"
        const val TOOL_GREP = "ssh_grep"
        const val TOOL_WRITE = "ssh_write_file"
        const val TOOL_FETCH = "ssh_fetch"

        private val TOOLS = setOf(TOOL_CONFIG, TOOL_EXEC, TOOL_READ, TOOL_GREP, TOOL_WRITE, TOOL_FETCH)

        private const val DEFAULT_TIMEOUT_SECONDS = 15
        private const val MAX_TIMEOUT_SECONDS = 60
        private const val TEST_TIMEOUT_SECONDS = 10
        private const val DEFAULT_READ_LINES = 100
        private const val MAX_READ_LINES = 500
        private const val MAX_GREP_MATCHES = 50

        private const val PARAMS_CONFIG = """{
            "type":"object",
            "properties":{
                "action":{"type":"string","enum":["list","set","delete","test"],"description":"list=列出连接；set=新增或更新；delete=删除；test=连通测试"},
                "alias":{"type":"string","description":"连接别名，字母数字下划线短横线，最长 32 位"},
                "host":{"type":"string","description":"action=set 时必填：主机地址"},
                "port":{"type":"integer","description":"可选，默认 22"},
                "user":{"type":"string","description":"action=set 时必填：用户名"},
                "auth":{"type":"string","enum":["password","key"],"description":"可选，认证方式，默认 password"},
                "secret":{"type":"string","description":"action=set 时必填：密码或 OpenSSH 私钥（保存后加密，不再回显）"},
                "via":{"type":"string","description":"可选，跳板连接的别名，支持多层递归"}
            },
            "required":["action"]
        }"""

        private const val PARAMS_EXEC = """{
            "type":"object",
            "properties":{
                "alias":{"type":"string","description":"连接别名"},
                "command":{"type":"string","description":"要在远端执行的命令"},
                "timeout_seconds":{"type":"integer","description":"可选，超时秒数，默认 15，最大 60"}
            },
            "required":["alias","command"]
        }"""

        private const val PARAMS_READ = """{
            "type":"object",
            "properties":{
                "alias":{"type":"string","description":"连接别名"},
                "path":{"type":"string","description":"远端文件的绝对路径"},
                "start_line":{"type":"integer","description":"可选，起始行，默认 1"},
                "lines":{"type":"integer","description":"可选，读取行数，默认 100，最大 500"}
            },
            "required":["alias","path"]
        }"""

        private const val PARAMS_GREP = """{
            "type":"object",
            "properties":{
                "alias":{"type":"string","description":"连接别名"},
                "path":{"type":"string","description":"远端文件的绝对路径"},
                "pattern":{"type":"string","description":"正则表达式"},
                "max_matches":{"type":"integer","description":"可选，最多返回条数，默认 50"}
            },
            "required":["alias","path","pattern"]
        }"""

        private const val PARAMS_WRITE = """{
            "type":"object",
            "properties":{
                "alias":{"type":"string","description":"连接别名"},
                "path":{"type":"string","description":"远端文件的绝对路径"},
                "content":{"type":"string","description":"完整文件内容（整文件覆盖）"}
            },
            "required":["alias","path","content"]
        }"""

        private const val PARAMS_FETCH = """{
            "type":"object",
            "properties":{
                "alias":{"type":"string","description":"连接别名"},
                "remote_path":{"type":"string","description":"远端文件的绝对路径"},
                "file_name":{"type":"string","description":"可选，展示用文件名，缺省用远端文件名"}
            },
            "required":["alias","remote_path"]
        }"""

        private val SPECS = listOf(
            ToolSpec(
                name = TOOL_CONFIG,
                description = "管理 SSH 连接配置（本 App 没有连接设置页，全部通过本工具维护）。" +
                    "action=list 列出已有连接；action=set 新增或更新（需 alias/host/user/secret，可选 port/auth/via 跳板）；" +
                    "action=delete 删除；action=test 连通测试。凭据保存后加密存本机，任何查询都不会回显。",
                parametersJson = PARAMS_CONFIG,
            ),
            ToolSpec(
                name = TOOL_EXEC,
                description = "在用户配置的 SSH 服务器上执行命令并返回输出（超长按头尾截断）。" +
                    "适合运维、查日志、跑脚本等场景。",
                parametersJson = PARAMS_EXEC,
            ),
            ToolSpec(
                name = TOOL_READ,
                description = "按行范围读取远端文本文件，返回带行号的内容。适合看日志和配置文件。",
                parametersJson = PARAMS_READ,
            ),
            ToolSpec(
                name = TOOL_GREP,
                description = "在远端文本文件里按正则搜索，返回带行号的匹配行（最多 50 条）。",
                parametersJson = PARAMS_GREP,
            ),
            ToolSpec(
                name = TOOL_WRITE,
                description = "把完整内容写入远端文件（整文件覆盖，不是追加）。",
                parametersJson = PARAMS_WRITE,
            ),
            ToolSpec(
                name = TOOL_FETCH,
                description = "从远端服务器拉取一个文件（上限 10MB），注册成会话附件在聊天里展示。" +
                    "适合把远端日志、导出文件、截图等取回本机查看。",
                parametersJson = PARAMS_FETCH,
            ),
        )
    }
}
