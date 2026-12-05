package com.tubo.android.platform

import androidx.compose.runtime.compositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap

/** Pastas do app no Linux (padrão XDG): ajustes, dados (banco, downloads) e cache. */
object AppDirs {
    private fun env(name: String, fallback: String): File =
        File(System.getenv(name)?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + "/" + fallback))

    val config: File by lazy { File(env("XDG_CONFIG_HOME", ".config"), "tubo").also { it.mkdirs() } }
    val data: File by lazy { File(env("XDG_DATA_HOME", ".local/share"), "tubo").also { it.mkdirs() } }
    val cache: File by lazy { File(env("XDG_CACHE_HOME", ".cache"), "tubo").also { it.mkdirs() } }
    val videos: File by lazy {
        val home = System.getProperty("user.home")
        File(home, "Vídeos").takeIf { it.isDirectory } ?: File(home, "Videos").takeIf { it.isDirectory } ?: File(home)
    }
}

/**
 * Ajustes simples guardados em arquivo (no lugar do SharedPreferences do Android),
 * com a mesma forma de uso: get…/edit().put…().apply().
 */
class SharedPreferences internal constructor(private val file: File) {
    private val values = ConcurrentHashMap<String, String>()
    private val lock = Any()

    init {
        runCatching {
            if (file.exists()) {
                val p = Properties()
                file.inputStream().use { p.load(it.reader(Charsets.UTF_8)) }
                p.forEach { (k, v) -> values[k.toString()] = v.toString() }
            }
        }
    }

    val all: Map<String, Any?> get() = values.toMap()

    fun contains(key: String) = values.containsKey(key)
    fun getString(key: String, def: String?): String? = values[key] ?: def
    fun getInt(key: String, def: Int): Int = values[key]?.toIntOrNull() ?: def
    fun getLong(key: String, def: Long): Long = values[key]?.toLongOrNull() ?: def
    fun getFloat(key: String, def: Float): Float = values[key]?.toFloatOrNull() ?: def
    fun getBoolean(key: String, def: Boolean): Boolean = values[key]?.toBooleanStrictOrNull() ?: def
    fun getStringSet(key: String, def: Set<String>?): Set<String>? =
        values[key]?.let { if (it.isEmpty()) emptySet() else it.split(SEP).toSet() } ?: def

    fun edit(): Editor = Editor()

    inner class Editor {
        private val puts = LinkedHashMap<String, String?>()
        fun putString(k: String, v: String?) = apply { puts[k] = v }
        fun putInt(k: String, v: Int) = apply { puts[k] = v.toString() }
        fun putLong(k: String, v: Long) = apply { puts[k] = v.toString() }
        fun putFloat(k: String, v: Float) = apply { puts[k] = v.toString() }
        fun putBoolean(k: String, v: Boolean) = apply { puts[k] = v.toString() }
        fun putStringSet(k: String, v: Set<String>?) = apply { puts[k] = v?.joinToString(SEP) }
        fun remove(k: String) = apply { puts[k] = null }
        fun clear() = apply { values.keys.forEach { puts[it] = null } }
        fun apply() {
            synchronized(lock) {
                puts.forEach { (k, v) -> if (v == null) values.remove(k) else values[k] = v }
                save()
            }
        }
        fun commit(): Boolean { apply(); return true }
    }

    private fun save() {
        runCatching {
            val p = Properties()
            values.forEach { (k, v) -> p[k] = v }
            val tmp = File(file.path + ".tmp")
            tmp.outputStream().use { p.store(it.writer(Charsets.UTF_8), null) }
            tmp.renameTo(file)
        }
    }

    private companion object { const val SEP = "\u001F" }
}

/** Ponto de entrada para pastas e ajustes (o app não tem "contexto" como o Android). */
open class Context {
    open val applicationContext: Context get() = this
    val packageName: String = "com.tubo.android"
    val cacheDir: File get() = AppDirs.cache
    val filesDir: File get() = AppDirs.data

    private val prefsCache = ConcurrentHashMap<String, SharedPreferences>()
    fun getSharedPreferences(name: String, mode: Int = 0): SharedPreferences =
        prefsCache.getOrPut(name) { SharedPreferences(File(AppDirs.config, "$name.properties")) }

    companion object { const val MODE_PRIVATE = 0 }
}

/** O único "contexto" do app. */
object AppContext : Context()

val LocalContext = compositionLocalOf<Context> { AppContext }

/** Registro de erros e avisos (vai para o terminal e para ~/.cache/tubo/tubo.log). */
object Log {
    private val file by lazy { File(AppDirs.cache, "tubo.log") }
    private fun write(level: String, tag: String, msg: String, t: Throwable?) {
        val line = "$level/$tag: $msg" + (t?.let { " · ${it.javaClass.simpleName}: ${it.message}" } ?: "")
        System.err.println(line)
        runCatching { if (file.length() < 1_000_000) file.appendText(line + "\n") }
    }
    fun d(tag: String, msg: String) = write("D", tag, msg, null)
    fun i(tag: String, msg: String) = write("I", tag, msg, null)
    fun w(tag: String, msg: String, t: Throwable? = null) = write("W", tag, msg, t)
    fun e(tag: String, msg: String, t: Throwable? = null) = write("E", tag, msg, t)
}

/** Avisos curtos na tela (a interface mostra o último por alguns segundos). */
object Toast {
    const val LENGTH_SHORT = 0
    const val LENGTH_LONG = 1

    class Message(val id: Long, val text: String, val long: Boolean)

    private val _current = MutableStateFlow<Message?>(null)
    val current: StateFlow<Message?> = _current.asStateFlow()
    private var counter = 0L

    class Handle(private val text: String, private val long: Boolean) {
        fun show() { _current.value = Message(++counter, text, long) }
    }

    fun makeText(context: Context?, text: CharSequence, length: Int = LENGTH_SHORT) = Handle(text.toString(), length == LENGTH_LONG)
    fun clear(id: Long) { if (_current.value?.id == id) _current.value = null }
}

/** Cache pequeno que descarta os mais antigos (no lugar do LruCache do Android). */
class LruCache<K : Any, V : Any>(private val maxSize: Int) {
    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > maxSize
    }
    @Synchronized operator fun get(key: K): V? = map[key]
    @Synchronized fun put(key: K, value: V): V? = map.put(key, value)
    @Synchronized fun remove(key: K): V? = map.remove(key)
    @Synchronized fun evictAll() = map.clear()
}

/** Endereço da web (só o que o app usa). */
class Uri private constructor(private val value: String) {
    fun getQueryParameter(name: String): String? =
        value.substringAfter('?', "").substringBefore('#').split('&')
            .map { it.substringBefore('=') to it.substringAfter('=', "") }
            .firstOrNull { it.first == name }
            ?.second?.let { java.net.URLDecoder.decode(it, Charsets.UTF_8) }
    val scheme: String? get() = value.substringBefore(':', "").ifEmpty { null }
    override fun toString() = value
    companion object {
        fun parse(s: String) = Uri(s)
        fun encode(s: String): String = java.net.URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")
    }
}

/** Texto e HTML (no lugar de android.text.Html e TextUtils). */
object HtmlText {
    fun escape(text: String): String = buildString(text.length + 16) {
        for (c in text) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(c)
        }
    }

    private val entity = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")
    private val named = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "ndash" to "–", "mdash" to "—", "hellip" to "…", "laquo" to "«", "raquo" to "»",
    )

    fun unescape(text: String): String = entity.replace(text) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") -> e.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
            e.startsWith("#") -> e.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
            else -> named[e] ?: m.value
        }
    }
}
