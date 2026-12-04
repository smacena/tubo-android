@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tubo.android.player

import android.net.Uri
import android.util.Log
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeOtfDashManifestCreator
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubePostLiveStreamDvrDashManifestCreator
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.ByteArrayInputStream

/** Escolhe os melhores streams de um vídeo e prepara as peças para o player. */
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
            pickAudio(info.audioStreams.orEmpty())?.let { toPiece(it, info) }?.let { piece ->
                return ResolvedMedia(info.url, listOf(piece), emptyList(), 0, emptyList(), info.duration, audioOnly = true)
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
            !info.dashMpdUrl.isNullOrEmpty() -> MediaPiece.DashUrl(info.dashMpdUrl)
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
        val audio = pickAudio(info.audioStreams.orEmpty())

        val heights = (videoOnly.map { it.height } + muxed.map { it.height })
            .filter { it > 0 }.distinct().sorted()

        // 0) Automática: várias qualidades num manifesto só; o player adapta à internet
        if (auto && videoOnly.isNotEmpty() && audio != null) {
            val adaptive = runCatching { adaptiveVideo(videoOnly, targetHeight, info) }
                .onFailure { Log.w("MediaResolver", "qualidade automática indisponível", it) }
                .getOrNull()
            val audioPiece = toPiece(audio, info)
            if (adaptive != null && audioPiece != null) {
                return ResolvedMedia(info.url, listOf(adaptive.first, audioPiece), subtitles, adaptive.second, heights, info.duration, auto = true)
            }
        }

        // 1) Vídeo sem áudio + áudio separado (o normal no YouTube)
        if (videoOnly.isNotEmpty() && audio != null) {
            val video = pickVideo(videoOnly, targetHeight)
            val pieces = listOfNotNull(toPiece(video, info), toPiece(audio, info))
            if (pieces.size == 2) {
                return ResolvedMedia(info.url, pieces, subtitles, video.height, heights, info.duration)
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
            return ResolvedMedia(info.url, listOf(MediaPiece.DashUrl(info.dashMpdUrl)), subtitles, 0, emptyList(), info.duration)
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
     * Junta numa só "faixa" de vídeo uma versão de cada qualidade, até [maxHeight], do mesmo
     * formato (o player só troca de qualidade dentro do mesmo formato). Devolve a peça e a
     * maior altura; null se houver só uma qualidade.
     */
    private fun adaptiveVideo(streams: List<VideoStream>, maxHeight: Int, info: StreamInfo): Pair<MediaPiece.Dash, Int>? {
        val top = pickVideo(streams, maxHeight)
        val family = codecFamily(top.codec)
        val chosen = streams
            .filter { it.height <= top.height && codecFamily(it.codec) == family && it.format == top.format }
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl && it.itagItem != null }
            .groupBy { it.height }
            .map { (h, list) -> pickVideo(list, h) }
            .sortedBy { it.height }
        if (chosen.size < 2) return null
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val docs = chosen.map { s ->
            val mpd = YoutubeProgressiveDashManifestCreator.fromProgressiveStreamingUrl(s.content, s.itagItem!!, info.duration)
            factory.newDocumentBuilder().parse(mpd.byteInputStream())
        }
        val main = docs.last()
        val set = main.getElementsByTagNameNS("*", "AdaptationSet").item(0) as org.w3c.dom.Element
        docs.dropLast(1).forEach { doc ->
            val reps = doc.getElementsByTagNameNS("*", "Representation")
            for (i in 0 until reps.length) set.appendChild(main.importNode(reps.item(i), true))
        }
        // Ids únicos por qualidade
        val all = main.getElementsByTagNameNS("*", "Representation")
        for (i in 0 until all.length) (all.item(i) as org.w3c.dom.Element).setAttribute("id", "v$i")
        val writer = java.io.StringWriter()
        javax.xml.transform.TransformerFactory.newInstance().newTransformer()
            .transform(javax.xml.transform.dom.DOMSource(main), javax.xml.transform.stream.StreamResult(writer))
        val uri = chosen.last().content
        return MediaPiece.Dash(uri, parse(uri, writer.toString())) to chosen.last().height
    }

    private fun codecFamily(codec: String?): String = when {
        codec == null -> "?"
        codec.startsWith("avc1") -> "avc1"
        codec.startsWith("vp9") || codec.startsWith("vp09") -> "vp9"
        codec.startsWith("av01") -> "av01"
        else -> codec
    }

    private fun codecRank(codec: String?): Int = when {
        codec == null -> 1
        codec.startsWith("avc1") -> 0
        codec.startsWith("vp9") || codec.startsWith("vp09") -> 1
        codec.startsWith("av01") -> 2
        else -> 3
    }

    /** Áudio original (não dublado) com a maior taxa de bits. */
    private fun pickAudio(streams: List<AudioStream>): AudioStream? {
        val usable = streams.filter { it.deliveryMethod != DeliveryMethod.TORRENT }
        if (usable.isEmpty()) return null
        val original = usable.filter {
            it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL
        }.ifEmpty { usable }
        return original.maxBy { it.averageBitrate }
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
                    mimeType = if (it.format == MediaFormat.VTT) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_TTML,
                    language = it.languageTag,
                    label = it.displayLanguageName + if (it.isAutoGenerated) " (automática)" else "",
                )
            }

    /** Converte um stream do YouTube numa peça; null se não der. */
    private fun toPiece(stream: Stream, info: StreamInfo): MediaPiece? {
        val itag = stream.itagItem
        return try {
            when (stream.deliveryMethod) {
                DeliveryMethod.PROGRESSIVE_HTTP -> {
                    if (itag == null) {
                        MediaPiece.Progressive(stream.content)
                    } else {
                        val mpd = YoutubeProgressiveDashManifestCreator
                            .fromProgressiveStreamingUrl(stream.content, itag, info.duration)
                        MediaPiece.Dash(stream.content, parse(stream.content, mpd))
                    }
                }
                DeliveryMethod.DASH -> {
                    if (itag == null) return null
                    val mpd = if (info.streamType == StreamType.POST_LIVE_STREAM ||
                        info.streamType == StreamType.POST_LIVE_AUDIO_STREAM
                    ) {
                        YoutubePostLiveStreamDvrDashManifestCreator.fromPostLiveStreamDvrStreamingUrl(
                            stream.content, itag, itag.targetDurationSec, info.duration,
                        )
                    } else {
                        YoutubeOtfDashManifestCreator.fromOtfStreamingUrl(stream.content, itag, info.duration)
                    }
                    MediaPiece.Dash(stream.content, parse(stream.content, mpd))
                }
                DeliveryMethod.HLS -> MediaPiece.Hls(stream.content)
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Falha ao preparar stream ${stream.deliveryMethod}", e)
            if (stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && stream.isUrl) {
                MediaPiece.Progressive(stream.content)
            } else {
                null
            }
        }
    }

    private fun parse(uri: String, mpd: String): DashManifest =
        DashManifestParser().parse(Uri.parse(uri), ByteArrayInputStream(mpd.toByteArray()))
}
