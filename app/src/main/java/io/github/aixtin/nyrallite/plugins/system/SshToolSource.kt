package io.github.aixtin.nyrallite.plugins.system

import android.content.Context
import io.github.aixtin.nyrallite.contract.ToolResult
import io.github.aixtin.nyrallite.contract.ToolSource
import io.github.aixtin.nyrallite.contract.ToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * SSH 工具来源：ssh_exec 远程执行与 ssh_fetch_file 取文件。
 *
 * 模型只能看到连接别名；主机、端口、凭据等细节全部留在本机加密存储，
 * 不进模型上下文。连接配置在设置页维护，每次调用时重新加载。
 */
class SshToolSource(private val appContext: Context) : ToolSource {

    override val sourceId: String = "builtin:ssh"

    override suspend fun list(): List<ToolSpec> = SPECS

    override suspend fun callOrNull(name: String, argumentsJson: String): ToolResult? {
        if (name != TOOL_EXEC && name != TOOL_FETCH) return null
        return runCatching {
            withContext(Dispatchers.IO) {
                if (name == TOOL_EXEC) callExec(argumentsJson) else callFetch(argumentsJson)
            }
        }.getOrElse { ToolResult("SSH 调用失败: ${it.message}", isError = true) }
    }

    private fun callExec(json: String): ToolResult {
        val params = parseArgs(json)
        val alias = params.optString("alias").orEmpty()
        val command = params.optString("command").orEmpty()
        if (alias.isBlank() || command.isBlank()) {
            return ToolResult("缺少参数 alias 或 command", isError = true)
        }
        val conn = SshPrefs.load(appContext, alias)
            ?: return ToolResult("连接别名不存在：$alias。可用的别名：${SshPrefs.aliases(appContext).joinToString("、").ifEmpty { "（无，请先在设置里添加）" }}", isError = true)
        val timeout = (params.optInt("timeout_seconds", 30)).coerceIn(1, 300)
        val result = SshExecutor.exec(appContext, conn, command, timeout)
        val sb = StringBuilder()
        sb.append("exit=").append(result.exitStatus ?: "无")
        if (result.stdout.isNotBlank()) sb.append("\n--- stdout ---\n").append(result.stdout.take(MAX_OUTPUT))
        if (result.stderr.isNotBlank()) sb.append("\n--- stderr ---\n").append(result.stderr.take(MAX_OUTPUT))
        return ToolResult(sb.toString().trim())
    }

    private fun callFetch(json: String): ToolResult {
        val params = parseArgs(json)
        val alias = params.optString("alias").orEmpty()
        val remotePath = params.optString("remote_path").orEmpty()
        if (alias.isBlank() || remotePath.isBlank()) {
            return ToolResult("缺少参数 alias 或 remote_path", isError = true)
        }
        val conn = SshPrefs.load(appContext, alias)
            ?: return ToolResult("连接别名不存在：$alias。可用的别名：${SshPrefs.aliases(appContext).joinToString("、").ifEmpty { "（无，请先在设置里添加）" }}", isError = true)
        val saved = SshExecutor.fetchFile(appContext, conn, remotePath, params.optString("file_name").ifBlank { null })
        return ToolResult("文件已保存：$saved")
    }

    private fun parseArgs(json: String): JSONObject =
        runCatching { JSONObject(json) }.getOrElse { JSONObject() }

    companion object {
        const val TOOL_EXEC = "ssh_exec"
        const val TOOL_FETCH = "ssh_fetch_file"
        private const val MAX_OUTPUT = 8000

        private const val PARAMS_EXEC = """{
            "type":"object",
            "properties":{
                "alias":{"type":"string","description":"连接别名，在设置页配置的 SSH 连接名称"},
                "command":{"type":"string","description":"要在远端执行的命令"},
                "timeout_seconds":{"type":"integer","description":"可选，超时秒数，默认 30，最大 300"}
            },
            "required":["alias","command"]
        }"""

        private const val PARAMS_FETCH = """{
            "type":"object",
            "properties":{
                "alias":{"type":"string","description":"连接别名"},
                "remote_path":{"type":"string","description":"远端文件的绝对路径"},
                "file_name":{"type":"string","description":"可选，保存到手机的文件名，缺省用远端文件名"}
            },
            "required":["alias","remote_path"]
        }"""

        private val SPECS = listOf(
            ToolSpec(
                name = TOOL_EXEC,
                description = "在用户配置的 SSH 服务器上执行命令并返回输出。alias 必须是设置页里已配置的连接别名，你无法看到也无法提供主机地址和凭据。适合运维、查日志、跑脚本等场景。",
                parametersJson = PARAMS_EXEC,
            ),
            ToolSpec(
                name = TOOL_FETCH,
                description = "从用户配置的 SSH 服务器拉取一个文件到手机下载目录，返回保存路径。适合把远端日志、导出文件等取回本机查看。",
                parametersJson = PARAMS_FETCH,
            ),
        )
    }
}
