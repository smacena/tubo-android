package com.tubo.android.ui

import com.tubo.android.platform.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import com.tubo.android.ui.components.metroTurnstile
import com.tubo.android.ui.components.turnstileLayer
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import com.tubo.android.ui.components.LocalContextMenu
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.tubo.android.data.ChannelItem
import com.tubo.android.data.LinkResolver
import com.tubo.android.data.ListItem
import com.tubo.android.data.PlaylistItem
import com.tubo.android.data.VideoItem
import com.tubo.android.player.PlayerConnection
import com.tubo.android.ui.components.LocalVideoMenu
import com.tubo.android.ui.components.MiniPlayer
import com.tubo.android.ui.components.VideoMenuDialog
import com.tubo.android.ui.screens.HistoryScreen
import com.tubo.android.ui.screens.LocalPlaylistScreen
import com.tubo.android.ui.screens.NotesScreen
import com.tubo.android.ui.screens.DownloadsScreen
import com.tubo.android.ui.screens.ChannelScreen
import com.tubo.android.ui.screens.HomeScreen
import com.tubo.android.ui.screens.PlaylistScreen
import com.tubo.android.ui.screens.SettingsScreen
import com.tubo.android.ui.screens.VideoScreen

/** Ações que dependem da Activity (janela flutuante, segundo plano, tela cheia). */
interface ActivityActions {
    fun setFullscreen(on: Boolean)
    fun playInBackground()
    fun enterPip()
}

@Composable
fun AppRoot(
    navigator: Navigator,
    connection: PlayerConnection,
    fullscreen: Boolean,
    inPip: Boolean,
    actions: ActivityActions,
) {
    val entry = navigator.current
    var menuVideo by remember { mutableStateOf<VideoItem?>(null) }
    var contextMenu by remember { mutableStateOf<Pair<VideoItem, androidx.compose.ui.geometry.Rect>?>(null) }
    val behind by androidx.compose.animation.core.animateFloatAsState(
        if (contextMenu != null) 1f else 0f, androidx.compose.animation.core.tween(200), label = "afastar",
    )
    BackHandler(enabled = contextMenu != null) { contextMenu = null }
    val saveableState = rememberSaveableStateHolder()
    val playerState by connection.state.collectAsState()

    BackHandler(enabled = fullscreen || navigator.stack.size > 1) {
        if (fullscreen) actions.setFullscreen(false) else navigator.back()
    }

    // A fila começou o próximo vídeo: se a página de vídeo está aberta, mostra o novo
    val autoAdvanced by com.tubo.android.player.PlayerModes.autoAdvancedTo.collectAsState()
    androidx.compose.runtime.LaunchedEffect(autoAdvanced) {
        val url = autoAdvanced ?: return@LaunchedEffect
        if (navigator.current.screen is Screen.Video) navigator.replaceTop(Screen.Video(url))
        com.tubo.android.player.PlayerModes.setAutoAdvanced(null)
    }

    val openItem: (ListItem) -> Unit = { item ->
        when (item) {
            is VideoItem -> navigator.open(Screen.Video(LinkResolver.canonicalVideoUrl(item.url)))
            is ChannelItem -> navigator.open(Screen.Channel(item.url))
            is PlaylistItem -> navigator.open(Screen.Playlist(item.url))
        }
    }

    val immersive = fullscreen || inPip
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            // Menu de toque longo aberto: a tela "afasta" (diminui e apaga)
            .graphicsLayer {
                val k = behind
                scaleX = 1f - 0.06f * k; scaleY = 1f - 0.06f * k; alpha = 1f - 0.65f * k
            }
            .background(if (immersive) androidx.compose.ui.graphics.Color.Black else MaterialTheme.colorScheme.background)
            .then(if (immersive) Modifier else Modifier.safeDrawingPadding()),
    ) {
        Box(Modifier.weight(1f).clipToBounds()) {
            // Transição Metro ("turnstile"): a tela gira pela borda esquerda
            AnimatedContent(
                targetState = entry,
                transitionSpec = { metroTurnstile(navigator.lastWasBack) },
                contentKey = { it.key },
                label = "telas",
            ) { entry ->
            Box(Modifier.fillMaxSize().turnstileLayer(this, navigator.lastWasBack)) {
            saveableState.SaveableStateProvider(entry.key) {
                CompositionLocalProvider(
                    LocalViewModelStoreOwner provides entry,
                    LocalVideoMenu provides { menuVideo = it },
                    LocalContextMenu provides { v, r -> contextMenu = v to r },
                ) {
                    when (val screen = entry.screen) {
                        Screen.Home -> HomeScreen(
                            onOpenItem = openItem,
                            onOpenSettings = { navigator.open(Screen.Settings) },
                            onOpen = navigator::open,
                            onOpenLink = { text ->
                                val s = LinkResolver.extractUrl(text)?.let(LinkResolver::screenFor)
                                if (s != null) navigator.open(s)
                                s != null
                            },
                        )
                        Screen.Settings -> SettingsScreen(onBack = { navigator.back() })
                        Screen.History -> HistoryScreen(onBack = { navigator.back() }, onOpenItem = openItem)
                        Screen.Notes -> NotesScreen(onBack = { navigator.back() }, onOpen = navigator::open)
                        Screen.Downloads -> DownloadsScreen(onBack = { navigator.back() }, onOpen = navigator::open)
                        is Screen.LocalPlaylist -> LocalPlaylistScreen(screen.id, onBack = { navigator.back() }, onOpenItem = openItem)
                        is Screen.Channel -> ChannelScreen(screen.url, onBack = { navigator.back() }, onOpenItem = openItem)
                        is Screen.Playlist -> PlaylistScreen(screen.url, onBack = { navigator.back() }, onOpenItem = openItem)
                        is Screen.Video -> VideoScreen(
                            url = screen.url,
                            connection = connection,
                            fullscreen = fullscreen,
                            inPip = inPip,
                            onFullscreenChange = actions::setFullscreen,
                            onBack = { navigator.back() },
                            onHome = { navigator.goHome() },
                            onOpen = navigator::open,
                            onOpenItem = openItem,
                            onBackgroundPlay = actions::playInBackground,
                            onEnterPip = actions::enterPip,
                        )
                    }
                }
            }
            }
            }
        }

        menuVideo?.let { VideoMenuDialog(it, onDismiss = { menuVideo = null }) }
        com.tubo.android.ui.components.UpdateDialog()
        com.tubo.android.ui.components.WhatsNewDialog()

        val casting by com.tubo.android.cast.CastController.state.collectAsState()
        if (!immersive) {
            com.tubo.android.ui.components.CastBar(onStop = { url, pos ->
                // Continua no celular de onde a TV parou (pausado), se for o mesmo vídeo
                if (pos > 0 && playerState.mediaId == url) connection.seekTo(pos)
            })
        }

        val current = entry.screen
        val showMini = !immersive && casting == null && playerState.mediaId != null &&
            !(current is Screen.Video && current.url == playerState.mediaId)
        AnimatedVisibility(showMini, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
            MiniPlayer(
                state = playerState,
                onOpen = { playerState.mediaId?.let { navigator.open(Screen.Video(it)) } },
                onTogglePlay = connection::togglePlay,
                onClose = connection::stop,
            )
        }
    }

    // Menu de toque longo por cima de tudo (mesmas coordenadas da tela)
    contextMenu?.let { (video, bounds) ->
        com.tubo.android.ui.components.MetroContextMenu(
            video = video,
            bounds = bounds,
            onDismiss = { contextMenu = null },
            onSaveToPlaylist = { menuVideo = it },
        )
    }
    }
}
