package com.tubo.android.player

import com.tubo.android.platform.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

/** Escolhe os melhores streams de um vídeo e prepara as peças para o player. */
/** Escolhas de áudio por vídeo (valem enquanto o Tubo está aberto). */
object AudioChoice {
    /** Faixa escolhida pela pessoa (id da faixa do YouTube, ex.: "pt-BR.4"). */
    val track = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** Vídeos em que o áudio Opus ficou mudo: usa o M4A. */
    val preferAac: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
}

object MediaResolver {

    private const val TAG = "MediaResolver"

    /** O app vai até 1080p, como na especificação. */
    const val MAX_HEIGHT = 1080

    class ResolveException(message: String) : Exception(message)

    /**
     * [targetHeight] é o máximo (dos ajustes ou escolhido à mão). Com [auto], o player
     * recebe todas as qualidades até esse máximo e escolhe sozinho conforme a internet.
     */
    suspend fun resolve(
        info: StreamInfo,
        targetHeight: Int,
        audioOnly: Boolean = false,
        auto: Boolean = com.tubo.android.data.Settings.autoQuality.value,
    ): ResolvedMedia =
        withContext(Dispatchers.IO) { resolveBlocking(info, targetHeight, audioOnly, auto) }

    fun resolveBlocking(info: StreamInfo, targetHeight: Int, audioOnly: Boolean = false, auto: Boolean = false): ResolvedMedia {
        val subtitles = pickSubtitles(info)
        if (audioOnly && info.streamType != StreamType.LIVE_STREAM && info.streamType != StreamType.AUDIO_LIVE_STREAM) {
            pickAudio(info.audioStreams.orEmpty(), info.url)?.let { toPiece(it, info) }?.let { piece ->
                return ResolvedMedia(info.url, listOf(piece), subtitles, 0, emptyList(), info.duration, audioOnly = true)
            }
        }
        return when (info.streamType) {
            StreamType.LIVE_STREAM, StreamType.AUDIO_LIVE_STREAM -> resolveLive(info, subtitles)
            else -> resolveVod(info, targetHeight, subtitles, auto)
        }
    }

    private fun resolveLive(info: StreamInfo, subtitles: List<MediaPiece.Subtitle>): ResolvedMedia {
        val piece = when {
            !info.hlsUrl.isNullOrEmpty() -> MediaPiece.Hls(info.hlsUrl)
            !info.dashMpdUrl.isNullOrEmpty() -> MediaPiece.Hls(info.dashMpdUrl)
            else -> throw ResolveException("Esta transmissão ao vivo não tem um formato compatível")
        }
        return ResolvedMedia(info.url, listOf(piece), subtitles, 0, emptyList(), 0)
    }

    private fun resolveVod(
        info: StreamInfo,
        targetHeight: Int,
        subtitles: List<MediaPiece.Subtitle>,
        auto: Boolean = false,
    ): ResolvedMedia {
        val videoOnly = info.videoOnlyStreams.orEmpty()
            .filter { it.height in 1..MAX_HEIGHT && it.deliveryMethod != DeliveryMethod.TORRENT }
        val muxed = info.videoStreams.orEmpty()
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl }
        val audio = pickAudio(info.audioStreams.orEmpty(), info.url)

        val heights = (videoOnly.map { it.height } + muxed.map { it.height })
            .filter { it > 0 }.distinct().sorted()

        // 0) Automática: escolhe a melhor qualidade que a internet aguenta agora
        //    (o PlayerConnection troca depois, se a internet mudar)
        val effectiveTarget = if (auto && videoOnly.isNotEmpty() && audio != null) autoHeight(videoOnly, audio, targetHeight) else targetHeight

        // 1) Vídeo sem áudio + áudio separado (o normal no YouTube)
        if (videoOnly.isNotEmpty() && audio != null) {
            val video = pickVideo(videoOnly, effectiveTarget)
            val pieces = listOfNotNull(toPiece(video, info), toPiece(audio, info))
            if (pieces.size == 2) {
                return ResolvedMedia(info.url, pieces, subtitles, video.height, heights, info.duration, auto = auto)
            }
        }

        // 2) Vídeo com áudio junto (qualidade baixa, mas sempre funciona)
        if (muxed.isNotEmpty()) {
            val video = pickVideo(muxed, targetHeight)
            return ResolvedMedia(
                info.url,
                listOf(MediaPiece.Progressive(video.content)),
                subtitles,
                video.height,
                heights,
                info.duration,
            )
        }

        // 3) Só áudio
        if (audio != null) {
            toPiece(audio, info)?.let {
                return ResolvedMedia(info.url, listOf(it), subtitles, 0, emptyList(), info.duration)
            }
        }

        // 4) Último recurso: manifestos prontos do próprio YouTube
        if (!info.dashMpdUrl.isNullOrEmpty()) {
            return ResolvedMedia(info.url, listOf(MediaPiece.Hls(info.dashMpdUrl)), subtitles, 0, emptyList(), info.duration)
        }
        if (!info.hlsUrl.isNullOrEmpty()) {
            return ResolvedMedia(info.url, listOf(MediaPiece.Hls(info.hlsUrl)), subtitles, 0, emptyList(), info.duration)
        }
        throw ResolveException("Não foi encontrado nenhum formato reproduzível para este vídeo")
    }

    /** Maior altura que não passa do alvo; prefere H.264 (decodificado por hardware em todo celular). */
    private fun pickVideo(streams: List<VideoStream>, targetHeight: Int): VideoStream {
        val fitting = streams.filter { it.height <= targetHeight }
        val height = (fitting.ifEmpty { listOf(streams.minBy { it.height }) }).maxOf { it.height }
        return streams.filter { it.height == height }
            .sortedWith(
                compareBy<VideoStream> { codecRank(it.codec) }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.bitrate },
            )
            .first()
    }

    /**
     * Qualidade automática: a maior (até [max]) cujo fluxo de dados (vídeo + áudio) cabe em
     * 70% da velocidade medida da internet. Sem medida ainda, usa o máximo.
     */
    private fun autoHeight(videoOnly: List<VideoStream>, audio: AudioStream, max: Int): Int {
        val bps = Bandwidth.bitsPerSecond() ?: return max
        val audioBits = audio.averageBitrate.coerceAtLeast(0) * 1000L
        val candidates = videoOnly.filter { it.height in 1..max }.map { it.height }.distinct().sortedDescending()
        for (h in candidates) {
            val stream = pickVideo(videoOnly, h)
            val bits = stream.bitrate.toLong().takeIf { it > 0 } ?: (h * 2500L)
            if (bits + audioBits <= bps * 0.7) return h
        }
        return candidates.lastOrNull() ?: max
    }

    private fun codecRank(codec: String?): Int = when {
        codec == null -> 1
        codec.startsWith("avc1") -> 0
        codec.startsWith("vp9") || codec.startsWith("vp09") -> 1
        codec.startsWith("av01") -> 2
        else -> 3
    }

    /**
     * Áudio do vídeo: a faixa que a pessoa escolheu (idioma/dublagem); sem escolha, a original.
     * Dentro da faixa, a maior taxa de bits (ou o formato M4A, se o Opus ficou sem som).
     */
    private fun pickAudio(streams: List<AudioStream>, videoUrl: String): AudioStream? {
        val usable = streams.filter { it.deliveryMethod != DeliveryMethod.TORRENT }
        if (usable.isEmpty()) return null
        val chosen = AudioChoice.track[videoUrl]?.let { id -> usable.filter { it.audioTrackId == id } }.orEmpty()
        val track = chosen.ifEmpty {
            usable.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }.ifEmpty { usable }
        }
        // O VLC tem bugs conhecidos ao decodificar o áudio Opus/WebM do YouTube (volume/ganho errado).
        // No computador prefere sempre o AAC/M4A; só usa o Opus quando o vídeo não tiver AAC.
        track.filter { it.format == org.schabi.newpipe.extractor.MediaFormat.M4A }.maxByOrNull { it.averageBitrate }?.let { return it }
        return track.maxBy { it.averageBitrate }
    }

    private const val MAX_SUBTITLES = 5
    private val PREFERRED_LANGS = listOf("pt", "en", "es")

    /**
     * Legendas que o player carrega ao abrir o vídeo: no máximo 5, priorizando as
     * feitas por pessoas e português, inglês e espanhol (vídeos com dezenas de
     * legendas automáticas pesavam demais).
     */
    private fun pickSubtitles(info: StreamInfo): List<MediaPiece.Subtitle> =
        baseSubtitles(info).sortedWith(
            compareBy<MediaPiece.Subtitle>(
                { it.label.contains("automática") },
                { PREFERRED_LANGS.indexOf(it.language.substringBefore('-')).let { i -> if (i < 0) 99 else i } },
            ),
        ).take(MAX_SUBTITLES)

    /** Legendas do vídeo, para quando o player teve de recarregar sem elas. */
    fun subtitlesOf(info: StreamInfo): List<MediaPiece.Subtitle> = baseSubtitles(info)

    /**
     * Legenda de origem para traduzir para português, ou null se o vídeo já tem
     * português feito por pessoas, não tem legendas ou a opção está desligada.
     */
    fun translationSource(tracks: List<MediaPiece.Subtitle>): MediaPiece.Subtitle? {
        if (!com.tubo.android.data.Settings.translatedSubtitles.value || tracks.isEmpty()) return null
        // Já tem português (feito por pessoas ou automático): não precisa traduzir
        if (tracks.any { it.language.startsWith("pt") && !it.label.contains("traduzida") }) return null
        val others = tracks.filterNot { it.language.startsWith("pt") }.ifEmpty { tracks }
        return others.firstOrNull { !it.label.contains("automática") } ?: others.first()
    }

    private fun baseSubtitles(info: StreamInfo): List<MediaPiece.Subtitle> =
        info.subtitles.orEmpty()
            .filter { it.isUrl && (it.format == MediaFormat.VTT || it.format == MediaFormat.TTML) }
            .groupBy { it.languageTag to it.isAutoGenerated }
            .map { (_, list) -> list.firstOrNull { it.format == MediaFormat.VTT } ?: list.first() }
            .sortedBy { it.isAutoGenerated }
            .map {
                MediaPiece.Subtitle(
                    uri = it.content,
                    mimeType = if (it.format == MediaFormat.VTT) "text/vtt" else "application/ttml+xml",
                    language = it.languageTag,
                    label = it.displayLanguageName + if (it.isAutoGenerated) " (automática)" else "",
                )
            }

    /** Converte um stream do YouTube numa peça; null se não der. */
    private fun toPiece(stream: Stream, info: StreamInfo): MediaPiece? {
        if (stream.deliveryMethod == DeliveryMethod.HLS) return MediaPiece.Hls(stream.content)
        if (stream.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP || !stream.isUrl) return null
        val audio = stream is AudioStream
        val video = stream as? VideoStream
        val mime = stream.format?.mimeType ?: if (audio) "audio/mp4" else "video/mp4"
        return MediaPiece.Remote(
            uri = stream.content,
            mimeType = mime,
            contentLength = stream.itagItem?.contentLength ?: -1,
            height = video?.height ?: 0,
            fps = video?.fps ?: 0,
            codec = video?.codec ?: (stream as? AudioStream)?.codec,
            bitrate = if (audio) (stream as AudioStream).averageBitrate * 1000 else video?.bitrate ?: 0,
            isAudio = audio,
        )
    }
}
