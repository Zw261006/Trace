package com.trace.ui

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date
import javax.swing.*

/** Shared UI helpers and color tokens. */
object UiKit {

    val EVENT_COLORS: Map<String, Color> = mapOf(
        "file_edit"   to JBColor(Color(0x2563EB), Color(0x60A5FA)),
        "run_start"   to JBColor(Color(0x059669), Color(0x34D399)),
        "run_stop"    to JBColor.GRAY,
        "debug_start" to JBColor(Color(0xCA8A04), Color(0xFACC15)),
        "debug_stop"  to JBColor.GRAY,
        "commit"        to JBColor(Color(0x9333EA), Color(0xC084FC)),
        "error"         to JBColor(Color(0xDC2626), Color(0xF87171)),
        "console"       to JBColor.GRAY,
        "patch_applied" to JBColor(Color(0xDB2777), Color(0xF472B6)),
    )

    val EVENT_ICONS: Map<String, String> = mapOf(
        "file_edit"     to "✎",
        "run_start"     to "▶",
        "run_stop"      to "■",
        "debug_start"   to "⬡",
        "debug_stop"    to "⬡",
        "commit"        to "⎇",
        "error"         to "✕",
        "console"       to "$",
        "patch_applied" to "⌘",
    )

    fun colorOf(type: String): Color = EVENT_COLORS[type] ?: JBColor.GRAY
    fun iconOf(type: String): String = EVENT_ICONS[type] ?: "·"

    fun describeEvent(type: String, metadata: Map<String, Any?>): String = when (type) {
        "file_edit"   -> "编辑 ${shortName(metadata["file"]?.toString())}"
        "run_start"   -> "运行 ${metadata["config"]}"
        "run_stop"    -> "停止 ${metadata["config"]} ${formatDuration(metadata["duration_ms"])}"
        "debug_start" -> "Debug ${metadata["config"]}"
        "debug_stop"  -> "Debug 结束 ${metadata["config"]} ${formatDuration(metadata["duration_ms"])}"
        "commit"      -> "commit  ${metadata["message"]}"
        "error"       -> {
            val exc = metadata["exception"]?.toString()?.substringAfterLast('.') ?: "?"
            "$exc: ${metadata["message"] ?: ""}"
        }
        "console"     -> metadata["line"]?.toString() ?: ""
        "patch_applied" -> {
            val total = (metadata["total"] as? Number)?.toInt() ?: 0
            val m = (metadata["files_modified"] as? List<*>)?.size ?: 0
            val a = (metadata["files_added"]    as? List<*>)?.size ?: 0
            val d = (metadata["files_deleted"]  as? List<*>)?.size ?: 0
            val parts = mutableListOf<String>()
            if (m > 0) parts += "改 $m"
            if (a > 0) parts += "增 $a"
            if (d > 0) parts += "删 $d"
            "应用 Patch  ($total 个文件: ${parts.joinToString(" / ")})"
        }
        else          -> type
    }

    private fun shortName(path: String?): String =
        path?.substringAfterLast('/')?.substringAfterLast('\\') ?: "?"

    private fun formatDuration(v: Any?): String {
        val ms = (v as? Number)?.toLong() ?: return ""
        return if (ms < 1000) "(${ms}ms)" else "(${"%.1f".format(ms / 1000.0)}s)"
    }

    fun timeOnly(ts: Long): String = SimpleDateFormat("HH:mm").format(Date(ts))
    fun dateTime(ts: Long): String = SimpleDateFormat("MM-dd HH:mm").format(Date(ts))
    fun todayIso(): String = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

    fun smallLabel(text: String, color: Color = JBColor.GRAY): JLabel =
        JLabel(text).apply {
            foreground = color
            font = JBFont.small()
        }

    fun mutedFg(): Color = JBColor.GRAY

    fun thinBorder() = JBUI.Borders.empty(8, 12)

    fun fixedHeight(c: Component, h: Int) {
        c.maximumSize = Dimension(Int.MAX_VALUE, h)
    }
}
