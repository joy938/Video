package com.joy.video

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object AudioExtractor {

    fun extractToMusic(ctx: Context, videoUri: Uri, rawTitle: String): String? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(ctx, videoUri, null)
            var audioTrack = -1
            var audioFmt: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    audioFmt = fmt
                    break
                }
            }
            if (audioTrack < 0 || audioFmt == null) return null

            val mime = audioFmt.getString(MediaFormat.KEY_MIME) ?: ""
            val tmpFile = File(ctx.cacheDir, "v2a_${System.currentTimeMillis()}.tmp")

            val extAndMime: Pair<String, String> = when {
                mime == MediaFormat.MIMETYPE_AUDIO_AAC || mime == "audio/mp4a-latm" -> {
                    extractM4a(extractor, audioTrack, audioFmt, tmpFile)
                    "m4a" to "audio/mp4"
                }
                mime == MediaFormat.MIMETYPE_AUDIO_MPEG || mime == "audio/mpeg" -> {
                    extractMp3(extractor, audioTrack, tmpFile)
                    "mp3" to "audio/mpeg"
                }
                else -> {
                    extractToWav(extractor, audioTrack, audioFmt, tmpFile)
                    "wav" to "audio/wav"
                }
            }

            if (!tmpFile.exists() || tmpFile.length() < 128L) {
                tmpFile.delete()
                return null
            }

            val baseName = rawTitle.substringBeforeLast(".")
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .take(60)
                .ifBlank { "VideoAudio" }
            val fileName = "$baseName.${extAndMime.first}"

            val cv = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.TITLE, baseName)
                put(MediaStore.Audio.Media.MIME_TYPE, extAndMime.second)
                put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC)
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }

            val cr = ctx.contentResolver
            val outUri = cr.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cv) ?: run {
                tmpFile.delete()
                return null
            }
            cr.openOutputStream(outUri)?.use { out ->
                tmpFile.inputStream().use { inp -> inp.copyTo(out) }
            }
            tmpFile.delete()
            cr.update(outUri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            return fileName
        } catch (_: Exception) {
            return null
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private fun extractM4a(extractor: MediaExtractor, trackIdx: Int, fmt: MediaFormat, outFile: File) {
        extractor.selectTrack(trackIdx)
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val dst = muxer.addTrack(fmt)
        muxer.start()
        val maxBuf = if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(65536)
        } else 262144
        val buf = ByteBuffer.allocate(maxBuf)
        val info = MediaCodec.BufferInfo()
        try {
            while (true) {
                val sz = extractor.readSampleData(buf, 0)
                if (sz < 0) break
                info.offset = 0
                info.size = sz
                info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                info.flags = extractor.sampleFlags
                muxer.writeSampleData(dst, buf, info)
                if (!extractor.advance()) break
            }
        } finally {
            try { muxer.stop() } catch (_: Exception) {}
            try { muxer.release() } catch (_: Exception) {}
        }
    }

    private fun extractMp3(extractor: MediaExtractor, trackIdx: Int, outFile: File) {
        extractor.selectTrack(trackIdx)
        val buf = ByteBuffer.allocate(65536)
        val arr = ByteArray(65536)
        FileOutputStream(outFile).use { fos ->
            while (true) {
                val sz = extractor.readSampleData(buf, 0)
                if (sz < 0) break
                buf.position(0)
                buf.get(arr, 0, sz)
                fos.write(arr, 0, sz)
                if (!extractor.advance()) break
            }
        }
    }

    private fun extractToWav(extractor: MediaExtractor, trackIdx: Int, fmt: MediaFormat, outFile: File) {
        extractor.selectTrack(trackIdx)
        val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return
        var sampleRate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
        var channels = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
        val pcmTmp = File(outFile.parentFile, outFile.name + ".pcm")
        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(fmt, null, null, 0)
        codec.start()

        val info = MediaCodec.BufferInfo()
        var inDone = false
        var outDone = false
        var totalPcm = 0L

        FileOutputStream(pcmTmp).use { pcmOut ->
            while (!outDone) {
                if (!inDone) {
                    val inIdx = codec.dequeueInputBuffer(10000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sz = extractor.readSampleData(inBuf, 0)
                        if (sz < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sz, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10000)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        val chunk = ByteArray(info.size)
                        outBuf.position(info.offset)
                        outBuf.get(chunk)
                        pcmOut.write(chunk)
                        totalPcm += chunk.size
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val outFmt = codec.outputFormat
                    if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            }
        }
        try { codec.stop() } catch (_: Exception) {}
        try { codec.release() } catch (_: Exception) {}

        FileOutputStream(outFile).use { wavOut ->
            writeWavHeader(wavOut, totalPcm, sampleRate, channels)
            pcmTmp.inputStream().use { it.copyTo(wavOut) }
        }
        pcmTmp.delete()
    }

    private fun writeWavHeader(out: OutputStream, pcmLen: Long, sampleRate: Int, channels: Int) {
        val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put("RIFF".toByteArray())
        hdr.putInt((pcmLen + 36).toInt())
        hdr.put("WAVE".toByteArray())
        hdr.put("fmt ".toByteArray())
        hdr.putInt(16)
        hdr.putShort(1.toShort())
        hdr.putShort(channels.toShort())
        hdr.putInt(sampleRate)
        hdr.putInt(sampleRate * channels * 2)
        hdr.putShort((channels * 2).toShort())
        hdr.putShort(16.toShort())
        hdr.put("data".toByteArray())
        hdr.putInt(pcmLen.toInt())
        out.write(hdr.array())
    }
}
