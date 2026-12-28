package com.offline.subtitletranslator.srt

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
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
    val durationMs: Long
)

object AudioChunkExtractor {

    private const val TARGET_SAMPLE_RATE = 16_000
    private const val TARGET_CHANNELS = 1
    private const val TARGET_BITRATE_BPS = 40_000 // ~1.5 MB per 5 min chunk (lightweight AAC)
    private const val OUTPUT_MIME = MediaFormat.MIMETYPE_AUDIO_AAC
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
     * Streams the selected audio track once, resamples & downmixes to 16kHz Mono PCM,
     * encodes to lightweight AAC-LC 40kbps (.m4a), and splits sequentially into chunks
     * with an exact rolling overlap buffer (64 KB RAM for 2s overlap).
     */
    suspend fun extractAndSplitToChunks(
        context: Context,
        uri: Uri,
        selectedTrackIndex: Int,
        chunkMinutes: Int,
        overlapSeconds: Int,
        totalDurationMs: Long,
        outputDir: File,
        onProgress: (Float, String) -> Unit
    ): List<ExtractedAudioChunk> {
        outputDir.mkdirs()
        // Clean stale files in this job's chunk dir before fresh extraction
        outputDir.listFiles()?.forEach { it.delete() }

        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var chunkWriter: AacChunkWriter? = null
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

            val chunkDurationSamples = chunkMinutes.coerceIn(2, 10) * 60L * TARGET_SAMPLE_RATE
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

            fun openNextChunk(startMs: Long): AacChunkWriter {
                val file = File(outputDir, "chunk_%04d.m4a".format(chunkIndex))
                val writer = AacChunkWriter(file, TARGET_SAMPLE_RATE, TARGET_CHANNELS, TARGET_BITRATE_BPS)
                writer.start()
                return writer
            }

            chunkWriter = openNextChunk(0L)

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
                                    chunkWriter?.writeSamples(mono16k, offset, toWrite)
                                    overlapBuffer.append(mono16k, offset, toWrite)
                                    chunkOutSamples += toWrite
                                    totalOutSamples += toWrite
                                    offset += toWrite
                                }

                                if (chunkOutSamples >= chunkDurationSamples) {
                                    val durationMs = chunkOutSamples * 1000L / TARGET_SAMPLE_RATE
                                    val finishedFile = chunkWriter!!.finishAndClose()
                                    chunks.add(
                                        ExtractedAudioChunk(
                                            index = chunkIndex,
                                            file = finishedFile,
                                            startMs = chunkStartMs,
                                            durationMs = durationMs
                                        )
                                    )

                                    chunkIndex++
                                    val tail = overlapBuffer.snapshot()
                                    val overlapMs = tail.size * 1000L / TARGET_SAMPLE_RATE
                                    chunkStartMs = ((totalOutSamples * 1000L / TARGET_SAMPLE_RATE) - overlapMs)
                                        .coerceAtLeast(0L)
                                    chunkWriter = openNextChunk(chunkStartMs)
                                    chunkOutSamples = 0L
                                    if (tail.isNotEmpty()) {
                                        chunkWriter!!.writeSamples(tail, 0, tail.size)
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
                                        "جارٍ استخراج وضغط الصوت: $pct% (${chunks.size + 1} أجزاء)"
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

            // Finalize last chunk if it contains meaningful audio
            if (chunkWriter != null) {
                if (chunkOutSamples > 1600L || chunks.isEmpty()) { // > 100ms
                    val durationMs = chunkOutSamples * 1000L / TARGET_SAMPLE_RATE
                    val finishedFile = chunkWriter!!.finishAndClose()
                    chunks.add(
                        ExtractedAudioChunk(
                            index = chunkIndex,
                            file = finishedFile,
                            startMs = chunkStartMs,
                            durationMs = durationMs
                        )
                    )
                } else {
                    chunkWriter!!.abortAndDelete()
                }
                chunkWriter = null
            }

            onProgress(1f, "اكتمل تجهيز ${chunks.size} أجزاء صوتية مضغوطة.")
            return chunks
        } catch (e: UnsupportedAudioCodecException) {
            chunkWriter?.abortAndDelete()
            outputDir.deleteRecursively()
            throw e
        } catch (e: Exception) {
            chunkWriter?.abortAndDelete()
            outputDir.deleteRecursively()
            throw e
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun createAndConfigureDecoder(mime: String, format: MediaFormat): MediaCodec {
        val friendly = friendlyCodecName(mime)
        if (mime.contains("ac3", true) || mime.contains("eac3", true) ||
            mime.contains("dts", true) || mime.contains("truehd", true) ||
            mime.contains("mlp", true)
        ) {
            // Try system decoder first in case device has licensed codec; report clearly if missing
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
        } catch (e: Exception) {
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
            val floatCount = sizeBytes / 4
            val frameCount = floatCount / ch
            val out = ShortArray(frameCount)
            for (f in 0 until frameCount) {
                var sum = 0f
                for (c in 0 until ch) {
                    sum += working.float
                }
                val avg = (sum / ch).coerceIn(-1f, 1f)
                out[f] = (avg * 32767f).roundToInt().toShort()
            }
            out
        } else {
            val shortCount = sizeBytes / 2
            val frameCount = shortCount / ch
            val out = ShortArray(frameCount)
            for (f in 0 until frameCount) {
                var sum = 0
                for (c in 0 until ch) {
                    sum += working.short.toInt()
                }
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

    private class AacChunkWriter(
        private val file: File,
        private val sampleRate: Int,
        private val channels: Int,
        private val bitrateBps: Int
    ) {
        private var encoder: MediaCodec? = null
        private var muxer: MediaMuxer? = null
        private var muxerStarted = false
        private var audioTrackIndex = -1
        private var samplesEncoded = 0L
        private val info = MediaCodec.BufferInfo()

        fun start() {
            val format = MediaFormat.createAudioFormat(OUTPUT_MIME, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
            }
            val enc = MediaCodec.createEncoderByType(OUTPUT_MIME)
            enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            encoder = enc
            muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }

        fun writeSamples(samples: ShortArray, offset: Int, count: Int) {
            val enc = encoder ?: return
            var pos = offset
            val end = offset + count
            while (pos < end) {
                val inIdx = enc.dequeueInputBuffer(TIMEOUT_US)
                if (inIdx >= 0) {
                    val inBuf = enc.getInputBuffer(inIdx)!!
                    inBuf.clear()
                    inBuf.order(ByteOrder.LITTLE_ENDIAN)
                    val maxShorts = inBuf.remaining() / 2
                    val toCopy = minOf(end - pos, maxShorts)
                    for (i in 0 until toCopy) {
                        inBuf.putShort(samples[pos + i])
                    }
                    val ptsUs = samplesEncoded * 1_000_000L / sampleRate
                    enc.queueInputBuffer(inIdx, 0, toCopy * 2, ptsUs, 0)
                    samplesEncoded += toCopy
                    pos += toCopy
                }
                drain(endOfStream = false)
            }
        }

        fun finishAndClose(): File {
            val enc = encoder ?: return file
            // Queue EOS
            var eosQueued = false
            var attempts = 0
            while (!eosQueued && attempts < 20) {
                val inIdx = enc.dequeueInputBuffer(TIMEOUT_US)
                if (inIdx >= 0) {
                    val ptsUs = samplesEncoded * 1_000_000L / sampleRate
                    enc.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    eosQueued = true
                } else {
                    drain(endOfStream = false)
                    attempts++
                }
            }
            drain(endOfStream = true)
            closeResources()
            return file
        }

        fun abortAndDelete() {
            closeResources()
            runCatching { file.delete() }
        }

        private fun drain(endOfStream: Boolean) {
            val enc = encoder ?: return
            val mux = muxer ?: return
            var tries = 0
            while (true) {
                val outIdx = enc.dequeueOutputBuffer(info, if (endOfStream) TIMEOUT_US else 0L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream || ++tries > 50) return
                    }

                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            audioTrackIndex = mux.addTrack(enc.outputFormat)
                            mux.start()
                            muxerStarted = true
                        }
                    }

                    outIdx >= 0 -> {
                        val outBuf = enc.getOutputBuffer(outIdx)!!
                        if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            info.size = 0
                        }
                        if (info.size > 0 && muxerStarted) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            mux.writeSampleData(audioTrackIndex, outBuf, info)
                        }
                        enc.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                    }
                }
            }
        }

        private fun closeResources() {
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            encoder = null
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
            muxer = null
            muxerStarted = false
        }
    }
}
