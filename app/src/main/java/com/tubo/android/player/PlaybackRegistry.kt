package com.tubo.android.player

import com.tubo.android.data.Settings
import com.tubo.android.data.VideoDetails
import com.tubo.android.data.YouTubeRepository
import java.util.concurrent.ConcurrentHashMap

/**
 * Guarda, na memória do app, o que já foi buscado de cada vídeo.
 * A interface e o serviço do player rodam no mesmo processo e compartilham isto.
 */
object PlaybackRegistry {
    private const val MAX_ENTRIES = 30

    private val details = ConcurrentHashMap<String, VideoDetails>()
    private val resolved = ConcurrentHashMap<String, ResolvedMedia>()

    fun details(url: String): VideoDetails? = details[url]
    fun resolved(url: String): ResolvedMedia? = resolved[url]

    fun putDetails(d: VideoDetails) {
        if (details.size > MAX_ENTRIES) details.clear()
        details[d.url] = d
    }

    fun putResolved(r: ResolvedMedia) {
        if (resolved.size > MAX_ENTRIES) resolved.clear()
        resolved[r.videoUrl] = r
    }

    /** Busca (se preciso) e escolhe os streams com a qualidade padrão da rede atual. */
    suspend fun ensureResolved(url: String, height: Int = Settings.preferredQuality()): ResolvedMedia {
        resolved[url]?.let { return it }
        val d = details[url] ?: YouTubeRepository.video(url).also(::putDetails)
        return MediaResolver.resolve(d.info, height).also(::putResolved)
    }
}
