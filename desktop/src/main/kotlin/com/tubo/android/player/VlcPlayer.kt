package com.tubo.android.player

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.tubo.android.platform.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.embedded.EmbeddedMediaPlayer
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormat
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormatCallback
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.RenderCallback
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.format.RV32BufferFormat
import java.nio.ByteBuffer

/** Um quadro de vídeo pronto para desenhar. */
class VideoFrame(val image: ImageBitmap, val width: Int, val height: Int, val visibleWidth: Int = width, val visibleHeight: Int = height)

/** Estado de reprodução do VLC. */
data class VlcState(
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val ended: Boolean = false,
    val error: Boolean = false,
    val hasMedia: Boolean = false,
)

/**
 * Motor de reprodução: o VLC (libvlc, instalado junto com o app) desenha cada quadro numa
 * imagem que a interface mostra, assim os controles do Tubo ficam por cima do vídeo.
 */
class VlcPlayer {

    companion object {
        /** O libvlc está instalado no sistema? */
        val available: Boolean by lazy {
            runCatching { uk.co.caprica.vlcj.factory.discovery.NativeDiscovery().discover() }.getOrDefault(false)
        }

        private val factory: MediaPlayerFactory by lazy {
            MediaPlayerFactory(
                "--no-video-title-show", "--no-osd", "--quiet", "--no-xlib",
                "--no-snapshot-preview", "--no-sub-autodetect-file", "--network-caching=3000",
                "--http-reconnect", "--no-stats",
            )
        }
    }

    private val player: EmbeddedMediaPlayer = factory.mediaPlayers().newEmbeddedMediaPlayer()

    private val _frame = MutableStateFlow<VideoFrame?>(null)
    val frame: StateFlow<VideoFrame?> = _frame.asStateFlow()

    private val _state = MutableStateFlow(VlcState())
    val state: StateFlow<VlcState> = _state.asStateFlow()

    private val _volume = MutableStateFlow(100)
    val volume: StateFlow<Int> = _volume.asStateFlow()

    @Volatile private var pixels = ByteArray(0)
    @Volatile private var lastFrameAt = 0L
    @Volatile private var loadedAt = 0L
    @Volatile private var pauseWhenStarted = false
    @Volatile private var firstFrameLogged = true
    private fun since() = (System.currentTimeMillis() - loadedAt) / 1000.0

    /** Tamanho real do vídeo (o VLC às vezes entrega o quadro com linhas a mais no final). */
    @Volatile private var realDim: java.awt.Dimension? = null
    private fun visibleW(fallback: Int) = (realDim ?: queryDim())?.width?.takeIf { it > 0 } ?: fallback
    private fun visibleH(fallback: Int) = (realDim ?: queryDim())?.height?.takeIf { it > 0 } ?: fallback
    private fun queryDim(): java.awt.Dimension? =
        runCatching { player.video().videoDimension() }.getOrNull()?.also { realDim = it }

    /** Posição e duração em milissegundos (a duração é 0 enquanto não se sabe, ou em transmissões ao vivo). */
    val currentPosition: Long get() = runCatching { player.status().time() }.getOrDefault(0L).coerceAtLeast(0)
    val duration: Long get() = runCatching { player.status().length() }.getOrDefault(0L).coerceAtLeast(0)
    val speed: Float get() = runCatching { player.status().rate() }.getOrDefault(1f)

    init {
        player.videoSurface().set(
            factory.videoSurfaces().newVideoSurface(
                object : BufferFormatCallback {
                    override fun getBufferFormat(sourceWidth: Int, sourceHeight: Int): BufferFormat {
                        // Quadros acima de 720p são reduzidos: menos cópia de memória por quadro (a tela não precisa de mais)
                        val scale = minOf(1f, 1280f / sourceWidth, 720f / sourceHeight)
                        val w = ((sourceWidth * scale).toInt() and 1.inv()).coerceAtLeast(2)
                        val h = ((sourceHeight * scale).toInt() and 1.inv()).coerceAtLeast(2)
                        return RV32BufferFormat(w, h)
                    }
                    override fun newFormatSize(bufferWidth: Int, bufferHeight: Int, displayWidth: Int, displayHeight: Int) {}
                    override fun allocatedBuffers(buffers: Array<out ByteBuffer>) {}
                },
                object : RenderCallback {
                    override fun lock(mediaPlayer: MediaPlayer) {}
                    override fun unlock(mediaPlayer: MediaPlayer) {}
                    override fun display(mediaPlayer: MediaPlayer, nativeBuffers: Array<out ByteBuffer>, bufferFormat: BufferFormat, displayWidth: Int, displayHeight: Int) {
                        // No máximo uns 30 quadros por segundo na tela (poupa processador e memória)
                        val now = System.nanoTime()
                        if (now - lastFrameAt < 30_000_000L) return
                        lastFrameAt = now
                        if (!firstFrameLogged) { firstFrameLogged = true; Log.i("VlcPlayer", "primeiro quadro após ${since()}s") }
                        val w = bufferFormat.width
                        val h = bufferFormat.height
                        val size = w * h * 4
                        if (pixels.size != size) pixels = ByteArray(size)
                        val buf = nativeBuffers[0]
                        buf.rewind()
                        buf.get(pixels, 0, minOf(size, buf.remaining()))
                        val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
                        _frame.value = VideoFrame(
                            Image.makeRaster(info, pixels, w * 4).toComposeImageBitmap(), w, h,
                            visibleW(displayWidth).coerceIn(1, w), visibleH(displayHeight).coerceIn(1, h),
                        )
                        if (pauseWhenStarted) {
                            pauseWhenStarted = false
                            Thread { runCatching { player.controls().setPause(true) } }.start() // fora do VLC, para não travar
                        }
                    }
                },
                true,
            ),
        )
        player.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) {
                Log.i("VlcPlayer", "VLC: tocando após ${since()}s")
                update { it.copy(playing = true, buffering = false, ended = false, error = false) }
            }
            override fun paused(mediaPlayer: MediaPlayer) = update { it.copy(playing = false) }
            override fun stopped(mediaPlayer: MediaPlayer) = update { it.copy(playing = false, buffering = false) }
            override fun finished(mediaPlayer: MediaPlayer) = update { it.copy(playing = false, buffering = false, ended = true) }
            override fun error(mediaPlayer: MediaPlayer) {
                Log.w("VlcPlayer", "erro do VLC após ${since()}s")
                update { it.copy(playing = false, buffering = false, error = true) }
            }
            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) = update { it.copy(buffering = newCache < 100f) }
        })
        _volume.value = player.audio().volume().coerceIn(0, 200)
    }

    private fun update(f: (VlcState) -> VlcState) { _state.value = f(_state.value) }

    /**
     * Abre e toca. [audioUrl] é uma faixa de áudio separada (o YouTube entrega vídeo e
     * áudio em arquivos distintos); [startMs] é de onde começar.
     */
    fun load(mrl: String, audioUrl: String?, startMs: Long, autoPlay: Boolean = true, userAgent: String? = null) {
        val options = mutableListOf<String>()
        if (audioUrl != null) options += ":input-slave=$audioUrl"
        if (startMs > 0) options += ":start-time=${startMs / 1000.0}"
        if (userAgent != null) options += ":http-user-agent=$userAgent"
        realDim = null
        loadedAt = System.currentTimeMillis()
        firstFrameLogged = false
        _frame.value = null
        _state.value = VlcState(hasMedia = true, buffering = true)
        // Pausado: abre tocando e pausa assim que o primeiro quadro aparece (o VLC fica "carregando" para sempre se só preparar)
        pauseWhenStarted = !autoPlay
        player.media().play(mrl, *options.toTypedArray())
    }

    /** Quantas faixas de áudio o VLC encontrou (-1 se não deu para saber). */
    fun audioTrackCount(): Int = runCatching { player.audio().trackCount() }.getOrDefault(-1)

    fun play() { player.controls().play() }
    fun pause() { player.controls().setPause(true) }
    fun togglePause() { player.controls().pause() }
    fun seekTo(ms: Long) { player.controls().setTime(ms.coerceAtLeast(0)) }
    fun setSpeed(speed: Float) { player.controls().setRate(speed) }
    fun setVolume(v: Int) { val x = v.coerceIn(0, 200); player.audio().setVolume(x); _volume.value = x }
    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()
    fun setMuted(m: Boolean) { player.audio().isMute = m; _muted.value = m }
    val isMuted: Boolean get() = _muted.value

    fun stop() {
        player.controls().stop()
        _frame.value = null
        _state.value = VlcState()
    }

    /** Altura do vídeo que está sendo decodificado (0 se desconhecida). */
    fun videoHeight(): Int = runCatching { player.video().videoDimension()?.height ?: 0 }.getOrDefault(0)

    fun release() {
        runCatching { player.release() }
    }
}
