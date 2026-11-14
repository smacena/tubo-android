@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tubo.android.player

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.DefaultDashChunkSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * Monta a mídia de cada item a partir do que o [PlaybackRegistry] já preparou:
 * junta vídeo + áudio (+ legendas) num único MediaSource.
 */
class TuboMediaSourceFactory(context: Context) : MediaSource.Factory {

    // OkHttp para a internet; DefaultDataSource também abre arquivos baixados (file://)
    private val dataSourceFactory: DataSource.Factory =
        DefaultDataSource.Factory(context, OkHttpDataSource.Factory(YoutubeStreamInterceptor.mediaClient))

    private var dashFactory = DashMediaSource.Factory(
        DefaultDashChunkSource.Factory(dataSourceFactory),
        dataSourceFactory,
    )
    private var hlsFactory = HlsMediaSource.Factory(dataSourceFactory)
    private var progressiveFactory = ProgressiveMediaSource.Factory(dataSourceFactory)
    private val subtitleFactory = SingleSampleMediaSource.Factory(dataSourceFactory)

    override fun getSupportedTypes(): IntArray =
        intArrayOf(C.CONTENT_TYPE_DASH, C.CONTENT_TYPE_HLS, C.CONTENT_TYPE_OTHER)

    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory {
        dashFactory = dashFactory.setDrmSessionManagerProvider(provider)
        hlsFactory = hlsFactory.setDrmSessionManagerProvider(provider)
        progressiveFactory = progressiveFactory.setDrmSessionManagerProvider(provider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory {
        dashFactory = dashFactory.setLoadErrorHandlingPolicy(policy)
        hlsFactory = hlsFactory.setLoadErrorHandlingPolicy(policy)
        progressiveFactory = progressiveFactory.setLoadErrorHandlingPolicy(policy)
        subtitleFactory.setLoadErrorHandlingPolicy(policy)
        return this
    }

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val resolved = PlaybackRegistry.resolved(mediaItem.mediaId)
            ?: throw IllegalStateException("Mídia não preparada: ${mediaItem.mediaId}")

        val sources = resolved.pieces.map { piece -> build(piece, mediaItem) }.toMutableList()
        val durationUs = if (resolved.durationSeconds > 0) resolved.durationSeconds * 1_000_000 else C.TIME_UNSET
        resolved.subtitles.forEach { sub ->
            val config = MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.uri))
                .setMimeType(sub.mimeType)
                .setLanguage(sub.language)
                .setLabel(sub.label)
                .setId(sub.uri)
                .build()
            sources += subtitleFactory.createMediaSource(config, durationUs)
        }
        return if (sources.size == 1) sources.first() else MergingMediaSource(true, *sources.toTypedArray())
    }

    private fun build(piece: MediaPiece, original: MediaItem): MediaSource {
        // Cada peça leva o MediaItem original (com título, capa etc.), só com a URI trocada
        val item = original.buildUpon().setUri(piece.uri).build()
        return when (piece) {
            is MediaPiece.Dash -> dashFactory.createMediaSource(piece.manifest, item)
            is MediaPiece.DashUrl -> dashFactory.createMediaSource(item)
            is MediaPiece.Hls -> hlsFactory.createMediaSource(item)
            is MediaPiece.Progressive -> progressiveFactory.createMediaSource(item)
            is MediaPiece.Subtitle -> error("legendas são tratadas à parte")
        }
    }
}
