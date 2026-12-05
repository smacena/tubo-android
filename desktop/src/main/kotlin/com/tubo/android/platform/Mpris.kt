package com.tubo.android.platform

import com.tubo.android.player.PlayerConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

@DBusInterfaceName("org.mpris.MediaPlayer2")
interface MprisRoot : DBusInterface {
    fun Raise()
    fun Quit()
}

@DBusInterfaceName("org.mpris.MediaPlayer2.Player")
interface MprisPlayer : DBusInterface {
    fun Next()
    fun Previous()
    fun Pause()
    fun PlayPause()
    fun Stop()
    fun Play()
    fun Seek(offset: Long)
    fun SetPosition(trackId: DBusPath, position: Long)
    fun OpenUri(uri: String)
}

/**
 * Teclas de mídia do teclado/fone e controles do sistema (GNOME, KDE…): o Tubo aparece como
 * um player MPRIS no D-Bus, e o sistema manda "tocar/pausar/próximo/anterior" para ele.
 */
object Mpris {
    private const val TAG = "Mpris"
    private const val PATH = "/org/mpris/MediaPlayer2"
    private const val ROOT = "org.mpris.MediaPlayer2"
    private const val PLAYER = "org.mpris.MediaPlayer2.Player"

    private var conn: DBusConnection? = null

    private class Impl(
        val connection: PlayerConnection,
        val onRaise: () -> Unit,
        val onQuit: () -> Unit,
    ) : MprisRoot, MprisPlayer, Properties {
        override fun isRemote() = false
        override fun getObjectPath() = PATH

        override fun Raise() = onRaise()
        override fun Quit() = onQuit()
        override fun Next() = connection.queueNext()
        override fun Previous() = connection.queuePrevious()
        override fun Pause() = connection.pause()
        override fun PlayPause() = connection.togglePlay()
        override fun Stop() = connection.pause()
        override fun Play() { if (!connection.state.value.isPlaying) connection.togglePlay() }
        override fun Seek(offset: Long) = connection.skip(offset / 1000)
        override fun SetPosition(trackId: DBusPath, position: Long) = connection.seekTo(position / 1000)
        override fun OpenUri(uri: String) {}

        fun metadata(): Map<String, Variant<*>> {
            val s = connection.state.value
            val m = LinkedHashMap<String, Variant<*>>()
            m["mpris:trackid"] = Variant(DBusPath("/org/mpris/MediaPlayer2/Track/1"))
            s.title?.let { m["xesam:title"] = Variant(it) }
            s.channel?.let { m["xesam:artist"] = Variant(arrayOf(it)) }
            s.artwork?.let { m["mpris:artUrl"] = Variant(it) }
            val dur = connection.controller.value?.duration ?: 0L
            if (dur > 0) m["mpris:length"] = Variant(dur * 1000, "x")
            return m
        }

        fun status() = if (connection.state.value.mediaId == null) "Stopped"
        else if (connection.state.value.isPlaying) "Playing" else "Paused"

        fun playerProps(): Map<String, Variant<*>> {
            val has = connection.state.value.mediaId != null
            return linkedMapOf(
                "PlaybackStatus" to Variant(status()),
                "LoopStatus" to Variant("None"),
                "Rate" to Variant(connection.state.value.speed.toDouble()),
                "Shuffle" to Variant(false),
                "Metadata" to Variant(metadata(), "a{sv}"),
                "Volume" to Variant(connection.state.value.volume / 100.0),
                "Position" to Variant(connection.currentPositionMs() * 1000, "x"),
                "MinimumRate" to Variant(0.25),
                "MaximumRate" to Variant(4.0),
                "CanGoNext" to Variant(has),
                "CanGoPrevious" to Variant(has),
                "CanPlay" to Variant(has),
                "CanPause" to Variant(has),
                "CanSeek" to Variant(has),
                "CanControl" to Variant(true),
            )
        }

        fun rootProps(): Map<String, Variant<*>> = linkedMapOf(
            "CanQuit" to Variant(true),
            "CanRaise" to Variant(true),
            "HasTrackList" to Variant(false),
            "Identity" to Variant("Tubo"),
            "DesktopEntry" to Variant("tubo"),
            "SupportedUriSchemes" to Variant(arrayOf<String>(), "as"),
            "SupportedMimeTypes" to Variant(arrayOf<String>(), "as"),
        )

        @Suppress("UNCHECKED_CAST")
        override fun <A> Get(iface: String, prop: String): A {
            val all = if (iface == PLAYER) playerProps() else rootProps()
            return (all[prop]?.value ?: "") as A
        }

        override fun <A> Set(iface: String, prop: String, value: A) {
            if (iface == PLAYER && prop == "Volume") connection.setVolume(((value as? Double ?: 1.0) * 100).toInt())
        }

        override fun GetAll(iface: String): Map<String, Variant<*>> = if (iface == PLAYER) playerProps() else rootProps()
    }

    fun start(connection: PlayerConnection, onRaise: () -> Unit, onQuit: () -> Unit) {
        runCatching {
            val c = DBusConnectionBuilder.forSessionBus().build()
            c.requestBusName("org.mpris.MediaPlayer2.tubo")
            val impl = Impl(connection, onRaise, onQuit)
            c.exportObject(PATH, impl)
            conn = c
            // Avisa o sistema quando o estado muda (tocando/pausado, vídeo novo)
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                connection.state
                    .map { Triple(it.mediaId, it.isPlaying, it.title) }
                    .distinctUntilChanged()
                    .collect {
                        runCatching {
                            val changed = linkedMapOf(
                                "PlaybackStatus" to Variant(impl.status()),
                                "Metadata" to Variant(impl.metadata(), "a{sv}"),
                                "CanPlay" to Variant(it.first != null),
                                "CanPause" to Variant(it.first != null),
                                "CanGoNext" to Variant(it.first != null),
                                "CanGoPrevious" to Variant(it.first != null),
                            )
                            c.sendMessage(Properties.PropertiesChanged(PATH, PLAYER, changed, emptyList()))
                        }
                    }
            }
        }.onFailure { Log.w(TAG, "teclas de mídia indisponíveis (sem D-Bus de sessão?)", it) }
    }

    fun stop() {
        runCatching { conn?.close() }
        conn = null
    }
}
