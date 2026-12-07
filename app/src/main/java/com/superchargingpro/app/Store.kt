package com.superchargingpro.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Small on-device storage. Nothing leaves the phone. */
object Store {
    private const val MAX_SESSIONS = 200
    private const val KEEP_SAMPLES_MS = 14L * 24 * 3_600_000

    fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun array(file: File): JSONArray =
        try { JSONArray(file.readText()) } catch (e: Exception) { JSONArray() }

    private fun write(context: Context, name: String, items: List<JSONObject>) {
        val temp = File(context.filesDir, "$name.tmp")
        temp.writeText(JSONArray(items).toString())
        temp.renameTo(File(context.filesDir, name))
    }

    private fun objects(context: Context, name: String): List<JSONObject> {
        val a = array(File(context.filesDir, name))
        return (0 until a.length()).map { a.getJSONObject(it) }
    }

    fun sessions(context: Context): List<Session> = objects(context, "sessions.json").map {
        Session(it.getLong("s"), it.getLong("e"), it.getInt("a"), it.getInt("b"), it.getInt("m"), it.optLong("f"))
    }

    fun addSession(context: Context, s: Session) {
        val item = JSONObject().put("s", s.start).put("e", s.end).put("a", s.startLevel)
            .put("b", s.endLevel).put("m", s.addedMah).put("f", s.fullAt)
        write(context, "sessions.json", (listOf(item) + objects(context, "sessions.json")).take(MAX_SESSIONS))
    }

    fun samples(context: Context): List<Sample> = objects(context, "samples.json").map {
        Sample(it.getLong("t"), it.getInt("l"), it.getBoolean("c"))
    }

    fun addSample(context: Context, sample: Sample) {
        val cutoff = sample.time - KEEP_SAMPLES_MS
        val item = JSONObject().put("t", sample.time).put("l", sample.level).put("c", sample.charging)
        write(context, "samples.json", objects(context, "samples.json").filter { it.getLong("t") >= cutoff } + item)
    }

    fun clear(context: Context) {
        File(context.filesDir, "sessions.json").delete()
        File(context.filesDir, "samples.json").delete()
    }
}
