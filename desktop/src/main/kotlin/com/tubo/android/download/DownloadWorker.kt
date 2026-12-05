package com.tubo.android.download

import com.tubo.android.data.Library
import com.tubo.android.data.YouTubeRepository
import com.tubo.android.platform.Notifier
import com.tubo.android.platform.Uri
import com.tubo.android.player.YoutubeStreamInterceptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import java.io.File
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext

/**
 * Baixa um vídeo: escolhe vídeo H.264 (MP4) + áudio AAC (M4A), baixa em pedaços
 * e junta os dois num único MP4 com o ffmpeg (instalado junto com o app). Só áudio: salva o M4A.
 */
class DownloadWorker(private val url: String, private val height: Int) {

    companion object {
        private const val CHUNK = 8L * 1024 * 1024
    }

    private val dao get() = Library.database.downloads()
    private var title = "vídeo"

    suspend fun run() = withContext(Dispatchers.IO) {
        title = dao.get(url)?.title ?: title
        val temp = Downloads.tempDir(url).apply { mkdirs() }
        try {
            val info = YouTubeRepository.video(url).info
            val audio = info.audioStreams.orEmpty()
                .filter { it.format == MediaFormat.M4A && it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
                .filter { it.audioTrackType == null || it.audioTrackType == org.schabi.newpipe.extractor.stream.AudioTrackType.ORIGINAL }
                .ifEmpty {
                    info.audioStreams.orEmpty().filter { it.format == MediaFormat.M4A && it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
                }
                .maxByOrNull { it.averageBitrate }
            val id = Uri.parse(info.url).getQueryParameter("v") ?: url.hashCode().toString()
            val outDir = Downloads.outputDir()

            val output: File = if (height == 0) {
                audio ?: error("Não há áudio compatível para baixar")
                val out = File(outDir, "$id.m4a")
                download(url, listOf(audio), listOf(out))
                out
            } else {
                val video = info.videoOnlyStreams.orEmpty()
                    .filter {
                        it.format == MediaFormat.MPEG_4 && it.codec?.startsWith("avc1") == true &&
                            it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.height <= height
                    }
                    .maxWithOrNull(compareBy({ it.height }, { it.fps }))
                val out = File(outDir, "$id.mp4")
                if (video != null && audio != null) {
                    val v = File(temp, "video.mp4")
                    val a = File(temp, "audio.m4a")
                    download(url, listOf(video, audio), listOf(v, a))
                    mux(v, a, out)
                } else {
                    // Sem formato separado compatível: vídeo com áudio junto (qualidade menor)
                    val muxed = info.videoStreams.orEmpty()
                        .filter { it.format == MediaFormat.MPEG_4 && it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
                        .maxByOrNull { it.height } ?: error("Não há formato compatível para baixar")
                    download(url, listOf(muxed), listOf(out))
                }
                out
            }
            dao.done(url, output.absolutePath, output.length())
            Notifier.show("download concluído", "$title · ${mb(output.length())}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val text = (e.message ?: "") + " " + (e.cause?.message ?: "")
            val name = e::class.java.simpleName
            val message = when {
                text.contains("ENOSPC") || text.contains("No space left", ignoreCase = true) ->
                    "Sem espaço no computador. Libere espaço e tente de novo."
                name.contains("UnknownHost") || name.contains("Socket") || name.contains("Connect") || name.contains("SSL") ||
                    name.contains("EOF") || text.contains("unexpected end of stream", ignoreCase = true) ->
                    "A internet caiu durante o download. Tente de novo."
                e is IllegalStateException -> e.message ?: "O download não foi concluído."
                else -> com.tubo.android.ui.components.friendlyText(e)
            }
            dao.failed(url, message)
            Notifier.show("download falhou", "$title · $message")
        } finally {
            temp.deleteRecursively()
        }
    }

    /** Baixa vários streams em sequência, com progresso somado. */
    private suspend fun download(url: String, streams: List<Stream>, files: List<File>) {
        val sizes = streams.map { s -> s.itagItem?.contentLength?.takeIf { it > 0 } ?: 0L }
        var total = sizes.sum()
        // Confere o espaço antes de começar (vídeo + áudio separados ocupam o dobro até juntar)
        val dir = files.first().parentFile
        if (total > 0 && dir != null) {
            val needed = total * (if (streams.size > 1) 2 else 1) + 50L * 1024 * 1024
            if (dir.usableSpace in 1 until needed) {
                error("Sem espaço no computador: precisa de ${mb(needed)} livres e há ${mb(dir.usableSpace)}.")
            }
        }
        var doneBefore = 0L
        streams.forEachIndexed { i, stream ->
            val file = files[i]
            file.parentFile?.mkdirs()
            RandomAccessFile(file, "rw").use { raf ->
                raf.setLength(0)
                var pos = 0L
                var length = sizes[i]
                while (length == 0L || pos < length) {
                    coroutineContext.ensureActive()
                    val end = pos + CHUNK - 1
                    val request = Request.Builder().url(stream.content).header("Range", "bytes=$pos-$end").build()
                    YoutubeStreamInterceptor.mediaClient.newCall(request).execute().use { response ->
                        if (response.code == 416) { length = pos; return@use }
                        if (!response.isSuccessful) error("O servidor recusou o download (${response.code})")
                        if (length == 0L) {
                            length = response.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1
                            if (length > 0) total += length
                        }
                        val bytes = response.body.byteStream()
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            val n = bytes.read(buffer)
                            if (n < 0) break
                            raf.write(buffer, 0, n)
                            pos += n
                        }
                        // Sem tamanho conhecido e resposta inteira (200): terminou
                        if (response.code == 200) length = pos
                    }
                    if (length < 0) length = 0
                    dao.progress(url, doneBefore + pos, total)
                }
                doneBefore += pos
            }
        }
    }

    /** Junta vídeo (MP4) e áudio (M4A) num MP4, sem recodificar (usa o ffmpeg). */
    private fun mux(videoFile: File, audioFile: File, out: File) {
        val process = ProcessBuilder(
            "ffmpeg", "-y", "-loglevel", "error", "-i", videoFile.absolutePath, "-i", audioFile.absolutePath,
            "-c", "copy", "-movflags", "+faststart", out.absolutePath,
        ).redirectErrorStream(true).start()
        val log = process.inputStream.bufferedReader().readText()
        if (process.waitFor() != 0 || !out.exists() || out.length() == 0L) {
            out.delete()
            error("Não foi possível juntar o vídeo e o áudio. ${log.lines().lastOrNull { it.isNotBlank() }.orEmpty()}".trim())
        }
    }

    private fun mb(bytes: Long) = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "%.0f MB".format(bytes / 1e6)
}
