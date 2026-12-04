package com.tubo.android

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.OrientationEventListener
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.tubo.android.data.LinkResolver
import com.tubo.android.data.Settings
import com.tubo.android.player.PlayerConnection
import com.tubo.android.ui.ActivityActions
import com.tubo.android.ui.AppRoot
import com.tubo.android.ui.Navigator
import com.tubo.android.ui.Screen
import com.tubo.android.ui.theme.TuboTheme

class MainActivity : ComponentActivity(), ActivityActions {

    companion object {
        const val ACTION_OPEN_PLAYER = "com.tubo.android.OPEN_PLAYER"
    }

    private val navigator = Navigator()
    private lateinit var connection: PlayerConnection

    private var fullscreenOn by mutableStateOf(false)
    private var inPip by mutableStateOf(false)

    /** Se a janela flutuante deve abrir ao sair do app agora. */
    private var pipEligible = false
    /** "Ouvir em segundo plano": sai do app sem abrir a janela flutuante. */
    private var skipPipOnce = false
    /** A janela flutuante esteve aberta desde o último onResume. */
    private var pipWasActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        connection = PlayerConnection(this).also { it.connect() }
        lifecycleScope.launch { runCatching { com.tubo.android.data.Updater.checkDaily() } }
        handleIntent(intent)

        setContent {
            val dark by Settings.darkTheme.collectAsState()
            val accent by Settings.accent.collectAsState()
            val autoPip by Settings.autoPip.collectAsState()
            val playerState by connection.state.collectAsState()

            val eligible = autoPip && playerState.isPlaying && navigator.current.screen is Screen.Video

            // Mantém a tela acesa enquanto um vídeo toca (no modo podcast pode apagar)
            val podcast by com.tubo.android.player.PlayerModes.podcast.collectAsState()
            val keepOn = playerState.isPlaying && !podcast
            LaunchedEffect(keepOn) {
                if (keepOn) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }

            // Abriu um vídeo com o celular já deitado: tela cheia direto
            val currentScreen = navigator.current.screen
            LaunchedEffect(currentScreen) {
                if (currentScreen is Screen.Video && !fullscreenOn && !inPip && autoRotateFullscreen() &&
                    resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                ) {
                    applyFullscreen(true)
                }
            }
            LaunchedEffect(eligible) {
                pipEligible = eligible
                updatePipParams()
            }

            var crash by remember { mutableStateOf(CrashReporter.takeLastCrash(this@MainActivity)) }

            TuboTheme(dark = dark, accent = Color(accent)) {
                crash?.let { text ->
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { crash = null },
                        title = { androidx.compose.material3.Text("o app fechou por um erro") },
                        text = {
                            androidx.compose.foundation.layout.Column(
                                androidx.compose.ui.Modifier.heightIn(max = 360.dp)
                                    .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                            ) {
                                androidx.compose.material3.Text(
                                    "Copie e mande para o conserto. Detalhes:\n\n$text",
                                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                                )
                            }
                        },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = {
                                val clip = getSystemService(android.content.ClipboardManager::class.java)
                                clip.setPrimaryClip(android.content.ClipData.newPlainText("erro do Tubo", text))
                                crash = null
                            }) { androidx.compose.material3.Text("copiar") }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(onClick = { crash = null }) { androidx.compose.material3.Text("fechar") }
                        },
                    )
                }
                AppRoot(
                    navigator = navigator,
                    connection = connection,
                    fullscreen = fullscreenOn,
                    inPip = inPip,
                    actions = this,
                )
            }
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (com.tubo.android.cast.CastController.state.value != null) {
            val dir = when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_VOLUME_UP -> 1
                android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> -1
                else -> 0
            }
            if (dir != 0) {
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    com.tubo.android.cast.CastController.adjustVolume(dir)
                    android.widget.Toast.makeText(this, "volume da TV: ${com.tubo.android.cast.CastController.volume.value}", android.widget.Toast.LENGTH_SHORT).show()
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val screen: Screen? = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
                ?.let(LinkResolver::extractUrl)
                ?.let(LinkResolver::screenFor)
            Intent.ACTION_VIEW -> intent.dataString?.let(LinkResolver::screenFor)
            ACTION_OPEN_PLAYER -> connection.state.value.mediaId?.let { Screen.Video(it) }
            else -> null
        }
        if (screen != null) {
            if (fullscreenOn) setFullscreen(false)
            navigator.open(screen)
        }
    }

    override fun onResume() {
        super.onResume()
        com.tubo.android.data.AppVisibility.foreground = true
        skipPipOnce = false
        pipWasActive = false
        updatePipParams()
    }

    override fun onStop() {
        super.onStop()
        com.tubo.android.data.AppVisibility.foreground = false
        // A janela flutuante foi fechada (no "x" ou arrastando): para de tocar
        if (pipWasActive && !isChangingConfigurations) {
            connection.pause()
            pipWasActive = false
        }
    }

    override fun onDestroy() {
        orientationListener?.disable()
        connection.release()
        super.onDestroy()
    }

    // ---------- Janela flutuante (picture-in-picture) ----------

    private fun pipParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(pipEligible && !skipPipOnce)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun updatePipParams() {
        runCatching { setPictureInPictureParams(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ entra sozinho (setAutoEnterEnabled); antes disso, entramos aqui
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && pipEligible && !skipPipOnce) {
            enterPip()
        }
    }

    override fun enterPip() {
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        if (isInPictureInPictureMode) pipWasActive = true
    }

    // ---------- Segundo plano e tela cheia ----------

    override fun playInBackground() {
        skipPipOnce = true
        updatePipParams()
        moveTaskToBack(true)
    }

    /**
     * Tablet, dobrável aberto ou tela dividida: a tela já é grande, então girar não liga a
     * tela cheia sozinho e o app não trava a orientação (a pessoa usa como quiser).
     */
    private fun isLargeScreen(): Boolean =
        resources.configuration.smallestScreenWidthDp >= 600 || isInMultiWindowMode

    private fun autoRotateFullscreen(): Boolean = !isLargeScreen()

    /** Botão de tela cheia (ou voltar): trava deitado ao entrar, volta em pé ao sair. */
    override fun setFullscreen(on: Boolean) {
        if (isLargeScreen()) {
            applyFullscreen(on)
            return
        }
        if (on) {
            // Vídeo em pé (Shorts, vídeo gravado no celular): tela cheia em pé; senão, deitada
            requestedOrientation = if (isVerticalVideo()) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            applyFullscreen(true)
        } else {
            applyFullscreen(false)
            if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                // Força em pé; libera o giro automático quando o celular estiver em pé de verdade
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                releaseOrientationWhenUpright()
            } else {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    /** O vídeo que está tocando é mais alto que largo. */
    private fun isVerticalVideo(): Boolean {
        val size = connection.controller.value?.videoSize ?: return false
        if (size.width <= 0 || size.height <= 0) return false
        return size.width * size.pixelWidthHeightRatio < size.height
    }

    private fun applyFullscreen(on: Boolean) {
        fullscreenOn = on
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            insets.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private var orientationListener: OrientationEventListener? = null

    private fun releaseOrientationWhenUpright() {
        orientationListener?.disable()
        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees == ORIENTATION_UNKNOWN) return
                if (degrees < 20 || degrees > 340) {
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    disable()
                    orientationListener = null
                }
            }
        }.also { if (it.canDetectOrientation()) it.enable() else requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    /** Girar o celular na página do vídeo entra/sai da tela cheia sozinho. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isInPictureInPictureMode || inPip) return
        val landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        val onVideo = navigator.current.screen is Screen.Video
        if (!autoRotateFullscreen()) {
            // Celular desdobrado enquanto travado deitado/em pé: solta a orientação
            if (requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED && !fullscreenOn) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            return
        }
        when {
            landscape && onVideo && !fullscreenOn -> applyFullscreen(true)
            !landscape && fullscreenOn && requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED -> applyFullscreen(false)
        }
    }
}
