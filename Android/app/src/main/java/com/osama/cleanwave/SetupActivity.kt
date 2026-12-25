package com.osama.cleanwave

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * One small thing at a time: the language, what Sukut sounds like, that it filters files too, and only then the
 * activation. Modes are heard here, not explained.
 */
class SetupActivity : Activity() {
    private lateinit var ui: MobileUi
    private lateinit var setupHeading: LinearLayout
    private lateinit var pages: FrameLayout
    private lateinit var navigationHost: FrameLayout
    private lateinit var stepCounter: TextView
    private val progressBars=mutableListOf<LinearLayout>()
    private var progressSignature=""
    private enum class Page { WELCOME, EXAMPLE, FILES, ACTIVATE, BACKGROUND, TOGGLES, READY }
    private var page = Page.WELCOME
    private var background = true
    private var backgroundDone = false
    // Real time comes first. Files are an extra, so they come near the end.
    private val steps get() = listOf(Page.WELCOME, Page.EXAMPLE, Page.ACTIVATE, Page.BACKGROUND, Page.TOGGLES, Page.FILES, Page.READY).filter { it != Page.BACKGROUND || background }
    private val last get() = steps.size - 1
    private var example: SetupExample? = null
    private var exampleState = Bundle()
    private var appearance = ""
    private var nextButton: TextView? = null
    private var guide: WorkerGuide.Controller? = null
    private var guideState = Bundle()
    private lateinit var activation: LocalActivationFlow
    private var notificationAction: View? = null
    private val received = WorkerConnection.OnChanged { refreshConnection() }
    private val dead = WorkerConnection.OnChanged { refreshConnection() }
    override fun attachBaseContext(base: Context) { super.attachBaseContext(UiPrefs.wrapLocale(base)) }
    override fun onCreate(state: Bundle?) {
        setTheme(if (UiPrefs.isDark(this)) R.style.Theme_CleanWave_Dark else R.style.Theme_CleanWave_Light)
        super.onCreate(state)
        AppNavigation.registerActivationHost(this)
        AppNavigation.configurePage(this)
        background = state?.getBoolean("background", true)
            ?: BackgroundAccess.needed(BackgroundAccess.family(), BackgroundAccess.unrestricted(this))
        page = Page.entries[(state?.getInt("page", 0) ?: intent.getIntExtra("page", 0)).coerceIn(0, Page.entries.size - 1)]
        exampleState = state?.getBundle("example") ?: Bundle()
        // The computer has just opened Sukut to activate it: begin where that can be seen.
        if (state == null && LocalActivationState.computerPending) page = Page.ACTIVATE
        guideState = state?.getBundle("activation_guide") ?: Bundle()
        appearance = UiPrefs.signature(this)
        ui = MobileUi(this); ui.styleBars()
        activation = LocalActivationFlow(this, state, { refreshConnection() }, { refreshConnection() })
        val screen=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL; setBackgroundColor(ui.background)
            setOnApplyWindowInsetsListener { view,insets ->
                val bars=MobileUi.systemBars(insets)
                // The extra gap belongs to Android 15 and later; older versions keep their own spacing.
                view.setPadding(bars[0],bars[1],bars[2],bars[3]+if(android.os.Build.VERSION.SDK_INT>=35)ui.dp(8) else 0)
                insets.inset(bars[0],bars[1],bars[2],bars[3])
            }
        }
        setupHeading=AdaptiveColumn(this,ui.dp(680)).apply {
            tag="setup_progress_header"; orientation=LinearLayout.VERTICAL
            setPadding(ui.dp(20),ui.dp(16),ui.dp(20),ui.dp(12))
            stepCounter=ui.text("",13f,true,ui.secondary).apply {
                tag="setup_step_counter"; accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
            }; addView(stepCounter)
            addView(LinearLayout(this@SetupActivity).apply {
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                repeat(last + 1) { index ->
                    val bar=LinearLayout(this@SetupActivity).apply {tag="setup_progress_$index"}
                    progressBars.add(bar)
                    addView(bar,LinearLayout.LayoutParams(0,ui.dp(4),1f).apply { if(index>0)marginStart=ui.dp(6) })
                }
            },LinearLayout.LayoutParams(-1,-2).apply { topMargin=ui.dp(10) })
        }
        screen.addView(FrameLayout(this).apply { addView(setupHeading,FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_HORIZONTAL)) })
        pages=FrameLayout(this).apply { tag="setup_pages"; setBackgroundColor(ui.background) }
        screen.addView(pages,LinearLayout.LayoutParams(-1,0,1f))
        navigationHost=FrameLayout(this).apply { tag="setup_navigation"; setBackgroundColor(ui.background) }
        screen.addView(navigationHost,LinearLayout.LayoutParams(-1,-2))
        setContentView(screen)
        render()
        AppNavigation.handleBack(this) { back() }
        WorkerConnection.addListener(received); WorkerConnection.addListener(dead)
        
    }
    @Deprecated("Android 12 and earlier; newer versions use AppNavigation.handleBack")
    @Suppress("DEPRECATION")
    override fun onBackPressed() = back()
    override fun onSaveInstanceState(state: Bundle) {
        guide?.save(guideState); state.putBundle("activation_guide", guideState)
        example?.save(exampleState); state.putBundle("example", exampleState)
        state.putInt("page", page.ordinal); state.putBoolean("background", background); activation.save(state); super.onSaveInstanceState(state)
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); refreshConnection() }
    override fun onResume() {
        super.onResume()
        if (appearance != UiPrefs.signature(this)) { recreate(); return }
        activation.resume()
        if (page == Page.BACKGROUND && backgroundDone != BackgroundAccess.unrestricted(this)) render()
        refreshConnection()
    }
    override fun onPause() { example?.pause(); activation.pause(); super.onPause() }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results); activation.permissionsResult(code, results)
    }
    override fun onDestroy() {
        AppNavigation.unregisterActivationHost(this)
        WorkerConnection.removeListener(received); WorkerConnection.removeListener(dead)
        example?.close(); activation.destroy(); super.onDestroy()
    }
    private fun back() {
        if (page == Page.ACTIVATE && guide?.back() == true) return
        if (page == Page.ACTIVATE) activation.cancel()
        if (page != Page.WELCOME) go(-1) else AppNavigation.closeSetup(this)
    }
    private fun go(direction: Int) { page = steps[(steps.indexOf(page) + direction).coerceIn(0, last)]; render(direction) }

    private fun render(direction: Int = 0) {
        guide?.save(guideState); guide = null
        example?.let { it.save(exampleState); it.close() }; example = null
        nextButton = null; notificationAction = null
        setupHeading.visibility=View.VISIBLE
        stepCounter.text=getString(R.string.setup_step,steps.indexOf(page)+1,last+1)
        progressSignature=""
        val root = AdaptiveColumn(this, ui.dp(680)).apply {
            orientation = LinearLayout.VERTICAL; tag = "setup_${page.name.lowercase()}"
            setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(16))
        }

        if (page == Page.WELCOME) {
            root.addView(ui.brandIcon(72), LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)).apply { bottomMargin = ui.dp(20) })
        }
        // The activation guide supplies its own headings.
        val title = when (page) {
            Page.WELCOME -> R.string.setup_welcome
            Page.EXAMPLE -> R.string.example_title
            Page.FILES -> R.string.files_title
            Page.ACTIVATE -> 0
            Page.BACKGROUND -> R.string.background_title
            Page.TOGGLES -> R.string.setup_toggles_title
            Page.READY -> R.string.setup_done_title
        }
        val body = when (page) {
            Page.WELCOME -> R.string.setup_welcome_body
            Page.EXAMPLE, Page.ACTIVATE -> 0
            Page.FILES -> R.string.files_body
            Page.BACKGROUND -> R.string.background_body
            Page.TOGGLES -> R.string.setup_toggles_body
            Page.READY -> R.string.setup_done_body
        }
        if (title != 0) root.addView(ui.text(title, 30f, true).apply {
            isAccessibilityHeading = true; includeFontPadding = true
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(if (body == 0) 18 else 0) })
        if (body != 0) root.addView(ui.text(TextAccents.color(this, getString(body)), 16f, color = ui.secondary).apply {
            setPadding(0, ui.dp(8), 0, ui.dp(24)); setLineSpacing(ui.dp(3).toFloat(), 1f)
        })
        when (page) {
            Page.WELCOME -> root.addView(ui.card(16).apply {
                addView(ui.text(R.string.setup_language, 15f, true))
                val languages = arrayOf(UiPrefs.LANGUAGE_SYSTEM, UiPrefs.LANGUAGE_ENGLISH, UiPrefs.LANGUAGE_ARABIC)
                addView(SegmentedChoice(this@SetupActivity,
                    listOf(getString(R.string.system_default), getString(R.string.english_native), getString(R.string.arabic_native)),
                    languages.indexOf(UiPrefs.language(this@SetupActivity)).coerceAtLeast(0)) { which ->
                    UiPrefs.setLanguage(this@SetupActivity, languages[which]); recreate()
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) })
            })
            Page.EXAMPLE -> root.addView(SetupExample(this, ui, exampleState).also { example = it }.view(), LinearLayout.LayoutParams(-1, -2))
            Page.FILES -> root.addView(filesPage(), LinearLayout.LayoutParams(-1, -2))
            Page.ACTIVATE -> root.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                notificationAction = activation.notificationButton(ui).also { addView(it) }
                addView(ui.space(12))
                guide = WorkerGuide.Controller(this@SetupActivity, guideState, showProgress=false,
                    pair = { activation.begin(LocalActivationService.PAIR, true) },
                    cancelPair = { activation.cancel() }, changed = { refreshConnection() })
                addView(guide!!.view)
            })
            Page.BACKGROUND -> {
                backgroundDone = BackgroundAccess.unrestricted(this)
                root.addView(BackgroundAccess.page(this, ui, done = backgroundDone))
            }
            Page.TOGGLES -> root.addView(SetupToggles.page(this, ui))
            Page.READY -> root.addView(readyPage(), LinearLayout.LayoutParams(-1, -2))
        }
        val navigation = AdaptiveColumn(this, ui.dp(680)).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(10))
            if (page != Page.WELCOME) addView(ui.button(R.string.back, 0, MobileUi.Tone.PLAIN) { back() }.apply { tag = "setup_back" },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.actionGapPx })
            nextButton = ui.button(if (page == Page.READY) R.string.finish_setup else R.string.next, 0, MobileUi.Tone.FILLED) {
                if (page == Page.READY) {
                    UiPrefs.finishSetup(this@SetupActivity)
                    // This page has just offered the toggles, so Home does not ask about them again.
                    getSharedPreferences("cleanwave_state", MODE_PRIVATE).edit().putBoolean("quick_tile_prompted_v1", true).apply()
                    AppNavigation.finishActivation(this@SetupActivity)
                } else {
                    if (page == Page.ACTIVATE) {
                        if (guide?.next() != true) { refreshConnection(); return@button }
                        activation.cancel()
                    }
                    go(1)
                }
            }.apply { tag = "setup_next" }
            addView(nextButton, LinearLayout.LayoutParams(0, -2, if (page != Page.WELCOME) 1.4f else 1f))
        }
        navigationHost.removeAllViews()
        navigationHost.addView(navigation,FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_HORIZONTAL))
        // Arabic paragraphs need their side inset back after the paddings set above.
        SukutTypography.apply(root)
        StartupMotion.slidePage(pages,ui.scroll(root),direction)
        refreshConnection()
    }

    /** Where file filtering is found: a small picture of Home with its folder, and sharing from other apps. */
    private fun filesPage() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(ui.card(16).apply {
            tag = "setup_files_where"; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            fun button(icon: Int, here: Boolean) = ui.icon(icon, if (here) ui.palette.onAccentContainer else ui.secondary, 48).apply {
                val pad = ui.dp(13); setPadding(pad, pad, pad, pad); if (!here) alpha = .45f
                background = ui.rounded(if (here) ui.palette.accentContainer else ui.palette.cardAlt, 24).apply { if (here) setStroke(ui.dp(2), ui.accent) }
            }
            addView(LinearLayout(this@SetupActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.text(R.string.app_name, 22f, true), LinearLayout.LayoutParams(0, -2, 1f))
                for ((icon, here) in listOf(R.drawable.home_folder to true, R.drawable.home_help to false, R.drawable.home_settings to false))
                    addView(button(icon, here), LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)).apply { marginStart = ui.dp(8) })
            }, LinearLayout.LayoutParams(-1, -2))
            addView(PowerButton(this@SetupActivity, ui.palette, 104).apply { isClickable = false; isFocusable = false; alpha = .35f },
                LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(14); bottomMargin = ui.dp(4) })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(12) })
        addView(ui.group().apply {
            addView(ui.row(R.drawable.home_folder, getString(R.string.files_home), chevron = false, onClick = null)); addView(ui.rule(60))
            addView(ui.row(R.drawable.file_share, getString(R.string.files_share), chevron = false, onClick = null))
        }, LinearLayout.LayoutParams(-1, -2))
    }
    private fun readyPage() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(ui.card(0).apply {
            clipToOutline = true; setPadding(0, ui.dp(18), 0, ui.dp(18))
            addView(FrameLayout(this@SetupActivity).apply {
                val mode = CleanerPrefs.sourcePreset(this@SetupActivity)
                addView(WaveView(this@SetupActivity).apply { rest = 1f; show(SoundWaves.mode(mode, true, backgroundDb = CleanerPrefs.optimizedBackground(this@SetupActivity))) }, FrameLayout.LayoutParams(-1, ui.dp(150), Gravity.CENTER))
                addView(PowerButton(this@SetupActivity, ui.palette, 132).apply { setMode(mode, ModeStyle.audio(mode, ui.dark)); isClickable = false; isFocusable = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            }, LinearLayout.LayoutParams(-1, -2))
        }, LinearLayout.LayoutParams(-1, -2))
        addView(ui.text("ادعوا لخالي بالرَّحمة، ولزوجته بالشِّفاء،\nولجميع المسلمين.", 20f, color = ui.palette.highlight).apply {
            tag = "setup_dua"
            textDirection = View.TEXT_DIRECTION_RTL
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            gravity = Gravity.CENTER
            includeFontPadding = true
            setLineSpacing(ui.dp(6).toFloat(), 1f)
            setPaddingRelative(ui.dp(8), ui.dp(32), ui.dp(8), ui.dp(10))
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun updateProgress() {
        val at=steps.indexOf(page);val activating=steps.indexOf(Page.ACTIVATE)
        val count=if(page==Page.ACTIVATE)guide?.progressCount?:1 else 1
        val selected=guide?.progressIndex?:0
        val signature="$page:$count:$selected"
        if(signature==progressSignature)return
        progressSignature=signature
        progressBars.forEachIndexed {index,slot->
            slot.removeAllViews()
            val parts=if(index==activating && page==Page.ACTIVATE)count else 1
            repeat(parts) {part->slot.addView(View(this).apply {
                tag="setup_progress_${index}_$part"
                isSelected=index<at || index==at && (index!=activating || part<=selected)
                background=ui.rounded(if(isSelected)ui.accent else ui.dividerColor,2)
            },LinearLayout.LayoutParams(0,ui.dp(4),1f).apply {if(part>0)marginStart=ui.dp(3)})}
        }
        stepCounter.text=if(page==Page.ACTIVATE && guide!=null)getString(R.string.setup_activation_progress,at+1,last+1,selected+1,count) else getString(R.string.setup_step,at+1,last+1)
    }
    private fun refreshConnection() {
        // The computer is activating this phone: show it, from whichever page.
        if (LocalActivationState.computerPending && !WorkerConnection.ready && page != Page.ACTIVATE) { page = Page.ACTIVATE; render(1); return }
        updateProgress()
        if (page != Page.ACTIVATE) return
        guide?.refresh()
        updateProgress()
        notificationAction?.visibility = if(activation.notificationsBlocked) View.VISIBLE else View.GONE
        val canNext = guide?.canNext == true
        nextButton?.setText(guide?.nextLabel ?: R.string.next)
        nextButton?.isEnabled = canNext; nextButton?.alpha = if (canNext) 1f else .45f
    }
}
