package com.trace.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.trace.models.TimelineEvent
import com.trace.services.DatabaseService
import com.trace.settings.TraceSettings
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.HierarchyEvent
import java.time.LocalDate
import javax.swing.*

class TimelinePanel : JBPanel<TimelinePanel>(BorderLayout()) {

    private val db = service<DatabaseService>()

    private var currentDate: LocalDate = LocalDate.now()
    private val dateLabel  = JBLabel(currentDate.toString())
    private val statsLabel = JBLabel("").apply { foreground = UiKit.mutedFg() }
    private val projectBox = JComboBox<String>().apply {
        prototypeDisplayValue = "<all projects>"
    }
    private val listPanel  = JBPanel<JBPanel<*>>().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        background = JBColor.background()
    }

    private val refreshTimer = Timer(
        TraceSettings.get().uiRefreshIntervalMs.coerceAtLeast(1_000)
    ) { if (isShowing) reload() }.apply {
        isRepeats = true
    }

    init {
        background = JBColor.background()
        add(buildHeader(), BorderLayout.NORTH)
        add(JBScrollPane(listPanel).apply {
            border = JBUI.Borders.empty()
            verticalScrollBar.unitIncrement = 16
        }, BorderLayout.CENTER)

        refreshProjects()
        reload()

        // Start/stop timer based on visibility
        addHierarchyListener { e ->
            if (e.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) {
                if (isShowing) { refreshProjects(); refreshTimer.start() }
                else refreshTimer.stop()
            }
        }
    }

    private fun selectedProject(): String? =
        (projectBox.selectedItem as? String)?.takeIf { it != ALL_PROJECTS }

    private fun buildHeader(): JComponent {
        val prev = navBtn("←") { setDate(currentDate.minusDays(1)) }
        val next = navBtn("→") {
            val d = currentDate.plusDays(1)
            if (!d.isAfter(LocalDate.now())) setDate(d)
        }
        val refresh = navBtn("↻") { reload() }
        val export = JButton("⬇ Excel").apply {
            isFocusPainted = false
            toolTipText = "导出当天数据"
            addActionListener {
                val date = currentDate.toString()
                ExportAction.saveAndExport(this@TimelinePanel, "trace-$date.xlsx") { file ->
                    ExportAction.export().exportDay(file, date)
                }
            }
        }

        projectBox.addActionListener { reload() }
        projectBox.preferredSize = Dimension(160, 28)

        dateLabel.font = JBFont.label().asBold()

        val left = flow(FlowLayout.LEFT, prev, dateLabel, next, projectBox)
        val right = flow(FlowLayout.RIGHT, statsLabel, refresh, export)

        return JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(8, 12)
            add(left, BorderLayout.WEST)
            add(right, BorderLayout.EAST)
        }
    }

    private fun navBtn(text: String, action: () -> Unit): JButton =
        JButton(text).apply {
            isFocusPainted = false
            addActionListener { action() }
        }

    private fun flow(align: Int, vararg comps: JComponent): JPanel =
        JPanel(FlowLayout(align, 6, 0)).apply {
            isOpaque = false
            comps.forEach { add(it) }
        }

    private fun setDate(d: LocalDate) {
        currentDate = d
        dateLabel.text = d.toString()
        reload()
    }

    /** Refresh project dropdown contents. */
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

    fun reload() {
        val date = currentDate.toString()
        val proj = selectedProject()
        listPanel.removeAll()
        listPanel.add(centered("加载中..."))
        listPanel.revalidate(); listPanel.repaint()

        ApplicationManager.getApplication().executeOnPooledThread {
            val events = try { db.queryEvents(date, proj) } catch (_: Exception) { emptyList() }
            val stats  = try { db.queryStats(date, proj)  } catch (_: Exception) { null }

            ApplicationManager.getApplication().invokeLater {
                listPanel.removeAll()
                statsLabel.text = stats?.let {
                    "编辑 ${it.fileEdits} · 文件 ${it.uniqueFiles} · Debug ${it.debugSessions} · Commits ${it.commits} · 异常 ${it.errors}"
                } ?: ""

                if (events.isEmpty()) {
                    listPanel.add(centered("当天没有记录"))
                } else {
                    events.groupBy {
                        java.text.SimpleDateFormat("HH:00").format(java.util.Date(it.timestamp))
                    }.toSortedMap().forEach { (hour, list) ->
                        listPanel.add(hourHeader(hour))
                        list.forEach { listPanel.add(eventRow(it)) }
                    }
                }
                listPanel.add(Box.createVerticalGlue())
                listPanel.revalidate(); listPanel.repaint()
            }
        }
    }

    private fun centered(text: String): JComponent =
        JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(40, 12)
            add(JBLabel(text, SwingConstants.CENTER).apply {
                foreground = UiKit.mutedFg()
            }, BorderLayout.CENTER)
        }

    private fun hourHeader(hour: String): JComponent =
        JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(12, 12, 4, 12)
            add(JBLabel(hour).apply {
                foreground = UiKit.mutedFg()
                font = JBFont.small()
            }, BorderLayout.WEST)
            UiKit.fixedHeight(this, 24)
        }

    private fun eventRow(e: TimelineEvent): JComponent =
        JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(2, 24, 2, 12)

            val time = JBLabel(UiKit.timeOnly(e.timestamp)).apply {
                foreground = UiKit.mutedFg()
                font = JBFont.small()
                preferredSize = Dimension(46, 18)
            }
            val icon = JBLabel(UiKit.iconOf(e.type)).apply {
                foreground = UiKit.colorOf(e.type)
                preferredSize = Dimension(16, 18)
                horizontalAlignment = SwingConstants.CENTER
            }
            val label = JBLabel(UiKit.describeEvent(e.type, e.metadata)).apply {
                foreground = UiKit.colorOf(e.type)
            }
            val project = JBLabel(e.project).apply {
                foreground = JBColor(java.awt.Color(0x9CA3AF), java.awt.Color(0x6B7280))
                font = JBFont.small()
                horizontalAlignment = SwingConstants.RIGHT
            }

            add(flow(FlowLayout.LEFT, time, icon, label), BorderLayout.WEST)
            add(project, BorderLayout.EAST)
            UiKit.fixedHeight(this, 24)
            alignmentX = Component.LEFT_ALIGNMENT
        }

    companion object {
        const val ALL_PROJECTS = "全部项目"
    }
}
