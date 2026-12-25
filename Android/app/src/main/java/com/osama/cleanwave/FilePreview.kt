package com.osama.cleanwave

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.Surface
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Plays a recording with Sukut's engine. The filtered and the original sound are prepared together,
 * so switching between them keeps the exact position. The picture follows the sound.
 */
internal class FilePreview(private val context: Context, private val source: FileSource, private val listener: Listener) {
    interface Listener {
        fun onPosition(us: Long)
        fun onState(playing: Boolean, preparing: Boolean)
        fun onProblem(problem: FileProblem)
    }
    @Volatile var original = false
    var playing = false; private set
    var positionUs = 0L; private set
    private var mix = FileMix.of(CleanerPrefs.SOURCE_MUSIC_FILTER, 0)
    private var endUs = source.durationUs
    private var surface: Surface? = null
    private var session: Session? = null
    private val main = Handler(Looper.getMainLooper())
    private var released = false
    private var drawn = false
    /** The one decoder for the picture. It stays while there is a place to draw on. */
    private var picture: Picture? = null
    /** The picture is not at [positionUs]: it has to look for the place first. */
    private var moved = true
    // The engine takes a moment to load, so it stays while this page is open. One session uses it at a time.
    private val engineLock = Any()
    private var engine: AudioCleaner? = null

    fun play() {
        if (playing || released) return
        if (positionUs >= endUs - 100_000) { positionUs = 0; moved = true }
        playing = true; start()
    }
    fun pause() {
        if (!playing) return
        playing = false; stop(); listener.onState(false, false)
    }
    fun seek(us: Long) {
        positionUs = us.coerceIn(0, endUs); moved = true
        if (playing) start() else still()
        listener.onPosition(positionUs)
    }
    fun setMix(value: FileMix) {
        if (mix == value) return
        mix = value
        if (playing) start()
    }
    fun setEnd(us: Long) { endUs = us; if (positionUs > us) seek(us) }
    fun setSurface(value: Surface?) {
        surface = value
        // Android takes the screen away as soon as this returns, so nothing may still be drawing.
        val last = picture?.also { it.close(value == null) }
        picture = if (value != null && source.video != null && !released) Picture(value, last) else null
        moved = true
        if (playing) start() else still()
    }
    /** The page is out of sight: other apps may need the phone's decoder. */
    fun rest() { pause(); main.removeCallbacksAndMessages(STILL); picture?.close(false); picture = null }
    fun wake() { val place = surface ?: return; if (picture == null) setSurface(place) }
    fun release() {
        released = true; playing = false; stop(); picture?.close(false); picture = null
        // Closing waits for the last session, which may still be using the engine.
        Thread({ synchronized(engineLock) { engine?.close(); engine = null } }, "sukut-file-close").start()
    }

    private fun start() {
        main.removeCallbacksAndMessages(STILL); stop(); listener.onState(true, true)
        val next = Session(positionUs, mix); session = next
        if (moved) { picture?.seek(positionUs); moved = false }
        next.begin(); picture?.follow(next)
    }
    private fun still(again: Int = 0) {
        main.removeCallbacksAndMessages(STILL)
        val picture = picture ?: return
        stop(); drawn = false; moved = false
        picture.seek(positionUs)
        // A busy phone can lose the picture on its way. It is drawn again until it has arrived.
        if (again < 4) main.postAtTime({ if (!drawn && !playing) still(again + 1) }, STILL, SystemClock.uptimeMillis() + 1500)
    }
    /** The page has received a new picture. */
    fun pictureArrived() { drawn = true }
    private fun stop() { picture?.follow(null); session?.end(); session = null }

    private inner class Session(private val startUs: Long, private val mix: FileMix) {
        @Volatile private var running = true
        /** Where the sound is that can be heard now. */
        @Volatile var clockUs = Long.MIN_VALUE; private set
        private val queue = ArrayBlockingQueue<FileHop>(150)
        private val endMark = FileHop(-1, ShortArray(0), ShortArray(0))
        private val threads = mutableListOf<Thread>()

        fun begin() { launch("sukut-file-filter", ::filter); launch("sukut-file-sound", ::sound) }
        fun end() { running = false; threads.forEach { it.interrupt() } }
        private fun launch(name: String, work: () -> Unit) {
            threads += Thread({
                try { work() } catch (_: InterruptedException) {}
                catch (e: FileProblem) { fail(e) }
                catch (e: Exception) { fail(FileProblem(R.string.file_damaged, e)) }
            }, name).apply { start() }
        }
        private fun fail(problem: FileProblem) { if (running) post { playing = false; stop(); listener.onState(false, false); listener.onProblem(problem) } }
        private fun post(work: () -> Unit) { main.post { if (session === this && !released) work() } }

        private fun filter() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
            synchronized(engineLock) {
                if (!running || released) return
                val used = engine
                val cleaner = used ?: MusicRemovalProcessor.benchmark(context).also { engine = it }
                // Let the engine forget the previous position.
                if (used != null) FileFilter(cleaner).apply { setMix(mix); push(ShortArray(StreamRate.HZ)) {} }
                // The engine follows the sound over time, so it listens to a little before the start.
                val leadUs = minOf(startUs, 1_000_000L)
                val from = StreamRate.frames(startUs - leadUs); val wanted = StreamRate.frames(startUs)
                val filter = FileFilter(cleaner, from).apply { setMix(mix) }
                val emit: (FileHop) -> Unit = { if (it.start >= wanted) queue.put(it) }
                FilePcm(source, startUs - leadUs, exact = false).use { pcm ->
                    while (running) { val block = pcm.read() ?: break; if (block.isNotEmpty()) filter.push(block, emit) }
                    if (running) { filter.finish(emit); queue.put(endMark) }
                }
            }
        }

        private fun sound() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val format = AudioFormat.Builder().setSampleRate(StreamRate.HZ).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
            val minimum = AudioTrack.getMinBufferSize(StreamRate.HZ, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            // Live filtering takes over media sound. This page already plays filtered sound, and
            // "Original" must stay original, so it uses a kind of sound live filtering leaves alone.
            val usage = if (CleanerPrefs.isEnabled(context)) AudioAttributes.USAGE_ASSISTANT else AudioAttributes.USAGE_MEDIA
            val track = AudioTrack.Builder().setAudioFormat(format).setBufferSizeInBytes(maxOf(minimum, 4 * 7200))
                .setAudioAttributes(AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()).build()
            try {
                // A short reserve first, so a busy phone does not stutter at once.
                while (running && queue.size < 12 && queue.peekLast() !== endMark) Thread.sleep(10)
                // Finding the picture in the middle of a large video can take longer than the sound.
                picture?.await(2000)
                track.play(); post { listener.onState(true, false) }
                var base = -1L; var written = 0L; var last = original; var shown = 0L
                while (running) {
                    val hop = queue.poll(20, TimeUnit.MILLISECONDS)
                    if (hop === endMark) {
                        while (running && track.playbackHeadPosition.toLong() < written) { report(base, track); Thread.sleep(15) }
                        post { playing = false; stop(); positionUs = endUs; listener.onPosition(endUs); listener.onState(false, false) }
                        return
                    }
                    if (hop != null) {
                        if (base < 0) base = hop.start
                        val now = original
                        val pcm = if (now == last) (if (now) hop.original else hop.filtered) else fade(if (last) hop.original else hop.filtered, if (now) hop.original else hop.filtered)
                        last = now
                        if (track.write(pcm, 0, pcm.size) < 0) throw FileProblem(R.string.file_damaged)
                        written += pcm.size / 2
                    }
                    if (base >= 0) {
                        val at = report(base, track)
                        if (at >= endUs) { post { playing = false; stop(); positionUs = endUs; listener.onPosition(endUs); listener.onState(false, false) }; return }
                        if (System.nanoTime() - shown > 60_000_000) { shown = System.nanoTime(); post { positionUs = at; listener.onPosition(at) } }
                    }
                }
            } finally { runCatching { track.pause(); track.flush() }; track.release() }
        }
        private fun ArrayBlockingQueue<FileHop>.peekLast(): FileHop? = lastOrNull()
        private fun report(base: Long, track: AudioTrack): Long {
            val at = StreamRate.us(base + (track.playbackHeadPosition.toLong() and 0xffffffffL)); clockUs = at; return at
        }
        private fun fade(from: ShortArray, to: ShortArray): ShortArray {
            val frames = from.size / 2
            return ShortArray(from.size) { val part = (it / 2).toFloat() / frames; (from[it] * (1 - part) + to[it] * part).toInt().toShort() }
        }
    }

    /**
     * Draws the picture on [surface]. One decoder does everything: it shows a still picture, goes on from there
     * when the sound starts, stands still again, and looks for another place. Taking turns with a second decoder
     * could leave the picture standing while the sound went on.
     */
    private inner class Picture(private val surface: Surface, before: Picture?) {
        private val lock = Object()
        @Volatile private var alive = true
        private var place = 0L; private var wanted = 0; private var found = -1
        private var sound: Session? = null
        private val thread = Thread({ before?.outlast(); run() }, "sukut-file-picture").apply { start() }

        fun seek(us: Long) = synchronized(lock) { place = us; wanted++; lock.notifyAll() }
        /** Follows the sound of [session], or stands still. */
        fun follow(session: Session?) = synchronized(lock) { sound = session; lock.notifyAll() }
        /** Waits until the picture of the wanted place is there, or there will be none. */
        fun await(ms: Long) { val end = SystemClock.uptimeMillis() + ms; synchronized(lock) { while (alive && found != wanted) { val left = end - SystemClock.uptimeMillis(); if (left <= 0) return; lock.wait(left) } } }
        fun close(wait: Boolean) { synchronized(lock) { alive = false; lock.notifyAll() }; thread.interrupt(); if (wait) thread.join(1500) }
        private fun outlast() { while (thread.isAlive) try { thread.join() } catch (_: InterruptedException) { /* This one was closed as well, but the order stays. */ } }
        private fun arrived(turn: Int) = synchronized(lock) { found = maxOf(found, turn); lock.notifyAll() }

        private fun run() {
            // Android may take a decoder away while another app needs it. Then a new one goes on.
            for (attempt in 1..5) {
                if (!alive) break
                try { if (draw()) break } catch (_: InterruptedException) { break } catch (_: Exception) { /* Tried again below. */ }
                try { Thread.sleep(200L * attempt) } catch (_: InterruptedException) { break }
            }
            synchronized(lock) { alive = false; lock.notifyAll() } // The sound still plays when the phone cannot show this picture.
        }

        /** Returns true when there is nothing left to do here. */
        private fun draw(): Boolean {
            val track = source.video ?: return true
            val extractor = source.extractor()
            var decoder: MediaCodec? = null
            try {
                extractor.selectTrack(track.index)
                val codec = MediaCodec.createDecoderByType(track.mime); decoder = codec
                codec.configure(track.format, surface, null, 0); codec.start()
                val info = MediaCodec.BufferInfo()
                var turn = -1; var startUs = 0L; var sent = false; var ended = false; var begun = false; var shown = false; var shownAt = 0L; var jumpedAt = 0L
                // The picture just before the wanted place. At the very end there is none after it.
                var held = -1
                // A picture that is ready but still ahead of the sound.
                var ahead = -1; var aheadUs = 0L; var aheadLast = false
                fun show(index: Int) { codec.releaseOutputBuffer(index, true); shown = true; shownAt = SystemClock.uptimeMillis(); arrived(turn) }
                fun restart(us: Long) {
                    codec.flush(); held = -1; ahead = -1; sent = false; ended = false
                    extractor.seekTo(us, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    // A decoder that was emptied before its first picture forgets how the video is made.
                    if (!begun) for (name in arrayOf("csd-0", "csd-1", "csd-2")) track.format.getByteBuffer(name)?.let { data ->
                        val index = codec.dequeueInputBuffer(100_000)
                        if (index >= 0) { val copy = data.duplicate().apply { rewind() }; val size = copy.remaining(); codec.getInputBuffer(index)!!.put(copy); codec.queueInputBuffer(index, 0, size, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG) }
                    }
                }
                while (alive) {
                    // What is wanted now: another place, the next pictures, or to stand still.
                    val session = synchronized(lock) {
                        while (alive && wanted == turn && (ended || shown && sound == null)) lock.wait()
                        if (!alive) return true
                        if (wanted != turn) { val first = turn < 0; turn = wanted; startUs = place; shown = false; if (first) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC) else restart(startUs) }
                        sound
                    }
                    if (ahead >= 0) {
                        val now = session?.clockUs ?: Long.MIN_VALUE
                        if (now == Long.MIN_VALUE || aheadUs - now >= 12_000) { synchronized(lock) { if (alive && wanted == turn) lock.wait(if (now == Long.MIN_VALUE) 10 else ((aheadUs - now) / 1000 - 8).coerceIn(1, 20)) }; continue }
                        val behind = now - aheadUs
                        // A late picture is skipped to catch up with the sound, but the video never stands still for that.
                        if (behind < 60_000 || SystemClock.uptimeMillis() - shownAt > 200) show(ahead) else codec.releaseOutputBuffer(ahead, false)
                        ahead = -1
                        if (aheadLast) { ended = true; continue }
                        // Too slow to ever catch up: go on from the next place where the picture can begin.
                        if (behind > 1_200_000 && !sent && SystemClock.uptimeMillis() - jumpedAt > 3000) {
                            jumpedAt = SystemClock.uptimeMillis()
                            val cut = source.videoCut(now + 400_000)
                            if (cut > extractor.sampleTime) restart(cut)
                        }
                    }
                    if (!sent) {
                        val index = codec.dequeueInputBuffer(if (shown) 0 else 5_000)
                        if (index >= 0) {
                            val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                            if (size < 0) { codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); sent = true }
                            else { codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0); extractor.advance() }
                        }
                    }
                    val index = codec.dequeueOutputBuffer(info, 5_000)
                    if (index < 0) { if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) begun = true; continue }
                    begun = true
                    val last = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; val time = info.presentationTimeUs
                    if (info.size == 0) {
                        codec.releaseOutputBuffer(index, false)
                        if (last) { if (!shown && held >= 0) { show(held); held = -1 }; ended = true; arrived(turn) }
                    } else if (!shown && time < startUs - 40_000 && !last) {
                        if (held >= 0) codec.releaseOutputBuffer(held, false)
                        held = index
                    } else {
                        if (held >= 0) { codec.releaseOutputBuffer(held, false); held = -1 }
                        if (!shown) { show(index); if (last) ended = true } else { ahead = index; aheadUs = time; aheadLast = last }
                    }
                }
                return true
            } finally { runCatching { decoder?.stop() }; decoder?.release(); extractor.release() }
        }
    }

    private companion object { val STILL = Any() }
}
