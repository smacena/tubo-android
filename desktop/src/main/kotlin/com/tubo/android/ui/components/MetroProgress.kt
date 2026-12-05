package com.tubo.android.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.pow

/**
 * Carregamento no estilo Windows Phone: cinco pontinhos atravessam a tela da esquerda
 * para a direita, desacelerando no meio. Discreto, na cor de destaque.
 */
@Composable
fun MetroProgress(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    val t by rememberInfiniteTransition(label = "metro").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "dots",
    )
    Canvas(modifier.fillMaxWidth().height(6.dp)) {
        val r = size.height / 2
        for (i in 0 until 5) {
            // Cada ponto sai um pouco depois do anterior
            val p = ((t * 1.6f) - i * 0.09f)
            if (p < 0f || p > 1f) continue
            // Rápido nas pontas, devagar no meio (curva cúbica centrada)
            val eased = 0.5f + 4f * (p - 0.5f).pow(3)
            drawCircle(color, r, Offset(eased * size.width, center.y))
        }
    }
}
