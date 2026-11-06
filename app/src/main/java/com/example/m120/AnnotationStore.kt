package com.example.m120

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Элемент разметки. Координаты нормированы (0..1). */
data class AnnoLine(
    val x1: Float, val y1: Float,
    val x2: Float, val y2: Float,
    val label: String = "",
    val kind: Int = 0,                               // 0 линия, 1 стрелка, 2 рамка, 3 текст
    val color: Int = android.graphics.Color.RED,
    val width: Float = 1f                            // множитель толщины
)

data class Annotation(
    val photoFile: String,          // имя JPEG-файла в папке annotations/
    val lines: List<AnnoLine> = emptyList()
)

/** Хранит фото, JSON-разметку и итоговые PNG в filesDir/annotations/. */
class AnnotationStore(private val context: Context) {

    val dir: File get() = File(context.filesDir, "annotations").apply { mkdirs() }

    fun newPhotoFile(): File = File(dir, "photo_${System.currentTimeMillis()}.jpg")

    private fun jsonFile(photoFile: String) = File(dir, "$photoFile.json")
    fun pngFile(photoFile: String) = File(dir, "$photoFile.png")
    fun photoFile(photoFile: String) = File(dir, photoFile)

    fun load(photoFile: String): Annotation {
        val f = jsonFile(photoFile)
        if (!f.exists()) return Annotation(photoFile)
        return try {
            val o = JSONObject(f.readText())
            val arr = o.getJSONArray("lines")
            Annotation(
                photoFile = photoFile,
                lines = (0 until arr.length()).map { i ->
                    val l = arr.getJSONObject(i)
                    AnnoLine(
                        l.getDouble("x1").toFloat(), l.getDouble("y1").toFloat(),
                        l.getDouble("x2").toFloat(), l.getDouble("y2").toFloat(),
                        l.optString("t", ""),
                        l.optInt("k", 0),
                        l.optInt("c", android.graphics.Color.RED),
                        l.optDouble("w", 1.0).toFloat()
                    )
                }
            )
        } catch (e: Exception) {
            Annotation(photoFile)
        }
    }

    fun save(a: Annotation) {
        val arr = JSONArray()
        a.lines.forEach { l ->
            arr.put(
                JSONObject()
                    .put("x1", l.x1).put("y1", l.y1)
                    .put("x2", l.x2).put("y2", l.y2)
                    .put("t", l.label)
                    .put("k", l.kind)
                    .put("c", l.color)
                    .put("w", l.width)
            )
        }
        jsonFile(a.photoFile).writeText(JSONObject().put("lines", arr).toString())
    }

    fun delete(photoFile: String) {
        photoFile(photoFile).delete()
        jsonFile(photoFile).delete()
        pngFile(photoFile).delete()
    }
}