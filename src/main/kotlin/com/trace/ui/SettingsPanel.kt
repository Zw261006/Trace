package com.trace.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.trace.settings.TraceConfigurable
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.JButton
import javax.swing.Timer

/**
 * Tool-window tab that wraps [TraceConfigurable]'s form, with explicit
 * 保存 / 还原 buttons (since we're outside the IDE Settings dialog which
 * normally provides them).
 */
class SettingsPanel : JBPanel<SettingsPanel>(BorderLayout()) {

    private val configurable = TraceConfigurable()
    private val form = configurable.createComponent()

    private val saveBtn  = JButton("保存").apply { isEnabled = false }
    private val resetBtn = JButton("还原").apply { isEnabled = false }

    /** Polls isModified() so the buttons reflect form edits without us
     *  wiring listeners onto every field. */
    private val pollTimer = Timer(500) { refreshButtonState() }.apply { isRepeats = true }

    init {
        background = JBColor.background()

        add(JBScrollPane(form).apply {
            border = JBUI.Borders.empty()
            verticalScrollBar.unitIncrement = 16
        }, BorderLayout.CENTER)

        val bottom = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.RIGHT, 8, 8)).apply {
            background = JBColor.background()
            border = JBUI.Borders.empty(4, 8)
            add(resetBtn)
            add(saveBtn)
        }
        add(bottom, BorderLayout.SOUTH)

        saveBtn.addActionListener {
            configurable.apply()
            refreshButtonState()
        }
        resetBtn.addActionListener {
            configurable.reset()
            refreshButtonState()
        }

        addHierarchyListener {
            if (isShowing) pollTimer.start() else pollTimer.stop()
        }
    }

    private fun refreshButtonState() {
        val modified = configurable.isModified()
        saveBtn.isEnabled  = modified
        resetBtn.isEnabled = modified
    }
}
