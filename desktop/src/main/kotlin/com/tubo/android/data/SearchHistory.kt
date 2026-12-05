package com.tubo.android.data

import com.tubo.android.platform.Context
import com.tubo.android.platform.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Buscas feitas, só no celular (as mais recentes primeiro). */
object SearchHistory {
    private const val KEY = "search_history"
    private const val MAX = 30
    private lateinit var prefs: SharedPreferences

    private val _items = MutableStateFlow<List<String>>(emptyList())
    val items: StateFlow<List<String>> = _items.asStateFlow()

    fun init(context: Context) {
        prefs = context.getSharedPreferences("tubo", Context.MODE_PRIVATE)
        _items.value = prefs.getString(KEY, "").orEmpty().split('\n').filter { it.isNotBlank() }
    }

    /** Guarda uma busca (não guarda com o histórico pausado nos ajustes). */
    fun add(query: String) {
        val q = query.trim()
        if (q.isEmpty() || Settings.pauseHistory.value) return
        save(listOf(q) + _items.value.filterNot { it.equals(q, ignoreCase = true) })
    }

    fun remove(query: String) = save(_items.value - query)

    fun clear() = save(emptyList())

    /** Buscas que começam com (ou contêm) o texto digitado. */
    fun matching(text: String, limit: Int = 3): List<String> {
        val t = text.trim()
        if (t.isEmpty()) return emptyList()
        return _items.value.filter { it.contains(t, ignoreCase = true) && !it.equals(t, ignoreCase = true) }
            .sortedBy { if (it.startsWith(t, ignoreCase = true)) 0 else 1 }
            .take(limit)
    }

    private fun save(list: List<String>) {
        val trimmed = list.take(MAX)
        _items.value = trimmed
        prefs.edit().putString(KEY, trimmed.joinToString("\n")).apply()
    }
}
