package com.trace.ai

import com.intellij.openapi.components.service
import com.trace.models.CommitRow
import com.trace.models.TimelineEvent
import com.trace.services.DatabaseService
import com.trace.settings.TraceSecrets
import com.trace.settings.TraceSettings

/**
 * Top-level entry point for AI-generated reports.
 *
 * Routes to [OllamaClient] or [OpenAiCompatibleClient] based on
 * [TraceSettings.aiProvider]. Owns the prompt-building logic so both
 * providers see the same request shape.
 */
object AiClient {

    /** Generates daily summary for the given local date (yyyy-MM-dd). */
    fun generateDailySummary(date: String): String {
        val db = service<DatabaseService>()
        val events  = db.queryEvents(date)
        val commits = db.queryCommits(date)

        if (events.isEmpty() && commits.isEmpty()) return "$date 暂无开发记录。"

        val prompt = buildPrompt(date, events, commits)
        val s = TraceSettings.get()
        return when (s.aiProvider.lowercase()) {
            "openai"   -> OpenAiCompatibleClient.complete(s.openaiBaseUrl,   TraceSecrets.get("openai"),   s.openaiModel,   prompt)
            "deepseek" -> OpenAiCompatibleClient.complete(s.deepseekBaseUrl, TraceSecrets.get("deepseek"), s.deepseekModel, prompt)
            "claude"   -> ClaudeClient.complete(s.claudeBaseUrl, TraceSecrets.get("claude"), s.claudeModel, prompt)
            else       -> OllamaClient.complete(prompt)
        }
    }

    private fun buildPrompt(
        date: String,
        events: List<TimelineEvent>,
        commits: List<CommitRow>,
    ): String {
        val parts = mutableListOf<String>()

        val fileEdits = events.filter { it.type == "file_edit" }
        if (fileEdits.isNotEmpty()) {
            val files = fileEdits.mapNotNull { it.metadata["file"]?.toString() }
                .map { it.substringAfterLast('/').substringAfterLast('\\') }
                .toSortedSet()
            val totalAdded = fileEdits.sumOf {
                (it.metadata["chars_added"] as? Number)?.toLong() ?: 0L
            }
            parts += "文件编辑: ${fileEdits.size} 次操作, 涉及 ${files.size} 个文件, 新增约 $totalAdded 字符\n文件: ${files.take(10).joinToString(", ")}"
        }

        val debugStarts = events.filter { it.type == "debug_start" }
        if (debugStarts.isNotEmpty()) {
            val configs = debugStarts.mapNotNull { it.metadata["config"]?.toString() }.toSortedSet()
            parts += "Debug 会话: ${debugStarts.size} 次, 配置: ${configs.joinToString(", ")}"
        }

        val runs = events.filter { it.type == "run_start" }
        if (runs.isNotEmpty()) parts += "应用运行: ${runs.size} 次"

        val patches = events.filter { it.type == "patch_applied" }
        if (patches.isNotEmpty()) {
            val totalFiles = patches.sumOf { (it.metadata["total"] as? Number)?.toInt() ?: 0 }
            parts += "应用 patch: ${patches.size} 次, 影响 $totalFiles 个文件"
        }

        val errors = events.filter { it.type == "error" }
        if (errors.isNotEmpty()) {
            val names = errors.mapNotNull { it.metadata["exception"]?.toString() }
                .map { it.substringAfterLast('.') }.toSortedSet()
            parts += "异常: ${errors.size} 次, 类型: ${names.joinToString(", ")}"
        }

        if (commits.isNotEmpty()) {
            val list = commits.joinToString("; ") {
                "「${it.message}」(+${it.insertions} -${it.deletions})"
            }
            parts += "Git commits: $list"
        }

        return """
            你是一个程序员工作助手。根据以下 $date 的开发数据，用中文写一份简洁的工作日报。

            ## 数据
            ${parts.joinToString("\n")}

            ## 要求
            - 分 3~5 个要点，每点一行，以「-」开头
            - 重点说清楚：做了什么、遇到什么问题、怎么解决的
            - 不要编造没有的内容
            - 总字数不超过 250 字
            - 如有异常，单独提及

            日报：
        """.trimIndent()
    }
}
