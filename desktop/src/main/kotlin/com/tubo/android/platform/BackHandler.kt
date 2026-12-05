package com.tubo.android.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState

/** "Voltar" no computador: Esc, Alt+Seta esquerda ou botão "voltar" do mouse. */
object BackDispatcher {
    private val handlers = ArrayList<Handler>()

    class Handler(val enabled: () -> Boolean, val onBack: () -> Unit)

    /** O último registrado que estiver ligado trata o "voltar". Devolve se alguém tratou. */
    fun dispatch(): Boolean {
        val h = synchronized(handlers) { handlers.lastOrNull { it.enabled() } } ?: return false
        h.onBack()
        return true
    }

    internal fun add(h: Handler) = synchronized(handlers) { handlers += h }
    internal fun remove(h: Handler) = synchronized(handlers) { handlers -= h }
}

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val currentEnabled = rememberUpdatedState(enabled)
    val currentOnBack = rememberUpdatedState(onBack)
    DisposableEffect(Unit) {
        val h = BackDispatcher.Handler({ currentEnabled.value }, { currentOnBack.value() })
        BackDispatcher.add(h)
        onDispose { BackDispatcher.remove(h) }
    }
}
