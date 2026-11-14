package com.tubo.android.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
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
)

/** Até onde a pessoa assistiu cada vídeo. */
@Entity(tableName = "progress")
data class WatchProgress(
    @PrimaryKey val url: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
)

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

    @Query("DELETE FROM subscriptions WHERE url = :url")
    suspend fun delete(url: String)

    @Query("UPDATE subscriptions SET lastRefreshed = :time WHERE url = :url")
    suspend fun markRefreshed(url: String, time: Long)
}

@Dao
interface FeedDao {
    @Query("SELECT * FROM feed_videos ORDER BY uploadedAt DESC LIMIT 500")
    fun observeFeed(): Flow<List<FeedVideo>>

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
}

@Database(
    entities = [Subscription::class, FeedVideo::class, WatchProgress::class],
    version = 1,
    exportSchema = true,
)
abstract class TuboDatabase : RoomDatabase() {
    abstract fun subscriptions(): SubscriptionDao
    abstract fun feed(): FeedDao
    abstract fun progress(): ProgressDao

    companion object {
        @Volatile private var instance: TuboDatabase? = null

        fun get(context: Context): TuboDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, TuboDatabase::class.java, "tubo.db")
                .build()
                .also { instance = it }
        }
    }
}
