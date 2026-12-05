package com.tubo.android.data

import com.tubo.android.platform.Context
import com.tubo.android.data.db.ChannelGroup
import com.tubo.android.data.db.FeedVideo
import com.tubo.android.data.db.GroupMember
import com.tubo.android.data.db.HistoryEntry
import com.tubo.android.data.db.LocalPlaylist
import com.tubo.android.data.db.Note
import com.tubo.android.data.db.PlaylistEntry
import com.tubo.android.data.db.PlaylistSummary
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
        scope.launch {
            db.playlists().insertIfMissing(
                LocalPlaylist(LocalPlaylist.WATCH_LATER_ID, "assistir depois", 0),
            )
        }
    }

    internal val database: TuboDatabase get() = db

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
        db.groups().removeChannel(channelUrl)
    }

    /**
     * Adiciona várias inscrições de uma vez (importação). Canais já inscritos são
     * ignorados. Depois atualiza o feed em segundo plano. Retorna quantos foram adicionados.
     */
    suspend fun addSubscriptions(channels: List<Pair<String, String>>): Int {
        val existing = db.subscriptions().all().map { it.url }.toSet()
        val now = System.currentTimeMillis()
        val new = channels.distinctBy { it.first }.filter { it.first !in existing }
            .map { (url, name) -> Subscription(url, name, null, now) }
        db.subscriptions().upsertAll(new)
        if (new.isNotEmpty()) scope.launch { refreshFeed() }
        return new.size
    }

    // ---------- Grupos ----------

    val groups: Flow<List<ChannelGroup>> get() = db.groups().observeGroups()

    /** Canais de cada grupo: id do grupo → URLs dos canais. */
    val groupMembers: Flow<Map<Long, Set<String>>>
        get() = db.groups().observeMembers().map { list ->
            list.groupBy { it.groupId }.mapValues { (_, v) -> v.map { it.channelUrl }.toSet() }
        }

    suspend fun createGroup(name: String): Long = db.groups().insertGroup(ChannelGroup(name = name.trim()))
    suspend fun renameGroup(id: Long, name: String) = db.groups().renameGroup(id, name.trim())
    suspend fun deleteGroup(id: Long) {
        db.groups().deleteMembersOf(id)
        db.groups().deleteGroup(id)
    }
    suspend fun setInGroup(groupId: Long, channelUrl: String, inGroup: Boolean) {
        if (inGroup) db.groups().addMember(GroupMember(groupId, channelUrl))
        else db.groups().removeMember(groupId, channelUrl)
    }

    // ---------- Playlists locais e "assistir depois" ----------

    val playlists: Flow<List<PlaylistSummary>> get() = db.playlists().observeSummaries()
    fun playlist(id: Long): Flow<LocalPlaylist?> = db.playlists().observePlaylist(id)
    fun playlistItems(id: Long): Flow<List<PlaylistEntry>> = db.playlists().observeItems(id)
    fun playlistsContaining(url: String): Flow<List<Long>> = db.playlists().observePlaylistsContaining(url)

    suspend fun createPlaylist(name: String): Long =
        db.playlists().insertPlaylist(LocalPlaylist(name = name.trim(), createdAt = System.currentTimeMillis()))
    suspend fun renamePlaylist(id: Long, name: String) = db.playlists().renamePlaylist(id, name.trim())
    suspend fun deletePlaylist(id: Long) {
        db.playlists().clearPlaylist(id)
        if (id != LocalPlaylist.WATCH_LATER_ID) db.playlists().deletePlaylist(id)
    }

    suspend fun addToPlaylist(playlistId: Long, video: VideoItem) {
        db.playlists().addItem(
            PlaylistEntry(
                playlistId, video.url, video.title, video.thumbnail, video.channelName,
                video.durationSeconds, System.currentTimeMillis(),
            ),
        )
    }
    suspend fun removeFromPlaylist(playlistId: Long, url: String) = db.playlists().removeItem(playlistId, url)

    // ---------- Silenciar canal no feed ----------

    suspend fun muteChannel(channelUrl: String, durationMs: Long) =
        db.subscriptions().setMutedUntil(channelUrl, if (durationMs <= 0) 0 else System.currentTimeMillis() + durationMs)

    // ---------- Notas com tempo ----------

    fun notesFor(videoUrl: String): Flow<List<Note>> = db.notes().observeForVideo(videoUrl)
    val allNotes: Flow<List<Note>> get() = db.notes().observeAll()

    suspend fun addNote(videoUrl: String, videoTitle: String, positionMs: Long, text: String) {
        db.notes().insert(Note(videoUrl = videoUrl, videoTitle = videoTitle, positionMs = positionMs, text = text.trim(), createdAt = System.currentTimeMillis()))
    }
    suspend fun updateNote(id: Long, text: String) = db.notes().updateText(id, text.trim())
    suspend fun deleteNote(id: Long) = db.notes().delete(id)

    // ---------- Histórico ----------

    val history: Flow<List<HistoryEntry>> get() = db.history().observe()

    fun recordHistory(video: VideoItem) {
        if (Settings.pauseHistory.value) return
        scope.launch {
            db.history().upsert(
                HistoryEntry(video.url, video.title, video.thumbnail, video.channelName, video.durationSeconds, System.currentTimeMillis()),
            )
        }
    }
    suspend fun removeFromHistory(url: String) = db.history().delete(url)
    suspend fun clearHistory() = db.history().clear()

    // ---------- Feed cronológico ----------

    val feed: Flow<List<FeedVideo>> get() = db.feed().observeFeed()

    /** O mesmo feed, lido uma vez só e repartido entre as abas novidades e estreias. */
    val sharedFeed: StateFlow<List<FeedVideo>?> by lazy {
        db.feed().observeFeed().stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)
    }

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** Quantos canais deram erro na última atualização. */
    private val _lastRefreshErrors = MutableStateFlow(0)
    val lastRefreshErrors: StateFlow<Int> = _lastRefreshErrors.asStateFlow()

    /** Quando foi a última atualização do feed (começo), para não repetir antes de 30 min. */
    @Volatile private var lastFeedRefresh = 0L

    /**
     * Atualiza o feed se a última atualização foi há mais de 30 min. Conta a última
     * tentativa, não cada canal: um canal que falhou (apagado, fora do ar) não faz o app
     * buscar todos de novo a cada volta à aba.
     */
    fun refreshFeedIfStale() {
        scope.launch {
            val now = System.currentTimeMillis()
            if (lastFeedRefresh == 0L) {
                // App acabou de abrir: usa a última atualização gravada nas inscrições
                lastFeedRefresh = db.subscriptions().all().maxOfOrNull { it.lastRefreshed } ?: 0L
            }
            if (now - lastFeedRefresh > AUTO_REFRESH_MS) refreshFeed()
        }
    }

    private val _manualRefresh = MutableStateFlow(false)
    /** Atualização pedida pela pessoa (puxando a tela): só aí aparece a bolinha grande. */
    val manualRefresh: StateFlow<Boolean> = _manualRefresh.asStateFlow()

    /** Andamento: (canais prontos, total). */
    private val _refreshProgress = MutableStateFlow(0 to 0)
    val refreshProgress: StateFlow<Pair<Int, Int>> = _refreshProgress.asStateFlow()

    /** Busca os vídeos novos de todos os canais inscritos (6 de cada vez). */
    suspend fun refreshFeed(manual: Boolean = false) {
        if (manual) _manualRefresh.value = true
        if (_refreshing.value) return
        _refreshing.value = true
        lastFeedRefresh = System.currentTimeMillis()
        try {
            val subs = db.subscriptions().all()
            val semaphore = Semaphore(6)
            val done = java.util.concurrent.atomic.AtomicInteger(0)
            val refreshed = java.util.concurrent.ConcurrentLinkedQueue<String>()
            _refreshProgress.value = 0 to subs.size
            val errors = coroutineScope {
                subs.map { sub ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            runCatching { refreshChannel(sub, markRefreshed = false) }
                                .onSuccess { refreshed.add(sub.url) }
                                .isFailure
                                .also {
                                    // Contador na tela de 10 em 10, para não redesenhar a cada canal
                                    val n = done.incrementAndGet()
                                    if (n % 10 == 0 || n == subs.size) _refreshProgress.value = n to subs.size
                                }
                        }
                    }
                }.awaitAll().count { it }
            }
            // Marca todos de uma vez no fim (cada marcação avulsa redesenhava as listas)
            refreshed.toList().chunked(500).forEach { db.subscriptions().markRefreshedAll(it, lastFeedRefresh) }
            _lastRefreshErrors.value = errors
            db.feed().deleteOlderThan(System.currentTimeMillis() - FEED_MAX_AGE_MS)
        } finally {
            _refreshing.value = false
            _manualRefresh.value = false
        }
    }

    private suspend fun refreshChannel(sub: Subscription, markRefreshed: Boolean = true) {
        // Canais importados chegam sem foto: busca uma vez
        if (sub.avatar == null) {
            runCatching { YouTubeRepository.channelAvatar(sub.url) }.getOrNull()
                ?.let { db.subscriptions().setAvatar(sub.url, it) }
        }
        val videos = YouTubeRepository.channelLatestVideos(sub.url)
        val now = System.currentTimeMillis()
        val existing = db.feed().getAll(videos.map { it.item.url }).associateBy { it.url }
        val fresh = videos.mapIndexed { index, v ->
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
                    isUpcoming = v.upcoming,
                )
            }
        // Só grava o que é novo ou mudou de verdade: canal sem vídeo novo não mexe na lista
        // (gravar à toa fazia a tela de novidades se redesenhar a cada canal)
        val changed = fresh.mapNotNull { f ->
            val old = existing[f.url] ?: return@mapNotNull f
            // Data aproximada ("há 2 dias") muda um pouco a cada leitura: fica a já gravada
            val drift = kotlin.math.abs(f.uploadedAt - old.uploadedAt) < 3L * 24 * 60 * 60 * 1000
            val video = if (!old.isUpcoming && !f.isUpcoming && drift) f.copy(uploadedAt = old.uploadedAt) else f
            val same = old.title == video.title && old.thumbnail == video.thumbnail &&
                old.durationSeconds == video.durationSeconds && old.uploadedAt == video.uploadedAt &&
                old.isShort == video.isShort && old.isLive == video.isLive &&
                old.isUpcoming == video.isUpcoming && old.channelName == video.channelName
            if (same) null else video
        }
        if (changed.isNotEmpty()) db.feed().upsert(changed)
        if (markRefreshed) db.subscriptions().markRefreshed(sub.url, now)
        // Estreia que mudou de horário: reagenda o aviso, se a pessoa pediu
        videos.filter { it.upcoming && it.uploadedAt != null }.forEach { v ->
            PremiereReminders.onPremiereTimeKnown(v.item.url, v.uploadedAt!!)
        }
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
