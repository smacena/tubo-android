package com.tubo.android.data

import android.content.Context
import com.tubo.android.data.db.FeedVideo
import com.tubo.android.data.db.Subscription
import com.tubo.android.data.db.TuboDatabase
import com.tubo.android.data.db.WatchProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Tudo que fica salvo no celular: inscrições, feed e progresso dos vídeos. */
object Library {
    private lateinit var db: TuboDatabase
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private const val FEED_MAX_AGE_MS = 90L * 24 * 60 * 60 * 1000
    private const val AUTO_REFRESH_MS = 30L * 60 * 1000

    fun init(context: Context) {
        db = TuboDatabase.get(context)
    }

    // ---------- Inscrições ----------

    val subscriptions: Flow<List<Subscription>> get() = db.subscriptions().observeAll()

    fun isSubscribed(channelUrl: String): Flow<Boolean> = db.subscriptions().observeIsSubscribed(channelUrl)

    suspend fun subscribe(channelUrl: String, name: String, avatar: String?) {
        db.subscriptions().upsert(Subscription(channelUrl, name, avatar, System.currentTimeMillis()))
        // Já traz os vídeos recentes do canal para o feed
        runCatching { refreshChannel(db.subscriptions().all().first { it.url == channelUrl }) }
    }

    suspend fun unsubscribe(channelUrl: String) {
        db.subscriptions().delete(channelUrl)
        db.feed().deleteChannel(channelUrl)
    }

    // ---------- Feed cronológico ----------

    val feed: Flow<List<FeedVideo>> get() = db.feed().observeFeed()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** Quantos canais deram erro na última atualização. */
    private val _lastRefreshErrors = MutableStateFlow(0)
    val lastRefreshErrors: StateFlow<Int> = _lastRefreshErrors.asStateFlow()

    /** Atualiza o feed se a última atualização foi há mais de 30 min. */
    fun refreshFeedIfStale() {
        scope.launch {
            val subs = db.subscriptions().all()
            val now = System.currentTimeMillis()
            if (subs.any { now - it.lastRefreshed > AUTO_REFRESH_MS }) refreshFeed()
        }
    }

    /** Busca os vídeos novos de todos os canais inscritos (4 de cada vez). */
    suspend fun refreshFeed() {
        if (_refreshing.value) return
        _refreshing.value = true
        try {
            val subs = db.subscriptions().all()
            val semaphore = Semaphore(4)
            val errors = coroutineScope {
                subs.map { sub ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit { runCatching { refreshChannel(sub) }.isFailure }
                    }
                }.awaitAll().count { it }
            }
            _lastRefreshErrors.value = errors
            db.feed().deleteOlderThan(System.currentTimeMillis() - FEED_MAX_AGE_MS)
        } finally {
            _refreshing.value = false
        }
    }

    private suspend fun refreshChannel(sub: Subscription) {
        val videos = YouTubeRepository.channelLatestVideos(sub.url)
        val now = System.currentTimeMillis()
        db.feed().upsert(
            videos.mapIndexed { index, v ->
                FeedVideo(
                    url = v.item.url,
                    channelUrl = sub.url,
                    channelName = v.item.channelName ?: sub.name,
                    title = v.item.title,
                    thumbnail = v.item.thumbnail,
                    durationSeconds = v.item.durationSeconds,
                    // Sem data: mantém a ordem do canal logo abaixo de "agora"
                    uploadedAt = v.uploadedAt ?: (now - index * 60_000L),
                    uploadedText = v.item.uploadedText,
                    viewCount = v.item.viewCount,
                    isShort = v.item.isShort,
                    isLive = v.item.isLive,
                )
            },
        )
        db.subscriptions().markRefreshed(sub.url, now)
    }

    // ---------- Progresso (retomar de onde parou) ----------

    /** Fração assistida de cada vídeo (0..1), para a barrinha nas miniaturas. */
    val progressFractions: StateFlow<Map<String, Float>> by lazy {
        db.progress().observeAll()
            .map { list ->
                list.filter { it.durationMs > 0 }
                    .associate { it.url to (it.positionMs.toFloat() / it.durationMs).coerceIn(0f, 1f) }
            }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())
    }

    /** Salva sem depender de quem chamou continuar vivo (ex.: serviço sendo encerrado). */
    fun saveProgressAsync(url: String, positionMs: Long, durationMs: Long) {
        scope.launch { runCatching { saveProgress(url, positionMs, durationMs) } }
    }

    suspend fun saveProgress(url: String, positionMs: Long, durationMs: Long) {
        if (durationMs <= 0) return
        // Perto do fim conta como assistido inteiro
        val pos = if (durationMs - positionMs < 15_000) durationMs else positionMs
        db.progress().upsert(WatchProgress(url, pos, durationMs, System.currentTimeMillis()))
    }

    /** Onde retomar: só se já viu mais de 5 s e não chegou ao fim. */
    suspend fun resumePosition(url: String): Long {
        val p = db.progress().get(url) ?: return 0
        return if (p.positionMs > 5_000 && p.positionMs < p.durationMs - 15_000) p.positionMs else 0
    }
}
