package com.trace.listeners

import com.intellij.execution.filters.ConsoleFilterProvider
import com.intellij.execution.filters.Filter
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import java.util.Collections
import com.trace.services.EventService
import com.trace.settings.TraceFilter
import com.trace.settings.TraceSettings

private val EXCEPTION_REGEX = Regex(
    """([\w.${'$'}]+(?:Exception|Error)):\s*(.{0,200})""",
    RegexOption.MULTILINE
)

class ErrorConsoleFilter(private val project: Project) : Filter {
    private val eventService = service<EventService>()
    private val recentErrors = Collections.synchronizedSet(LinkedHashSet<String>())

    override fun applyFilter(line: String, entireLength: Int): Filter.Result? {
        if (!TraceSettings.get().captureErrors) return null
        if (TraceFilter.isExcludedProject(project.name)) return null
        val match = EXCEPTION_REGEX.find(line) ?: return null
        val exceptionName = match.groupValues[1]
        val message       = match.groupValues[2].trim()

        // Deduplicate: same exception within a short window
        val key = "$exceptionName:$message"
        if (recentErrors.size > 30) recentErrors.clear()
        if (!recentErrors.add(key)) return null

        ApplicationManager.getApplication()
            .executeOnPooledThread {
                eventService.recordError(
                    exceptionName = exceptionName,
                    message       = message,
                    stacktrace    = line,
                    project       = project.name
                )
            }
        return null
    }
}

class ErrorConsoleFilterProvider : ConsoleFilterProvider {
    override fun getDefaultFilters(project: Project): Array<Filter> =
        arrayOf(ErrorConsoleFilter(project))
}
