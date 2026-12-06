package com.midex.app.diagnostics

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

enum class MidexLogLevel(val code: String, val label: String, val severity: Int) {
    INFO("I", "信息", 1),
    WARN("W", "警告", 2),
    ERROR("E", "错误", 3),
}

data class MidexLogEntry(
    val seq: Long,
    val timestamp: String,
    val level: MidexLogLevel,
    val tag: String,
    val message: String,
) {
    fun formatLine(): String = "$timestamp [${level.code}/$tag] $message"
}

/**
 * Thread-safe bounded in-memory ring buffer for Midex app-side structured diagnostics.
 */
class MidexLogRing(private val capacity: Int = 500) {
    private val lock = Any()
    private val deque = ArrayDeque<MidexLogEntry>(capacity.coerceAtLeast(16))
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private var nextSeq = 1L

    fun append(level: MidexLogLevel, tag: String, message: String): List<MidexLogEntry> {
        val cleanTag = tag.trim().ifEmpty { "Midex" }.take(28)
        val cleanMsg = message.replace('\r', ' ').trim().take(1200)
        if (cleanMsg.isEmpty()) return snapshot()
        synchronized(lock) {
            val entry = MidexLogEntry(
                seq = nextSeq++,
                timestamp = timeFmt.format(Date()),
                level = level,
                tag = cleanTag,
                message = cleanMsg,
            )
            deque.addLast(entry)
            while (deque.size > capacity) {
                deque.removeFirst()
            }
            return deque.toList()
        }
    }

    fun snapshot(): List<MidexLogEntry> = synchronized(lock) { deque.toList() }

    fun clear(): List<MidexLogEntry> = synchronized(lock) {
        deque.clear()
        emptyList()
    }
}

object MidexLogStore {
    private val ring = MidexLogRing(500)
    private val _entriesFlow = MutableStateFlow<List<MidexLogEntry>>(emptyList())
    val entriesFlow: StateFlow<List<MidexLogEntry>> = _entriesFlow.asStateFlow()

    @JvmStatic
    fun i(tag: String, message: String) {
        _entriesFlow.value = ring.append(MidexLogLevel.INFO, tag, message)
    }

    @JvmStatic
    fun w(tag: String, message: String) {
        _entriesFlow.value = ring.append(MidexLogLevel.WARN, tag, message)
    }

    @JvmStatic
    @JvmOverloads
    fun e(tag: String, message: String, throwable: Throwable? = null) {
        val full = if (throwable == null) {
            message
        } else {
            "$message (${throwable.javaClass.simpleName}: ${throwable.message ?: ""})"
        }
        _entriesFlow.value = ring.append(MidexLogLevel.ERROR, tag, full)
    }

    @JvmStatic
    fun snapshot(): List<MidexLogEntry> = ring.snapshot()

    @JvmStatic
    fun clear() {
        _entriesFlow.value = ring.clear()
    }
}
