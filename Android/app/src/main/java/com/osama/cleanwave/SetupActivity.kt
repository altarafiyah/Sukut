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

/** USB activation and sound setup. */
class SetupActivity : Activity() {
    private lateinit var ui: MobileUi
    private lateinit var setupHeading: LinearLayout
    private lateinit var pages: FrameLayout
    private lateinit var navigationHost: FrameLayout
    private lateinit var stepCounter: TextView
    private val progressBars=mutableListOf<LinearLayout>()
    private var progressSignature=""
    private var page = 0
    private var background = true
    private var backgroundDone = false
    private val ready get() = if (background) 4 else 3
    private val last get() = ready + 1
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
        page = (state?.getInt("page") ?: intent.getIntExtra("page", 0)).coerceIn(0, last)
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
        state.putInt("page", page); state.putBoolean("background", background); activation.save(state); super.onSaveInstanceState(state)
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); refreshConnection() }
    override fun onResume() {
        super.onResume()
        if (appearance != UiPrefs.signature(this)) { recreate(); return }
        activation.resume()
        if (background && page == 3 && backgroundDone != BackgroundAccess.unrestricted(this)) render()
        refreshConnection()
    }
    override fun onPause() { activation.pause(); super.onPause() }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results); activation.permissionsResult(code, results)
    }
    override fun onDestroy() {
        AppNavigation.unregisterActivationHost(this)
        WorkerConnection.removeListener(received); WorkerConnection.removeListener(dead)
        activation.destroy(); super.onDestroy()
    }
    private fun back() {
        if (page == 1 && guide?.back() == true) return
        if (page == 1) activation.cancel()
        if (page > 0) { page--; render(-1) } else AppNavigation.closeSetup(this)
    }

    private fun render(direction: Int = 0) {
        guide?.save(guideState); guide = null
        nextButton = null; notificationAction = null
        setupHeading.visibility=View.VISIBLE
        stepCounter.text=getString(R.string.setup_step,page+1,last+1)
        progressSignature=""
        val root = AdaptiveColumn(this, ui.dp(680)).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(16))
        }

        if (page == 0) {
            root.addView(ui.brandIcon(72), LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)).apply { bottomMargin = ui.dp(20) })
        }
        // The activation guide supplies its own headings. Performance explains each setting inline.
        if (page != 1) {
            val title = when (page) {
                0 -> R.string.setup_welcome
                2 -> R.string.engine_performance
                ready -> R.string.setup_ready_title
                last -> R.string.setup_toggles_title
                else -> R.string.background_title
            }
            root.addView(ui.text(title, 30f, true).apply {
                isAccessibilityHeading = true; includeFontPadding = true
            }, LinearLayout.LayoutParams(-1, -2))
            if (page == 2) root.addView(ui.space(20))
            else {
                val body = when (page) {
                    0 -> R.string.setup_welcome_body
                    ready -> R.string.setup_ready_body
                    last -> R.string.setup_toggles_body
                    else -> R.string.background_body
                }
                root.addView(ui.text(TextAccents.color(this, getString(body)), 16f, color = ui.secondary).apply {
                    setPadding(0, ui.dp(8), 0, ui.dp(24)); setLineSpacing(ui.dp(3).toFloat(), 1f)
                })
            }
        }
        when (page) {
            0 -> root.addView(ui.card(16).apply {
                addView(ui.text(R.string.setup_language, 15f, true))
                val languages = arrayOf(UiPrefs.LANGUAGE_SYSTEM, UiPrefs.LANGUAGE_ENGLISH, UiPrefs.LANGUAGE_ARABIC)
                addView(SegmentedChoice(this@SetupActivity,
                    listOf(getString(R.string.system_default), getString(R.string.english_native), getString(R.string.arabic_native)),
                    languages.indexOf(UiPrefs.language(this@SetupActivity)).coerceAtLeast(0)) { which ->
                    UiPrefs.setLanguage(this@SetupActivity, languages[which]); recreate()
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) })
            })
            1 -> root.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                notificationAction = activation.notificationButton(ui).also { addView(it) }
                addView(ui.space(12))
                guide = WorkerGuide.Controller(this@SetupActivity, guideState, showProgress=false,
                    pair = { activation.begin(LocalActivationService.PAIR, true) },
                    cancelPair = { activation.cancel() }, changed = { refreshConnection() })
                addView(guide!!.view)
            })
            2 -> root.addView(EnginePerformance.choices(this))
            last -> root.addView(SetupToggles.page(this, ui))
            ready -> {
                // Sukut rests by itself when nothing plays; say it once here instead of showing a Standby state.
                root.addView(ui.card(14).apply {
                    tag = "setup_rest_note"
                    addView(LinearLayout(this@SetupActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(ui.icon(R.drawable.ic_sleep, ui.accent, 22))
                        addView(ui.text(R.string.setup_rest_note, 14f, color = ui.secondary), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(12) })
                    })
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(12) })
                root.addView(AudioHelp.modeCards(this))
                root.addView(ui.text("ادعوا لخالي بالرَّحمة، ولزوجته بالشِّفاء،\nولجميع المسلمين.", 17f, color = ui.palette.highlight).apply {
                    textDirection = View.TEXT_DIRECTION_RTL
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    gravity = Gravity.CENTER
                    includeFontPadding = true
                    setPaddingRelative(ui.dp(8), ui.dp(28), ui.dp(8), ui.dp(10))
                }, LinearLayout.LayoutParams(-1, -2))
            }
            else -> {
                backgroundDone = BackgroundAccess.unrestricted(this)
                root.addView(BackgroundAccess.page(this, ui, done = backgroundDone))
            }
        }
        val navigation = AdaptiveColumn(this, ui.dp(680)).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(10))
            if (page > 0) addView(ui.button(R.string.back, 0, MobileUi.Tone.PLAIN) { back() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.actionGapPx })
            nextButton = ui.button(if (page == last) R.string.finish_setup else R.string.next, 0, MobileUi.Tone.FILLED) {
                if (page == last) {
                    UiPrefs.finishSetup(this@SetupActivity)
                    // This page has just offered the toggles, so Home does not ask about them again.
                    getSharedPreferences("cleanwave_state", MODE_PRIVATE).edit().putBoolean("quick_tile_prompted_v1", true).apply()
                    AppNavigation.finishActivation(this@SetupActivity)
                } else {
                    if (page == 1) {
                        if (guide?.next() != true) { refreshConnection(); return@button }
                        activation.cancel()
                    }
                    page++; render(1)
                }
            }
            addView(nextButton, LinearLayout.LayoutParams(0, -2, if (page > 0) 1.4f else 1f))
        }
        navigationHost.removeAllViews()
        navigationHost.addView(navigation,FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_HORIZONTAL))
        // Arabic paragraphs need their side inset back after the paddings set above.
        SukutTypography.apply(root)
        StartupMotion.slidePage(pages,ui.scroll(root),direction)
        refreshConnection()
    }

    private fun updateProgress() {
        val count=if(page==1)guide?.progressCount?:1 else 1
        val selected=guide?.progressIndex?:0
        val signature="$page:$count:$selected"
        if(signature==progressSignature)return
        progressSignature=signature
        progressBars.forEachIndexed {index,slot->
            slot.removeAllViews()
            val parts=if(index==1 && page==1)count else 1
            repeat(parts) {part->slot.addView(View(this).apply {
                tag="setup_progress_${index}_$part"
                isSelected=index<page || index==page && (index!=1 || part<=selected)
                background=ui.rounded(if(isSelected)ui.accent else ui.dividerColor,2)
            },LinearLayout.LayoutParams(0,ui.dp(4),1f).apply {if(part>0)marginStart=ui.dp(3)})}
        }
        stepCounter.text=if(page==1 && guide!=null)getString(R.string.setup_activation_progress,2,last+1,selected+1,count) else getString(R.string.setup_step,page+1,last+1)
    }
    private fun refreshConnection() {
        updateProgress()
        if (page != 1) return
        guide?.refresh()
        updateProgress()
        notificationAction?.visibility = if(activation.notificationsBlocked) View.VISIBLE else View.GONE
        val canNext = guide?.canNext == true
        nextButton?.setText(guide?.nextLabel ?: R.string.next)
        nextButton?.isEnabled = canNext; nextButton?.alpha = if (canNext) 1f else .45f
    }
}
