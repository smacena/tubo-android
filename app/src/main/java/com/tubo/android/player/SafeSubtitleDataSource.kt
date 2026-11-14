@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tubo.android.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceUtil
import androidx.media3.datasource.DataSpec
import kotlin.math.min

/**
 * Baixa a legenda inteira antes de entregar ao player. Se o YouTube recusar
 * (erro HTTP, resposta vazia ou inválida), entrega uma legenda vazia: o vídeo
 * continua tocando, só sem aquela legenda.
 */
class SafeSubtitleDataSource(private val upstream: DataSource) : BaseDataSource(/* isNetwork = */ true) {

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = SafeSubtitleDataSource(upstream.createDataSource())
    }

    private var data: ByteArray = ByteArray(0)
    private var position = 0
    private var uri: Uri? = null

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val translateFrom = dataSpec.uri.fragment?.takeIf { it.startsWith(TRANSLATE) }?.removePrefix(TRANSLATE)
        val requestUri = dataSpec.uri.buildUpon().fragment(null).build()
        data = if (translateFrom == null) {
            fetch(dataSpec, requestUri)?.takeIf { isValid(it) } ?: EMPTY_VTT
        } else {
            // 1) tradução do YouTube; 2) se vier vazia, baixa a original e traduz aqui
            fetch(dataSpec, requestUri)?.takeIf { isValid(it) && hasCues(it) }
                ?: run {
                    val original = requestUri.toString().replace(Regex("&tlang=[^&]*"), "")
                    fetch(dataSpec, Uri.parse(original))?.takeIf { isValid(it) && hasCues(it) }
                        ?.let { SubtitleTranslator.translateVtt(String(it), translateFrom)?.toByteArray() }
                }
                ?: EMPTY_VTT
        }
        position = min(dataSpec.position.toInt(), data.size)
        transferStarted(dataSpec)
        return (data.size - position).toLong()
    }

    private fun fetch(dataSpec: DataSpec, uri: Uri): ByteArray? = runCatching {
        try {
            upstream.open(dataSpec.buildUpon().setUri(uri).setPosition(0).setLength(C.LENGTH_UNSET.toLong()).build())
            DataSourceUtil.readToEnd(upstream)
        } finally {
            runCatching { upstream.close() }
        }
    }.getOrNull()

    private fun hasCues(bytes: ByteArray) = String(bytes).contains("-->")

    private fun isValid(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val head = String(bytes, 0, min(bytes.size, 64)).trimStart('﻿', ' ', '\n', '\r')
        return head.startsWith("WEBVTT") || head.startsWith("<?xml") || head.startsWith("<tt")
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= data.size) return C.RESULT_END_OF_INPUT
        val n = min(length, data.size - position)
        System.arraycopy(data, position, buffer, offset, n)
        position += n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (uri != null) transferEnded()
        uri = null
    }

    companion object {
        private val EMPTY_VTT = "WEBVTT\n\n".toByteArray()

        /** Marcador no fim da URL (#tubo-translate=en) que liga a tradução. */
        const val TRANSLATE = "tubo-translate="
    }
}
