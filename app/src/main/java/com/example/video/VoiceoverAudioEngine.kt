package com.example.video

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.ai.PreferredLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.resume

enum class VoiceoverLanguageOption(val label: String) {
    AUTO("Auto Voice (Hindi / English)"),
    HINDI("Hindi (हिन्दी) Voice"),
    ENGLISH("English Voice"),
    OFF("Mute (No Voice)")
}

object VoiceoverAudioEngine {
    private const val TAG = "VoiceoverEngine"
    private var liveTts: TextToSpeech? = null

    fun speakPreview(context: Context, text: String, option: VoiceoverLanguageOption, fallbackLang: PreferredLanguage) {
        val clean = sanitizeForSpeech(text)
        if (clean.isBlank()) return
        stopPreview()
        val appCtx = context.applicationContext
        val targetLocale = resolveLocale(clean, option, fallbackLang)

        lateinit var engine: TextToSpeech
        engine = TextToSpeech(appCtx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = engine.setLanguage(targetLocale)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.language = Locale.US
                }
                engine.speak(clean.take(3800), TextToSpeech.QUEUE_FLUSH, null, "preview_${System.currentTimeMillis()}")
            }
        }
        liveTts = engine
    }

    fun stopPreview() {
        runCatching {
            liveTts?.stop()
            liveTts?.shutdown()
        }
        liveTts = null
    }

    fun resolveLocale(
        text: String,
        option: VoiceoverLanguageOption,
        fallbackLang: PreferredLanguage
    ): Locale = when (option) {
        VoiceoverLanguageOption.HINDI -> Locale.forLanguageTag("hi-IN")
        VoiceoverLanguageOption.ENGLISH -> Locale.US
        VoiceoverLanguageOption.AUTO, VoiceoverLanguageOption.OFF -> {
            val hasDevanagari = text.any { it in '\u0900'..'\u097F' }
            when {
                hasDevanagari || fallbackLang == PreferredLanguage.HINDI -> Locale.forLanguageTag("hi-IN")
                fallbackLang == PreferredLanguage.ENGLISH -> Locale.US
                else -> Locale.US
            }
        }
    }

    suspend fun synthesizeScriptToAacMp4(
        context: Context,
        scriptText: String,
        option: VoiceoverLanguageOption,
        fallbackLang: PreferredLanguage,
        maxDurationSeconds: Int
    ): File? = withContext(Dispatchers.IO) {
        if (option == VoiceoverLanguageOption.OFF) return@withContext null
        val clean = sanitizeForSpeech(scriptText)
        if (clean.isBlank()) return@withContext null

        val workDir = File(context.cacheDir, "videos").apply { mkdirs() }
        val wavFile = File(workDir, "tts_${System.currentTimeMillis()}.wav")
        val aacMp4File = File(workDir, "tts_aac_${System.currentTimeMillis()}.mp4")

        try {
            val locale = resolveLocale(clean, option, fallbackLang)
            val wavSuccess = withTimeoutOrNull(22_000L) {
                synthesizeToWavFile(context.applicationContext, clean, locale, wavFile)
            } ?: false

            if (!wavSuccess || !wavFile.exists() || wavFile.length() < 64L) {
                Log.w(TAG, "TTS WAV synthesis returned empty or unavailable on this device")
                return@withContext null
            }

            val encoded = encodeWavToAacMp4(wavFile, aacMp4File, maxDurationSeconds)
            if (encoded && aacMp4File.exists() && aacMp4File.length() > 0L) {
                aacMp4File
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Voiceover synthesis/encode failed cleanly", e)
            null
        } finally {
            runCatching { wavFile.delete() }
        }
    }

    private suspend fun synthesizeToWavFile(
        context: Context,
        text: String,
        locale: Locale,
        outFile: File
    ): Boolean = suspendCancellableCoroutine { cont ->
        var ttsInstance: TextToSpeech? = null
        val utteranceId = "svd_tts_${System.currentTimeMillis()}"

        ttsInstance = TextToSpeech(context) { initStatus ->
            if (initStatus != TextToSpeech.SUCCESS) {
                runCatching { ttsInstance?.shutdown() }
                if (cont.isActive) cont.resume(false)
                return@TextToSpeech
            }

            val engine = ttsInstance ?: run {
                if (cont.isActive) cont.resume(false)
                return@TextToSpeech
            }

            val langResult = engine.setLanguage(locale)
            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.language = Locale.US
            }

            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(uid: String?) {}
                override fun onDone(uid: String?) {
                    runCatching { engine.shutdown() }
                    if (cont.isActive) cont.resume(true)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(uid: String?) {
                    runCatching { engine.shutdown() }
                    if (cont.isActive) cont.resume(false)
                }

                override fun onError(uid: String?, errorCode: Int) {
                    runCatching { engine.shutdown() }
                    if (cont.isActive) cont.resume(false)
                }
            })

            val synthStatus = engine.synthesizeToFile(text.take(3600), null, outFile, utteranceId)
            if (synthStatus != TextToSpeech.SUCCESS) {
                runCatching { engine.shutdown() }
                if (cont.isActive) cont.resume(false)
            }
        }

        cont.invokeOnCancellation {
            runCatching {
                ttsInstance?.stop()
                ttsInstance?.shutdown()
            }
        }
    }

    private data class WavMeta(
        val sampleRate: Int,
        val channels: Int,
        val bitsPerSample: Int,
        val dataOffset: Long,
        val dataSize: Long
    )

    private fun parseWavHeader(file: File): WavMeta? {
        FileInputStream(file).use { fis ->
            val header = ByteArray(12)
            if (fis.read(header) != 12) return null
            if (String(header, 0, 4) != "RIFF" || String(header, 8, 4) != "WAVE") return null

            var sampleRate = 22050
            var channels = 1
            var bitsPerSample = 16
            var dataOffset = -1L
            var dataSize = 0L
            var offset = 12L
            val chunkHdr = ByteArray(8)

            while (fis.read(chunkHdr) == 8) {
                val id = String(chunkHdr, 0, 4)
                val size = ByteBuffer.wrap(chunkHdr, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                offset += 8L

                if (id == "fmt " && size >= 16L) {
                    val fmt = ByteArray(size.toInt().coerceAtMost(64))
                    val read = fis.read(fmt)
                    if (read >= 16) {
                        val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                        bb.short // audioFormat
                        channels = bb.short.toInt().coerceIn(1, 2)
                        sampleRate = bb.int.coerceIn(8000, 48000)
                        bb.int // byteRate
                        bb.short // blockAlign
                        bitsPerSample = bb.short.toInt().coerceAtLeast(8)
                    }
                    val remaining = size - read
                    if (remaining > 0) fis.skip(remaining)
                    offset += size
                } else if (id == "data") {
                    dataOffset = offset
                    dataSize = size
                    break
                } else {
                    fis.skip(size)
                    offset += size
                }
            }

            if (dataOffset < 0 || dataSize <= 0 || bitsPerSample != 16) return null
            return WavMeta(sampleRate, channels, bitsPerSample, dataOffset, dataSize)
        }
    }

    private fun encodeWavToAacMp4(wavFile: File, outMp4: File, maxDurationSeconds: Int): Boolean {
        val meta = parseWavHeader(wavFile) ?: return false
        val bytesPerSec = meta.sampleRate * meta.channels * 2L
        val maxDataBytes = (bytesPerSec * maxDurationSeconds.toLong()).coerceAtMost(meta.dataSize)
        if (maxDataBytes <= 0L) return false

        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, meta.sampleRate, meta.channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()

        if (outMp4.exists()) outMp4.delete()
        val muxer = MediaMuxer(outMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        var muxerStarted = false
        val bufInfo = MediaCodec.BufferInfo()

        FileInputStream(wavFile).use { fis ->
            fis.skip(meta.dataOffset)
            var bytesReadTotal = 0L
            var inputDone = false
            var outputDone = false
            val readChunk = ByteArray(4096)

            try {
                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)
                            val maxAllow = (maxDataBytes - bytesReadTotal).toInt().coerceIn(0, readChunk.size)
                            val read = if (maxAllow > 0 && inBuf != null) fis.read(readChunk, 0, minOf(maxAllow, inBuf.remaining())) else -1
                            if (read <= 0) {
                                val ptsUs = bytesReadTotal * 1_000_000L / bytesPerSec.coerceAtLeast(1L)
                                codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                inBuf!!.clear()
                                inBuf.put(readChunk, 0, read)
                                val ptsUs = bytesReadTotal * 1_000_000L / bytesPerSec.coerceAtLeast(1L)
                                bytesReadTotal += read
                                codec.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufInfo, 5_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                bufInfo.size = 0
                            }
                            if (bufInfo.size > 0 && muxerStarted && outBuf != null) {
                                outBuf.position(bufInfo.offset)
                                outBuf.limit(bufInfo.offset + bufInfo.size)
                                muxer.writeSampleData(trackIndex, outBuf, bufInfo)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
            } finally {
                runCatching { codec.stop(); codec.release() }
                if (muxerStarted) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
        }
        return muxerStarted
    }

    fun muxVideoAndAudioToMp4(videoFile: File, audioFile: File, outputFile: File): Boolean {
        if (!videoFile.exists() || !audioFile.exists()) return false
        val videoExt = MediaExtractor()
        val audioExt = MediaExtractor()
        if (outputFile.exists()) outputFile.delete()
        val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        try {
            videoExt.setDataSource(videoFile.absolutePath)
            audioExt.setDataSource(audioFile.absolutePath)

            var videoSrcTrack = -1
            var videoMuxTrack = -1
            for (i in 0 until videoExt.trackCount) {
                val fmt = videoExt.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                    videoSrcTrack = i
                    videoMuxTrack = muxer.addTrack(fmt)
                    videoExt.selectTrack(i)
                    break
                }
            }

            var audioSrcTrack = -1
            var audioMuxTrack = -1
            for (i in 0 until audioExt.trackCount) {
                val fmt = audioExt.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    audioSrcTrack = i
                    audioMuxTrack = muxer.addTrack(fmt)
                    audioExt.selectTrack(i)
                    break
                }
            }

            if (videoSrcTrack < 0 || audioSrcTrack < 0) return false
            muxer.start()

            val buffer = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()

            while (true) {
                val size = videoExt.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = videoExt.sampleTime
                info.flags = videoExt.sampleFlags
                muxer.writeSampleData(videoMuxTrack, buffer, info)
                videoExt.advance()
            }

            while (true) {
                val size = audioExt.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = audioExt.sampleTime
                info.flags = audioExt.sampleFlags
                muxer.writeSampleData(audioMuxTrack, buffer, info)
                audioExt.advance()
            }

            return true
        } catch (e: Exception) {
            Log.w(TAG, "Failed muxing video + audio", e)
            return false
        } finally {
            runCatching { videoExt.release() }
            runCatching { audioExt.release() }
            runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    private fun sanitizeForSpeech(raw: String): String =
        raw.replace(Regex("[*#`>_~\\[\\]]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}
