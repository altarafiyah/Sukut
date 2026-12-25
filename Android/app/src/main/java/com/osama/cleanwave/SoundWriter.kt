package com.osama.cleanwave

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.ParcelFileDescriptor
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

/**
 * Encodes 48 kHz stereo sound into an MP4 or WebM file, beside a copied picture when there is one.
 * [delay] frames are left out at the beginning, because the encoder puts as many of its own there.
 */
internal class SoundWriter(
    private val webm: Boolean, private val delay: Int, private val picture: Picture?,
    private val step: () -> Unit, private val at: (Long) -> Unit,
) {
    interface Picture {
        fun attach(muxer: MediaMuxer)
        fun copyUntil(muxer: MediaMuxer, timeUs: Long)
    }
    private val waiting = ArrayDeque<ShortArray>()
    private var offset = 0
    private var left = delay * 2

    private fun add(block: ShortArray) {
        val drop = minOf(left, block.size); left -= drop
        if (drop < block.size) waiting += if (drop == 0) block else block.copyOfRange(drop, block.size)
    }

    /** [next] hands over more sound each time it is called, and returns false at the end. */
    fun write(file: ParcelFileDescriptor, next: ((ShortArray) -> Unit) -> Boolean) {
        val mime = if (webm) MediaFormat.MIMETYPE_AUDIO_OPUS else MediaFormat.MIMETYPE_AUDIO_AAC
        val encoder = MediaCodec.createEncoderByType(mime)
        val muxer = try { MediaMuxer(file.fileDescriptor, if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4) }
            catch (e: Exception) { encoder.release(); throw FileProblem(R.string.file_save_failed, e) }
        var started = false; var closed = false
        try {
            encoder.configure(MediaFormat.createAudioFormat(mime, StreamRate.HZ, 2).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 16)
                if (!webm) setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            var queued = 0L; var ended = false; var sentEnd = false; var done = false; var track = -1; var first = -1L
            val info = MediaCodec.BufferInfo()
            while (!done) {
                step()
                while (!ended && waiting.size < 8) {
                    step()
                    // The length stays the same: what was left out at the beginning is silence at the end.
                    if (!next(::add)) { waiting += ShortArray(delay * 2 - left); left = 0; ended = true }
                }
                if (!sentEnd) {
                    while (waiting.isNotEmpty() && waiting.first().isEmpty()) waiting.removeFirst()
                    val index = encoder.dequeueInputBuffer(if (waiting.isEmpty()) 0 else 10_000)
                    if (index >= 0) {
                        if (waiting.isEmpty()) {
                            encoder.queueInputBuffer(index, 0, 0, StreamRate.us(queued), MediaCodec.BUFFER_FLAG_END_OF_STREAM); sentEnd = true
                        } else {
                            val buffer = encoder.getInputBuffer(index)!!.apply { clear(); order(ByteOrder.nativeOrder()) }.asShortBuffer()
                            val from = queued
                            while (waiting.isNotEmpty() && buffer.remaining() >= 2) {
                                val block = waiting.first(); val count = minOf(block.size - offset, buffer.remaining() and 1.inv())
                                buffer.put(block, offset, count); offset += count; queued += count / 2
                                if (offset == block.size) { waiting.removeFirst(); offset = 0 }
                            }
                            encoder.queueInputBuffer(index, 0, buffer.position() * 2, StreamRate.us(from), 0)
                        }
                    }
                }
                while (true) {
                    val index = encoder.dequeueOutputBuffer(info, if (sentEnd) 10_000 else 0)
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = muxer.addTrack(encoder.outputFormat)
                        picture?.attach(muxer)
                        muxer.start(); started = true
                        continue
                    }
                    if (index < 0) break
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        check(started)
                        // Some encoders give their first packet a later time. The sound begins with the picture.
                        if (first < 0) first = info.presentationTimeUs
                        val time = info.presentationTimeUs - first; info.presentationTimeUs = time
                        picture?.copyUntil(muxer, time)
                        put(muxer, track, encoder.getOutputBuffer(index)!!, info)
                        at(time)
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                    encoder.releaseOutputBuffer(index, false)
                    if (done) break
                }
            }
            if (!started) throw FileProblem(R.string.file_damaged)
            picture?.copyUntil(muxer, Long.MAX_VALUE)
            step()
            closed = true
            muxer.stop()
        } finally {
            if (started && !closed) runCatching { muxer.stop() }
            runCatching { muxer.release() }
            runCatching { encoder.stop() }; encoder.release()
        }
    }

    companion object {
        const val BIT_RATE = 192_000
        fun put(muxer: MediaMuxer, track: Int, data: ByteBuffer, info: MediaCodec.BufferInfo) = try { muxer.writeSampleData(track, data, info) }
            catch (e: IllegalStateException) { throw FileProblem(R.string.file_save_failed, e) }
    }
}

/**
 * An encoder puts a little silence before the sound, and a player would play everything that much
 * later than the picture. The amount differs between phones, so Sukut saves and reads back a short
 * noise once and measures it.
 */
internal object EncoderDelay {
    private val known = ConcurrentHashMap<Boolean, Int>()

    fun frames(context: Context, webm: Boolean): Int = known.getOrPut(webm) {
        runCatching { measure(context, webm) }.getOrNull() ?: if (webm) 0 else 2048  // what Android's own AAC encoder adds
    }

    private fun measure(context: Context, webm: Boolean): Int? {
        val file = File.createTempFile(FileSource.COPY, null, context.cacheDir)
        try {
            val noise = SoundMatch.noise(StreamRate.HZ / 2)
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use { to -> SoundWriter(webm, 0, null, {}, {}).write(to) { out -> out(noise); false } }
            val heard = ArrayList<Short>(noise.size + 8192)
            FilePcm(FileSource.own(context, file), 0, exact = false).use { sound -> while (true) { val block = sound.read() ?: break; for (v in block) heard += v } }
            return SoundMatch.later(noise, heard.toShortArray(), 9600, 4800)
        } finally { file.delete() }
    }
}
