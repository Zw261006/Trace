package com.trace

import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.trace.listeners.GitCommitListener

class TracePlugin : ProjectActivity, DumbAware {
    override suspend fun execute(project: Project) {
        GitCommitListener().runActivity(project)
    }
}
