package com.tubo.android.download

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.tubo.android.data.Library
import com.tubo.android.data.VideoItem
import com.tubo.android.data.db.Download
import kotlinx.coroutines.flow.Flow
import java.io.File

/** Fila de downloads (vídeo ou só áudio) para assistir sem internet. */
object Downloads {

    fun observeAll(): Flow<List<Download>> = Library.database.downloads().observeAll()
    fun observe(url: String): Flow<Download?> = Library.database.downloads().observe(url)

    /** Download concluído com arquivo existente, se houver. */
    suspend fun completed(url: String): Download? =
        Library.database.downloads().get(url)?.takeIf { it.isDone && it.filePath != null && File(it.filePath).exists() }

    /** height = 0 baixa só o áudio. */
    suspend fun start(context: Context, video: VideoItem, height: Int) {
        Library.database.downloads().upsert(
            Download(
                url = video.url, title = video.title, thumbnail = video.thumbnail, channelName = video.channelName,
                durationSeconds = video.durationSeconds, kind = if (height == 0) "audio" else "video", height = height,
                filePath = null, totalBytes = 0, downloadedBytes = 0, status = "queued", error = null,
                createdAt = System.currentTimeMillis(),
            ),
        )
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_URL to video.url, DownloadWorker.KEY_HEIGHT to height))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(video.url), ExistingWorkPolicy.REPLACE, request)
    }

    /** Cancela (se estiver baixando) e apaga o arquivo. */
    suspend fun delete(context: Context, url: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(url))
        val d = Library.database.downloads().get(url)
        d?.filePath?.let { File(it).delete() }
        tempDir(context, url).deleteRecursively()
        Library.database.downloads().delete(url)
    }

    internal fun outputDir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "downloads").apply { mkdirs() }

    internal fun tempDir(context: Context, url: String): File =
        File(context.cacheDir, "downloads/" + url.hashCode().toUInt().toString(16))

    private fun workName(url: String) = "download:$url"
    private const val TAG = "download"
}
