package io.github.serhiikazarian.recorder

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Moments marked while recording ("that quote, at 14:32"), in milliseconds from the start of each recording, by
 * MediaStore id. MediaStore has no place for them, so they live in the app's own storage; another app sees none.
 */
object Markers {
    private const val PREFS = "markers"

    private val mutableAll = MutableStateFlow<Map<Long, List<Long>>>(emptyMap())
    private var loaded = false

    /** Every recording's markers, oldest first; read once from storage, then kept in step. */
    fun all(context: Context): StateFlow<Map<Long, List<Long>>> {
        synchronized(this) {
            if (!loaded) {
                loaded = true
                mutableAll.value = prefs(context).all.mapNotNull { (key, value) ->
                    val id = key.toLongOrNull() ?: return@mapNotNull null
                    id to decodeMarkers(value as? String ?: "")
                }.toMap()
            }
        }
        return mutableAll.asStateFlow()
    }

    fun add(context: Context, id: Long, ms: Long) = change(context, id) { (it + ms).sorted() }

    /** Keeps the markers inside a trimmed recording, moved to the new start. */
    fun trimmed(context: Context, id: Long, startMs: Long, endMs: Long) =
        change(context, id) { markersAfterTrim(it, startMs, endMs) }

    private fun change(context: Context, id: Long, how: (List<Long>) -> List<Long>) {
        synchronized(this) {
            val now = all(context).value
            val next = how(now[id].orEmpty())
            if (next == now[id].orEmpty()) return
            mutableAll.value = if (next.isEmpty()) now - id else now + (id to next)
            prefs(context).edit().apply {
                if (next.isEmpty()) remove(id.toString()) else putString(id.toString(), encodeMarkers(next))
            }.apply()
        }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** After keeping [startMs]..[endMs] of a recording: markers outside are gone, the rest count from the new start. */
internal fun markersAfterTrim(markers: List<Long>, startMs: Long, endMs: Long): List<Long> =
    markers.filter { it in startMs..endMs }.map { it - startMs }

internal fun encodeMarkers(markers: List<Long>): String = markers.joinToString(",")

/** Anything unreadable is skipped rather than losing the rest. */
internal fun decodeMarkers(text: String): List<Long> =
    text.split(',').mapNotNull { it.trim().toLongOrNull() }.filter { it >= 0 }.sorted()
