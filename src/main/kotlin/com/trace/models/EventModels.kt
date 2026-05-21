package com.trace.models

// ── Write models (insertions) ────────────────────────────────────────────

data class Event(
    val type: String,
    val timestamp: Long = System.currentTimeMillis(),
    val project: String,
    val metadata: Map<String, Any?>
)

data class FileChangeRecord(
    val filePath: String,
    val project: String,
    val startTime: Long = System.currentTimeMillis(),
    var endTime: Long? = null,
    var charsAdded: Int = 0,
    var charsRemoved: Int = 0
)

data class CommitRecord(
    val hash: String,
    val message: String,
    val branch: String?,
    val project: String,
    val filesChanged: Int,
    val insertions: Int,
    val deletions: Int,
    val createdAt: Long = System.currentTimeMillis()
)

data class BugRecord(
    val title: String,
    val errorMessage: String?,
    val stacktrace: String?,
    val relatedFiles: List<String>,
    val project: String,
    val createdAt: Long = System.currentTimeMillis()
)

// ── Read models (queries) ────────────────────────────────────────────────

data class TimelineEvent(
    val id: Long,
    val type: String,
    val timestamp: Long,
    val project: String,
    val metadata: Map<String, Any?>
)

data class BugRow(
    val id: Long,
    val title: String,
    val errorMessage: String?,
    val stacktrace: String?,
    val solution: String?,
    val project: String,
    val resolved: Boolean,
    val createdAt: Long,
    val resolvedAt: Long?
)

data class CommitRow(
    val id: Long,
    val hash: String,
    val message: String,
    val branch: String?,
    val project: String,
    val filesChanged: Int,
    val insertions: Int,
    val deletions: Int,
    val createdAt: Long
)

data class DailyStats(
    val fileEdits: Int,
    val uniqueFiles: Int,
    val debugSessions: Int,
    val totalDebugMs: Long,
    val commits: Int,
    val errors: Int
)

data class DailySummary(
    val date: String,
    val summary: String,
    val generatedAt: Long
)

data class WeekStats(
    val startDate: String,
    val endDate: String,
    val fileEdits: Int,
    val uniqueFiles: Int,
    val debugSessions: Int,
    val totalDebugMs: Long,
    val commits: Int,
    val errors: Int,
    /** date(yyyy-MM-dd) → event count */
    val byDay: Map<String, Int>,
    /** filePath → editCount */
    val topFiles: List<Pair<String, Int>>,
    val topCommits: List<CommitRow>,
    /** shortExceptionName → count */
    val topExceptions: List<Pair<String, Int>>
)

data class SearchResult(
    val kind: String,           // "bug" | "commit"
    val id: Long,
    val title: String,
    val snippet: String,        // FTS5 snippet with ⟪ ⟫ markers around matches
    val project: String,
    val timestamp: Long,
    val extra: Map<String, Any>
)
