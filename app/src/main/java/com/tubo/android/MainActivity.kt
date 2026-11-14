package com.tubo.android

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
        handleIntent(intent)

        setContent {
            val dark by Settings.darkTheme.collectAsState()
            val accent by Settings.accent.collectAsState()
            val autoPip by Settings.autoPip.collectAsState()
            val playerState by connection.state.collectAsState()

            val eligible = autoPip && playerState.isPlaying && navigator.current.screen is Screen.Video
            LaunchedEffect(eligible) {
                pipEligible = eligible
                updatePipParams()
            }

            TuboTheme(dark = dark, accent = Color(accent)) {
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
        skipPipOnce = false
        pipWasActive = false
        updatePipParams()
    }

    override fun onStop() {
        super.onStop()
        // A janela flutuante foi fechada (no "x" ou arrastando): para de tocar
        if (pipWasActive && !isChangingConfigurations) {
            connection.pause()
            pipWasActive = false
        }
    }

    override fun onDestroy() {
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

    override fun setFullscreen(on: Boolean) {
        fullscreenOn = on
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            insets.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}
