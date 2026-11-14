@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tubo.android.player

import com.tubo.android.net.Http
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.util.concurrent.atomic.AtomicLong

/**
 * Ajusta as requisições aos servidores de vídeo do YouTube (googlevideo.com/videoplayback)
 * do mesmo jeito que o NewPipe faz: POST com corpo "x\0", parâmetro "rn" (número da
 * requisição) e cabeçalhos compatíveis com o cliente que gerou o link.
 */
class YoutubeStreamInterceptor : Interceptor {

    private val requestNumber = AtomicLong(0)

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        if (!original.url.encodedPath.startsWith("/videoplayback")) {
            return chain.proceed(original.newBuilder().header("User-Agent", Http.USER_AGENT).build())
        }

        val urlBuilder = original.url.newBuilder()
        if (original.url.querySize > 0 && original.url.queryParameter("rn") == null) {
            urlBuilder.addQueryParameter("rn", requestNumber.getAndIncrement().toString())
        }
        val url = urlBuilder.build()
        val urlString = url.toString()

        val builder = original.newBuilder()
            .url(url)
            .post(POST_BODY.toRequestBody())
            .header("TE", "trailers")

        if (YoutubeParsingHelper.isVisionOsStreamingUrl(urlString)) {
            builder.header("User-Agent", YoutubeParsingHelper.getVisionOsUserAgent(null))
        } else {
            builder.header("User-Agent", Http.USER_AGENT)
        }
        if (YoutubeParsingHelper.isWebStreamingUrl(urlString)) {
            builder.header("Origin", YOUTUBE_URL)
                .header("Referer", YOUTUBE_URL)
                .header("Sec-Fetch-Dest", "empty")
                .header("Sec-Fetch-Mode", "cors")
                .header("Sec-Fetch-Site", "cross-site")
        }
        return chain.proceed(builder.build())
    }

    companion object {
        private const val YOUTUBE_URL = "https://www.youtube.com"
        private val POST_BODY = byteArrayOf(0x78, 0)

        /** Cliente HTTP usado pelo player. */
        val mediaClient: OkHttpClient by lazy {
            Http.client.newBuilder()
                .addInterceptor(YoutubeStreamInterceptor())
                .build()
        }
    }
}
