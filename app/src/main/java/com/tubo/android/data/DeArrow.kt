package com.tubo.android.data

import android.net.Uri
import android.util.LruCache
import com.tubo.android.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest

/**
 * DeArrow: títulos e miniaturas feitos pela comunidade, no lugar dos caça-cliques.
 * Também consulta por prefixo de hash (o servidor não sabe qual vídeo exato é).
 */
object DeArrow {

    data class Branding(val title: String?, val thumbnail: String?)

    private val NONE = Branding(null, null)
    private val cache = LruCache<String, Branding>(500)
    private val prefixLocks = mutableMapOf<String, Mutex>()

    private const val API = "https://sponsor.ajay.app/api/branding/"
    private const val THUMB = "https://dearrow-thumb.ajay.app/api/v1/getThumbnail"

    fun videoId(url: String): String? = Uri.parse(url).getQueryParameter("v")

    fun cached(url: String): Branding? = videoId(url)?.let { cache.get(it) }

    suspend fun branding(url: String): Branding {
        val id = videoId(url) ?: return NONE
        cache.get(id)?.let { return it }
        val prefix = sha256(id).take(4)
        val lock = synchronized(prefixLocks) { prefixLocks.getOrPut(prefix) { Mutex() } }
        return lock.withLock {
            cache.get(id) ?: runCatching { fetch(prefix) }.getOrNull()
                .let { cache.get(id) ?: NONE.also { none -> cache.put(id, none) } }
        }
    }

    /** Uma consulta traz todos os vídeos com o mesmo prefixo; guarda todos no cache. */
    private suspend fun fetch(prefix: String) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(API + prefix).header("User-Agent", "Tubo").build()
        Http.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use
            val root = JSONObject(response.body.string())
            root.keys().forEach { videoId ->
                val v = root.getJSONObject(videoId)
                cache.put(videoId, parse(videoId, v))
            }
        }
    }

    private fun parse(videoId: String, v: JSONObject): Branding {
        val titles = v.optJSONArray("titles")
        var title: String? = null
        if (titles != null) {
            for (i in 0 until titles.length()) {
                val t = titles.getJSONObject(i)
                // Ignora o título original e os com votos negativos (a menos que travado)
                if (t.optBoolean("original")) continue
                if (t.optInt("votes") < 0 && !t.optBoolean("locked")) continue
                title = t.optString("title").replace(">", "").trim().takeIf { it.isNotEmpty() }
                if (title != null) break
            }
        }
        val thumbs = v.optJSONArray("thumbnails")
        var thumb: String? = null
        if (thumbs != null) {
            for (i in 0 until thumbs.length()) {
                val t = thumbs.getJSONObject(i)
                if (t.optBoolean("original")) continue
                if (t.optInt("votes") < 0 && !t.optBoolean("locked")) continue
                if (t.has("timestamp") && !t.isNull("timestamp")) {
                    thumb = "$THUMB?videoID=$videoId&time=${t.getDouble("timestamp")}"
                    break
                }
            }
        }
        return Branding(title, thumb)
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
