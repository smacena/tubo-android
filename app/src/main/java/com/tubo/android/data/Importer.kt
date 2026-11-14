package com.tubo.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Importa inscrições do YouTube sem precisar de computador. */
object Importer {

    data class Result(val added: Int, val found: Int, val failed: Int)

    private val channelIdRegex = Regex("""UC[\w-]{22}""")
    private val urlRegex = Regex("""https?://\S+""")

    /**
     * Arquivo `subscriptions.csv` do Google Takeout:
     * `Channel Id,Channel Url,Channel Title` (o cabeçalho pode estar traduzido).
     */
    suspend fun fromTakeoutCsv(text: String): Result {
        val channels = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val cols = parseCsvLine(line)
                val id = cols.firstOrNull()?.let { channelIdRegex.find(it)?.value } ?: return@mapNotNull null
                val name = cols.getOrNull(2)?.takeIf { it.isNotBlank() } ?: id
                "https://www.youtube.com/channel/$id" to name
            }
            .toList()
        val added = Library.addSubscriptions(channels)
        return Result(added, channels.size, 0)
    }

    /**
     * Lista colada: um canal por linha (link de canal, @nome ou ID "UC...").
     * Links que não são do tipo /channel/UC... são consultados para achar o canal.
     */
    suspend fun fromPastedList(text: String): Result = coroutineScope {
        val entries = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val semaphore = Semaphore(3)
        val resolved = entries.map { line ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val id = channelIdRegex.find(line)?.value
                    val url = when {
                        id != null -> "https://www.youtube.com/channel/$id"
                        line.startsWith("@") -> "https://www.youtube.com/$line"
                        else -> urlRegex.find(line)?.value
                    } ?: return@withPermit null
                    runCatching { YouTubeRepository.resolveChannel(url) }.getOrNull()
                }
            }
        }.awaitAll()
        val ok = resolved.filterNotNull()
        Result(Library.addSubscriptions(ok), entries.size, resolved.count { it == null })
    }

    /** Lê uma linha CSV respeitando aspas ("Canal, com vírgula"). */
    private fun parseCsvLine(line: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out += cur.toString(); cur.clear() }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString()
        return out
    }
}
