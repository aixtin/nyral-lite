package io.github.aixtin.nyrallite

import android.app.Application
import io.github.aixtin.nyrallite.contract.AttachmentStores
import io.github.aixtin.nyrallite.contract.MultiToolRegistry
import io.github.aixtin.nyrallite.contract.SessionStore
import io.github.aixtin.nyrallite.contract.ToolRegistry
import io.github.aixtin.nyrallite.contract.ToolSource
import io.github.aixtin.nyrallite.kernel.Kernel
import io.github.aixtin.nyrallite.kernel.getAll
import io.github.aixtin.nyrallite.kernel.getOrNull
import io.github.aixtin.nyrallite.kernel.provide
import io.github.aixtin.nyrallite.plugins.attachmentstore.PrivateAttachmentStore
import io.github.aixtin.nyrallite.plugins.markdown.MarkdownPlugin
import io.github.aixtin.nyrallite.plugins.memorystore.MemoryPlugin
import io.github.aixtin.nyrallite.plugins.modelopenai.OpenAiPlugin
import io.github.aixtin.nyrallite.plugins.personastore.PersonaPlugin
import io.github.aixtin.nyrallite.plugins.storageprefs.PrefsPlugin
import io.github.aixtin.nyrallite.plugins.storageprefs.SharedPrefsConfigBackend
import io.github.aixtin.nyrallite.plugins.system.SystemToolsPlugin
import io.github.aixtin.nyrallite.plugins.voicestt.VoiceSttPlugin

/**
 * 组合根：全 App 唯一装配 kernel + 内置插件的地方。
 * 主体与插件之间不互相 import 具体实现，只认 kernel / contract。
 */
class App : Application() {

    lateinit var kernel: Kernel
        private set

    /** 附件主存储：私有目录 + 内容寻址，公共目录只做显式导出。 */
    val attachmentStore: PrivateAttachmentStore by lazy {
        PrivateAttachmentStore(java.io.File(filesDir, "attachments"))
    }

    override fun onCreate() {
        super.onCreate()
        val plugins = listOf(
            PrefsPlugin(),
            OpenAiPlugin(),
            MarkdownPlugin(),
            SystemToolsPlugin(),
            MemoryPlugin(),
            PersonaPlugin(),
            VoiceSttPlugin(),
        )
        kernel = Kernel(this, SharedPrefsConfigBackend(this)).apply {
            // 附件字节读写：必须早于插件安装，model-openai 安装时就要解析它
            services.provide(AttachmentStores::class, AttachmentStores(attachmentStore))
            // 标准插件按序接入：storage-prefs → model-openai → render-markdown → system-tools
            install(plugins)
            // 聚合所有 ToolSource（系统原生工具 + 历史/记忆等内置工具）
            services.provide(
                ToolRegistry::class,
                MultiToolRegistry { services.getAll<ToolSource>() },
            )
            start()
        }
        pruneAttachments()
    }

    /**
     * 附件 GC：异步扫一遍所有会话，删掉无人引用的图片。
     * 删会话不直接删文件，靠这里兜底；扫描失败时宁可不动。
     */
    private fun pruneAttachments() {
        val sessions = kernel.services.getOrNull<SessionStore>() ?: return
        Thread { pruneNow(sessions) }.apply { isDaemon = true }.start()
    }

    private fun pruneNow(sessions: SessionStore) {
        val live = runCatching {
            sessions.list()
                .mapNotNull { sessions.load(it.id) }
                .flatMap { session -> session.messages }
                .flatMap { msg -> msg.attachments }
                .filter { it.store == PrivateAttachmentStore.STORE_ID }
                .map { it.key }
                .toSet()
        }.getOrNull() ?: return
        attachmentStore.prune(live)
    }
}
