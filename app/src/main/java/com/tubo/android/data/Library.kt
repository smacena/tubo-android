package com.tubo.android.data

import android.content.Context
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
        try {
            val subs = db.subscriptions().all()
            val semaphore = Semaphore(6)
            val done = java.util.concurrent.atomic.AtomicInteger(0)
            _refreshProgress.value = 0 to subs.size
            val errors = coroutineScope {
                subs.map { sub ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            runCatching { refreshChannel(sub) }.isFailure
                                .also { _refreshProgress.value = done.incrementAndGet() to subs.size }
                        }
                    }
                }.awaitAll().count { it }
            }
            _lastRefreshErrors.value = errors
            db.feed().deleteOlderThan(System.currentTimeMillis() - FEED_MAX_AGE_MS)
        } finally {
            _refreshing.value = false
            _manualRefresh.value = false
        }
    }

    private suspend fun refreshChannel(sub: Subscription) {
        // Canais importados chegam sem foto: busca uma vez
        if (sub.avatar == null) {
            runCatching { YouTubeRepository.channelAvatar(sub.url) }.getOrNull()
                ?.let { db.subscriptions().setAvatar(sub.url, it) }
        }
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
                    isUpcoming = v.upcoming,
                )
            },
        )
        db.subscriptions().markRefreshed(sub.url, now)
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
