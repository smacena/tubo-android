package com.tubo.android.net

import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

/** Faz as requisições HTTP que o NewPipeExtractor pede, usando OkHttp. */
class NewPipeDownloader(private val client: OkHttpClient) : Downloader() {

    companion object {
        /** Filtro da busca de vídeos usado no lugar do padrão (ex.: data); só na thread da busca. */
        val searchParamOverride = ThreadLocal<String?>()
        private const val VIDEOS_PARAM = "EgIQAfABAQ%3D%3D"
    }

    override fun execute(request: Request): Response {
        var data = request.dataToSend()
        val override = searchParamOverride.get()
        if (override != null && data != null && request.url().contains("/youtubei/v1/search")) {
            val text = String(data, Charsets.UTF_8)
            if (text.contains(VIDEOS_PARAM)) data = text.replace(VIDEOS_PARAM, override).toByteArray(Charsets.UTF_8)
        }
        val body = data?.toRequestBody()
        val builder = okhttp3.Request.Builder()
            .method(request.httpMethod(), body)
            .url(request.url())
            .header("User-Agent", Http.USER_AGENT)

        request.headers().forEach { (name, values) ->
            builder.removeHeader(name)
            values.forEach { builder.addHeader(name, it) }
        }

        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 429) {
                throw ReCaptchaException("O YouTube pediu verificação (reCAPTCHA)", request.url())
            }
            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                response.body.string(),
                response.request.url.toString(),
            )
        }
    }
}
