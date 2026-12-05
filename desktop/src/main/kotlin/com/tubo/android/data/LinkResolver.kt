package com.tubo.android.data

import com.tubo.android.ui.Screen
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService.LinkType

/** Descobre para qual tela um link do YouTube leva. */
object LinkResolver {

    private val urlRegex = Regex("""(https?://|vnd\.youtube:)\S+""")

    /** Pega o primeiro link de um texto compartilhado (ex.: "Olha isso https://youtu.be/..."). */
    fun extractUrl(text: String): String? = urlRegex.find(text)?.value?.trimEnd('.', ',', ')', ']')

    fun screenFor(url: String): Screen? {
        val yt = ServiceList.YouTube
        val fixed = if (url.startsWith("vnd.youtube:")) {
            "https://www.youtube.com/watch?v=" + url.removePrefix("vnd.youtube:").removePrefix("//")
        } else {
            url
        }
        return runCatching {
            when (yt.getLinkTypeByUrl(fixed)) {
                LinkType.STREAM -> Screen.Video(canonicalVideoUrl(fixed))
                LinkType.CHANNEL -> Screen.Channel(yt.channelLHFactory.fromUrl(fixed).url)
                LinkType.PLAYLIST -> Screen.Playlist(yt.playlistLHFactory.fromUrl(fixed).url)
                else -> null
            }
        }.getOrNull()
    }

    /** Todos os formatos de link de vídeo viram "https://www.youtube.com/watch?v=ID". */
    fun canonicalVideoUrl(url: String): String =
        runCatching { ServiceList.YouTube.streamLHFactory.fromUrl(url).url }.getOrDefault(url)
}
