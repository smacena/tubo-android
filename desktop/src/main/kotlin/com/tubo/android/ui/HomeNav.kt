package com.tubo.android.ui

import kotlinx.coroutines.flow.MutableSharedFlow

/** Pedidos do teclado para a tela principal (setas ←/→ trocam de aba). */
object HomeNav {
    val moves = MutableSharedFlow<Int>(extraBufferCapacity = 4)
}
