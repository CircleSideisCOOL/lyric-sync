package com.circleside.lyricsync

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val darkScheme = darkColorScheme(
                background = Color.Black,
                surface = Color(0xFF101010),
                primary = Color(0xFF90CAF9),
                onBackground = Color.White,
                onSurface = Color.White
            )
            MaterialTheme(colorScheme = darkScheme) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                    AutoSyncScreen(
                        onKeepScreenOn = { keepOn ->
                            if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        }
                    )
                }
            }
        }
    }
}

private fun getFileNameNoExt(context: Context, uri: Uri): String {
    var name = "synced"
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst()) {
            name = cursor.getString(idx).substringBeforeLast('.')
        }
    }
    return name.ifBlank { "synced" }
}

private fun fmtClock(ms: Long): String {
    val total = ms / 1000
    return "%d:%02d".format(total / 60, total % 60)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoSyncScreen(onKeepScreenOn: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val defaultModel = remember { File(context.filesDir, "ggml-tiny.bin") }

    var modelPath by remember { mutableStateOf(if (defaultModel.exists()) defaultModel.absolutePath else "") }
    var audioUri by remember { mutableStateOf<Uri?>(null) }
    var songBaseName by remember { mutableStateOf("synced") }
    var rawLyrics by remember { mutableStateOf("") }
    var lines by remember { mutableStateOf(listOf<LyricLine>()) }
    var showEditor by remember { mutableStateOf(true) }
    var selectedWord by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var language by remember { mutableStateOf("auto") }
    var maxWordMs by remember { mutableFloatStateOf(1400f) }
    var isBusy by remember { mutableStateOf(false) }
    var editTick by remember { mutableIntStateOf(0) }
    var status by remember {
        mutableStateOf(if (modelPath.isNotEmpty()) "Model ready. Pick audio & paste lyrics." else "Get ggml-tiny.bin or import a .bin model.")
    }
    var pendingExport by remember { mutableStateOf("") }

    // Preview MediaPlayer
    val mediaPlayer = remember { MediaPlayer() }
    var isPlaying by remember { mutableStateOf(false) }
    var posMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }

    DisposableEffect(Unit) {
        onDispose { mediaPlayer.release() }
    }

    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            posMs = mediaPlayer.currentPosition.toLong()
            if (!mediaPlayer.isPlaying) isPlaying = false
            delay(40)
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            audioUri = uri
            songBaseName = getFileNameNoExt(context, uri)
            try {
                mediaPlayer.reset()
                mediaPlayer.setDataSource(context, uri)
                mediaPlayer.prepare()
                durationMs = mediaPlayer.duration.toLong()
                posMs = 0L
                isPlaying = false
                status = "Loaded: $songBaseName"
            } catch (e: Exception) {
                status = "Audio error: ${e.message}"
            }
        }
    }

    val modelPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isBusy = true
                status = "Importing model..."
                try {
                    val dest = File(context.filesDir, "imported_model.bin")
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            dest.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                    modelPath = dest.absolutePath
                    status = "Model imported!"
                } catch (e: Exception) {
                    status = "Import failed: ${e.message}"
                } finally {
                    isBusy = false
                }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.use {
                it.write(pendingExport.toByteArray())
            }
            status = "Saved file!"
        }
    }

    fun copyToClipboard(text: String, label: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        status = "$label copied to clipboard!"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("LyricSyncer Auto", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (lines.isNotEmpty()) {
                TextButton(onClick = { showEditor = !showEditor }) {
                    Text(if (showEditor) "Preview" else "Edit Lyrics")
                }
            }
        }
        Text(status, fontSize = 12.sp, color = Color.Gray)

        // Audio & Model row
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(enabled = !isBusy, onClick = { audioPicker.launch(arrayOf("audio/*")) }) {
                Text("Audio")
            }
            if (modelPath.isEmpty()) {
                Button(
                    enabled = !isBusy,
                    onClick = {
                        isBusy = true
                        onKeepScreenOn(true)
                        status = "Downloading ggml-tiny.bin (~75MB)..."
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    URL("https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin")
                                        .openStream().use { input ->
                                            defaultModel.outputStream().use { out -> input.copyTo(out) }
                                        }
                                }
                                modelPath = defaultModel.absolutePath
                                status = "Model ready!"
                            } catch (e: Exception) {
                                status = "Download failed: ${e.message}"
                            } finally {
                                isBusy = false
                                onKeepScreenOn(false)
                            }
                        }
                    }
                ) { Text("Get Model") }
            }
            OutlinedButton(enabled = !isBusy, onClick = { modelPicker.launch(arrayOf("*/*")) }) {
                Text("Import .bin")
            }
        }

        // Language chips
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("auto" to "Auto", "en" to "EN", "tl" to "TL", "ja" to "JA").forEach { (code, label) ->
                FilterChip(
                    selected = language == code,
                    onClick = { language = code },
                    label = { Text(label, fontSize = 12.sp) }
                )
            }
        }

        // Main editor OR live synced preview
        if (showEditor || lines.isEmpty()) {
            OutlinedTextField(
                value = rawLyrics,
                onValueChange = { rawLyrics = it },
                modifier = Modifier.fillMaxWidth().weight(1f),
                placeholder = { Text("Paste exact lyrics here...") }
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color(0xFF0C0C0C), RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(lines) { lIdx, line ->
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        line.words.forEachIndexed { wIdx, w ->
                            val b = w.beginMs
                            val e = w.endMs
                            val active = b != null && e != null && posMs in b..e
                            val selected = selectedWord == (lIdx to wIdx)
                            val bg = when {
                                selected -> Color(0xFF283593)
                                active -> Color(0xFF1E3A5F)
                                else -> Color.Transparent
                            }
                            val fg = when {
                                active -> Color(0xFF90CAF9)
                                b != null && posMs > b -> Color.White
                                else -> Color.White.copy(alpha = 0.55f)
                            }
                            Text(
                                text = w.text,
                                color = fg,
                                fontSize = 15.sp,
                                fontWeight = if (active || selected) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier
                                    .background(bg, RoundedCornerShape(6.dp))
                                    .clickable {
                                        selectedWord = lIdx to wIdx
                                        if (b != null && durationMs > 0) {
                                            mediaPlayer.seekTo(b.toInt())
                                            posMs = b
                                        }
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }

        // Selected word nudge bar
        selectedWord?.let { (lIdx, wIdx) ->
            val w = lines.getOrNull(lIdx)?.words?.getOrNull(wIdx)
            if (w != null && editTick >= 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "\"${w.text}\" ${w.beginMs ?: 0}–${w.endMs ?: 0}ms",
                        fontSize = 12.sp,
                        color = Color(0xFF90CAF9)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            w.beginMs = maxOf(0L, (w.beginMs ?: 0L) - 50L)
                            w.endMs = maxOf((w.beginMs ?: 0L) + 50L, (w.endMs ?: 0L) - 50L)
                            editTick++
                        }) { Text("-50") }
                        TextButton(onClick = {
                            w.beginMs = (w.beginMs ?: 0L) + 50L
                            w.endMs = maxOf((w.beginMs ?: 0L) + 50L, (w.endMs ?: 0L) + 50L)
                            editTick++
                        }) { Text("+50") }
                    }
                }
            }
        }

        // Mini preview player
        if (durationMs > 0) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        if (isPlaying) {
                            mediaPlayer.pause()
                            isPlaying = false
                        } else {
                            mediaPlayer.start()
                            isPlaying = true
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) { Text(if (isPlaying) "Pause" else "Play", fontSize = 12.sp) }
                Text(" ${fmtClock(posMs)}", fontSize = 11.sp, color = Color.Gray)
                Slider(
                    value = posMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                    onValueChange = {
                        posMs = it.toLong()
                        mediaPlayer.seekTo(it.toInt())
                    },
                    valueRange = 0f..durationMs.toFloat(),
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp)
                )
                Text(fmtClock(durationMs), fontSize = 11.sp, color = Color.Gray)
            }
        }

        // Global offset & sustain clamp
        if (lines.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Offset:", fontSize = 11.sp, color = Color.Gray)
                listOf(-100L, -50L, 50L, 100L).forEach { d ->
                    OutlinedButton(
                        onClick = {
                            LyricExporter.shiftAll(lines, d)
                            editTick++
                            status = "Shifted all by ${if (d > 0) "+$d" else "$d"}ms"
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) { Text("${if (d > 0) "+$d" else "$d"}", fontSize = 11.sp) }
                }
            }
        }

        Text("Max word sustain: ${maxWordMs.toInt()}ms", fontSize = 11.sp, color = Color.Gray)
        Slider(value = maxWordMs, onValueChange = { maxWordMs = it }, valueRange = 500f..3000f)

        // Auto-Sync trigger
        Button(
            enabled = !isBusy && audioUri != null && modelPath.isNotEmpty() && rawLyrics.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val uri = audioUri ?: return@Button
                isBusy = true
                onKeepScreenOn(true)
                status = "Decoding & syncing with Whisper ($language)..."
                scope.launch {
                    try {
                        val synced = withContext(Dispatchers.Default) {
                            val pcm = AudioDecoder.decodeTo16kMonoFloat(context, uri)
                            val raw = WhisperEngine.transcribeWords(modelPath, pcm, language, 4)
                            val detected = WhisperEngine.parseDetectedWords(raw)
                            WhisperEngine.alignToLyrics(rawLyrics, detected)
                        }
                        lines = synced
                        selectedWord = null
                        showEditor = false
                        status = "Synced ${synced.sumOf { it.words.size }} words!"
                    } catch (e: Exception) {
                        status = "Error: ${e.message}"
                    } finally {
                        isBusy = false
                        onKeepScreenOn(false)
                    }
                }
            }
        ) {
            if (isBusy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            else Text("AUTO-SYNC WORDS")
        }

        // Export + Copy row
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                enabled = lines.isNotEmpty(),
                onClick = {
                    pendingExport = LyricExporter.toTtml(lines, maxWordMs.toLong())
                    exportLauncher.launch("$songBaseName.ttml")
                },
                modifier = Modifier.weight(1f)
            ) { Text("TTML", fontSize = 12.sp) }
            OutlinedButton(
                enabled = lines.isNotEmpty(),
                onClick = {
                    copyToClipboard(LyricExporter.toTtml(lines, maxWordMs.toLong()), "TTML")
                }
            ) { Text("Copy", fontSize = 12.sp) }
            OutlinedButton(
                enabled = lines.isNotEmpty(),
                onClick = {
                    pendingExport = LyricExporter.toEnhancedLrc(lines, maxWordMs.toLong())
                    exportLauncher.launch("$songBaseName.lrc")
                },
                modifier = Modifier.weight(1f)
            ) { Text("ELRC", fontSize = 12.sp) }
        }
    }
}
