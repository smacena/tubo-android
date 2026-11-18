package com.tubo.android.player

import com.tubo.android.data.Settings
import com.tubo.android.data.VideoDetails
import com.tubo.android.data.YouTubeRepository

/**
 * Guarda, na memória do app, o que já foi buscado de cada vídeo.
 * A interface e o serviço do player rodam no mesmo processo e compartilham isto.
 */
object PlaybackRegistry {
    private const val MAX_ENTRIES = 30

    // Guarda os mais recentes e descarta só os mais antigos (antes apagava tudo,
    // inclusive o vídeo que estava tocando)
    private val details = lru<VideoDetails>()
    private val resolved = lru<ResolvedMedia>()

    private fun <T> lru(): MutableMap<String, T> = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, T>(16, 0.75f, /* accessOrder = */ true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, T>?) = size > MAX_ENTRIES
        },
    )

    fun details(url: String): VideoDetails? = details[url]
    fun resolved(url: String): ResolvedMedia? = resolved[url]

    fun putDetails(d: VideoDetails) {
        details[d.url] = d
    }

    fun putResolved(r: ResolvedMedia) {
        resolved[r.videoUrl] = r
    }

    /** Busca (se preciso) e escolhe os streams com a qualidade padrão da rede atual. */
    suspend fun ensureResolved(
        url: String,
        height: Int = Settings.preferredQuality(),
        audioOnly: Boolean = PlayerModes.podcast.value,
    ): ResolvedMedia {
        resolved[url]?.takeIf { it.audioOnly == audioOnly || it.isLocal }?.let { return it }
        com.tubo.android.download.Downloads.completed(url)?.let { d ->
            return ResolvedMedia(
                videoUrl = url,
                pieces = listOf(MediaPiece.Progressive(android.net.Uri.fromFile(java.io.File(d.filePath!!)).toString())),
                subtitles = emptyList(), height = d.height, availableHeights = emptyList(),
                durationSeconds = d.durationSeconds, audioOnly = d.kind == "audio", isLocal = true,
            ).also(::putResolved)
        }
        val d = details[url] ?: YouTubeRepository.video(url).also(::putDetails)
        return MediaResolver.resolve(d.info, height, audioOnly).also(::putResolved)
    }
}
