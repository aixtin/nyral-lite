package io.github.aixtin.nyrallite

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import io.github.aixtin.nyrallite.contract.AttachmentRef
import java.util.Locale

/**
 * 工具调用卡片：折叠时只显示一行「工具 · 名称 / 状态 · 耗时」，
 * 点击展开参数与结果（超长截断，避免长结果把列表撑爆）。
 * 工具产出的附件（如 ssh_fetch 取回的文件）在卡片内展示：图片出缩略图，其他出文件名条。
 */
class ToolCallHolder(
    itemView: View,
    onToggle: (ToolCallHolder) -> Unit,
    private val openAttachment: (AttachmentRef) -> ByteArray?,
    private val onAttachmentClick: (AttachmentRef) -> Unit,
) : RecyclerView.ViewHolder(itemView) {

    private val title = itemView.findViewById<TextView>(R.id.tool_name)
    private val status = itemView.findViewById<TextView>(R.id.tool_status)
    private val detail = itemView.findViewById<TextView>(R.id.tool_detail)
    private val attachmentsRow = itemView.findViewById<LinearLayout>(R.id.tool_attachments)

    init {
        // 点击落在内层卡片上，根布局只负责外边距
        itemView.findViewById<View>(R.id.tool_card).setOnClickListener { onToggle(this) }
    }

    fun bind(card: ToolCard?) {
        if (card == null) return
        val context = itemView.context
        title.text = context.getString(R.string.tool_card_title, card.name)
        when {
            card.running -> {
                status.text = context.getString(R.string.tool_card_running)
                status.setTextColor(ContextCompat.getColor(context, R.color.bar_action_text_muted))
            }
            card.ok -> {
                status.text = context.getString(R.string.tool_card_ok, durationText(card.durationMs))
                status.setTextColor(ContextCompat.getColor(context, R.color.tool_ok))
            }
            else -> {
                status.text = context.getString(R.string.tool_card_failed, durationText(card.durationMs))
                status.setTextColor(ContextCompat.getColor(context, R.color.tool_fail))
            }
        }
        bindAttachments(card.attachments)
        detail.visibility = if (card.expanded) View.VISIBLE else View.GONE
        if (card.expanded) detail.text = detailText(card)
    }

    private fun bindAttachments(attachments: List<AttachmentRef>) {
        attachmentsRow.removeAllViews()
        attachmentsRow.visibility = if (attachments.isEmpty()) View.GONE else View.VISIBLE
        if (attachments.isEmpty()) return

        val ctx = itemView.context
        val density = ctx.resources.displayMetrics.density
        val size = (THUMB_DP * density).toInt()
        val gap = (GAP_DP * density).toInt()

        attachments.forEachIndexed { idx, ref ->
            if (ref.mime.startsWith("image/")) {
                val image = android.widget.ImageView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(size, size).apply {
                        marginStart = if (idx > 0) gap else 0
                    }
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    setBackgroundResource(R.drawable.bg_thumb)
                    clipToOutline = true
                    tag = ref.key
                    setOnClickListener { onAttachmentClick(ref) }
                }
                attachmentsRow.addView(image)
                AttachmentImages.load(ref, openAttachment, maxPx = size) { bitmap ->
                    // 列表复用后 tag 会变，丢弃过期的解码结果
                    if (image.tag == ref.key) bitmap?.let { image.setImageBitmap(it) }
                }
            } else {
                val chip = TextView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        marginStart = if (idx > 0) gap else 0
                    }
                    text = "${ref.name}（${humanSize(ref.size)}）"
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                    setBackgroundResource(R.drawable.bg_thumb)
                    setPadding(gap * 2, gap, gap * 2, gap)
                }
                attachmentsRow.addView(chip)
            }
        }
    }

    private fun humanSize(bytes: Long): String = when {
        bytes <= 0L -> "未知大小"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    }

    private fun detailText(card: ToolCard): String = buildString {
        val context = itemView.context
        append(context.getString(R.string.tool_card_args, clipped(card.arguments.ifBlank { "—" })))
        if (card.result.isNotBlank()) {
            append("\n\n")
            append(context.getString(R.string.tool_card_result, clipped(card.result)))
        }
    }

    /** 展开即显示全文，只对极端超长输出做兜底截断，避免单条撑爆布局。 */
    private fun clipped(text: String): String =
        if (text.length <= MAX_CHARS) text
        else text.take(MAX_CHARS) + itemView.context.getString(R.string.tool_card_truncated, text.length)

    private fun durationText(ms: Long): String =
        if (ms < 1000) "${ms}ms" else String.format(Locale.US, "%.1fs", ms / 1000.0)

    private companion object {
        /** 单段兜底上限，正常工具返回远小于此值。 */
        const val MAX_CHARS = 20_000
        const val THUMB_DP = 96
        const val GAP_DP = 4
    }
}
