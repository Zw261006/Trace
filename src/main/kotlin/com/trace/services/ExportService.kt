package com.trace.services

import com.google.gson.Gson
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.trace.models.BugRow
import com.trace.models.CommitRow
import com.trace.models.TimelineEvent
import com.trace.ui.UiKit
import org.dhatim.fastexcel.Workbook
import org.dhatim.fastexcel.Worksheet
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Excel (xlsx) exporter using fastexcel-writer.
 *
 * Files produced are valid OOXML xlsx, openable in Excel / WPS / LibreOffice / Numbers.
 */
@Service
class ExportService {

    private val gson = Gson()

    // DateTimeFormatter is immutable + thread-safe (unlike SimpleDateFormat)
    private val fullFmt = DateTimeFormatter
        .ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
        .withZone(ZoneId.systemDefault())

    /** Export the entire day (events + bugs that day + commits that day) into one xlsx. */
    fun exportDay(file: File, date: String) {
        val db = service<DatabaseService>()
        val events  = db.queryEvents(date)
        val commits = db.queryCommits(date)
        val bugs    = db.queryBugs(null, true).filter { sameDay(it.createdAt, date) }
        val stats   = db.queryStats(date)

        FileOutputStream(file).use { fos ->
            Workbook(fos, "Trace", "1.0").use { wb ->
                writeSummarySheet(wb.newWorksheet("概览"), date, stats)
                writeEventsSheet(wb.newWorksheet("事件时间线"), events)
                writeBugsSheet(wb.newWorksheet("Bugs"), bugs)
                writeCommitsSheet(wb.newWorksheet("Commits"), commits)
            }
        }
    }

    /** Export only events for a given date. */
    fun exportEvents(file: File, date: String) {
        val events = service<DatabaseService>().queryEvents(date)
        FileOutputStream(file).use { fos ->
            Workbook(fos, "Trace", "1.0").use { wb ->
                writeEventsSheet(wb.newWorksheet("Events $date"), events)
            }
        }
    }

    /** Export bugs filtered by query / resolved flag (current Bugs panel view). */
    fun exportBugs(file: File, query: String?, showResolved: Boolean) {
        val bugs = service<DatabaseService>().queryBugs(query, showResolved)
        FileOutputStream(file).use { fos ->
            Workbook(fos, "Trace", "1.0").use { wb ->
                writeBugsSheet(wb.newWorksheet("Bugs"), bugs)
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────────

    private fun writeSummarySheet(s: Worksheet, date: String, stats: com.trace.models.DailyStats) {
        // Title row
        s.value(0, 0, "Trace 开发日报 — $date")
        s.style(0, 0).bold().fontSize(14).set()
        s.range(0, 0, 0, 1).merge()

        s.value(2, 0, "生成时间")
        s.value(2, 1, fullFmt.format(Instant.now()))

        val rows = listOf(
            "文件编辑次数"  to stats.fileEdits,
            "涉及文件数"    to stats.uniqueFiles,
            "Debug 会话数"  to stats.debugSessions,
            "Debug 总时长 (秒)" to (stats.totalDebugMs / 1000),
            "Commit 数"     to stats.commits,
            "异常数"        to stats.errors,
        )
        s.value(4, 0, "指标"); s.value(4, 1, "数值")
        s.range(4, 0, 4, 1).style().bold().fillColor("F3F4F6").set()
        rows.forEachIndexed { i, (k, v) ->
            s.value(5 + i, 0, k)
            s.value(5 + i, 1, v.toLong())
        }

        s.width(0, 24.0)
        s.width(1, 22.0)
    }

    private fun writeEventsSheet(s: Worksheet, events: List<TimelineEvent>) {
        val headers = listOf("时间", "类型", "项目", "描述", "原始元数据")
        writeHeaderRow(s, headers)

        events.forEachIndexed { i, e ->
            val r = i + 1
            s.value(r, 0, fullFmt.format(Instant.ofEpochMilli(e.timestamp)))
            s.value(r, 1, e.type)
            s.value(r, 2, e.project)
            s.value(r, 3, UiKit.describeEvent(e.type, e.metadata))
            s.value(r, 4, gson.toJson(e.metadata).take(500))
        }

        autoSize(s, listOf(20.0, 12.0, 18.0, 50.0, 60.0))
    }

    private fun writeBugsSheet(s: Worksheet, bugs: List<BugRow>) {
        val headers = listOf(
            "记录时间", "状态", "项目", "标题",
            "错误信息", "堆栈 (前 500 字)", "解决方案", "解决时间"
        )
        writeHeaderRow(s, headers)

        bugs.forEachIndexed { i, b ->
            val r = i + 1
            s.value(r, 0, fullFmt.format(Instant.ofEpochMilli(b.createdAt)))
            s.value(r, 1, if (b.resolved) "resolved" else "open")
            s.value(r, 2, b.project)
            s.value(r, 3, b.title)
            s.value(r, 4, (b.errorMessage ?: "").take(500))
            s.value(r, 5, (b.stacktrace  ?: "").take(500))
            s.value(r, 6, b.solution ?: "")
            s.value(r, 7, b.resolvedAt?.let { fullFmt.format(Instant.ofEpochMilli(it)) } ?: "")
        }

        autoSize(s, listOf(20.0, 10.0, 18.0, 40.0, 40.0, 60.0, 30.0, 20.0))
    }

    private fun writeCommitsSheet(s: Worksheet, commits: List<CommitRow>) {
        val headers = listOf(
            "提交时间", "项目", "分支", "Hash",
            "Message", "文件数", "+", "-"
        )
        writeHeaderRow(s, headers)

        commits.forEachIndexed { i, c ->
            val r = i + 1
            s.value(r, 0, fullFmt.format(Instant.ofEpochMilli(c.createdAt)))
            s.value(r, 1, c.project)
            s.value(r, 2, c.branch ?: "")
            s.value(r, 3, c.hash.take(10))
            s.value(r, 4, c.message)
            s.value(r, 5, c.filesChanged.toLong())
            s.value(r, 6, c.insertions.toLong())
            s.value(r, 7, c.deletions.toLong())
        }

        autoSize(s, listOf(20.0, 18.0, 14.0, 12.0, 40.0, 8.0, 8.0, 8.0))
    }

    private fun writeHeaderRow(s: Worksheet, headers: List<String>) {
        headers.forEachIndexed { i, h -> s.value(0, i, h) }
        s.range(0, 0, 0, headers.size - 1).style()
            .bold().fillColor("F3F4F6")
            .borderStyle("thin").borderColor("D1D5DB")
            .set()
    }

    private fun autoSize(s: Worksheet, widths: List<Double>) {
        widths.forEachIndexed { i, w -> s.width(i, w) }
    }

    private val dateFmt = DateTimeFormatter
        .ofPattern("yyyy-MM-dd", Locale.ROOT)
        .withZone(ZoneId.systemDefault())

    private fun sameDay(ts: Long, dateIso: String): Boolean =
        dateFmt.format(Instant.ofEpochMilli(ts)) == dateIso
}
