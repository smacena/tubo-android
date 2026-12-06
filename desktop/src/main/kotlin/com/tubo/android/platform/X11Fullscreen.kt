package com.tubo.android.platform

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer

/**
 * Tela cheia de verdade no Linux: pede ao gerenciador de janelas (GNOME, etc.) o estado
 * _NET_WM_STATE_FULLSCREEN, que esconde a barra da janela, o painel de cima e o dock.
 * Devolve false se não deu certo (aí o Tubo só maximiza a janela).
 */
object X11Fullscreen {
    private interface X11 : Library {
        fun XOpenDisplay(name: String?): Pointer?
        fun XCloseDisplay(d: Pointer): Int
        fun XInternAtom(d: Pointer, name: String, onlyIfExists: Int): NativeLong
        fun XDefaultRootWindow(d: Pointer): NativeLong
        fun XSendEvent(d: Pointer, w: NativeLong, propagate: Int, mask: NativeLong, ev: Pointer): Int
        fun XFlush(d: Pointer): Int
    }

    fun set(window: java.awt.Window, on: Boolean): Boolean = runCatching {
        if (java.awt.Toolkit.getDefaultToolkit().javaClass.name != "sun.awt.X11.XToolkit") return false
        val wid = Native.getWindowID(window)
        if (wid == 0L) return false
        val x = Native.load("X11", X11::class.java)
        val d = x.XOpenDisplay(null) ?: return false
        try {
            val ev = Memory(192).apply { clear() }
            ev.setInt(0, 33) // ClientMessage
            ev.setLong(24, 0L) // display (o servidor preenche)
            ev.setLong(32, wid)
            ev.setLong(40, x.XInternAtom(d, "_NET_WM_STATE", 0).toLong())
            ev.setInt(48, 32)
            ev.setLong(56, if (on) 1L else 0L) // 1 = ligar, 0 = desligar
            ev.setLong(64, x.XInternAtom(d, "_NET_WM_STATE_FULLSCREEN", 0).toLong())
            ev.setLong(72, 0L)
            ev.setLong(80, 1L) // origem: aplicativo
            val mask = NativeLong((1L shl 20) or (1L shl 19)) // SubstructureRedirect | SubstructureNotify
            val ok = x.XSendEvent(d, x.XDefaultRootWindow(d), 0, mask, ev) != 0
            x.XFlush(d)
            ok
        } finally {
            x.XCloseDisplay(d)
        }
    }.onFailure { Log.w("TelaCheia", "tela cheia pelo X11 falhou: ${it::class.simpleName}: ${it.message}") }.getOrDefault(false)
}
