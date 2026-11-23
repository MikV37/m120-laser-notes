package com.example.m120

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Сохраняет журнал замеров в памяти телефона. */
class MeasurementStore(context: Context) {
    private val prefs = context.getSharedPreferences("journal", Context.MODE_PRIVATE)

    fun load(): List<Entry> {
        val json = prefs.getString("entries", null) ?: return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Entry(
                    meters = o.getDouble("m"),
                    time = o.getLong("t"),
                    selected = o.optBoolean("s", true),
                    label = o.optString("l", ""),
                    photo = o.optString("p", ""),
                    kind = o.optInt("k", 0)
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject()
                    .put("m", e.meters)
                    .put("t", e.time)
                    .put("s", e.selected)
                    .put("l", e.label)
                    .put("p", e.photo)
                    .put("k", e.kind)
            )
        }
        prefs.edit().putString("entries", arr.toString()).apply()
    }
}