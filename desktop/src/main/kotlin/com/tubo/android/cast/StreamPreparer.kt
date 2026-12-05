package com.tubo.android.cast

import com.tubo.android.platform.Context
import com.tubo.android.data.VideoDetails
import com.tubo.android.download.Downloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.w3c.dom.Element
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/** Monta o que a TV vai tocar, servido pelo [LocalStreamServer]. */
object StreamPreparer {

    /** [key] identifica o formato escolhido, para não tentar o mesmo duas vezes. */
    data class Prepared(val url: String, val contentType: String, val description: String, val key: String = description)

    /**
     * Para Chromecast: manifesto DASH com vídeo H.264 (até [maxHeight]) e áudio AAC,
     * os dois passando pelo celular. null se o vídeo não tiver esses formatos.
     */
    suspend fun dash(context: Context, details: VideoDetails, maxHeight: Int = 1080, maxFps: Int = 60): Prepared? = withContext(Dispatchers.IO) {
        val info = details.info
        // Até 1080p: H.264 (toca em qualquer TV). Acima: VP9, o único formato 4K do YouTube
        // (ignora o VP9 HDR, "vp9.2"/"vp09.02", que poucas TVs aceitam por aqui)
        fun isAvc(s: org.schabi.newpipe.extractor.stream.VideoStream) =
            s.format == MediaFormat.MPEG_4 && s.codec?.startsWith("avc1") == true
        fun isVp9(s: org.schabi.newpipe.extractor.stream.VideoStream) =
            s.format == MediaFormat.WEBM && (s.codec == "vp9" || s.codec?.startsWith("vp09.00") == true)
        val video = info.videoOnlyStreams.orEmpty()
            .filter {
                it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.itagItem != null &&
                    it.height <= maxHeight && it.fps <= maxFps && (isAvc(it) || (isVp9(it) && it.height > 1080))
            }
            .maxWithOrNull(compareBy({ it.height }, { it.fps }, { if (isAvc(it)) 1 else 0 })) ?: return@withContext null
        val audio = info.audioStreams.orEmpty()
            .filter { it.format == MediaFormat.M4A && it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.itagItem != null }
            .let { list -> list.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }.ifEmpty { list } }
            .maxByOrNull { it.averageBitrate } ?: return@withContext null

        LocalStreamServer.clearRoutes()
        val webm = video.format == MediaFormat.WEBM
        val vUrl = LocalStreamServer.publish(
            context, if (webm) "v.webm" else "v.mp4",
            LocalStreamServer.Route.Proxy(video.content, if (webm) "video/webm" else "video/mp4", video.itagItem!!.contentLength),
        )
        val aUrl = LocalStreamServer.publish(context, "a.m4a", LocalStreamServer.Route.Proxy(audio.content, "audio/mp4", audio.itagItem!!.contentLength))

        val vMpd = YoutubeProgressiveDashManifestCreator.fromProgressiveStreamingUrl(video.content, video.itagItem!!, info.duration)
        val aMpd = YoutubeProgressiveDashManifestCreator.fromProgressiveStreamingUrl(audio.content, audio.itagItem!!, info.duration)
        val manifest = merge(vMpd, aMpd, vUrl, aUrl)
        val url = LocalStreamServer.publish(context, "manifest.mpd", LocalStreamServer.Route.Text(manifest, "application/dash+xml"))
        val label = (if (video.height >= 2160) "4K" else "${video.height}p") + (if (video.fps > 30) " ${video.fps} quadros" else "")
        Prepared(url, "application/dash+xml", label, "dash-" + video.itag)
    }

    /**
     * Arquivo único (vídeo + áudio juntos), para Smart TVs e como reserva do Chromecast:
     * o download, se houver; senão a versão com áudio junto do YouTube (geralmente 360p).
     */
    suspend fun progressive(context: Context, details: VideoDetails): Prepared? = withContext(Dispatchers.IO) {
        LocalStreamServer.clearRoutes()
        Downloads.completed(details.url)?.takeIf { it.kind == "video" }?.let { d ->
            val url = LocalStreamServer.publish(context, "video.mp4", LocalStreamServer.Route.FileRoute(java.io.File(d.filePath!!), "video/mp4"))
            return@withContext Prepared(url, "video/mp4", "${d.height}p (baixado)", "baixado")
        }
        val muxed = details.info.videoStreams.orEmpty()
            .filter { it.format == MediaFormat.MPEG_4 && it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .maxByOrNull { it.height } ?: return@withContext null
        val length = muxed.itagItem?.contentLength ?: -1
        val url = LocalStreamServer.publish(context, "video.mp4", LocalStreamServer.Route.Proxy(muxed.content, "video/mp4", length))
        Prepared(url, "video/mp4", "${muxed.height}p (arquivo único)", "unico-" + muxed.itag)
    }

    /** Junta os dois manifestos num só (adaptação de áudio dentro do período do vídeo). */
    private fun merge(videoMpd: String, audioMpd: String, videoUrl: String, audioUrl: String): String {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val vDoc = factory.newDocumentBuilder().parse(videoMpd.byteInputStream())
        val aDoc = factory.newDocumentBuilder().parse(audioMpd.byteInputStream())
        fun setBaseUrl(doc: org.w3c.dom.Document, url: String) {
            val list = doc.getElementsByTagNameNS("*", "BaseURL")
            for (i in 0 until list.length) list.item(i).textContent = url
        }
        setBaseUrl(vDoc, videoUrl)
        setBaseUrl(aDoc, audioUrl)
        val vPeriod = vDoc.getElementsByTagNameNS("*", "Period").item(0) as Element
        val aSets = aDoc.getElementsByTagNameNS("*", "AdaptationSet")
        for (i in 0 until aSets.length) {
            val imported = vDoc.importNode(aSets.item(i), true) as Element
            imported.setAttribute("id", "1")
            vPeriod.appendChild(imported)
        }
        val writer = StringWriter()
        TransformerFactory.newInstance().newTransformer().transform(DOMSource(vDoc), StreamResult(writer))
        return writer.toString()
    }
}
