package com.circleside.lyricsync

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.roundToInt

object AudioDecoder {
    fun decodeTo16kMonoFloat(context: Context, uri: Uri): FloatArray {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)

        var trackIndex = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("audio/")) {
                trackIndex = i
                format = f
                break
            }
        }
        require(trackIndex >= 0 && format != null) { "No audio track found" }

        extractor.selectTrack(trackIndex)
        val mime = format.getString(MediaFormat.KEY_MIME)!!
        val srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()

        val monoSamples = ArrayList<Float>(srcRate * 180)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false

        while (!outputDone) {
            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx)!!
                    val read = extractor.readSampleData(buf, 0)
                    if (read < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }

            val outIdx = codec.dequeueOutputBuffer(info, 10_000)
            if (outIdx >= 0) {
                val outBuf = codec.getOutputBuffer(outIdx)!!
                outBuf.position(info.offset)
                outBuf.limit(info.offset + info.size)
                val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val totalShorts = shortBuf.remaining()
                var idx = 0
                while (idx + channels <= totalShorts) {
                    var sum = 0f
                    for (c in 0 until channels) {
                        sum += shortBuf.get(idx + c) / 32768f
                    }
                    monoSamples.add(sum / channels)
                    idx += channels
                }
                codec.releaseOutputBuffer(outIdx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    outputDone = true
                }
            }
        }

        codec.stop()
        codec.release()
        extractor.release()

        if (srcRate == 16000) return monoSamples.toFloatArray()

        val ratio = srcRate.toDouble() / 16000.0
        val outLen = (monoSamples.size / ratio).roundToInt()
        return FloatArray(outLen) { i ->
            val srcPos = (i * ratio).coerceIn(0.0, (monoSamples.size - 1).toDouble())
            val i0 = srcPos.toInt()
            val i1 = (i0 + 1).coerceAtMost(monoSamples.size - 1)
            val frac = (srcPos - i0).toFloat()
            monoSamples[i0] * (1f - frac) + monoSamples[i1] * frac
        }
    }
}
