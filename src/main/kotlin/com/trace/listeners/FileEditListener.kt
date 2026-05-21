package com.trace.listeners

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.trace.services.EventService
import com.trace.settings.TraceFilter
import com.trace.settings.TraceSettings
import java.util.Timer
import java.util.TimerTask
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class FileEditListener : BulkFileListener {
    private val eventService = service<EventService>()

    // path -> aggregated diff so far
    private val pending = ConcurrentHashMap<String, AtomicInteger>()
    private val timers  = ConcurrentHashMap<String, Timer>()
    private val projectCache = ConcurrentHashMap<String, String>()

    private val sourceExtensions = setOf(
        "kt", "java", "py", "ts", "tsx", "js", "jsx",
        "go", "rs", "cpp", "c", "h", "cs", "rb", "php",
        "swift", "scala", "vue", "html", "css", "scss",
        "yaml", "yml", "json", "toml", "xml", "sql"
    )

    /**
     * after() runs on the EDT — collect minimal info synchronously
     * (only oldLength which is already in the event object) and offload
     * everything else to a pooled thread.
     */
    override fun after(events: List<VFileEvent>) {
        val settings = TraceSettings.get()
        if (!settings.captureFileEdits) return

        // 1. Snapshot lightweight data from each event (no VFS lookups)
        val snapshots = events.filterIsInstance<VFileContentChangeEvent>().mapNotNull { e ->
            val path = e.path                          // String, cheap
            if (!isSourceFile(path)) return@mapNotNull null
            if (TraceFilter.isExcludedPath(path)) return@mapNotNull null
            Triple(path, e.oldLength, e.newLength)     // all 3 are stored on the event
        }

        if (snapshots.isEmpty()) return

        val debounceMs = settings.fileEditDebounceMs.toLong().coerceAtLeast(100L)

        // 2. All real work goes to a background thread
        ApplicationManager.getApplication().executeOnPooledThread {
            snapshots.forEach { (path, oldLen, newLen) ->
                val diff = (newLen - oldLen).toInt()
                val signed = if (diff == 0) 0 else diff

                val agg = pending.computeIfAbsent(path) { AtomicInteger(0) }
                agg.addAndGet(signed)

                timers[path]?.cancel()
                val timer = Timer(true)
                timers[path] = timer
                timer.schedule(object : TimerTask() {
                    override fun run() {
                        val total = pending.remove(path)?.get() ?: return
                        timers.remove(path)
                        val added   = if (total > 0) total else 0
                        val removed = if (total < 0) -total else 0
                        val project = resolveProjectCached(path)
                        if (TraceFilter.isExcludedProject(project)) return
                        eventService.recordFileEdit(path, project, added, removed)
                    }
                }, debounceMs)
            }
        }
    }

    private fun resolveProjectCached(filePath: String): String {
        projectCache[filePath]?.let { return it }
        val name = ProjectManager.getInstance().openProjects
            .firstOrNull { filePath.startsWith(it.basePath ?: " ") }
            ?.name ?: "unknown"
        projectCache[filePath] = name
        // Bound the cache
        if (projectCache.size > 500) projectCache.clear()
        return name
    }

    private fun isSourceFile(path: String): Boolean =
        sourceExtensions.any { path.endsWith(".$it") }
}
