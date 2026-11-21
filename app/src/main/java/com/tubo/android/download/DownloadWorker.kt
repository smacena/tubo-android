package com.tubo.android.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.tubo.android.data.Library
import com.tubo.android.data.YouTubeRepository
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
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext

/**
 * Baixa um vídeo: escolhe vídeo H.264 (MP4) + áudio AAC (M4A), baixa em pedaços
 * e junta os dois num único MP4 com o MediaMuxer do Android. Só áudio: salva o M4A.
 */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    companion object {
        const val KEY_URL = "url"
        const val KEY_HEIGHT = "height"
        private const val CHANNEL = "downloads"
        private const val CHUNK = 8L * 1024 * 1024
    }

    private val dao get() = Library.database.downloads()
    private var title = "vídeo"

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val url = inputData.getString(KEY_URL) ?: return@withContext Result.failure()
        val height = inputData.getInt(KEY_HEIGHT, 0)
        title = dao.get(url)?.title ?: title
        runCatching { setForeground(foregroundInfo(0f)) }
        val temp = Downloads.tempDir(applicationContext, url).apply { mkdirs() }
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
            val outDir = Downloads.outputDir(applicationContext)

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
            notifyFinished("download concluído", "$title · ${mb(output.length())}")
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val text = (e.message ?: "") + " " + (e.cause?.message ?: "")
            val name = e::class.java.simpleName
            val message = when {
                text.contains("ENOSPC") || text.contains("No space left", ignoreCase = true) ->
                    "Sem espaço no celular. Libere espaço e tente de novo."
                name.contains("UnknownHost") || name.contains("Socket") || name.contains("Connect") || name.contains("SSL") ||
                    name.contains("EOF") || text.contains("unexpected end of stream", ignoreCase = true) ->
                    "A internet caiu durante o download. Tente de novo."
                e is IllegalStateException -> e.message ?: "O download não foi concluído."
                else -> com.tubo.android.ui.components.friendlyText(e)
            }
            dao.failed(url, message)
            notifyFinished("download falhou", "$title · $message")
            Result.failure()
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
                error("Sem espaço no celular: precisa de ${mb(needed)} livres e há ${mb(dir.usableSpace)}.")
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
                    if (total > 0) runCatching { setForeground(foregroundInfo((doneBefore + pos).toFloat() / total, doneBefore + pos, total)) }
                }
                doneBefore += pos
            }
        }
    }

    /** Junta vídeo (MP4) e áudio (M4A) num MP4, sem recodificar. */
    private fun mux(videoFile: File, audioFile: File, out: File) {
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val extractors = listOf(videoFile, audioFile).map { f ->
            MediaExtractor().apply { setDataSource(f.absolutePath); selectTrack(0) }
        }
        try {
            val tracks = extractors.map { muxer.addTrack(it.getTrackFormat(0)) }
            muxer.start()
            val buffer = ByteBuffer.allocate(4 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            extractors.forEachIndexed { i, ex ->
                while (true) {
                    val size = ex.readSampleData(buffer, 0)
                    if (size < 0) break
                    info.set(
                        0, size, ex.sampleTime,
                        if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0,
                    )
                    muxer.writeSampleData(tracks[i], buffer, info)
                    ex.advance()
                }
            }
            muxer.stop()
        } finally {
            extractors.forEach { it.release() }
            runCatching { muxer.release() }
        }
    }

    private fun mb(bytes: Long) = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "%.0f MB".format(bytes / 1e6)

    private fun ensureChannel(): NotificationManager {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        }
        return nm
    }

    private fun openAppIntent() = android.app.PendingIntent.getActivity(
        applicationContext, 1,
        android.content.Intent(applicationContext, com.tubo.android.MainActivity::class.java),
        android.app.PendingIntent.FLAG_IMMUTABLE,
    )

    private fun notifyFinished(heading: String, text: String) {
        val nm = ensureChannel()
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(heading)
            .setContentText(text)
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(inputData.getString(KEY_URL).hashCode() + 1, n) }
    }

    private fun foregroundInfo(progress: Float, done: Long = 0, total: Long = 0): ForegroundInfo {
        ensureChannel()
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (total > 0) "baixando · ${mb(done)} de ${mb(total)}" else "baixando")
            .setContentText(title)
            .setContentIntent(openAppIntent())
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            // Mostra na hora (o Android costuma atrasar 10 s, e downloads curtos terminavam antes)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(100, (progress * 100).toInt(), progress <= 0f)
            .build()
        val id = inputData.getString(KEY_URL).hashCode()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, notification)
        }
    }
}
