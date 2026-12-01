package dev.kimi2api.util

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.LinkedList
import java.util.Locale

/**
 * 线程安全的轻量日志器：同时写入 logcat 与内存环形缓冲（供 UI 展示）。
 */
object Logger {
    private const val TAG = "KimiApi"
    private const val MAX = 300
    private val lock = Any()
    private val entries = LinkedList<Entry>()

    data class Entry(val time: String, val text: String)

    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun log(text: String) {
        val time = fmt.format(Date())
        Log.i(TAG, text)
        synchronized(lock) {
            entries.addLast(Entry(time, text))
            while (entries.size > MAX) entries.removeFirst()
        }
        listeners.forEach { runCatching { it(Entry(time, text)) } }
    }

    fun list(): List<Entry> = synchronized(lock) { ArrayList(entries) }

    fun clear() = synchronized(lock) { entries.clear() }

    private val listeners = mutableListOf<(Entry) -> Unit>()

    fun addListener(l: (Entry) -> Unit) { synchronized(lock) { listeners.add(l) } }
    fun removeListener(l: (Entry) -> Unit) { synchronized(lock) { listeners.remove(l) } }
}
