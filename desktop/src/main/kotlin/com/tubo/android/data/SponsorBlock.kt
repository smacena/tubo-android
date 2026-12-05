package com.tubo.android.data

import com.tubo.android.platform.Uri
import com.tubo.android.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import java.security.MessageDigest

/**
 * SponsorBlock: trechos marcados pela comunidade (patrocínio, pedido de inscrição...).
 * A consulta usa só o começo do "hash" do ID do vídeo, então o servidor não sabe
 * exatamente qual vídeo está sendo visto.
 */
object SponsorBlock {

    data class Category(val key: String, val label: String, val defaultOn: Boolean)

    val CATEGORIES = listOf(
        Category("sponsor", "patrocínio", true),
        Category("selfpromo", "autopromoção", true),
        Category("interaction", "pedido de inscrição/curtida", true),
        Category("intro", "vinheta de abertura", false),
        Category("outro", "encerramento e créditos", false),
        Category("preview", "prévia/recapitulação", false),
        Category("music_offtopic", "música: parte sem música", false),
        Category("filler", "enrolação", false),
    )

    data class Segment(val category: String, val startMs: Long, val endMs: Long)

    private const val API = "https://sponsor.ajay.app/api/skipSegments/"

    suspend fun segments(videoUrl: String, categories: Set<String>): List<Segment> {
        if (categories.isEmpty()) return emptyList()
        val videoId = Uri.parse(videoUrl).getQueryParameter("v") ?: return emptyList()
        return withContext(Dispatchers.IO) {
            val prefix = sha256(videoId).take(4)
            val cats = categories.joinToString(",", "[", "]") { "\"$it\"" }
            val url = API + prefix + "?categories=" + Uri.encode(cats) +
                "&actionTypes=" + Uri.encode("[\"skip\"]")
            val request = Request.Builder().url(url).header("User-Agent", "Tubo").build()
            Http.client.newCall(request).execute().use { response ->
                if (response.code == 404 || !response.isSuccessful) return@withContext emptyList()
                parse(response.body.string(), videoId)
            }
        }
    }

    private fun parse(json: String, videoId: String): List<Segment> {
        val result = mutableListOf<Segment>()
        val videos = JSONArray(json)
        for (i in 0 until videos.length()) {
            val video = videos.getJSONObject(i)
            if (video.optString("videoID") != videoId) continue
            val segments = video.optJSONArray("segments") ?: continue
            for (j in 0 until segments.length()) {
                val s = segments.getJSONObject(j)
                val times = s.getJSONArray("segment")
                result += Segment(
                    category = s.optString("category"),
                    startMs = (times.getDouble(0) * 1000).toLong(),
                    endMs = (times.getDouble(1) * 1000).toLong(),
                )
            }
        }
        return result.filter { it.endMs - it.startMs > 1000 }.sortedBy { it.startMs }
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun label(key: String): String = CATEGORIES.firstOrNull { it.key == key }?.label ?: key
}
