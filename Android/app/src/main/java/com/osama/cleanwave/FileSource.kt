package com.osama.cleanwave

import android.content.ContentResolver
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException
import java.nio.ByteOrder

/** Why a recording cannot be used. Each reason has its own message and next step. */
internal class FileProblem(val text: Int, cause: Throwable? = null) : Exception(cause)

/**
 * One recording the user chose. Sukut only reads it. Names and addresses of files are never logged.
 */
internal class FileSource private constructor(
    private val context: Context, val uri: Uri, val name: String, private val copy: File?,
) {
    class Video(val index: Int, val format: MediaFormat, val mime: String, val width: Int, val height: Int, val rotation: Int)
    var durationUs = 0L; private set
    var audioIndex = -1; private set
    lateinit var audioFormat: MediaFormat; private set
    var video: Video? = null; private set
    /** The picture can be kept without encoding it again. */
    val videoExtension: String? get() = video?.let { container(it.mime) }

    fun open(): ParcelFileDescriptor = try {
        if (copy != null) ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
        else context.contentResolver.openFileDescriptor(uri, "r") ?: throw FileProblem(R.string.file_unavailable)
    } catch (e: SecurityException) { throw FileProblem(R.string.file_access_lost, e) }
    catch (e: IOException) { throw FileProblem(R.string.file_unavailable, e) }

    /** A separate reader for each use: readers that share one descriptor also share its position. */
    fun extractor(): MediaExtractor {
        val extractor = MediaExtractor()
        try { open().use { extractor.setDataSource(it.fileDescriptor) } }
        catch (e: IOException) { extractor.release(); throw FileProblem(R.string.file_unsupported, e) }
        catch (e: IllegalArgumentException) { extractor.release(); throw FileProblem(R.string.file_unsupported, e) }
        catch (e: FileProblem) { extractor.release(); throw e }
        return extractor
    }

    private fun probe() {
        val extractor = extractor()
        try {
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                val length = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
                if (mime.startsWith("audio/")) {
                    // The first sound track, or the one the file marks as its default.
                    val preferred = format.containsKey(MediaFormat.KEY_IS_DEFAULT) && format.getInteger(MediaFormat.KEY_IS_DEFAULT) == 1
                    if (audioIndex < 0 || preferred && !defaultTrack) { audioIndex = i; audioFormat = format; defaultTrack = preferred }
                    durationUs = maxOf(durationUs, length)
                } else if (mime.startsWith("video/") && video == null) {
                    var width = format.getInteger(MediaFormat.KEY_WIDTH); var height = format.getInteger(MediaFormat.KEY_HEIGHT)
                    val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
                    if (rotation % 180 != 0) { val w = width; width = height; height = w }
                    video = Video(i, format, mime, width.coerceAtLeast(1), height.coerceAtLeast(1), rotation)
                    durationUs = maxOf(durationUs, length)
                }
            }
            if (extractor.drmInitData != null) throw FileProblem(R.string.file_protected)
        } finally { extractor.release() }
        if (audioIndex < 0) throw FileProblem(if (video != null) R.string.file_no_sound else R.string.file_unsupported)
        if (MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(plain(audioFormat)) == null) throw FileProblem(R.string.file_unsupported)
        if (durationUs <= 0) throw FileProblem(R.string.file_unsupported)
    }
    private var defaultTrack = false

    /** The last point at or before [us] where the picture can be cut. */
    fun videoCut(us: Long): Long {
        val track = video ?: return us
        if (us <= 0) return 0
        val extractor = extractor()
        try {
            extractor.selectTrack(track.index)
            extractor.seekTo(us, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val time = extractor.sampleTime
            return if (time in 0..us) time else 0
        } finally { extractor.release() }
    }

    fun release() { copy?.let { it.delete(); copies.remove(it) } }

    companion object {
        const val COPY = "filter-file-"
        fun container(mime: String): String? = when (mime) {
            MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_MPEG4, MediaFormat.MIMETYPE_VIDEO_H263 -> "mp4"
            MediaFormat.MIMETYPE_VIDEO_AV1 -> if (Build.VERSION.SDK_INT >= 34) "mp4" else null
            MediaFormat.MIMETYPE_VIDEO_VP8, MediaFormat.MIMETYPE_VIDEO_VP9 -> "webm"
            else -> null
        }
        /** Only what a decoder needs to be found: extra keys can hide a suitable one. */
        private fun plain(format: MediaFormat) = MediaFormat.createAudioFormat(format.getString(MediaFormat.KEY_MIME)!!,
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE), format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))

        private val copies = java.util.Collections.synchronizedSet(mutableSetOf<File>())
        /** Removes copies left behind when Android closed the app. */
        fun cleanUp(context: Context) {
            context.cacheDir.listFiles { file -> file.name.startsWith(COPY) && file !in copies }?.forEach { it.delete() }
        }

        /** A file Sukut itself has just made. */
        fun own(context: Context, file: File) = FileSource(context.applicationContext, Uri.EMPTY, "", file).apply { probe() }

        /** What the file is called and how large it is, as far as its app says so. */
        fun nameOf(app: Context, uri: Uri): Pair<String, Long> {
            var name = ""; var size = -1L
            try {
                app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
                    if (row.moveToFirst()) {
                        name = row.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { row.getString(it) } ?: ""
                        size = row.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !row.isNull(it) }?.let { row.getLong(it) } ?: -1L
                    }
                }
            } catch (e: SecurityException) { throw FileProblem(R.string.file_access_lost, e) }
            catch (_: RuntimeException) { /* A provider without a name still has its file. */ }
            return name to size
        }

        fun load(context: Context, uri: Uri): FileSource {
            val app = context.applicationContext
            // Another app must not make Sukut open Sukut's own private files.
            if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority?.substringAfter('@')?.startsWith(app.packageName) == true)
                throw FileProblem(R.string.file_unavailable)
            val (name, size) = nameOf(app, uri)
            var source = FileSource(app, uri, name, null)
            if (!source.open().use { seekable(it) }) {
                // Some cloud apps only stream a file. Keep a private copy while it is open.
                if (size > 0 && size + SPARE > app.cacheDir.usableSpace) throw FileProblem(R.string.file_no_space)
                val copy = File.createTempFile(COPY, null, app.cacheDir).also { copies.add(it) }
                try {
                    source.open().use { from ->
                        ParcelFileDescriptor.AutoCloseInputStream(from).use { input -> copy.outputStream().use { input.copyTo(it, 1 shl 16) } }
                    }
                } catch (e: IOException) {
                    copy.delete(); copies.remove(copy)
                    throw FileProblem(if (app.cacheDir.usableSpace < SPARE) R.string.file_no_space else R.string.file_unavailable, e)
                }
                source = FileSource(app, uri, name, copy)
            }
            try { source.probe() } catch (e: Throwable) { source.release(); throw e }
            return source
        }
        const val SPARE = 32L shl 20
        fun seekable(file: ParcelFileDescriptor) = try { Os.lseek(file.fileDescriptor, 0, OsConstants.SEEK_SET); true } catch (_: android.system.ErrnoException) { false }
    }
}

/**
 * Decodes the sound of a recording as stereo at its own rate, from [startUs] on.
 * [exact] decodes from the very beginning and drops what comes before the start. That is slower
 * but uses the same timeline as every player; use it for saving.
 */
internal class FileAudioReader(source: FileSource, private val startUs: Long, private val exact: Boolean) : AutoCloseable {
    private val extractor = source.extractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var channels = source.audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    private var encoding = AudioFormat.ENCODING_PCM_16BIT
    var rate = source.audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE); private set
    private var clock: FileClock? = null
    private var sent = false
    private var done = false
    /** Frames still to be left out before the start, when everything was decoded from the beginning. */
    private var before = 0L

    init {
        val format = source.audioFormat
        try {
            extractor.selectTrack(source.audioIndex)
            if (startUs > 0 && !exact) extractor.seekTo((startUs - 100_000).coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        } catch (e: Exception) { extractor.release(); throw if (e is FileProblem) e else FileProblem(R.string.file_unsupported, e) }
        try { codec.configure(format, null, null, 0); codec.start() }
        catch (e: Exception) { close(); throw FileProblem(R.string.file_unsupported, e) }
    }

    /** The next block, or null at the end. An empty block means more is coming. */
    fun read(): FloatArray? {
        if (done) return null
        try {
            if (!sent) {
                val index = codec.dequeueInputBuffer(5_000)
                if (index >= 0) {
                    val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                    if (size < 0) { codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); sent = true }
                    else { codec.queueInputBuffer(index, 0, size, extractor.sampleTime.coerceAtLeast(0), 0); extractor.advance() }
                }
            }
            val index = codec.dequeueOutputBuffer(info, 5_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { layout(codec.outputFormat); return EMPTY }
            if (index < 0) return EMPTY
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
            if (info.size == 0) { codec.releaseOutputBuffer(index, false); return if (done) null else EMPTY }
            if (clock == null) layout(codec.outputFormat)
            val buffer = codec.getOutputBuffer(index)!!.apply { position(info.offset); limit(info.offset + info.size) }.order(ByteOrder.nativeOrder())
            val block = when (encoding) {
                AudioFormat.ENCODING_PCM_FLOAT -> buffer.asFloatBuffer().let { b -> StereoFold.fold(b.remaining() / channels, channels) { b.get(it) } }
                else -> buffer.asShortBuffer().let { b -> StereoFold.fold(b.remaining() / channels, channels) { b.get(it) / 32768f } }
            }
            codec.releaseOutputBuffer(index, false)
            val placed = clock!!.place(info.presentationTimeUs, block)
            if (before == 0L) return placed
            val drop = minOf(before, (placed.size / 2).toLong()).toInt(); before -= drop
            return placed.copyOfRange(drop * 2, placed.size)
        } catch (e: IllegalStateException) { throw FileProblem(R.string.file_damaged, e) }
    }

    private fun layout(format: MediaFormat) {
        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
        val next = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        if (clock == null || next == rate) { rate = next; if (clock == null) {
            // WebM counts the encoder's own delay in every time after the first, so an exact start is counted from the beginning.
            clock = FileClock(rate, if (exact) 0 else startUs)
            if (exact) before = Math.round(startUs * rate / 1_000_000.0)
        } }
        else throw FileProblem(R.string.file_damaged)
    }

    override fun close() { runCatching { codec.stop() }; runCatching { codec.release() }; extractor.release() }
    companion object { val EMPTY = FloatArray(0) }
}

/** The sound of a recording as 48 kHz PCM, beginning exactly at [startUs]. */
internal class FilePcm(source: FileSource, startUs: Long, exact: Boolean) : AutoCloseable {
    private val reader = FileAudioReader(source, startUs, exact)
    private var converter: RateConverter? = null
    private var ended = false
    fun read(): ShortArray? {
        if (ended) return null
        val block = reader.read()
        if (block != null && block.isEmpty()) return ShortArray(0)
        val change = converter ?: RateConverter(reader.rate).also { converter = it }
        val sound = if (block == null) { ended = true; change.finish() } else change.push(block)
        return ShortArray(sound.size) { StreamRate.pcm(sound[it]) }
    }
    override fun close() = reader.close()
}
