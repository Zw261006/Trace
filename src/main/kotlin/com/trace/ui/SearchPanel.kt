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
import com.trace.models.SearchResult
import com.trace.services.DatabaseService
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class SearchPanel : JBPanel<SearchPanel>(BorderLayout()) {

    private val db = service<DatabaseService>()
    private val searchField = SearchTextField()
    private val statsLabel = JBLabel("").apply { foreground = UiKit.mutedFg(); font = JBFont.small() }
    private val listPanel = JBPanel<JBPanel<*>>().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        background = JBColor.background()
    }

    private var debounce: Timer? = null

    init {
        background = JBColor.background()
        add(buildHeader(), BorderLayout.NORTH)
        add(JBScrollPane(listPanel).apply {
            border = JBUI.Borders.empty()
            verticalScrollBar.unitIncrement = 16
        }, BorderLayout.CENTER)

        searchField.textEditor.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent)  = run { debounced() }
            override fun removeUpdate(e: DocumentEvent)  = run { debounced() }
            override fun changedUpdate(e: DocumentEvent) = run { debounced() }
        })

        showEmpty("输入关键词搜索 bug / commit ...")
    }

    private fun buildHeader(): JComponent {
        searchField.textEditor.emptyText.text = "搜索全部历史... (e.g. redis, NPE, refactor)"
        searchField.preferredSize = Dimension(500, 32)

        val hint = JBLabel("FTS5 全文搜索 · 仅本地").apply {
            foreground = UiKit.mutedFg()
            font = JBFont.small()
        }

        return JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(8, 12)
            add(searchField, BorderLayout.CENTER)
            add(JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0)).apply {
                isOpaque = false
                add(statsLabel); add(hint)
            }, BorderLayout.EAST)
        }
    }

    private fun debounced() {
        debounce?.stop()
        debounce = Timer(250) { runSearch() }.apply { isRepeats = false; start() }
    }

    private fun runSearch() {
        val q = searchField.text.trim()
        if (q.isEmpty()) {
            showEmpty("输入关键词搜索 bug / commit ...")
            statsLabel.text = ""
            return
        }

        listPanel.removeAll()
        listPanel.add(centered("搜索中..."))
        listPanel.revalidate(); listPanel.repaint()

        ApplicationManager.getApplication().executeOnPooledThread {
            val results = try { db.searchAll(q) } catch (_: Exception) { emptyList() }
            ApplicationManager.getApplication().invokeLater {
                renderResults(q, results)
            }
        }
    }

    private fun renderResults(q: String, results: List<SearchResult>) {
        listPanel.removeAll()
        statsLabel.text = "${results.size} 条结果"

        if (results.isEmpty()) {
            listPanel.add(centered("没有匹配「$q」的记录"))
        } else {
            val byKind = results.groupBy { it.kind }
            byKind["bug"]?.let { addSection("🐛 Bugs (${it.size})", it) }
            byKind["commit"]?.let { addSection("⎇ Commits (${it.size})", it) }
        }
        listPanel.add(Box.createVerticalGlue())
        listPanel.revalidate(); listPanel.repaint()
    }

    private fun addSection(title: String, items: List<SearchResult>) {
        listPanel.add(JBLabel(title).apply {
            foreground = UiKit.mutedFg()
            font = JBFont.small()
            border = JBUI.Borders.empty(12, 12, 4, 12)
            alignmentX = Component.LEFT_ALIGNMENT
        })
        items.forEach { listPanel.add(SearchResultCard(it)) }
    }

    private fun centered(text: String): JComponent =
        JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(40, 12)
            add(JBLabel(text, SwingConstants.CENTER).apply {
                foreground = UiKit.mutedFg()
            }, BorderLayout.CENTER)
        }

    private fun showEmpty(text: String) {
        listPanel.removeAll()
        listPanel.add(centered(text))
        listPanel.revalidate(); listPanel.repaint()
    }
}

private class SearchResultCard(private val r: SearchResult) : JBPanel<SearchResultCard>(BorderLayout()) {
    init {
        background = JBColor.background()
        border = BorderFactory.createCompoundBorder(
            JBUI.Borders.empty(2, 12),
            BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(JBColor(Color(0xE5E7EB), Color(0x27272A)), 1, true),
                JBUI.Borders.empty(8, 12)
            )
        )
        alignmentX = Component.LEFT_ALIGNMENT
        maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)

        val kindColor = when (r.kind) {
            "bug"    -> UiKit.colorOf("error")
            "commit" -> UiKit.colorOf("commit")
            else     -> JBColor.GRAY
        }
        val kindIcon = when (r.kind) {
            "bug"    -> "✕"
            "commit" -> "⎇"
            else     -> "·"
        }

        val titleRow = JPanel().apply {
            isOpaque = false
            layout = BoxLayout(this, BoxLayout.X_AXIS)
            add(JBLabel(kindIcon).apply { foreground = kindColor; border = JBUI.Borders.emptyRight(8) })
            add(JBLabel(r.title).apply { font = JBFont.label().asBold() })
            add(Box.createHorizontalGlue())
            if (r.kind == "bug") {
                val resolved = r.extra["resolved"] as? Boolean ?: false
                add(JBLabel(if (resolved) "resolved" else "open").apply {
                    foreground = if (resolved) UiKit.colorOf("run_start") else UiKit.colorOf("error")
                    font = JBFont.small().asBold()
                })
            }
        }

        val snippetArea = JLabel("<html>${escapeAndHighlight(r.snippet)}</html>").apply {
            foreground = JBColor(Color(0x4B5563), Color(0xA1A1AA))
            font = JBFont.label().deriveFont(12f)
            border = JBUI.Borders.emptyTop(4)
        }

        val meta = JBLabel("${UiKit.dateTime(r.timestamp)} · ${r.project}").apply {
            foreground = UiKit.mutedFg()
            font = JBFont.small()
            border = JBUI.Borders.emptyTop(2)
        }

        val box = JPanel().apply {
            isOpaque = false
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(titleRow); add(snippetArea); add(meta)
        }
        add(box, BorderLayout.CENTER)
    }

    /** Escape HTML and turn FTS5 snippet markers ⟪ ⟫ into bold yellow highlight. */
    private fun escapeAndHighlight(s: String): String {
        val esc = s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\n", " ")
        return esc
            .replace("⟪", "<b style='color:#F59E0B'>")
            .replace("⟫", "</b>")
    }
}
