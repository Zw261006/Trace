package com.trace.services

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.trace.models.*

@Service
class EventService {
    private val db = service<DatabaseService>()

    fun recordFileEdit(filePath: String, project: String, charsAdded: Int, charsRemoved: Int) {
        db.insertEvent(Event(
            type = "file_edit",
            project = project,
            metadata = mapOf(
                "file" to filePath,
                "chars_added" to charsAdded,
                "chars_removed" to charsRemoved
            )
        ))
    }

    fun recordRunStart(configName: String, project: String, isDebug: Boolean) {
        db.insertEvent(Event(
            type = if (isDebug) "debug_start" else "run_start",
            project = project,
            metadata = mapOf("config" to configName)
        ))
    }

    fun recordRunStop(configName: String, project: String, isDebug: Boolean, durationMs: Long) {
        db.insertEvent(Event(
            type = if (isDebug) "debug_stop" else "run_stop",
            project = project,
            metadata = mapOf(
                "config" to configName,
                "duration_ms" to durationMs
            )
        ))
    }

    fun recordConsoleOutput(line: String, project: String) {
        db.insertEvent(Event(
            type = "console",
            project = project,
            metadata = mapOf("line" to line.take(500))
        ))
    }

    fun recordCommit(commit: CommitRecord) {
        db.insertCommit(commit)
        db.insertEvent(Event(
            type = "commit",
            project = commit.project,
            metadata = mapOf(
                "hash" to commit.hash,
                "message" to commit.message,
                "branch" to commit.branch,
                "files_changed" to commit.filesChanged,
                "insertions" to commit.insertions,
                "deletions" to commit.deletions
            )
        ))
    }

    fun recordError(
        exceptionName: String,
        message: String,
        stacktrace: String,
        project: String,
        relatedFiles: List<String> = emptyList()
    ) {
        val bug = BugRecord(
            title = "$exceptionName: ${message.take(120)}",
            errorMessage = message,
            stacktrace = stacktrace.take(4000),
            relatedFiles = relatedFiles,
            project = project
        )
        db.insertBug(bug)
        db.insertEvent(Event(
            type = "error",
            project = project,
            metadata = mapOf(
                "exception" to exceptionName,
                "message" to message.take(200)
            )
        ))
    }
}
