package com.tubo.android.data.db

import com.tubo.android.platform.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "subscriptions")
data class Subscription(
    @PrimaryKey val url: String,
    val name: String,
    val avatar: String?,
    val subscribedAt: Long,
    val lastRefreshed: Long = 0,
    /** Silenciado no feed até esta hora (ms); 0 = não silenciado. */
    @ColumnInfo(defaultValue = "0") val mutedUntil: Long = 0,
)

@Entity(tableName = "feed_videos", indices = [Index("channelUrl"), Index("uploadedAt")])
data class FeedVideo(
    @PrimaryKey val url: String,
    val channelUrl: String,
    val channelName: String,
    val title: String,
    val thumbnail: String?,
    val durationSeconds: Long,
    /** Data de publicação (milissegundos); pode ser aproximada ("há 2 dias"). */
    val uploadedAt: Long,
    val uploadedText: String?,
    val viewCount: Long,
    val isShort: Boolean,
    val isLive: Boolean,
    /** Estreia agendada (ainda não publicada); a data de [uploadedAt] é a da estreia. */
    @ColumnInfo(defaultValue = "0") val isUpcoming: Boolean = false,
)

/** Até onde a pessoa assistiu cada vídeo. */
@Entity(tableName = "progress")
data class WatchProgress(
    @PrimaryKey val url: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
)

/** Grupo de inscrições (ex.: Notícias, Música), cada um com seu feed. */
@Entity(tableName = "channel_groups")
data class ChannelGroup(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val position: Int = 0,
)

@Entity(tableName = "group_members", primaryKeys = ["groupId", "channelUrl"], indices = [Index("channelUrl")])
data class GroupMember(val groupId: Long, val channelUrl: String)

/** Playlist local. A de id [WATCH_LATER_ID] é o "assistir depois". */
@Entity(tableName = "local_playlists")
data class LocalPlaylist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
) {
    companion object { const val WATCH_LATER_ID = 1L }
}

@Entity(tableName = "playlist_items", primaryKeys = ["playlistId", "url"])
data class PlaylistEntry(
    val playlistId: Long,
    val url: String,
    val title: String,
    val thumbnail: String?,
    val channelName: String?,
    val durationSeconds: Long,
    val addedAt: Long,
)

@Entity(tableName = "history", indices = [Index("watchedAt")])
data class HistoryEntry(
    @PrimaryKey val url: String,
    val title: String,
    val thumbnail: String?,
    val channelName: String?,
    val durationSeconds: Long,
    val watchedAt: Long,
)

/** Nota com tempo dentro de um vídeo ("12:40 — explicação importante"). */
@Entity(tableName = "notes", indices = [Index("videoUrl")])
data class Note(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val videoUrl: String,
    val videoTitle: String,
    val positionMs: Long,
    val text: String,
    val createdAt: Long,
)

/** Vídeo ou áudio baixado para assistir sem internet. */
@Entity(tableName = "downloads")
data class Download(
    @PrimaryKey val url: String,
    val title: String,
    val thumbnail: String?,
    val channelName: String?,
    val durationSeconds: Long,
    /** "video" ou "audio". */
    val kind: String,
    val height: Int,
    val filePath: String?,
    val totalBytes: Long,
    val downloadedBytes: Long,
    /** queued, running, done, failed. */
    val status: String,
    val error: String?,
    val createdAt: Long,
) {
    val isDone get() = status == "done"
}

/** Vídeo na fila "a seguir" (sai sozinho quando é assistido até o fim). */
@Entity(tableName = "queue")
data class QueueEntry(
    @PrimaryKey val url: String,
    val title: String,
    val thumbnail: String?,
    val channelName: String?,
    val channelUrl: String?,
    val durationSeconds: Long,
    val position: Int,
    val addedAt: Long,
)

/** Playlist com a contagem de vídeos e a capa (miniatura do mais recente). */
data class PlaylistSummary(val id: Long, val name: String, val count: Int, val thumbnail: String?)

@Dao
interface SubscriptionDao {
    @Query("SELECT * FROM subscriptions ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<Subscription>>

    @Query("SELECT * FROM subscriptions")
    suspend fun all(): List<Subscription>

    @Query("SELECT EXISTS(SELECT 1 FROM subscriptions WHERE url = :url)")
    fun observeIsSubscribed(url: String): Flow<Boolean>

    @Upsert
    suspend fun upsert(subscription: Subscription)

    @Upsert
    suspend fun upsertAll(subscriptions: List<Subscription>)

    @Query("DELETE FROM subscriptions WHERE url = :url")
    suspend fun delete(url: String)

    @Query("UPDATE subscriptions SET lastRefreshed = :time WHERE url = :url")
    suspend fun markRefreshed(url: String, time: Long)

    @Query("UPDATE subscriptions SET lastRefreshed = :time WHERE url IN (:urls)")
    suspend fun markRefreshedAll(urls: List<String>, time: Long)

    @Query("UPDATE subscriptions SET mutedUntil = :until WHERE url = :url")
    suspend fun setMutedUntil(url: String, until: Long)

    @Query("UPDATE subscriptions SET avatar = :avatar WHERE url = :url")
    suspend fun setAvatar(url: String, avatar: String)
}

@Dao
interface GroupDao {
    @Query("SELECT * FROM channel_groups ORDER BY position, name COLLATE NOCASE")
    fun observeGroups(): Flow<List<ChannelGroup>>

    @Query("SELECT * FROM channel_groups")
    suspend fun allGroups(): List<ChannelGroup>

    @Query("SELECT * FROM group_members")
    fun observeMembers(): Flow<List<GroupMember>>

    @Query("SELECT * FROM group_members")
    suspend fun allMembers(): List<GroupMember>

    @Insert
    suspend fun insertGroup(group: ChannelGroup): Long

    @Query("UPDATE channel_groups SET name = :name WHERE id = :id")
    suspend fun renameGroup(id: Long, name: String)

    @Upsert
    suspend fun upsertGroups(groups: List<ChannelGroup>)

    @Upsert
    suspend fun addMembers(members: List<GroupMember>)

    @Query("DELETE FROM channel_groups WHERE id = :id")
    suspend fun deleteGroup(id: Long)

    @Query("DELETE FROM group_members WHERE groupId = :id")
    suspend fun deleteMembersOf(id: Long)

    @Upsert
    suspend fun addMember(member: GroupMember)

    @Query("DELETE FROM group_members WHERE groupId = :groupId AND channelUrl = :channelUrl")
    suspend fun removeMember(groupId: Long, channelUrl: String)

    @Query("DELETE FROM group_members WHERE channelUrl = :channelUrl")
    suspend fun removeChannel(channelUrl: String)
}

@Dao
interface PlaylistDao {
    @Query(
        """SELECT p.id, p.name, COUNT(i.url) AS count,
           (SELECT thumbnail FROM playlist_items WHERE playlistId = p.id ORDER BY addedAt DESC LIMIT 1) AS thumbnail
           FROM local_playlists p LEFT JOIN playlist_items i ON i.playlistId = p.id
           GROUP BY p.id ORDER BY p.id = 1 DESC, p.createdAt DESC""",
    )
    fun observeSummaries(): Flow<List<PlaylistSummary>>

    @Query("SELECT * FROM local_playlists")
    suspend fun allPlaylists(): List<LocalPlaylist>

    @Query("SELECT * FROM local_playlists WHERE id = :id")
    fun observePlaylist(id: Long): Flow<LocalPlaylist?>

    @Query("SELECT * FROM playlist_items WHERE playlistId = :id ORDER BY addedAt DESC")
    fun observeItems(id: Long): Flow<List<PlaylistEntry>>

    @Query("SELECT * FROM playlist_items")
    suspend fun allItems(): List<PlaylistEntry>

    @Query("SELECT playlistId FROM playlist_items WHERE url = :url")
    fun observePlaylistsContaining(url: String): Flow<List<Long>>

    @Insert
    suspend fun insertPlaylist(playlist: LocalPlaylist): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfMissing(playlist: LocalPlaylist)

    @Query("UPDATE local_playlists SET name = :name WHERE id = :id")
    suspend fun renamePlaylist(id: Long, name: String)

    @Upsert
    suspend fun upsertPlaylists(playlists: List<LocalPlaylist>)

    @Query("DELETE FROM local_playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query("DELETE FROM playlist_items WHERE playlistId = :id")
    suspend fun clearPlaylist(id: Long)

    @Upsert
    suspend fun addItem(item: PlaylistEntry)

    @Upsert
    suspend fun addItems(items: List<PlaylistEntry>)

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId AND url = :url")
    suspend fun removeItem(playlistId: Long, url: String)
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes WHERE videoUrl = :url ORDER BY positionMs")
    fun observeForVideo(url: String): Flow<List<Note>>

    @Query("SELECT * FROM notes ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<Note>>

    @Query("SELECT * FROM notes")
    suspend fun all(): List<Note>

    @Insert
    suspend fun insert(note: Note): Long

    @Insert
    suspend fun insertAll(notes: List<Note>)

    @Query("UPDATE notes SET text = :text WHERE id = :id")
    suspend fun updateText(id: Long, text: String)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<Download>>

    @Query("SELECT * FROM downloads WHERE url = :url")
    fun observe(url: String): Flow<Download?>

    @Query("SELECT * FROM downloads WHERE url = :url")
    suspend fun get(url: String): Download?

    @Query("SELECT * FROM downloads")
    suspend fun all(): List<Download>

    @Upsert
    suspend fun upsert(download: Download)

    @Query("UPDATE downloads SET downloadedBytes = :done, totalBytes = :total, status = 'running' WHERE url = :url")
    suspend fun progress(url: String, done: Long, total: Long)

    @Query("UPDATE downloads SET status = 'done', filePath = :path, totalBytes = :size, downloadedBytes = :size, error = NULL WHERE url = :url")
    suspend fun done(url: String, path: String, size: Long)

    @Query("UPDATE downloads SET status = 'failed', error = :error WHERE url = :url")
    suspend fun failed(url: String, error: String)

    @Query("DELETE FROM downloads WHERE url = :url")
    suspend fun delete(url: String)
}

@Dao
interface QueueDao {
    @Query("SELECT * FROM queue ORDER BY position, addedAt")
    fun observe(): Flow<List<QueueEntry>>

    @Query("SELECT * FROM queue ORDER BY position, addedAt")
    suspend fun all(): List<QueueEntry>

    @Upsert
    suspend fun upsert(entry: QueueEntry)

    @Upsert
    suspend fun upsertAll(entries: List<QueueEntry>)

    @Query("DELETE FROM queue WHERE url = :url")
    suspend fun delete(url: String)

    @Query("DELETE FROM queue")
    suspend fun clear()
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY watchedAt DESC LIMIT 1000")
    fun observe(): Flow<List<HistoryEntry>>

    @Query("SELECT * FROM history")
    suspend fun all(): List<HistoryEntry>

    @Upsert
    suspend fun upsert(entry: HistoryEntry)

    @Upsert
    suspend fun upsertAll(entries: List<HistoryEntry>)

    @Query("DELETE FROM history WHERE url = :url")
    suspend fun delete(url: String)

    @Query("DELETE FROM history")
    suspend fun clear()
}

@Dao
interface FeedDao {
    @Query("SELECT * FROM feed_videos ORDER BY uploadedAt DESC LIMIT 500")
    fun observeFeed(): Flow<List<FeedVideo>>

    @Query("SELECT * FROM feed_videos WHERE url = :url")
    suspend fun get(url: String): FeedVideo?

    @Query("SELECT * FROM feed_videos WHERE url IN (:urls)")
    suspend fun getAll(urls: List<String>): List<FeedVideo>

    @Upsert
    suspend fun upsert(videos: List<FeedVideo>)

    @Query("DELETE FROM feed_videos WHERE channelUrl = :channelUrl")
    suspend fun deleteChannel(channelUrl: String)

    @Query("DELETE FROM feed_videos WHERE uploadedAt < :before")
    suspend fun deleteOlderThan(before: Long)
}

@Dao
interface ProgressDao {
    @Query("SELECT * FROM progress")
    fun observeAll(): Flow<List<WatchProgress>>

    @Query("SELECT * FROM progress WHERE url = :url")
    suspend fun get(url: String): WatchProgress?

    @Upsert
    suspend fun upsert(progress: WatchProgress)

    @Query("SELECT * FROM progress")
    suspend fun all(): List<WatchProgress>

    @Upsert
    suspend fun upsertAll(list: List<WatchProgress>)
}

@Database(
    entities = [
        Subscription::class, FeedVideo::class, WatchProgress::class,
        ChannelGroup::class, GroupMember::class, LocalPlaylist::class, PlaylistEntry::class, HistoryEntry::class,
        Note::class, Download::class, QueueEntry::class,
    ],
    // Banco novo do Linux (já nasce com o formato mais recente do Android).
    // Quando o formato mudar, aumentar a versão e acrescentar a migração.
    version = 1,
    exportSchema = false,
)
abstract class TuboDatabase : RoomDatabase() {
    abstract fun subscriptions(): SubscriptionDao
    abstract fun feed(): FeedDao
    abstract fun progress(): ProgressDao
    abstract fun groups(): GroupDao
    abstract fun playlists(): PlaylistDao
    abstract fun history(): HistoryDao
    abstract fun notes(): NoteDao
    abstract fun downloads(): DownloadDao
    abstract fun queue(): QueueDao

    companion object {
        @Volatile private var instance: TuboDatabase? = null

        fun get(context: Context): TuboDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder<TuboDatabase>(
                name = java.io.File(context.filesDir, "tubo.db").absolutePath,
                factory = { TuboDatabase_Impl() },
            )
                .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver())
                .setQueryCoroutineContext(kotlinx.coroutines.Dispatchers.IO)
                .build()
                .also { instance = it }
        }
    }
}
