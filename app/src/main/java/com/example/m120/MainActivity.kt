package com.example.m120

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.m120.ui.theme.M120Theme
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Entry(
    val meters: Double,
    val time: Long = System.currentTimeMillis(),
    val selected: Boolean = true,
    val label: String = "",
    val photo: String = "",  // имя файла фото-аннотации, "" если нет
    val kind: Int = 0        // 0 длина (м), 1 площадь (м²), 2 объём (м³)
) {
    val unit: String get() = when (kind) { 1 -> "м²"; 2 -> "м³"; else -> "м" }

    /** Текст значения для журнала и экспорта. */
    fun display(): String = when {
        kind == 0 && meters == 0.0 && photo.isNotBlank() -> "Фото"
        kind == 0 -> "%.3f м".format(meters)
        else -> "%.2f $unit".format(meters)
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var ble: BleManager
    private lateinit var store: MeasurementStore
    private lateinit var annoStore: AnnotationStore
    private lateinit var calcStore: CalcHistoryStore

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ble = BleManager(this)
        store = MeasurementStore(this)
        annoStore = AnnotationStore(this)
        calcStore = CalcHistoryStore(this)

        val perms = if (Build.VERSION.SDK_INT >= 31)
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

        val launcher =
            registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
                if (res.values.all { it }) ble.startScan()
            }

        setContent {
            M120Theme {
                val entries = remember { mutableStateListOf<Entry>().apply { addAll(store.load()) } }
                val status by ble.state.collectAsState()
                var editIndex by remember { mutableIntStateOf(-1) }
                var editText by remember { mutableStateOf("") }

                // --- режим: 0 длина, 1 площадь (2 замера), 2 объём (3 замера) ---
                var mode by remember { mutableIntStateOf(0) }
                val pending = remember { mutableStateListOf<Double>() }   // замеры, ждущие расчёта
                var sigmaDialog by remember { mutableStateOf(false) }
                var calcOpen by remember { mutableStateOf(false) }

                // --- фото-аннотации ---
                var annotating by remember { mutableStateOf<String?>(null) }  // фото в редакторе
                var photoDialogFor by remember { mutableIntStateOf(-1) }      // -1 нет, -2 без замера, >=0 замер
                var photoTarget by remember { mutableIntStateOf(-1) }         // куда привязать фото
                var cameraFile by remember { mutableStateOf<File?>(null) }

                fun persist() = store.save(entries.toList())

                fun addArea(a: Double, b: Double) {
                    entries.add(0, Entry(a * b, kind = 1, label = "%.3f × %.3f".format(a, b)))
                }

                fun addVolume(a: Double, b: Double, c: Double) {
                    entries.add(0, Entry(a * b * c, kind = 2, label = "%.3f × %.3f × %.3f".format(a, b, c)))
                }

                fun attachPhoto(name: String) {
                    when {
                        photoTarget == -2 -> {   // фото без замера
                            entries.add(0, Entry(meters = 0.0, selected = false, label = "Фото", photo = name))
                            persist()
                        }
                        photoTarget in entries.indices -> {
                            entries[photoTarget] = entries[photoTarget].copy(photo = name)
                            persist()
                        }
                    }
                    photoTarget = -1
                    annotating = name
                }

                val takePicture = rememberLauncherForActivityResult(
                    ActivityResultContracts.TakePicture()
                ) { ok ->
                    val f = cameraFile
                    cameraFile = null
                    if (ok && f != null) attachPhoto(f.name)
                    else { f?.delete(); photoTarget = -1 }
                }

                fun launchCamera() {
                    val f = annoStore.newPhotoFile()
                    cameraFile = f
                    takePicture.launch(
                        FileProvider.getUriForFile(
                            this@MainActivity, "com.example.m120.fileprovider", f
                        )
                    )
                }

                val cameraPerm = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) launchCamera() else photoTarget = -1
                }

                val pickImage = rememberLauncherForActivityResult(
                    ActivityResultContracts.GetContent()
                ) { uri ->
                    if (uri == null) {
                        photoTarget = -1
                    } else {
                        val f = annoStore.newPhotoFile()
                        contentResolver.openInputStream(uri)?.use { inp ->
                            f.outputStream().use { out -> inp.copyTo(out) }
                        }
                        attachPhoto(f.name)
                    }
                }

                LaunchedEffect(Unit) {
                    ble.measurements.collect { m ->
                        entries.add(0, Entry(m))
                        if (mode > 0) {
                            pending.add(m)
                            val need = if (mode == 1) 2 else 3
                            if (pending.size >= need) {
                                val a = pending[0]; val b = pending[1]
                                addArea(a, b)
                                if (mode == 2) addVolume(a, b, pending[2])
                                pending.clear()
                            }
                        }
                        persist()
                    }
                }

                val selLengths = entries.filter { it.selected && it.kind == 0 && it.meters > 0 }
                val sum = selLengths.sumOf { it.meters }
                val sumArea = entries.filter { it.selected && it.kind == 1 }.sumOf { it.meters }
                val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                val fmtFull = remember { SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()) }

                fun shareCsv() {
                    val sb = StringBuilder("Дата;Подпись;Значение;Ед.\n")
                    entries.asReversed().forEach { e ->
                        sb.append(fmtFull.format(Date(e.time))).append(';')
                            .append(e.label.replace(';', ',')).append(';')
                            .append("%.3f".format(e.meters).replace('.', ',')).append(';')
                            .append(e.unit).append('\n')
                    }
                    sb.append(";Сумма длин (выбранные);").append("%.3f".format(sum).replace('.', ',')).append(";м\n")
                    if (sumArea > 0)
                        sb.append(";Сумма площадей (выбранные);").append("%.2f".format(sumArea).replace('.', ',')).append(";м²\n")
                    val intent = Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "Замеры M120")
                        .putExtra(Intent.EXTRA_TEXT, sb.toString())
                    startActivity(Intent.createChooser(intent, "Отправить журнал"))
                }

                val current = annotating
                if (current != null) {
                    AnnotationScreen(
                        store = annoStore,
                        photoName = current,
                        lastMeasure = entries.firstOrNull { it.kind == 0 && it.meters > 0 }?.meters,
                        onClose = { annotating = null }
                    )
                } else if (calcOpen) {
                    CalcScreen(
                        entries = entries,
                        history = calcStore,
                        onSaveEntry = { value, kind, label ->
                            entries.add(0, Entry(value, kind = kind, label = label))
                            persist()
                            calcOpen = false
                        },
                        onClose = { calcOpen = false }
                    )
                } else {
                    Scaffold(topBar = {
                        TopAppBar(
                            title = {
                                Column {
                                    Text("M120 • $status", fontSize = 17.sp)
                                    Text(
                                        "сборка ${BuildConfig.VERSION_NAME}",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            actions = {
                                IconButton(onClick = { calcOpen = true }) {
                                    Icon(Icons.Filled.Calculate, contentDescription = "Калькулятор")
                                }
                                IconButton(onClick = { sigmaDialog = true }) {
                                    Icon(Icons.Filled.Functions, contentDescription = "Расчёт по выбранным")
                                }
                                IconButton(onClick = { photoDialogFor = -2 }) {
                                    Icon(Icons.Filled.AddAPhoto, contentDescription = "Фото без замера")
                                }
                                IconButton(onClick = { shareCsv() }) {
                                    Icon(Icons.Filled.Share, contentDescription = "Отправить")
                                }
                                IconButton(onClick = {
                                    entries.forEach { if (it.photo.isNotBlank()) annoStore.delete(it.photo) }
                                    entries.clear(); pending.clear(); persist()
                                }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Очистить")
                                }
                            }
                        )
                    }) { pad ->
                        Column(
                            Modifier
                                .padding(pad)
                                .padding(12.dp)
                                .fillMaxSize()
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Button(
                                    onClick = { launcher.launch(perms) },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Подключить") }
                                OutlinedButton(
                                    onClick = { ble.disconnect() },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Отключить") }
                            }

                            // --- переключатель режима ---
                            SingleChoiceSegmentedButtonRow(
                                Modifier.fillMaxWidth().padding(top = 10.dp)
                            ) {
                                listOf("Длина", "Площадь", "Объём").forEachIndexed { i, t ->
                                    SegmentedButton(
                                        selected = mode == i,
                                        onClick = { mode = i; pending.clear() },
                                        shape = SegmentedButtonDefaults.itemShape(i, 3)
                                    ) { Text(t) }
                                }
                            }
                            if (mode > 0) {
                                val need = if (mode == 1) 2 else 3
                                val got = pending.joinToString(" × ") { "%.3f".format(it) }
                                Text(
                                    (if (mode == 1) "Площадь: " else "Объём: ") +
                                            "жду замер ${pending.size + 1} из $need" +
                                            (if (got.isNotEmpty()) "  ($got)" else ""),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }

                            Card(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp)
                            ) {
                                Column(Modifier.padding(16.dp)) {
                                    Text("Сумма: %.3f м".format(sum), fontSize = 28.sp)
                                    if (sumArea > 0) Text(
                                        "Площадь: %.2f м²".format(sumArea),
                                        fontSize = 20.sp
                                    )
                                }
                            }
                            Text(
                                "Тап по замеру — подпись, значок камеры — фото-аннотация",
                                style = MaterialTheme.typography.bodySmall
                            )
                            LazyColumn {
                                itemsIndexed(entries) { i, e ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                editIndex = i
                                                editText = e.label
                                            }
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = e.selected,
                                            onCheckedChange = {
                                                entries[i] = e.copy(selected = it); persist()
                                            }
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                e.display(),
                                                fontSize = 20.sp,
                                                color = if (e.kind > 0) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurface
                                            )
                                            if (e.label.isNotBlank()) Text(
                                                e.label,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                        Text(fmt.format(Date(e.time)))
                                        IconButton(onClick = {
                                            if (e.photo.isBlank()) photoDialogFor = i
                                            else annotating = e.photo
                                        }) {
                                            if (e.photo.isBlank())
                                                Icon(Icons.Filled.PhotoCamera, contentDescription = "Добавить фото")
                                            else
                                                Icon(
                                                    Icons.Filled.Image,
                                                    contentDescription = "Открыть фото",
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                        }
                                        IconButton(onClick = {
                                            if (e.photo.isNotBlank()) annoStore.delete(e.photo)
                                            entries.removeAt(i); persist()
                                        }) { Icon(Icons.Filled.Delete, contentDescription = "Удалить") }
                                    }
                                }
                            }
                        }
                    }
                }

                // --- Σ: расчёт по отмеченным длинам ---
                if (sigmaDialog) {
                    val v = selLengths.map { it.meters }
                    val text = buildString {
                        append("Выбрано длин: ${v.size}\n")
                        append("Сумма (периметр): %.3f м\n".format(sum))
                        if (v.size == 2) append("Площадь: %.3f × %.3f = %.2f м²\n".format(v[0], v[1], v[0] * v[1]))
                        if (v.size == 3) {
                            append("Площадь: %.3f × %.3f = %.2f м²\n".format(v[0], v[1], v[0] * v[1]))
                            append("Объём: %.3f × %.3f × %.3f = %.2f м³\n".format(v[0], v[1], v[2], v[0] * v[1] * v[2]))
                        }
                        if (v.size !in 2..3) append("\nДля площади отметь 2 длины, для объёма — 3.")
                    }
                    AlertDialog(
                        onDismissRequest = { sigmaDialog = false },
                        title = { Text("Расчёт по выбранным") },
                        text = { Text(text) },
                        confirmButton = {
                            if (v.size in 2..3) TextButton(onClick = {
                                addArea(v[0], v[1])
                                if (v.size == 3) addVolume(v[0], v[1], v[2])
                                persist()
                                sigmaDialog = false
                            }) { Text("В журнал") }
                        },
                        dismissButton = {
                            TextButton(onClick = { sigmaDialog = false }) { Text("Закрыть") }
                        }
                    )
                }

                if (photoDialogFor != -1) {
                    AlertDialog(
                        onDismissRequest = { photoDialogFor = -1 },
                        title = { Text("Фото") },
                        text = { Text("Сделать снимок или выбрать из галереи?") },
                        confirmButton = {
                            TextButton(onClick = {
                                photoTarget = photoDialogFor
                                photoDialogFor = -1
                                cameraPerm.launch(Manifest.permission.CAMERA)
                            }) { Text("Камера") }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                photoTarget = photoDialogFor
                                photoDialogFor = -1
                                pickImage.launch("image/*")
                            }) { Text("Галерея") }
                        }
                    )
                }

                if (editIndex >= 0) {
                    AlertDialog(
                        onDismissRequest = { editIndex = -1 },
                        title = { Text("Подпись замера") },
                        text = {
                            OutlinedTextField(
                                value = editText,
                                onValueChange = { editText = it },
                                placeholder = { Text("например: кухня, стена 1") }
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                entries[editIndex] = entries[editIndex].copy(label = editText)
                                persist()
                                editIndex = -1
                            }) { Text("Сохранить") }
                        },
                        dismissButton = {
                            TextButton(onClick = { editIndex = -1 }) { Text("Отмена") }
                        }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        ble.disconnect()
    }
}