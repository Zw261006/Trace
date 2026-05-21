<div align="center">

![Kotlin](https://img.shields.io/badge/Kotlin-1.9.21-7F52FF?logo=kotlin&logoColor=white)
![Platform](https://img.shields.io/badge/Platform-IntelliJ-087CFA?logo=intellijidea&logoColor=white)
![Java](https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white)
![License](https://img.shields.io/badge/License-MIT-green)
![SQLite](https://img.shields.io/badge/SQLite-WAL-003B57?logo=sqlite&logoColor=white)

<br>

<pre>
 _____                _
|_   _| __ __ _  ___ | | ___
  | || '__/ _` |/ _ \| |/ _ \
  | || | | (_| |  __/| |  __/
  |_||_|  \__,_|\___||_|\___|
</pre>

### your IDE, traced — privately, locally, beautifully

</div>

---

## 这是什么 / What is Trace

**Trace** 是一个静默运行的 IntelliJ 平台插件，在后台忠实地记录你在 IDE 中的每一个动作——编辑了哪些文件、运行了几次测试、提交了什么代码、遇到了哪些错误。所有数据安静地存储在本地 `~/.trace/trace.db` 中，由你完全掌控，完全离线。

*Your IDE's black box — quietly recording every edit, run, commit, and error. Search, review, and export your development history whenever you need it. All data stays local. No network calls. Fully yours.*

---

### 功能 / Features

| | | | |
|---|---|---|---|
| **📝 文件编辑**<br>*File Edits*<br><sup>25+ 文件类型，可配置防抖<br>按字符数聚合</sup> | **▶️ 运行/调试**<br>*Run & Debug*<br><sup>启动 / 结束 / 耗时<br>全记录</sup> | **🔀 Git 提交**<br>*Git Commits*<br><sup>监听 COMMIT_EDITMSG<br>自动解析详情</sup> | **🐛 错误收集**<br>*Error Tracking*<br><sup>控制台模式匹配<br>自动去重</sup> |
| **📦 补丁应用**<br>*Patch Apply*<br><sup>检测 Apply Patch 操作<br>归拢 VFS 变更</sup> | **🔍 全文搜索**<br>*FTS5 Search*<br><sup>覆盖 Bugs + Commits<br>关键词高亮</sup> | **📊 Excel 导出**<br>*Excel Export*<br><sup>多 Sheet xlsx<br>一键导出</sup> | **🤖 AI 报告**<br>*AI Reports*<br><sup>Ollama / OpenAI / DeepSeek / Claude<br>日报/周报</sup> |
| **⚙️ 设置页**<br>*Settings Tab*<br><sup>采集开关、时间参数<br>提供方切换</sup> | **🚫 排除规则**<br>*Exclude Rules*<br><sup>项目名 + 路径 glob<br>默认排除 .idea/.vscode/...</sup> | **🗑️ 数据保留**<br>*Retention*<br><sup>按天清理、VACUUM<br>FTS 索引修复</sup> | **🔐 凭证加密**<br>*Secret Storage*<br><sup>API Key 走 PasswordSafe<br>不存明文</sup> |

---

## 界面 / UI

右侧工具窗口，五个标签页 / Right-side tool window with five tabs:

```
┌────────────────────────────────────────────────────────────────────┐
│  📅 时间线  │  🐛 Bugs  │  🔍 搜索  │  📊 报告  │  ⚙️ 设置        │
├────────────────────────────────────────────────────────────────────┤
│                                                          │
│  ▎09:00 — 10:00                                         │
│  ▎  📝 编辑 UserService.kt              +342 chars      │
│  ▎  📝 编辑 LoginController.kt          +128 chars      │
│  ▎  ▶️ 运行 UserServiceTest               2.3s  ✅       │
│  ▎10:00 — 11:00                                         │
│  ▎  🔀 提交 "fix: login race"        3 files  +12 -5    │
│  ▎  🐛 NullPointerException         ConsoleUtils:142    │
│  ▎  📦 应用 "upstream-142.patch"        7 files         │
│  ▎...                                                    │
│                                                          │
└──────────────────────────────────────────────────────────┘
```

---

## 架构 / Architecture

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

| 设计原则 | |
|---|---|
| **EDT 纪律** / *EDT Discipline* | Listener 回调只快照轻量字段，重活交给 `executeOnPooledThread` |
| **线程模型** / *Thread Model* | 单守护线程消费 `LinkedBlockingQueue`；读写共享 `synchronized` 锁 |
| **数据安全** / *Data Safety* | WAL 模式 + `synchronous=NORMAL`，兼顾写入性能与崩溃恢复 |

---

## 技术栈 / Tech Stack

| 层级 | 技术 |
|------|------|
| 语言 / Language | Kotlin 1.9.21 / Java 17 |
| 平台 / Platform | IntelliJ IDEA Community 2023.3+ (`sinceBuild=233`) |
| 存储 / Storage | `org.xerial:sqlite-jdbc:3.44.1.0` + FTS5 全文索引 |
| 序列化 / Serialization | `com.google.code.gson:gson:2.10.1` |
| 导出 / Export | `org.dhatim:fastexcel:0.18.4` |
| AI（可选 / optional）| Ollama（本地）/ OpenAI / DeepSeek / Claude，统一在设置页切换 |
| 凭证 / Secrets | IDE `PasswordSafe`（OS Keychain / KWallet / 加密文件） |

---

## 设置 / Settings

两种入口 / Two entry points：

- **工具窗 Settings 标签 / Tool window's Settings tab**（推荐 / recommended）
- **菜单 / Menu**：`File → Settings → Tools → Trace`

可调项 / Configurable：

| 分组 / Group | 内容 / What |
|---|---|
| **AI** | 提供方 (Ollama / OpenAI / DeepSeek / Claude)、Base URL、模型、API Key |
| **采集开关** | 五个 listener 各自可关 (文件编辑 / 运行调试 / Git / Patch / Console 异常) |
| **时间参数** | 文件编辑去抖、工具窗刷新间隔 |
| **排除规则** | 项目名黑名单 + 路径 glob（默认包含 `.idea` / `.vscode` / `.claude` / `node_modules` / `build` / `target` / `__pycache__` 等） |
| **数据保留** | 按天清理、自动清理开关、VACUUM 压缩、FTS 索引修复、一键清空 |

## 隐私与安全 / Privacy & Security

- **零网络** — 没有遥测，没有云同步。除非你显式选择 OpenAI / DeepSeek / Claude 之一并填 key，否则插件不发任何外部请求
- **数据本地** — 全部 SQLite 文件在 `~/.trace/trace.db`，可随时 `rm` 或 `sqlite3` 检视
- **API Key 加密** — 走 IDE 的 `PasswordSafe`，从不写入 `trace.xml`；早期版本明文存储的 key 会在升级时自动迁移并清空 XML 字段

---

## 快速开始 / Quick Start

**前置要求 / Prerequisites：** JDK 17+、Gradle 8.6+、IntelliJ IDEA Community 2023.3+

```bash
# 在 IDE 沙箱中运行
gradle runIde

# 编译
gradle build

# 打包为插件 zip
gradle buildPlugin
# → build/distributions/trace-plugin-1.0.0.zip

# 兼容性校验
gradle verifyPlugin
```

**安装到 IDE / Install into IDE：**

`Settings → Plugins → ⚙️ → Install Plugin from Disk...` → 选择 zip → 重启

**查看数据 / View your data：**

```bash
sqlite3 ~/.trace/trace.db ".tables"
sqlite3 ~/.trace/trace.db "SELECT * FROM events ORDER BY timestamp DESC LIMIT 20"
```

---

## 项目结构 / Project Structure

```
src/main/
├── kotlin/com/trace/
│   ├── TracePlugin.kt                 插件入口 (ProjectActivity)
│   ├── ai/
│   │   ├── AiClient.kt                顶层派发 + prompt 构建
│   │   ├── OllamaClient.kt            Ollama 本地客户端
│   │   ├── OpenAiCompatibleClient.kt  OpenAI / DeepSeek 共用
│   │   └── ClaudeClient.kt            Anthropic /v1/messages
│   ├── listeners/
│   │   ├── FileEditListener.kt        文件编辑监听
│   │   ├── RunDebugListener.kt        运行/调试监听
│   │   ├── GitCommitListener.kt       Git 提交监听
│   │   ├── PatchListener.kt           补丁应用监听
│   │   └── ErrorConsoleFilter.kt      控制台错误过滤
│   ├── models/
│   │   └── EventModels.kt             数据模型（写入 + 读取）
│   ├── services/
│   │   ├── DatabaseService.kt         SQLite + FTS5 + 维护 API
│   │   ├── EventService.kt            事件记录 API
│   │   └── ExportService.kt           Excel 导出
│   ├── settings/
│   │   ├── TraceSettings.kt           PersistentStateComponent
│   │   ├── TraceConfigurable.kt       Settings 表单（5 个分组）
│   │   ├── TraceFilter.kt             glob → regex 排除匹配
│   │   └── TraceSecrets.kt            PasswordSafe API key
│   └── ui/
│       ├── TraceToolWindowFactory.kt  工具窗口入口
│       ├── TimelinePanel.kt           时间线面板
│       ├── BugsPanel.kt               Bug 面板
│       ├── SearchPanel.kt             搜索面板
│       ├── ReportsPanel.kt            报告面板
│       ├── SettingsPanel.kt           设置 Tab 容器
│       ├── ExportAction.kt            导出工具
│       └── UiKit.kt                   颜色 / 图标 / 格式化
└── resources/META-INF/
    └── plugin.xml                     插件描述文件
```

---

## 许可证 / License

[**MIT**](LICENSE) — 自由使用、修改、分发 / use, modify, and distribute freely.

---

<br>

<div align="center">
  <sub>built for developers who want to understand their own rhythm</sub>
  <br><br>
  <sub>Kotlin · IntelliJ Platform SDK · SQLite · Ollama / OpenAI / DeepSeek / Claude</sub>
</div>
