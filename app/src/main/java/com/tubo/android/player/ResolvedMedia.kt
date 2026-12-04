@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tubo.android.player

import androidx.media3.exoplayer.dash.manifest.DashManifest

/** Uma "peça" de mídia já pronta para o ExoPlayer montar. */
sealed interface MediaPiece {
    val uri: String

    /** DASH gerado no celular (manifesto já baixado e interpretado). */
    data class Dash(override val uri: String, val manifest: DashManifest) : MediaPiece

    /** DASH com manifesto vindo do YouTube (lives antigas, raro). */
    data class DashUrl(override val uri: String) : MediaPiece

    data class Hls(override val uri: String) : MediaPiece

    data class Progressive(override val uri: String) : MediaPiece

    data class Subtitle(
        override val uri: String,
        val mimeType: String,
        val language: String,
        val label: String,
    ) : MediaPiece
}

/** O que foi escolhido para tocar um vídeo. */
data class ResolvedMedia(
    val videoUrl: String,
    /** Peças principais (vídeo e/ou áudio). A primeira define a mídia exibida. */
    val pieces: List<MediaPiece>,
    val subtitles: List<MediaPiece.Subtitle>,
    /** Altura escolhida (0 = só áudio ou desconhecida). */
    val height: Int,
    /** Alturas disponíveis para troca manual. */
    val availableHeights: List<Int>,
    val durationSeconds: Long,
    val audioOnly: Boolean = false,
    /** Arquivo baixado no celular. */
    val isLocal: Boolean = false,
    /** Qualidade automática: o player troca sozinho entre as qualidades conforme a internet. */
    val auto: Boolean = false,
)
