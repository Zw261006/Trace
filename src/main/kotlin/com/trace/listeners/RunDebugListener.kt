package com.trace.listeners

import com.intellij.execution.ExecutionListener
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.components.service
import com.trace.services.EventService
import com.trace.settings.TraceFilter
import com.trace.settings.TraceSettings
import java.util.concurrent.ConcurrentHashMap

class RunDebugListener : ExecutionListener {
    private val eventService = service<EventService>()
    private val startTimes = ConcurrentHashMap<String, Long>()

    override fun processStarted(
        executorId: String,
        env: ExecutionEnvironment,
        handler: ProcessHandler
    ) {
        if (!TraceSettings.get().captureRunDebug) return
        val configName = env.runProfile?.name ?: "unknown"
        val project    = env.project.name
        if (TraceFilter.isExcludedProject(project)) return
        val isDebug    = executorId.contains("Debug", ignoreCase = true)
        val key        = "$project::$configName::$executorId"

        startTimes[key] = System.currentTimeMillis()
        eventService.recordRunStart(configName, project, isDebug)
    }

    override fun processTerminated(
        executorId: String,
        env: ExecutionEnvironment,
        handler: ProcessHandler,
        exitCode: Int
    ) {
        if (!TraceSettings.get().captureRunDebug) {
            startTimes.remove("${env.project.name}::${env.runProfile?.name ?: "unknown"}::$executorId")
            return
        }
        val configName = env.runProfile?.name ?: "unknown"
        val project    = env.project.name
        if (TraceFilter.isExcludedProject(project)) {
            startTimes.remove("$project::$configName::$executorId")
            return
        }
        val isDebug    = executorId.contains("Debug", ignoreCase = true)
        val key        = "$project::$configName::$executorId"

        val duration = System.currentTimeMillis() - (startTimes.remove(key) ?: System.currentTimeMillis())
        eventService.recordRunStop(configName, project, isDebug, duration)
    }
}
