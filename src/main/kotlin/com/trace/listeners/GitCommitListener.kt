package com.trace.listeners

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.trace.models.CommitRecord
import com.trace.services.EventService
import com.trace.settings.TraceFilter
import com.trace.settings.TraceSettings
import java.io.File

class GitCommitListener {

    fun runActivity(project: Project) {
        val basePath = project.basePath ?: return

        // Move all heavy work off the EDT
        ApplicationManager.getApplication().executeOnPooledThread {
            if (!File(basePath, ".git").exists()) return@executeOnPooledThread

            LocalFileSystem.getInstance().addRootToWatch(
                File(basePath, ".git").absolutePath, true
            )

            ApplicationManager.getApplication().messageBus
                .connect(project)
                .subscribe(
                    VirtualFileManager.VFS_CHANGES,
                    object : BulkFileListener {
                        override fun after(events: List<VFileEvent>) {
                            if (!TraceSettings.get().captureGitCommits) return
                            if (TraceFilter.isExcludedProject(project.name)) return
                            // This callback runs on EDT — do NOTHING heavy here
                            val hit = events
                                .filterIsInstance<VFileContentChangeEvent>()
                                .any { e ->
                                    val name = e.file.name
                                    val path = e.path
                                    name == "COMMIT_EDITMSG" && path.startsWith(basePath)
                                }

                            if (hit) {
                                ApplicationManager.getApplication().executeOnPooledThread {
                                    readLatestCommit(basePath, project.name)
                                        ?.let { service<EventService>().recordCommit(it) }
                                }
                            }
                        }
                    }
                )
        }
    }

    private fun readLatestCommit(basePath: String, projectName: String): CommitRecord? {
        return try {
            val proc = ProcessBuilder(
                "git", "-C", basePath,
                "log", "-1", "--format=%H%n%s%n%D", "--numstat"
            ).apply { redirectErrorStream(true) }.start()

            val lines = proc.inputStream.bufferedReader().readLines()
            proc.waitFor()

            if (lines.size < 2) return null

            val hash    = lines[0].trim()
            val message = lines[1].trim()
            val refs    = lines.getOrElse(2) { "" }.trim()

            if (hash.length != 40) return null

            val branch = refs.substringAfter("HEAD -> ")
                .substringBefore(",").trim().ifEmpty { null }

            var insertions = 0; var deletions = 0; var filesChanged = 0
            lines.drop(3).filter { it.isNotBlank() }.forEach { line ->
                val p = line.split("\t")
                if (p.size >= 2) {
                    filesChanged++
                    insertions += p[0].toIntOrNull() ?: 0
                    deletions  += p[1].toIntOrNull() ?: 0
                }
            }

            CommitRecord(hash, message, branch, projectName, filesChanged, insertions, deletions)
        } catch (_: Exception) { null }
    }
}
