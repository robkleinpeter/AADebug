package com.aadebug.recorder

import android.content.Context
import android.os.SystemClock
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One recording = one JSON-Lines file. Every line has t (wall clock ms),
 * et (ms since the session started) and type, then type-specific fields.
 * Each line is flushed immediately so a crash or kill loses nothing.
 */
class SessionLog(val file: File, private val startElapsed: Long) {
    private val out = file.bufferedWriter()

    fun write(type: String, fill: JSONObject.() -> Unit): JSONObject {
        val o = JSONObject()
        o.put("t", System.currentTimeMillis())
        o.put("et", SystemClock.elapsedRealtime() - startElapsed)
        o.put("type", type)
        o.fill()
        out.write(o.toString())
        out.newLine()
        out.flush()
        return o
    }

    fun close() {
        try { out.close() } catch (_: IOException) { }
    }

    companion object {
        fun dir(ctx: Context): File =
            File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "sessions").apply { mkdirs() }

        fun newFile(ctx: Context): File {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            return File(dir(ctx), "session-$stamp.jsonl")
        }

        fun list(ctx: Context): List<File> =
            dir(ctx).listFiles { f -> f.name.endsWith(".jsonl") }?.sortedByDescending { it.name } ?: emptyList()
    }
}
