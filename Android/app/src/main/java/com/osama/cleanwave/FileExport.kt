package com.osama.cleanwave

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.system.ErrnoException
import android.system.Os
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.coroutines.cancellation.CancellationException

/** The part of the recording to save. The picture can only be cut at certain frames, so [startUs] may move back. */
internal class FileRange(val startUs: Long, val endUs: Long) {
    val lengthUs get() = endUs - startUs
}

/**
 * Saves a filtered copy. The picture is copied as it is; only the sound is replaced. The copy is
 * written to the place the user chose, and removed again if saving stops for any reason.
 */
internal class FileExport(
    private val context: Context, private val source: FileSource, private val mix: FileMix,
    range: FileRange, private val withVideo: Boolean,
) {
    @Volatile var cancelled = false
    @Volatile var progress = 0f; private set
    private val video = source.video.takeIf { withVideo && source.videoExtension != null }
    private val webm = video != null && source.videoExtension == "webm"
    private val range = if (video != null) FileRange(source.videoCut(range.startUs), range.endUs) else range

    fun save(target: Uri) {
        val resolver = context.contentResolver
        val file = try { resolver.openFileDescriptor(target, "rw") }
            catch (e: SecurityException) { throw FileProblem(R.string.file_save_failed, e) }
            catch (e: IOException) { throw FileProblem(R.string.file_save_failed, e) }
            catch (e: RuntimeException) { null }
        var finished = false
        // A file that already has content belongs to the user until the new copy is complete.
        var fresh = false
        running.incrementAndGet()
        try {
            if (file != null) {
                val stat = Os.fstat(file.fileDescriptor)
                source.open().use {
                    val original = Os.fstat(it.fileDescriptor)
                    if (target == source.uri || stat.st_ino == original.st_ino && stat.st_dev == original.st_dev) throw FileProblem(R.string.file_same_name)
                }
                fresh = stat.st_size == 0L
            }
            if (fresh) remember(target)
            if (file != null && fresh && FileSource.seekable(file)) {
                if (room(file) < expectedBytes()) throw FileProblem(R.string.file_no_space)
                write(file)
            } else {
                if (context.cacheDir.usableSpace < expectedBytes()) throw FileProblem(R.string.file_no_space)
                val temporary = File.createTempFile(COPY, null, context.cacheDir)
                try {
                    ParcelFileDescriptor.open(temporary, ParcelFileDescriptor.MODE_READ_WRITE).use { write(it) }
                    copy(temporary, target)
                } finally { temporary.delete() }
            }
            finished = true
        } catch (e: ErrnoException) { throw FileProblem(R.string.file_save_failed, e) }
        finally {
            runCatching { file?.close() }
            if (!finished && fresh) runCatching { DocumentsContract.deleteDocument(resolver, target) }
            if (fresh) forget(context, target)
            running.decrementAndGet()
        }
    }

    /** Only a file this export created is remembered, so nothing else can ever be removed. */
    private fun remember(target: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(target, WRITE) }
        notes(context).edit().putString(UNFINISHED, target.toString()).commit()
    }

    private fun copy(from: File, target: Uri) {
        try {
            (context.contentResolver.openOutputStream(target, "wt") ?: throw FileProblem(R.string.file_save_failed)).use { out ->
                from.inputStream().use { input ->
                    val buffer = ByteArray(1 shl 17)
                    while (true) { stopIfCancelled(); val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
                }
            }
        } catch (e: IOException) { throw FileProblem(if (noSpace(e)) R.string.file_no_space else R.string.file_save_failed, e) }
    }

    private fun room(file: ParcelFileDescriptor) = try { Os.fstatvfs(file.fileDescriptor).let { it.f_bavail * it.f_frsize } } catch (_: ErrnoException) { Long.MAX_VALUE }
    private fun noSpace(e: Throwable) = generateSequence(e) { it.cause }.any { (it as? ErrnoException)?.errno == android.system.OsConstants.ENOSPC }

    /** Sound at its bit rate plus the matching share of the original file, with some room to spare. */
    private fun expectedBytes(): Long {
        val sound = range.lengthUs / 1_000_000 * SoundWriter.BIT_RATE / 8
        val picture = if (video == null) 0 else (source.open().use { it.statSize }.coerceAtLeast(0) * (range.lengthUs.toDouble() / source.durationUs)).toLong()
        return sound + picture + SPARE
    }

    private fun stopIfCancelled() { if (cancelled || Thread.interrupted()) throw CancellationException("cancelled") }

    private fun write(file: ParcelFileDescriptor) {
        val delay = EncoderDelay.frames(context, webm)
        val cleaner = MusicRemovalProcessor.benchmark(context)
        val picture = try { video?.let { VideoCopy(it) } } catch (e: Exception) { cleaner.close(); throw e }
        try {
            FilePcm(source, range.startUs, exact = true).use { sound ->
                val filter = FileFilter(cleaner).apply { setMix(mix) }
                val total = StreamRate.frames(range.lengthUs); var taken = 0L
                SoundWriter(webm, delay, picture, ::stopIfCancelled) { progress = (it.toFloat() / range.lengthUs).coerceIn(progress, .99f) }.write(file) { out ->
                    val block = sound.read()
                    if (block == null || taken + block.size / 2 >= total) {
                        if (block != null) filter.push(block.copyOf(((total - taken) * 2).toInt())) { out(it.filtered) }
                        filter.finish { out(it.filtered) }; false
                    } else { if (block.isNotEmpty()) { taken += block.size / 2; filter.push(block) { out(it.filtered) } }; true }
                }
            }
            Os.fsync(file.fileDescriptor)
            progress = 1f
        } catch (e: FileProblem) { throw e }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { throw FileProblem(if (room(file) < SPARE / 4 || noSpace(e)) R.string.file_no_space else R.string.file_save_failed, e) }
        finally { picture?.close(); cleaner.close() }
    }

    /** Copies the encoded picture without changing it. */
    private inner class VideoCopy(private val track: FileSource.Video) : SoundWriter.Picture, AutoCloseable {
        private val extractor: MediaExtractor = source.extractor()
        private var output = -1
        private var buffer = ByteBuffer.allocateDirect(1 shl 20)
        private val info = MediaCodec.BufferInfo()
        private var ended = false
        // Frames are stored in decoding order: a frame after the end may be needed by one before it.
        private val held = ArrayDeque<Pair<ByteBuffer, MediaCodec.BufferInfo>>()

        init {
            extractor.selectTrack(track.index)
            if (range.startUs > 0) extractor.seekTo(range.startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        }
        override fun attach(muxer: MediaMuxer) { muxer.setOrientationHint((track.rotation % 360 + 360) % 360); output = muxer.addTrack(track.format) }

        override fun copyUntil(muxer: MediaMuxer, timeUs: Long) {
            while (!ended) {
                stopIfCancelled()
                val time = extractor.sampleTime
                if (time < 0 || time >= range.endUs + 1_000_000) { ended = true; break }
                if (time - range.startUs > timeUs) break
                val size = extractor.sampleSize
                if (size > buffer.capacity()) buffer = ByteBuffer.allocateDirect((size + size / 4).toInt())
                buffer.clear()
                val read = extractor.readSampleData(buffer, 0)
                if (read < 0) { ended = true; break }
                val key = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) throw FileProblem(R.string.file_protected)
                info.set(0, read, time - range.startUs, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                extractor.advance()
                // Leading frames of an open group belong to the picture before the cut.
                if (time < range.startUs) continue
                if (time >= range.endUs) {
                    if (key) { ended = true; break }
                    val data = ByteBuffer.allocateDirect(read).apply { buffer.position(0); buffer.limit(read); put(buffer); flip() }
                    held += data to MediaCodec.BufferInfo().apply { set(0, read, info.presentationTimeUs, info.flags) }
                    continue
                }
                while (held.isNotEmpty()) held.removeFirst().let { SoundWriter.put(muxer, output, it.first, it.second) }
                SoundWriter.put(muxer, output, buffer, info)
            }
        }
        override fun close() = extractor.release()
    }

    companion object {
        const val SPARE = 24L shl 20
        private const val COPY = "filter-save-"
        private const val UNFINISHED = "unfinished"
        private val running = java.util.concurrent.atomic.AtomicInteger()
        private fun notes(context: Context) = context.getSharedPreferences("file_filter", Context.MODE_PRIVATE)
        private fun forget(context: Context, target: Uri) {
            notes(context).edit().remove(UNFINISHED).apply()
            runCatching { context.contentResolver.releasePersistableUriPermission(target, WRITE) }
        }
        private const val WRITE = android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        /** Removes what is left when Android closed the app in the middle of saving. */
        fun cleanUp(context: Context) {
            FileSource.cleanUp(context)
            if (running.get() > 0) return
            context.cacheDir.listFiles { file -> file.name.startsWith(COPY) }?.forEach { it.delete() }
            val left = notes(context).getString(UNFINISHED, null) ?: return
            val app = context.applicationContext
            Thread({
                val uri = Uri.parse(left)
                runCatching { DocumentsContract.deleteDocument(app.contentResolver, uri) }; forget(app, uri)
            }, "sukut-file-clean").start()
        }
    }
}
