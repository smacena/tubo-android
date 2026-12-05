package com.tubo.android.download

import com.tubo.android.data.Library
import com.tubo.android.data.VideoItem
import com.tubo.android.data.db.Download
import com.tubo.android.platform.AppDirs
import com.tubo.android.platform.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Fila de downloads (vídeo ou só áudio) para assistir sem internet. */
object Downloads {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    /** Baixa um de cada vez, na ordem em que foram pedidos. */
    private val gate = kotlinx.coroutines.sync.Semaphore(1)

    fun observeAll(): Flow<List<Download>> = Library.database.downloads().observeAll()
    fun observe(url: String): Flow<Download?> = Library.database.downloads().observe(url)

    /** Download concluído com arquivo existente, se houver. */
    suspend fun completed(url: String): Download? =
        Library.database.downloads().get(url)?.takeIf { it.isDone && it.filePath != null && File(it.filePath).exists() }

    /** Ppede o download (height = 0 baixa só o áudio). */
    suspend fun start(context: Context, video: VideoItem, height: Int) {
        Library.database.downloads().upsert(
            Download(
                url = video.url, title = video.title, thumbnail = video.thumbnail, channelName = video.channelName,
                durationSeconds = video.durationSeconds, kind = if (height == 0) "audio" else "video", height = height,
                filePath = null, totalBytes = 0, downloadedBytes = 0, status = "queued", error = null,
                createdAt = System.currentTimeMillis(),
            ),
        )
        jobs.remove(video.url)?.cancel()
        jobs[video.url] = scope.launch {
            gate.acquire()
            try {
                DownloadWorker(video.url, height).run()
            } finally {
                gate.release()
                jobs.remove(video.url)
            }
        }
    }

    /** Há download em andamento (para o app não fechar de vez)? */
    fun hasActive(): Boolean = jobs.isNotEmpty()

    /** Retoma na abertura do app os downloads que ficaram pela metade. */
    suspend fun resumePending(context: Context) {
        Library.database.downloads().all().filter { !it.isDone && it.status != "failed" }.forEach { d ->
            runCatching { start(context, com.tubo.android.data.VideoItem(
                url = d.url, title = d.title, thumbnail = d.thumbnail, channelName = d.channelName, channelUrl = null,
                durationSeconds = d.durationSeconds, viewCount = -1, uploadedText = null, isLive = false, isShort = false,
            ), d.height) }
        }
    }

    /** Cancela (se estiver baixando) e apaga o arquivo. */
    suspend fun delete(context: Context, url: String) {
        jobs.remove(url)?.cancel()
        val d = Library.database.downloads().get(url)
        d?.filePath?.let { File(it).delete() }
        tempDir(url).deleteRecursively()
        Library.database.downloads().delete(url)
    }

    internal fun outputDir(): File = File(AppDirs.data, "downloads").apply { mkdirs() }

    internal fun tempDir(url: String): File =
        File(AppDirs.cache, "downloads/" + url.hashCode().toUInt().toString(16))
}
