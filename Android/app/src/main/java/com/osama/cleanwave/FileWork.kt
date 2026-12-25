package com.osama.cleanwave

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import org.json.JSONArray
import org.json.JSONObject

internal enum class FileState { READY, WAITING, SAVING, SAVED, FAILED }

/** One recording in the list. Every file has its own settings. */
internal class FileItem(val uri: Uri) {
    var name = ""; var source: FileSource? = null; var picture: Bitmap? = null
    var state = FileState.READY; var problem = 0
    /** It can't be opened at all, so there is nothing to choose or save. */
    var unreadable = false
    /** Taken out of the list a moment ago; it can still come back. */
    var aside = false
    /** It was in the list the last time, too. */
    var remembered = false
    var mode = CleanerPrefs.SOURCE_MUSIC_FILTER; var background = -10; var gains: IntArray? = null; var audioOnly = false
    /** Makes the filtered sound louder. The level is kept while it is off. */
    var louder = false; var boost = 6
    var startUs = 0L; var endUs = 0L; var positionUs = 0L
    var export: FileExport? = null; var stopped = false; var target: Uri? = null; var saved: Uri? = null; var savedVideo = false
    val mix get() = FileMix.of(mode, background, gains, if (louder) boost else 0)
    val busy get() = state == FileState.WAITING || state == FileState.SAVING
    val savesVideo get() = !audioOnly && source?.videoExtension != null
    val whole get() = startUs == 0L && endUs == source?.durationUs
    /** A finished copy no longer matches after a change, so the file can be filtered again. The copy itself stays. */
    fun reopen() { if (!busy && !unreadable) { state = FileState.READY; problem = 0 } }
    fun learn(from: FileSource) {
        source = from; if (from.name.isNotEmpty()) name = from.name
        if (endUs == 0L || endUs > from.durationUs || startUs >= endUs) { startUs = 0; endUs = from.durationUs }
        if (from.videoExtension == null) audioOnly = true
    }
}

/**
 * The files being filtered. There is one list for the whole app: it is still there, with every setting, when
 * the page is opened again, also after Android has closed Sukut. Copies are made while the page is closed, too.
 * Only addresses and settings are written down, in a place that is never backed up.
 */
internal object FileWork {
    interface Page { fun loaded(item: FileItem); fun paintAll(); fun paintItem(item: FileItem) }

    val items = ArrayList<FileItem>()
    var current: FileItem? = null
    /** On a phone the open file has the page to itself. */
    var editing = false
    var folder: Uri? = null; private set
    var folderName = ""; private set
    var problem = 0
    var trimming = false
    var working = false; private set
    var page: Page? = null
    /** Home shows that copies are being made. */
    var onWorking: (() -> Unit)? = null
    val open get() = items.filter { !it.unreadable && !it.busy && it.state != FileState.SAVED && it.source != null }

    private val main = Handler(Looper.getMainLooper())
    private var loading = false
    private var restored = false
    private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private const val READ_WRITE = READ or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    // The list

    fun add(context: Context, uris: List<Uri>): List<FileItem> {
        val app = context.applicationContext
        val fresh = uris.distinct().filter { uri -> items.none { it.uri == uri } }.map { uri ->
            // Files from Android's picker may be kept. Those from a Share menu are only lent.
            runCatching { app.contentResolver.takePersistableUriPermission(uri, READ) }
            FileItem(uri).apply {
                mode = CleanerPrefs.sourcePreset(app); background = CleanerPrefs.optimizedBackground(app)
                if (CleanerPrefs.advancedMix(app)) gains = IntArray(3) { CleanerPrefs.advancedGain(app, it) }
            }
        }
        if (fresh.isEmpty()) return fresh
        items += fresh; problem = 0
        if (current == null) current = fresh.first()
        loadNext(app)
        return fresh
    }
    fun remove(context: Context, item: FileItem) { if (setAside(item) >= 0) drop(context.applicationContext, item) }
    /** Takes a file out of the list, so that it can still be put back. Returns its place. */
    fun setAside(item: FileItem): Int {
        val at = items.indexOf(item); if (at < 0) return at
        if (item.busy) cancel(item)
        items.removeAt(at); item.aside = true
        if (item === current) { current = next(at); trimming = false }
        if (items.isEmpty()) { current = null; editing = false }
        return at
    }
    fun putBack(context: Context, item: FileItem, at: Int) {
        if (!item.aside) return
        item.aside = false
        if (items.any { it.uri == item.uri }) { drop(context.applicationContext, item); return }
        items.add(at.coerceIn(0, items.size), item)
        if (current == null) current = item
        loadNext(context.applicationContext)
    }
    /** The file that was set aside will not come back. */
    fun letGo(context: Context, item: FileItem) { if (item.aside) drop(context.applicationContext, item) }
    fun clear(context: Context) { items.toList().forEach { remove(context, it) }; current = null; editing = false; trimming = false; problem = 0; remember(context) }
    fun next(from: Int): FileItem? = (items.drop(from) + items.take(from)).firstOrNull { !it.unreadable }
    private fun drop(app: Context, item: FileItem) {
        item.aside = false; item.stopped = true; item.export?.cancelled = true
        if (item.state != FileState.SAVING) item.source?.release()
        listOfNotNull(item.uri, item.saved).forEach { uri -> runCatching { app.contentResolver.releasePersistableUriPermission(uri, READ) } }
    }
    fun useFolder(context: Context, uri: Uri, unnamed: String) {
        val resolver = context.contentResolver
        folder?.takeIf { it != uri }?.let { old -> runCatching { resolver.releasePersistableUriPermission(old, READ_WRITE) } }
        runCatching { resolver.takePersistableUriPermission(uri, READ_WRITE) }
        folder = uri
        folderName = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrDefault("").substringAfterLast('/').substringAfterLast(':').ifEmpty { unnamed }
    }

    // Remembering

    private fun notes(context: Context) = File(context.applicationContext.noBackupFilesDir, "file-list.json")

    fun remember(context: Context) {
        val kept = context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(HashSet()) { it.uri }
        val list = JSONArray()
        items.filter { it.uri in kept && !it.unreadable }.forEach { item -> list.put(JSONObject().apply {
            put("uri", item.uri.toString()); put("name", item.name); put("mode", item.mode); put("background", item.background)
            item.gains?.let { put("gains", JSONArray(it.toList())) }
            put("louder", item.louder); put("boost", item.boost); put("audio", item.audioOnly); put("start", item.startUs); put("end", item.endUs); put("at", item.positionUs)
            if (item.state == FileState.SAVED) item.saved?.let { put("saved", it.toString()); put("video", item.savedVideo) }
            if (item === current) put("open", true)
        }) }
        val file = notes(context)
        runCatching {
            if (list.length() == 0 && folder == null) { file.delete(); return }
            val next = File(file.path + ".new")
            next.writeText(JSONObject().put("files", list).put("editing", editing).put("folder", folder?.toString() ?: "").put("folderName", folderName).toString())
            next.renameTo(file)
        }
    }

    /** Brings back the list of the last time, once for each start of Sukut. */
    fun restore(context: Context) {
        if (restored) return
        restored = true
        val app = context.applicationContext
        val text = runCatching { notes(app).readText() }.getOrNull() ?: return
        runCatching {
            val kept = app.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(HashSet()) { it.uri }
            val all = JSONObject(text); val list = all.getJSONArray("files")
            all.optString("folder").takeIf { it.isNotEmpty() }?.let(Uri::parse)?.takeIf { it in kept }?.let { folder = it; folderName = all.optString("folderName") }
            for (i in 0 until list.length()) {
                val from = list.getJSONObject(i); val uri = Uri.parse(from.getString("uri"))
                if (uri !in kept || items.any { it.uri == uri }) continue
                items += FileItem(uri).apply {
                    remembered = true; name = from.optString("name")
                    mode = from.optInt("mode", mode).takeIf { id -> AudioModes.filtering.any { it.id == id } } ?: mode
                    background = from.optInt("background", background).coerceIn(-20, 10)
                    gains = from.optJSONArray("gains")?.takeIf { it.length() == 3 }?.let { values -> IntArray(3) { values.getInt(it).coerceIn(CleanerPrefs.MUTE_DB, 10) } }
                    louder = from.optBoolean("louder"); boost = from.optInt("boost", boost).coerceIn(1, CleanerPrefs.MAX_AMPLIFICATION_DB); audioOnly = from.optBoolean("audio")
                    startUs = from.optLong("start").coerceAtLeast(0); endUs = from.optLong("end").coerceAtLeast(0); positionUs = from.optLong("at").coerceAtLeast(0)
                    from.optString("saved").takeIf { it.isNotEmpty() }?.let { saved = Uri.parse(it); savedVideo = from.optBoolean("video"); state = FileState.SAVED }
                    if (from.optBoolean("open")) current = this
                }
            }
            if (current == null) current = items.firstOrNull()
            editing = current != null && (all.optBoolean("editing") || items.size == 1)
        }
        loadNext(app)
    }
    /** For tests: forgets what this start of the app has already read. */
    internal fun forgetForTest() { items.forEach { it.source?.release() }; items.clear(); current = null; editing = false; folder = null; folderName = ""; restored = false }

    // Opening

    /** Opens the files of the list one at a time, the shown one first. */
    private fun loadNext(app: Context) {
        if (loading) return
        fun waits(item: FileItem) = item.source == null && !item.unreadable
        val item = current?.takeIf(::waits) ?: items.firstOrNull(::waits) ?: return
        loading = true
        Thread({
            var source: FileSource? = null; var problem = 0; var picture: Bitmap? = null; var gone = false
            val name = runCatching { FileSource.nameOf(app, item.uri).first }.getOrDefault("")
            try { source = FileSource.load(app, item.uri) } catch (e: FileProblem) { problem = e.text } catch (_: Exception) { problem = R.string.file_unavailable }
            if (source != null) {
                picture = runCatching { still(source) }.getOrNull()
                if (item.remembered) item.saved?.let { copy -> gone = runCatching { app.contentResolver.openFileDescriptor(copy, "r")!!.close() }.isFailure }
            }
            main.post {
                loading = false
                if (item !in items) source?.release()
                else if (source == null && item.remembered) { remove(app, item); page?.paintAll() }  // It was deleted or moved meanwhile.
                else {
                    if (name.isNotEmpty()) item.name = name
                    if (gone) { item.saved = null; if (item.state == FileState.SAVED) item.state = FileState.READY }
                    if (source != null) { item.learn(source); item.picture = picture } else { item.unreadable = true; item.state = FileState.FAILED; item.problem = problem }
                    page?.loaded(item)
                }
                loadNext(app)
            }
        }, "sukut-file-open").start()
    }

    /** A small picture from a little after the start, or the cover of a sound file. */
    private fun still(source: FileSource): Bitmap? = MediaMetadataRetriever().run {
        try {
            source.open().use { setDataSource(it.fileDescriptor) }
            val video = source.video ?: return embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inSampleSize = 2 }) }
            val scale = 240f / maxOf(video.width, video.height)
            getScaledFrameAtTime(source.durationUs / 10, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, (video.width * scale).toInt().coerceAtLeast(1), (video.height * scale).toInt().coerceAtLeast(1))
        } finally { release() }
    }

    // Saving

    fun line(context: Context, files: List<FileItem>, target: Uri?) {
        files.forEach { if (!it.busy && it in items) { it.state = FileState.WAITING; it.problem = 0; it.stopped = false; it.target = target } }
        problem = 0
        workOn(context.applicationContext)
    }
    fun cancel(item: FileItem) {
        item.stopped = true
        if (item.state == FileState.WAITING) item.state = FileState.READY else item.export?.cancelled = true
    }

    /** Makes the copies one after the other. More files can join the line meanwhile. */
    private fun workOn(app: Context) {
        if (working) return
        val item = items.firstOrNull { it.state == FileState.WAITING }; val source = item?.source
        if (item == null || source == null) return
        working = true; item.state = FileState.SAVING
        val video = item.savesVideo; val ending = if (video) source.videoExtension!! else "m4a"
        val export = FileExport(app, source, item.mix, FileRange(item.startUs, item.endUs), video)
        item.export = export
        page?.paintItem(item); onWorking?.invoke()
        val folder = folder
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
            var problem = 0; var stopped = false; var target = item.target
            try {
                if (target == null) target = DocumentsContract.createDocument(app.contentResolver, DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder)),
                    if (video) "video/$ending" else "audio/mp4", FileNames.suggestion(source.name, ending)) ?: throw FileProblem(R.string.file_save_failed)
                export.save(target)
            } catch (e: FileProblem) { problem = e.text } catch (_: CancellationException) { stopped = true }
            catch (_: Exception) { problem = R.string.file_save_failed } catch (_: OutOfMemoryError) { problem = R.string.file_save_failed }
            main.post {
                working = false; item.export = null
                item.state = if (stopped) FileState.READY else if (problem != 0) FileState.FAILED else FileState.SAVED
                item.problem = problem
                if (item.state == FileState.SAVED) {
                    item.saved = target; item.savedVideo = video
                    runCatching { app.contentResolver.takePersistableUriPermission(target!!, READ) }
                }
                if (item !in items && !item.aside) source.release()
                remember(app)
                workOn(app)
                page?.paintAll(); onWorking?.invoke()
            }
        }, "sukut-file-save").start()
    }
}
