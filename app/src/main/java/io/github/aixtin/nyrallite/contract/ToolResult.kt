package io.github.aixtin.nyrallite.contract

/** 工具执行结果：[content] 回填给模型，[isError] 供界面标记失败，[attachments] 随工具卡片在聊天里展示。 */
data class ToolResult(
    val content: String,
    val isError: Boolean = false,
    /** 工具产出的文件（如 ssh_fetch 取回的远端文件）；只存引用，不回填给模型。 */
    val attachments: List<AttachmentRef> = emptyList(),
)
