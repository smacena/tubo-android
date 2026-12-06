package com.tubo.android.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput

/** Botão direito do mouse: faz o mesmo que o "toque e segure" do celular (abre o menu do item). */
fun Modifier.onRightClick(action: () -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Main)
            if (e.type == PointerEventType.Press && e.button == PointerButton.Secondary) {
                action()
                e.changes.forEach { it.consume() }
            }
        }
    }
}
