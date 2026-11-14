package com.tubo.android.data

import com.tubo.android.data.db.ChannelGroup
import com.tubo.android.data.db.GroupMember
import com.tubo.android.data.db.HistoryEntry
import com.tubo.android.data.db.LocalPlaylist
import com.tubo.android.data.db.Note
import com.tubo.android.data.db.PlaylistEntry
import com.tubo.android.data.db.Subscription
import com.tubo.android.data.db.WatchProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Backup de tudo num arquivo JSON: inscrições, grupos, playlists, histórico,
 * progresso e ajustes. A restauração junta com o que já existe (não apaga nada).
 */
object Backup {
    private const val FORMAT = "tubo-backup"
    private const val VERSION = 1

    data class Summary(val subscriptions: Int, val playlists: Int, val history: Int)

    suspend fun export(): String = withContext(Dispatchers.IO) {
        val db = Library.database
        JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put("subscriptions", JSONArray(db.subscriptions().all().map {
                JSONObject().put("url", it.url).put("name", it.name).put("avatar", it.avatar).put("subscribedAt", it.subscribedAt)
            }))
            .put("groups", JSONArray(db.groups().allGroups().map {
                JSONObject().put("id", it.id).put("name", it.name).put("position", it.position)
            }))
            .put("groupMembers", JSONArray(db.groups().allMembers().map {
                JSONObject().put("groupId", it.groupId).put("channelUrl", it.channelUrl)
            }))
            .put("playlists", JSONArray(db.playlists().allPlaylists().map {
                JSONObject().put("id", it.id).put("name", it.name).put("createdAt", it.createdAt)
            }))
            .put("playlistItems", JSONArray(db.playlists().allItems().map {
                JSONObject().put("playlistId", it.playlistId).put("url", it.url).put("title", it.title)
                    .put("thumbnail", it.thumbnail).put("channelName", it.channelName)
                    .put("durationSeconds", it.durationSeconds).put("addedAt", it.addedAt)
            }))
            .put("history", JSONArray(db.history().all().map {
                JSONObject().put("url", it.url).put("title", it.title).put("thumbnail", it.thumbnail)
                    .put("channelName", it.channelName).put("durationSeconds", it.durationSeconds).put("watchedAt", it.watchedAt)
            }))
            .put("progress", JSONArray(db.progress().all().map {
                JSONObject().put("url", it.url).put("positionMs", it.positionMs).put("durationMs", it.durationMs).put("updatedAt", it.updatedAt)
            }))
            .put("notes", JSONArray(db.notes().all().map {
                JSONObject().put("videoUrl", it.videoUrl).put("videoTitle", it.videoTitle)
                    .put("positionMs", it.positionMs).put("text", it.text).put("createdAt", it.createdAt)
            }))
            .put("settings", JSONObject()
                .put("qualityWifi", Settings.qualityWifi.value)
                .put("qualityMobile", Settings.qualityMobile.value)
                .put("autoPip", Settings.autoPip.value)
                .put("darkTheme", Settings.darkTheme.value)
                .put("accent", Settings.accent.value)
                .put("hideShorts", Settings.hideShorts.value)
                .put("pauseHistory", Settings.pauseHistory.value)
                .put("sponsorCategories", JSONArray(Settings.sponsorCategories.value.toList())))
            .toString(1)
    }

    suspend fun restore(json: String): Summary = withContext(Dispatchers.IO) {
        val root = JSONObject(json)
        require(root.optString("format") == FORMAT) { "Este arquivo não é um backup do Tubo." }
        val db = Library.database

        val subs = root.optJSONArray("subscriptions").objects().map {
            Subscription(it.getString("url"), it.getString("name"), it.optStringOrNull("avatar"), it.optLong("subscribedAt"))
        }
        db.subscriptions().upsertAll(subs)

        // Grupos e playlists ganham ids novos para não colidir com os existentes
        val groupIds = mutableMapOf<Long, Long>()
        val existingGroups = db.groups().allGroups().associateBy { it.name }
        root.optJSONArray("groups").objects().forEach {
            val name = it.getString("name")
            groupIds[it.getLong("id")] = existingGroups[name]?.id
                ?: db.groups().insertGroup(ChannelGroup(name = name, position = it.optInt("position")))
        }
        db.groups().addMembers(root.optJSONArray("groupMembers").objects().mapNotNull {
            val id = groupIds[it.getLong("groupId")] ?: return@mapNotNull null
            GroupMember(id, it.getString("channelUrl"))
        })

        val playlistIds = mutableMapOf(LocalPlaylist.WATCH_LATER_ID to LocalPlaylist.WATCH_LATER_ID)
        val existingPlaylists = db.playlists().allPlaylists().associateBy { it.name }
        root.optJSONArray("playlists").objects().forEach {
            val oldId = it.getLong("id")
            if (oldId == LocalPlaylist.WATCH_LATER_ID) return@forEach
            val name = it.getString("name")
            playlistIds[oldId] = existingPlaylists[name]?.id
                ?: db.playlists().insertPlaylist(LocalPlaylist(name = name, createdAt = it.optLong("createdAt")))
        }
        val items = root.optJSONArray("playlistItems").objects().mapNotNull {
            val id = playlistIds[it.getLong("playlistId")] ?: return@mapNotNull null
            PlaylistEntry(
                id, it.getString("url"), it.getString("title"), it.optStringOrNull("thumbnail"),
                it.optStringOrNull("channelName"), it.optLong("durationSeconds"), it.optLong("addedAt"),
            )
        }
        db.playlists().addItems(items)

        val history = root.optJSONArray("history").objects().map {
            HistoryEntry(
                it.getString("url"), it.getString("title"), it.optStringOrNull("thumbnail"),
                it.optStringOrNull("channelName"), it.optLong("durationSeconds"), it.optLong("watchedAt"),
            )
        }
        db.history().upsertAll(history)

        db.progress().upsertAll(root.optJSONArray("progress").objects().map {
            WatchProgress(it.getString("url"), it.optLong("positionMs"), it.optLong("durationMs"), it.optLong("updatedAt"))
        })

        // Notas: evita duplicar as que já existem (mesmo vídeo, tempo e texto)
        val existingNotes = db.notes().all().map { Triple(it.videoUrl, it.positionMs, it.text) }.toSet()
        db.notes().insertAll(root.optJSONArray("notes").objects().map {
            Note(
                videoUrl = it.getString("videoUrl"), videoTitle = it.optString("videoTitle"),
                positionMs = it.optLong("positionMs"), text = it.optString("text"), createdAt = it.optLong("createdAt"),
            )
        }.filter { Triple(it.videoUrl, it.positionMs, it.text) !in existingNotes })

        root.optJSONObject("settings")?.let { s ->
            if (s.has("qualityWifi")) Settings.setQualityWifi(s.getInt("qualityWifi"))
            if (s.has("qualityMobile")) Settings.setQualityMobile(s.getInt("qualityMobile"))
            if (s.has("autoPip")) Settings.setAutoPip(s.getBoolean("autoPip"))
            if (s.has("darkTheme")) Settings.setDarkTheme(s.getBoolean("darkTheme"))
            if (s.has("accent")) Settings.setAccent(s.getLong("accent"))
            if (s.has("hideShorts")) Settings.setHideShorts(s.getBoolean("hideShorts"))
            if (s.has("pauseHistory")) Settings.setPauseHistory(s.getBoolean("pauseHistory"))
            s.optJSONArray("sponsorCategories")?.let { arr ->
                val wanted = (0 until arr.length()).map { arr.getString(it) }.toSet()
                SponsorBlock.CATEGORIES.forEach { c -> Settings.setSponsorCategory(c.key, c.key in wanted) }
            }
        }

        Library.refreshFeedIfStale()
        Summary(subs.size, playlistIds.size - 1, history.size)
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key) || !has(key)) null else optString(key)
}
