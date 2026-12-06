package com.tubo.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.res.useResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.tubo.android.cast.CastController
import com.tubo.android.data.LinkResolver
import com.tubo.android.data.Settings
import com.tubo.android.download.Downloads
import com.tubo.android.net.Http
import com.tubo.android.net.NewPipeDownloader
import com.tubo.android.platform.AppContext
import com.tubo.android.platform.BackDispatcher
import com.tubo.android.platform.SystemActions
import com.tubo.android.platform.Toast
import com.tubo.android.player.PlayerConnection
import com.tubo.android.player.VlcPlayer
import com.tubo.android.ui.ActivityActions
import com.tubo.android.ui.AppRoot
import com.tubo.android.ui.Navigator
import com.tubo.android.ui.Screen
import com.tubo.android.ui.components.VideoSurface
import com.tubo.android.ui.theme.TuboTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.NewPipe

private fun initApp() {
    val ctx = AppContext
    CrashReporter.install(ctx)
    com.tubo.android.platform.Log.i("Tubo", "versão ${BuildConfig.VERSION_NAME} · VLC disponível=${VlcPlayer.available} · java ${System.getProperty("java.version")} · ${System.getProperty("os.name")} ${System.getProperty("os.version")}")
    Settings.init(ctx)
    com.tubo.android.data.SearchHistory.init(ctx)
    com.tubo.android.data.Library.init(ctx)
    CastController.init(ctx)
    com.tubo.android.data.Discover.init(ctx)
    com.tubo.android.data.PremiereReminders.init(ctx)
    com.tubo.android.data.Updater.schedule(ctx)
    NewPipe.init(NewPipeDownloader(Http.client), Settings.localization(), Settings.country())
    SingletonImageLoader.setSafe { c ->
        ImageLoader.Builder(c)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { Http.client })) }
            .crossfade(true)
            .build()
    }
    CoroutineScope(Dispatchers.IO).launch { runCatching { Downloads.resumePending(ctx) } }
}

/**
 * O Java dá às janelas o nome da classe principal ("com-tubo-android-MainKt"), que o Ubuntu mostra na
 * barra de tarefas. Troca por "Tubo" (precisa do --add-opens do build.gradle.kts; se não houver, segue sem).
 */
private fun nameWindowClass(name: String) {
    runCatching {
        val toolkit = java.awt.Toolkit.getDefaultToolkit()
        if (toolkit.javaClass.name != "sun.awt.X11.XToolkit") return
        val f = toolkit.javaClass.getDeclaredField("awtAppClassName")
        f.isAccessible = true
        f.set(null, name)
    }.onFailure { com.tubo.android.platform.Log.w("Tubo", "não deu para trocar o nome da janela: ${it.message}") }
}

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    nameWindowClass("Tubo")
    initApp()
    val icon = BitmapPainter(useResource("tubo.png", ::loadImageBitmap))
    val vlcOk = VlcPlayer.available

    application {
        val dark by Settings.darkTheme.collectAsState()
        val accent by Settings.accent.collectAsState()
        val autoPip by Settings.autoPip.collectAsState()
        val windowState = rememberWindowState(width = 1100.dp, height = 760.dp)
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val navigator = remember { Navigator() }
        val connection = remember { PlayerConnection().also { if (vlcOk) it.connect() } }
        val playerState by connection.state.collectAsState()
        val controller by connection.controller.collectAsState()
        val casting by CastController.state.collectAsState()
        val podcast by com.tubo.android.player.PlayerModes.podcast.collectAsState()

        var visible by remember { mutableStateOf(true) }
        var pip by remember { mutableStateOf(false) }
        var skipPipOnce by remember { mutableStateOf(false) }
        // Tela cheia: janela própria sem borda, do tamanho da tela (sair é só fechar essa janela)
        var fullscreen by remember { mutableStateOf(false) }
        fun logFs(on: Boolean, who: String) {
            val from = Throwable().stackTrace.drop(2).take(4).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}" }
            com.tubo.android.platform.Log.i("TelaCheia", "tela cheia=$on pedido por $who: $from")
        }
        fun setFullscreen(on: Boolean) { logFs(on, "botão/voltar"); fullscreen = on }
        fun toggleFullscreen() { logFs(!fullscreen, "F11"); fullscreen = !fullscreen }
        fun restoreFromPip() { pip = false; windowState.isMinimized = false; visible = true }
        fun quit() { runCatching { connection.release() }; com.tubo.android.platform.Mpris.stop(); exitApplication() }
        val actions = remember {
            object : ActivityActions {
                override fun setFullscreen(on: Boolean) = setFullscreen(on)
                override fun playInBackground() { skipPipOnce = true; windowState.isMinimized = true }
                override fun enterPip() { pip = true; windowState.isMinimized = true }
            }
        }

        // Teclas de mídia e controles do sistema (MPRIS)
        LaunchedEffect(Unit) { com.tubo.android.platform.Mpris.start(connection, ::restoreFromPip, ::quit) }
        // Link passado ao abrir (ex.: "tubo https://youtu.be/…")
        LaunchedEffect(Unit) {
            args.firstOrNull()?.let(LinkResolver::screenFor)?.let(navigator::open)
        }
        // Minimizou tocando um vídeo: abre a janela flutuante (se ligado nos ajustes)
        LaunchedEffect(windowState.isMinimized) {
            if (windowState.isMinimized) {
                if (autoPip && playerState.isPlaying && !skipPipOnce && !pip && navigator.current.screen is Screen.Video) pip = true
            } else skipPipOnce = false
        }
        // Mantém a tela acesa enquanto um vídeo toca (no modo podcast pode apagar)
        val keepOn = playerState.isPlaying && !podcast && !playerState.audioOnly
        LaunchedEffect(keepOn) {
            while (keepOn) {
                runCatching { ProcessBuilder("xdg-screensaver", "reset").redirectErrorStream(true).start() }
                delay(50_000)
            }
        }

        val trayOk = remember { java.awt.SystemTray.isSupported() }
        if (trayOk) {
            Tray(
                icon = icon,
                tooltip = "Tubo",
                onAction = { restoreFromPip() },
                menu = {
                    Item("abrir o Tubo", onClick = { restoreFromPip() })
                    Item(if (playerState.isPlaying) "pausar" else "tocar", onClick = { connection.togglePlay() })
                    Item("sair", onClick = { quit() })
                },
            )
        }

        fun onKey(e: KeyEvent): Boolean {
            if (e.type != KeyEventType.KeyDown) return false
            com.tubo.android.platform.Log.i("Teclado", "tecla ${e.key}")
            val onVideo = navigator.current.screen is Screen.Video
            val ps = connection.state.value
            return when {
                e.key == Key.Escape -> BackDispatcher.dispatch()
                e.isAltPressed && e.key == Key.DirectionLeft -> BackDispatcher.dispatch()
                e.key == Key.F11 -> { toggleFullscreen(); true }
                !onVideo -> {
                    val home = navigator.current.screen is Screen.Home
                    if (home && !e.isAltPressed && !e.isCtrlPressed && (e.key == Key.DirectionLeft || e.key == Key.DirectionRight)) {
                        com.tubo.android.ui.HomeNav.moves.tryEmit(if (e.key == Key.DirectionLeft) -1 else 1); true
                    } else false
                }
                e.key == Key.Spacebar || e.key == Key.K -> { connection.togglePlay(); true }
                e.key == Key.DirectionLeft -> { connection.skip(-5_000); true }
                e.key == Key.DirectionRight -> { connection.skip(5_000); true }
                e.key == Key.J -> { connection.skip(-10_000); true }
                e.key == Key.L -> { connection.skip(10_000); true }
                e.key == Key.M -> { connection.toggleMute(); true }
                e.key == Key.DirectionUp || e.key == Key.DirectionDown -> {
                    val dir = if (e.key == Key.DirectionUp) 1 else -1
                    if (CastController.state.value != null) {
                        CastController.adjustVolume(dir)
                        Toast.makeText(AppContext, "volume da TV: ${CastController.volume.value}", Toast.LENGTH_SHORT).show()
                    } else connection.setVolume((ps.volume + dir * 5).coerceIn(0, 200))
                    true
                }
                e.isShiftPressed && e.key == Key.N -> { connection.queueNext(); true }
                e.isShiftPressed && e.key == Key.P -> { connection.queuePrevious(); true }
                else -> false
            }
        }

        Window(
            onCloseRequest = {
                val keep = Downloads.hasActive() || com.tubo.android.data.PremiereReminders.reminders.value.isNotEmpty() ||
                    connection.state.value.isPlaying
                if (keep && trayOk) visible = false else quit()
            },
            visible = visible,
            state = windowState,
            title = playerState.title?.let { "$it · Tubo" } ?: "Tubo",
            icon = icon,
            onKeyEvent = ::onKey,
        ) {
            var crash by remember { mutableStateOf(CrashReporter.takeLastCrash(AppContext)) }
            // Tela cheia de verdade (sem barra da janela, painel e dock); se o sistema não deixar, só maximiza
            var placementBefore by remember { mutableStateOf(androidx.compose.ui.window.WindowPlacement.Floating) }
            LaunchedEffect(fullscreen) {
                val ok = com.tubo.android.platform.X11Fullscreen.set(window, fullscreen)
                com.tubo.android.platform.Log.i("TelaCheia", "tela cheia=$fullscreen pelo gerenciador de janelas: $ok")
                if (!ok) {
                    if (fullscreen) {
                        placementBefore = windowState.placement
                        windowState.placement = androidx.compose.ui.window.WindowPlacement.Maximized
                    } else if (windowState.placement == androidx.compose.ui.window.WindowPlacement.Maximized) {
                        windowState.placement = placementBefore
                    }
                }
            }
            // O teclado precisa de um lugar com foco para chegar até o app (espaço, setas, F11…)
            val rootFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(navigator.current.screen) { runCatching { rootFocus.requestFocus() } }
            TuboTheme(dark = dark, accent = Color(accent)) {
                Box(
                    Modifier.fillMaxSize().focusRequester(rootFocus).focusable().pointerInput(Unit) {
                        // Botão "voltar" do mouse
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent(PointerEventPass.Initial)
                                if (e.type == PointerEventType.Press) {
                                    val p = e.changes.firstOrNull()?.position
                                    val scr = java.awt.Toolkit.getDefaultToolkit().screenSize
                                    com.tubo.android.platform.Log.i("Mouse", "clique em $p, janela ${size.width}x${size.height}px, tela ${scr.width}x${scr.height}, estado=${windowState.placement}")
                                }
                                if (e.type == PointerEventType.Press && e.button == PointerButton.Back) {
                                    if (BackDispatcher.dispatch()) e.changes.forEach { it.consume() }
                                }
                            }
                        }
                    },
                ) {
                    AppRoot(
                        navigator = navigator,
                        connection = connection,
                        fullscreen = fullscreen,
                        inPip = false,
                        actions = actions,
                    )
                    ToastHost()
                }
                crash?.let { text ->
                    AlertDialog(
                        onDismissRequest = { crash = null },
                        title = { Text("o app fechou por um erro") },
                        text = {
                            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                                Text("Copie e mande para o conserto. Detalhes:\n\n$text", style = MaterialTheme.typography.bodySmall)
                            }
                        },
                        confirmButton = { TextButton(onClick = { SystemActions.copy(text); crash = null }) { Text("copiar") } },
                        dismissButton = { TextButton(onClick = { crash = null }) { Text("fechar") } },
                    )
                }
                if (!vlcOk) {
                    AlertDialog(
                        onDismissRequest = ::quit,
                        title = { Text("falta o VLC") },
                        text = { Text("O Tubo usa o VLC para tocar os vídeos. Instale com:\n\nsudo apt install vlc\n\ne abra o Tubo de novo.") },
                        confirmButton = { TextButton(onClick = ::quit) { Text("fechar") } },
                    )
                }
            }
        }

        if (pip) {
            Window(
                onCloseRequest = { restoreFromPip() },
                state = rememberWindowState(width = 480.dp, height = 270.dp),
                title = playerState.title ?: "Tubo",
                icon = icon,
                alwaysOnTop = true,
            ) {
                TuboTheme(dark = dark, accent = Color(accent)) {
                    VideoSurface(
                        player = controller,
                        showControls = true,
                        onFullscreenToggle = { restoreFromPip() },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

/** Avisos curtos ("link copiado", "volume da TV…") no rodapé da janela. */
@Composable
private fun ToastHost() {
    val msg by Toast.current.collectAsState()
    var shown by remember { mutableStateOf<Toast.Message?>(null) }
    LaunchedEffect(msg) {
        shown = msg
        if (msg != null) {
            delay(if (msg!!.long) 4_000 else 2_200)
            shown = null
        }
    }
    shown?.let {
        Box(Modifier.fillMaxSize().padding(bottom = 96.dp), contentAlignment = Alignment.BottomCenter) {
            Surface(
                color = Color(0xE6202020),
                border = BorderStroke(1.dp, Color(0x33FFFFFF)),
            ) {
                Text(it.text, color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            }
        }
    }
}
