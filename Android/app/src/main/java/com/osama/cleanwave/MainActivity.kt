package com.osama.cleanwave

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/**
 * Home: a flat power control that says what Sukut is doing, the three filtering
 * modes as tiles, and one Playback row. Sized to fit a normal phone screen
 * without scrolling. Built once; refresh() only changes text, colours and
 * visibility of existing views.
 */
class MainActivity : Activity() {
    private var welcome: Dialog? = null
    private var hideNotification: Dialog? = null
    private val askToHideNotification = Runnable {
        if (resumed && hasWindowFocus() && hideNotification?.isShowing != true && SukutNotification.shouldAsk(this))
            hideNotification = SukutNotification.ask(this, ui)
    }
    private lateinit var ui: MobileUi
    private lateinit var home: BounceScrollView
    private lateinit var hero: LinearLayout
    private lateinit var heroFill: GradientDrawable
    /** The power card: its fill and a soft glow in the mode colour while Sukut is on. */
    private var heroBackdrop: HeroBackdrop? = null
    private var fileButton: android.widget.ImageView? = null
    private lateinit var power: PowerButton
    private lateinit var statusText: TextView
    private lateinit var statusDetail: TextView
    private lateinit var statusAction: TextView
    private lateinit var overloadTip: View
    private lateinit var overloadDetail: android.widget.TextView
    private lateinit var bufferingAction: TextView
    private lateinit var bluetoothNotice: TextView
    private lateinit var modeTiles: ModeTiles
    private lateinit var backgroundPanel: LinearLayout
    private lateinit var backgroundSlider: SeekBar
    private lateinit var backgroundValue: TextView
    private lateinit var qualityValue: RainbowBrandView
    private lateinit var qualityDetail: TextView
    private lateinit var workerBadge: TextView
    private lateinit var qualityRow: View
    private var paintedBuffer = -1
    private var trackingBackground = false
    private lateinit var advancedPanel: LinearLayout
    private val advancedSliders = mutableListOf<SeekBar>()
    private val advancedValues = mutableListOf<TextView>()
    private val trackingAdvanced = BooleanArray(3)
    private var advancedDialog: Dialog? = null
    private var modeHelpDialog: Dialog? = null
    private var performanceDialog: Dialog? = null
    private var cpuConfirmation: Dialog? = null
    private var resumed = false
    private var appearance = ""
    private var selectionSignature = ""
    private var heroLit: Boolean? = null
    private val handler = Handler(Looper.getMainLooper())
    private val updateUi = Runnable { refresh() }
    private val expiry = Runnable { refresh() }
    private val applyAppearance = Runnable { if (!isFinishing && !isDestroyed) recreate() }
    private val preferencesListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (ControlPlanePolicy.affectsHome(key)) { handler.removeCallbacks(updateUi); handler.post(updateUi) }
    }
    // A newly ready worker clears the last failure and starts filtering if the user asked to.
    private val binderReceived = WorkerConnection.OnChanged { handler.post {
        if (ready()) LocalActivationState.computerReady()
        if (ready() && !CleanerPrefs.isEnabled(this) && CleanerPrefs.status(this) != "Off" && CleanerPrefs.status(this) != "Stopping") CleanerPrefs.setStatus(this, "Off")
        if (resumed && !AppNavigation.hasActivationHost() && PowerActivationRequest.consumeIfReady()) PlaybackController.enable(this)
        if (resumed) updateUi.run()
    } }
    private val activationChanged: () -> Unit = {
        if (resumed) {
            handler.removeCallbacks(updateUi)
            handler.post(updateUi)
            handler.post(offerPairing)
        }
    }
    /** Android dropped the pairing: show the way back once, without waiting for a tap. */
    private val offerPairing = Runnable {
        if (resumed && hasWindowFocus() && PairingLost.offer(this) && UiPrefs.setupCompleted(this) && !ready() &&
            !LocalActivationState.busy && DeveloperOptionsControl.usesWireless(this)) openPairing()
    }
    private val binderDead = WorkerConnection.OnChanged { if (resumed) handler.post(updateUi) }

    override fun attachBaseContext(base: Context) { super.attachBaseContext(UiPrefs.wrapLocale(base)) }
    override fun onCreate(state: Bundle?) {
        setTheme(if (UiPrefs.isDark(this)) R.style.Theme_CleanWave_Dark else R.style.Theme_CleanWave_Light)
        super.onCreate(state)
        if (state == null) StartupMotion.dismissLaunchWindow(this)
        selectedOutput = state?.getInt("consent_output_id", -1) ?: -1
        appearance = UiPrefs.signature(this)
        CleanerPrefs.prepareNewEngine(this)

        ui = MobileUi(this); ui.styleBars()
        home = buildUi(); setContentView(home)
        LocalActivationState.add(activationChanged)
        WorkerConnection.addListener(binderReceived); WorkerConnection.addListener(binderDead)
        
        if (state == null && !UiPrefs.setupCompleted(this) && AppNavigation.resumeActivationHost(this)) { if(!isTaskRoot) finish(); return }
        if (!UiPrefs.setupCompleted(this) && state == null) AppNavigation.openSetup(this)
        else if (intent.getBooleanExtra("reconnect", false)) {
            intent.removeExtra("reconnect"); home.post { reconnect() }
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent)
        if(!UiPrefs.setupCompleted(this) && AppNavigation.resumeActivationHost(this)) return
        if(!AppNavigation.hasActivationHost() && PowerActivationRequest.consumeIfReady()) PlaybackController.enable(this)
        if (intent.getBooleanExtra("reconnect", false)) { intent.removeExtra("reconnect"); reconnect() }
    }
    override fun onResume() {
        super.onResume()
        if(!AppNavigation.hasActivationHost() && PowerActivationRequest.consumeIfReady()) PlaybackController.enable(this)
        resumed = true
        if (UiPrefs.setupCompleted(this)) DeviceCalibration.start(this)
        if (appearance != UiPrefs.signature(this)) {
            // Let the Settings pop complete before replacing Home for a new locale/theme.
            handler.removeCallbacks(applyAppearance); handler.postDelayed(applyAppearance, 280); return
        }
        CleanerPrefs.registerListener(this, preferencesListener)
        if (intent.getBooleanExtra(PlaybackAlerts.REVIEW_CPU_SAVINGS, false)) {
            intent.removeExtra(PlaybackAlerts.REVIEW_CPU_SAVINGS)
            PlaybackAlerts.clearAdvice(this)
            reviewCpuSavings()
        }
        handler.removeCallbacks(expiry); handler.post(updateUi)
        FileWork.onWorking = { showFileWork() }; showFileWork()
        if (UiPrefs.needsWelcome(this) && intent.action == Intent.ACTION_MAIN && !AppNavigation.hasActivationHost()) {
            if (welcome == null) welcome = ReleaseWelcome.show(this, ui)
        } else if (UiPrefs.setupCompleted(this)) handler.postDelayed({ if(resumed && welcome?.isShowing != true) offerPermissionsAndTile() }, 700)
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        handler.removeCallbacks(offerPairing)
        if (hasFocus && PairingLost.offer(this)) handler.postDelayed(offerPairing, 400)
    }
    override fun onPause() {
        resumed = false
        heroBackdrop?.pause(); FileWork.onWorking = null
        CleanerPrefs.unregisterListener(this, preferencesListener)
        handler.removeCallbacks(expiry); handler.removeCallbacks(updateUi); handler.removeCallbacks(offerPairing)
        handler.removeCallbacks(applyAppearance)
        super.onPause()
    }
    override fun onDestroy() {
        welcome?.dismiss(); welcome = null
        hideNotification?.dismiss(); hideNotification = null
        advancedDialog?.dismiss(); advancedDialog = null
        modeHelpDialog?.dismiss(); modeHelpDialog = null
        performanceDialog?.dismiss(); performanceDialog = null
        cpuConfirmation?.dismiss(); cpuConfirmation = null
        heroBackdrop?.pause()
        handler.removeCallbacksAndMessages(null)
        LocalActivationState.remove(activationChanged)
        WorkerConnection.removeListener(binderReceived); WorkerConnection.removeListener(binderDead)
        
        super.onDestroy()
    }

    private fun reviewCpuSavings() {
        // A gap notification can outlive playback or a change to the buffer.
        fun stillRelevant() = !CleanerPrefs.smart(this) && CleanerService.isAlive && CleanerPrefs.isEnabled(this) &&
            CleanerPrefs.buffering(this) == 3 && !CleanerPrefs.lowCpuMode(this)
        if (!stillRelevant() || cpuConfirmation?.isShowing == true) return
        cpuConfirmation = EnginePerformance.confirmCpuSavings(this, 1) {
            if (stillRelevant()) {
                CleanerPrefs.setCpuLevel(this, 1)
                refresh()
            }
        }.also { opened ->
            opened.setOnDismissListener { if (cpuConfirmation === opened) cpuConfirmation = null }
        }
    }

    private fun buildUi(): BounceScrollView {
        val root = ui.root(if (ui.large) 1040 else 640, if (ui.large) 12 else 4)
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(4), ui.dp(10), 0, 0)
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(ui.title(R.string.app_name))
                workerBadge=ui.text(R.string.worker_ready_short, 13f, color=ui.secondary)
                addView(workerBadge)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ui.iconButton(R.drawable.home_folder, R.string.file_title) {
                AppNavigation.openFileFilter(this@MainActivity)
            }.apply { tag = "home_file"; fileButton = this }, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)).apply { marginEnd = ui.dp(8) })
            addView(ui.iconButton(R.drawable.home_help,R.string.performance_help_title) {
                modeHelpDialog?.dismiss()
                modeHelpDialog = AudioHelp.showHome(this@MainActivity).also { dialog ->
                    dialog.setOnDismissListener { if (modeHelpDialog === dialog) modeHelpDialog = null }
                }
            }.apply { tag = "home_mode_help" }, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)).apply { marginEnd = ui.dp(8) })
            addView(ui.iconButton(R.drawable.home_settings, R.string.settings_description) {
                AppNavigation.openSettings(this@MainActivity)
            }, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)))
        })
        root.addView(ui.space(if (ui.short) 12 else 18))
        heroCard()
        val side = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(modesSection())
            addView(ui.space(if (ui.short) 16 else 22))
            addView(performanceSection())
        }
        if (ui.large) {
            root.addView(LinearLayout(this).apply {
                gravity = Gravity.TOP
                addView(hero, LinearLayout.LayoutParams(0, -2, 1f))
                addView(side, LinearLayout.LayoutParams(0, -2, 1.15f).apply { marginStart = ui.dp(20) })
            })
        } else {
            root.addView(hero); root.addView(ui.space(if (ui.short) 16 else 22)); root.addView(side)
        }
        return ui.scroll(root).apply {
            id = R.id.home_scroll; tag = "home_screen"
            background = HomeGrid(ui.background, if (ui.dark) 0x12FFFFFF else 0x10000000, ui.dp(28), maxOf(1f, ui.dp(1) * .6f))
        }
    }

    /** Copies go on while the file page is closed. The folder shows it. */
    private fun showFileWork() {
        val button = fileButton ?: return
        button.imageTintList = android.content.res.ColorStateList.valueOf(if (FileWork.working) ui.accent else ui.primary)
        button.contentDescription = getString(R.string.file_title) + if (FileWork.working) ", " + getString(R.string.file_filtering) else ""
    }

    private fun heroCard() {
        heroFill = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(ui.cardColor, ui.cardColor))
            .apply { cornerRadius = ui.dp(28).toFloat() }
        hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; tag = "home_status"
            gravity = Gravity.CENTER_HORIZONTAL; background = heroFill
            val pad = ui.dp(if (ui.short) 14 else if (ui.large) 30 else 20)
            setPadding(ui.dp(20), pad, ui.dp(20), pad + ui.dp(4))
        }
        power = PowerButton(this, ui.palette, if (ui.large) 204 else if (ui.short) 124 else 148).apply {
            tag = "power_button"
            ui.springPress(this, .94f)
            setOnClickListener { ui.tap(this, strong = true); togglePower() }
        }
        hero.addView(power, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        heroBackdrop?.pause() // Home is rebuilt for a new theme or language: stop the old drift.
        heroBackdrop = HeroBackdrop(heroFill, power, ui.dp(28).toFloat(), ModeStyle.audio(CleanerPrefs.sourcePreset(this), ui.dark), ui.motion).also { hero.background = it }
        statusText = centered(ui.text(R.string.off, 25f, true)).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        hero.addView(statusText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(2) })
        statusDetail = centered(ui.text("", 14f, color = ui.secondary)).apply {
            setPadding(ui.dp(8), ui.dp(2), ui.dp(8), 0)
            setLineSpacing(ui.dp(2).toFloat(), 1f); maxLines = 3
        }
        hero.addView(statusDetail, LinearLayout.LayoutParams(-1, -2))
        statusAction = ui.button(R.string.retry_audio, 0, MobileUi.Tone.FILLED) {
            if (!ready() && LocalActivationState.busy) {
                PowerActivationRequest.cancel()
                CleanerPrefs.clearResumeAfterWorker(this)
                startService(Intent(this, LocalActivationService::class.java).setAction(LocalActivationService.CANCEL))
            } else if (CleanerService.sessionOutput != 0) {
                val action = if (CleanerPrefs.status(this) == CleanerService.PAUSED)
                    CleanerService.ACTION_RESUME else CleanerService.ACTION_PAUSE
                startService(Intent(this, CleanerService::class.java).setAction(action))
            } else if (!ready()) reconnect()
            else if (offerPlayback()) {
                confirmPlayback()
            } else {
                CleanerPrefs.setStatus(this@MainActivity, "Off")
                PlaybackController.enable(this@MainActivity)
            }
        }
        hero.addView(statusAction, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(14) })
        overloadTip = ui.notice(ui.palette.warningContainer).apply {
            addView(ui.text(R.string.overload_tip, 15f, true, ui.warning))
            overloadDetail = ui.text(R.string.buffer_delay_warning, 13f, color = ui.warning).apply { setPadding(0, ui.dp(2), 0, ui.dp(10)) }
            addView(overloadDetail)
            bufferingAction = ui.button(R.string.use_balanced, R.drawable.ic_buffer, MobileUi.Tone.WARNING) {
                if (EnginePerformance.increaseBuffering(this@MainActivity)) refresh()
                else reviewCpuSavings()
            }.apply { tag = "increase_buffering"; background = ui.pressable(ui.cardColor, 14) }
            addView(bufferingAction)
        }
        hero.addView(overloadTip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(14) })
        bluetoothNotice = ui.text(TextAccents.color(this, getString(R.string.bluetooth_output_notice)), 13f, color = ui.palette.onAccentContainer).apply {
            tag = "bluetooth_output_notice"; visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            background = ui.rounded(ui.palette.accentContainer, 16)
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
        }
        hero.addView(bluetoothNotice, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) })
    }

    private fun centered(view: TextView) = view.apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }

    private fun modesSection(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; tag = "audio_modes_card"
        addView(ui.sectionLabel(R.string.audio_mode))
        modeTiles = ModeTiles(this@MainActivity, AudioModes.filtering, onAdvanced = advanced@{
            if (advancedDialog?.isShowing != true && !isFinishing && !isDestroyed) {
                if(CleanerPrefs.advancedMix(this@MainActivity)) {
                    CleanerPrefs.setAdvancedMix(this@MainActivity,false)
                    if(CleanerPrefs.sourcePreset(this@MainActivity)==CleanerPrefs.SOURCE_OPTIMIZED)refresh() else selectMode(CleanerPrefs.SOURCE_OPTIMIZED)
                    return@advanced
                }
                advancedDialog = AdvancedMixDialog.show(this@MainActivity) { if(CleanerPrefs.sourcePreset(this@MainActivity)==CleanerPrefs.SOURCE_OPTIMIZED)refresh() else selectMode(CleanerPrefs.SOURCE_OPTIMIZED) }
                advancedDialog?.setOnDismissListener { advancedDialog = null }
            }
        }) { selectMode(it) }
        addView(modeTiles, LinearLayout.LayoutParams(-1, -2))
        addView(backgroundControl(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) })
        addView(advancedMixControl(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) })
    }

    /** Optimized's bars on the power button: the Background slider, or the Advanced mix. */
    private fun updateOptimizedBars(liveBackground: Int? = null) {
        if (!::power.isInitialized) return
        val advanced = CleanerPrefs.advancedMix(this)
        if (advanced) power.setOptimizedMix(CleanerPrefs.advancedGain(this, 0), CleanerPrefs.advancedGain(this, 1), CleanerPrefs.advancedGain(this, 2), true)
        else power.setOptimizedMix(0, CleanerPrefs.MUTE_DB, liveBackground ?: CleanerPrefs.optimizedBackground(this), false)
    }

    private fun backgroundControl(): View {
        // Same icon and amber colour as the Background slider in Advanced mix.
        val backgroundColour = ModeStyle.buffer(1, ui.dark)
        backgroundPanel = ui.card(14).apply {
            visibility = View.GONE
            setPaddingRelative(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(6))
            addView(LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.icon(R.drawable.ic_mix_background, backgroundColour, 22))
                addView(ui.text(R.string.background_level, 14f, true, backgroundColour), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(10) })
                backgroundValue = ui.text("", 14f, true, backgroundColour).apply { textDirection = View.TEXT_DIRECTION_LTR }
                addView(backgroundValue)
            })
            backgroundSlider = TouchSeekBar(this@MainActivity).apply {
                max = 30; minimumHeight = ui.dp(64); minHeight = ui.dp(6); maxHeight = ui.dp(6); tag = "optimized_background"
                contentDescription = getString(R.string.background_level)
                progressTintList = ColorStateList.valueOf(backgroundColour)
                progressBackgroundTintList = ColorStateList.valueOf(ui.dividerColor)
                thumbTintList = ColorStateList.valueOf(backgroundColour)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar: SeekBar?) { trackingBackground = true }
                    override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                        backgroundValue.text = db(progress - 20)
                        // The power button's bars follow the slider while it moves.
                        if (fromUser) updateOptimizedBars(progress - 20)
                        if (fromUser) bar?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        // Keyboard and accessibility steps are completed actions.
                        if (fromUser && !trackingBackground) CleanerPrefs.setOptimizedBackground(this@MainActivity, progress - 20)
                    }
                    override fun onStopTrackingTouch(bar: SeekBar?) {
                        trackingBackground = false
                        CleanerPrefs.setOptimizedBackground(this@MainActivity, (bar?.progress ?: 10) - 20)
                    }
                })
            }
            SliderStyle.wide(backgroundSlider, ui, backgroundColour)
            addView(backgroundSlider, LinearLayout.LayoutParams(-1, ui.dp(64)))
        }
        return backgroundPanel
    }

    private fun advancedMixControl(): View {
        advancedPanel = ui.card(14).apply { tag="advanced_mix_panel"; visibility=View.GONE }
        return advancedPanel
    }
    private fun ensureAdvancedMixControls() {
        if(advancedSliders.isNotEmpty())return
        val labels=intArrayOf(R.string.voice, R.string.music, R.string.background)
        val icons=intArrayOf(R.drawable.ic_mix_voice, R.drawable.ic_mix_music, R.drawable.ic_mix_background)
        val colors=intArrayOf(ui.accent, ModeStyle.buffer(2,ui.dark), ModeStyle.buffer(1,ui.dark))
        repeat(3) { stem ->
            val value=ui.text("",14f,true,colors[stem]).apply { textDirection=View.TEXT_DIRECTION_LTR }
            advancedValues.add(value)
            advancedPanel.addView(LinearLayout(this).apply {
                gravity=Gravity.CENTER_VERTICAL
                addView(ui.icon(icons[stem],colors[stem],22))
                addView(ui.text(labels[stem],15f,true,colors[stem]),LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=ui.dp(10) })
                addView(value)
            })
            val slider=TouchSeekBar(this).apply {
                max=31; setKeyProgressIncrement(1); tag="advanced_mix_$stem"; contentDescription=getString(labels[stem])
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar:SeekBar?) { trackingAdvanced[stem]=true }
                    override fun onProgressChanged(bar:SeekBar?,progress:Int,fromUser:Boolean) {
                        value.text=mixDb(stepGain(progress))
                        if(fromUser) bar?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        if(fromUser && !trackingAdvanced[stem]) CleanerPrefs.setAdvancedGain(this@MainActivity,stem,stepGain(progress))
                    }
                    override fun onStopTrackingTouch(bar:SeekBar?) {
                        trackingAdvanced[stem]=false; CleanerPrefs.setAdvancedGain(this@MainActivity,stem,stepGain(bar?.progress?:21))
                    }
                })
            }
            SliderStyle.wide(slider,ui,colors[stem])
            advancedSliders.add(slider)
            advancedPanel.addView(slider,LinearLayout.LayoutParams(-1,ui.dp(56)))
        }
    }

    private fun db(value: Int) = "${if (value > 0) "+" else ""}$value dB"
    // Advanced sliders: step 0 mutes, steps 1–31 are -20 to +10 dB.
    private fun stepGain(progress: Int) = if (progress <= 0) CleanerPrefs.MUTE_DB else progress - 21
    private fun gainStep(gain: Int) = if (gain <= CleanerPrefs.MUTE_DB) 0 else gain + 21
    private fun mixDb(value: Int) = if (value <= CleanerPrefs.MUTE_DB) getString(R.string.muted) else db(value)

    private fun performanceSection(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(ui.sectionLabel(R.string.engine_performance))
        qualityValue = RainbowBrandView(this@MainActivity).smartLabel(16f,ui.rtl)
        qualityDetail = ui.valueText("")
        val value = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(qualityValue); addView(qualityDetail.apply { setPadding(0, ui.dp(1), 0, 0) })
        }
        qualityRow = ui.row(R.drawable.ic_buffer, value) {
            performanceDialog?.dismiss()
            performanceDialog = EnginePerformance.show(this@MainActivity) { refresh() }
            performanceDialog?.setOnDismissListener { dismissed -> if (performanceDialog === dismissed) performanceDialog = null }
        }.apply { tag = "home_sound_quality"; ui.springPress(this, .98f) }
        addView(ui.group().apply { addView(qualityRow) })
    }

    private fun offerPlayback() = Build.VERSION.SDK_INT == 30 &&
        (ErrorText.captureBlocked(CleanerPrefs.error(this)) ||
            CleanerPrefs.error(this) == "Android 11 playback unavailable" ||
            getSharedPreferences("cleanwave_ui", 0).getBoolean("use_android11_playback", false))

    private fun askForPlayback() {
        if (Build.VERSION.SDK_INT != 30) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), Android11Playback.REQUEST)
            return
        }
        val manager = getSystemService(android.media.projection.MediaProjectionManager::class.java)
        runCatching { startActivityForResult(manager.createScreenCaptureIntent(), Android11Playback.REQUEST) }
            .onFailure { playbackUnavailable() }
    }

    private fun playbackUnavailable() {
        android.widget.Toast.makeText(this, R.string.compat_unavailable, android.widget.Toast.LENGTH_LONG).show()
    }

    private var selectedOutput = -1
    override fun onSaveInstanceState(out: Bundle) {
        out.putInt("consent_output_id", selectedOutput)
        super.onSaveInstanceState(out)
    }
    private fun confirmPlayback() {
        val device = Android11Playback.output(getSystemService(android.media.AudioManager::class.java))
        if (device == null) {
            playbackUnavailable()
            return
        }
        var sheet: Dialog? = null
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(12))
            addView(ui.text(R.string.compat_title, 21f, true))
            addView(ui.text(Android11Playback.label(device.type), 16f, true, ui.accent).apply {
                setPadding(0, ui.dp(8), 0, 0)
            })
            for (id in listOf(R.string.compat_description, R.string.compat_permission)) {
                addView(ui.text(id, 15f, color = ui.secondary), LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = ui.dp(14)
                })
            }
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(ui.button(R.string.compat_continue, R.drawable.ic_volume, MobileUi.Tone.FILLED) {
                sheet?.dismiss()
                selectedOutput = device.id
                askForPlayback()
            }, LinearLayout.LayoutParams(-1, -2))
            addView(ui.button(R.string.cancel, 0, MobileUi.Tone.PLAIN) { sheet?.dismiss() },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.actionGapPx })
        }
        sheet = ui.sheet(content, actions)
    }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(request, permissions, results)
        if (request != Android11Playback.REQUEST || Build.VERSION.SDK_INT != 30) return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) askForPlayback()
        else android.widget.Toast.makeText(this, R.string.compat_denied, android.widget.Toast.LENGTH_LONG).show()
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request != Android11Playback.REQUEST || Build.VERSION.SDK_INT != 30) return
        if (result != RESULT_OK || data == null) {
            android.widget.Toast.makeText(this, R.string.compat_cancelled, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (CleanerService.isAlive || CleanerPrefs.startPending(this)) {
            android.widget.Toast.makeText(this, R.string.compat_busy, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        CleanerPrefs.clearResumeAfterWorker(this)
        CleanerPrefs.beginStart(this)
        try {
            startForegroundService(Intent(this, CleanerService::class.java).setAction(CleanerService.ACTION_ENABLE)
                .putExtra(Android11Playback.OUTPUT, selectedOutput)
                .putExtra(Android11Playback.CONSENT, data))
            getSharedPreferences("cleanwave_ui", 0).edit().putBoolean("use_android11_playback", true).apply()
        } catch (problem: Exception) {
            CleanerPrefs.clearStartPending(this)
            CleanerPrefs.setEnabled(this, false)
            CleanerPrefs.setStatus(this, "Could not start", "Android 11 playback unavailable")
        }
    }

    private fun togglePower() {
        val status = CleanerPrefs.status(this)
        if (status == "Stopping") return
        if (CleanerPrefs.isEnabled(this) || CleanerPrefs.startPending(this)) PlaybackController.disable(this)
        else if (ready() && offerPlayback()) confirmPlayback()
        else if (!ready()) {
            reconnect()
        }
        else {
            CleanerPrefs.setStatus(this, "Off")
            PlaybackController.enable(this)
        }
        refresh()
    }

    private fun selectMode(mode: Int) {
        if (CleanerPrefs.status(this) == "Stopping") return
        CleanerPrefs.setSourcePreset(this, mode)
        if (CleanerService.isAlive && CleanerPrefs.isEnabled(this))
            startService(Intent(this, CleanerService::class.java).setAction(CleanerService.ACTION_CONFIGURE))
        refresh()
    }

    private fun openPairing() {
        PairingLost.offered()
        startActivity(Intent(this, ReactivationActivity::class.java).putExtra("recovery_failure", R.string.reconnect_pair))
    }
    private fun reconnect() {
        if (ready() || isFinishing || isDestroyed) return
        if (!UiPrefs.setupCompleted(this)) { AppNavigation.openSetup(this); return }
        if (DeveloperOptionsControl.usesWireless(this) && !LocalActivationState.busy && PairingLost.get(this)) { openPairing(); return }
        // SukutApplication resumes a previously active session once the worker returns.
        // A reconnect by itself must preserve Off.
        if (DeveloperOptionsControl.usesWireless(this) && DeveloperOptionsControl.wifiConnected(this)) {
            if (LocalActivationState.busy) return
            val last = LocalActivationState.message
            if (DeveloperOptionsControl.readyForActivation(this) && last in listOf(R.string.reconnect_pair, R.string.reconnect_tls, R.string.reconnect_worker, R.string.reconnect_key)) {
                startActivity(Intent(this, ReactivationActivity::class.java).putExtra("recovery_failure", last))
                return
            }
            if (DeveloperOptionsControl.readyForActivation(this) && DeveloperOptionsControl.activateQuietly(this)) return
        }
        AppNavigation.openReactivation(this, activateNow = true)
    }
    private fun ready(): Boolean = when (WorkerBackend.availabilityState()) {
        WorkerBackend.Companion.Availability.READY -> true
        else -> false
    }

    private fun refresh() {
        if (!::statusText.isInitialized) return
        CleanerPrefs.reconcileRuntimeState(this)
        val enabled = CleanerPrefs.isEnabled(this); val status = CleanerPrefs.status(this); val detail = CleanerPrefs.error(this)
        val availability = WorkerBackend.availabilityState()
        val workerReady = ready()
        val preset = CleanerPrefs.sourcePreset(this)
        val mode = AudioModes.mode(preset)
        val modeName = getString(mode.label)
        val recovering = enabled && detail.startsWith("AI temporarily bypassed")
        if (resumed && status == "Active" && SukutNotification.wished(this)) {
            handler.removeCallbacks(askToHideNotification); handler.postDelayed(askToHideNotification, 1500)
        }
        val recent = enabled && CleanerPrefs.recoveryUntil(this) > SystemClock.elapsedRealtime()
        val stopping = status == "Stopping"
        val starting = enabled && status == "Starting privileged audio route"
        val failed = !enabled && detail.isNotBlank() && status != "Off"
        val needsWorker = !workerReady && !enabled
        val output = CleanerService.sessionOutput
        val paused = output != 0 && status == CleanerService.PAUSED
        val pausing = output != 0 && status == CleanerService.PAUSING
        val connecting = needsWorker && (LocalActivationState.busy || LocalActivationState.computerPending)
        val label = when {
            connecting -> R.string.auto_title
            paused -> R.string.compat_paused
            pausing -> R.string.stopping
            needsWorker -> R.string.status_activation_needed
            failed -> R.string.audio_issue
            stopping -> R.string.stopping
            starting -> R.string.starting
            recovering -> R.string.recovering
            recent -> R.string.recently_recovered
            enabled -> R.string.home_sukut_on
            else -> R.string.off
        }
        val color = when {
            connecting -> ui.accent
            needsWorker -> ui.warning
            failed -> ui.errorColor
            recovering || recent -> ui.warning
            else -> ui.primary
        }
        val statusLabel = getString(label)
        if (statusText.text.toString() != statusLabel) statusText.text = statusLabel
        statusText.setTextColor(color)
        val detailText: CharSequence = when {
            connecting -> getString(if (LocalActivationState.computerPending) R.string.pc_auto_step
                else if (LocalActivationState.message == R.string.local_activating) R.string.auto_step_worker
                else R.string.auto_step_connecting)
            needsWorker && DeveloperOptionsControl.usesWireless(this) && PairingLost.get(this) -> getString(R.string.reconnect_pair)
            needsWorker && DeveloperOptionsControl.usesWireless(this) && LocalActivationState.message in listOf(R.string.reconnect_pair, R.string.reconnect_tls,
                R.string.reconnect_worker, R.string.reconnect_key, R.string.local_timeout) -> getString(LocalActivationState.message)
            // Only a first activation mentions pairing; afterwards just say how to switch it back on.
            needsWorker -> getString(if (!UiPrefs.setupCompleted(this)) R.string.status_worker_help
                else if (DeveloperOptionsControl.needsWifi(this))
                    R.string.status_worker_wifi
                else if (UiPrefs.activationMethod(this) == WorkerGuide.PHONE) R.string.status_worker_again_phone
                else R.string.status_worker_again_pc)
            failed -> ErrorText.friendly(this, detail)
            paused -> getString(R.string.compat_paused_detail)
            output != 0 && enabled && !starting -> getString(output) + " · " + getString(R.string.compat_active)
            recovering && CleanerPrefs.silentRecovery(this) -> getString(R.string.recovery_silent)
            recovering -> getString(R.string.recovery_original)
            recent -> getString(R.string.recovery_recent_detail)
            enabled && !starting -> AudioModes.onDetail(this, preset)
            starting || stopping -> modeName
            else -> getString(R.string.home_tap_to_start, modeName)
        }
        if (statusDetail.text.toString() != detailText.toString()) statusDetail.text = detailText
        statusDetail.visibility = if (detailText.isBlank()) View.GONE else View.VISIBLE
        updateOptimizedBars()
        power.setMode(CleanerPrefs.sourcePreset(this), ModeStyle.audio(CleanerPrefs.sourcePreset(this), ui.dark))
        power.show(when {
            connecting -> PowerButton.State.CONNECTING
            needsWorker -> PowerButton.State.ACTIVATION_NEEDED
            failed -> PowerButton.State.ATTENTION
            paused -> PowerButton.State.STANDBY
            stopping || starting -> PowerButton.State.STARTING
            enabled -> PowerButton.State.ON
            else -> PowerButton.State.OFF
        }, if (connecting) statusLabel else if (needsWorker) getString(R.string.reactivate_now)
        else if (failed) getString(R.string.retry_audio) + ", " + statusLabel
        else getString(if (enabled) R.string.power_turn_off else R.string.power_turn_on) + ", " + statusLabel)
        power.isEnabled = !stopping && !connecting
        // Keep the hero neutral; the power button carries the active state.
        val lit = enabled && !starting && !stopping && !paused && !pausing
        workerBadge.visibility=if(workerReady) View.VISIBLE else View.GONE
        if (heroLit != lit) {
            heroLit = lit
            heroFill.colors = intArrayOf(ui.cardColor, ui.cardColor)
        }
        heroBackdrop?.setState(lit && UiPrefs.tinted(this), ModeStyle.audio(CleanerPrefs.sourcePreset(this), ui.dark))
        statusAction.tag = "home_audio_action"
        statusAction.visibility = if ((connecting && LocalActivationState.busy) || (failed && !needsWorker) ||
            (output != 0 && enabled && (paused || status == "Active"))) View.VISIBLE else View.GONE
        statusAction.setText(when {
            connecting -> R.string.cancel
            paused -> R.string.compat_resume
            output != 0 -> R.string.compat_pause
            failed && offerPlayback() -> R.string.compat_start
            else -> R.string.retry_audio
        })

        val smart = CleanerPrefs.smart(this)
        val value = if (smart) getString(R.string.smart_mode) else EnginePerformance.bufferLabel(this)
        val cpuLevel = CleanerPrefs.activeCpuLevel(this)
        val explanation = buildList {
            if (smart && enabled && CleanerPrefs.bluetoothOutput(this@MainActivity)) add("Bluetooth")
            if (!smart) add(getString(R.string.cpu_level, getString(EnginePerformance.cpuLabels[cpuLevel])))
            if (CleanerPrefs.effectsCompatibility(this@MainActivity)) add(getString(R.string.live_effects))
        }.joinToString("\n")
        qualityDetail.visibility = if (explanation.isEmpty()) View.GONE else View.VISIBLE
        if (qualityValue.text.toString() != value) qualityValue.text = value
        val bufferMode = if (smart) -2 else CleanerPrefs.buffering(this)
        val bufferColor = if (smart) ui.accent else ModeStyle.buffer(bufferMode, ui.dark)
        if (paintedBuffer != bufferMode || qualityValue.rainbowEnabled != smart) (qualityRow as android.widget.LinearLayout).getChildAt(0).let { icon ->
            (icon as android.widget.ImageView).setImageResource(if (smart) R.drawable.ic_smart_brain else ModeStyle.bufferIcon(bufferMode))
            icon.imageTintList = if (smart) null else ColorStateList.valueOf(bufferColor)
            qualityValue.rainbowEnabled = smart
            paintedBuffer = bufferMode
        }
        qualityValue.setTextColor(bufferColor)
        if (qualityDetail.text.toString() != explanation) qualityDetail.text = explanation
        qualityRow.contentDescription = getString(R.string.engine_performance) + ", " + value + if (explanation.isEmpty()) "" else ", " + explanation
        bluetoothNotice.visibility = if (!smart && enabled && CleanerPrefs.bluetoothOutput(this)) View.VISIBLE else View.GONE
        val offerHelp = !smart && enabled && CleanerPrefs.overloadTip(this) && (bufferMode < 3 || cpuLevel == 0)
        overloadTip.visibility = if (offerHelp) View.VISIBLE else View.GONE
        overloadDetail.setText(if (bufferMode == 3) R.string.low_cpu_detail else R.string.buffer_delay_warning)
        bufferingAction.setText(if (bufferMode < 3) EnginePerformance.bufferAction(bufferMode) else R.string.use_low_cpu)
        bufferingAction.contentDescription = bufferingAction.text

        val advanced=CleanerPrefs.advancedMix(this)
        backgroundPanel.visibility = if (preset == CleanerPrefs.SOURCE_OPTIMIZED && !advanced) View.VISIBLE else View.GONE
        advancedPanel.visibility = if (preset == CleanerPrefs.SOURCE_OPTIMIZED && advanced) View.VISIBLE else View.GONE
        if (advanced) ensureAdvancedMixControls()
        if (advanced) repeat(3) { stem ->
            if(!trackingAdvanced[stem]) {
                val gain=CleanerPrefs.advancedGain(this,stem)
                advancedSliders[stem].progress=gainStep(gain)
                advancedValues[stem].text=mixDb(gain)
            }
        }
        if (!trackingBackground) {
            val background = CleanerPrefs.optimizedBackground(this)
            backgroundSlider.progress = background + 20
            backgroundValue.text = db(background)
        }
        val signature = "$preset:$stopping"
        if (signature != selectionSignature) {
            selectionSignature = signature
            modeTiles.select(preset, !stopping)
        }
        handler.removeCallbacks(expiry)
        if (recent && !recovering) handler.postDelayed(expiry, (CleanerPrefs.recoveryUntil(this) - SystemClock.elapsedRealtime()).coerceAtLeast(1) + 10)
    }

    private fun offerPermissionsAndTile() {
        if (isFinishing || isDestroyed || !hasWindowFocus() || !UiPrefs.setupCompleted(this)) return
        val prefs = getSharedPreferences("cleanwave_state", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("notification_prompted_sukut", false)) {
            prefs.edit().putBoolean("notification_prompted_sukut", true).apply()
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100); return
            }
        }
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("quick_tile_prompted_v1", false)) {
            prefs.edit().putBoolean("quick_tile_prompted_v1", true).apply()
            QuickSettingsTiles.request(this, CleanerTileService::class.java, R.string.app_name, R.drawable.ic_sukut_tile) { added ->
                if (added) QuickSettingsTiles.mark(this, CleanerTileService::class.java, true)
            }
        }
    }
}
