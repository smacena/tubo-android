package com.tubo.android.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface Screen {
    data object Home : Screen
    data object Settings : Screen
    data class Video(val url: String) : Screen
    data class Channel(val url: String) : Screen
    data class Playlist(val url: String) : Screen
    data class LocalPlaylist(val id: Long) : Screen
    data object History : Screen
    data object Notes : Screen
    data object Downloads : Screen
}

/** Uma tela na pilha, com os próprios ViewModels (apagados quando a tela sai da pilha). */
class BackStackEntry(val screen: Screen) : ViewModelStoreOwner {
    val key: String = UUID.randomUUID().toString()
    override val viewModelStore = ViewModelStore()
}

/** Navegação simples: uma pilha de telas. */
class Navigator {
    val stack = mutableStateListOf(BackStackEntry(Screen.Home))

    /** true se a última navegação foi "voltar" (a animação gira ao contrário). */
    var lastWasBack = false
        private set

    val current: BackStackEntry get() = stack.last()

    fun open(screen: Screen) {
        // Abrir o mesmo vídeo de novo não empilha outra cópia
        if (current.screen == screen) return
        if (screen is Screen.Video) {
            stack.indexOfLast { it.screen == screen }.takeIf { it >= 0 }?.let { index ->
                while (stack.size > index + 1) pop()
                return
            }
        }
        lastWasBack = false
        stack.add(BackStackEntry(screen))
    }

    /** Troca a tela do topo (ex.: a fila começou o próximo vídeo sozinha). */
    fun replaceTop(screen: Screen) {
        if (current.screen == screen) return
        lastWasBack = false
        val old = stack.removeAt(stack.lastIndex)
        stack.add(BackStackEntry(screen))
        clearLater(old)
    }

    fun back(): Boolean {
        if (stack.size <= 1) return false
        pop()
        return true
    }

    /** Volta direto para o menu principal, sem passar pelas telas do meio. */
    fun goHome() {
        while (stack.size > 1) pop()
    }

    private fun clearLater(entry: BackStackEntry) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            kotlinx.coroutines.delay(800)
            entry.viewModelStore.clear()
        }
    }

    private fun pop() {
        lastWasBack = true
        val removed = stack.removeAt(stack.lastIndex)
        // Espera a animação de saída terminar antes de apagar os dados da tela
        clearLater(removed)
    }
}
