package com.trace.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.XmlSerializerUtil

@Service(Service.Level.APP)
@State(
    name = "TraceSettings",
    storages = [Storage("trace.xml")]
)
class TraceSettings : PersistentStateComponent<TraceSettings.State> {

    data class State(
        // AI 提供方："ollama" | "openai" | "deepseek" | "claude"
        var aiProvider: String = "ollama",

        var ollamaUrl: String = "http://localhost:11434",
        var ollamaModel: String = "qwen2.5:7b",

        var openaiBaseUrl: String = "https://api.openai.com/v1",
        var openaiApiKey: String = "",
        var openaiModel: String = "gpt-4o-mini",

        var deepseekBaseUrl: String = "https://api.deepseek.com",
        var deepseekApiKey: String = "",
        var deepseekModel: String = "deepseek-v4-flash",

        var claudeBaseUrl: String = "https://api.anthropic.com",
        var claudeApiKey: String = "",
        var claudeModel: String = "claude-haiku-4-5",

        var captureFileEdits: Boolean = true,
        var captureRunDebug: Boolean = true,
        var captureGitCommits: Boolean = true,
        var capturePatches: Boolean = true,
        var captureErrors: Boolean = true,

        var fileEditDebounceMs: Int = 5_000,
        var uiRefreshIntervalMs: Int = 30_000,

        var retentionDays: Int = 0,                 // 0 = 不限制
        var autoCleanupOnStartup: Boolean = false,

        var excludedProjects: MutableList<String> = mutableListOf(),
        var excludedPathPatterns: MutableList<String> = DEFAULT_EXCLUDED_PATHS.toMutableList(),
    )

    private var state = State()

    override fun getState(): State = state

    override fun loadState(s: State) {
        XmlSerializerUtil.copyBean(s, state)
        migratePlainTextKeysIfAny()
    }

    /**
     * Pre-1.0 builds persisted API keys in plain XML. Move any such keys
     * into [TraceSecrets] (PasswordSafe) and clear them from state — on
     * next save the XML no longer contains them.
     */
    private fun migratePlainTextKeysIfAny() {
        if (state.openaiApiKey.isNotEmpty()) {
            TraceSecrets.set("openai", state.openaiApiKey)
            state.openaiApiKey = ""
        }
        if (state.deepseekApiKey.isNotEmpty()) {
            TraceSecrets.set("deepseek", state.deepseekApiKey)
            state.deepseekApiKey = ""
        }
        if (state.claudeApiKey.isNotEmpty()) {
            TraceSecrets.set("claude", state.claudeApiKey)
            state.claudeApiKey = ""
        }
    }

    companion object {
        fun get(): State =
            ApplicationManager.getApplication().getService(TraceSettings::class.java).state

        /** Editor / IDE / build artifact directories that should not be tracked. */
        val DEFAULT_EXCLUDED_PATHS: List<String> = listOf(
            // 编辑器 / IDE 配置
            "*/.idea/*",
            "*/.vscode/*",
            "*/.claude/*",
            "*/.cursor/*",
            "*/.fleet/*",
            "*/.vs/*",
            // 版本控制
            "*/.git/*",
            "*/.hg/*",
            "*/.svn/*",
            // 构建产物 / 缓存
            "*/.gradle/*",
            "*/.mvn/*",
            "*/build/*",
            "*/target/*",
            "*/out/*",
            "*/dist/*",
            "*/bin/*",
            // 包管理
            "*/node_modules/*",
            "*/.pnpm-store/*",
            "*/vendor/*",
            // 前端框架
            "*/.next/*",
            "*/.nuxt/*",
            "*/.svelte-kit/*",
            // Python
            "*/__pycache__/*",
            "*/.venv/*",
            "*/venv/*",
            "*/.pytest_cache/*",
            "*/.mypy_cache/*",
            // 杂项
            "*/.DS_Store",
            "*/.tox/*",
        )
    }
}
