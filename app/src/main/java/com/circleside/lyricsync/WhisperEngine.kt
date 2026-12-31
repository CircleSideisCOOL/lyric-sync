package com.circleside.lyricsync

object WhisperEngine {
    init {
        System.loadLibrary("whisper_jni")
    }

    external fun transcribeWords(
        modelPath: String,
        pcmSamples: FloatArray,
        language: String,
        numThreads: Int
    ): String

    data class DetectedWord(val startMs: Long, val endMs: Long, val text: String)

    fun parseDetectedWords(raw: String): List<DetectedWord> {
        if (raw.startsWith("ERROR:")) error(raw.removePrefix("ERROR:"))
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val parts = line.split("|", limit = 3)
                if (parts.size < 3) null
                else DetectedWord(
                    parts[0].toLongOrNull() ?: 0L,
                    parts[1].toLongOrNull() ?: 0L,
                    parts[2]
                )
            }.toList()
    }

    private fun norm(s: String): String =
        s.lowercase().replace(Regex("[^a-z0-9]"), "")

    fun alignToLyrics(rawLyrics: String, detected: List<DetectedWord>): List<LyricLine> {
        val lines = rawLyrics.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { LyricLine(it.split(Regex("\\s+")).map { w -> WordStamp(w) }.toMutableList()) }

        val targetWords = lines.flatMap { it.words }
        if (targetWords.isEmpty() || detected.isEmpty()) return lines

        var detIdx = 0
        for (i in targetWords.indices) {
            val targetNorm = norm(targetWords[i].text)
            var matchedIdx = -1
            val searchEnd = minOf(detected.size, detIdx + 8)
            for (j in detIdx until searchEnd) {
                val dn = norm(detected[j].text)
                if (dn.isNotEmpty() && (dn == targetNorm || dn.contains(targetNorm) || targetNorm.contains(dn))) {
                    matchedIdx = j
                    break
                }
            }
            if (matchedIdx != -1) {
                targetWords[i].beginMs = detected[matchedIdx].startMs
                targetWords[i].endMs = detected[matchedIdx].endMs
                detIdx = matchedIdx + 1
            } else {
                // Proportional fallback for skipped/unclear words
                val estIdx = ((i.toFloat() / targetWords.size) * detected.size)
                    .toInt().coerceIn(0, detected.lastIndex)
                val d = detected[estIdx]
                val prevEnd = targetWords.getOrNull(i - 1)?.endMs ?: d.startMs
                targetWords[i].beginMs = maxOf(prevEnd, d.startMs)
                targetWords[i].endMs = maxOf(targetWords[i].beginMs!! + 180L, d.endMs)
            }
        }
        return lines
    }
}
