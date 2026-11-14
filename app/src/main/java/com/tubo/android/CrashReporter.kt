package com.tubo.android

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Guarda o motivo de um fechamento inesperado para mostrar na próxima abertura
 * (assim dá para copiar e mandar para quem está consertando o app).
 */
object CrashReporter {
    private fun file(context: Context) = File(context.filesDir, "ultimo-erro.txt")

    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                file(context).writeText(
                    "Tubo ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · " +
                        "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n" +
                        "thread: ${thread.name}\n\n" + sw.toString().take(12_000),
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Texto do último erro (e apaga), ou null. */
    fun takeLastCrash(context: Context): String? {
        val f = file(context)
        if (!f.exists()) return null
        return runCatching { f.readText() }.getOrNull().also { f.delete() }
    }
}
