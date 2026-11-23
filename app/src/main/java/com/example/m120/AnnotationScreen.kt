package com.example.m120

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.magnifier
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.FileOutputStream
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Область, в которую фото вписано по центру с сохранением пропорций. */
private data class Fit(val offX: Float, val offY: Float, val w: Float, val h: Float)

private fun fitRect(bmpW: Int, bmpH: Int, boxW: Float, boxH: Float): Fit {
    val scale = minOf(boxW / bmpW, boxH / bmpH)
    val w = bmpW * scale
    val h = bmpH * scale
    return Fit((boxW - w) / 2f, (boxH - h) / 2f, w, h)
}

/** Загружает фото с уменьшением до ~2048px и поворотом по EXIF. */
private fun decodeScaled(path: String, maxSide: Int = 2048): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    val deg = when (ExifInterface(path).getAttributeInt(
        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
    )) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    if (deg == 0f) return bmp
    val m = Matrix().apply { postRotate(deg) }
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
}

/** Рисует элементы разметки. Используется и на экране, и при экспорте PNG. */
private fun drawAnnotations(
    canvas: android.graphics.Canvas,
    lines: List<AnnoLine>,
    offX: Float, offY: Float, w: Float, h: Float
) {
    val base = (w * 0.006f).coerceAtLeast(3f)
    lines.forEach { l ->
        val stroke = base * l.width
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = l.color
            strokeWidth = stroke
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = l.color
            textSize = base * 7f * l.width.coerceAtLeast(0.8f)
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(230, 255, 255, 255)
            style = Paint.Style.FILL
        }
        val x1 = offX + l.x1 * w; val y1 = offY + l.y1 * h
        val x2 = offX + l.x2 * w; val y2 = offY + l.y2 * h
        when (l.kind) {
            2 -> { // рамка
                canvas.drawRect(min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2), linePaint)
            }
            3 -> { /* только текст, рисуется ниже */ }
            else -> { // линия или стрелка
                canvas.drawLine(x1, y1, x2, y2, linePaint)
                val dx = x2 - x1; val dy = y2 - y1
                val len = hypot(dx, dy).coerceAtLeast(1f)
                val ux = dx / len; val uy = dy / len
                if (l.kind == 1) { // наконечник стрелки
                    val hs = stroke * 5f
                    canvas.drawLine(x2, y2, x2 - ux * hs - uy * hs * 0.6f, y2 - uy * hs + ux * hs * 0.6f, linePaint)
                    canvas.drawLine(x2, y2, x2 - ux * hs + uy * hs * 0.6f, y2 - uy * hs - ux * hs * 0.6f, linePaint)
                } else { // засечки-перпендикуляры
                    val px = -uy * stroke * 4f
                    val py = ux * stroke * 4f
                    canvas.drawLine(x1 - px, y1 - py, x1 + px, y1 + py, linePaint)
                    canvas.drawLine(x2 - px, y2 - py, x2 + px, y2 + py, linePaint)
                }
            }
        }
        val lbl = if (l.kind == 3 && l.label.isBlank()) "✎" else l.label
        if (lbl.isNotBlank()) {
            val cx = (x1 + x2) / 2f; val cy = (y1 + y2) / 2f
            val tw = textPaint.measureText(lbl)
            val th = textPaint.textSize
            canvas.drawRoundRect(
                cx - tw / 2 - th * 0.3f, cy - th * 0.8f,
                cx + tw / 2 + th * 0.3f, cy + th * 0.5f,
                th * 0.3f, th * 0.3f, bgPaint
            )
            canvas.drawText(lbl, cx, cy + th * 0.35f, textPaint)
        }
    }
}

/** Склеивает фото с разметкой в PNG. Тяжёлая операция — вызывать только из фонового потока. */
private fun exportPng(store: AnnotationStore, photoName: String, lines: List<AnnoLine>) {
    val src = decodeScaled(store.photoFile(photoName).absolutePath) ?: return
    val out = src.copy(Bitmap.Config.ARGB_8888, true)
    drawAnnotations(android.graphics.Canvas(out), lines, 0f, 0f, out.width.toFloat(), out.height.toFloat())
    FileOutputStream(store.pngFile(photoName)).use {
        out.compress(Bitmap.CompressFormat.PNG, 100, it)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AnnotationScreen(
    store: AnnotationStore,
    photoName: String,
    lastMeasure: Double?,          // последний замер с дальномера (null, если нет)
    onClose: () -> Unit            // выход с сохранением
) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val bitmap = remember(photoName) {
        decodeScaled(store.photoFile(photoName).absolutePath)
    }
    val lines = remember(photoName) {
        mutableStateListOf<AnnoLine>().apply { addAll(store.load(photoName).lines) }
    }
    var pendingStart by remember { mutableStateOf<Offset?>(null) }
    var dragTarget by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var dragPos by remember { mutableStateOf<Offset?>(null) }
    var editLine by remember { mutableIntStateOf(-1) }
    var editText by remember { mutableStateOf("") }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var busy by remember { mutableStateOf(false) }       // идёт подготовка PNG

    // --- инструменты ---
    var tool by remember { mutableIntStateOf(0) }        // 0 линия, 1 стрелка, 2 рамка, 3 текст
    var drawColor by remember { mutableIntStateOf(android.graphics.Color.RED) }
    var widthK by remember { mutableFloatStateOf(1f) }
    val palette = remember {
        listOf(
            android.graphics.Color.RED,
            android.graphics.Color.YELLOW,
            android.graphics.Color.GREEN,
            android.graphics.Color.CYAN,
            android.graphics.Color.BLACK,
            android.graphics.Color.WHITE
        )
    }

    fun fit(): Fit? {
        val b = bitmap ?: return null
        if (canvasSize == IntSize.Zero) return null
        return fitRect(b.width, b.height, canvasSize.width.toFloat(), canvasSize.height.toFloat())
    }

    fun toNorm(p: Offset): Offset? {
        val f = fit() ?: return null
        val nx = (p.x - f.offX) / f.w
        val ny = (p.y - f.offY) / f.h
        return if (nx in 0f..1f && ny in 0f..1f) Offset(nx, ny) else null
    }

    fun toPx(nx: Float, ny: Float): Offset {
        val f = fit() ?: return Offset.Zero
        return Offset(f.offX + nx * f.w, f.offY + ny * f.h)
    }

    fun autoLabel() = lastMeasure?.let { "%.3f м".format(it) } ?: ""

    /**
     * Сохраняет разметку (быстро, сразу) и запускает экспорт PNG в фоне.
     * [then] вызывается в главном потоке после готовности PNG.
     */
    fun persistAll(then: () -> Unit = {}) {
        val snapshot = lines.toList()
        store.save(Annotation(photoName, snapshot))
        Thread {
            try {
                exportPng(store, photoName, snapshot)
            } catch (_: Exception) {
            }
            mainHandler.post { then() }
        }.start()
    }

    fun saveAndClose() {
        persistAll()
        onClose()
    }

    fun shareImage() {
        if (busy) return
        busy = true
        Toast.makeText(context, "Готовлю изображение…", Toast.LENGTH_SHORT).show()
        persistAll {
            busy = false
            val uri = FileProvider.getUriForFile(
                context, "com.example.m120.fileprovider", store.pngFile(photoName)
            )
            context.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND)
                        .setType("image/png")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    "Отправить изображение"
                )
            )
        }
    }

    fun saveToGallery() {
        if (busy) return
        busy = true
        Toast.makeText(context, "Готовлю изображение…", Toast.LENGTH_SHORT).show()
        persistAll {
            busy = false
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "M120_${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= 29)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/M120")
            }
            val uri = context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
            )
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    store.pngFile(photoName).inputStream().use { it.copyTo(out) }
                }
                Toast.makeText(context, "Сохранено: Галерея → Pictures/M120", Toast.LENGTH_LONG).show()
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Аннотация") },
            navigationIcon = {
                TextButton(onClick = { saveAndClose() }) { Text("← Готово") }
            },
            actions = {
                TextButton(onClick = {
                    if (lines.isNotEmpty()) lines.removeAt(lines.size - 1)
                    pendingStart = null
                }) { Text("↩ Шаг назад") }
            }
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (bitmap == null) {
                Text("Не удалось открыть фото", Modifier.padding(16.dp))
                return@Column
            }
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .onSizeChanged { canvasSize = it }
                    .magnifier(
                        sourceCenter = { dragPos ?: Offset.Unspecified },
                        zoom = 2.5f,
                        size = DpSize(140.dp, 110.dp)
                    )
                    .pointerInput(photoName) {
                        detectTapGestures { pos ->
                            // тап по подписи/центру элемента — редактирование
                            val hit = lines.indexOfFirst { l ->
                                val mid = toPx((l.x1 + l.x2) / 2f, (l.y1 + l.y2) / 2f)
                                (pos - mid).getDistance() < 70f
                            }
                            if (hit >= 0) {
                                editLine = hit
                                editText = lines[hit].label
                                return@detectTapGestures
                            }
                            val n = toNorm(pos) ?: return@detectTapGestures
                            if (tool == 3) { // текст — одним тапом
                                lines.add(
                                    AnnoLine(n.x, n.y, n.x, n.y, "", 3, drawColor, widthK)
                                )
                                editLine = lines.size - 1
                                editText = ""
                                return@detectTapGestures
                            }
                            val start = pendingStart
                            if (start == null) {
                                pendingStart = n
                            } else {
                                lines.add(
                                    AnnoLine(
                                        start.x, start.y, n.x, n.y,
                                        if (tool == 0) autoLabel() else "",
                                        tool, drawColor, widthK
                                    )
                                )
                                pendingStart = null
                            }
                        }
                    }
                    .pointerInput(photoName) {
                        detectDragGestures(
                            onDragStart = { pos ->
                                dragTarget = null
                                lines.forEachIndexed { i, l ->
                                    if ((pos - toPx(l.x1, l.y1)).getDistance() < 70f) dragTarget = i to 1
                                    else if ((pos - toPx(l.x2, l.y2)).getDistance() < 70f) dragTarget = i to 2
                                }
                                if (dragTarget != null) dragPos = pos
                            },
                            onDrag = { change, _ ->
                                val t = dragTarget ?: return@detectDragGestures
                                dragPos = change.position
                                val n = toNorm(change.position) ?: return@detectDragGestures
                                val l = lines[t.first]
                                lines[t.first] = when {
                                    l.kind == 3 -> l.copy(x1 = n.x, y1 = n.y, x2 = n.x, y2 = n.y)
                                    t.second == 1 -> l.copy(x1 = n.x, y1 = n.y)
                                    else -> l.copy(x2 = n.x, y2 = n.y)
                                }
                            },
                            onDragEnd = { dragTarget = null; dragPos = null },
                            onDragCancel = { dragTarget = null; dragPos = null }
                        )
                    }
            ) {
                val f = fitRect(bitmap.width, bitmap.height, size.width, size.height)
                drawImage(
                    bitmap.asImageBitmap(),
                    dstOffset = IntOffset(f.offX.toInt(), f.offY.toInt()),
                    dstSize = IntSize(f.w.toInt(), f.h.toInt())
                )
                drawIntoCanvas { c ->
                    drawAnnotations(c.nativeCanvas, lines, f.offX, f.offY, f.w, f.h)
                }
                pendingStart?.let {
                    drawCircle(Color.Red, 14f, Offset(f.offX + it.x * f.w, f.offY + it.y * f.h))
                }
            }
            // --- панель инструментов ---
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("─ Линия", "→ Стрелка", "▭ Рамка", "Т Текст").forEachIndexed { i, t ->
                    TextButton(onClick = { tool = i; pendingStart = null }) {
                        Text(
                            t,
                            fontSize = 13.sp,
                            fontWeight = if (tool == i) FontWeight.Bold else FontWeight.Normal,
                            color = if (tool == i) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                palette.forEach { c ->
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(c))
                            .border(
                                if (drawColor == c) 3.dp else 1.dp,
                                MaterialTheme.colorScheme.onSurface,
                                CircleShape
                            )
                            .clickable { drawColor = c }
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    widthK = when (widthK) {
                        0.6f -> 1f
                        1f -> 1.8f
                        else -> 0.6f
                    }
                }) {
                    Text(
                        when (widthK) {
                            0.6f -> "Тонкая"
                            1.8f -> "Жирная"
                            else -> "Средняя"
                        },
                        fontSize = 13.sp
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { saveToGallery() },
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) { Text(if (busy) "Подготовка…" else "В галерею") }
                OutlinedButton(
                    onClick = { shareImage() },
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) { Text("Поделиться") }
            }
        }
    }

    if (editLine >= 0) {
        AlertDialog(
            onDismissRequest = { editLine = -1 },
            title = { Text("Подпись") },
            text = {
                Column {
                    OutlinedTextField(
                        value = editText,
                        onValueChange = { editText = it },
                        placeholder = { Text("например: 2.735 м") }
                    )
                    Row {
                        if (lastMeasure != null) TextButton(onClick = {
                            editText = "%.3f м".format(lastMeasure)
                        }) { Text("Последний замер") }
                        TextButton(onClick = {
                            lines.removeAt(editLine); editLine = -1
                        }) { Text("Удалить") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (editLine in lines.indices) lines[editLine] = lines[editLine].copy(label = editText)
                    editLine = -1
                }) { Text("ОК") }
            },
            dismissButton = {
                TextButton(onClick = { editLine = -1 }) { Text("Отмена") }
            }
        )
    }
}