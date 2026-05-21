package com.trace.services

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.thisLogger
import com.trace.models.*
import com.trace.settings.TraceSettings
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single-connection SQLite service.
 *
 *  • Writes go through a queue executed on a dedicated writer thread.
 *  • Reads are synchronous on the caller thread but use the same lock
 *    as the writer to serialize JDBC connection access.
 *  • WAL mode + busy_timeout keeps the file usable even if anything
 *    racy slips through.
 */
@Service
class DatabaseService {
    private val log  = thisLogger()
    private val gson = Gson()
    private val dbPath: String
    private var conn: Connection? = null

    private val lock = Any()
    private val writeQueue = LinkedBlockingQueue<() -> Unit>()
    private val running = AtomicBoolean(true)

    init {
        val traceDir = File(System.getProperty("user.home"), ".trace")
        traceDir.mkdirs()
        dbPath = File(traceDir, "trace.db").absolutePath
        Class.forName("org.sqlite.JDBC")
        connect()
        initSchema()

        Thread({ runWriteLoop() }, "Trace-DB-Writer").apply {
            isDaemon = true
            start()
        }

        Runtime.getRuntime().addShutdownHook(Thread {
            running.set(false)
            try { conn?.close() } catch (_: Exception) {}
        })

        maybeAutoCleanup()
    }

    private fun maybeAutoCleanup() {
        val s = try { TraceSettings.get() } catch (_: Throwable) { return }
        if (!s.autoCleanupOnStartup || s.retentionDays <= 0) return
        Thread({
            try {
                val n = purgeOlderThan(s.retentionDays)
                if (n > 0) log.info("Trace auto-cleanup removed $n rows older than ${s.retentionDays}d")
            } catch (e: Exception) {
                log.warn("Trace auto-cleanup failed: ${e.message}")
            }
        }, "Trace-AutoCleanup").apply { isDaemon = true }.start()
    }

    private fun connect() {
        conn = DriverManager.getConnection("jdbc:sqlite:$dbPath")
        conn!!.createStatement().use { s ->
            s.execute("PRAGMA journal_mode = WAL")
            s.execute("PRAGMA foreign_keys = ON")
            s.execute("PRAGMA synchronous = NORMAL")
            s.execute("PRAGMA busy_timeout = 5000")
        }
    }

    private fun db(): Connection {
        if (conn == null || conn!!.isClosed) connect()
        return conn!!
    }

    private fun runWriteLoop() {
        while (running.get()) {
            try {
                val task = writeQueue.take()
                synchronized(lock) {
                    try { task() }
                    catch (e: Exception) { log.warn("DB write failed: ${e.message}") }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
    }

    private fun enqueue(task: () -> Unit) {
        if (running.get()) writeQueue.offer(task)
    }

    private fun initSchema() {
        val statements = listOf(
            """CREATE TABLE IF NOT EXISTS events (
                id        INTEGER PRIMARY KEY AUTOINCREMENT,
                type      TEXT    NOT NULL,
                timestamp INTEGER NOT NULL,
                project   TEXT    NOT NULL,
                metadata  TEXT    NOT NULL DEFAULT '{}'
            )""",
            """CREATE TABLE IF NOT EXISTS file_changes (
                id            INTEGER PRIMARY KEY AUTOINCREMENT,
                file_path     TEXT    NOT NULL,
                project       TEXT    NOT NULL,
                start_time    INTEGER NOT NULL,
                end_time      INTEGER,
                chars_added   INTEGER NOT NULL DEFAULT 0,
                chars_removed INTEGER NOT NULL DEFAULT 0
            )""",
            """CREATE TABLE IF NOT EXISTS commits (
                id            INTEGER PRIMARY KEY AUTOINCREMENT,
                hash          TEXT    NOT NULL UNIQUE,
                message       TEXT    NOT NULL,
                branch        TEXT,
                project       TEXT    NOT NULL,
                files_changed INTEGER NOT NULL DEFAULT 0,
                insertions    INTEGER NOT NULL DEFAULT 0,
                deletions     INTEGER NOT NULL DEFAULT 0,
                created_at    INTEGER NOT NULL
            )""",
            """CREATE TABLE IF NOT EXISTS bugs (
                id            INTEGER PRIMARY KEY AUTOINCREMENT,
                title         TEXT    NOT NULL,
                error_message TEXT,
                stacktrace    TEXT,
                solution      TEXT,
                related_files TEXT    DEFAULT '[]',
                project       TEXT    NOT NULL,
                resolved      INTEGER NOT NULL DEFAULT 0,
                created_at    INTEGER NOT NULL,
                resolved_at   INTEGER
            )""",
            """CREATE TABLE IF NOT EXISTS daily_summaries (
                id           INTEGER PRIMARY KEY AUTOINCREMENT,
                date         TEXT    NOT NULL UNIQUE,
                summary      TEXT    NOT NULL,
                raw_data     TEXT,
                generated_at INTEGER NOT NULL
            )""",
            "CREATE INDEX IF NOT EXISTS idx_events_ts      ON events(timestamp)",
            "CREATE INDEX IF NOT EXISTS idx_events_type    ON events(type)",
            "CREATE INDEX IF NOT EXISTS idx_events_project ON events(project)",
            "CREATE INDEX IF NOT EXISTS idx_fc_project     ON file_changes(project, start_time)",
            "CREATE INDEX IF NOT EXISTS idx_bugs_project   ON bugs(project, created_at)",

            // ── FTS5 full-text search tables ────────────────────────────────────
            """CREATE VIRTUAL TABLE IF NOT EXISTS bugs_fts USING fts5(
                title, error_message, stacktrace, solution, project,
                content='bugs', content_rowid='id'
            )""",
            """CREATE VIRTUAL TABLE IF NOT EXISTS commits_fts USING fts5(
                message, branch, hash, project,
                content='commits', content_rowid='id'
            )""",

            // Triggers: keep FTS in sync with base tables
            """CREATE TRIGGER IF NOT EXISTS bugs_ai AFTER INSERT ON bugs BEGIN
                 INSERT INTO bugs_fts(rowid, title, error_message, stacktrace, solution, project)
                 VALUES (new.id, new.title, new.error_message, new.stacktrace, new.solution, new.project);
               END""",
            """CREATE TRIGGER IF NOT EXISTS bugs_ad AFTER DELETE ON bugs BEGIN
                 INSERT INTO bugs_fts(bugs_fts, rowid, title, error_message, stacktrace, solution, project)
                 VALUES ('delete', old.id, old.title, old.error_message, old.stacktrace, old.solution, old.project);
               END""",
            """CREATE TRIGGER IF NOT EXISTS bugs_au AFTER UPDATE ON bugs BEGIN
                 INSERT INTO bugs_fts(bugs_fts, rowid, title, error_message, stacktrace, solution, project)
                 VALUES ('delete', old.id, old.title, old.error_message, old.stacktrace, old.solution, old.project);
                 INSERT INTO bugs_fts(rowid, title, error_message, stacktrace, solution, project)
                 VALUES (new.id, new.title, new.error_message, new.stacktrace, new.solution, new.project);
               END""",
            """CREATE TRIGGER IF NOT EXISTS commits_ai AFTER INSERT ON commits BEGIN
                 INSERT INTO commits_fts(rowid, message, branch, hash, project)
                 VALUES (new.id, new.message, new.branch, new.hash, new.project);
               END""",
            """CREATE TRIGGER IF NOT EXISTS commits_ad AFTER DELETE ON commits BEGIN
                 INSERT INTO commits_fts(commits_fts, rowid, message, branch, hash, project)
                 VALUES ('delete', old.id, old.message, old.branch, old.hash, old.project);
               END""",
            """CREATE TRIGGER IF NOT EXISTS commits_au AFTER UPDATE ON commits BEGIN
                 INSERT INTO commits_fts(commits_fts, rowid, message, branch, hash, project)
                 VALUES ('delete', old.id, old.message, old.branch, old.hash, old.project);
                 INSERT INTO commits_fts(rowid, message, branch, hash, project)
                 VALUES (new.id, new.message, new.branch, new.hash, new.project);
               END""",
        )
        synchronized(lock) {
            db().createStatement().use { s -> statements.forEach { s.execute(it) } }
            // Backfill FTS for existing rows (only if FTS is empty)
            db().createStatement().use { s ->
                val rs = s.executeQuery("SELECT COUNT(*) FROM bugs_fts")
                rs.next()
                if (rs.getInt(1) == 0) {
                    s.execute("INSERT INTO bugs_fts(rowid,title,error_message,stacktrace,solution,project) " +
                              "SELECT id,title,error_message,stacktrace,solution,project FROM bugs")
                }
                rs.close()
                val rs2 = s.executeQuery("SELECT COUNT(*) FROM commits_fts")
                rs2.next()
                if (rs2.getInt(1) == 0) {
                    s.execute("INSERT INTO commits_fts(rowid,message,branch,hash,project) " +
                              "SELECT id,message,branch,hash,project FROM commits")
                }
                rs2.close()
            }
        }
    }

    // ── WRITES ──────────────────────────────────────────────────────────────

    fun insertEvent(event: Event) = enqueue {
        db().prepareStatement(
            "INSERT INTO events(type, timestamp, project, metadata) VALUES(?,?,?,?)"
        ).use { ps ->
            ps.setString(1, event.type)
            ps.setLong(2, event.timestamp)
            ps.setString(3, event.project)
            ps.setString(4, gson.toJson(event.metadata))
            ps.executeUpdate()
        }
    }

    fun insertCommit(commit: CommitRecord) = enqueue {
        db().prepareStatement(
            """INSERT OR IGNORE INTO commits(hash, message, branch, project,
               files_changed, insertions, deletions, created_at) VALUES(?,?,?,?,?,?,?,?)"""
        ).use { ps ->
            ps.setString(1, commit.hash)
            ps.setString(2, commit.message)
            ps.setString(3, commit.branch)
            ps.setString(4, commit.project)
            ps.setInt(5, commit.filesChanged)
            ps.setInt(6, commit.insertions)
            ps.setInt(7, commit.deletions)
            ps.setLong(8, commit.createdAt)
            ps.executeUpdate()
        }
    }

    fun insertBug(bug: BugRecord) = enqueue {
        db().prepareStatement(
            """INSERT INTO bugs(title, error_message, stacktrace, related_files,
               project, created_at) VALUES(?,?,?,?,?,?)"""
        ).use { ps ->
            ps.setString(1, bug.title)
            ps.setString(2, bug.errorMessage)
            ps.setString(3, bug.stacktrace)
            ps.setString(4, gson.toJson(bug.relatedFiles))
            ps.setString(5, bug.project)
            ps.setLong(6, bug.createdAt)
            ps.executeUpdate()
        }
    }

    fun resolveBug(id: Long, solution: String) = enqueue {
        val now = System.currentTimeMillis()
        db().prepareStatement(
            "UPDATE bugs SET resolved=1, solution=?, resolved_at=? WHERE id=?"
        ).use { ps ->
            ps.setString(1, solution)
            ps.setLong(2, now)
            ps.setLong(3, id)
            ps.executeUpdate()
        }
    }

    fun upsertDailySummary(date: String, summary: String) = enqueue {
        val now = System.currentTimeMillis()
        db().prepareStatement(
            """INSERT INTO daily_summaries(date, summary, generated_at) VALUES(?,?,?)
               ON CONFLICT(date) DO UPDATE SET summary=excluded.summary,
                                              generated_at=excluded.generated_at"""
        ).use { ps ->
            ps.setString(1, date)
            ps.setString(2, summary)
            ps.setLong(3, now)
            ps.executeUpdate()
        }
    }

    // ── READS ───────────────────────────────────────────────────────────────

    private fun dayRange(date: String): Pair<Long, Long> {
        // date format: yyyy-MM-dd, interpreted as local midnight
        val fmt = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE
        val ld  = java.time.LocalDate.parse(date, fmt)
        val zone = java.time.ZoneId.systemDefault()
        val start = ld.atStartOfDay(zone).toInstant().toEpochMilli()
        return start to (start + 86_400_000L)
    }

    private val metaType = object : TypeToken<Map<String, Any?>>() {}.type

    fun queryEvents(date: String, project: String? = null): List<TimelineEvent> = synchronized(lock) {
        val (start, end) = dayRange(date)
        val out = mutableListOf<TimelineEvent>()
        db().prepareStatement(
            "SELECT id, type, timestamp, project, metadata FROM events " +
            "WHERE timestamp>=? AND timestamp<? AND (?3 IS NULL OR project=?3) " +
            "ORDER BY timestamp ASC"
        ).use { ps ->
            ps.setLong(1, start); ps.setLong(2, end)
            if (project.isNullOrBlank()) ps.setNull(3, java.sql.Types.VARCHAR)
            else                         ps.setString(3, project)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    val metaStr = rs.getString(5) ?: "{}"
                    val meta: Map<String, Any?> = try {
                        gson.fromJson(metaStr, metaType) ?: emptyMap()
                    } catch (_: Exception) { emptyMap() }
                    out += TimelineEvent(
                        id = rs.getLong(1),
                        type = rs.getString(2),
                        timestamp = rs.getLong(3),
                        project = rs.getString(4),
                        metadata = meta
                    )
                }
            }
        }
        out
    }

    fun queryBugs(
        search: String?,
        showResolved: Boolean,
        project: String? = null
    ): List<BugRow> = synchronized(lock) {
        val out = mutableListOf<BugRow>()
        val sql = """SELECT id, title, error_message, stacktrace, solution,
                            project, resolved, created_at, resolved_at
                     FROM bugs
                     WHERE (?1 IS NULL OR title LIKE '%' || ?1 || '%' OR error_message LIKE '%' || ?1 || '%')
                       AND (?2 = 1 OR resolved = 0)
                       AND (?3 IS NULL OR project = ?3)
                     ORDER BY created_at DESC"""
        db().prepareStatement(sql).use { ps ->
            if (search.isNullOrBlank()) ps.setNull(1, java.sql.Types.VARCHAR)
            else                        ps.setString(1, search.trim())
            ps.setInt(2, if (showResolved) 1 else 0)
            if (project.isNullOrBlank()) ps.setNull(3, java.sql.Types.VARCHAR)
            else                        ps.setString(3, project)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    out += BugRow(
                        id = rs.getLong(1),
                        title = rs.getString(2),
                        errorMessage = rs.getString(3),
                        stacktrace = rs.getString(4),
                        solution = rs.getString(5),
                        project = rs.getString(6),
                        resolved = rs.getInt(7) != 0,
                        createdAt = rs.getLong(8),
                        resolvedAt = rs.getLongOrNull(9)
                    )
                }
            }
        }
        out
    }

    fun queryCommits(date: String, project: String? = null): List<CommitRow> = synchronized(lock) {
        val (start, end) = dayRange(date)
        val out = mutableListOf<CommitRow>()
        db().prepareStatement(
            """SELECT id, hash, message, branch, project, files_changed,
                      insertions, deletions, created_at
               FROM commits WHERE created_at>=? AND created_at<?
                 AND (?3 IS NULL OR project=?3) ORDER BY created_at ASC"""
        ).use { ps ->
            ps.setLong(1, start); ps.setLong(2, end)
            if (project.isNullOrBlank()) ps.setNull(3, java.sql.Types.VARCHAR)
            else                         ps.setString(3, project)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    out += CommitRow(
                        id = rs.getLong(1),
                        hash = rs.getString(2),
                        message = rs.getString(3),
                        branch = rs.getString(4),
                        project = rs.getString(5),
                        filesChanged = rs.getInt(6),
                        insertions = rs.getInt(7),
                        deletions = rs.getInt(8),
                        createdAt = rs.getLong(9)
                    )
                }
            }
        }
        out
    }

    fun queryStats(date: String, project: String? = null): DailyStats = synchronized(lock) {
        val (start, end) = dayRange(date)
        fun count(sql: String): Long {
            db().prepareStatement(sql).use { ps ->
                ps.setLong(1, start); ps.setLong(2, end)
                if (project.isNullOrBlank()) ps.setNull(3, java.sql.Types.VARCHAR)
                else                         ps.setString(3, project)
                ps.executeQuery().use { rs -> return if (rs.next()) rs.getLong(1) else 0 }
            }
        }
        val pFilter = " AND (?3 IS NULL OR project=?3)"
        DailyStats(
            fileEdits      = count("SELECT COUNT(*) FROM events WHERE type='file_edit' AND timestamp>=? AND timestamp<?$pFilter").toInt(),
            uniqueFiles    = count("SELECT COUNT(DISTINCT json_extract(metadata,'$.file')) FROM events WHERE type='file_edit' AND timestamp>=? AND timestamp<?$pFilter").toInt(),
            debugSessions  = count("SELECT COUNT(*) FROM events WHERE type='debug_start' AND timestamp>=? AND timestamp<?$pFilter").toInt(),
            totalDebugMs   = count("SELECT COALESCE(SUM(json_extract(metadata,'$.duration_ms')),0) FROM events WHERE type='debug_stop' AND timestamp>=? AND timestamp<?$pFilter"),
            commits        = count("SELECT COUNT(*) FROM commits WHERE created_at>=? AND created_at<?$pFilter").toInt(),
            errors         = count("SELECT COUNT(*) FROM events WHERE type='error' AND timestamp>=? AND timestamp<?$pFilter").toInt(),
        )
    }

    /** Distinct project list (for filter dropdowns). */
    fun queryProjects(): List<String> = synchronized(lock) {
        val out = mutableListOf<String>()
        db().createStatement().use { s ->
            s.executeQuery(
                "SELECT DISTINCT project FROM events " +
                "WHERE project IS NOT NULL AND project<>'' ORDER BY project"
            ).use { rs -> while (rs.next()) out += rs.getString(1) }
        }
        out
    }

    /** Stats for a 7-day range starting at [startDate] (inclusive). */
    fun queryWeekStats(startDate: String): WeekStats = synchronized(lock) {
        val ld   = java.time.LocalDate.parse(startDate)
        val zone = java.time.ZoneId.systemDefault()
        val s = ld.atStartOfDay(zone).toInstant().toEpochMilli()
        val e = ld.plusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()

        fun count(sql: String): Long {
            db().prepareStatement(sql).use { ps ->
                ps.setLong(1, s); ps.setLong(2, e)
                ps.executeQuery().use { rs -> return if (rs.next()) rs.getLong(1) else 0 }
            }
        }

        val byDay = mutableMapOf<String, Int>()
        db().prepareStatement(
            "SELECT strftime('%Y-%m-%d', timestamp/1000, 'unixepoch', 'localtime') AS d, COUNT(*) " +
            "FROM events WHERE timestamp>=? AND timestamp<? GROUP BY d"
        ).use { ps ->
            ps.setLong(1, s); ps.setLong(2, e)
            ps.executeQuery().use { rs ->
                while (rs.next()) byDay[rs.getString(1)] = rs.getInt(2)
            }
        }

        // Top files (by edit count)
        val topFiles = mutableListOf<Pair<String, Int>>()
        db().prepareStatement(
            """SELECT json_extract(metadata,'$.file') AS f, COUNT(*) c FROM events
               WHERE type='file_edit' AND timestamp>=? AND timestamp<?
               GROUP BY f ORDER BY c DESC LIMIT 8"""
        ).use { ps ->
            ps.setLong(1, s); ps.setLong(2, e)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    val f = rs.getString(1) ?: continue
                    topFiles += f to rs.getInt(2)
                }
            }
        }

        // Top commits (by date desc, max 10)
        val topCommits = mutableListOf<CommitRow>()
        db().prepareStatement(
            """SELECT id, hash, message, branch, project, files_changed, insertions, deletions, created_at
               FROM commits WHERE created_at>=? AND created_at<? ORDER BY created_at DESC LIMIT 10"""
        ).use { ps ->
            ps.setLong(1, s); ps.setLong(2, e)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    topCommits += CommitRow(
                        id = rs.getLong(1), hash = rs.getString(2), message = rs.getString(3),
                        branch = rs.getString(4), project = rs.getString(5),
                        filesChanged = rs.getInt(6), insertions = rs.getInt(7),
                        deletions = rs.getInt(8), createdAt = rs.getLong(9)
                    )
                }
            }
        }

        // Top exceptions
        val topExceptions = mutableListOf<Pair<String, Int>>()
        db().prepareStatement(
            """SELECT json_extract(metadata,'$.exception') AS e, COUNT(*) c FROM events
               WHERE type='error' AND timestamp>=? AND timestamp<?
               GROUP BY e ORDER BY c DESC LIMIT 5"""
        ).use { ps ->
            ps.setLong(1, s); ps.setLong(2, e)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    val n = rs.getString(1) ?: continue
                    topExceptions += n.substringAfterLast('.') to rs.getInt(2)
                }
            }
        }

        WeekStats(
            startDate = startDate,
            endDate = ld.plusDays(6).toString(),
            fileEdits = count("SELECT COUNT(*) FROM events WHERE type='file_edit' AND timestamp>=? AND timestamp<?").toInt(),
            uniqueFiles = count("SELECT COUNT(DISTINCT json_extract(metadata,'$.file')) FROM events WHERE type='file_edit' AND timestamp>=? AND timestamp<?").toInt(),
            debugSessions = count("SELECT COUNT(*) FROM events WHERE type='debug_start' AND timestamp>=? AND timestamp<?").toInt(),
            totalDebugMs = count("SELECT COALESCE(SUM(json_extract(metadata,'$.duration_ms')),0) FROM events WHERE type='debug_stop' AND timestamp>=? AND timestamp<?"),
            commits = count("SELECT COUNT(*) FROM commits WHERE created_at>=? AND created_at<?").toInt(),
            errors = count("SELECT COUNT(*) FROM events WHERE type='error' AND timestamp>=? AND timestamp<?").toInt(),
            byDay = byDay,
            topFiles = topFiles,
            topCommits = topCommits,
            topExceptions = topExceptions
        )
    }

    /** FTS5-powered global search. Returns mixed bug/commit results. */
    fun searchAll(query: String, limit: Int = 50): List<SearchResult> = synchronized(lock) {
        if (query.isBlank()) return emptyList()
        val q = query.trim().replace("\"", "\"\"")
        val ftsQuery = "\"$q\" OR ${q.split(' ').filter { it.isNotBlank() }.joinToString(" ") { "$it*" }}"

        val out = mutableListOf<SearchResult>()

        // Bugs
        runCatching {
            db().prepareStatement(
                """SELECT b.id, b.title, b.error_message, b.solution, b.project,
                          b.resolved, b.created_at,
                          snippet(bugs_fts, -1, '⟪', '⟫', '...', 24)
                   FROM bugs_fts
                   JOIN bugs b ON b.id = bugs_fts.rowid
                   WHERE bugs_fts MATCH ?
                   ORDER BY rank LIMIT ?"""
            ).use { ps ->
                ps.setString(1, ftsQuery)
                ps.setInt(2, limit)
                ps.executeQuery().use { rs ->
                    while (rs.next()) {
                        out += SearchResult(
                            kind = "bug",
                            id = rs.getLong(1),
                            title = rs.getString(2),
                            snippet = rs.getString(8) ?: rs.getString(3) ?: "",
                            project = rs.getString(5),
                            timestamp = rs.getLong(7),
                            extra = mapOf(
                                "resolved" to (rs.getInt(6) != 0),
                                "solution" to (rs.getString(4) ?: "")
                            )
                        )
                    }
                }
            }
        }

        // Commits
        runCatching {
            db().prepareStatement(
                """SELECT c.id, c.hash, c.message, c.branch, c.project, c.created_at,
                          snippet(commits_fts, -1, '⟪', '⟫', '...', 24)
                   FROM commits_fts
                   JOIN commits c ON c.id = commits_fts.rowid
                   WHERE commits_fts MATCH ?
                   ORDER BY rank LIMIT ?"""
            ).use { ps ->
                ps.setString(1, ftsQuery)
                ps.setInt(2, limit)
                ps.executeQuery().use { rs ->
                    while (rs.next()) {
                        out += SearchResult(
                            kind = "commit",
                            id = rs.getLong(1),
                            title = rs.getString(3),
                            snippet = rs.getString(7) ?: rs.getString(3) ?: "",
                            project = rs.getString(5),
                            timestamp = rs.getLong(6),
                            extra = mapOf(
                                "hash" to (rs.getString(2) ?: ""),
                                "branch" to (rs.getString(4) ?: "")
                            )
                        )
                    }
                }
            }
        }

        // Sort by timestamp desc
        out.sortByDescending { it.timestamp }
        out.take(limit)
    }

    // ── MAINTENANCE ─────────────────────────────────────────────────────────

    /** Delete rows older than [days]. Returns total rows deleted across tables.
     *  Auto-repairs FTS index if a delete fails due to FTS corruption. */
    fun purgeOlderThan(days: Int): Int = synchronized(lock) {
        if (days <= 0) return 0
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        var deleted = 0

        fun runDelete(sql: String) {
            try {
                db().prepareStatement(sql).use { ps ->
                    ps.setLong(1, cutoff); deleted += ps.executeUpdate()
                }
            } catch (e: java.sql.SQLException) {
                if (e.message?.contains("CORRUPT_VTAB", ignoreCase = true) == true ||
                    e.message?.contains("malformed", ignoreCase = true) == true) {
                    log.warn("FTS corruption while purging; repairing and retrying once. ${e.message}")
                    repairFtsInternal()
                    db().prepareStatement(sql).use { ps ->
                        ps.setLong(1, cutoff); deleted += ps.executeUpdate()
                    }
                } else throw e
            }
        }

        runDelete("DELETE FROM events        WHERE timestamp     < ?")
        runDelete("DELETE FROM file_changes  WHERE start_time    < ?")
        runDelete("DELETE FROM commits       WHERE created_at    < ?")
        runDelete("DELETE FROM bugs          WHERE created_at    < ?")
        runDelete("DELETE FROM daily_summaries WHERE generated_at < ?")
        deleted
    }

    /** Truncate every table. Bypasses FTS triggers (which could be corrupted)
     *  by dropping FTS tables + triggers first, then re-creating them via
     *  [initSchema]. */
    fun purgeAll(): Int = synchronized(lock) {
        dropFtsObjects()  // remove triggers + FTS virtual tables — DELETEs become trigger-free

        var deleted = 0
        listOf("events", "file_changes", "commits", "bugs", "daily_summaries").forEach { t ->
            try {
                db().createStatement().use { s -> deleted += s.executeUpdate("DELETE FROM $t") }
            } catch (e: Exception) {
                log.warn("Failed to truncate '$t': ${e.message}")
            }
        }

        initSchema()  // re-creates FTS virtual tables + triggers (CREATE IF NOT EXISTS, idempotent)
        deleted
    }

    /** Rebuild FTS5 shadow tables from scratch. Use when search reports
     *  `SQLITE_CORRUPT_VTAB`. Safe to call any time. */
    fun repairFts() = synchronized(lock) {
        repairFtsInternal()
    }

    private fun repairFtsInternal() {
        dropFtsObjects()
        initSchema()  // re-creates + backfills from base tables (bugs/commits still intact)
    }

    private fun dropFtsObjects() {
        val triggers = listOf(
            "bugs_ai", "bugs_ad", "bugs_au",
            "commits_ai", "commits_ad", "commits_au",
        )
        val ftsTables = listOf("bugs_fts", "commits_fts")

        // Triggers reference FTS tables — drop triggers first to avoid cascade errors
        triggers.forEach { t ->
            runCatching { db().createStatement().use { it.execute("DROP TRIGGER IF EXISTS $t") } }
                .onFailure { log.warn("DROP TRIGGER $t failed: ${it.message}") }
        }
        ftsTables.forEach { t ->
            runCatching { db().createStatement().use { it.execute("DROP TABLE IF EXISTS $t") } }
                .onFailure { log.warn("DROP TABLE $t failed: ${it.message}") }
        }
    }

    /** Rebuild the database file to reclaim free pages. */
    fun vacuum() = synchronized(lock) {
        db().createStatement().use { s -> s.execute("VACUUM") }
    }

    /** Disk footprint: main db + WAL + shm files. */
    fun dbSizeBytes(): Long {
        val main = File(dbPath)
        val wal  = File("$dbPath-wal")
        val shm  = File("$dbPath-shm")
        return listOf(main, wal, shm).sumOf { if (it.exists()) it.length() else 0L }
    }

    fun dbPath(): String = dbPath

    fun queryDailySummary(date: String): DailySummary? = synchronized(lock) {
        db().prepareStatement(
            "SELECT date, summary, generated_at FROM daily_summaries WHERE date=?"
        ).use { ps ->
            ps.setString(1, date)
            ps.executeQuery().use { rs ->
                return if (rs.next())
                    DailySummary(rs.getString(1), rs.getString(2), rs.getLong(3))
                else null
            }
        }
    }
}

private fun ResultSet.getLongOrNull(idx: Int): Long? {
    val v = getLong(idx); return if (wasNull()) null else v
}
