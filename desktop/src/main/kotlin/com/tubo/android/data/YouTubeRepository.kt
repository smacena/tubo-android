package com.tubo.android.data

import kotlinx.coroutines.Dispatchers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeChannelLinkHandlerFactory
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeChannelTabLinkHandlerFactory
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** Tudo que o app pede ao YouTube passa por aqui (sempre fora da thread principal). */
object YouTubeRepository {

    private val yt: StreamingService get() = ServiceList.YouTube

    // ---------- Busca ----------

    class SearchHandle internal constructor(internal val query: SearchQueryHandler)

    suspend fun search(query: String, filter: SearchFilter, date: SearchDate = SearchDate.ANY): Pair<SearchHandle, ItemsPage<ListItem>> =
        io {
            // A biblioteca não tem filtro de data: o pedido ao YouTube é trocado no caminho
            // (ver NewPipeDownloader). As páginas seguintes já vêm filtradas pelo próprio YouTube
            com.tubo.android.net.NewPipeDownloader.searchParamOverride.set(
                date.param?.takeIf { filter == SearchFilter.VIDEOS },
            )
            try {
            val contentFilter = when (filter) {
                SearchFilter.VIDEOS -> YoutubeSearchQueryHandlerFactory.VIDEOS
                SearchFilter.CHANNELS -> YoutubeSearchQueryHandlerFactory.CHANNELS
                SearchFilter.PLAYLISTS -> YoutubeSearchQueryHandlerFactory.PLAYLISTS
            }
            val handler = yt.searchQHFactory.fromQuery(query, listOf(contentFilter), "")
            val info = SearchInfo.getInfo(yt, handler)
            SearchHandle(handler) to ItemsPage(info.relatedItems.mapNotNull(::toListItem), info.nextPage)
            } finally {
                com.tubo.android.net.NewPipeDownloader.searchParamOverride.remove()
            }
        }

    suspend fun searchMore(handle: SearchHandle, page: Page): ItemsPage<ListItem> = io {
        val result = SearchInfo.getMoreItems(yt, handle.query, page)
        ItemsPage(result.items.mapNotNull(::toListItem), result.nextPage)
    }

    suspend fun suggestions(query: String): List<String> = io {
        runCatching { yt.suggestionExtractor.suggestionList(query) }.getOrDefault(emptyList())
    }

    // ---------- Vídeo ----------

    // Vídeo "indisponível no seu país": tenta de novo, só para ele, como se fosse de outros países
    // (os Ajustes não mudam). Lembra qual país funcionou para os comentários e para tocar de novo.
    private val bypassCountries = listOf("US", "GB", "DE", "FR", "CA", "JP", "BR")
    private val countryThatWorked = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun isRegionBlock(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            val n = t::class.java.simpleName
            val m = (t.message ?: "").lowercase()
            if (n.contains("GeographicRestriction") || m.contains("your country") || m.contains("in your region") ||
                m.contains("not available in") || m.contains("country")
            ) return true
            if (n.contains("ContentNotAvailable") && (m.contains("not available") || m.contains("unavailable"))) return true
            t = t.cause
        }
        return false
    }

    /**
     * Países onde o YouTube diz que o vídeo está liberado (vem nos dados do vídeo, mesmo quando ele
     * está bloqueado aqui). Null se não deu para saber.
     */
    internal fun availableCountries(url: String): List<String>? = runCatching {
        val id = yt.streamLHFactory.fromUrl(url).id
        val body = org.json.JSONObject()
            .put("context", org.json.JSONObject().put("client", org.json.JSONObject()
                .put("clientName", "WEB").put("clientVersion", "2.20250101.00.00").put("hl", "en").put("gl", "US")))
            .put("videoId", id).put("contentCheckOk", true).put("racyCheckOk", true)
            .toString().toRequestBody("application/json".toMediaType())
        val req = okhttp3.Request.Builder().url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").post(body).build()
        com.tubo.android.net.Http.client.newCall(req).execute().use { r ->
            val arr = org.json.JSONObject(r.body.string()).optJSONObject("microformat")
                ?.optJSONObject("playerMicroformatRenderer")?.optJSONArray("availableCountries") ?: return@use null
            List(arr.length()) { arr.getString(it) }.takeIf { it.isNotEmpty() }
        }
    }.getOrNull()

    /** No máximo 3 países para tentar: os da lista de preferência que liberam o vídeo (ou os primeiros dela). */
    internal fun bypassCandidates(url: String, mine: String, known: String?): List<String> {
        val available = availableCountries(url)
        val base = if (available != null) bypassCountries.filter { it in available } + available.filter { it !in bypassCountries }
        else bypassCountries
        com.tubo.android.platform.Log.i("Regiao", "países onde o vídeo está liberado: ${available?.size ?: "desconhecido"}${if (available != null && available.size <= 20) " $available" else ""}")
        return base.filter { !it.equals(mine, true) && it != known }.take(3)
    }

    private fun fetchStream(url: String, country: String?): Pair<org.schabi.newpipe.extractor.stream.StreamExtractor, StreamInfo> {
        val extractor = yt.getStreamExtractor(url)
        if (country != null) extractor.forceContentCountry(org.schabi.newpipe.extractor.localization.ContentCountry(country))
        extractor.fetchPage()
        return extractor to StreamInfo.getInfo(extractor)
    }

    suspend fun video(url: String): VideoDetails = io {
        // Abre o extractor à mão para aproveitar a descrição original (ver originalDescription)
        val known = countryThatWorked[url]
        val (extractor, info) = try {
            fetchStream(url, known)
        } catch (e: Exception) {
            if (!isRegionBlock(e)) throw e
            val mine = Settings.contentCountry.value
            var found: Pair<org.schabi.newpipe.extractor.stream.StreamExtractor, StreamInfo>? = null
            for (c in bypassCandidates(url, mine, known)) {
                val r = runCatching { fetchStream(url, c) }.getOrNull() ?: continue
                countryThatWorked[url] = c
                com.tubo.android.platform.Log.i("Regiao", "vídeo indisponível no país $mine; liberado como se fosse de $c: $url")
                found = r
                break
            }
            if (found == null) com.tubo.android.platform.Log.w("Regiao", "nenhum país liberou o vídeo $url (${e::class.java.simpleName}: ${e.message?.take(80)})")
            found ?: throw e
        }
        val original = originalDescription(extractor)
        VideoDetails(
            url = info.url,
            title = info.name,
            channelName = info.uploaderName.orEmpty(),
            channelUrl = info.uploaderUrl.orEmpty(),
            channelAvatar = info.uploaderAvatars.best(small = true),
            subscriberCount = info.uploaderSubscriberCount,
            viewCount = info.viewCount,
            likeCount = info.likeCount,
            uploadedText = info.uploadDate?.instant?.toEpochMilli()?.let { com.tubo.android.ui.Format.dateTime(it) }
                ?: com.tubo.android.ui.Format.isoToBrazilian(info.textualUploadDate),
            description = original?.let { plainToHtml(it, info.url) } ?: info.description.toHtml(),
            thumbnail = info.thumbnails.best(),
            durationSeconds = info.duration,
            isLive = info.streamType == StreamType.LIVE_STREAM ||
                info.streamType == StreamType.AUDIO_LIVE_STREAM,
            related = info.relatedItems.mapNotNull(::toListItem),
            chapters = info.streamSegments.map { Chapter(it.title, it.startTimeSeconds) },
            info = info,
        )
    }

    // ---------- Comentários ----------

    class CommentsHandle internal constructor(internal val info: CommentsInfo)

    /** Retorna null quando os comentários estão desativados. */
    suspend fun comments(videoUrl: String): Pair<CommentsHandle, ItemsPage<Comment>>? = io {
        val country = countryThatWorked[videoUrl]
        val info = if (country == null) CommentsInfo.getInfo(yt, videoUrl) else {
            val ce = yt.getCommentsExtractor(videoUrl)
            ce.forceContentCountry(org.schabi.newpipe.extractor.localization.ContentCountry(country))
            ce.fetchPage()
            CommentsInfo.getInfo(ce)
        }
        if (info.isCommentsDisabled) {
            null
        } else {
            CommentsHandle(info) to ItemsPage(info.relatedItems.map(::toComment), info.nextPage)
        }
    }

    suspend fun commentsMore(handle: CommentsHandle, page: Page): ItemsPage<Comment> = io {
        val result = CommentsInfo.getMoreItems(yt, handle.info, page)
        ItemsPage(result.items.map(::toComment), result.nextPage)
    }

    /** Respostas de um comentário (uma página por vez). */
    suspend fun commentReplies(handle: CommentsHandle, page: Page): ItemsPage<Comment> = io {
        val result = CommentsInfo.getMoreItems(yt, handle.info, page)
        ItemsPage(result.items.map(::toComment), result.nextPage)
    }

    // ---------- Canal ----------

    suspend fun channel(url: String): ChannelDetails = io {
        val info = ChannelInfo.getInfo(yt, url)
        val videosTab = info.tabs.firstOrNull { ChannelTabs.VIDEOS in it.contentFilters }
        val page = videosTab?.let { tab ->
            val tabInfo = ChannelTabInfo.getInfo(yt, tab)
            ItemsPage(tabInfo.relatedItems.mapNotNull(::toListItem), tabInfo.nextPage)
        } ?: ItemsPage(emptyList(), null)
        ChannelDetails(
            url = info.url,
            name = info.name,
            avatar = info.avatars.best(small = true),
            banner = info.banners.best(),
            subscriberCount = info.subscriberCount,
            description = info.description,
            videos = page,
            videosTab = videosTab,
        )
    }

    suspend fun channelAvatar(url: String): String? = io {
        ChannelInfo.getInfo(yt, url).avatars.best(small = true)
    }

    /** Resolve qualquer link de canal (@nome, /c/, /user/) para URL canônica + nome. */
    suspend fun resolveChannel(url: String): Pair<String, String> = io {
        val info = ChannelInfo.getInfo(yt, url)
        info.url to info.name
    }

    suspend fun channelMore(tab: ListLinkHandler, page: Page): ItemsPage<ListItem> = io {
        val result = ChannelTabInfo.getMoreItems(yt, tab, page)
        ItemsPage(result.items.mapNotNull(::toListItem), result.nextPage)
    }

    // ---------- Em alta (listas públicas do YouTube) ----------

    /** Em alta por categoria (trending_music, trending_gaming...). */
    suspend fun trending(kioskId: String): List<ListItem> = io {
        val extractor = yt.kioskList.getExtractorById(kioskId, null)
        extractor.fetchPage()
        org.schabi.newpipe.extractor.kiosk.KioskInfo.getInfo(extractor).relatedItems.mapNotNull(::toListItem)
    }

    // ---------- Feed ----------

    /** Um vídeo do feed com a data de publicação (em ms), quando conhecida. */
    class FeedEntry(val item: VideoItem, val uploadedAt: Long?, val upcoming: Boolean = false)

    /**
     * Vídeos mais recentes da aba "Vídeos" de um canal (sem Shorts nem lives),
     * numa única requisição.
     */
    suspend fun channelLatestVideos(channelUrl: String): List<FeedEntry> = kotlinx.coroutines.coroutineScope {
        val id = YoutubeChannelLinkHandlerFactory.getInstance().getId(channelUrl)
        val tab = YoutubeChannelTabLinkHandlerFactory.getInstance()
            .fromQuery(id, listOf(ChannelTabs.VIDEOS), "")
        // A biblioteca pede a lista em inglês e o YouTube traduz os títulos; o RSS do canal
        // traz os títulos originais. Os dois pedidos correm ao mesmo tempo
        val rss = async(kotlinx.coroutines.Dispatchers.IO) { runCatching { rssTitles(id.substringAfterLast('/')) }.getOrDefault(emptyMap()) }
        val items = withContext(kotlinx.coroutines.Dispatchers.IO) { ChannelTabInfo.getInfo(yt, tab).relatedItems }
        val originals = rss.await()
        val now = System.currentTimeMillis()
        items
            .filterIsInstance<StreamInfoItem>()
            .mapNotNull { stream ->
                val base = toListItem(stream) as? VideoItem ?: return@mapNotNull null
                val date = stream.uploadDate?.instant?.toEpochMilli()
                val upcoming = stream.contentAvailability == org.schabi.newpipe.extractor.stream.ContentAvailability.UPCOMING ||
                    (date != null && date > now + 5 * 60_000)
                val original = DeArrow.videoId(base.url)?.let { originals[it] }
                FeedEntry(
                    base.copy(title = original ?: base.title, titleIsOriginal = original != null),
                    date,
                    upcoming,
                )
            }
    }

    /** Títulos originais dos últimos vídeos de um canal (RSS público): id do vídeo → título. */
    private fun rssTitles(channelId: String): Map<String, String> {
        if (!channelId.startsWith("UC")) return emptyMap()
        val req = okhttp3.Request.Builder()
            .url("https://www.youtube.com/feeds/videos.xml?channel_id=$channelId")
            .header("User-Agent", com.tubo.android.net.Http.USER_AGENT)
            .build()
        val xml = com.tubo.android.net.Http.client.newCall(req).execute().use { if (it.isSuccessful) it.body.string() else return emptyMap() }
        val out = HashMap<String, String>()
        Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
            val e = m.groupValues[1]
            val id = Regex("<yt:videoId>([^<]+)<").find(e)?.groupValues?.get(1) ?: return@forEach
            val title = Regex("<title>([^<]*)</title>").find(e)?.groupValues?.get(1) ?: return@forEach
            out[id] = com.tubo.android.platform.HtmlText.unescape(title)
        }
        return out
    }

    // ---------- Playlist ----------

    suspend fun playlist(url: String): PlaylistDetails = io {
        val info = PlaylistInfo.getInfo(yt, url)
        PlaylistDetails(
            url = info.url,
            name = info.name,
            channelName = info.uploaderName,
            videoCount = info.streamCount,
            thumbnail = info.thumbnails.best(),
            videos = ItemsPage(info.relatedItems.mapNotNull(::toListItem), info.nextPage),
        )
    }

    suspend fun playlistMore(url: String, page: Page): ItemsPage<ListItem> = io {
        val result = PlaylistInfo.getMoreItems(yt, url, page)
        ItemsPage(result.items.mapNotNull(::toListItem), result.nextPage)
    }

    // ---------- Conversões ----------

    private fun toListItem(item: InfoItem): ListItem? = when (item) {
        is StreamInfoItem -> VideoItem(
            url = item.url,
            title = item.name,
            thumbnail = item.thumbnails.best(),
            channelName = item.uploaderName,
            channelUrl = item.uploaderUrl,
            durationSeconds = item.duration,
            viewCount = item.viewCount,
            uploadedText = item.textualUploadDate,
            isLive = item.streamType == StreamType.LIVE_STREAM ||
                item.streamType == StreamType.AUDIO_LIVE_STREAM,
            isShort = item.isShortFormContent || item.url.contains("/shorts/"),
            channelAvatar = item.uploaderAvatars.best(small = true),
            isUpcoming = item.contentAvailability == org.schabi.newpipe.extractor.stream.ContentAvailability.UPCOMING,
            premiereAt = if (item.contentAvailability == org.schabi.newpipe.extractor.stream.ContentAvailability.UPCOMING)
                item.uploadDate?.instant?.toEpochMilli() ?: 0 else 0,
        )
        is ChannelInfoItem -> ChannelItem(
            url = item.url,
            title = item.name,
            thumbnail = item.thumbnails.best(small = true),
            subscriberCount = item.subscriberCount,
            videoCount = item.streamCount,
        )
        is PlaylistInfoItem -> PlaylistItem(
            url = item.url,
            title = item.name,
            thumbnail = item.thumbnails.best(),
            channelName = item.uploaderName,
            videoCount = item.streamCount,
        )
        else -> null
    }

    private fun toComment(item: CommentsInfoItem) = Comment(
        author = item.uploaderName.orEmpty(),
        authorAvatar = item.uploaderAvatars.best(small = true),
        text = item.commentText.toHtml(),
        likes = item.likeCount,
        whenText = item.textualUploadDate,
        pinned = item.isPinned,
        replyCount = item.replyCount,
        replies = item.replies,
    )

    /** Escolhe a imagem: a maior (ou uma pequena, para avatares). */
    private fun List<Image>.best(small: Boolean = false): String? {
        if (isEmpty()) return null
        val sorted = sortedBy { it.height }
        return if (small) {
            (sorted.firstOrNull { it.height >= 88 } ?: sorted.last()).url
        } else {
            (sorted.lastOrNull { it.height in 1..720 } ?: sorted.last()).url
        }
    }

    /**
     * Descrição no idioma original. A biblioteca pede a página em inglês e o YouTube traduz
     * a descrição; a resposta do player (guardada num campo interno da biblioteca) traz o
     * texto original. Se o campo não existir numa versão futura, devolve null.
     */
    private fun originalDescription(extractor: org.schabi.newpipe.extractor.stream.StreamExtractor): String? = runCatching {
        val field = extractor.javaClass.getDeclaredField("playerResponse").apply { isAccessible = true }
        // O objeto JSON da biblioteca é um Map por baixo
        val player = field.get(extractor) as? Map<*, *> ?: return null
        ((player["videoDetails"] as? Map<*, *>)?.get("shortDescription") as? String)?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Texto puro → HTML com links clicáveis e tempos ("12:40") que pulam no vídeo. */
    private fun plainToHtml(text: String, videoUrl: String): String {
        val escaped = com.tubo.android.platform.HtmlText.escape(text)
        val withLinks = Regex("""https?://[^\s<]+""").replace(escaped) { m ->
            val u = m.value.trimEnd('.', ',', ')')
            "<a href=\"$u\">$u</a>" + m.value.removePrefix(u)
        }
        val withTimes = Regex("""(?<![\d:/])(\d{1,2}:)?\d{1,2}:\d{2}(?![\d:])""").replace(withLinks) { m ->
            val parts = m.value.split(':').map { it.toInt() }
            val seconds = parts.fold(0) { acc, n -> acc * 60 + n }
            "<a href=\"$videoUrl&t=${seconds}s\">${m.value}</a>"
        }
        return withTimes.replace("\n", "<br>")
    }

    /** Converte qualquer tipo de descrição para HTML, que a interface sabe mostrar. */
    private fun Description?.toHtml(): String {
        if (this == null) return ""
        val text = content()
        return when (type()) {
            Description.Type.HTML -> text
            else -> com.tubo.android.platform.HtmlText.escape(text).replace("\n", "<br>")
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }
}
