package com.tubo.android.platform

import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import java.util.concurrent.TimeUnit
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter

/** Janelas de "abrir arquivo" e "salvar como": usa a do sistema (zenity/kdialog) ou a do Java. */
object FilePicker {

    private fun has(cmd: String) = runCatching {
        ProcessBuilder("which", cmd).redirectErrorStream(true).start().also { it.waitFor(2, TimeUnit.SECONDS) }.exitValue() == 0
    }.getOrDefault(false)

    private fun run(vararg cmd: String): File? = runCatching {
        val p = ProcessBuilder(*cmd).redirectErrorStream(false).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        if (p.waitFor() == 0 && out.isNotEmpty()) File(out) else null
    }.getOrNull()

    /** Escolhe um arquivo existente. [extensions] ex.: listOf("csv", "json"). Bloqueia até a pessoa escolher. */
    fun open(title: String, extensions: List<String> = emptyList()): File? {
        val filter = extensions.joinToString(" ") { "*.$it" }
        if (has("zenity")) {
            val args = mutableListOf("zenity", "--file-selection", "--title=$title")
            if (extensions.isNotEmpty()) args += "--file-filter=Arquivos ($filter) | $filter"
            return run(*args.toTypedArray())
        }
        if (has("kdialog")) return run("kdialog", "--getopenfilename", System.getProperty("user.home"), filter.ifEmpty { "*" }, "--title", title)
        return swing(title, extensions, save = false, name = null)
    }

    /** Escolhe onde salvar. */
    fun save(title: String, suggestedName: String, extensions: List<String> = emptyList()): File? {
        if (has("zenity")) {
            return run("zenity", "--file-selection", "--save", "--confirm-overwrite", "--title=$title",
                "--filename=${File(System.getProperty("user.home"), suggestedName).absolutePath}")
        }
        if (has("kdialog")) return run("kdialog", "--getsavefilename", File(System.getProperty("user.home"), suggestedName).absolutePath, "*", "--title", title)
        return swing(title, extensions, save = true, name = suggestedName)
    }

    private fun swing(title: String, extensions: List<String>, save: Boolean, name: String?): File? {
        var result: File? = null
        val task = Runnable {
            val chooser = JFileChooser(System.getProperty("user.home")).apply {
                dialogTitle = title
                if (extensions.isNotEmpty()) fileFilter = FileNameExtensionFilter(extensions.joinToString(", "), *extensions.toTypedArray())
                if (name != null) selectedFile = File(currentDirectory, name)
            }
            val r = if (save) chooser.showSaveDialog(null) else chooser.showOpenDialog(null)
            if (r == JFileChooser.APPROVE_OPTION) result = chooser.selectedFile
        }
        if (SwingUtilities.isEventDispatchThread()) task.run() else SwingUtilities.invokeAndWait(task)
        return result
    }
}

/** Área de transferência, abrir links e arquivos no sistema. */
object SystemActions {
    fun copy(text: String) {
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
    }

    fun pasted(): String? = runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String
    }.getOrNull()

    /** Abre um link no navegador (ou um arquivo/pasta no programa padrão). */
    fun open(target: String) {
        runCatching { ProcessBuilder("xdg-open", target).redirectErrorStream(true).start() }
    }

    fun openFolder(dir: File) = open(dir.absolutePath)
}
