package com.osama.cleanwave

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.text.TextUtils
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView

/**
 * "Filter a file". Several files make a list; tapping one opens it on a page of its own, with the player and
 * its settings. A single file opens at once. On a tablet the list and the open file share the page.
 * It does not need activation or a computer. What is being filtered lives in [FileWork], not in this page.
 */
internal class FileFilterActivity : Activity(), FileWork.Page {
    private enum class Shape { START, LIST, FILE, WIDE }

    private lateinit var ui: MobileUi
    private lateinit var pages: FrameLayout
    private lateinit var foot: FrameLayout
    /** "Removed", with a way back, for a few seconds. */
    private lateinit var tip: FrameLayout
    private var removed: Pair<FileItem, Int>? = null
    private val work = FileWork
    private var shape = Shape.START
    private var insets: WindowInsets? = null
    private var notice: FrameLayout? = null
    private var heading: TextView? = null
    private var list: LinearLayout? = null
    private var listTitle: TextView? = null
    private var stage: FrameLayout? = null
    private var options: FrameLayout? = null
    private val rows = HashMap<FileItem, RowView>()
    private var preview: FilePreview? = null
    private var position: TouchSeekBar? = null
    private var positionText: TextView? = null
    private var playButton: ImageView? = null
    private var playWait: ProgressBar? = null
    private var dragging = false
    private var resumeAfterDrag = false
    private var progressBar: ProgressBar? = null
    private var progressText: TextView? = null
    private var starting: List<FileItem> = emptyList()
    private val handler = Handler(Looper.getMainLooper())
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var focus: AudioFocusRequest? = null
    private val unplugged = object : BroadcastReceiver() { override fun onReceive(context: Context?, intent: Intent?) { pause() } }
    private var listening = false
    private var wide = false

    override fun attachBaseContext(base: Context) { super.attachBaseContext(UiPrefs.wrapLocale(base)) }

    override fun onCreate(state: Bundle?) {
        setTheme(if (UiPrefs.isDark(this)) R.style.Theme_CleanWave_Dark else R.style.Theme_CleanWave_Light)
        super.onCreate(state); AppNavigation.configurePage(this)
        ui = MobileUi(this); ui.styleBars(); volumeControlStream = AudioManager.STREAM_MUSIC
        if (!work.working) FileExport.cleanUp(this)
        work.restore(this); work.page = this; work.problem = 0
        wide = resources.configuration.screenWidthDp >= WIDE

        pages = FrameLayout(this); tip = FrameLayout(this)
        foot = FrameLayout(this).apply { setBackgroundColor(ui.background) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(ui.background)
            addView(FrameLayout(this@FileFilterActivity).apply {
                addView(pages, FrameLayout.LayoutParams(-1, -1)); addView(tip, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            }, LinearLayout.LayoutParams(-1, 0, 1f)); addView(foot, LinearLayout.LayoutParams(-1, -2))
            // The bar below the page takes the room of the navigation bar while it is there.
            setOnApplyWindowInsetsListener { _, given ->
                val bars = MobileUi.systemBars(given); val shown = foot.visibility == View.VISIBLE
                foot.setPadding(bars[0], 0, bars[2], bars[3])
                tip.setPadding(ui.dp(20) + bars[0], 0, ui.dp(20) + bars[2], ui.dp(12) + if (shown) 0 else bars[3])
                val rest = if (shown) given.inset(0, 0, 0, bars[3]) else given
                insets = rest
                for (i in 0 until pages.childCount) pages.getChildAt(i).dispatchApplyWindowInsets(rest)
                // Both parts have theirs now. Handing the rest on would leave a second gap above the bar.
                @Suppress("DEPRECATION") given.consumeSystemWindowInsets()
            }
        })
        AppNavigation.handleBack(this) { back() }
        @Suppress("DEPRECATION") val before = state?.getParcelableArrayList<Uri>(FILES)
        if (before != null) work.add(this, before) else arrive(shared(intent))
        render()
    }

    @Suppress("DEPRECATION") private fun shared(intent: Intent?): List<Uri> {
        val extra: List<Uri> = when (intent?.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri)
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<android.os.Parcelable>(Intent.EXTRA_STREAM).orEmpty().filterIsInstance<Uri>()
            else -> return emptyList()
        }
        return extra.ifEmpty { uris(intent.clipData) }
    }
    private fun uris(clip: ClipData?) = (0 until (clip?.itemCount ?: 0)).mapNotNull { clip!!.getItemAt(it).uri }
    /** Files from another app. One file opens straight away, also when others are waiting in the list. */
    private fun arrive(uris: List<Uri>) {
        if (uris.isEmpty()) return
        work.add(this, uris)
        if (uris.size == 1) work.items.find { it.uri == uris.first() }?.takeIf { !it.unreadable }?.let { work.current = it }
        work.editing = uris.size == 1; work.trimming = false
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putParcelableArrayList(FILES, ArrayList(work.items.map { it.uri })) }
    override fun onStart() { super.onStart(); if (work.page !== this) { work.page = this; render() } else preview?.wake() }
    override fun onPause() { super.onPause(); work.remember(this) }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) preview?.rest(); settleRemoved(); work.remember(this) }
    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        val next = config.screenWidthDp >= WIDE
        if (next != wide) { wide = next; render() }
    }
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        closePreview()
        if (work.page === this) work.page = null
        super.onDestroy()
    }

    private fun back() {
        if (shape == Shape.FILE && work.items.size > 1) { work.editing = false; work.problem = 0; render(-1) }
        else AppNavigation.closeSettings(this)
    }
    @Deprecated("Legacy back dispatcher") override fun onBackPressed() { back() }

    // Choosing

    private fun ask(intent: Intent, request: Int, problem: Int) {
        try { @Suppress("DEPRECATION") startActivityForResult(intent, request) }
        catch (_: android.content.ActivityNotFoundException) { fail(problem) }
    }
    private fun choose() {
        pause()
        ask(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "audio/*")).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), CHOOSE, R.string.file_unavailable)
    }
    /** Begins in Movies: Android does not hand out the whole Downloads folder. */
    private fun chooseFolder() = ask(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(DocumentsContract.EXTRA_INITIAL_URI,
        work.folder ?: DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Movies")), FOLDER, R.string.file_save_failed)

    /**
     * Puts files in line to be filtered. One file alone gets a name and a place. In a list, the folder is
     * asked for once and each copy gets its own name there.
     */
    private fun begin(items: List<FileItem>) {
        starting = items.filter { !it.busy && !it.unreadable && it.source != null }
        if (starting.isEmpty()) return
        pause()
        if (work.items.size > 1) { if (work.folder == null) chooseFolder() else line(starting, null); return }
        val item = starting.first(); val source = item.source!!
        ask(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type(item))
            .putExtra(Intent.EXTRA_TITLE, FileNames.suggestion(source.name, ending(item))), SAVE, R.string.file_save_failed)
    }
    private fun ending(item: FileItem) = if (item.savesVideo) item.source!!.videoExtension!! else "m4a"
    private fun type(item: FileItem) = if (item.savesVideo) "video/${ending(item)}" else "audio/mp4"

    @Deprecated("Framework activities receive results this way") override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (result != RESULT_OK) return
        val uri = data?.data
        when (request) {
            CHOOSE -> {
                val chosen = uris(data?.clipData).ifEmpty { listOfNotNull(uri) }
                if (chosen.isEmpty()) return
                work.add(this, chosen)
                work.editing = work.items.size == 1; work.problem = 0; render()
            }
            FOLDER -> {
                work.useFolder(this, uri ?: return, getString(R.string.file_folder))
                showOptions(); line(starting, null)
            }
            SAVE -> { uri ?: return; val item = starting.firstOrNull()
                if (item == null || item.busy || item !in work.items) runCatching { DocumentsContract.deleteDocument(contentResolver, uri) } else line(listOf(item), uri) }
        }
    }

    private fun clear() { settleRemoved(); closePreview(); work.clear(this); render(-1) }
    private fun remove(item: FileItem) {
        val open = item === work.current && (shape == Shape.WIDE || shape == Shape.FILE)
        if (open) closePreview()
        work.remove(this, item)
        if (shape == Shape.FILE) { work.editing = false; render(-1) }
        else if (work.items.isEmpty()) render()
        else { paintList(); if (open) { showPlayer(); showOptions() }; paintFoot() }
    }

    /** Swiped out of the list. It can be put back for a moment, with all its settings. */
    private fun swipe(item: FileItem) {
        settleRemoved()
        val open = item === work.current && shape == Shape.WIDE
        if (open) closePreview()
        val at = work.setAside(item); if (at < 0) return
        removed = item to at
        if (work.items.isEmpty()) render()
        else { paintList(); if (open) { showPlayer(); showOptions() }; paintFoot() }
        tip.removeAllViews()
        tip.addView(LinearLayout(this).apply {
            tag = "file_tip"; gravity = Gravity.CENTER_VERTICAL; background = ui.rounded(ui.palette.accentContainer, 18); setPaddingRelative(ui.dp(18), ui.dp(4), ui.dp(6), ui.dp(4))
            elevation = ui.dp(6).toFloat()
            addView(ui.text(R.string.file_removed, 15f, color = ui.palette.onAccentContainer).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ui.button(R.string.file_undo, 0, MobileUi.Tone.TONAL) { undo() }.apply { tag = "file_undo"; textSize = 15f; minHeight = ui.dp(48); minimumHeight = ui.dp(48) })
        }, FrameLayout.LayoutParams(-1, -2))
        SukutTypography.apply(tip); StartupMotion.enter(tip.getChildAt(0))
        handler.postDelayed(settle, 6000)
    }
    private val settle = Runnable { settleRemoved() }
    private fun settleRemoved() { handler.removeCallbacks(settle); tip.removeAllViews(); removed?.let { work.letGo(this, it.first) }; removed = null }
    private fun undo() {
        val (item, at) = removed ?: return
        removed = null; settleRemoved()
        val before = shape; work.putBack(this, item, at)
        if (before != wanted() || shape == Shape.WIDE) render() else { rows.clear(); list?.removeAllViews(); paintList(); paintFoot() }
    }

    /** On a phone the file opens on its own page. On a tablet only the player and the settings change, and nothing moves. */
    private fun select(item: FileItem) {
        if (item.unreadable || shape == Shape.WIDE && item === work.current) return
        closePreview()
        work.current = item; work.trimming = item.source != null && !item.whole; work.problem = 0
        if (shape == Shape.WIDE) { paintProblem(); paintList(); showPlayer(); showOptions(); paintFoot() }
        else { work.editing = true; render(1) }
    }

    override fun loaded(item: FileItem) {
        if (item.unreadable) {
            if (work.items.size == 1) { val problem = item.problem; work.clear(this); work.problem = problem; render(); return }
            if (item === work.current) {
                if (shape == Shape.FILE) { work.editing = false; render(-1); return }
                work.current = work.next(work.items.indexOf(item)); if (work.current == null) { render(); return }
                if (shape == Shape.WIDE) { showPlayer(); showOptions() }
            }
        } else if (item === work.current && (shape == Shape.FILE || shape == Shape.WIDE)) { heading?.text = item.name; showPlayer(); showOptions() }
        paintList(); paintFoot()
    }
    override fun paintItem(item: FileItem) { paintRow(item); paintFoot() }
    override fun paintAll() {
        // A remembered file that no longer exists leaves the list, so the page may need another shape.
        if (shape != wanted() || shape == Shape.FILE && preview == null && work.current?.source != null) { render(); return }
        paintProblem(); paintList(); paintFoot()
    }

    private fun fail(problem: Int) { work.problem = problem; paintProblem() }
    private fun line(items: List<FileItem>, target: Uri?) {
        starting = emptyList()
        work.line(this, items, target)
        paintProblem(); paintList(); paintFoot()
    }
    private fun cancel(item: FileItem) { work.cancel(item); paintRow(item); paintFoot() }

    // Page

    private fun wanted() = when {
        work.items.isEmpty() -> Shape.START
        wide -> Shape.WIDE
        work.editing && work.current != null -> Shape.FILE
        else -> Shape.LIST
    }

    /**
     * Builds the page. [direction] slides it in: 1 when a file is opened, -1 on the way back.
     * Everything else changes only its own part, so nothing moves.
     */
    private fun render(direction: Int = 0) {
        closePreview()
        rows.clear(); heading = null; list = null; listTitle = null; stage = null; options = null
        shape = wanted()
        val open = work.current
        val root = ui.root(1200)
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, ui.dp(10), 0, ui.dp(16))
            addView(ui.iconButton(R.drawable.ic_back, R.string.back) { back() }.apply { tag = "file_back" },
                LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)).apply { marginEnd = ui.dp(14) })
            val single = shape == Shape.FILE && open != null
            addView((if (single) ui.text(open!!.name.ifEmpty { getString(R.string.file_title) }, 19f, true).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE; textDirection = View.TEXT_DIRECTION_FIRST_STRONG; tag = "file_name"
            } else ui.text(R.string.file_title, 26f, true)).apply { isAccessibilityHeading = true; heading = this.takeIf { single } }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(10) })
            // The list has its own way to add files. A single file has no list, so its page offers both.
            if (single) addView(ui.iconButton(R.drawable.file_trash, R.string.file_remove) { work.current?.let(::remove) }.apply { tag = "file_drop" }, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)))
            if (shape != Shape.START && (!single || work.items.size == 1)) addView(ui.iconButton(R.drawable.file_add, R.string.file_add) { choose() }.apply { tag = "file_add" }, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)).apply { if (single) marginStart = ui.dp(8) })
        })
        notice = FrameLayout(this); root.addView(notice, LinearLayout.LayoutParams(-1, -2))
        when (shape) {
            Shape.START -> root.addView(startPage(), LinearLayout.LayoutParams(-1, -2))
            Shape.LIST -> root.addView(listCard(), LinearLayout.LayoutParams(-1, -2))
            Shape.FILE -> { stage = FrameLayout(this); options = FrameLayout(this); root.addView(stage, below(14)); root.addView(options, LinearLayout.LayoutParams(-1, -2)) }
            Shape.WIDE -> {
                stage = FrameLayout(this); options = FrameLayout(this)
                root.addView(LinearLayout(this).apply {
                    isBaselineAligned = false
                    addView(LinearLayout(this@FileFilterActivity).apply {
                        orientation = LinearLayout.VERTICAL; addView(stage, below(16)); addView(listCard(), below(16))
                    }, LinearLayout.LayoutParams(0, -2, 1.7f).apply { marginEnd = ui.dp(20) })
                    addView(options, LinearLayout.LayoutParams(0, -2, 1f))
                }, LinearLayout.LayoutParams(-1, -2))
            }
        }
        paintProblem(); paintList(); showPlayer(); showOptions()
        SukutTypography.apply(root)
        val page = ui.scroll(root)
        insets?.let { page.dispatchApplyWindowInsets(it) }
        StartupMotion.slidePage(pages, page, direction)
        paintFoot()
        pages.requestApplyInsets()
    }
    private fun paintProblem() {
        val notice = notice ?: return
        notice.removeAllViews()
        notice.visibility = if (work.problem != 0) View.VISIBLE else View.GONE
        if (work.problem == 0) return
        notice.addView(ui.notice(ui.palette.warningContainer).apply {
            tag = "file_problem"
            addView(ui.text(work.problem, 15f, color = ui.warning).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE })
        }, FrameLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(16) })
        SukutTypography.apply(notice)
    }

    private fun below(gap: Int) = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(gap) }
    private fun badge(icon: Int, size: Int) = ui.icon(icon, ui.palette.onAccentContainer, size).apply {
        val pad = ui.dp(size) * 3 / 11; setPadding(pad, pad, pad, pad); background = ui.rounded(ui.palette.accentContainer, size * 3 / 10)
    }
    private fun spinner() = ProgressBar(this).apply { indeterminateTintList = ColorStateList.valueOf(ui.accent) }

    private fun startPage(): View {
        val page = AdaptiveColumn(this, ui.dp(640)).apply { orientation = LinearLayout.VERTICAL }
        page.addView(ui.card(24).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(LinearLayout(this@FileFilterActivity).apply {
                gravity = Gravity.CENTER
                addView(badge(R.drawable.file_film, 64)); addView(badge(R.drawable.ic_mix_music, 64).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = ui.dp(12) })
            })
            addView(ui.text(R.string.file_intro, 19f, true).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; setPadding(0, ui.dp(18), 0, ui.dp(18)) }, LinearLayout.LayoutParams(-1, -2))
            addView(ui.button(R.string.file_choose, 0, MobileUi.Tone.FILLED) { choose() }.apply { tag = "file_choose" }, LinearLayout.LayoutParams(-1, -2))
        }, below(16))
        page.addView(ui.group().apply {
            listOf(Triple(R.drawable.file_list, R.string.file_fact_many, R.string.file_fact_many_detail), Triple(R.drawable.ic_headphones, R.string.file_fact_listen, R.string.file_fact_listen_detail),
                Triple(R.drawable.file_shield, R.string.file_fact_safe, R.string.file_fact_safe_detail)).forEachIndexed { i, (icon, title, detail) ->
                if (i > 0) addView(ui.rule(56))
                addView(LinearLayout(this@FileFilterActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
                    addView(ui.icon(icon, ui.accent, 24).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = ui.dp(16) })
                    addView(LinearLayout(this@FileFilterActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(ui.text(title, 16f, true), LinearLayout.LayoutParams(-1, -2)); addView(ui.text(detail, 14f, color = ui.secondary), LinearLayout.LayoutParams(-1, -2))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                })
            }
        }, LinearLayout.LayoutParams(-1, -2))
        return FrameLayout(this).apply { addView(page, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL)) }
    }

    // The list

    private fun listCard() = ui.group().apply {
        tag = "file_list"
        addView(LinearLayout(this@FileFilterActivity).apply {
            gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(ui.dp(16), ui.dp(8), ui.dp(6), ui.dp(4))
            addView(ui.icon(R.drawable.file_list, ui.accent, 20).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = ui.dp(10) })
            listTitle = ui.text("", 16f, true); addView(listTitle, LinearLayout.LayoutParams(0, -2, 1f))
            addView(flat(R.drawable.file_trash, R.string.file_clear) { clear() }.apply { tag = "file_clear" })
        })
        list = LinearLayout(this@FileFilterActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(6), 0, ui.dp(6), ui.dp(6)) }
        addView(list, LinearLayout.LayoutParams(-1, -2))
    }
    private fun flat(icon: Int, name: Int, action: () -> Unit) = ui.iconButton(icon, name, action).apply {
        background = ui.pressable(0, 22); imageTintList = ColorStateList.valueOf(ui.secondary)
        layoutParams = LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)); val pad = ui.dp(12); setPadding(pad, pad, pad, pad)
    }

    /** Brings the rows in line with the list. Rows that stay are only updated, so nothing flickers. */
    private fun paintList() {
        val list = list ?: return
        rows.keys.filter { it !in work.items }.forEach { list.removeView(rows.remove(it)!!.outer) }
        work.items.forEach { item -> rows.getOrPut(item) { RowView(item).also { list.addView(it.outer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(2) }) } }.paint() }
        listTitle?.text = getString(R.string.file_list, work.items.size.toString())  // the same digits as in the times
    }
    private fun paintRow(item: FileItem) { rows[item]?.paint() }

    /** Short enough for one line, whatever is chosen: a sound copy of a video is shown by a note, not by more words. */
    private fun detail(item: FileItem): String = when {
        item.state == FileState.FAILED -> getString(item.problem)
        item.state == FileState.WAITING -> getString(R.string.file_waiting)
        item.state == FileState.SAVING -> getString(R.string.file_filtering)
        item.state == FileState.SAVED -> getString(R.string.file_done)
        item.source == null -> getString(R.string.file_reading)
        else -> "\u2068" + (if (item.whole) FileNames.time(item.endUs) else "\u2066${FileNames.time(item.startUs)} – ${FileNames.time(item.endUs)}\u2069") + "\u2069  ·  " + getString(AudioModes.mode(item.mode).label)
    }
    private fun soundOnly(item: FileItem) = item.source?.video != null && item.audioOnly

    private inner class RowView(private val item: FileItem) {
        private val roomy = shape != Shape.WIDE
        private val fill = ui.rounded(ui.cardColor, 16)
        private val tile = FrameLayout(this@FileFilterActivity).apply { background = ui.rounded(ui.palette.accentContainer, 10); clipToOutline = true }
        private val name = ui.text("", if (roomy) 16f else 15f, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE; textDirection = View.TEXT_DIRECTION_FIRST_STRONG }
        private val note = ui.icon(R.drawable.ic_mix_music, ui.secondary, 15)
        private val text = ui.text("", if (roomy) 14f else 13f, color = ui.secondary).apply { ellipsize = TextUtils.TruncateAt.END }
        private val part = ProgressBar(this@FileFilterActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = ColorStateList.valueOf(ui.accent); progressBackgroundTintList = ColorStateList.valueOf(ui.dividerColor); minimumHeight = ui.dp(3); maxHeight = ui.dp(3)
        }
        private val side = LinearLayout(this@FileFilterActivity).apply { gravity = Gravity.CENTER_VERTICAL }
        private var shown = ""
        val root = LinearLayout(this@FileFilterActivity).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = ui.dp(if (roomy) 76 else 62); setPaddingRelative(ui.dp(10), ui.dp(9), 0, ui.dp(2))
            background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(ui.palette.ripple), fill, ui.rounded(-1, 16))
            isFocusable = true
            addView(tile, LinearLayout.LayoutParams(ui.dp(if (roomy) 76 else 64), ui.dp(if (roomy) 50 else 40)))
            addView(LinearLayout(this@FileFilterActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(name, LinearLayout.LayoutParams(-1, -2))
                addView(LinearLayout(this@FileFilterActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(note.apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = ui.dp(6) }); addView(text, LinearLayout.LayoutParams(0, -2, 1f))
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(if (roomy) 2 else 0) })
                addView(part, LinearLayout.LayoutParams(-1, ui.dp(3)).apply { topMargin = ui.dp(4) })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(12) })
            addView(side)
            setOnClickListener { ui.tap(this); select(item) }
        }
        val outer = SwipeRow(this@FileFilterActivity, root, View(this@FileFilterActivity).apply { background = ui.rounded(ui.palette.warningContainer, 16) },
            ui.icon(R.drawable.file_trash, ui.warning) to ui.icon(R.drawable.file_trash, ui.warning), getString(R.string.file_remove)) { swipe(item) }
        fun paint() {
            val at = work.items.indexOf(item); val selected = !roomy && item === work.current; val sound = soundOnly(item)
            root.tag = "file_row_$at"; root.isSelected = selected; root.isClickable = !item.unreadable
            fill.setColor(if (selected) ui.palette.accentContainer else ui.cardColor); fill.setStroke(if (selected) ui.dp(1) else 0, ui.accent)
            name.text = item.name.ifEmpty { "…" }; text.text = detail(item)
            text.maxLines = if (item.state == FileState.FAILED) 3 else 1
            note.visibility = if (sound && item.state == FileState.READY) View.VISIBLE else View.GONE
            root.contentDescription = listOfNotNull(name.text, text.text, if (sound) getString(R.string.file_save_audio) else null).joinToString(", ")
            text.setTextColor(when (item.state) { FileState.FAILED -> ui.warning; FileState.SAVED -> ui.readyColor; else -> ui.secondary })
            part.visibility = if (item.state == FileState.SAVING) View.VISIBLE else View.INVISIBLE  // its room stays, so no row moves
            progress()
            val key = "${item.state}$at${item.source != null}${item.picture != null}"
            if (key == shown) return
            shown = key
            tile.removeAllViews()
            val picture = item.picture
            if (picture != null) tile.addView(ImageView(this@FileFilterActivity).apply { setImageBitmap(picture); scaleType = ImageView.ScaleType.CENTER_CROP; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, FrameLayout.LayoutParams(-1, -1))
            else tile.addView(ui.icon(if (if (item.source != null) item.source?.video != null else item.name.substringAfterLast('.').lowercase() in FILMS) R.drawable.file_film else R.drawable.ic_mix_music, ui.palette.onAccentContainer, 22), FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER))
            side.removeAllViews()
            if (item.state == FileState.READY && item.source == null) side.addView(spinner(), LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)))
            if (item.busy) side.addView(flat(R.drawable.file_close, R.string.cancel) { cancel(item) }.apply { tag = "file_cancel_$at" })
            else {
                if (item.state == FileState.SAVED) side.addView(flat(R.drawable.ic_play, R.string.file_play) { play(item) }.apply { tag = "file_open_$at" })
                if (!roomy || item.unreadable) side.addView(flat(R.drawable.file_close, R.string.file_remove) { remove(item) }.apply { tag = "file_remove_$at" })
                else side.addView(ui.icon(R.drawable.ic_chevron, ui.secondary, 18).apply { alpha = .7f; (layoutParams as LinearLayout.LayoutParams).apply { marginStart = ui.dp(6); marginEnd = ui.dp(12) }; if (ui.rtl) rotation = 180f; tag = "file_ready_$at" })
            }
            SukutTypography.apply(root)
        }
        fun progress() { part.progress = ((item.export?.progress ?: 0f) * 1000).toInt() }
    }

    private fun follow() {
        handler.removeCallbacks(tick)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        tick.run()
    }
    private val tick = object : Runnable {
        override fun run() {
            rows.values.forEach { it.progress() }
            val export = work.current?.export
            progressBar?.progress = ((export?.progress ?: 0f) * 1000).toInt()
            progressText?.text = if (work.current?.state == FileState.SAVING) "${((export?.progress ?: 0f) * 100).toInt()}%" else ""
            if (work.working) handler.postDelayed(this, 250) else if (preview?.playing != true) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // The open file

    private fun changed(item: FileItem) {
        item.reopen()
        if (item === work.current) preview?.setMix(item.mix)
        paintRow(item); paintFoot()
    }
    private fun useForAll() {
        val from = work.current ?: return
        work.items.filter { it !== from && !it.unreadable && !it.busy }.forEach {
            it.mode = from.mode; it.background = from.background; it.gains = from.gains?.copyOf(); it.louder = from.louder; it.boost = from.boost
            if (it.source?.videoExtension != null) it.audioOnly = from.audioOnly
            it.reopen()
        }
        paintList(); paintFoot()
    }

    /** The player: the picture, its controls, before and after, and trimming on the same timeline. */
    private fun showPlayer() {
        val place = stage ?: return; val item = work.current ?: return; val source = item.source
        closePreview()
        val card = ui.group().apply { tag = "file_preview" }
        // Side by side with the list, every file gets the same room, so the page doesn't move from one to the next.
        val several = shape == Shape.WIDE && work.items.size > 1
        val tallest = resources.displayMetrics.heightPixels * (if (wide) 1 else 2) / (if (wide) 2 else 5)
        val video = source?.video
        val ratio = video?.let { it.width.toFloat() / it.height } ?: (16f / 9)
        val screen = AspectFrame(this, ratio, tallest, if (several || video == null) 16f / 9 else ratio)
        card.addView(screen, LinearLayout.LayoutParams(-1, -2))
        if (source == null) { screen.addView(FrameLayout(this).apply { addView(spinner(), FrameLayout.LayoutParams(ui.dp(40), ui.dp(40), Gravity.CENTER)) }); swap(place, card); return }
        val player = FilePreview(this, source, object : FilePreview.Listener {
            override fun onPosition(us: Long) { if (!dragging) showPosition(us) }
            override fun onState(playing: Boolean, preparing: Boolean) = showPlaying(playing, preparing)
            override fun onProblem(problem: FileProblem) = fail(problem.text)
        }).apply { setMix(item.mix); setEnd(item.endUs) }
        preview = player
        if (video != null) {
            screen.setBackgroundColor(if (several) ui.palette.cardAlt else 0xFF000000.toInt())
            screen.addView(FrameLayout(this).apply {
                var still: View? = null
                addView(TextureView(this@FileFilterActivity).apply {
                    tag = "file_picture"
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        private var shown: Surface? = null
                        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) { shown = Surface(texture); if (preview === player) player.setSurface(shown) }
                        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) { still?.visibility = View.GONE; player.pictureArrived() }
                        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean { if (preview === player) player.setSurface(null); shown?.release(); shown = null; return true }
                    }
                }, FrameLayout.LayoutParams(-1, -1))
                // The small picture stands in until the player has drawn its own, instead of a black flash.
                item.picture?.let { picture -> still = ImageView(this@FileFilterActivity).apply { setImageBitmap(picture); scaleType = ImageView.ScaleType.FIT_XY; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                    addView(still, FrameLayout.LayoutParams(-1, -1)) }
            })
        } else screen.addView(FrameLayout(this).apply { addView(badge(R.drawable.ic_mix_music, 76), FrameLayout.LayoutParams(ui.dp(76), ui.dp(76), Gravity.CENTER)) })
        card.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(12))
            if (item.name.isNotEmpty() && shape == Shape.WIDE && !several) addView(ui.text(item.name, 15f, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE; textDirection = View.TEXT_DIRECTION_FIRST_STRONG }, below(8))
            addView(controls(source, player), LinearLayout.LayoutParams(-1, -2))
            addView(SegmentedChoice(this@FileFilterActivity, listOf(getString(R.string.file_original), getString(R.string.file_filtered)), if (player.original) 0 else 1, icons = listOf(R.drawable.ic_volume, R.drawable.home_filter)) {
                player.original = it == 0
            }.apply { tag = "file_compare" }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) })
        })
        if (source.durationUs >= 2_000_000) { card.addView(ui.rule(16)); card.addView(trimCard(item, source, player), LinearLayout.LayoutParams(-1, -2)) }
        swap(place, card)
        player.seek(item.positionUs.coerceIn(item.startUs, item.endUs))
    }
    private fun swap(place: FrameLayout, view: View) { SukutTypography.apply(view); place.removeAllViews(); place.addView(view, FrameLayout.LayoutParams(-1, -2)) }

    /** Everything that decides what this file's copy becomes, in one card. */
    private fun showOptions() {
        val place = options ?: return; val item = work.current ?: return; val source = item.source
        val card = ui.group().apply { tag = "file_options" }
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14)) }
        fun heading(name: Int, first: Boolean = false) = inner.addView(ui.sectionLabel(name).apply { setPaddingRelative(ui.dp(4), ui.dp(if (first) 0 else 18), ui.dp(4), ui.dp(8)) })
        heading(R.string.file_mode, first = true)
        val background = mixCard(item, false); val gains = mixCard(item, true)
        fun sliders() {
            background.visibility = if (item.mode == CleanerPrefs.SOURCE_OPTIMIZED && item.gains == null) View.VISIBLE else View.GONE
            gains.visibility = if (item.mode == CleanerPrefs.SOURCE_OPTIMIZED && item.gains != null) View.VISIBLE else View.GONE
        }
        lateinit var tiles: ModeTiles
        tiles = ModeTiles(this, AudioModes.filtering, inside = true) { if (it != item.mode) { item.mode = it; tiles.select(it); sliders(); changed(item) } }
        tiles.select(item.mode); sliders()
        inner.addView(tiles, LinearLayout.LayoutParams(-1, -2)); inner.addView(background, LinearLayout.LayoutParams(-1, -2)); inner.addView(gains, LinearLayout.LayoutParams(-1, -2))
        inner.addView(louder(item), LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(14) })
        // In a list the choice stays in its place for a sound file too, so the page doesn't move between files.
        if (source?.video != null || work.items.size > 1) {
            val picture = source == null || source.videoExtension != null
            heading(R.string.file_save_as)
            inner.addView(SegmentedChoice(this, listOf(getString(R.string.file_save_video), getString(R.string.file_save_audio)), if (picture && !item.audioOnly) 0 else 1, icons = listOf(R.drawable.file_film, R.drawable.ic_mix_music)) {
                item.audioOnly = it == 1; changed(item)
            }.apply { tag = "file_kind"; if (!picture) { getChildAt(0).isEnabled = false; getChildAt(0).alpha = .4f } }, LinearLayout.LayoutParams(-1, -2))
            if (source?.video != null && source.videoExtension == null) inner.addView(ui.text(R.string.file_video_kept_out, 14f, color = ui.secondary).apply { setPaddingRelative(ui.dp(4), ui.dp(8), ui.dp(4), 0) }, LinearLayout.LayoutParams(-1, -2))
        }
        card.addView(inner, LinearLayout.LayoutParams(-1, -2))
        if (work.items.size > 1) {
            card.addView(ui.rule())
            card.addView(ui.row(R.drawable.file_copy, getString(R.string.file_same), chevron = false) { useForAll(); done(card) }.apply { tag = "file_same" })
            if (work.folder != null) { card.addView(ui.rule(60)); card.addView(ui.row(R.drawable.home_folder, getString(R.string.file_folder), ui.valueText(work.folderName)) { starting = emptyList(); chooseFolder() }.apply { tag = "file_folder" }) }
        }
        swap(place, card)
    }
    /** Amplification for this file: a switch, and the level while it is on. It is heard at once and goes into the copy. */
    private fun louder(item: FileItem) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = ui.rounded(ui.palette.cardAlt, 16); setPaddingRelative(ui.dp(14), ui.dp(4), ui.dp(10), ui.dp(4))
        val level = LinearLayout(this@FileFilterActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, ui.dp(4), ui.dp(4), 0); visibility = if (item.louder) View.VISIBLE else View.GONE }
        val toggle = SukutSwitch(this@FileFilterActivity).apply { tag = "file_louder"; contentDescription = getString(R.string.amplification); isChecked = item.louder }
        addView(LinearLayout(this@FileFilterActivity).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = ui.dp(52)
            addView(ui.icon(R.drawable.ic_amplify, ui.accent, 22).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = ui.dp(12) })
            addView(ui.text(R.string.amplification, 15f, true), LinearLayout.LayoutParams(0, -2, 1f)); addView(toggle, LinearLayout.LayoutParams(-2, -2))
            isClickable = true; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; setOnClickListener { toggle.toggle() }
        }, LinearLayout.LayoutParams(-1, -2))
        slider(level, R.string.amplification_level, 0, ui.accent, CleanerPrefs.MAX_AMPLIFICATION_DB, "file_boost", { item.boost }, { "+$it dB" }) { item.boost = it.coerceAtLeast(1); changed(item) }.min = 1
        addView(level, LinearLayout.LayoutParams(-1, -2))
        toggle.setOnCheckedChangeListener { _, on -> if (on != item.louder) { item.louder = on; level.visibility = if (on) View.VISIBLE else View.GONE; changed(item) } }
    }
    /** The row says for a moment that the settings were passed on: the other files are on another page. */
    private fun done(card: View) {
        val icon = (card.findViewWithTag<LinearLayout>("file_same")?.getChildAt(0) as? ImageView) ?: return
        icon.setImageResource(R.drawable.ic_check); icon.imageTintList = ColorStateList.valueOf(ui.readyColor)
        handler.postDelayed({ icon.setImageResource(R.drawable.file_copy); icon.imageTintList = ColorStateList.valueOf(ui.palette.secondary) }, 1600)
    }

    /** What can be done with the open file, or with the whole list. It stays in sight below the page. */
    private fun paintFoot() {
        progressBar = null; progressText = null
        val open = work.open; val before = foot.visibility; val several = work.items.size > 1
        val item = work.current.takeIf { shape == Shape.FILE || shape == Shape.WIDE }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fun side(view: View, weight: Float) = row.addView(view, LinearLayout.LayoutParams(0, -2, weight).apply { if (row.childCount > 0) marginStart = ui.dp(10) })
        fun slim(view: TextView) = view.apply { textSize = 15f; setPaddingRelative(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10)); maxLines = 2 }
        fun all(tone: MobileUi.Tone) = slim(ui.button(R.string.file_all, 0, tone) { begin(work.open) }).apply { text = getString(R.string.file_all, open.size.toString()); tag = "file_save_all" }
        if (item != null) {
            if (item.busy) side(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; background = ui.rounded(ui.cardColor, 18); setPaddingRelative(ui.dp(14), ui.dp(4), ui.dp(4), ui.dp(4))
                addView(LinearLayout(this@FileFilterActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(LinearLayout(this@FileFilterActivity).apply {
                        addView(ui.text(detail(item), 14f, true), LinearLayout.LayoutParams(0, -2, 1f))
                        progressText = ui.text("", 14f, true, ui.accent).apply { textDirection = View.TEXT_DIRECTION_LTR; tag = "file_progress"; fontFeatureSettings = "tnum" }; addView(progressText)
                    })
                    progressBar = ProgressBar(this@FileFilterActivity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progressTintList = ColorStateList.valueOf(ui.accent); progressBackgroundTintList = ColorStateList.valueOf(ui.dividerColor) }
                    addView(progressBar, LinearLayout.LayoutParams(-1, ui.dp(12)))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(flat(R.drawable.file_close, R.string.cancel) { cancel(item) }.apply { tag = "file_cancel" })
            }, 1.4f)
            else if (item.state == FileState.SAVED) {
                side(slim(ui.button(R.string.file_play, R.drawable.ic_play, MobileUi.Tone.FILLED) { play(item) }).apply { tag = "file_done" }, 1f)
                side(slim(ui.button(R.string.file_share, R.drawable.file_share, MobileUi.Tone.TONAL) { share(item) }).apply { tag = "file_share" }, 1f)
            }
            if (shape == Shape.WIDE && several && open.any { it !== item }) side(all(MobileUi.Tone.TONAL), 1f)
            if (!item.busy && item.state != FileState.SAVED) side(slim(ui.button(if (several) R.string.file_this else R.string.file_save, 0, MobileUi.Tone.FILLED) { begin(listOf(item)) }).apply {
                tag = "file_save"; isEnabled = item.source != null; alpha = if (isEnabled) 1f else .5f }, 1.4f)
        } else if (shape == Shape.LIST) {
            val busy = work.items.filter { it.busy }
            if (busy.isNotEmpty()) side(slim(ui.button(R.string.file_stop, R.drawable.file_close, MobileUi.Tone.PLAIN) { busy.forEach(work::cancel); paintList(); paintFoot() }).apply { tag = "file_stop" }, 1f)
            if (open.isNotEmpty()) side(all(MobileUi.Tone.FILLED), 1.4f)
        }
        foot.removeAllViews(); foot.visibility = if (row.childCount == 0) View.GONE else View.VISIBLE
        if (before != foot.visibility) foot.requestApplyInsets()
        if (row.childCount > 0) {
            foot.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(ui.rule())
                addView(FrameLayout(this@FileFilterActivity).apply { setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(10)); addView(row, FrameLayout.LayoutParams(if (wide) ui.dp(560) else -1, -2, Gravity.END)) }, LinearLayout.LayoutParams(-1, -2))
            }, FrameLayout.LayoutParams(-1, -2))
            SukutTypography.apply(foot)
        }
        if (work.working) follow()
    }

    private fun mime(item: FileItem) = if (item.savedVideo) "video/${item.source?.videoExtension ?: "mp4"}" else "audio/mp4"
    private fun play(item: FileItem) { pause(); send(Intent(Intent.ACTION_VIEW).setDataAndType(item.saved ?: return, mime(item))) }
    private fun share(item: FileItem) {
        val uri = item.saved ?: return
        send(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime(item)).putExtra(Intent.EXTRA_STREAM, uri).apply {
            clipData = ClipData.newRawUri(null, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, null))
    }
    private fun send(intent: Intent) {
        try { startActivity(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
        catch (_: android.content.ActivityNotFoundException) { fail(R.string.file_no_player) }
        catch (_: SecurityException) { fail(R.string.file_unavailable) }
    }

    /** Time runs from left to right in every language, as in other players. */
    private fun controls(source: FileSource, player: FilePreview): View = LinearLayout(this).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR; gravity = Gravity.CENTER_VERTICAL
        addView(FrameLayout(this@FileFilterActivity).apply {
            playButton = ui.iconButton(R.drawable.ic_play, R.string.file_play) { if (player.playing) pause() else play() }.apply {
                tag = "file_play"; background = ui.circle(ui.accent); imageTintList = ColorStateList.valueOf(ui.palette.onAccent)
                val pad = ui.dp(13); setPadding(pad, pad, pad, pad)
            }
            addView(playButton, FrameLayout.LayoutParams(-1, -1))
            playWait = spinner().apply { visibility = View.GONE; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            addView(playWait, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(ui.dp(50), ui.dp(50)))
        addView(LinearLayout(this@FileFilterActivity).apply {
            orientation = LinearLayout.VERTICAL
            position = TouchSeekBar(this@FileFilterActivity).apply {
                max = (source.durationUs / 1000).coerceIn(1, Int.MAX_VALUE.toLong()).toInt(); tag = "file_position"; contentDescription = getString(R.string.file_position)
                setKeyProgressIncrement(5000.coerceAtMost(max))
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar: SeekBar?) { dragging = true; resumeAfterDrag = player.playing; player.pause() }
                    override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        positionText?.text = FileNames.time(progress * 1000L)
                        if (!dragging) player.seek(progress * 1000L)
                    }
                    override fun onStopTrackingTouch(bar: SeekBar?) {
                        dragging = false; player.seek((bar?.progress ?: 0) * 1000L); if (resumeAfterDrag) play()
                    }
                })
                SliderStyle.wide(this, ui); layoutDirection = View.LAYOUT_DIRECTION_LTR
            }
            addView(position, LinearLayout.LayoutParams(-1, ui.dp(44)))
            addView(LinearLayout(this@FileFilterActivity).apply {
                setPadding(ui.dp(15), 0, ui.dp(15), 0)
                positionText = time(0); addView(positionText, LinearLayout.LayoutParams(0, -2, 1f)); addView(time(source.durationUs))
            }, LinearLayout.LayoutParams(-1, -2))
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }
    private fun time(us: Long) = ui.text(FileNames.time(us), 13f, color = ui.secondary).apply { textDirection = View.TEXT_DIRECTION_LTR; gravity = Gravity.LEFT; fontFeatureSettings = "tnum" }

    private fun mixCard(item: FileItem, advanced: Boolean) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(ui.dp(4), ui.dp(16), ui.dp(4), 0)
        val names = if (advanced) intArrayOf(R.string.voice, R.string.music, R.string.background) else intArrayOf(R.string.background_level)
        val icons = if (advanced) intArrayOf(R.drawable.ic_mix_voice, R.drawable.ic_mix_music, R.drawable.ic_mix_background) else intArrayOf(R.drawable.ic_mix_background)
        val colors = if (advanced) intArrayOf(ui.accent, ModeStyle.buffer(2, ui.dark), ModeStyle.buffer(1, ui.dark)) else intArrayOf(ModeStyle.buffer(1, ui.dark))
        names.indices.forEach { stem ->
            slider(this, names[stem], icons[stem], colors[stem], if (advanced) 31 else 30, "file_mix_$stem",
                { if (!advanced) item.background + 20 else item.gains?.get(stem).let { gain -> if (gain == null || gain <= CleanerPrefs.MUTE_DB) 0 else gain + 21 } },
                { step -> val db = if (advanced) step - 21 else step - 20; if (advanced && step == 0) getString(R.string.muted) else "${if (db > 0) "+" else ""}$db dB" }) { step ->
                if (advanced) item.gains = item.gains?.copyOf()?.also { it[stem] = if (step == 0) CleanerPrefs.MUTE_DB else step - 21 } else item.background = step - 20
                changed(item)
            }
        }
    }

    private fun slider(card: LinearLayout, name: Int, icon: Int, color: Int, steps: Int, label: String, value: () -> Int, text: (Int) -> String, commit: (Int) -> Unit): TouchSeekBar {
        val shown = ui.text(text(value()), 14f, true, color).apply { textDirection = View.TEXT_DIRECTION_LTR; fontFeatureSettings = "tnum" }
        card.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (icon != 0) addView(ui.icon(icon, color, 22).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = ui.dp(10) })
            addView(ui.text(name, 14f, true, color), LinearLayout.LayoutParams(0, -2, 1f)); addView(shown)
        })
        val bar = TouchSeekBar(this).apply {
            max = steps; progress = value(); tag = label; contentDescription = getString(name)
            var tracking = false
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar?) { tracking = true }
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) { shown.text = text(progress); if (fromUser && !tracking) commit(progress) }
                override fun onStopTrackingTouch(bar: SeekBar?) { tracking = false; commit(progress) }
            })
        }
        SliderStyle.wide(bar, ui, color); card.addView(bar, LinearLayout.LayoutParams(-1, ui.dp(56)))
        return bar
    }

    private fun trimCard(item: FileItem, source: FileSource, player: FilePreview): View {
        val seconds = (source.durationUs / 1_000_000).toInt()
        val value = ui.valueText(getString(R.string.file_trim_whole)).apply { textDirection = View.TEXT_DIRECTION_LOCALE }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(10)); visibility = if (work.trimming) View.VISIBLE else View.GONE }
        fun label() {
            value.text = if (item.startUs == 0L && item.endUs == source.durationUs) getString(R.string.file_trim_whole)
                // Isolated, so the start stays on the left in Arabic too.
                else "\u2066${FileNames.time(item.startUs)} – ${FileNames.time(item.endUs)}\u2069"
        }
        lateinit var start: TouchSeekBar; lateinit var end: TouchSeekBar
        if (seconds >= 2) {
            start = slider(panel, R.string.file_trim_start, 0, ui.accent, seconds, "file_trim_start", { (item.startUs / 1_000_000).toInt() }, { FileNames.time(it * 1_000_000L) }) { chosen ->
                val at = chosen.coerceAtMost(((item.endUs / 1_000_000).toInt() - 1).coerceAtLeast(0)); start.progress = at
                item.startUs = at * 1_000_000L; label(); player.seek(item.startUs); changed(item)
                if (source.videoExtension != null) Thread({
                    // Show the point that will really be used when the picture is kept.
                    val cut = runCatching { source.videoCut(at * 1_000_000L) }.getOrNull() ?: return@Thread
                    handler.post { if (preview === player && item.startUs == at * 1_000_000L && !item.audioOnly) { item.startUs = cut; start.progress = (cut / 1_000_000).toInt(); label(); player.seek(cut); changed(item) } }
                }, "sukut-file-cut").start()
            }
            end = slider(panel, R.string.file_trim_end, 0, ui.accent, seconds, "file_trim_end", { (item.endUs / 1_000_000).toInt() }, { FileNames.time(it * 1_000_000L) }) { chosen ->
                val at = chosen.coerceAtLeast((item.startUs / 1_000_000).toInt() + 1).coerceAtMost(seconds); end.progress = at
                item.endUs = if (at == seconds) source.durationUs else at * 1_000_000L; label(); player.setEnd(item.endUs); changed(item)
            }
            start.layoutDirection = View.LAYOUT_DIRECTION_LTR; end.layoutDirection = View.LAYOUT_DIRECTION_LTR
            if (source.videoExtension != null) panel.addView(ui.text(R.string.file_trim_picture, 13f, color = ui.secondary).apply { setPadding(0, 0, 0, ui.dp(6)) })
        }
        label()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (seconds < 2) { visibility = View.GONE; return@apply }
            lateinit var chevron: View
            val row = ui.row(R.drawable.file_cut, getString(R.string.file_trim), value) {
                work.trimming = !work.trimming; panel.visibility = if (work.trimming) View.VISIBLE else View.GONE
                chevron.rotation = if (work.trimming) -90f else if (ui.rtl) 180f else 0f
            }.apply { tag = "file_trim" }
            chevron = row.getChildAt(row.childCount - 1)
            addView(row); addView(panel)
        }
    }

    private fun showPosition(us: Long) {
        work.current?.positionUs = us
        position?.progress = (us / 1000).toInt(); positionText?.text = FileNames.time(us)
    }
    private fun showPlaying(playing: Boolean, preparing: Boolean) {
        playButton?.apply { setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play); contentDescription = getString(if (playing) R.string.file_pause else R.string.file_play) }
        playWait?.visibility = if (preparing) View.VISIBLE else View.GONE
        if (!playing) leaveAudio()
    }

    // Sharing the speaker with other apps

    private fun play() {
        val player = preview ?: return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setOnAudioFocusChangeListener({ if (it <= AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK && it != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) pause() }, handler).build()
        if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        focus?.let { audio.abandonAudioFocusRequest(it) }; focus = request
        if (!listening) { listening = true; registerReceiver(unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)) }
        val item = work.current ?: return
        if (player.positionUs < item.startUs || player.positionUs >= item.endUs - 100_000) player.seek(item.startUs)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        player.play()
    }
    private fun pause() { preview?.pause() }
    private fun leaveAudio() {
        focus?.let { audio.abandonAudioFocusRequest(it) }; focus = null
        if (listening) { listening = false; unregisterReceiver(unplugged) }
        if (!work.working) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    private fun closePreview() {
        preview?.let { it.release() }; preview = null; leaveAudio()
        position = null; positionText = null; playButton = null; playWait = null; dragging = false
    }

    private companion object {
        const val CHOOSE = 71
        const val SAVE = 72
        const val FOLDER = 73
        const val FILES = "files"
        const val WIDE = 840
        val FILMS = setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp", "avi", "ts")
    }
}

/** Keeps the picture's shape inside an area of the shape [room], up to a height that leaves room for the controls. */
internal class AspectFrame(context: Context, private val ratio: Float, private val tallest: Int, private val room: Float = ratio) : FrameLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = (width / room).toInt().coerceIn(1, tallest)
        setMeasuredDimension(width, height)
        val inner = minOf(width, (height * ratio).toInt()).coerceAtLeast(1)
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec((inner / ratio).toInt().coerceIn(1, height), MeasureSpec.EXACTLY))
    }
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        for (i in 0 until childCount) getChildAt(i).let { val x = (right - left - it.measuredWidth) / 2; val y = (bottom - top - it.measuredHeight) / 2; it.layout(x, y, x + it.measuredWidth, y + it.measuredHeight) }
    }
}
