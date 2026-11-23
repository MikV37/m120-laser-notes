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
import androidx.compose.material.icons.filled.Delete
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
    val photo: String = ""   // имя файла фото-аннотации, "" если нет
)

class MainActivity : ComponentActivity() {
    private lateinit var ble: BleManager
    private lateinit var store: MeasurementStore
    private lateinit var annoStore: AnnotationStore

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ble = BleManager(this)
        store = MeasurementStore(this)
        annoStore = AnnotationStore(this)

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

                // --- фото-аннотации ---
                var annotating by remember { mutableStateOf<String?>(null) }  // фото в редакторе
                var photoDialogFor by remember { mutableIntStateOf(-1) }      // -1 нет, -2 без замера, >=0 замер
                var photoTarget by remember { mutableIntStateOf(-1) }         // куда привязать фото
                var cameraFile by remember { mutableStateOf<File?>(null) }

                fun persist() = store.save(entries.toList())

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
                    ble.measurements.collect {
                        entries.add(0, Entry(it))
                        persist()
                    }
                }

                val sum = entries.filter { it.selected }.sumOf { it.meters }
                val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                val fmtFull = remember { SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()) }

                fun shareCsv() {
                    val sb = StringBuilder("Дата;Подпись;Метры\n")
                    entries.asReversed().forEach { e ->
                        sb.append(fmtFull.format(Date(e.time))).append(';')
                            .append(e.label.replace(';', ',')).append(';')
                            .append("%.3f".format(e.meters).replace('.', ',')).append('\n')
                    }
                    sb.append(";Сумма (выбранные);").append("%.3f".format(sum).replace('.', ','))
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
                        lastMeasure = entries.firstOrNull { it.meters > 0 }?.meters,
                        onClose = { annotating = null }
                    )
                } else {
                    Scaffold(topBar = {
                        TopAppBar(
                            title = { Text("M120 • $status") },
                            actions = {
                                IconButton(onClick = { photoDialogFor = -2 }) {
                                    Icon(Icons.Filled.AddAPhoto, contentDescription = "Фото без замера")
                                }
                                IconButton(onClick = { shareCsv() }) {
                                    Icon(Icons.Filled.Share, contentDescription = "Отправить")
                                }
                                IconButton(onClick = {
                                    entries.forEach { if (it.photo.isNotBlank()) annoStore.delete(it.photo) }
                                    entries.clear(); persist()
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
                            Card(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp)
                            ) {
                                Text(
                                    "Сумма: %.3f м".format(sum),
                                    fontSize = 28.sp,
                                    modifier = Modifier.padding(16.dp)
                                )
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
                                                if (e.meters == 0.0 && e.photo.isNotBlank()) "Фото"
                                                else "%.3f м".format(e.meters),
                                                fontSize = 20.sp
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