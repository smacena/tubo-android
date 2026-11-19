package com.tubo.android.cast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.tubo.android.MainActivity
import kotlinx.coroutines.launch

/**
 * Mantém o app vivo enquanto transmite para a TV (o celular é a ponte do vídeo):
 * notificação fixa, Wi-Fi e processador acordados mesmo com a tela apagada.
 */
class CastService : Service() {
    companion object {
        private const val CHANNEL = "cast"
        private const val ID = 4242
        private const val ACTION_STOP = "com.tubo.android.cast.STOP"
        private const val EXTRA_TEXT = "text"

        fun start(context: Context, text: String) {
            val i = Intent(context, CastService::class.java).putExtra(EXTRA_TEXT, text)
            runCatching { context.startForegroundService(i) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CastService::class.java))
        }
    }

    private var wifiLock: WifiManager.WifiLock? = null
    private var volumeSession: android.media.session.MediaSession? = null
    private var volumeJob: kotlinx.coroutines.Job? = null
    private val serviceScope = kotlinx.coroutines.MainScope()

    /**
     * Sessão de mídia "remota": o Android manda os botões de volume do celular para cá
     * (também com a tela apagada ou o app em segundo plano), e o volume vai para a TV.
     */
    private fun startVolumeSession() {
        if (volumeSession != null) return
        val provider = object : android.media.VolumeProvider(VOLUME_CONTROL_ABSOLUTE, 100, CastController.volume.value) {
            override fun onAdjustVolume(direction: Int) {
                CastController.adjustVolume(direction)
                currentVolume = CastController.volume.value
            }
            override fun onSetVolumeTo(volume: Int) {
                CastController.setVolume(volume)
                currentVolume = CastController.volume.value
            }
        }
        volumeSession = android.media.session.MediaSession(this, "tubo-transmissao").apply {
            setPlaybackToRemote(provider)
            setPlaybackState(
                android.media.session.PlaybackState.Builder()
                    .setState(android.media.session.PlaybackState.STATE_PLAYING, 0, 1f)
                    .build(),
            )
            isActive = true
        }
        // Mantém o número da barra de volume igual ao da TV
        volumeJob = serviceScope.launch { CastController.volume.collect { provider.currentVolume = it } }
    }
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            CastController.stop(this)
            return START_NOT_STICKY
        }
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: "transmitindo"
        val n = notification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(ID, n)
        }
        startVolumeSession()
        if (wifiLock == null) {
            wifiLock = getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "tubo-cast").apply { setReferenceCounted(false); acquire() }
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tubo:cast").apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        }
        return START_NOT_STICKY
    }

    private fun notification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Transmissão", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 3, Intent(this, CastService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_upload)
            .setContentTitle(text)
            .setContentText("o celular precisa ficar no mesmo Wi-Fi")
            .setContentIntent(open)
            .addAction(0, "parar", stop)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onDestroy() {
        volumeJob?.cancel()
        runCatching { volumeSession?.release() }
        volumeSession = null
        runCatching { wifiLock?.release() }
        runCatching { wakeLock?.release() }
        super.onDestroy()
    }
}
