package com.trace.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.content.ContentFactory
import javax.swing.JComponent

class TraceToolWindowFactory : ToolWindowFactory {

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        toolWindow.setIcon(IconLoader.getIcon("/icons/trace.svg", TraceToolWindowFactory::class.java))
        val tabs: JComponent = JBTabbedPane().apply {
            addTab("Timeline", TimelinePanel())
            addTab("Bugs",     BugsPanel())
            addTab("Search",   SearchPanel())
            addTab("Reports",  ReportsPanel())
            addTab("Settings", SettingsPanel())
        }
        val content = ContentFactory.getInstance().createContent(tabs, "", false)
        toolWindow.contentManager.addContent(content)
    }

    override fun shouldBeAvailable(project: Project): Boolean = true
}
