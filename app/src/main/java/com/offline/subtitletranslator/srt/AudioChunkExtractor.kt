package com.offline.subtitletranslator.srt

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.roundToInt

class UnsupportedAudioCodecException(
    val mimeType: String,
    message: String
) : Exception(message)

data class ExtractedAudioChunk(
    val index: Int,
    val file: File,
    val startMs: Long,
    val durationMs: Long,
    val sampleCount: Int
)

object AudioChunkExtractor {

    const val TARGET_SAMPLE_RATE = 16_000
    private const val TIMEOUT_US = 15_000L

    val SUPPORTED_EXTENSIONS = setOf("mp4", "mkv", "mov", "webm", "m4v", "mp3", "m4a", "wav")

    fun isSupportedMediaFile(displayName: String, mimeType: String?): Boolean {
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in SUPPORTED_EXTENSIONS) return true
        if (mimeType == null) return false
        val mime = mimeType.lowercase(Locale.ROOT)
        return mime.startsWith("video/") || mime.startsWith("audio/") || mime == "application/x-matroska"
    }

    fun inspectMedia(context: Context, uri: Uri): SelectedMediaInfo {
        var displayName = "video.mp4"
        var sizeBytes = 0L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    displayName = cursor.getString(nameIdx)
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    sizeBytes = cursor.getLong(sizeIdx)
                }
            }
        }

        val mimeType = context.contentResolver.getType(uri).orEmpty()
        var durationMs = 0L
        runCatching {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(context, uri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            retriever.release()
        }

        val audioTracks = ArrayList<AudioTrackInfo>()
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val trackMime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (trackMime.startsWith("audio/")) {
                    val lang = if (format.containsKey(MediaFormat.KEY_LANGUAGE)) {
                        format.getString(MediaFormat.KEY_LANGUAGE)?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                    val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    } else {
                        2
                    }
                    val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    } else {
                        48_000
                    }
                    if (durationMs <= 0L && format.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    val codecShort = friendlyCodecName(trackMime)
                    val langLabel = lang?.let { " • $it" }.orEmpty()
                    val label = "مسار ${audioTracks.size + 1}$langLabel ($codecShort, ${channels}ch)"
                    audioTracks.add(
                        AudioTrackInfo(
                            trackIndex = i,
                            mime = trackMime,
                            language = lang,
                            channelCount = channels,
                            sampleRate = sampleRate,
                            label = label
                        )
                    )
                }
            }
        } finally {
            runCatching { extractor.release() }
        }

        if (audioTracks.isEmpty()) {
            throw IllegalStateException("لم يتم العثور على أي مسار صوتي داخل هذا الملف.")
        }

        val fingerprint = SrtCheckpointStore.computeFingerprint(displayName, sizeBytes, durationMs)
        return SelectedMediaInfo(
            uri = uri.toString(),
            displayName = displayName,
            sizeBytes = sizeBytes,
            durationMs = durationMs,
            mimeType = mimeType,
            audioTracks = audioTracks,
            selectedTrackIndex = audioTracks.first().trackIndex,
            fingerprint = fingerprint
        )
    }

    /**
     * Streams the selected audio track once via MediaExtractor + MediaCodec and splits directly
     * into lightweight 16kHz Mono 16-bit PCM chunks (60-120s each, ~2.8MB per 90s) with a 2s
     * rolling overlap buffer (64KB RAM) for whisper.cpp.
     */
    suspend fun extractAndSplitToPcmChunks(
        context: Context,
        uri: Uri,
        selectedTrackIndex: Int,
        chunkSeconds: Int,
        overlapSeconds: Int,
        totalDurationMs: Long,
        outputDir: File,
        onProgress: (Float, String) -> Unit
    ): List<ExtractedAudioChunk> {
        outputDir.mkdirs()
        outputDir.listFiles()?.forEach { it.delete() }

        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var pcmWriter: PcmChunkWriter? = null
        val chunks = ArrayList<ExtractedAudioChunk>()

        try {
            extractor.setDataSource(context, uri, null)
            if (selectedTrackIndex < 0 || selectedTrackIndex >= extractor.trackCount) {
                throw IllegalArgumentException("مسار الصوت المحدد غير صالح.")
            }

            val inputFormat = extractor.getTrackFormat(selectedTrackIndex)
            val inputMime = inputFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            if (!inputMime.startsWith("audio/")) {
                throw IllegalArgumentException("المسار المحدد ليس مساراً صوتياً.")
            }

            decoder = createAndConfigureDecoder(inputMime, inputFormat)
            decoder.start()
            extractor.selectTrack(selectedTrackIndex)

            val chunkDurationSamples = chunkSeconds.coerceIn(60, 120).toLong() * TARGET_SAMPLE_RATE
            val overlapSamples = overlapSeconds.coerceIn(0, 5) * TARGET_SAMPLE_RATE
            val overlapBuffer = ShortRingTail(overlapSamples)

            var srcSampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            } else {
                48_000
            }
            var srcChannels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                2
            }
            var srcIsFloatPcm = false
            val resampler = LinearMonoResampler(srcSampleRate, TARGET_SAMPLE_RATE)

            var chunkIndex = 0
            var chunkStartMs = 0L
            var totalOutSamples = 0L
            var chunkOutSamples = 0L

            fun openNextChunk(): PcmChunkWriter {
                val file = File(outputDir, "chunk_%04d.pcm".format(chunkIndex))
                return PcmChunkWriter(file)
            }

            pcmWriter = openNextChunk()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputEos = false
            var outputEos = false
            var lastReportedPct = -1

            while (!outputEos) {
                currentCoroutineContext().ensureActive()

                if (!inputEos) {
                    val inIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inBuf = decoder.getInputBuffer(inIndex)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(
                                inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputEos = true
                        } else {
                            val pts = extractor.sampleTime.coerceAtLeast(0L)
                            decoder.queueInputBuffer(inIndex, 0, sampleSize, pts, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIndex = decoder.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val fmt = decoder.outputFormat
                        if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                            resampler.updateRates(srcSampleRate, TARGET_SAMPLE_RATE)
                        }
                        if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                        srcIsFloatPcm = fmt.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            fmt.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }

                    outIndex >= 0 -> {
                        if (bufferInfo.size > 0 && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            val outBuf = decoder.getOutputBuffer(outIndex)!!
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)

                            val monoSrc = decodeToMonoShorts(outBuf, bufferInfo.size, srcChannels, srcIsFloatPcm)
                            val mono16k = resampler.process(monoSrc)

                            var offset = 0
                            while (offset < mono16k.size) {
                                val remainingInChunk = (chunkDurationSamples - chunkOutSamples).coerceAtLeast(0L)
                                val toWrite = minOf((mono16k.size - offset).toLong(), remainingInChunk).toInt()
                                if (toWrite > 0) {
                                    pcmWriter?.writeSamples(mono16k, offset, toWrite)
                                    overlapBuffer.append(mono16k, offset, toWrite)
                                    chunkOutSamples += toWrite
                                    totalOutSamples += toWrite
                                    offset += toWrite
                                }

                                if (chunkOutSamples >= chunkDurationSamples) {
                                    val durationMs = chunkOutSamples * 1000L / TARGET_SAMPLE_RATE
                                    val finishedFile = pcmWriter!!.finishAndClose()
                                    chunks.add(
                                        ExtractedAudioChunk(
                                            index = chunkIndex,
                                            file = finishedFile,
                                            startMs = chunkStartMs,
                                            durationMs = durationMs,
                                            sampleCount = chunkOutSamples.toInt()
                                        )
                                    )

                                    chunkIndex++
                                    val tail = overlapBuffer.snapshot()
                                    val overlapMs = tail.size * 1000L / TARGET_SAMPLE_RATE
                                    chunkStartMs = ((totalOutSamples * 1000L / TARGET_SAMPLE_RATE) - overlapMs)
                                        .coerceAtLeast(0L)
                                    pcmWriter = openNextChunk()
                                    chunkOutSamples = 0L
                                    if (tail.isNotEmpty()) {
                                        pcmWriter!!.writeSamples(tail, 0, tail.size)
                                        chunkOutSamples += tail.size
                                    }
                                }
                            }

                            if (totalDurationMs > 0L) {
                                val currentMs = totalOutSamples * 1000L / TARGET_SAMPLE_RATE
                                val pct = ((currentMs.toFloat() / totalDurationMs.toFloat()) * 100f)
                                    .roundToInt().coerceIn(0, 99)
                                if (pct != lastReportedPct) {
                                    lastReportedPct = pct
                                    onProgress(
                                        pct / 100f,
                                        "جارٍ استخراج الصوت (PCM 16kHz): $pct% (${chunks.size + 1} أجزاء)"
                                    )
                                }
                            }
                        }

                        decoder.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputEos = true
                        }
                    }
                }
            }

            if (pcmWriter != null) {
                if (chunkOutSamples > 1600L || chunks.isEmpty()) {
                    val durationMs = chunkOutSamples * 1000L / TARGET_SAMPLE_RATE
                    val finishedFile = pcmWriter!!.finishAndClose()
                    chunks.add(
                        ExtractedAudioChunk(
                            index = chunkIndex,
                            file = finishedFile,
                            startMs = chunkStartMs,
                            durationMs = durationMs,
                            sampleCount = chunkOutSamples.toInt()
                        )
                    )
                } else {
                    pcmWriter!!.abortAndDelete()
                }
                pcmWriter = null
            }

            onProgress(1f, "اكتمل تجهيز ${chunks.size} أجزاء صوتية محلية.")
            return chunks
        } catch (e: Exception) {
            pcmWriter?.abortAndDelete()
            outputDir.deleteRecursively()
            throw e
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Loads a single 16-bit LE mono PCM chunk file into normalized FloatArray [-1.0, 1.0] for whisper.cpp.
     */
    fun readPcmChunkAsFloatArray(file: File): FloatArray {
        val totalBytes = file.length().toInt()
        val sampleCount = totalBytes / 2
        val floats = FloatArray(sampleCount)
        val raw = ByteArray(minOf(totalBytes, 64 * 1024).coerceAtLeast(2))
        var outIdx = 0

        FileInputStream(file).use { fis ->
            while (outIdx < sampleCount) {
                val read = fis.read(raw)
                if (read <= 0) break
                val pairs = read / 2
                for (i in 0 until pairs) {
                    val lo = raw[i * 2].toInt() and 0xFF
                    val hi = raw[i * 2 + 1].toInt()
                    val sample = ((hi shl 8) or lo).toShort()
                    if (outIdx < sampleCount) {
                        floats[outIdx++] = sample / 32768.0f
                    }
                }
            }
        }
        return if (outIdx == sampleCount) floats else floats.copyOf(outIdx)
    }

    private fun createAndConfigureDecoder(mime: String, format: MediaFormat): MediaCodec {
        val friendly = friendlyCodecName(mime)
        if (mime.contains("ac3", true) || mime.contains("eac3", true) ||
            mime.contains("dts", true) || mime.contains("truehd", true) ||
            mime.contains("mlp", true)
        ) {
            val attempt = runCatching {
                val c = MediaCodec.createDecoderByType(mime)
                c.configure(format, null, null, 0)
                c
            }
            return attempt.getOrElse {
                throw UnsupportedAudioCodecException(
                    mime,
                    "ترميز الصوت ($friendly) غير مدعوم من مفكك النظام على هذا الهاتف. يرجى تحويل مسار الصوت إلى AAC/MP4 ثم إعادة المحاولة."
                )
            }
        }

        return try {
            val c = MediaCodec.createDecoderByType(mime)
            c.configure(format, null, null, 0)
            c
        } catch (_: Exception) {
            throw UnsupportedAudioCodecException(
                mime,
                "تعذر فك ترميز الصوت ($friendly / $mime) على هذا الجهاز. يُنصح بتحويل الملف إلى صيغة AAC/MP4."
            )
        }
    }

    private fun friendlyCodecName(mime: String): String {
        val lower = mime.lowercase(Locale.ROOT)
        return when {
            "eac3" in lower || "ec-3" in lower -> "E-AC3 / Dolby Digital+"
            "ac3" in lower || "ac-3" in lower -> "AC3 / Dolby Digital"
            "dts" in lower -> "DTS"
            "truehd" in lower -> "TrueHD"
            "mp4a" in lower || "aac" in lower -> "AAC"
            "mpeg" in lower -> "MP3"
            "opus" in lower -> "Opus"
            "vorbis" in lower -> "Vorbis"
            "flac" in lower -> "FLAC"
            "raw" in lower -> "PCM"
            else -> mime.substringAfter('/')
        }
    }

    private fun decodeToMonoShorts(
        buf: ByteBuffer,
        sizeBytes: Int,
        channels: Int,
        isFloat: Boolean
    ): ShortArray {
        val ch = channels.coerceAtLeast(1)
        val working = buf.order(ByteOrder.LITTLE_ENDIAN)
        return if (isFloat) {
            val frameCount = (sizeBytes / 4) / ch
            val out = ShortArray(frameCount)
            for (f in 0 until frameCount) {
                var sum = 0f
                for (c in 0 until ch) sum += working.float
                out[f] = ((sum / ch).coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
            }
            out
        } else {
            val frameCount = (sizeBytes / 2) / ch
            val out = ShortArray(frameCount)
            for (f in 0 until frameCount) {
                var sum = 0
                for (c in 0 until ch) sum += working.short.toInt()
                out[f] = (sum / ch).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            out
        }
    }

    private class LinearMonoResampler(srcRate: Int, dstRate: Int) {
        private var ratio: Double = srcRate.toDouble() / dstRate.toDouble()
        private var dst = dstRate
        private var position: Double = 0.0
        private var lastSample: Short = 0

        fun updateRates(newSrcRate: Int, newDstRate: Int) {
            dst = newDstRate
            ratio = newSrcRate.toDouble() / dst.toDouble()
            position = 0.0
        }

        fun process(input: ShortArray): ShortArray {
            if (input.isEmpty()) return input
            if (ratio == 1.0) {
                lastSample = input.last()
                return input
            }
            val estimatedOut = ((input.size / ratio) + 4).toInt().coerceAtLeast(1)
            val out = ShortArray(estimatedOut)
            var outCount = 0

            while (position < input.size.toDouble()) {
                val idx = position.toInt()
                val frac = position - idx
                val s0 = if (idx == 0) lastSample.toDouble() else input[idx - 1].toDouble()
                val s1 = input[idx].toDouble()
                val interp = s0 + (s1 - s0) * frac
                if (outCount >= out.size) break
                out[outCount++] = interp.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                position += ratio
            }

            position -= input.size.toDouble()
            if (position < 0.0) position = 0.0
            lastSample = input.last()
            return if (outCount == out.size) out else out.copyOf(outCount)
        }
    }

    private class ShortRingTail(private val capacity: Int) {
        private val data = ShortArray(capacity.coerceAtLeast(1))
        private var writeIdx = 0
        private var filled = 0

        fun append(samples: ShortArray, offset: Int, count: Int) {
            if (capacity <= 0 || count <= 0) return
            for (i in 0 until count) {
                data[writeIdx] = samples[offset + i]
                writeIdx = (writeIdx + 1) % capacity
                if (filled < capacity) filled++
            }
        }

        fun snapshot(): ShortArray {
            if (capacity <= 0 || filled == 0) return ShortArray(0)
            val out = ShortArray(filled)
            val start = if (filled < capacity) 0 else writeIdx
            for (i in 0 until filled) {
                out[i] = data[(start + i) % capacity]
            }
            return out
        }
    }

    private class PcmChunkWriter(private val file: File) {
        private val out = BufferedOutputStream(FileOutputStream(file), 32 * 1024)
        private var byteBuf = ByteArray(16 * 1024)

        fun writeSamples(samples: ShortArray, offset: Int, count: Int) {
            val needed = count * 2
            if (byteBuf.size < needed) {
                byteBuf = ByteArray(needed)
            }
            for (i in 0 until count) {
                val s = samples[offset + i].toInt()
                byteBuf[i * 2] = (s and 0xFF).toByte()
                byteBuf[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
            }
            out.write(byteBuf, 0, needed)
        }

        fun finishAndClose(): File {
            out.flush()
            out.close()
            return file
        }

        fun abortAndDelete() {
            runCatching { out.close() }
            runCatching { file.delete() }
        }
    }
}
