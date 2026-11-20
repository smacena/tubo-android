package com.tubo.android.ui.components

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize

private const val TURNSTILE_MS = 260

/** Entrada e saída das telas: só o esmaecer; o giro fica em [turnstileLayer]. */
fun <S> AnimatedContentTransitionScope<S>.metroTurnstile(back: Boolean): ContentTransform =
    fadeIn(tween(TURNSTILE_MS, delayMillis = TURNSTILE_MS / 3)) togetherWith fadeOut(tween(TURNSTILE_MS / 2))

/**
 * Giro "turnstile" do Windows Phone: a tela gira pela borda esquerda.
 * Indo em frente, a nova entra vindo de 70°; voltando, gira ao contrário.
 */
@Composable
fun Modifier.turnstileLayer(scope: AnimatedVisibilityScope, back: Boolean): Modifier {
    val rotation by scope.transition.animateFloat(
        transitionSpec = { tween(TURNSTILE_MS, easing = FastOutSlowInEasing) },
        label = "turnstile",
    ) { state ->
        when (state) {
            EnterExitState.PreEnter -> if (back) -70f else 70f
            EnterExitState.Visible -> 0f
            EnterExitState.PostExit -> if (back) 70f else -70f
        }
    }
    return graphicsLayer {
        rotationY = rotation
        transformOrigin = TransformOrigin(0f, 0.5f)
        cameraDistance = 12f * density
    }
}

/**
 * Inclinação ao tocar (efeito "tilt" do Windows Phone): o bloco afunda um pouco
 * na direção do dedo. Não atrapalha o clique.
 */
@Composable
fun Modifier.metroTilt(maxDegrees: Float = 8f): Modifier {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    val target = touch
    val rx by animateFloatAsState(
        if (target == null || size.height == 0) 0f else -((target.y / size.height) - 0.5f) * 2 * maxDegrees,
        tween(120), label = "tiltX",
    )
    val ry by animateFloatAsState(
        if (target == null || size.width == 0) 0f else ((target.x / size.width) - 0.5f) * 2 * maxDegrees,
        tween(120), label = "tiltY",
    )
    val scale by animateFloatAsState(if (target == null) 1f else 0.97f, tween(120), label = "tiltScale")
    return this
        .pointerInput(Unit) {
            size = this.size
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touch = down.position
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                } while (event.changes.any { it.pressed })
                touch = null
            }
        }
        .graphicsLayer {
            rotationX = rx
            rotationY = ry
            scaleX = scale
            scaleY = scale
            cameraDistance = 10f * density
        }
}

/**
 * Cascata do Windows Phone: quando os itens de uma lista aparecem pela primeira vez na tela,
 * entram deslizando da direita, um logo depois do outro. Itens que aparecem depois
 * (rolando) surgem direto. Em abas (Pivot), cada aba tem a sua e só começa quando
 * a aba está sendo mostrada.
 */
class CascadeState(visible: Boolean = true) {
    var visible by mutableStateOf(visible)
    internal var startedAt = 0L
    internal fun startIfNeeded(): Long {
        if (startedAt == 0L) startedAt = android.os.SystemClock.uptimeMillis()
        return startedAt
    }
    internal fun finished() =
        startedAt != 0L && android.os.SystemClock.uptimeMillis() - startedAt > CASCADE_WINDOW_MS
}

private const val CASCADE_WINDOW_MS = 450L

val LocalCascade = androidx.compose.runtime.compositionLocalOf<CascadeState?> { null }

@Composable
fun Modifier.cascadeItem(index: Int): Modifier {
    val state = LocalCascade.current ?: return this
    if (index >= 10) return this
    // Item que surge depois que a cascata acabou (rolando) aparece direto, sem custo extra
    if (remember(state) { state.finished() }) return this
    val progress = remember(state) { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(state, state.visible) {
        if (!state.visible || progress.value == 1f) return@LaunchedEffect
        val start = state.startIfNeeded()
        if (android.os.SystemClock.uptimeMillis() - start > CASCADE_WINDOW_MS) progress.snapTo(1f)
        else progress.animateTo(1f, tween(320, delayMillis = index * 40, easing = FastOutSlowInEasing))
    }
    return graphicsLayer {
        translationX = (1f - progress.value) * 70f * density
        alpha = progress.value
    }
}
