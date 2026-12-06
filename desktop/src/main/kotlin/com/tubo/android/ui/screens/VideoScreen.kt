package com.tubo.android.ui.screens

import com.tubo.android.platform.Uri
import com.tubo.android.ui.annotatedFromHtml
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.WatchLater
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import com.tubo.android.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.tubo.android.data.Comment
import com.tubo.android.data.LinkResolver
import com.tubo.android.data.Library
import com.tubo.android.data.ListItem
import com.tubo.android.data.db.LocalPlaylist
import com.tubo.android.data.toVideoItem
import com.tubo.android.data.Settings
import com.tubo.android.data.VideoAction
import com.tubo.android.data.VideoItem
import com.tubo.android.data.VideoDetails
import com.tubo.android.data.YouTubeRepository
import com.tubo.android.player.PlaybackRegistry
import com.tubo.android.player.PlayerConnection
import com.tubo.android.player.PlayerUiState
import com.tubo.android.player.PlayerModes
import com.tubo.android.player.SubtitleOption
import com.tubo.android.ui.Format
import com.tubo.android.ui.Screen
import com.tubo.android.ui.components.ErrorMessage
import com.tubo.android.ui.components.ListItemRow
import com.tubo.android.ui.components.LocalVideoMenu
import com.tubo.android.ui.components.Loading
import com.tubo.android.ui.components.PivotHeaders
import com.tubo.android.ui.components.SubscribeButton
import com.tubo.android.ui.components.rememberBranding
import com.tubo.android.ui.components.metroTilt
import com.tubo.android.ui.components.VideoSurface
import com.tubo.android.ui.components.friendlyMessage
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.Page

class VideoViewModel(private val url: String) : ViewModel() {
    var details by mutableStateOf<VideoDetails?>(PlaybackRegistry.details(url))
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var playError by mutableStateOf<String?>(null)

    val comments = mutableStateListOf<Comment>()
    var commentsLoading by mutableStateOf(false)
        private set
    var commentsDisabled by mutableStateOf(false)
        private set
    var commentsError by mutableStateOf<String?>(null)
        private set
    private var commentsHandle: YouTubeRepository.CommentsHandle? = null
    private var commentsNext: Page? = null
    private var commentsStarted = false

    init {
        if (details == null) load()
    }

    fun load() {
        error = null
        viewModelScope.launch {
            runCatching { YouTubeRepository.video(url) }
                .onSuccess {
                    PlaybackRegistry.putDetails(it)
                    details = it
                }
                .onFailure { e ->
                    com.tubo.android.platform.Log.e("VideoViewModel", "falha ao abrir o vídeo $url", e)
                    offline = com.tubo.android.download.Downloads.completed(url)
                    if (offline == null) error = e.friendlyMessage()
                }
        }
    }

    /** Sem internet, mas o vídeo foi baixado: toca o arquivo. */
    var offline by mutableStateOf<com.tubo.android.data.db.Download?>(null)
        private set

    /** Respostas abertas de cada comentário (pela posição na lista). */
    class Replies {
        val items = mutableStateListOf<Comment>()
        var next by mutableStateOf<Page?>(null)
        var open by mutableStateOf(true)
        var loading by mutableStateOf(false)
        var error by mutableStateOf<String?>(null)
        var started = false
    }

    val replies = androidx.compose.runtime.mutableStateMapOf<Int, Replies>()

    /** Clique em "N respostas": abre (carregando na primeira vez) ou fecha. */
    fun toggleReplies(index: Int) {
        val r = replies[index]
        if (r != null && r.started) { r.open = !r.open; return }
        loadReplies(index)
    }

    /** Carrega a primeira página de respostas ou a seguinte ("mais respostas"). */
    fun loadReplies(index: Int) {
        val comment = comments.getOrNull(index) ?: return
        val handle = commentsHandle ?: return
        val r = replies.getOrPut(index) { Replies() }
        val page = if (r.started) r.next else comment.replies
        if (page == null || r.loading) return
        r.loading = true
        r.error = null
        r.open = true
        viewModelScope.launch {
            runCatching { YouTubeRepository.commentReplies(handle, page) }
                .onSuccess {
                    r.started = true
                    r.items.addAll(it.items)
                    r.next = it.next
                }
                .onFailure { r.error = it.friendlyMessage() }
            r.loading = false
        }
    }

    fun loadComments() {
        if (commentsStarted && commentsNext == null && commentsError == null) return
        if (commentsLoading) return
        commentsLoading = true
        commentsError = null
        viewModelScope.launch {
            runCatching {
                val handle = commentsHandle
                val next = commentsNext
                if (handle != null && next != null) {
                    YouTubeRepository.commentsMore(handle, next)
                } else if (!commentsStarted) {
                    val first = YouTubeRepository.comments(url)
                    if (first == null) {
                        commentsDisabled = true
                        null
                    } else {
                        commentsHandle = first.first
                        first.second
                    }
                } else {
                    null
                }
            }.onSuccess { page ->
                commentsStarted = true
                if (page != null) {
                    comments.addAll(page.items)
                    commentsNext = page.next
                } else {
                    commentsNext = null
                }
            }.onFailure {
                com.tubo.android.platform.Log.e("VideoViewModel", "falha nos comentários de $url", it)
                commentsError = it.friendlyMessage() + " (" + it::class.java.simpleName + ": " + (it.message ?: "").take(80) + ")"
            }
            commentsLoading = false
        }
    }
}

@Composable
fun VideoScreen(
    url: String,
    connection: PlayerConnection,
    fullscreen: Boolean,
    inPip: Boolean,
    onFullscreenChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onOpen: (Screen) -> Unit,
    onOpenItem: (ListItem) -> Unit,
    onBackgroundPlay: () -> Unit,
    onEnterPip: () -> Unit,
) {
    val vm: VideoViewModel = viewModel { VideoViewModel(url) }
    val controller by connection.controller.collectAsState()
    val playerState by connection.state.collectAsState()
    val scope = rememberCoroutineScope()

    // Começa a tocar quando os detalhes chegam (se este vídeo ainda não é o atual)
    val details = vm.details
    LaunchedEffect(details, controller) {
        if (details != null && controller != null && connection.needsStart(details.url)) {
            runCatching { connection.play(details) }
                .onFailure {
                    com.tubo.android.platform.Log.e("VideoScreen", "falha ao preparar o vídeo ${details.url}", it)
                    vm.playError = it.friendlyMessage()
                }
        }
    }

    // Fila: próximo (algum vídeo na fila além do atual) e anterior (vídeo de antes na fila)
    val queue by com.tubo.android.data.Queue.items.collectAsState(initial = emptyList())
    val back by com.tubo.android.player.QueueNav.back.collectAsState()
    val hasNext = queue.any { it.url != playerState.mediaId }
    val hasPrevious = back.isNotEmpty()

    // Tela cheia: só o vídeo, ocupando a janela (que o Main.kt maximiza)
    if (fullscreen) {
        FullscreenVideo(connection) { onFullscreenChange(false) }
        return
    }
    // Janela flutuante: só o vídeo
    if (inPip) {
        Box(Modifier.fillMaxSize()) {
            VideoSurface(
                player = controller,
                showControls = !inPip,
                onFullscreenToggle = if (inPip) null else onFullscreenChange,
                fullscreen = fullscreen,
                modifier = Modifier.fillMaxSize(),
                hasNext = hasNext, hasPrevious = hasPrevious,
                onNext = connection::queueNext, onPrevious = connection::queuePrevious,
            )
            TranslatedSubtitleOverlay(connection, small = inPip, modifier = Modifier.align(Alignment.BottomCenter))
        }
        return
    }

    // Tela larga (tablet, dobrável aberto): vídeo e detalhes à esquerda, relacionados à direita
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    val wide = maxWidth >= 840.dp || (maxWidth >= 600.dp && maxWidth > maxHeight)
    Row(Modifier.fillMaxSize()) {
    Column(if (wide) Modifier.weight(0.62f).fillMaxHeight() else Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            VideoSurface(
                player = controller,
                showControls = true,
                onFullscreenToggle = onFullscreenChange,
                modifier = Modifier.fillMaxSize(),
                hasNext = hasNext, hasPrevious = hasPrevious,
                onNext = connection::queueNext, onPrevious = connection::queuePrevious,
            )
            TranslatedSubtitleOverlay(connection, small = false, modifier = Modifier.align(Alignment.BottomCenter))
            // Fundo escuro para as setas aparecerem mesmo sobre um vídeo claro
            Row(Modifier.align(Alignment.TopStart).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.background(androidx.compose.ui.graphics.Color(0x99000000), androidx.compose.foundation.shape.CircleShape),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "voltar", tint = androidx.compose.ui.graphics.Color.White)
                }
                IconButton(
                    onClick = onHome,
                    modifier = Modifier.background(androidx.compose.ui.graphics.Color(0x99000000), androidx.compose.foundation.shape.CircleShape),
                ) {
                    Icon(Icons.Filled.Home, contentDescription = "menu principal", tint = androidx.compose.ui.graphics.Color.White)
                }
            }
        }

        val offline = vm.offline
        LaunchedEffect(offline, controller) {
            if (offline != null && controller != null && playerState.mediaId != offline.url) connection.playOffline(offline)
        }
        when {
            details == null && offline != null -> Column(Modifier.padding(16.dp)) {
                Text(offline.title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
                Text(
                    Format.joinDot(offline.channelName, "sem internet: tocando o arquivo baixado"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            details == null && vm.error != null -> ErrorMessage(vm.error!!, onRetry = vm::load)
            details == null -> Loading()
            else -> VideoDetailsList(
                details = details,
                vm = vm,
                playerState = playerState,
                connection = connection,
                onOpen = onOpen,
                onOpenItem = onOpenItem,
                onBackgroundPlay = onBackgroundPlay,
                onEnterPip = onEnterPip,
                onChangeQuality = { h -> scope.launch { runCatching { connection.changeQuality(details, h) } } },
                showRelated = !wide,
            )
        }
    }
    // O espaço dos relacionados já fica reservado enquanto carrega: o vídeo não abre "expandido" e depois encolhe
    if (wide) {
        if (details != null) RelatedPane(details, onOpenItem, Modifier.weight(0.38f).fillMaxHeight())
        else Box(Modifier.weight(0.38f).fillMaxHeight())
    }
    }
    }
}

/** Coluna de relacionados ao lado do vídeo, nas telas largas. */
@Composable
private fun RelatedPane(details: VideoDetails, onOpenItem: (ListItem) -> Unit, modifier: Modifier = Modifier) {
    val hideShorts by Settings.hideShorts.collectAsState()
    val related = if (hideShorts) details.related.filterNot { it is VideoItem && it.isShort } else details.related
    LazyColumn(modifier) {
        item(key = "titulo") {
            Text(
                "relacionados",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        items(related, key = { "r|" + it.url }) { item -> ListItemRow(item, onOpenItem) }
    }
}

@Composable
private fun VideoDetailsList(
    details: VideoDetails,
    vm: VideoViewModel,
    playerState: PlayerUiState,
    connection: PlayerConnection,
    onOpen: (Screen) -> Unit,
    onOpenItem: (ListItem) -> Unit,
    onBackgroundPlay: () -> Unit,
    onEnterPip: () -> Unit,
    onChangeQuality: (Int) -> Unit,
    showRelated: Boolean = true,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var tab by remember { mutableStateOf(0) }
    // Relacionados na coluna ao lado: aqui ficam só comentários e notas
    if (!showRelated && tab == 0) tab = 1
    var descriptionExpanded by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val isCurrent = playerState.mediaId == details.url
    val translation by connection.translation.collectAsState()
    val translationState = translation?.state?.collectAsState()?.value
    val hideShorts by Settings.hideShorts.collectAsState()
    val scope = rememberCoroutineScope()
    val videoMenu = LocalVideoMenu.current
    val containingFlow = remember(details.url) { Library.playlistsContaining(details.url) }
    val containing by containingFlow.collectAsState(initial = emptyList())
    val inWatchLater = LocalPlaylist.WATCH_LATER_ID in containing
    val podcast by PlayerModes.podcast.collectAsState()
    val sleepAt by PlayerModes.sleepAt.collectAsState()
    val limitReached by PlayerModes.limitReached.collectAsState()
    val notesFlow = remember(details.url) { Library.notesFor(details.url) }
    val notes by notesFlow.collectAsState(initial = emptyList())
    var addingNoteAt by remember { mutableStateOf<Long?>(null) }
    val queueItems by com.tubo.android.data.Queue.items.collectAsState(initial = emptyList())
    val queueCount = queueItems.size
    val downloadFlow = remember(details.url) { com.tubo.android.download.Downloads.observe(details.url) }
    val download by downloadFlow.collectAsState(initial = null)

    // Comentários: carrega a primeira página ao abrir a aba e mais ao chegar no fim
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 4
        }
    }
    LaunchedEffect(tab, vm.comments.size) {
        if (tab == 1) snapshotFlow { nearEnd }.collect { if (it) vm.loadComments() }
    }

    val linkColor = MaterialTheme.colorScheme.primary
    val description = remember(details.description) {
        annotatedFromHtml(
            details.description,
            linkStyles = TextLinkStyles(SpanStyle(color = linkColor)),
            linkInteractionListener = { link ->
                val target = (link as? LinkAnnotation.Url)?.url ?: return@annotatedFromHtml
                handleLink(target, details, connection, onOpen) { uriHandler.openUri(it) }
            },
        )
    }

    // Faixas de áudio do vídeo (idiomas / dublagem), quando há mais de uma
    val audioOptions = remember(details.url) { connection.audioOptions(details) }
    var selectedAudio by remember(details.url) { mutableStateOf(connection.selectedAudioId(details)) }

    // Botões abaixo do vídeo, na ordem e com os escondidos dos ajustes; usados nos dois estilos
    val roundBar by Settings.roundButtonBar.collectAsState()
    val actionSpecs = mutableListOf<ActionSpec>()
    fun ActionTile(icon: ImageVector, label: String, onClick: () -> Unit) { actionSpecs += ActionSpec(icon, label, onClick) }
    val order by Settings.actionOrder.collectAsState()
    val hidden by Settings.hiddenActions.collectAsState()
    order.filter { it !in hidden }.forEach { action ->
        when (action) {
            VideoAction.QUEUE -> ActionTile(
                Icons.AutoMirrored.Filled.QueueMusic,
                if (queueCount > 0) "fila ($queueCount)" else "fila",
            ) { dialog = "queue" }
            VideoAction.SPEED -> ActionTile(Icons.Filled.Speed, Format.speed(playerState.speed)) { dialog = "speed" }
            VideoAction.QUALITY -> if (playerState.availableHeights.isNotEmpty()) {
                ActionTile(
                    Icons.Filled.HighQuality,
                    when {
                        playerState.autoQuality && playerState.height > 0 -> "auto ${playerState.height}p"
                        playerState.autoQuality || playerState.height <= 0 -> "auto"
                        else -> "${playerState.height}p"
                    },
                ) { dialog = "quality" }
            }
            VideoAction.SUBTITLES -> if (playerState.subtitles.isNotEmpty() || translation != null || connection.canTranslate()) {
                ActionTile(
                    Icons.Filled.Subtitles,
                    translationState?.let { if (it.done) "pt traduzida" else it.status }
                        ?: playerState.subtitles.firstOrNull { it.selected }?.language ?: "legendas",
                ) { dialog = "subs" }
            }
            VideoAction.AUDIO -> if (audioOptions.size > 1) {
                ActionTile(Icons.Filled.Language, audioOptions.firstOrNull { it.id == selectedAudio }?.shortLabel ?: "áudio") { dialog = "audio" }
            }
            VideoAction.CHAPTERS -> if (details.chapters.isNotEmpty()) {
                ActionTile(Icons.AutoMirrored.Filled.List, "capítulos") { dialog = "chapters" }
            }
            VideoAction.WATCH_LATER -> ActionTile(
                if (inWatchLater) Icons.Filled.WatchLater else Icons.Outlined.WatchLater,
                if (inWatchLater) "na lista" else "depois",
            ) {
                scope.launch {
                    if (inWatchLater) Library.removeFromPlaylist(LocalPlaylist.WATCH_LATER_ID, details.url)
                    else Library.addToPlaylist(LocalPlaylist.WATCH_LATER_ID, details.toVideoItem())
                }
            }
            VideoAction.SAVE -> ActionTile(Icons.AutoMirrored.Filled.PlaylistAdd, "salvar") { videoMenu(details.toVideoItem()) }
            VideoAction.DOWNLOAD -> {
                val dl = download
                ActionTile(
                    if (dl?.isDone == true) Icons.Filled.DownloadDone else Icons.Filled.Download,
                    when {
                        dl == null -> "baixar"
                        dl.isDone -> "baixado"
                        dl.status == "failed" -> "falhou"
                        dl.totalBytes > 0 -> "${(dl.downloadedBytes * 100 / dl.totalBytes)}%"
                        else -> "na fila"
                    },
                ) { dialog = if (dl == null || dl.status == "failed") "download" else "downloaded" }
            }
            VideoAction.CAST -> ActionTile(Icons.Filled.Cast, "transmitir") { dialog = "cast" }
            VideoAction.PIP -> ActionTile(Icons.Filled.PictureInPictureAlt, "janela", onClick = onEnterPip)
            VideoAction.BACKGROUND -> ActionTile(Icons.Filled.Headphones, "minimizar tocando", onClick = onBackgroundPlay)
            VideoAction.PODCAST -> ActionTile(Icons.Filled.Podcasts, if (podcast) "podcast ✓" else "podcast") {
                scope.launch { runCatching { connection.setPodcast(details, !podcast) } }
            }
            VideoAction.TIMER -> ActionTile(Icons.Filled.Bedtime, if (sleepAt > 0) "timer ✓" else "timer") { dialog = "sleep" }
            VideoAction.YOUTUBE -> ActionTile(Icons.Filled.OpenInNew, "YouTube") {
                val pos = connection.controller.value?.currentPosition ?: 0
                connection.pause()
                openInYouTube(context, details.url, pos)
            }
            VideoAction.SHARE -> ActionTile(Icons.Filled.Share, "copiar link") {
                com.tubo.android.platform.SystemActions.copy(details.url)
                com.tubo.android.platform.Toast.makeText(context, "link copiado", com.tubo.android.platform.Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
            item(key = "title") {
                Column(Modifier.padding(16.dp)) {
                    val branding = rememberBranding(details.url)?.let { b ->
                        b.copy(title = b.title?.takeIf { com.tubo.android.data.DeArrow.sameLanguage(details.title, it) })
                    }
                    Text(branding?.title ?: details.title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
                    if (branding?.title != null) {
                        Text(
                            "título original: ${details.title}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    if (limitReached) {
                        Text(
                            "limite diário atingido. Para assistir mais hoje, mude o limite nos ajustes.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    Text(
                        Format.joinDot(
                            if (details.isLive) "ao vivo" else Format.views(details.viewCount),
                            Format.ago(details.uploadedText),
                            if (details.likeCount > 0) "${Format.compact(details.likeCount)} curtidas" else null,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    (vm.playError ?: playerState.error?.takeIf { isCurrent })?.let {
                        Text(
                            "não foi possível tocar: $it (clique aqui para copiar)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 4.dp).clickable {
                                com.tubo.android.platform.SystemActions.copy("Tubo ${com.tubo.android.BuildConfig.VERSION_NAME}: não foi possível tocar ${details.url}: $it")
                            },
                        )
                    }
                }
            }

            if (!roundBar) item(key = "actions") {
                // Todos os botões à vista (no computador a fileira não rola com o dedo e o último ficava escondido)
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    actionSpecs.forEach { ActionTileView(it.icon, it.label, it.onClick) }
                }
            }

            item(key = "channel") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = details.channelUrl.isNotEmpty()) { onOpen(Screen.Channel(details.channelUrl)) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AsyncImage(
                        model = details.channelAvatar,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(details.channelName, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                        if (details.subscriberCount >= 0) {
                            Text(Format.subscribers(details.subscriberCount), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (details.channelUrl.isNotEmpty()) {
                        SubscribeButton(details.channelUrl, details.channelName, details.channelAvatar)
                    }
                }
            }

            if (details.description.isNotBlank()) {
                item(key = "description") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { descriptionExpanded = !descriptionExpanded }
                            .padding(12.dp),
                    ) {
                        Text(
                            description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = if (descriptionExpanded) Int.MAX_VALUE else 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (descriptionExpanded) "mostrar menos" else "mostrar mais",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }

            item(key = "pivot") {
                PivotHeaders(
                    titles = if (showRelated) listOf("relacionados", "comentários", "notas") else listOf("comentários", "notas"),
                    selected = if (showRelated) tab else tab - 1,
                    onSelect = { tab = if (showRelated) it else it + 1 },
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                )
            }

            if (tab == 2) {
                item(key = "add-note") {
                    val pos = controllerPosition(connection)
                    Text(
                        "+ nota em ${Format.duration(pos / 1000).ifEmpty { "0:00" }}",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().clickable { addingNoteAt = connection.controller.value?.currentPosition ?: 0 }.padding(16.dp),
                    )
                }
                if (notes.isEmpty()) item { InfoLine("Anote trechos importantes. Tocar no tempo volta ao ponto do vídeo.") }
                items(notes, key = { "n|" + it.id }) { note ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            Format.duration(note.positionMs / 1000).ifEmpty { "0:00" },
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primary)
                                .clickable { connection.seekTo(note.positionMs) }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                        Text(note.text, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                        IconButton(onClick = { scope.launch { Library.deleteNote(note.id) } }) {
                            Icon(Icons.Filled.Close, contentDescription = "apagar nota", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else if (tab == 0) {
                val related = if (hideShorts) details.related.filterNot { it is VideoItem && it.isShort } else details.related
                items(related, key = { "r|" + it.url }) { item ->
                    ListItemRow(item, onOpenItem)
                }
            } else {
                when {
                    vm.commentsDisabled -> item { InfoLine("os comentários estão desativados neste vídeo") }
                    vm.comments.isEmpty() && vm.commentsError != null -> item {
                        ErrorMessage(vm.commentsError!!, onRetry = vm::loadComments)
                    }
                    else -> items(vm.comments.size) { i ->
                        Column {
                            CommentRow(vm.comments[i], onReplies = { vm.toggleReplies(i) })
                            vm.replies[i]?.let { r -> RepliesBlock(r, onMore = { vm.loadReplies(i) }) }
                        }
                    }
                }
                if (vm.commentsLoading) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            com.tubo.android.ui.components.MetroProgress()
                        }
                    }
                }
            }
        }
        if (roundBar && actionSpecs.isNotEmpty()) RoundActionBar(actionSpecs)
    }

    addingNoteAt?.let { at ->
        com.tubo.android.ui.components.TextInputDialog(
            "nota em ${Format.duration(at / 1000).ifEmpty { "0:00" }}",
            confirmLabel = "salvar",
            onDismiss = { addingNoteAt = null },
        ) { text ->
            addingNoteAt = null
            scope.launch { Library.addNote(details.url, details.title, at, text) }
        }
    }

    when (dialog) {
        "speed" -> SpeedDialog(playerState.speed, onDismiss = { dialog = null }) { connection.setSpeed(it) }
        "quality" -> ChoiceDialog(
            title = "qualidade",
            options = listOf("automática (conforme a internet)" to com.tubo.android.player.AUTO_QUALITY) +
                playerState.availableHeights.sortedDescending().map { "${it}p" to it },
            selected = if (playerState.autoQuality) com.tubo.android.player.AUTO_QUALITY else playerState.height,
            onDismiss = { dialog = null },
        ) { onChangeQuality(it); dialog = null }
        "audio" -> ChoiceDialog(
            title = "faixa de áudio",
            options = audioOptions.map { it.label to it.id },
            selected = selectedAudio,
            onDismiss = { dialog = null },
        ) { id ->
            selectedAudio = id
            dialog = null
            scope.launch { runCatching { connection.selectAudioTrack(details, id) } }
        }
        "chapters" -> ChoiceDialog(
            title = "capítulos",
            options = details.chapters.map { "${Format.duration(it.startSeconds.toLong()).ifEmpty { "0:00" }}  ${it.title}" to it.startSeconds },
            selected = null,
            onDismiss = { dialog = null },
        ) { connection.seekTo(it * 1000L); dialog = null }
        "download" -> {
            val avc = details.info.videoOnlyStreams.orEmpty()
                .filter { it.codec?.startsWith("avc1") == true && it.height in 1..1080 }
            val heights = avc.map { it.height }.distinct().sortedDescending()
            val audioBytes = details.info.audioStreams.orEmpty()
                .filter { it.format == org.schabi.newpipe.extractor.MediaFormat.M4A }
                .maxByOrNull { it.averageBitrate }?.itagItem?.contentLength?.takeIf { it > 0 } ?: 0L
            fun size(bytes: Long) = when {
                bytes <= 0 -> ""
                bytes >= 1_000_000_000 -> " · ~%.1f GB".format(bytes / 1e9)
                else -> " · ~%.0f MB".format(bytes / 1e6)
            }
            fun videoBytes(h: Int) = avc.filter { it.height == h }.maxOfOrNull { it.itagItem?.contentLength ?: 0L } ?: 0L
            ChoiceDialog(
                title = "baixar",
                options = heights.map { h ->
                    val v = videoBytes(h)
                    "vídeo ${h}p" + size(if (v > 0) v + audioBytes else 0) to h
                } + listOfNotNull(("vídeo (qualidade básica)" to 360).takeIf { heights.isEmpty() }) +
                    ("só áudio" + size(audioBytes) to 0),
                selected = null,
                onDismiss = { dialog = null },
            ) { h ->
                dialog = null
                scope.launch { com.tubo.android.download.Downloads.start(context, details.toVideoItem(), h) }
            }
        }
        "downloaded" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(if (download?.isDone == true) "baixado" else "baixando") },
            text = { Text(if (download?.isDone == true) "Este vídeo toca do computador, sem gastar internet." else "O download continua mesmo com o app fechado.") },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("ok") } },
            dismissButton = {
                TextButton(onClick = {
                    dialog = null
                    scope.launch { com.tubo.android.download.Downloads.delete(context, details.url) }
                }) { Text(if (download?.isDone == true) "apagar download" else "cancelar") }
            },
        )
        "queue" -> com.tubo.android.ui.components.QueueDialog(
            currentUrl = details.url,
            onDismiss = { dialog = null },
        ) { url ->
            dialog = null
            onOpen(Screen.Video(url))
        }
        "cast" -> com.tubo.android.ui.components.CastDialog(onDismiss = { dialog = null }) { target ->
            dialog = null
            val pos = connection.controller.value?.currentPosition ?: 0
            connection.pause()
            com.tubo.android.cast.CastController.start(context, target, details, pos)
        }
        "sleep" -> ChoiceDialog(
            title = "timer para dormir",
            options = listOf("desligado" to 0, "15 min" to 15, "30 min" to 30, "45 min" to 45, "1 hora" to 60, "1h30" to 90),
            selected = null,
            onDismiss = { dialog = null },
        ) { PlayerModes.setSleepTimer(it); dialog = null }
        "subs" -> SubtitleDialog(
            playerState.subtitles,
            canTranslate = connection.canTranslate(),
            translating = translation != null,
            onTranslate = {
                dialog = null
                if (!connection.startTranslation()) {
                    com.tubo.android.platform.Toast.makeText(context, "não foi possível traduzir esta legenda", com.tubo.android.platform.Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { dialog = null },
        ) {
            connection.selectSubtitle(it); dialog = null
        }
    }
}

/** Conteúdo da janela de tela cheia: só o vídeo, com os controles e a legenda. */
@Composable
fun FullscreenVideo(connection: PlayerConnection, onExit: () -> Unit) {
    val controller by connection.controller.collectAsState()
    val playerState by connection.state.collectAsState()
    val queue by com.tubo.android.data.Queue.items.collectAsState(initial = emptyList())
    val back by com.tubo.android.player.QueueNav.back.collectAsState()
    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
        VideoSurface(
            player = controller,
            showControls = true,
            onFullscreenToggle = { onExit() },
            fullscreen = true,
            modifier = Modifier.fillMaxSize(),
            hasNext = queue.any { it.url != playerState.mediaId }, hasPrevious = back.isNotEmpty(),
            onNext = connection::queueNext, onPrevious = connection::queuePrevious,
        )
        TranslatedSubtitleOverlay(connection, small = false, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

/** Legenda (escolhida ou traduzida) desenhada pelo app, centralizada embaixo do vídeo. */
@Composable
private fun TranslatedSubtitleOverlay(connection: PlayerConnection, small: Boolean, modifier: Modifier = Modifier) {
    val translation by connection.translation.collectAsState()
    val active by connection.subtitle.collectAsState()
    val t = translation
    val a = active
    if (t == null && a == null) return
    val tstate = t?.state?.collectAsState()
    val text by produceState<String?>(null, t, a, tstate?.value) {
        while (true) {
            val pos = connection.currentPositionMs()
            value = if (t != null) t.textAt(pos) else a?.textAt(pos)
            kotlinx.coroutines.delay(150)
        }
    }
    val shown = text ?: return
    Text(
        shown,
        color = androidx.compose.ui.graphics.Color.White,
        style = if (small) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodyLarge,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = modifier
            .padding(bottom = if (small) 4.dp else 64.dp, start = 16.dp, end = 16.dp)
            .background(androidx.compose.ui.graphics.Color(0xB3000000))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** Posição atual do player, atualizada a cada segundo (para o botão de nova nota). */
@Composable
private fun controllerPosition(connection: PlayerConnection): Long {
    val pos by produceState(0L, connection) {
        while (true) {
            value = connection.controller.value?.currentPosition ?: 0
            kotlinx.coroutines.delay(1000)
        }
    }
    return pos
}

/**
 * Abre o vídeo no app oficial do YouTube (para curtir ou comentar), no mesmo ponto.
 * O pacote é indicado direto para não cair no próprio Tubo; sem o app, abre no navegador.
 */
private fun openInYouTube(context: com.tubo.android.platform.Context, url: String, positionMs: Long) {
    val sep = if ('?' in url) "&" else "?"
    com.tubo.android.platform.SystemActions.open("$url${sep}t=${positionMs / 1000}s")
}

/** Links da descrição: tempos pulam no vídeo, links do YouTube abrem no app, o resto no navegador. */
private fun handleLink(
    url: String,
    details: VideoDetails,
    connection: PlayerConnection,
    onOpen: (Screen) -> Unit,
    openExternal: (String) -> Unit,
) {
    val screen = LinkResolver.screenFor(url)
    if (screen is Screen.Video && screen.url == details.url) {
        val t = Uri.parse(url).getQueryParameter("t")?.removeSuffix("s")?.toLongOrNull()
        if (t != null) {
            connection.seekTo(t * 1000)
            return
        }
    }
    if (screen != null) onOpen(screen) else runCatching { openExternal(url) }
}

@Composable
private fun ActionTileView(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier
            .metroTilt()
            .border(1.dp, MaterialTheme.colorScheme.outline)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onBackground)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onBackground, maxLines = 1)
    }
}

@Composable
private fun InfoLine(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(16.dp),
    )
}

@Composable
private fun RepliesBlock(r: VideoViewModel.Replies, onMore: () -> Unit) {
    if (!r.open) return
    // Respostas recuadas embaixo do comentário
    Column(Modifier.padding(start = 48.dp)) {
        r.items.forEach { CommentRow(it, reply = true) }
        when {
            r.loading -> Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                com.tubo.android.ui.components.MetroProgress()
            }
            r.error != null -> Text(
                "${r.error} · tocar para tentar de novo",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onMore).padding(horizontal = 16.dp, vertical = 10.dp),
            )
            r.next != null -> Text(
                "mais respostas",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onMore).padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun CommentRow(comment: Comment, reply: Boolean = false, onReplies: () -> Unit = {}) {
    val text = remember(comment.text) { annotatedFromHtml(comment.text) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (reply) 6.dp else 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AsyncImage(
            model = comment.authorAvatar,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(if (reply) 28.dp else 36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Column(Modifier.weight(1f)) {
            Text(
                Format.joinDot(if (comment.pinned) "📌 ${comment.author}" else comment.author, Format.ago(comment.whenText)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(top = 2.dp))
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (comment.likes > 0) {
                    Text("👍 ${Format.compact(comment.likes.toLong())}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // Toque abre/fecha as respostas
                if (!reply && comment.replyCount > 0 && comment.replies != null) {
                    Text(
                        if (comment.replyCount == 1) "1 resposta" else "${comment.replyCount} respostas",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(onClick = onReplies).padding(start = if (comment.likes > 0) 16.dp else 0.dp, top = 4.dp, bottom = 4.dp, end = 8.dp),
                    )
                }
            }
        }
    }
}

private val SPEED_PRESETS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

@Composable
private fun SpeedDialog(current: Float, onDismiss: () -> Unit, onChange: (Float) -> Unit) {
    var value by remember { mutableFloatStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("velocidade: ${Format.speed(value)}") },
        text = {
            Column {
                Slider(
                    value = value,
                    onValueChange = { value = (Math.round(it * 20) / 20f).coerceIn(0.25f, 3f) },
                    onValueChangeFinished = { onChange(value) },
                    valueRange = 0.25f..3f,
                    colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.primary, activeTrackColor = MaterialTheme.colorScheme.primary),
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SPEED_PRESETS.forEach { s ->
                        val selected = s == value
                        Text(
                            Format.speed(s),
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier
                                .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { value = s; onChange(s) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("ok") } },
    )
}

@Composable
fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<String, T>>,
    selected: T?,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn {
                items(options) { (label, value) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onSelect(value) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == selected, onClick = { onSelect(value) })
                        Text(label, color = MaterialTheme.colorScheme.onBackground)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("fechar") } },
    )
}

@Composable
private fun SubtitleDialog(
    options: List<SubtitleOption>,
    canTranslate: Boolean,
    translating: Boolean,
    onTranslate: () -> Unit,
    onDismiss: () -> Unit,
    onSelect: (SubtitleOption?) -> Unit,
) {
    // "TRANSLATE" é um marcador para a opção de traduzir
    val translateMarker = SubtitleOption(if (translating) "Português (traduzida)" else "Português (traduzir)", "pt", translating, -1)
    val choices = listOf<Pair<String, SubtitleOption?>>("desligadas" to null) +
        listOfNotNull(if (canTranslate || translating) translateMarker.label to translateMarker else null) +
        options.map { it.label to it }
    ChoiceDialog(
        title = "legendas",
        options = choices,
        selected = if (translating) translateMarker else options.firstOrNull { it.selected },
        onDismiss = onDismiss,
        onSelect = {
            when {
                it === translateMarker -> if (!translating) onTranslate() else onDismiss()
                else -> onSelect(it)
            }
        },
    )
}

/** Um botão abaixo do vídeo (ícone, nome e ação), usado nos blocos e na barra redonda. */
private class ActionSpec(val icon: ImageVector, val label: String, val onClick: () -> Unit)

/**
 * Barra de ícones redondos no rodapé (app bar do Windows Phone): os 4 primeiros botões
 * como ícones; os "•••" mostram os nomes e o resto dos botões num menu em texto.
 */
@Composable
private fun RoundActionBar(specs: List<ActionSpec>) {
    var open by remember { mutableStateOf(false) }
    val main = specs.take(4)
    val rest = specs.drop(4)
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
    ) {
        Text(
            "•••",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = androidx.compose.ui.unit.TextUnit(3f, androidx.compose.ui.unit.TextUnitType.Sp),
            modifier = Modifier.align(Alignment.End).clickable { open = !open }.padding(horizontal = 8.dp, vertical = 4.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            main.forEach { spec ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(72.dp).clickable { open = false; spec.onClick() },
                ) {
                    Box(
                        Modifier.size(46.dp).border(2.dp, MaterialTheme.colorScheme.onBackground, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(spec.icon, contentDescription = spec.label, tint = MaterialTheme.colorScheme.onBackground, modifier = Modifier.size(22.dp))
                    }
                    if (open) {
                        Text(spec.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
        if (open && rest.isNotEmpty()) {
            Column(Modifier.padding(top = 8.dp)) {
                rest.forEach { spec ->
                    Text(
                        spec.label,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Light),
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.fillMaxWidth().clickable { open = false; spec.onClick() }.padding(vertical = 8.dp, horizontal = 4.dp),
                    )
                }
            }
        }
    }
}
