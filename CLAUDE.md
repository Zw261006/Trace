# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

IntelliJ Platform plugin ("Trace") that records local developer activity — file edits, run/debug sessions, git commits, applied patches, and console errors — into a SQLite database at `~/.trace/trace.db`. UI is a right-anchored tool window with five tabs (Timeline / Bugs / Search / Reports / Settings) and Excel export.

- Target IDE: IntelliJ IDEA Community 2023.3 (`sinceBuild=233`, `untilBuild=251.*`)
- Language: Kotlin 1.9 / Java 17
- Build: Gradle Kotlin DSL, `org.jetbrains.intellij` 1.17.4
- Plugin id: `com.trace.plugin`, no inter-plugin dependencies (only `com.intellij.modules.platform`)

## Commands

The Gradle wrapper script (`gradlew`/`gradlew.bat`) is **not committed** — only `gradle/wrapper/gradle-wrapper.properties` is. Use a locally installed Gradle (the wrapper props target 8.6) or generate the wrapper once with `gradle wrapper`.

- `gradle runIde` — launch a sandbox IDE with the plugin loaded (sandbox lives at `build/idea-sandbox/`)
- `gradle buildPlugin` — produce installable zip at `build/distributions/trace-plugin-<version>.zip`
- `gradle verifyPlugin` — IntelliJ plugin compatibility check
- `gradle build` — compile + assemble (no test sources exist yet)

There is no test source set; do not run `gradle test` expecting results.

## Architecture

### Data flow

```
Listeners (EDT)  ──►  EventService  ──►  DatabaseService.enqueue { … }
                                                │
                                                ▼
                                       single writer thread
                                       (Trace-DB-Writer)
                                                │
                                                ▼
                                       SQLite WAL  ~/.trace/trace.db
```

All writes go through a `LinkedBlockingQueue<() -> Unit>` consumed by one dedicated daemon thread. Reads are synchronous but share the same `synchronized(lock)` mutex as the writer, so JDBC connection access is serialized. The connection uses `PRAGMA journal_mode=WAL`, `synchronous=NORMAL`, `busy_timeout=5000`. See [DatabaseService.kt](src/main/kotlin/com/trace/services/DatabaseService.kt).

### EDT discipline

The plugin runs inside the IntelliJ Platform, so listener callbacks fire on the EDT. The codebase consistently follows two rules:

1. **In listener `after()` / `processStarted()` callbacks, snapshot only cheap event fields (`e.path`, `e.oldLength`, etc.) — never touch VFS, project services, or `ProjectManager` synchronously.**
2. **Move all real work to `ApplicationManager.getApplication().executeOnPooledThread { … }`, then back to `invokeLater { … }` for UI updates.**

See [FileEditListener.kt](src/main/kotlin/com/trace/listeners/FileEditListener.kt) and [GitCommitListener.kt](src/main/kotlin/com/trace/listeners/GitCommitListener.kt) as the canonical examples. When adding a new listener, mirror this two-step pattern.

### Listener wiring

Listeners are declared in [plugin.xml](src/main/resources/META-INF/plugin.xml):

- `FileEditListener` + `PatchVfsListener` — both subscribe to `BulkFileListener`. `FileEditListener` debounces per-file edits via `Timer(true)` (5 s) and aggregates char delta from `newLength - oldLength`. `PatchVfsListener` only collects when `PatchActionListener` has opened a 10 s session (cheap atomic check), so it has zero cost otherwise.
- `RunDebugListener` — `ExecutionListener` for run/debug start/stop with duration computed via `startTimes` map keyed by `"$project::$config::$executorId"`.
- `PatchActionListener` — `AnActionListener` that opens a patch session when an action id matches `applypatch` (case-insensitive); paired with `PatchVfsListener` to bundle the resulting VFS changes into a single `patch_applied` event.
- `ErrorConsoleFilter` (via `ErrorConsoleFilterProvider`) — regex-scans console output for `*Exception/*Error: msg`, deduplicates via a 30-entry recent set, and records a `BugRecord` + `error` event.
- `GitCommitListener` — invoked by `TracePlugin` (a `ProjectActivity`) per project at startup. Adds `<project>/.git` to LocalFileSystem watch list, listens for `COMMIT_EDITMSG` changes, then shells out to `git log -1 --format=%H%n%s%n%D --numstat` to read the actual commit. Self-registers a `VFS_CHANGES` subscriber per project.

### Schema (SQLite)

Created idempotently in `DatabaseService.initSchema()`. Tables: `events`, `file_changes` (currently unused for writes), `commits`, `bugs`, `daily_summaries`. Plus FTS5 virtual tables `bugs_fts` and `commits_fts` with `AFTER INSERT/UPDATE/DELETE` triggers keeping them in sync, and a one-time backfill on startup if FTS is empty.

When adding a column to `bugs` or `commits`, also update the FTS virtual table column list **and** all three triggers (`*_ai`, `*_ad`, `*_au`) — they enumerate columns explicitly.

### Domain types

[EventModels.kt](src/main/kotlin/com/trace/models/EventModels.kt) splits **write models** (`Event`, `CommitRecord`, `BugRecord`, `FileChangeRecord`) from **read models** (`TimelineEvent`, `BugRow`, `CommitRow`, `DailyStats`, `WeekStats`, `DailySummary`, `SearchResult`). `Event.metadata` is `Map<String, Any?>` serialized as JSON via Gson; query code reads it back with `json_extract(metadata, '$.field')` directly in SQL.

### UI

[TraceToolWindowFactory.kt](src/main/kotlin/com/trace/ui/TraceToolWindowFactory.kt) hosts a `JBTabbedPane` with five panels (Timeline / Bugs / Search / Reports / Settings). Each panel follows the same lifecycle:

- Background reload via `executeOnPooledThread { db.query…() }` → `invokeLater { rebuild Swing tree }`
- Auto-refresh `Timer(30_000)` started/stopped via `HierarchyEvent.SHOWING_CHANGED` so panels don't tick while hidden
- Project filter dropdown populated from `db.queryProjects()` (`ALL_PROJECTS = "全部项目"` as the sentinel)
- Excel export goes through `ExportAction.saveAndExport(parent, defaultName) { file -> ExportAction.export().exportX(file, …) }`

[UiKit.kt](src/main/kotlin/com/trace/ui/UiKit.kt) is the single source of truth for event type → color/icon/description. Adding a new event `type` string means updating `EVENT_COLORS`, `EVENT_ICONS`, and `describeEvent()`.

### AI integration

[AiClient.kt](src/main/kotlin/com/trace/ai/AiClient.kt) dispatches to four providers (Ollama / OpenAI / DeepSeek / Claude) based on `TraceSettings.aiProvider`. URL, model, and credentials come from Settings or `TraceSecrets` (PasswordSafe). Prompt is built via `AiClient.buildPrompt()`. Individual client implementations:
- [OllamaClient.kt](src/main/kotlin/com/trace/ai/OllamaClient.kt) — POST `/api/generate`
- [OpenAiCompatibleClient.kt](src/main/kotlin/com/trace/ai/OpenAiCompatibleClient.kt) — POST `/chat/completions` (used by both OpenAI and DeepSeek)
- [ClaudeClient.kt](src/main/kotlin/com/trace/ai/ClaudeClient.kt) — POST `/v1/messages`

The Reports panel has a fallback "📋 模板生成" path that renders day/week summaries from SQL aggregates without any network call.

### Export

[ExportService.kt](src/main/kotlin/com/trace/services/ExportService.kt) uses `org.dhatim:fastexcel` to write multi-sheet xlsx (`概览` / `事件时间线` / `Bugs` / `Commits`). It's registered as an application service alongside `DatabaseService` and `EventService`.

## UI text

All user-visible strings in panels are Chinese (`加载中...`, `还没有 bug 记录`, etc.). Keep new UI text in Chinese to stay consistent with existing panels.
