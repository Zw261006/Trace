package com.trace.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.RightGap
import com.intellij.ui.dsl.builder.TopGap
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.layout.selectedValueMatches
import com.trace.services.DatabaseService
import java.awt.Dimension
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JSpinner
import javax.swing.JTextArea
import javax.swing.SpinnerNumberModel
import javax.swing.SwingUtilities

class TraceConfigurable : Configurable {

    private data class ProviderOption(val id: String, val label: String) {
        override fun toString() = label
    }
    private val providers = arrayOf(
        ProviderOption("ollama",   "Ollama (本地)"),
        ProviderOption("openai",   "OpenAI"),
        ProviderOption("deepseek", "DeepSeek"),
        ProviderOption("claude",   "Claude (Anthropic)"),
    )
    private val providerBox = ComboBox(providers).apply {
        preferredSize = Dimension(280, preferredSize.height)
    }

    private val ollamaUrl   = JBTextField()
    private val ollamaModel = JBTextField()

    private val openaiBaseUrl = JBTextField()
    private val openaiApiKey  = JBPasswordField()
    private val openaiModel   = JBTextField()

    private val deepseekBaseUrl = JBTextField()
    private val deepseekApiKey  = JBPasswordField()
    private val deepseekModel   = JBTextField()

    private val claudeBaseUrl = JBTextField()
    private val claudeApiKey  = JBPasswordField()
    private val claudeModel   = JBTextField()

    private val captureFileEdits   = JBCheckBox("文件编辑 (File Edits)")
    private val captureRunDebug    = JBCheckBox("运行 / 调试 (Run & Debug)")
    private val captureGitCommits  = JBCheckBox("Git 提交 (Git Commits)")
    private val capturePatches     = JBCheckBox("Patch 应用 (Apply Patch)")
    private val captureErrors      = JBCheckBox("控制台异常 (Console Errors)")

    private val debounceSpinner = JSpinner(SpinnerNumberModel(5_000, 500, 60_000, 500)).apply {
        preferredSize = Dimension(120, preferredSize.height)
    }
    private val refreshSpinner  = JSpinner(SpinnerNumberModel(30_000, 5_000, 600_000, 5_000)).apply {
        preferredSize = Dimension(120, preferredSize.height)
    }

    private val retentionSpinner   = JSpinner(SpinnerNumberModel(0, 0, 3650, 1)).apply {
        preferredSize = Dimension(90, preferredSize.height)
    }
    private val autoCleanupBox     = JBCheckBox("启动时自动按上述天数清理")
    private val dbSizeLabel        = JBLabel(" ")
    private val purgeOldBtn        = JButton("清理过期")
    private val vacuumBtn          = JButton("压缩 (VACUUM)")
    private val repairFtsBtn       = JButton("修复 FTS 索引").apply {
        toolTipText = "搜索/清空报 SQLITE_CORRUPT_VTAB 时用这个；不会丢数据"
    }
    private val purgeAllBtn        = JButton("清空所有数据").apply { foreground = java.awt.Color(0xC0, 0x39, 0x2B) }

    private val excludedProjectsArea = JTextArea(4, 0).apply {
        lineWrap = false
        toolTipText = "每行一个项目名（不区分大小写，精确匹配）"
    }
    private val excludedPathsArea = JTextArea(8, 0).apply {
        lineWrap = false
        toolTipText = "每行一个 glob 模式，对完整路径匹配。例如 */node_modules/*"
    }
    private val resetPathsBtn = JButton("恢复默认").apply {
        toolTipText = "把排除路径重置为内置默认（.idea / .vscode / .claude / build / node_modules 等）"
    }

    private var ui: JComponent? = null

    override fun getDisplayName(): String = "Trace"

    override fun createComponent(): JComponent {
        reset()
        val p = panel {
            group("AI") {
                row("提供方:") {
                    cell(providerBox)
                }

                // —— Ollama —— 仅 URL + 模型，无需 API Key
                row("服务地址:") {
                    cell(ollamaUrl).align(AlignX.FILL).resizableColumn()
                }.visibleIf(isProvider("ollama"))
                row("模型名称:") {
                    cell(ollamaModel).align(AlignX.FILL).resizableColumn()
                }.visibleIf(isProvider("ollama"))
                row {
                    comment("默认: http://localhost:11434  +  qwen2.5:7b")
                }.visibleIf(isProvider("ollama"))

                // —— OpenAI ——
                row("Base URL:") {
                    cell(openaiBaseUrl).align(AlignX.FILL).resizableColumn()
                }.visibleIf(isProvider("openai"))
                row("API Key:") {
                    cell(openaiApiKey).align(AlignX.FILL).resizableColumn()
                }.visibleIf(isProvider("openai"))
                row("模型名称:") {
                    cell(openaiModel).align(AlignX.FILL).resizableColumn()
                }.visibleIf(isProvider("openai"))
                row {
                    comment("默认: https://api.openai.com/v1  +  gpt-4o-mini")
                }.visibleIf(isProvider("openai"))

                // —— DeepSeek ——
                row("Base URL:") {
                    cell(deepseekBaseUrl).align(AlignX.FILL).resizableColumn()
                }.visibleIf(isProvider("deepseek"))
                row("API Key:") {
                    cell(deepseekApiKey).align(AlignX.FILL).resizableColumn()
                }.visibleIf(isProvider("deepseek"))
                row("模型名称:") {
                    cell(deepseekModel).align(AlignX.FILL).resizableColumn()
                }.visibleIf(isProvider("deepseek"))
                row {
                    comment("默认: https://api.deepseek.com  +  deepseek-v4-flash")
                }.visibleIf(isProvider("deepseek"))

                // —— Claude (Anthropic) ——
                row("Base URL:") {
                    cell(claudeBaseUrl).align(AlignX.FILL).resizableColumn()
                }.visibleIf(isProvider("claude"))
                row("API Key:") {
                    cell(claudeApiKey).align(AlignX.FILL).resizableColumn()
                }.visibleIf(isProvider("claude"))
                row("模型名称:") {
                    cell(claudeModel).align(AlignX.FILL).resizableColumn()
                }.visibleIf(isProvider("claude"))
                row {
                    comment("默认: https://api.anthropic.com  +  claude-haiku-4-5（也可用 claude-sonnet-4-5）")
                }.visibleIf(isProvider("claude"))
            }
            group("采集开关") {
                row { cell(captureFileEdits) }
                row { cell(captureRunDebug) }
                row { cell(captureGitCommits) }
                row { cell(capturePatches) }
                row { cell(captureErrors) }
                row {
                    comment("Git 监听需要重启 IDE 后生效；其它开关即时生效。")
                }
            }
            group("时间参数") {
                row("文件编辑去抖 (ms):") { cell(debounceSpinner) }
                row("工具窗刷新间隔 (ms):") { cell(refreshSpinner) }
                row {
                    comment("刷新间隔变更需关闭并重新打开 Trace 工具窗后生效。")
                }
            }
            group("排除规则") {
                row {
                    label("排除项目 (按名称):")
                }
                row {
                    scrollCell(excludedProjectsArea).align(Align.FILL).resizableColumn()
                }
                row {
                    comment("每行一个项目名，匹配该项目时所有事件都不记录（不区分大小写）。")
                }
                row {
                    label("排除路径 (glob):")
                    cell(resetPathsBtn).gap(RightGap.SMALL)
                }.topGap(TopGap.SMALL)
                row {
                    scrollCell(excludedPathsArea).align(Align.FILL).resizableColumn()
                }
                row {
                    comment("默认包含: .idea / .vscode / .claude / .git / build / node_modules / __pycache__ 等")
                }
            }
            group("数据保留") {
                row("保留天数:") {
                    cell(retentionSpinner).gap(RightGap.SMALL)
                    label("天")
                    comment("0 = 不限制").gap(RightGap.SMALL)
                }
                row { cell(autoCleanupBox) }

                row("当前数据库:") {
                    cell(dbSizeLabel).align(AlignX.FILL).resizableColumn()
                }

                row {
                    cell(purgeOldBtn).gap(RightGap.SMALL)
                    cell(vacuumBtn).gap(RightGap.SMALL)
                    cell(repairFtsBtn)
                }.topGap(TopGap.SMALL)
                row {
                    cell(purgeAllBtn)
                    comment("会删除全部历史，不可恢复").gap(RightGap.SMALL)
                }
            }
        }
        wireButtons()
        refreshSizeLabel()
        ui = p
        return p
    }

    private fun isProvider(id: String) =
        providerBox.selectedValueMatches { it?.id == id }

    private fun wireButtons() {
        resetPathsBtn.addActionListener {
            excludedPathsArea.text = TraceSettings.DEFAULT_EXCLUDED_PATHS.joinToString("\n")
        }
        purgeOldBtn.addActionListener {
            val days = retentionSpinner.value as Int
            if (days <= 0) {
                Messages.showWarningDialog("请先设置保留天数（>0）", "Trace")
                return@addActionListener
            }
            setBusy(true)
            ApplicationManager.getApplication().executeOnPooledThread {
                val n = runCatching { service<DatabaseService>().purgeOlderThan(days) }
                SwingUtilities.invokeLater {
                    setBusy(false)
                    refreshSizeLabel()
                    n.onSuccess { Messages.showInfoMessage("已清理 $it 条记录（> $days 天）", "Trace") }
                     .onFailure { Messages.showErrorDialog("清理失败: ${it.message}", "Trace") }
                }
            }
        }
        vacuumBtn.addActionListener {
            setBusy(true)
            ApplicationManager.getApplication().executeOnPooledThread {
                val r = runCatching { service<DatabaseService>().vacuum() }
                SwingUtilities.invokeLater {
                    setBusy(false)
                    refreshSizeLabel()
                    r.onSuccess { Messages.showInfoMessage("VACUUM 完成", "Trace") }
                     .onFailure { Messages.showErrorDialog("VACUUM 失败: ${it.message}", "Trace") }
                }
            }
        }
        repairFtsBtn.addActionListener {
            setBusy(true)
            ApplicationManager.getApplication().executeOnPooledThread {
                val r = runCatching { service<DatabaseService>().repairFts() }
                SwingUtilities.invokeLater {
                    setBusy(false)
                    refreshSizeLabel()
                    r.onSuccess { Messages.showInfoMessage("FTS 索引已重建", "Trace") }
                     .onFailure { Messages.showErrorDialog("修复失败: ${it.message}", "Trace") }
                }
            }
        }
        purgeAllBtn.addActionListener {
            val ok = Messages.showYesNoDialog(
                "确认删除所有 Trace 历史数据？此操作不可恢复。", "Trace 清空",
                Messages.getWarningIcon()
            )
            if (ok != Messages.YES) return@addActionListener
            setBusy(true)
            ApplicationManager.getApplication().executeOnPooledThread {
                val r = runCatching {
                    val db = service<DatabaseService>()
                    val n = db.purgeAll()
                    db.vacuum()
                    n
                }
                SwingUtilities.invokeLater {
                    setBusy(false)
                    refreshSizeLabel()
                    r.onSuccess { Messages.showInfoMessage("已清空 $it 条记录", "Trace") }
                     .onFailure { Messages.showErrorDialog("清空失败: ${it.message}", "Trace") }
                }
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        purgeOldBtn.isEnabled  = !busy
        vacuumBtn.isEnabled    = !busy
        repairFtsBtn.isEnabled = !busy
        purgeAllBtn.isEnabled  = !busy
    }

    private fun refreshSizeLabel() {
        ApplicationManager.getApplication().executeOnPooledThread {
            val bytes = runCatching { service<DatabaseService>().dbSizeBytes() }.getOrDefault(0L)
            val path  = runCatching { service<DatabaseService>().dbPath() }.getOrDefault("~/.trace/trace.db")
            val text = "${humanSize(bytes)}  ·  $path"
            SwingUtilities.invokeLater { dbSizeLabel.text = text }
        }
    }

    private fun humanSize(b: Long): String = when {
        b < 1024              -> "$b B"
        b < 1024L * 1024      -> "%.1f KB".format(b / 1024.0)
        b < 1024L * 1024 * 1024 -> "%.2f MB".format(b / 1024.0 / 1024.0)
        else                  -> "%.2f GB".format(b / 1024.0 / 1024.0 / 1024.0)
    }

    override fun isModified(): Boolean {
        val s = TraceSettings.get()
        return (providerBox.selectedItem as? ProviderOption)?.id != s.aiProvider
            || ollamaUrl.text != s.ollamaUrl
            || ollamaModel.text != s.ollamaModel
            || openaiBaseUrl.text != s.openaiBaseUrl
            || String(openaiApiKey.password) != TraceSecrets.get("openai")
            || openaiModel.text != s.openaiModel
            || deepseekBaseUrl.text != s.deepseekBaseUrl
            || String(deepseekApiKey.password) != TraceSecrets.get("deepseek")
            || deepseekModel.text != s.deepseekModel
            || claudeBaseUrl.text != s.claudeBaseUrl
            || String(claudeApiKey.password) != TraceSecrets.get("claude")
            || claudeModel.text != s.claudeModel
            || captureFileEdits.isSelected != s.captureFileEdits
            || captureRunDebug.isSelected != s.captureRunDebug
            || captureGitCommits.isSelected != s.captureGitCommits
            || capturePatches.isSelected != s.capturePatches
            || captureErrors.isSelected != s.captureErrors
            || (debounceSpinner.value as Int)  != s.fileEditDebounceMs.coerceIn(DEBOUNCE_MIN, DEBOUNCE_MAX)
            || (refreshSpinner.value as Int)   != s.uiRefreshIntervalMs.coerceIn(REFRESH_MIN, REFRESH_MAX)
            || (retentionSpinner.value as Int) != s.retentionDays.coerceIn(RETENTION_MIN, RETENTION_MAX)
            || autoCleanupBox.isSelected != s.autoCleanupOnStartup
            || parseLines(excludedProjectsArea.text) != s.excludedProjects
            || parseLines(excludedPathsArea.text)    != s.excludedPathPatterns
    }

    private fun parseLines(text: String): List<String> =
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()

    override fun apply() {
        val s = TraceSettings.get()
        s.aiProvider   = (providerBox.selectedItem as? ProviderOption)?.id ?: "ollama"
        s.ollamaUrl    = ollamaUrl.text.trim().ifEmpty { "http://localhost:11434" }
        s.ollamaModel  = ollamaModel.text.trim().ifEmpty { "qwen2.5:7b" }
        s.openaiBaseUrl   = openaiBaseUrl.text.trim().ifEmpty { "https://api.openai.com/v1" }
        s.openaiModel     = openaiModel.text.trim().ifEmpty { "gpt-4o-mini" }
        s.deepseekBaseUrl = deepseekBaseUrl.text.trim().ifEmpty { "https://api.deepseek.com" }
        s.deepseekModel   = deepseekModel.text.trim().ifEmpty { "deepseek-v4-flash" }
        s.claudeBaseUrl   = claudeBaseUrl.text.trim().ifEmpty { "https://api.anthropic.com" }
        s.claudeModel     = claudeModel.text.trim().ifEmpty { "claude-haiku-4-5" }
        // API keys go to PasswordSafe; never write to plain XML
        TraceSecrets.set("openai",   String(openaiApiKey.password))
        TraceSecrets.set("deepseek", String(deepseekApiKey.password))
        TraceSecrets.set("claude",   String(claudeApiKey.password))
        // Defensive: make sure legacy fields stay empty (migration also zeros them)
        s.openaiApiKey = ""
        s.deepseekApiKey = ""
        s.claudeApiKey = ""
        s.captureFileEdits  = captureFileEdits.isSelected
        s.captureRunDebug   = captureRunDebug.isSelected
        s.captureGitCommits = captureGitCommits.isSelected
        s.capturePatches    = capturePatches.isSelected
        s.captureErrors     = captureErrors.isSelected
        s.fileEditDebounceMs   = (debounceSpinner.value as Int).coerceIn(DEBOUNCE_MIN, DEBOUNCE_MAX)
        s.uiRefreshIntervalMs  = (refreshSpinner.value  as Int).coerceIn(REFRESH_MIN, REFRESH_MAX)
        s.retentionDays        = (retentionSpinner.value as Int).coerceIn(RETENTION_MIN, RETENTION_MAX)
        s.autoCleanupOnStartup = autoCleanupBox.isSelected
        s.excludedProjects     = parseLines(excludedProjectsArea.text).toMutableList()
        s.excludedPathPatterns = parseLines(excludedPathsArea.text).toMutableList()
    }

    override fun reset() {
        val s = TraceSettings.get()
        providerBox.selectedItem = providers.firstOrNull { it.id == s.aiProvider } ?: providers[0]
        ollamaUrl.text   = s.ollamaUrl
        ollamaModel.text = s.ollamaModel
        openaiBaseUrl.text   = s.openaiBaseUrl
        openaiApiKey.text    = TraceSecrets.get("openai")
        openaiModel.text     = s.openaiModel
        deepseekBaseUrl.text = s.deepseekBaseUrl
        deepseekApiKey.text  = TraceSecrets.get("deepseek")
        deepseekModel.text   = s.deepseekModel
        claudeBaseUrl.text   = s.claudeBaseUrl
        claudeApiKey.text    = TraceSecrets.get("claude")
        claudeModel.text     = s.claudeModel
        captureFileEdits.isSelected  = s.captureFileEdits
        captureRunDebug.isSelected   = s.captureRunDebug
        captureGitCommits.isSelected = s.captureGitCommits
        capturePatches.isSelected    = s.capturePatches
        captureErrors.isSelected     = s.captureErrors
        debounceSpinner.value  = s.fileEditDebounceMs.coerceIn(DEBOUNCE_MIN, DEBOUNCE_MAX)
        refreshSpinner.value   = s.uiRefreshIntervalMs.coerceIn(REFRESH_MIN, REFRESH_MAX)
        retentionSpinner.value = s.retentionDays.coerceIn(RETENTION_MIN, RETENTION_MAX)
        autoCleanupBox.isSelected = s.autoCleanupOnStartup
        excludedProjectsArea.text = s.excludedProjects.joinToString("\n")
        excludedPathsArea.text    = s.excludedPathPatterns.joinToString("\n")
    }

    companion object {
        private const val DEBOUNCE_MIN  = 500
        private const val DEBOUNCE_MAX  = 60_000
        private const val REFRESH_MIN   = 5_000
        private const val REFRESH_MAX   = 600_000
        private const val RETENTION_MIN = 0
        private const val RETENTION_MAX = 3650
    }

    override fun disposeUIResources() {
        ui = null
    }
}
