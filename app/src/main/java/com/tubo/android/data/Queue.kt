package com.tubo.android.data

import com.tubo.android.data.db.QueueEntry
import kotlinx.coroutines.flow.Flow

/** Fila "a seguir": vídeos para ver depois do atual, em ordem. */
object Queue {
    private val dao get() = Library.database.queue()

    val items: Flow<List<QueueEntry>> get() = dao.observe()

    suspend fun all(): List<QueueEntry> = dao.all()

    suspend fun contains(url: String) = dao.all().any { it.url == url }

    /** Adiciona no fim (se já estiver, não duplica). Devolve o tamanho da fila. */
    suspend fun add(video: VideoItem): Int {
        val list = dao.all()
        if (list.none { it.url == video.url }) {
            dao.upsert(
                QueueEntry(
                    url = video.url, title = video.title, thumbnail = video.thumbnail,
                    channelName = video.channelName, channelUrl = video.channelUrl,
                    durationSeconds = video.durationSeconds,
                    position = (list.maxOfOrNull { it.position } ?: -1) + 1,
                    addedAt = System.currentTimeMillis(),
                ),
            )
            return list.size + 1
        }
        return list.size
    }

    suspend fun remove(url: String) = dao.delete(url)

    suspend fun clear() = dao.clear()

    /** Sobe (-1) ou desce (+1) um vídeo na fila. */
    suspend fun move(url: String, delta: Int) {
        val list = dao.all().toMutableList()
        val i = list.indexOfFirst { it.url == url }
        val j = (i + delta).coerceIn(0, list.lastIndex)
        if (i < 0 || i == j) return
        val item = list.removeAt(i)
        list.add(j, item)
        dao.upsertAll(list.mapIndexed { k, e -> e.copy(position = k) })
    }

    /** Próximo a tocar: o primeiro da fila que não é o vídeo atual. */
    suspend fun next(currentUrl: String?): QueueEntry? = dao.all().firstOrNull { it.url != currentUrl }

    fun QueueEntry.toVideoItem() = VideoItem(
        url = url, title = title, thumbnail = thumbnail, channelName = channelName, channelUrl = channelUrl,
        durationSeconds = durationSeconds, viewCount = -1, uploadedText = null, isLive = false, isShort = false,
    )
}
