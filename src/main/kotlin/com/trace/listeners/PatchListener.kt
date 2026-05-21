package com.trace.listeners

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ex.AnActionListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.*
import com.trace.models.Event
import com.trace.services.DatabaseService
import com.trace.settings.TraceFilter
import com.trace.settings.TraceSettings
import java.util.Collections
import java.util.Timer
import java.util.TimerTask
import java.util.concurrent.atomic.AtomicLong

/**
 * Detects "Apply Patch" actions and bundles all VFS changes that happen
 * within the next 10 seconds into a single `patch_applied` event.
 *
 * Wired in plugin.xml as two listeners:
 *   - PatchActionListener  (AnActionListener)   → opens the time window
 *   - PatchVfsListener     (BulkFileListener)   → collects files in the window
 */
class PatchActionListener : AnActionListener {

    companion object {
        const val SESSION_MS = 10_000L

        /** When > 0, an active patch session is collecting events. */
        private val sessionStartTs = AtomicLong(0)

        /** Bucket of files touched in the current session. Thread-safe. */
        val modified: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())
        val added:    MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())
        val deleted:  MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())

        @Volatile var actionId: String = ""
        @Volatile var projectName: String = "unknown"

        fun isActive(): Boolean {
            val start = sessionStartTs.get()
            return start > 0 && System.currentTimeMillis() - start < SESSION_MS
        }

        private fun resetBuckets() {
            modified.clear(); added.clear(); deleted.clear()
            actionId = ""
        }

        private var finalizeTimer: Timer? = null

        fun startSession(action: String, project: String) {
            // Close any half-open session first
            finalizeTimer?.cancel()
            resetBuckets()

            sessionStartTs.set(System.currentTimeMillis())
            actionId = action
            projectName = project

            finalizeTimer = Timer("Trace-Patch-Finalize", true).apply {
                schedule(object : TimerTask() { override fun run() { finalize() } }, SESSION_MS)
            }
        }

        private fun finalize() {
            val start = sessionStartTs.getAndSet(0)
            if (start == 0L) return

            val m = modified.toList()
            val a = added.toList()
            val d = deleted.toList()
            val total = m.size + a.size + d.size
            val project = projectName
            val action = actionId

            resetBuckets()

            if (total == 0) return

            ApplicationManager.getApplication().executeOnPooledThread {
                service<DatabaseService>().insertEvent(Event(
                    type = "patch_applied",
                    project = project,
                    metadata = mapOf(
                        "action"          to action,
                        "files_modified"  to m,
                        "files_added"     to a,
                        "files_deleted"   to d,
                        "total"           to total
                    )
                ))
            }
        }
    }

    override fun beforeActionPerformed(action: AnAction, event: AnActionEvent) {
        if (!TraceSettings.get().capturePatches) return
        val id = ActionManager.getInstance().getId(action) ?: return
        if (!isPatchAction(id)) return

        val proj = event.project?.name
            ?: ProjectManager.getInstance().openProjects.firstOrNull()?.name
            ?: "unknown"
        if (TraceFilter.isExcludedProject(proj)) return
        startSession(id, proj)
    }

    private fun isPatchAction(id: String): Boolean {
        val lower = id.lowercase()
        // Catch all relevant action IDs:
        //   ChangesView.ApplyPatch
        //   ChangesView.ApplyPatchFromClipboard
        //   ApplyPatch
        //   ApplyPatchToFile
        return lower.contains("applypatch") ||
               (lower.contains("patch") && lower.contains("apply"))
    }
}

/**
 * Collects VFS events into the active patch session. Does NOTHING when
 * no session is active — zero overhead in the common case.
 */
class PatchVfsListener : BulkFileListener {

    override fun after(events: List<VFileEvent>) {
        if (!TraceSettings.get().capturePatches) return
        if (!PatchActionListener.isActive()) return  // cheap atomic read

        // Snapshot lightweight info on EDT — no slow VFS operations
        events.forEach { e ->
            when (e) {
                is VFileContentChangeEvent -> if (!TraceFilter.isExcludedPath(e.path)) PatchActionListener.modified.add(e.path)
                is VFileCreateEvent        -> if (!TraceFilter.isExcludedPath(e.path)) PatchActionListener.added.add(e.path)
                is VFileDeleteEvent        -> if (!TraceFilter.isExcludedPath(e.path)) PatchActionListener.deleted.add(e.path)
                is VFileMoveEvent          -> {
                    if (!TraceFilter.isExcludedPath(e.oldPath)) PatchActionListener.deleted.add(e.oldPath)
                    if (!TraceFilter.isExcludedPath(e.path))    PatchActionListener.added.add(e.path)
                }
                else -> {}
            }
        }
    }
}
