package com.tubo.android.platform

import java.util.concurrent.TimeUnit

/** Notificações da área de trabalho (GNOME, KDE…), pelo "notify-send" que vem com o Ubuntu. */
object Notifier {
    private const val TAG = "Notifier"

    private val hasNotifySend: Boolean by lazy {
        runCatching {
            ProcessBuilder("which", "notify-send").redirectErrorStream(true).start()
                .also { it.waitFor(3, TimeUnit.SECONDS) }.exitValue() == 0
        }.getOrDefault(false)
    }

    fun available(): Boolean = hasNotifySend || runCatching { java.awt.SystemTray.isSupported() }.getOrDefault(false)

    fun show(title: String, text: String) {
        if (hasNotifySend) {
            runCatching {
                ProcessBuilder("notify-send", "--app-name=Tubo", "--icon=tubo", title, text)
                    .redirectErrorStream(true).start()
            }.onFailure { Log.w(TAG, "notify-send falhou", it) }
        } else {
            Tray.balloon(title, text)
        }
    }
}

/** Ícone na bandeja do sistema (para o app continuar rodando com a janela fechada). */
object Tray {
    @Volatile var icon: java.awt.TrayIcon? = null
    fun balloon(title: String, text: String) {
        runCatching { icon?.displayMessage(title, text, java.awt.TrayIcon.MessageType.INFO) }
    }
}
