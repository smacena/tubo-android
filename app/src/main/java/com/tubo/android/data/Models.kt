package com.tubo.android.data

import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.stream.StreamInfo

/** Um item de lista (resultado de busca, relacionados, vídeos de um canal...). */
sealed interface ListItem {
    val url: String
    val title: String
    val thumbnail: String?
}

data class VideoItem(
    override val url: String,
    override val title: String,
    override val thumbnail: String?,
    val channelName: String?,
    val channelUrl: String?,
    val durationSeconds: Long,
    val viewCount: Long,
    val uploadedText: String?,
    val isLive: Boolean,
    val isShort: Boolean,
    val channelAvatar: String? = null,
    /** O título já é o original (não traduzido pelo YouTube). */
    val titleIsOriginal: Boolean = false,
    /** Estreia agendada, ainda não publicada. */
    val isUpcoming: Boolean = false,
    /** Hora da estreia (ms), quando [isUpcoming]. */
    val premiereAt: Long = 0,
) : ListItem

data class ChannelItem(
    override val url: String,
    override val title: String,
    override val thumbnail: String?,
    val subscriberCount: Long,
    val videoCount: Long,
) : ListItem

data class PlaylistItem(
    override val url: String,
    override val title: String,
    override val thumbnail: String?,
    val channelName: String?,
    val videoCount: Long,
) : ListItem

/** Uma página de resultados e o que é preciso para carregar a próxima. */
data class ItemsPage<T>(val items: List<T>, val next: Page?)

data class Comment(
    val author: String,
    val authorAvatar: String?,
    val text: String,
    val likes: Int,
    val whenText: String?,
    val pinned: Boolean,
    val replyCount: Int,
    /** Onde buscar as respostas (null quando não há). */
    val replies: Page? = null,
)

data class Chapter(val title: String, val startSeconds: Int)

data class VideoDetails(
    val url: String,
    val title: String,
    val channelName: String,
    val channelUrl: String,
    val channelAvatar: String?,
    val subscriberCount: Long,
    val viewCount: Long,
    val likeCount: Long,
    val uploadedText: String?,
    val description: String,
    val thumbnail: String?,
    val durationSeconds: Long,
    val isLive: Boolean,
    val related: List<ListItem>,
    val chapters: List<Chapter>,
    /** Informação completa, usada pelo player para escolher os streams. */
    val info: StreamInfo,
)

data class ChannelDetails(
    val url: String,
    val name: String,
    val avatar: String?,
    val banner: String?,
    val subscriberCount: Long,
    val description: String?,
    val videos: ItemsPage<ListItem>,
    /** Aba de vídeos, usada para carregar mais páginas. */
    val videosTab: org.schabi.newpipe.extractor.linkhandler.ListLinkHandler?,
)

data class PlaylistDetails(
    val url: String,
    val name: String,
    val channelName: String?,
    val videoCount: Long,
    val thumbnail: String?,
    val videos: ItemsPage<ListItem>,
)

fun VideoDetails.toVideoItem() = VideoItem(
    url = url, title = title, thumbnail = thumbnail, channelName = channelName, channelUrl = channelUrl,
    durationSeconds = durationSeconds, viewCount = viewCount, uploadedText = uploadedText,
    isLive = isLive, isShort = false,
)

/** Filtro de data da busca de vídeos (o mesmo do app do YouTube). */
enum class SearchDate(val label: String, internal val param: String?) {
    ANY("qualquer data", null),
    TODAY("hoje", "EgQIAhAB8AEB"),
    WEEK("esta semana", "EgQIAxAB8AEB"),
    MONTH("este mês", "EgQIBBAB8AEB"),
    YEAR("este ano", "EgQIBRAB8AEB"),
}

enum class SearchFilter(val label: String) {
    VIDEOS("vídeos"),
    CHANNELS("canais"),
    PLAYLISTS("playlists"),
}
