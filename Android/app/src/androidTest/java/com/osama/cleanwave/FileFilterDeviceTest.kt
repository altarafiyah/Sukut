package com.osama.cleanwave

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaExtractor
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/** "Filter a file" with real codecs. The sample is synthetic; no personal file is opened. */
class FileFilterDeviceTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private lateinit var folder: File
    private lateinit var sample: File
    private lateinit var language: String
    private val same = FileMix(CleanerPrefs.SOURCE_OPTIMIZED, 0, 0, 0)

    private var preset = CleanerPrefs.SOURCE_MUSIC_FILTER
    @Before fun prepare() {
        ins.runOnMainSync { FileWork.clear(ctx); FileWork.forgetForTest() }
        // New files begin with the mode of Home, so the tests choose it.
        preset = CleanerPrefs.sourcePreset(ctx); CleanerPrefs.setSourcePreset(ctx, CleanerPrefs.SOURCE_MUSIC_FILTER)
        language = UiPrefs.language(ctx)
        folder = File(ctx.cacheDir, "file-test").apply { deleteRecursively(); mkdirs() }
        sample = File(folder, "Lecture درس.mp4")
        asset("file-sample.mp4", sample)
    }
    @After fun clean() { CleanerPrefs.setSourcePreset(ctx, preset); ins.runOnMainSync { FileWork.clear(ctx) }; UiPrefs.setLanguage(ctx, language); shared.forEach { runCatching { ctx.contentResolver.delete(it, null, null) } }; folder.deleteRecursively() }

    private fun asset(name: String, to: File) = to.also { ins.context.assets.open(name).use { from -> it.outputStream().use { to -> from.copyTo(to) } } }
    /** Copies stay here, so a PC can check them with another player. */
    private val kept get() = File(ctx.getExternalFilesDir(null), "copies").apply { mkdirs() }

    // Like Gallery and the save dialog do it: a shared address, never a private path.
    private val shared = ArrayList<Uri>()
    private fun share(file: File?, name: String, type: String, place: Uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI): Uri {
        val row = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, type) }
        val uri = checkNotNull(ctx.contentResolver.insert(place, row)); shared += uri
        if (file != null) ctx.contentResolver.openOutputStream(uri)!!.use { to -> file.inputStream().use { it.copyTo(to) } }
        return uri
    }
    private fun fetch(uri: Uri, name: String) = File(folder, name).also { file ->
        ctx.contentResolver.openInputStream(uri)!!.use { from -> file.outputStream().use { from.copyTo(it) } }
    }
    private fun load(file: File) = FileSource.load(ctx, share(file, file.name, when (file.extension) { "m4a" -> "audio/mp4"; "webm" -> "video/webm"; else -> "video/mp4" }))
    private fun sound(file: File): ShortArray {
        val out = ArrayList<ShortArray>()
        FilePcm(load(file), 0, false).use { pcm -> while (true) out += pcm.read() ?: break }
        val all = ShortArray(out.sumOf { it.size }); var at = 0
        for (part in out) { part.copyInto(all, at); at += part.size }
        return all
    }
    private fun pictures(file: File): List<Long> {
        val reader = MediaExtractor(); reader.setDataSource(file.path)
        val track = (0 until reader.trackCount).first { reader.getTrackFormat(it).getString("mime")!!.startsWith("video/") }
        reader.selectTrack(track)
        val times = ArrayList<Long>()
        while (reader.sampleTime >= 0) { times += reader.sampleTime; if (!reader.advance()) break }
        reader.release(); return times.sorted()
    }
    /** Frames by which [b] is later than [a] at [place], and how alike they are there. */
    private fun offset(a: ShortArray, b: ShortArray, place: Int, reach: Int = 4800): Pair<Int, Double> {
        fun score(shift: Int, step: Int): Double {
            var ab = 0.0; var aa = 0.0; var bb = 0.0; var i = 0
            while (i < 24000) {
                val x = a.getOrElse((place + i) * 2) { 0 }.toDouble(); val y = b.getOrElse((place + i + shift) * 2) { 0 }.toDouble()
                ab += x * y; aa += x * x; bb += y * y; i += step
            }
            return if (aa > 0 && bb > 0) ab / sqrt(aa * bb) else 0.0
        }
        val rough = (-reach..reach step 4).maxByOrNull { score(it, 8) }!!
        return (rough - 8..rough + 8).map { it to score(it, 1) }.maxByOrNull { it.second }!!
    }
    private fun save(source: FileSource, name: String, from: Long = 0, to: Long = source.durationUs, video: Boolean = true) =
        share(null, name, if (!video) "audio/mp4" else if (name.endsWith("webm")) "video/webm" else "video/mp4").let { FileExport(ctx, source, same, FileRange(from, to), video).save(it); fetch(it, name) }

    @Test fun theCopyKeepsItsSyncAndPictures() = keepsSync(sample, "mp4", 20_000)
    @Test fun aWebmCopyKeepsItsSyncAndPictures() = keepsSync(asset("file-sample.webm", File(folder, "Talk.webm")), "webm", 20_000)

    private fun keepsSync(from: File, ending: String, pictureUs: Long) {
        val source = load(from); val original = sound(from)
        assertTrue(abs(source.durationUs - 9_000_000) < 200_000); assertEquals(ending, source.videoExtension)
        println("$ending: the encoder adds ${EncoderDelay.frames(ctx, ending == "webm")} frames")
        val copy = save(source, "copy.$ending").also { it.copyTo(File(kept, it.name), true) }; val heard = sound(copy)
        for (place in intArrayOf(24_000, 380_000)) {
            val (away, alike) = offset(original, heard, place)
            println("$ending copy at ${place / 48000} s: ${away / 48.0} ms, $alike")
            assertTrue("$away frames away at $place", abs(away) <= 96); assertTrue("$alike", alike > .95)
        }
        assertTrue("${heard.size / 2} frames", abs(heard.size - original.size) / 2 < 4096)
        val before = pictures(from); val after = pictures(copy)
        assertEquals(before.size, after.size)
        val worst = before.indices.maxOf { abs((before[it] - before[0]) - (after[it] - after[0])) }
        println("$ending pictures: ${after.size}, at most $worst us away, first at ${after[0]} us")
        assertTrue("$worst us", worst < 1100); assertTrue("first picture at ${after[0]} us", abs(after[0] - before[0]) < pictureUs)
        val cut = source.videoCut(3_500_000); assertTrue("$cut", cut in 2_000_000..3_500_000)
        val part = save(source, "part.$ending", 3_500_000, 7_000_000).also { it.copyTo(File(kept, it.name), true) }
        val rest = original.copyOfRange((cut * 48 / 1000).toInt() * 2, original.size)
        val (off, alike) = offset(rest, sound(part), 30_000)
        println("$ending cut at $cut us: ${off / 48.0} ms, $alike"); assertTrue("$off", abs(off) <= 96 && alike > .95)
        val audio = save(source, "sound.m4a", 2_000_000, 6_000_000, false); val only = load(audio)
        assertTrue(only.video == null && abs(only.durationUs - 4_000_000) < 100_000)
        val (late, same) = offset(original.copyOfRange(96_000 * 2, original.size), sound(audio), 30_000)
        assertTrue("$late", abs(late) <= 96 && same > .95)
    }

    @Test fun stoppingAndMistakesLeaveNothingBehind() {
        val source = load(sample); val bytes = sample.readBytes()
        val target = share(File(folder, "earlier.txt").apply { writeText("earlier") }, "earlier.mp4", "video/mp4")
        val export = FileExport(ctx, source, same, FileRange(0, source.durationUs), true)
        val worker = Thread { while (export.progress < .1f) SystemClock.sleep(5); export.cancelled = true }.apply { start() }
        assertTrue(runCatching { export.save(target) }.isFailure); worker.join()
        assertEquals("earlier", fetch(target, "after.txt").readText())
        val problem = runCatching { FileExport(ctx, source, same, FileRange(0, source.durationUs), true).save(source.uri) }.exceptionOrNull()
        assertEquals(R.string.file_same_name, (problem as FileProblem).text)
        assertTrue(bytes.contentEquals(fetch(source.uri, "again.mp4").readBytes()))
        val damaged = File(folder, "damaged.mp4").apply { writeText("not a video") }
        assertEquals(R.string.file_unsupported, (runCatching { load(damaged) }.exceptionOrNull() as FileProblem).text)
    }

    private fun find(page: Activity, tag: String): View? = page.window.decorView.findViewWithTag(tag)
    private fun wait(page: Activity, tag: String, ms: Long = 20_000): View {
        val end = SystemClock.uptimeMillis() + ms; var found: View? = null
        while (found == null && SystemClock.uptimeMillis() < end) { SystemClock.sleep(50); ins.runOnMainSync { found = find(page, tag)?.takeIf { it.isShown } } }
        return checkNotNull(found) { "$tag did not appear" }
    }
    /** The still picture is there before anything is played. */
    private fun waitForPicture(page: Activity) {
        wait(page, "file_picture"); val began = SystemClock.uptimeMillis(); var seen = false
        while (!seen && SystemClock.uptimeMillis() - began < 10_000) {
            SystemClock.sleep(50)
            ins.runOnMainSync { (find(page, "file_picture") as? TextureView)?.getBitmap(32, 18)?.let { b -> seen = (0 until 32 * 18).any { Color.luminance(b.getPixel(it % 32, it / 32)) > .02f } } }
        }
        println("the still picture took ${SystemClock.uptimeMillis() - began} ms"); assertTrue("a still picture", seen)
    }
    private fun scroll(page: Activity, tag: String) {
        ins.runOnMainSync { find(page, tag)!!.let { it.requestRectangleOnScreen(android.graphics.Rect(0, 0, it.width, it.height), true) } }
    }
    private fun picture(name: String) {
        ins.waitForIdleSync(); SystemClock.sleep(700)
        val shot = ins.uiAutomation.takeScreenshot() ?: return
        File(ctx.getExternalFilesDir(null), "$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun sharedFileOpensTheEditorInBothLanguages() {
        val video = share(sample, sample.name, "video/mp4")
        for (code in listOf("en", "ar")) {
            UiPrefs.setLanguage(ctx, code); ins.runOnMainSync { FileWork.clear(ctx) }
            val page = ins.openQaScreen(Intent(ctx, FileFilterActivity::class.java).setAction(Intent.ACTION_SEND).setType("video/mp4")
                .putExtra(Intent.EXTRA_STREAM, video).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            try {
                val play = wait(page, "file_play"); wait(page, "file_save"); waitForPicture(page)
                picture("file-editor-$code")
                ins.runOnMainSync { assertTrue(play.performClick()) }
                // A slow test device needs a moment before the first sound.
                val began = SystemClock.uptimeMillis(); var at = 0
                while (at < 1500 && SystemClock.uptimeMillis() - began < 60_000) { SystemClock.sleep(100); ins.runOnMainSync { at = (find(page, "file_position") as android.widget.SeekBar).progress } }
                println("1.5 s played after ${SystemClock.uptimeMillis() - began} ms")
                ins.runOnMainSync {
                    assertTrue("playing moves on ($at)", at >= 1500)
                    assertTrue(play.performClick()); assertEquals(code == "ar", MobileUi(page).rtl)
                }
            } finally { ins.runOnMainSync { page.finish() }; ins.waitForIdleSync() }
        }
    }

    @Test fun homeButtonOpensThePageBeforeActivation() {
        val prefs = ctx.getSharedPreferences("cleanwave_ui", 0); val setup = prefs.getBoolean("sukut_setup_v1", false)
        UiPrefs.finishSetup(ctx)
        val home = ins.openQaScreen(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        val monitor: Instrumentation.ActivityMonitor = ins.addMonitor(FileFilterActivity::class.java.name, null, false)
        var page: Activity? = null
        try {
            val button = wait(home, "home_file"); picture("home")
            ins.runOnMainSync {
                assertEquals(home.getString(R.string.file_title), button.contentDescription)
                assertTrue(button.width >= 40 * home.resources.displayMetrics.density); assertTrue(button.performClick())
            }
            page = checkNotNull(ins.waitForMonitorWithTimeout(monitor, 8000)) { "the page did not open" }
            wait(page, "file_choose"); assertFalse(page.isFinishing)
            picture("file-start")
        } finally { if (!setup) prefs.edit().putBoolean("sukut_setup_v1", false).commit(); ins.removeMonitor(monitor); ins.runOnMainSync { page?.finish(); home.finish() }; ins.waitForIdleSync() }
    }

    /** The whole way as a person goes it. The two system pickers answer at once with a prepared file. */
    @Test fun choosingTrimmingAndSaving() {
        for (code in listOf("en", "ar")) {
            UiPrefs.setLanguage(ctx, code); ins.runOnMainSync { FileWork.clear(ctx) } // the list of the last round is remembered
            val video = share(sample, sample.name, "video/mp4"); val target = share(null, "saved-$code.mp4", "video/mp4")
            val open = ins.addMonitor(IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); addDataType("*/*") },
                Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(video)), true)
            val create = ins.addMonitor(IntentFilter(Intent.ACTION_CREATE_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); addDataType("video/mp4") },
                Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(target)), true)
            val page = ins.openQaScreen(Intent(ctx, FileFilterActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            try {
                val choose = wait(page, "file_choose"); picture("file-start-$code")
                ins.runOnMainSync { assertTrue(choose.performClick()) }
                wait(page, "file_save"); waitForPicture(page)
                ins.runOnMainSync { assertTrue(find(page, "file_trim")!!.performClick()) }
                wait(page, "file_trim_start"); scroll(page, "file_trim_end"); picture("file-trim-$code")
                scroll(page, "file_save"); picture("file-save-$code")
                ins.runOnMainSync { assertTrue(find(page, "file_save")!!.performClick()) }
                wait(page, "file_cancel"); picture("file-progress-$code")
                wait(page, "file_done", 90_000); picture("file-done-$code")
                assertEquals(1, open.hits); assertEquals(1, create.hits)
                val saved = fetch(target, "saved.mp4"); assertTrue(load(saved).video != null)
                assertTrue(sample.readBytes().contentEquals(fetch(video, "original.mp4").readBytes()))
                // A single file is remembered too, so it can be taken away again.
                if (wide(page)) { scroll(page, "file_clear"); tap(page, "file_clear") } else tap(page, "file_drop"); wait(page, "file_choose"); ins.runOnMainSync { assertTrue(FileWork.items.isEmpty()) }
            } finally { ins.removeMonitor(open); ins.removeMonitor(create); ins.runOnMainSync { page.finish() }; ins.waitForIdleSync() }
        }
    }

    private fun place(page: Activity, tag: String): String { var out = ""; ins.runOnMainSync { val at = IntArray(2); find(page, tag)?.let { it.getLocationInWindow(at); out = "${at[0]},${at[1]} ${it.width}x${it.height}" } }; return out }
    private fun tap(page: Activity, tag: String) = ins.runOnMainSync { assertTrue(tag, checkNotNull(find(page, tag)) { tag }.performClick()) }
    private fun until(what: String, ms: Long = 20_000, done: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + ms; var ok = false
        while (!ok && SystemClock.uptimeMillis() < end) { SystemClock.sleep(100); ins.runOnMainSync { ok = done() } }
        assertTrue(what, ok)
    }
    /** Presses a button of Android's own folder picker. */
    private fun press(vararg names: String) {
        ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        val end = SystemClock.uptimeMillis() + 15_000
        fun look(node: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? {
            node ?: return null
            if (names.any { it.equals(node.text?.toString(), true) } && node.isEnabled) return node
            for (i in 0 until node.childCount) look(node.getChild(i))?.let { return it }
            return null
        }
        while (SystemClock.uptimeMillis() < end) {
            var node = look(ins.uiAutomation.rootInActiveWindow) ?: ins.uiAutomation.windows.firstNotNullOfOrNull { look(it.root) }
            while (node != null && !node.isClickable) node = node.parent
            if (node?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true) return
            SystemClock.sleep(200)
        }
        picture("picker"); throw AssertionError("${names.first()} did not appear")
    }

    /** Loading the engine takes a moment on a slow test phone, so what counts is that the sound moves on. */
    private fun playUntilHeard(page: Activity) {
        fun at(): Int { var out = 0; ins.runOnMainSync { out = (find(page, "file_position") as android.widget.SeekBar).progress }; return out }
        val from = at(); tap(page, "file_play"); val began = SystemClock.uptimeMillis(); val end = began + 45_000
        while (at() !in (from + 250)..(from + 8000) && SystemClock.uptimeMillis() < end) SystemClock.sleep(60)
        if (SystemClock.uptimeMillis() - began > 8000) println("the sound needed ${SystemClock.uptimeMillis() - began} ms to begin")
        assertTrue("the sound goes on", at() > from)
    }
    private fun wide(page: Activity) = page.resources.configuration.screenWidthDp >= 840
    /** On a phone the way to another file leads over the list. */
    private fun open(page: Activity, row: Int) {
        ins.runOnMainSync { if (!wide(page) && find(page, "file_name") != null) @Suppress("DEPRECATION") page.onBackPressed() }
        wait(page, "file_row_$row"); SystemClock.sleep(260); tap(page, "file_row_$row"); SystemClock.sleep(260)
    }
    private fun list(files: ArrayList<Uri>, type: String = "*/*") = ins.openQaScreen(Intent(ctx, FileFilterActivity::class.java).setAction(Intent.ACTION_SEND_MULTIPLE).setType(type)
        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, files).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    private fun look(page: Activity): IntArray? { var out: IntArray? = null; ins.runOnMainSync { (find(page, "file_picture") as? TextureView)?.getBitmap(48, 27)?.let { b -> out = IntArray(48 * 27).also { b.getPixels(it, 0, 48, 0, 0, 48, 27) } } }; return out }

    /** The player's own picture comes every time a file is opened, also while the phone is busy. */
    @Test fun theStillPictureAlwaysComes() {
        val other = File(folder, "Interview.webm").also { asset("file-sample.webm", it) }
        val page = list(arrayListOf(share(sample, sample.name, "video/mp4"), share(other, "Interview.webm", "video/webm")), "video/*")
        val busy = java.util.concurrent.atomic.AtomicBoolean(true)
        try {
            until("both files are read", 40_000) { (find(page, "file_save_all") as? android.widget.TextView)?.text?.contains("2") == true }
            val load = (1..6).map { Thread { var x = 1.0; while (busy.get()) x = sqrt(x + 1) }.apply { priority = Thread.MAX_PRIORITY; start() } }
            val times = ArrayList<Long>(); var missing = 0
            repeat(16) { n ->
                open(page, (n + 1) % 2); val began = SystemClock.uptimeMillis(); var seen = false
                while (!seen && SystemClock.uptimeMillis() - began < 5000) { SystemClock.sleep(40); seen = look(page)?.any { Color.luminance(it) > .02f } == true }
                if (seen) times += SystemClock.uptimeMillis() - began else missing++
            }
            busy.set(false); load.forEach { it.join() }
            println("still pictures: missing $missing of 16, slowest ${times.maxOrNull()} ms")
            assertEquals("missing still pictures", 0, missing)
        } finally { busy.set(false); ins.runOnMainSync { page.finish() }; ins.waitForIdleSync() }
    }

    /** Pressing Play at once used to leave the picture standing while the sound went on: the still picture held the screen. */
    @Test fun thePictureMovesWhenPlayIsPressedAtOnce() {
        val other = File(folder, "Interview.webm").also { asset("file-sample.webm", it) }
        val page = list(arrayListOf(share(sample, sample.name, "video/mp4"), share(other, "Interview.webm", "video/webm")), "video/*")
        try {
            until("both files are read", 40_000) { (find(page, "file_save_all") as? android.widget.TextView)?.text?.contains("2") == true }
            repeat(6) { n ->
                open(page, n % 2); wait(page, "file_play"); SystemClock.sleep(longArrayOf(0, 60, 250, 500, 900, 1400)[n])
                playUntilHeard(page)
                var changes = 0; var last = look(page); var at = 0
                repeat(12) { SystemClock.sleep(110); val now = look(page); if (now != null && last != null && now.indices.count { now[it] != last!![it] } > 60) changes++; last = now }
                ins.runOnMainSync { at = (find(page, "file_position") as android.widget.SeekBar).progress }
                println("play after opening $n: $changes of 12 looks moved, at $at ms")
                assertTrue("the picture moves while the sound plays ($n: $changes)", changes >= 6)
                tap(page, "file_play")
            }
        } finally { ins.runOnMainSync { page.finish() }; ins.waitForIdleSync() }
    }

    /** Pausing, looking for another place and the end, all with the same decoder. */
    @Test fun pausingSeekingAndTheEndKeepThePicture() {
        val page = list(arrayListOf(share(sample, sample.name, "video/mp4")), "video/*")
        fun shown() = look(page)!!.also { pixels -> assertTrue("there is a picture", pixels.any { Color.luminance(it) > .02f }) }
        fun seek(ms: Int) { ins.runOnMainSync { (find(page, "file_position") as android.widget.SeekBar).let { bar -> bar.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, android.os.Bundle().apply { putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, ms.toFloat()) }) } }; SystemClock.sleep(1200) }
        fun differ(a: IntArray, b: IntArray) = a.indices.count { a[it] != b[it] }
        try {
            wait(page, "file_play"); waitForPicture(page); val first = shown()
            seek(4000); val middle = shown(); assertTrue("another place, another picture", differ(first, middle) > 60)
            seek(9000); val end = shown(); assertTrue("the end has a picture", differ(middle, end) > 60)
            seek(4000); assertTrue("the same place again", differ(middle, shown()) < 60)
            repeat(4) { n ->
                seek(1000 + 700 * n); playUntilHeard(page); SystemClock.sleep(200L * n); tap(page, "file_play"); SystemClock.sleep(250)
                val stopped = shown(); SystemClock.sleep(500); assertTrue("it stands still while paused", differ(stopped, shown()) < 60)
                playUntilHeard(page); var moves = 0; var last = shown(); repeat(6) { SystemClock.sleep(120); val now = shown(); if (differ(last, now) > 60) moves++; last = now }
                assertTrue("it goes on after a pause ($n: $moves)", moves >= 4); tap(page, "file_play"); SystemClock.sleep(200)
            }
            // Out of sight and back again.
            ins.runOnMainSync { ins.callActivityOnPause(page); ins.callActivityOnStop(page); ins.callActivityOnRestart(page); ins.callActivityOnStart(page); ins.callActivityOnResume(page) }
            SystemClock.sleep(1500); shown(); playUntilHeard(page)
            var moves = 0; var last = shown(); repeat(6) { SystemClock.sleep(120); val now = shown(); if (differ(last, now) > 60) moves++; last = now }
            println("after coming back: $moves of 6 looks moved"); assertTrue("the picture moves after coming back", moves >= 4)
        } finally { ins.runOnMainSync { page.finish() }; ins.waitForIdleSync() }
    }

    /** Swiped away with a real finger's movement, and brought back with its settings. */
    @Test fun aSwipeRemovesAFileAndUndoBringsItBack() {
        val other = File(folder, "Interview.webm").also { asset("file-sample.webm", it) }; val third = save(load(sample), "Podcast 7.m4a", 0, 3_000_000, false)
        val page = list(arrayListOf(share(sample, sample.name, "video/mp4"), share(other, "Interview.webm", "video/webm"), share(third, "Podcast 7.m4a", "audio/mp4")))
        fun drag(tag: String, part: Float, up: Float = 0f) {
            wait(page, tag); scroll(page, tag); SystemClock.sleep(350) // on a tablet the list stands below the player
            val at = IntArray(2); var w = 0; var h = 0; ins.runOnMainSync { find(page, tag)!!.let { it.getLocationOnScreen(at); w = it.width; h = it.height } }
            val y = at[1] + h / 2f; val from = at[0] + w * .5f; val began = SystemClock.uptimeMillis()
            fun send(action: Int, x: Float, yy: Float) { val e = android.view.MotionEvent.obtain(began, SystemClock.uptimeMillis(), action, x, yy, 0); e.source = android.view.InputDevice.SOURCE_TOUCHSCREEN; ins.uiAutomation.injectInputEvent(e, true); e.recycle() }
            send(android.view.MotionEvent.ACTION_DOWN, from, y)
            for (i in 1..12) { SystemClock.sleep(18); send(android.view.MotionEvent.ACTION_MOVE, from + w * part * i / 12, y + h * up * i / 12) }
            SystemClock.sleep(120); send(android.view.MotionEvent.ACTION_UP, from + w * part, y + h * up); SystemClock.sleep(700)
        }
        try {
            until("all files are read", 40_000) { FileWork.open.size == 3 }
            open(page, 1); tap(page, "mode_${CleanerPrefs.SOURCE_STRICT}"); if (!wide(page)) ins.runOnMainSync { @Suppress("DEPRECATION") page.onBackPressed() }
            wait(page, "file_row_1"); SystemClock.sleep(400)
            drag("file_row_1", .15f); ins.runOnMainSync { assertEquals("a short pull changes nothing", 3, FileWork.items.size); assertEquals(0f, find(page, "file_row_1")!!.translationX, .5f) }
            drag("file_row_1", .45f); picture("list-swiped")
            ins.runOnMainSync { assertEquals(listOf(0, 2).size, FileWork.items.size); assertTrue(FileWork.items.none { it.name.startsWith("Interview") }); assertNotNull(find(page, "file_undo")) }
            tap(page, "file_undo"); SystemClock.sleep(400)
            ins.runOnMainSync { assertTrue(FileWork.items[1].name.startsWith("Interview")); assertEquals("with its settings", CleanerPrefs.SOURCE_STRICT, FileWork.items[1].mode); assertNull(find(page, "file_undo")) }
            drag("file_row_0", -.45f); ins.runOnMainSync { assertEquals("the other side works too", 2, FileWork.items.size) }
            until("the way back closes after a while", 9000) { find(page, "file_undo") == null }
            drag("file_row_0", .5f); drag("file_row_0", .5f); wait(page, "file_choose"); wait(page, "file_undo"); tap(page, "file_undo"); wait(page, "file_row_0")
        } finally { ins.runOnMainSync { page.finish() }; ins.waitForIdleSync() }
    }

    /** Amplification is a switch with a level. It really makes the copy louder, and loud parts do not break up. */
    @Test fun amplificationMakesTheCopyLouder() {
        val source = load(sample)
        fun level(boost: Int): Pair<Double, Int> {
            val to = File(folder, "louder-$boost.m4a"); val target = share(null, to.name, "audio/mp4")
            FileExport(ctx, source, FileMix.of(CleanerPrefs.SOURCE_MUSIC_FILTER, 0, null, boost), FileRange(0, 5_000_000), false).save(target)
            val pcm = sound(fetch(target, to.name)); return 10 * kotlin.math.log10(pcm.sumOf { it.toDouble() * it } / pcm.size + 1) to pcm.maxOf { kotlin.math.abs(it.toInt()) }
        }
        val plain = level(0); val more = level(12)
        println("amplification: %.1f dB louder, highest sample %d".format(more.first - plain.first, more.second))
        assertTrue("clearly louder (${more.first - plain.first})", more.first - plain.first in 3.0..12.6)
        val page = list(arrayListOf(share(sample, sample.name, "video/mp4")), "video/*")
        try {
            wait(page, "file_louder"); ins.runOnMainSync { assertTrue("the page is called like the file", (find(page, "file_name") as android.widget.TextView).text.contains("Lecture")) }; scroll(page, "file_louder")
            ins.runOnMainSync { assertFalse(find(page, "file_boost")!!.isShown); (find(page, "file_louder") as android.widget.CompoundButton).isChecked = true }
            wait(page, "file_boost"); scroll(page, "file_boost"); picture("file-louder")
            ins.runOnMainSync { assertEquals(6, FileWork.items.first().mix.boost); (find(page, "file_louder") as android.widget.CompoundButton).isChecked = false; assertEquals(0, FileWork.items.first().mix.boost) }
        } finally { ins.runOnMainSync { page.finish() }; ins.waitForIdleSync() }
    }

    /** The list is still there after leaving the page, and after Android has closed Sukut. Uses Android's own file picker. */
    @Test fun theListIsRememberedWithItsSettings() {
        val name = "0 Remember ${System.nanoTime() % 100000}"; val first = "$name A.mp4"; val second = "$name B.mp4"
        for (name in listOf(first, second)) share(sample, name, "video/mp4", MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        fun start() = ins.openQaScreen(Intent(ctx, FileFilterActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        var page: Activity = start()
        try {
            tap(page, "file_choose"); press(first)
            wait(page, "file_kind", 40_000)
            tap(page, "mode_${CleanerPrefs.SOURCE_STRICT}")
            ins.runOnMainSync { (find(page, "file_louder") as android.widget.CompoundButton).isChecked = true; (find(page, "file_kind") as ViewGroup).getChildAt(1).performClick() }
            tap(page, "file_add"); press(second)
            until("the list opens") { find(page, "file_row_1") != null && FileWork.open.size == 2 }
            picture("list-remembered")
            // Leaving and coming back.
            fun leave() { ins.runOnMainSync { page.finish() }; until("the page is gone") { page.isDestroyed } }
            leave(); page = start(); wait(page, "file_row_1")
            // Android closed Sukut in between: only what was written down is left.
            leave(); ins.runOnMainSync { FileWork.forgetForTest(); assertTrue(FileWork.items.isEmpty()) }
            page = start(); wait(page, "file_row_1"); until("both are read again") { FileWork.open.size == 2 }
            ins.runOnMainSync {
                val item = FileWork.items.first(); assertEquals(first, item.name); assertEquals(CleanerPrefs.SOURCE_STRICT, item.mode)
                assertTrue(item.audioOnly); assertTrue(item.louder); assertEquals(CleanerPrefs.SOURCE_MUSIC_FILTER, FileWork.items[1].mode)
            }
            tap(page, "file_row_0"); wait(page, "file_drop"); tap(page, "file_drop"); wait(page, "file_row_0"); ins.runOnMainSync { assertEquals(1, FileWork.items.size) }
        } finally { ins.runOnMainSync { page.finish() }; ins.waitForIdleSync() }
    }

    /** Several files at once: each has its own settings, nothing moves in the list, and copies are made while another file is open. */
    @Test fun aListWithSettingsForEachFile() {
        val code = if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("lang") == "ar") "ar" else "en"
        UiPrefs.setLanguage(ctx, code)
        val interview = File(folder, "Interview.webm").also { asset("file-sample.webm", it) }
        val podcast = save(load(sample), "Podcast 7.m4a", 0, 6_000_000, false)
        val broken = File(folder, "Broken.mp4").apply { writeText("not a video") }
        val page = list(arrayListOf(share(sample, sample.name, "video/mp4"), share(interview, "Interview.webm", "video/webm"), share(podcast, "Podcast 7.m4a", "audio/mp4"), share(broken, "Broken.mp4", "video/mp4")))
        val saved = ArrayList<Uri>(); val phone = !wide(page)
        try {
            wait(page, "file_row_3"); if (!phone) waitForPicture(page)
            until("all files are read") { (find(page, "file_save_all") as? android.widget.TextView)?.text?.contains("3") == true }
            picture("list-$code")
            // Another kind of copy must not make any row higher.
            val before = (0..3).map { place(page, "file_row_$it") }
            open(page, 0); waitForPicture(page); picture("file-open-$code")
            ins.runOnMainSync { (find(page, "file_kind") as ViewGroup).getChildAt(1).performClick() }
            tap(page, "mode_${CleanerPrefs.SOURCE_STRICT}")
            open(page, 1); ins.runOnMainSync { assertFalse("the second file has its own mode", find(page, "mode_${CleanerPrefs.SOURCE_STRICT}")!!.isSelected) }
            open(page, 0); ins.runOnMainSync { assertTrue("the first file keeps its mode", find(page, "mode_${CleanerPrefs.SOURCE_STRICT}")!!.isSelected) }
            if (phone) { ins.runOnMainSync { @Suppress("DEPRECATION") page.onBackPressed() }; wait(page, "file_row_0"); SystemClock.sleep(500) }
            assertEquals("no row moves", before, (0..3).map { place(page, "file_row_$it") }); picture("list-kinds-$code")
            open(page, 0); ins.runOnMainSync { (find(page, "file_kind") as ViewGroup).getChildAt(0).performClick() }
            tap(page, "file_save"); press("Use this folder"); press("Allow")
            wait(page, "file_cancel"); open(page, 1); SystemClock.sleep(500)
            picture("list-working-$code")
            ins.runOnMainSync { assertNotNull("another file can be started meanwhile", find(page, "file_save")) }
            if (phone) { tap(page, "file_save"); ins.runOnMainSync { @Suppress("DEPRECATION") page.onBackPressed() }; wait(page, "file_row_0"); SystemClock.sleep(300); picture("list-line-$code") }
            tap(page, "file_save_all"); until("in line") { find(page, "file_cancel_2") != null }
            tap(page, "file_cancel_2"); until("taken out of the line") { find(page, if (phone) "file_ready_2" else "file_remove_2") != null }
            // The page may be closed meanwhile; the copies go on.
            until("both copies are ready", 120_000) { find(page, "file_open_0") != null && find(page, "file_open_1") != null }
            picture("list-ready-$code")
            open(page, 0); tap(page, "mode_${CleanerPrefs.SOURCE_OPTIMIZED}"); until("a change allows another copy") { find(page, "file_save") != null }; picture("file-mix-$code")
            ctx.contentResolver.query(MediaStore.Files.getContentUri("external"), arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME), "relative_path='Movies/'", null, null)?.use { row ->
                while (row.moveToNext()) { println("copy: ${row.getString(1)}"); saved += android.content.ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), row.getLong(0)) } }
        } finally { ins.runOnMainSync { page.finish() }; ins.waitForIdleSync(); saved.forEach { runCatching { ctx.contentResolver.delete(it, null, null) } } }
    }
}
