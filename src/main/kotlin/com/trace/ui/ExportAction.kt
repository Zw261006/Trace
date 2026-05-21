package com.trace.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.ui.Messages
import com.trace.services.ExportService
import java.awt.Component
import java.awt.Desktop
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

object ExportAction {

    /**
     * Open a save dialog, then run [exportFn] on a background thread.
     * Shows a message box on success/failure.
     *
     * @param parent       any Swing component (used to anchor the dialog)
     * @param defaultName  default file name suggested in the dialog
     * @param exportFn     the actual export operation, takes the chosen file
     */
    fun saveAndExport(
        parent: Component,
        defaultName: String,
        exportFn: (File) -> Unit
    ) {
        val chooser = JFileChooser().apply {
            dialogTitle = "导出到 Excel"
            fileFilter = FileNameExtensionFilter("Excel Workbook (.xlsx)", "xlsx")
            selectedFile = File(defaultName)
        }

        val result = chooser.showSaveDialog(parent)
        if (result != JFileChooser.APPROVE_OPTION) return

        var file = chooser.selectedFile ?: return
        if (!file.name.endsWith(".xlsx", ignoreCase = true)) {
            file = File(file.parentFile, file.name + ".xlsx")
        }

        ApplicationManager.getApplication().executeOnPooledThread {
            val targetFile = file
            try {
                exportFn(targetFile)
                ApplicationManager.getApplication().invokeLater {
                    val open = Messages.showYesNoDialog(
                        "导出成功：\n${targetFile.absolutePath}\n\n是否打开所在文件夹？",
                        "Trace · 导出完成",
                        Messages.getInformationIcon()
                    )
                    if (open == Messages.YES) {
                        runCatching {
                            Desktop.getDesktop().open(targetFile.parentFile)
                        }
                    }
                }
            } catch (e: Exception) {
                ApplicationManager.getApplication().invokeLater {
                    Messages.showErrorDialog(
                        "导出失败：${e.message}",
                        "Trace · 导出失败"
                    )
                }
            }
        }
    }

    fun export(): ExportService = service()
}
