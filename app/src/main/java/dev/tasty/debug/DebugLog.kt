package dev.tasty.debug

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory ring buffer of notable app events (session start/stop, Nearby failures, …) that goes
 * into the debug report. Everything is mirrored to logcat too.
 */
object DebugLog {
    private const val MAX_LINES = 400
    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun i(tag: String, message: String) {
        Log.i(tag, message)
        add("I", tag, message)
    }

    fun w(tag: String, message: String, error: Throwable? = null) {
        Log.w(tag, message, error)
        add("W", tag, message + (error?.let { " — ${Diagnostics.describeError(it)}" } ?: ""))
    }

    fun snapshot(): List<String> = synchronized(lines) { lines.toList() }

    private fun add(level: String, tag: String, message: String) = synchronized(lines) {
        lines.addLast("${time.format(Date())} $level/$tag: $message")
        while (lines.size > MAX_LINES) lines.removeFirst()
    }
}
