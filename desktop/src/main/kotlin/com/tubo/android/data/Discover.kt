package com.tubo.android.data

import com.tubo.android.platform.Context
import com.tubo.android.player.PlaybackRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Recomendações calculadas NO CELULAR, sem conta: parte dos vídeos que você assistiu,
 * junta os "relacionados" de cada um e dá pontos. Vídeo que aparece em vários sobe.
 * Mostra só canais que você ainda não segue (os seguidos já estão em "novidades").
 */
object Discover {
    data class Recommendation(val video: VideoItem, val reasons: List<String>, val score: Double)
    data class SuggestedChannel(val name: String, val url: String, val avatar: String?, val count: Int)

    data class State(
        val items: List<Recommendation> = emptyList(),
        val channels: List<SuggestedChannel> = emptyList(),
        val updatedAt: Long = 0,
        val loading: Boolean = false,
        val progress: String = "",
        val noSeeds: Boolean = false,
    )

    private const val MAX_SEEDS = 12
    private const val PER_CHANNEL = 2
    private const val STALE_MS = 4L * 60 * 60 * 1000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var cacheFile: File? = null

    fun init(context: Context) {
        cacheFile = File(context.filesDir, "descobrir.json")
        scope.launch { runCatching { load() } }
    }

    fun refreshIfStale() {
        val s = _state.value
        if (!s.loading && System.currentTimeMillis() - s.updatedAt > STALE_MS) refresh()
    }

    fun refresh() {
        if (_state.value.loading) return
        _state.value = _state.value.copy(loading = true, progress = "analisando o que você assistiu…")
        scope.launch {
            runCatching { compute() }
                .onFailure { _state.value = _state.value.copy(loading = false, progress = "") }
        }
    }

    /** Tira um canal das recomendações na hora (e para sempre, via ajustes). */
    fun hideChannel(channelUrl: String) {
        Settings.blockChannel(channelUrl)
        val s = _state.value
        _state.value = s.copy(
            items = s.items.filter { it.video.channelUrl != channelUrl },
            channels = s.channels.filter { it.url != channelUrl },
        )
    }

    private suspend fun compute() {
        // Sementes: o que você assistiu por último; sem histórico, os vídeos novos dos canais seguidos
        val history = Library.history.first()
        val subs = Library.subscriptions.first()
        val seeds: List<Pair<String, String>> = history.take(MAX_SEEDS).map { it.url to it.title }
            .ifEmpty { Library.feed.first().take(8).map { it.url to it.title } }
        if (seeds.isEmpty()) {
            _state.value = State(noSeeds = true, updatedAt = System.currentTimeMillis())
            return
        }

        val done = AtomicInteger(0)
        val semaphore = Semaphore(3)
        val related: List<Pair<Int, List<VideoItem>>> = coroutineScope {
            seeds.mapIndexed { i, (url, _) ->
                async {
                    semaphore.withPermit {
                        val list = runCatching {
                            val d = PlaybackRegistry.details(url) ?: YouTubeRepository.video(url).also(PlaybackRegistry::putDetails)
                            d.related.filterIsInstance<VideoItem>()
                        }.getOrDefault(emptyList())
                        _state.value = _state.value.copy(progress = "analisando ${done.incrementAndGet()} de ${seeds.size}…")
                        i to list
                    }
                }
            }.awaitAll()
        }

        val watched = history.map { it.url }.toSet()
        val progress = Library.progressFractions.value
        val subscribed = subs.map { it.url }.toSet()
        val blocked = Settings.blockedChannels.value
        val hideShorts = Settings.hideShorts.value

        val scores = HashMap<String, Double>()
        val reasons = HashMap<String, MutableList<String>>()
        val videos = HashMap<String, VideoItem>()
        val channelScore = HashMap<String, Double>()
        val channelInfo = HashMap<String, VideoItem>()
        val channelCount = HashMap<String, Int>()

        related.forEach { (seedIndex, list) ->
            val weight = 1.0 - seedIndex * 0.05 // sementes mais recentes valem mais
            val seedTitle = seeds[seedIndex].second
            list.forEach { v ->
                val ch = v.channelUrl ?: return@forEach
                if (ch in subscribed || ch in blocked) return@forEach
                if (v.url in watched || (progress[v.url] ?: 0f) > 0.8f) return@forEach
                if (hideShorts && v.isShort) return@forEach
                scores[v.url] = (scores[v.url] ?: 0.0) + weight
                videos[v.url] = v
                reasons.getOrPut(v.url) { mutableListOf() }.let { if (seedTitle !in it && it.size < 2) it += seedTitle }
                channelScore[ch] = (channelScore[ch] ?: 0.0) + weight
                channelCount[ch] = (channelCount[ch] ?: 0) + 1
                channelInfo.putIfAbsent(ch, v)
            }
        }

        val maxChannel = channelScore.values.maxOrNull() ?: 1.0
        val ranked = videos.values
            .map { v -> Recommendation(v, reasons[v.url].orEmpty(), (scores[v.url] ?: 0.0) + 0.5 * (channelScore[v.channelUrl] ?: 0.0) / maxChannel) }
            .sortedByDescending { it.score }
        // Variedade: no máximo 2 vídeos por canal
        val perChannel = HashMap<String, Int>()
        val items = ranked.filter { r ->
            val ch = r.video.channelUrl ?: ""
            val n = perChannel[ch] ?: 0
            if (n >= PER_CHANNEL) false else { perChannel[ch] = n + 1; true }
        }.take(60)

        val channels = channelScore.entries
            .filter { (channelCount[it.key] ?: 0) >= 2 }
            .sortedByDescending { it.value }
            .take(12)
            .mapNotNull { (url, _) ->
                val v = channelInfo[url] ?: return@mapNotNull null
                SuggestedChannel(v.channelName ?: "canal", url, v.channelAvatar, channelCount[url] ?: 0)
            }

        _state.value = State(items, channels, System.currentTimeMillis())
        runCatching { save() }
    }

    // ---------- Guardar no celular (abre na hora da próxima vez) ----------

    private fun save() {
        val s = _state.value
        val json = JSONObject()
            .put("updatedAt", s.updatedAt)
            .put("items", JSONArray(s.items.map { r ->
                JSONObject().put("url", r.video.url).put("title", r.video.title).put("thumb", r.video.thumbnail)
                    .put("channel", r.video.channelName).put("channelUrl", r.video.channelUrl).put("avatar", r.video.channelAvatar)
                    .put("duration", r.video.durationSeconds).put("views", r.video.viewCount).put("uploaded", r.video.uploadedText)
                    .put("score", r.score).put("reasons", JSONArray(r.reasons))
            }))
            .put("channels", JSONArray(s.channels.map { c ->
                JSONObject().put("name", c.name).put("url", c.url).put("avatar", c.avatar).put("count", c.count)
            }))
        cacheFile?.writeText(json.toString())
    }

    private fun load() {
        val f = cacheFile ?: return
        if (!f.exists()) return
        val o = JSONObject(f.readText())
        fun JSONObject.str(k: String) = if (isNull(k)) null else optString(k)
        val items = o.optJSONArray("items")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map { j ->
                Recommendation(
                    VideoItem(
                        url = j.getString("url"), title = j.optString("title"), thumbnail = j.str("thumb"),
                        channelName = j.str("channel"), channelUrl = j.str("channelUrl"),
                        durationSeconds = j.optLong("duration"), viewCount = j.optLong("views", -1),
                        uploadedText = j.str("uploaded"), isLive = false, isShort = false, channelAvatar = j.str("avatar"),
                    ),
                    j.optJSONArray("reasons")?.let { r -> (0 until r.length()).map { r.getString(it) } }.orEmpty(),
                    j.optDouble("score"),
                )
            }
        }.orEmpty()
        val channels = o.optJSONArray("channels")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map { j ->
                SuggestedChannel(j.optString("name"), j.getString("url"), j.str("avatar"), j.optInt("count"))
            }
        }.orEmpty()
        if (_state.value.updatedAt == 0L) _state.value = State(items, channels, o.optLong("updatedAt"))
    }
}
