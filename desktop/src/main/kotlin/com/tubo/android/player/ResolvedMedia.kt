package com.tubo.android.player

/** Uma "peça" de mídia já pronta para o player (VLC) tocar. */
sealed interface MediaPiece {
    val uri: String

    /** Vídeo ou áudio do YouTube (passa pelo servidor local, que busca do jeito que o YouTube aceita). */
    data class Remote(
        override val uri: String,
        val mimeType: String,
        val contentLength: Long,
        val height: Int = 0,
        val fps: Int = 0,
        val codec: String? = null,
        val bitrate: Int = 0,
        val isAudio: Boolean = false,
    ) : MediaPiece

    /** Manifesto de transmissão ao vivo (HLS ou DASH do próprio YouTube). */
    data class Hls(override val uri: String) : MediaPiece

    /** Link direto (vídeo com áudio junto) ou arquivo baixado. */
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
    /** Peças principais (vídeo e/ou áudio). */
    val pieces: List<MediaPiece>,
    val subtitles: List<MediaPiece.Subtitle>,
    /** Altura escolhida (0 = só áudio ou desconhecida). */
    val height: Int,
    /** Alturas disponíveis para troca manual. */
    val availableHeights: List<Int>,
    val durationSeconds: Long,
    val audioOnly: Boolean = false,
    /** Arquivo baixado no computador. */
    val isLocal: Boolean = false,
    /** Qualidade automática: o app escolhe e troca conforme a internet. */
    val auto: Boolean = false,
)
