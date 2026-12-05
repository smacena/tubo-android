package com.tubo.android.data

import com.tubo.android.platform.LruCache
import com.tubo.android.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject

/**
 * Título original de um vídeo. A biblioteca do YouTube pede as listas em inglês, e o
 * YouTube traduz os títulos; o "oEmbed" (endereço público e leve) devolve o original.
 */
object OriginalTitles {
    private val cache = LruCache<String, String>(1000)
    /** Vídeos sem resposta (estreias, privados): não pergunta de novo nesta sessão. */
    private val missing = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private val limit = Semaphore(4)

    fun cached(url: String): String? = cache.get(url)

    suspend fun get(url: String): String? {
        cache.get(url)?.let { return it }
        if (url in missing) return null
        return limit.withPermit {
            cache.get(url) ?: withContext(Dispatchers.IO) {
                runCatching {
                    val endpoint = "https://www.youtube.com/oembed".toHttpUrl().newBuilder()
                        .addQueryParameter("format", "json")
                        .addQueryParameter("url", url)
                        .build()
                    val req = Request.Builder().url(endpoint).header("User-Agent", Http.USER_AGENT).build()
                    Http.client.newCall(req).execute().use { r ->
                        if (!r.isSuccessful) null else JSONObject(r.body.string()).optString("title").takeIf { it.isNotBlank() }
                    }
                }.getOrNull().also { t -> if (t != null) cache.put(url, t) else missing += url }
            }
        }
    }
}
