package com.circleside.lyricsync

import java.util.Locale

data class WordStamp(
    val text: String,
    var beginMs: Long? = null,
    var endMs: Long? = null
)

data class LyricLine(
    val words: MutableList<WordStamp>
)

object LyricExporter {
    fun shiftAll(lines: List<LyricLine>, deltaMs: Long) {
        lines.forEach { line ->
            line.words.forEach { w ->
                w.beginMs = w.beginMs?.let { maxOf(0L, it + deltaMs) }
                w.endMs = w.endMs?.let { maxOf(0L, it + deltaMs) }
            }
        }
    }

    private fun buildClamped(lines: List<LyricLine>, maxWordMs: Long): List<LyricLine> {
        val copy = lines.map { line ->
            LyricLine(line.words.map { it.copy() }.toMutableList())
        }
        val all = copy.flatMap { it.words }
        for (i in all.indices) {
            val w = all[i]
            val start = w.beginMs ?: continue
            val nextStart = all.getOrNull(i + 1)?.beginMs
            val rawEnd = w.endMs ?: nextStart ?: (start + 600L)
            w.endMs = minOf(rawEnd, start + maxWordMs)
            if (nextStart != null && (w.endMs ?: 0L) > nextStart) {
                w.endMs = maxOf(start + 50L, nextStart - 20L)
            }
        }
        return copy
    }

    private fun fmtTtml(ms: Long): String {
        val totalSec = ms / 1000.0
        val min = (totalSec / 60).toInt()
        val sec = totalSec % 60
        return String.format(Locale.US, "%02d:%06.3f", min, sec)
    }

    private fun fmtLrc(ms: Long): String {
        val min = ms / 60000
        val sec = (ms % 60000) / 1000
        val cs = (ms % 1000) / 10
        return String.format(Locale.US, "%02d:%02d.%02d", min, sec, cs)
    }

    fun toTtml(lines: List<LyricLine>, maxWordMs: Long = 1400L): String {
        val clamped = buildClamped(lines, maxWordMs)
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" itunes:timing="Word">""")
        sb.appendLine("  <body>")
        sb.appendLine("    <div>")
        clamped.forEach { line ->
            val synced = line.words.filter { it.beginMs != null && it.endMs != null }
            if (synced.isEmpty()) return@forEach
            val lStart = fmtTtml(synced.first().beginMs!!)
            val lEnd = fmtTtml(synced.last().endMs!!)
            sb.append("""      <p begin="$lStart" end="$lEnd">""")
            synced.forEachIndexed { idx, w ->
                val space = if (idx < synced.lastIndex) " " else ""
                sb.append("""<span begin="${fmtTtml(w.beginMs!!)}" end="${fmtTtml(w.endMs!!)}">${escapeXml(w.text)}</span>$space""")
            }
            sb.appendLine("</p>")
        }
        sb.appendLine("    </div>")
        sb.appendLine("  </body>")
        sb.appendLine("</tt>")
        return sb.toString()
    }

    fun toEnhancedLrc(lines: List<LyricLine>, maxWordMs: Long = 1400L): String {
        val clamped = buildClamped(lines, maxWordMs)
        val sb = StringBuilder()
        clamped.forEach { line ->
            val synced = line.words.filter { it.beginMs != null }
            if (synced.isEmpty()) return@forEach
            sb.append("[${fmtLrc(synced.first().beginMs!!)}]")
            synced.forEach { w ->
                sb.append("<${fmtLrc(w.beginMs!!)}>${w.text} ")
            }
            sb.appendLine()
        }
        return sb.toString().trim()
    }

    private fun escapeXml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
