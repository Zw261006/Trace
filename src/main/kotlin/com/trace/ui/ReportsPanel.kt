package com.trace.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.trace.ai.AiClient
import com.trace.models.CommitRow
import com.trace.models.WeekStats
import com.trace.services.DatabaseService
import com.trace.settings.TraceSettings
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.HierarchyEvent
import java.time.LocalDate
import javax.swing.*

class ReportsPanel : JBPanel<ReportsPanel>(BorderLayout()) {

    private val db = service<DatabaseService>()

    private enum class Mode { DAY, WEEK }
    private var mode: Mode = Mode.DAY
    private var currentDate: LocalDate = LocalDate.now()

    private val dateLabel = JBLabel(currentDate.toString()).apply { font = JBFont.label().asBold() }
    private val modeBox   = JComboBox(arrayOf("Day", "Week")).apply { preferredSize = Dimension(80, 28) }
    private val aiBtn      = JButton("✨ AI 生成").apply { isFocusPainted = false; toolTipText = "调用 AI 模型" }
    private val templateBtn = JButton("📋 模板生成").apply { isFocusPainted = false; toolTipText = "不依赖 AI，纯模板汇总" }
    private val statusLabel = JBLabel("").apply { foreground = UiKit.mutedFg(); font = JBFont.small() }

    private val summaryArea = JTextArea().apply {
        isEditable = true
        lineWrap = true
        wrapStyleWord = true
        font = JBFont.label().deriveFont(13f)
        background = JBColor.background()
        border = JBUI.Borders.empty(12)
    }

    private val refreshTimer = Timer(
        TraceSettings.get().uiRefreshIntervalMs.coerceAtLeast(1_000)
    ) { if (isShowing) reload() }.apply { isRepeats = true }

    init {
        background = JBColor.background()
        add(buildHeader(), BorderLayout.NORTH)
        add(JBScrollPane(summaryArea).apply {
            border = BorderFactory.createLineBorder(JBColor(Color(0xE5E7EB), Color(0x27272A)))
        }, BorderLayout.CENTER)

        aiBtn.addActionListener { generateWithAi() }
        templateBtn.addActionListener { generateTemplate() }
        modeBox.addActionListener {
            mode = if (modeBox.selectedIndex == 0) Mode.DAY else Mode.WEEK
            reload()
        }

        reload()

        addHierarchyListener { e ->
            if (e.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) {
                if (isShowing) refreshTimer.start() else refreshTimer.stop()
            }
        }
    }

    private fun buildHeader(): JComponent {
        val prev = JButton("←").apply {
            isFocusPainted = false
            addActionListener {
                currentDate = if (mode == Mode.DAY) currentDate.minusDays(1) else currentDate.minusWeeks(1)
                dateLabel.text = currentDate.toString()
                reload()
            }
        }
        val next = JButton("→").apply {
            isFocusPainted = false
            addActionListener {
                val candidate = if (mode == Mode.DAY) currentDate.plusDays(1) else currentDate.plusWeeks(1)
                if (!candidate.isAfter(LocalDate.now())) {
                    currentDate = candidate
                    dateLabel.text = candidate.toString()
                    reload()
                }
            }
        }
        val exportBtn = JButton("⬇ Excel").apply {
            isFocusPainted = false
            addActionListener {
                val date = currentDate.toString()
                ExportAction.saveAndExport(this@ReportsPanel, "trace-report-$date.xlsx") { f ->
                    ExportAction.export().exportDay(f, date)
                }
            }
        }

        val left = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
            isOpaque = false
            add(modeBox); add(prev); add(dateLabel); add(next)
        }
        val right = JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0)).apply {
            isOpaque = false
            add(statusLabel); add(templateBtn); add(aiBtn); add(exportBtn)
        }
        return JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(8, 12)
            add(left, BorderLayout.WEST)
            add(right, BorderLayout.EAST)
        }
    }

    private fun reload() {
        statusLabel.text = ""
        when (mode) {
            Mode.DAY -> loadDay()
            Mode.WEEK -> loadWeek()
        }
    }

    private fun loadDay() {
        val date = currentDate.toString()
        summaryArea.text = "加载中..."
        ApplicationManager.getApplication().executeOnPooledThread {
            val summary = try { db.queryDailySummary(date) } catch (_: Exception) { null }
            ApplicationManager.getApplication().invokeLater {
                summaryArea.text = summary?.summary
                    ?: "(还未生成日报，点击「✨ AI 生成」或「📋 模板生成」)"
                summaryArea.caretPosition = 0
                statusLabel.text = summary?.let {
                    "上次生成 ${UiKit.dateTime(it.generatedAt)}"
                } ?: ""
            }
        }
    }

    private fun loadWeek() {
        // Use Monday of the current week as the start date
        val startDate = currentDate.with(java.time.DayOfWeek.MONDAY)
        summaryArea.text = "加载中..."
        ApplicationManager.getApplication().executeOnPooledThread {
            val stats = try { db.queryWeekStats(startDate.toString()) } catch (_: Exception) { null }
            ApplicationManager.getApplication().invokeLater {
                summaryArea.text = stats?.let { renderWeekTemplate(it) }
                    ?: "(本周暂无数据)"
                summaryArea.caretPosition = 0
                statusLabel.text = "周报 · ${startDate} ~ ${startDate.plusDays(6)}"
            }
        }
    }

    private fun generateWithAi() {
        val date = currentDate.toString()
        aiBtn.isEnabled = false
        val providerLabel = when (com.trace.settings.TraceSettings.get().aiProvider.lowercase()) {
            "openai"   -> "OpenAI"
            "deepseek" -> "DeepSeek"
            "claude"   -> "Claude"
            else       -> "Ollama"
        }
        statusLabel.text = "调用 $providerLabel 中..."
        ApplicationManager.getApplication().executeOnPooledThread {
            val text = try { AiClient.generateDailySummary(date) }
                       catch (e: Exception) { "生成失败: ${e.message}" }
            val ok = !text.startsWith("无法连接") && !text.startsWith("Ollama 返回")
                  && !text.startsWith("调用 Ollama") && !text.startsWith("生成失败")
                  && !text.startsWith("AI 返回") && !text.startsWith("调用 AI")
                  && !text.startsWith("未配置") && !text.startsWith("请求超时")
            if (ok && mode == Mode.DAY) db.upsertDailySummary(date, text)
            ApplicationManager.getApplication().invokeLater {
                summaryArea.text = text
                summaryArea.caretPosition = 0
                statusLabel.text = if (ok) "${UiKit.dateTime(System.currentTimeMillis())} 生成"
                                   else "AI 不可用（已显示错误信息）"
                aiBtn.isEnabled = true
            }
        }
    }

    private fun generateTemplate() {
        when (mode) {
            Mode.DAY -> generateDayTemplate()
            Mode.WEEK -> loadWeek()  // week is template by default
        }
    }

    private fun generateDayTemplate() {
        val date = currentDate.toString()
        templateBtn.isEnabled = false
        ApplicationManager.getApplication().executeOnPooledThread {
            val events  = try { db.queryEvents(date)  } catch (_: Exception) { emptyList() }
            val commits = try { db.queryCommits(date) } catch (_: Exception) { emptyList() }
            val stats   = try { db.queryStats(date)   } catch (_: Exception) { null }
            val text = renderDayTemplate(date, events, commits, stats)
            db.upsertDailySummary(date, text)
            ApplicationManager.getApplication().invokeLater {
                summaryArea.text = text
                summaryArea.caretPosition = 0
                statusLabel.text = "模板生成 · ${UiKit.dateTime(System.currentTimeMillis())}"
                templateBtn.isEnabled = true
            }
        }
    }

    private fun renderDayTemplate(
        date: String,
        events: List<com.trace.models.TimelineEvent>,
        commits: List<CommitRow>,
        stats: com.trace.models.DailyStats?
    ): String {
        val sb = StringBuilder()
        sb.appendLine("📅 $date 工作日报").appendLine()

        if (stats != null) {
            sb.appendLine("## 概览")
            sb.appendLine("- 文件编辑: ${stats.fileEdits} 次 (${stats.uniqueFiles} 个文件)")
            sb.appendLine("- Debug 会话: ${stats.debugSessions} 次  (累计 ${formatMs(stats.totalDebugMs)})")
            sb.appendLine("- Commits: ${stats.commits} 次")
            sb.appendLine("- 异常: ${stats.errors} 次")
            sb.appendLine()
        }

        if (commits.isNotEmpty()) {
            sb.appendLine("## 提交")
            commits.forEach {
                sb.appendLine("- ${it.message.trim()}  (+${it.insertions} -${it.deletions})")
            }
            sb.appendLine()
        }

        val errs = events.filter { it.type == "error" }
        if (errs.isNotEmpty()) {
            sb.appendLine("## 遇到的异常")
            errs.groupBy { it.metadata["exception"]?.toString() ?: "?" }.forEach { (name, list) ->
                sb.appendLine("- ${name.substringAfterLast('.')} × ${list.size}")
            }
            sb.appendLine()
        }

        val edits = events.filter { it.type == "file_edit" }
        if (edits.isNotEmpty()) {
            val topFiles = edits.groupingBy {
                it.metadata["file"]?.toString()?.substringAfterLast('/')?.substringAfterLast('\\') ?: "?"
            }.eachCount().toList().sortedByDescending { it.second }.take(8)
            sb.appendLine("## 主要编辑文件")
            topFiles.forEach { (file, n) -> sb.appendLine("- $file  ($n 次)") }
            sb.appendLine()
        }

        if (sb.lines().filter { it.isNotBlank() }.count() <= 1) {
            sb.appendLine("当天暂无开发活动。")
        }
        return sb.toString().trimEnd()
    }

    private fun renderWeekTemplate(s: WeekStats): String {
        val sb = StringBuilder()
        sb.appendLine("📅 周报 · ${s.startDate} ~ ${s.endDate}").appendLine()

        sb.appendLine("## 周内活动概览")
        sb.appendLine("- 文件编辑: ${s.fileEdits} 次  (${s.uniqueFiles} 个唯一文件)")
        sb.appendLine("- Debug 会话: ${s.debugSessions} 次  (累计 ${formatMs(s.totalDebugMs)})")
        sb.appendLine("- Commits: ${s.commits} 次")
        sb.appendLine("- 异常: ${s.errors} 次")
        sb.appendLine()

        // Daily activity bar
        sb.appendLine("## 每日活动")
        val days = (0..6).map { LocalDate.parse(s.startDate).plusDays(it.toLong()).toString() }
        val maxCount = (s.byDay.values.maxOrNull() ?: 1).coerceAtLeast(1)
        days.forEach { d ->
            val n = s.byDay[d] ?: 0
            val barLen = (n * 30.0 / maxCount).toInt().coerceAtMost(30)
            val bar = "█".repeat(barLen).ifEmpty { "·" }
            sb.appendLine("  ${d.substring(5)}  $bar  $n")
        }
        sb.appendLine()

        if (s.topCommits.isNotEmpty()) {
            sb.appendLine("## 主要提交")
            s.topCommits.forEach {
                sb.appendLine("- ${it.message.trim()}  (+${it.insertions} -${it.deletions})  [${it.project}]")
            }
            sb.appendLine()
        }

        if (s.topFiles.isNotEmpty()) {
            sb.appendLine("## 高频文件 (Top 8)")
            s.topFiles.forEach { (f, c) ->
                val short = f.substringAfterLast('/').substringAfterLast('\\')
                sb.appendLine("- $short  ($c 次)")
            }
            sb.appendLine()
        }

        if (s.topExceptions.isNotEmpty()) {
            sb.appendLine("## 异常分布")
            s.topExceptions.forEach { (e, c) -> sb.appendLine("- $e × $c") }
            sb.appendLine()
        }

        return sb.toString().trimEnd()
    }

    private fun formatMs(ms: Long): String {
        val s = ms / 1000
        val m = s / 60
        val h = m / 60
        return if (h > 0) "${h}h ${m % 60}min" else "${m}min"
    }
}
