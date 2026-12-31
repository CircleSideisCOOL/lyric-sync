package com.circleside.lyricsync

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        player = ExoPlayer.Builder(this).build()

        setContent {
            val darkScheme = darkColorScheme(
                background = Color.Black,
                surface = Color(0xFF0E0E0E),
                primary = Color(0xFF90CAF9),
                onBackground = Color.White,
                onSurface = Color.White
            )
            MaterialTheme(colorScheme = darkScheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    SyncScreen(player)
                }
            }
        }
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}

@Composable
fun SyncScreen(player: ExoPlayer) {
    val context = LocalContext.current
    var rawLyrics by remember { mutableStateOf("") }
    var lines by remember { mutableStateOf(listOf<LyricLine>()) }
    var cursor by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(false) }
    var posMs by remember { mutableLongStateOf(0L) }
    var speed by remember { mutableFloatStateOf(1.0f) }
    var maxWordMs by remember { mutableFloatStateOf(1400f) }
    var status by remember { mutableStateOf("Pick an audio file & paste lyrics") }
    var pendingExport by remember { mutableStateOf("") }

    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            status = "Audio loaded"
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.use {
                it.write(pendingExport.toByteArray())
            }
            status = "Exported successfully"
        }
    }

    LaunchedEffect(player) {
        while (true) {
            posMs = player.currentPosition
            isPlaying = player.isPlaying
            delay(40)
        }
    }

    val flatWords = remember(lines) { lines.flatMap { it.words } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("LyricSyncer", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("$status  •  ${posMs}ms", fontSize = 12.sp, color = Color.Gray)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { audioPicker.launch(arrayOf("audio/*")) }) { Text("Audio") }
            Button(onClick = {
                lines = rawLyrics.lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .map { LyricLine(it.split(Regex("\\s+")).map { w -> WordStamp(w) }.toMutableList()) }
                cursor = 0
                status = "Loaded ${lines.sumOf { it.words.size }} words"
            }) { Text("Load Words") }
            Button(onClick = {
                speed = if (speed == 1.0f) 0.75f else 1.0f
                player.setPlaybackSpeed(speed)
            }) { Text("${speed}x") }
        }

        if (lines.isEmpty()) {
            OutlinedTextField(
                value = rawLyrics,
                onValueChange = { rawLyrics = it },
                modifier = Modifier.fillMaxWidth().weight(1f),
                placeholder = { Text("Paste lyrics (one line per line)...") }
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                itemsIndexed(lines) { _, line ->
                    val text = line.words.joinToString(" ") { w ->
                        val active = flatWords.getOrNull(cursor) === w
                        if (active) "[${w.text}]" else w.text
                    }
                    val color = if (line.words.any { flatWords.getOrNull(cursor) === it })
                        Color(0xFF90CAF9) else Color.White.copy(alpha = 0.7f)
                    Text(
                        text = text,
                        color = color,
                        fontSize = 16.sp,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
            }
        }

        Text("Max word sustain: ${maxWordMs.toInt()}ms", fontSize = 12.sp, color = Color.Gray)
        Slider(
            value = maxWordMs,
            onValueChange = { maxWordMs = it },
            valueRange = 500f..3000f
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (isPlaying) player.pause() else player.play()
            }) { Text(if (isPlaying) "Pause" else "Play") }

            Button(
                onClick = {
                    val now = player.currentPosition
                    if (cursor > 0) flatWords[cursor - 1].endMs = now
                    if (cursor < flatWords.size) {
                        flatWords[cursor].beginMs = now
                        cursor++
                    }
                },
                modifier = Modifier.weight(1f)
            ) { Text("STAMP WORD") }

            OutlinedButton(onClick = {
                if (cursor > 0) cursor--
            }) { Text("Undo") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    pendingExport = LyricExporter.toTtml(lines, maxWordMs.toLong())
                    exportLauncher.launch("synced.ttml")
                },
                modifier = Modifier.weight(1f)
            ) { Text("Export TTML") }

            OutlinedButton(
                onClick = {
                    pendingExport = LyricExporter.toEnhancedLrc(lines, maxWordMs.toLong())
                    exportLauncher.launch("synced.lrc")
                },
                modifier = Modifier.weight(1f)
            ) { Text("Export ELRC") }
        }
    }
}
