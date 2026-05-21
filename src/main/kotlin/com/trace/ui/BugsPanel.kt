package com.trace.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.ui.JBColor
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.trace.models.BugRow
import com.trace.services.DatabaseService
import com.trace.settings.TraceSettings
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.HierarchyEvent
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class BugsPanel : JBPanel<BugsPanel>(BorderLayout()) {

    private val db = service<DatabaseService>()

    private val searchField   = SearchTextField()
    private val showResolved  = JCheckBox("显示已解决").apply { isOpaque = false }
    private val projectBox    = JComboBox<String>().apply {
        prototypeDisplayValue = "<all projects>"
        preferredSize = Dimension(150, 28)
    }
    private val countLabel    = JBLabel("").apply { foreground = UiKit.mutedFg(); font = JBFont.small() }
    private val listPanel     = JBPanel<JBPanel<*>>().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        background = JBColor.background()
    }

    // Debounce timer
    private var searchTimer: Timer? = null

    // Auto-refresh (interval from settings)
    private val refreshTimer = Timer(
        TraceSettings.get().uiRefreshIntervalMs.coerceAtLeast(1_000)
    ) { if (isShowing) reload() }.apply { isRepeats = true }

    init {
        background = JBColor.background()
        add(buildHeader(), BorderLayout.NORTH)
        add(JBScrollPane(listPanel).apply {
            border = JBUI.Borders.empty()
            verticalScrollBar.unitIncrement = 16
        }, BorderLayout.CENTER)

        searchField.textEditor.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent)  = debouncedReload()
            override fun removeUpdate(e: DocumentEvent)  = debouncedReload()
            override fun changedUpdate(e: DocumentEvent) = debouncedReload()
        })
        showResolved.addActionListener { reload() }
        projectBox.addActionListener { reload() }

        refreshProjects()
        reload()

        addHierarchyListener { e ->
            if (e.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) {
                if (isShowing) { refreshProjects(); refreshTimer.start() }
                else refreshTimer.stop()
            }
        }
    }

    private fun selectedProject(): String? =
        (projectBox.selectedItem as? String)?.takeIf { it != ALL_PROJECTS }

    private fun refreshProjects() {
        ApplicationManager.getApplication().executeOnPooledThread {
            val projects = try { db.queryProjects() } catch (_: Exception) { emptyList() }
            ApplicationManager.getApplication().invokeLater {
                val selected = projectBox.selectedItem as? String
                projectBox.removeAllItems()
                projectBox.addItem(ALL_PROJECTS)
                projects.forEach { projectBox.addItem(it) }
                if (selected != null && (selected == ALL_PROJECTS || projects.contains(selected))) {
                    projectBox.selectedItem = selected
                }
            }
        }
    }

    private fun buildHeader(): JComponent {
        searchField.textEditor.emptyText.text = "搜索 bug... (e.g. redis timeout, NPE)"
        searchField.preferredSize = Dimension(320, 30)

        val export = JButton("⬇ Excel").apply {
            isFocusPainted = false
            toolTipText = "导出当前筛选结果到 xlsx"
            addActionListener {
                val q = searchField.text.trim().ifEmpty { null }
                val r = showResolved.isSelected
                val name = "trace-bugs-${UiKit.todayIso()}.xlsx"
                ExportAction.saveAndExport(this@BugsPanel, name) { file ->
                    ExportAction.export().exportBugs(file, q, r)
                }
            }
        }

        val bar = JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(8, 12)
            add(searchField, BorderLayout.CENTER)
            add(JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0)).apply {
                isOpaque = false
                add(projectBox); add(showResolved); add(countLabel); add(export)
            }, BorderLayout.EAST)
        }
        return bar
    }

    private fun debouncedReload() {
        searchTimer?.stop()
        searchTimer = Timer(300) { reload() }.apply { isRepeats = false; start() }
    }

    fun reload() {
        val q = searchField.text.trim().ifEmpty { null }
        val resolved = showResolved.isSelected
        val proj = selectedProject()

        listPanel.removeAll()
        listPanel.add(centeredMessage("加载中..."))
        listPanel.revalidate(); listPanel.repaint()

        ApplicationManager.getApplication().executeOnPooledThread {
            val rows = try { db.queryBugs(q, resolved, proj) } catch (_: Exception) { emptyList() }
            ApplicationManager.getApplication().invokeLater {
                listPanel.removeAll()
                val openCount = rows.count { !it.resolved }
                countLabel.text = "$openCount 个未解决 / 共 ${rows.size}"

                if (rows.isEmpty()) {
                    listPanel.add(centeredMessage(
                        if (q != null) "没有匹配「$q」的 bug" else "还没有 bug 记录"
                    ))
                } else {
                    rows.forEach { listPanel.add(BugCard(it) { reload() }) }
                }
                listPanel.add(Box.createVerticalGlue())
                listPanel.revalidate(); listPanel.repaint()
            }
        }
    }

    private fun centeredMessage(text: String): JComponent =
        JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(40, 12)
            add(JBLabel(text, SwingConstants.CENTER).apply {
                foreground = UiKit.mutedFg()
            }, BorderLayout.CENTER)
        }

    companion object {
        const val ALL_PROJECTS = "全部项目"
    }
}

/** A single bug row that can expand to show stacktrace and resolve form. */
private class BugCard(
    private val bug: BugRow,
    private val onUpdate: () -> Unit
) : JBPanel<BugCard>(BorderLayout()) {

    private var expanded = false
    private val toggleBtn = JButton("展开 ↓").apply {
        isFocusPainted = false
        font = JBFont.small()
        margin = JBUI.emptyInsets()
    }
    private val detailsContainer = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
        isVisible = false
    }

    init {
        background = JBColor.background()
        border = BorderFactory.createCompoundBorder(
            JBUI.Borders.empty(4, 12, 4, 12),
            BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(
                    JBColor(Color(0xE5E7EB), Color(0x27272A)), 1, true
                ),
                JBUI.Borders.empty(10, 12)
            )
        )
        alignmentX = Component.LEFT_ALIGNMENT
        maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)

        add(buildHeader(), BorderLayout.NORTH)
        add(detailsContainer, BorderLayout.CENTER)

        toggleBtn.addActionListener { toggle() }
        buildDetails()
    }

    private fun buildHeader(): JComponent {
        val statusColor = if (bug.resolved)
            JBColor(Color(0x059669), Color(0x34D399))
        else
            JBColor(Color(0xDC2626), Color(0xF87171))

        val status = JBLabel(if (bug.resolved) "resolved" else "open").apply {
            foreground = statusColor
            font = JBFont.small().asBold()
            border = JBUI.Borders.empty(0, 0, 0, 8)
        }
        val title = JBLabel(bug.title).apply { font = JBFont.label() }
        val meta = JBLabel("${UiKit.dateTime(bug.createdAt)} · ${bug.project}").apply {
            foreground = UiKit.mutedFg()
            font = JBFont.small()
        }

        val titleRow = JPanel().apply {
            isOpaque = false
            layout = BoxLayout(this, BoxLayout.X_AXIS)
            add(status); add(title); add(Box.createHorizontalGlue()); add(toggleBtn)
        }

        val box = JPanel().apply {
            isOpaque = false
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(titleRow); add(Box.createVerticalStrut(2)); add(meta.also {
                it.alignmentX = Component.LEFT_ALIGNMENT
            })
        }
        return box
    }

    private fun buildDetails() {
        detailsContainer.removeAll()
        detailsContainer.add(Box.createVerticalStrut(8))

        bug.errorMessage?.takeIf { it.isNotBlank() }?.let {
            detailsContainer.add(labeledBlock("错误信息", it,
                fg = JBColor(Color(0xB91C1C), Color(0xFCA5A5)),
                bg = JBColor(Color(0xFEF2F2), Color(0x2A1414))))
            detailsContainer.add(Box.createVerticalStrut(6))
        }

        bug.stacktrace?.takeIf { it.isNotBlank() }?.let {
            val text = it.take(1500)
            val area = JTextArea(text).apply {
                isEditable = false
                lineWrap = false
                font = JBFont.label().deriveFont(11f)
                background = JBColor(Color(0xF9FAFB), Color(0x18181B))
                foreground = JBColor(Color(0x4B5563), Color(0xA1A1AA))
            }
            val sp = JBScrollPane(area).apply {
                preferredSize = Dimension(Int.MAX_VALUE, 100)
                maximumSize = Dimension(Int.MAX_VALUE, 100)
                border = BorderFactory.createLineBorder(
                    JBColor(Color(0xE5E7EB), Color(0x27272A))
                )
            }
            detailsContainer.add(sp)
            detailsContainer.add(Box.createVerticalStrut(6))
        }

        bug.solution?.takeIf { it.isNotBlank() }?.let {
            detailsContainer.add(labeledBlock("解决方案", it,
                fg = JBColor(Color(0x047857), Color(0x6EE7B7)),
                bg = JBColor(Color(0xECFDF5), Color(0x14271E))))
            detailsContainer.add(Box.createVerticalStrut(6))
        }

        if (!bug.resolved) {
            val input = JTextField().apply {
                toolTipText = "记录解决方案"
            }
            val resolveBtn = JButton("Resolve").apply { isFocusPainted = false }
            resolveBtn.addActionListener {
                val s = input.text.trim()
                if (s.isNotEmpty()) {
                    service<DatabaseService>().resolveBug(bug.id, s)
                    SwingUtilities.invokeLater { onUpdate() }
                }
            }
            input.addActionListener { resolveBtn.doClick() }

            val row = JPanel(BorderLayout(6, 0)).apply {
                isOpaque = false
                add(input, BorderLayout.CENTER)
                add(resolveBtn, BorderLayout.EAST)
                maximumSize = Dimension(Int.MAX_VALUE, 30)
            }
            detailsContainer.add(row)
        }
    }

    private fun labeledBlock(label: String, body: String, fg: Color, bg: Color): JComponent {
        val area = JTextArea(body).apply {
            isEditable = false
            lineWrap = true
            wrapStyleWord = true
            foreground = fg
            background = bg
            font = JBFont.label().deriveFont(12f)
            border = JBUI.Borders.empty(8)
        }
        val title = JBLabel(label).apply {
            foreground = UiKit.mutedFg()
            font = JBFont.small()
            border = JBUI.Borders.emptyBottom(2)
        }
        return JPanel().apply {
            isOpaque = false
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(title); add(area)
            alignmentX = Component.LEFT_ALIGNMENT
        }
    }

    private fun toggle() {
        expanded = !expanded
        detailsContainer.isVisible = expanded
        toggleBtn.text = if (expanded) "收起 ↑" else "展开 ↓"
        revalidate(); repaint()
    }
}
