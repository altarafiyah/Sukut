package com.osama.cleanwave

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A live, short recovery action. On the phone method Sukut does every step by itself
 * (Developer options, Wireless debugging, the worker) behind one animated screen; the
 * step-by-step screens appear only when a step fails, saying which one and what to do.
 * Ready replaces every setup/help control.
 */
class ReactivationActivity:Activity() {
    private lateinit var ui:MobileUi
    private lateinit var flow:LocalActivationFlow
    private lateinit var content:FrameLayout
    private lateinit var headerTitle:TextView
    private var signature=""
    private var observing=false
    private val settings=object:ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange:Boolean){refresh()}
    }

    private enum class Auto { OFF, RUNNING, FAILED }
    private enum class Failure { NONE, WIFI, DEBUGGING, WORKER }
    private var auto=Auto.OFF
    private var failure=Failure.NONE
    /** The activation service was asked to start for this attempt. */
    private var started=false
    private var closing=false
    /** Wireless debugging was just switched on and is given a moment to start listening. */
    private var warming=false
    private var waitingForDebugging=false
    private val steps=Runnable { runSteps() }
    private val connect=Runnable {
        if (auto==Auto.RUNNING && !isFinishing && !isDestroyed) {
            warming=false
            started=true
            if (!WorkerConnection.ready && !LocalActivationState.busy) flow.begin(LocalActivationService.ACTIVATE)
            refresh()
        }
    }
    private val retryAfterWifi=Runnable { if(!isFinishing && !isDestroyed && !WorkerConnection.ready && !LocalActivationState.busy && auto!=Auto.RUNNING && phone() && DeveloperOptionsControl.wifiConnected(this))startAuto() }
    private var wifiWatching=false
    private val wifi=object:ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network:Network){runOnUiThread {wifiChanged(true)}}
        override fun onLost(network:Network){runOnUiThread {wifiChanged(false)}}
    }

    override fun attachBaseContext(base:Context){super.attachBaseContext(UiPrefs.wrapLocale(base))}
    override fun onCreate(state:Bundle?) {
        setTheme(if(UiPrefs.isDark(this))R.style.Theme_CleanWave_Dark else R.style.Theme_CleanWave_Light)
        super.onCreate(state);AppNavigation.configurePage(this)
        ui=MobileUi(this);ui.styleBars()
        state?.let {
            auto=Auto.entries[it.getInt("auto",0)];failure=Failure.entries[it.getInt("auto_failure",0)]
            started=it.getBoolean("auto_started",false)
        }
        flow=LocalActivationFlow(this,state,{refresh()},{refresh()})
        val root=ui.root(680)
        headerTitle=ui.text(R.string.reactivate_now,24f,true).apply {isAccessibilityHeading=true}
        root.addView(LinearLayout(this).apply {
            gravity=Gravity.CENTER_VERTICAL
            addView(ui.iconButton(R.drawable.ic_back,R.string.back){close()}.apply {tag="recovery_back"},LinearLayout.LayoutParams(ui.dp(48),ui.dp(48)))
            addView(headerTitle,LinearLayout.LayoutParams(0,-2,1f).apply {marginStart=ui.dp(12)})
        },LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(24)})
        content=FrameLayout(this).apply {tag="recovery_content"};root.addView(content)
        setContentView(ui.scroll(root));AppNavigation.handleBack(this){close()}
        if(auto==Auto.RUNNING && !started)content.post(steps)
        refresh()
        if(state==null && auto!=Auto.RUNNING)activateFromIntent(intent)
    }
    private fun phone()=UiPrefs.activationMethod(this)==WorkerGuide.PHONE
    private fun activateFromIntent(intent:Intent) {
        val notice = intent.getIntExtra("recovery_failure", 0)
        if (phone() && !WorkerConnection.ready && !LocalActivationState.busy &&
            notice in listOf(R.string.reconnect_pair, R.string.reconnect_tls, R.string.reconnect_worker, R.string.reconnect_key)) {
            LocalActivationState.update(notice, false)
            fail(Failure.WORKER)
            return
        }
        if(intent.getBooleanExtra("activate_now",false) && phone() && !WorkerConnection.ready)startAuto()
    }
    override fun onNewIntent(intent:Intent){super.onNewIntent(intent);setIntent(intent);signature="";refresh();activateFromIntent(intent)}

    /** Only keep recovery open while the user needs to take action. */
    private fun startAuto() {
        content.removeCallbacks(steps);content.removeCallbacks(connect);content.removeCallbacks(retryAfterWifi)
        if(!phone() || WorkerConnection.ready || isFinishing || isDestroyed)return
        failure=Failure.NONE;started=false;warming=false;waitingForDebugging=false
        if(LocalActivationState.busy){auto=Auto.RUNNING;started=true;refresh();return}
        if(!DeveloperOptionsControl.wifiConnected(this)){fail(Failure.WIFI);return}
        // Without the computer-granted permission Sukut cannot switch debugging on: show the usual steps.
        if(!DeveloperOptionsControl.readyForActivation(this) && !DeveloperOptionsControl.available(this)){auto=Auto.OFF;signature="";refresh();return}
        auto=Auto.RUNNING
        content.post(steps)
    }
    private fun runSteps() {
        if(auto!=Auto.RUNNING || isFinishing || isDestroyed)return
        val switching=!DeveloperOptionsControl.readyForActivation(this)
        if(switching && !DeveloperOptionsControl.setEnabled(this,true)) {
            fail(if(!DeveloperOptionsControl.wifiConnected(this))Failure.WIFI else Failure.DEBUGGING);return
        }
        // Wireless debugging needs a moment after it is switched on before it accepts a connection.
        if(switching){warming=true;refresh();content.postDelayed(connect,2500)} else connect.run()
    }
    private fun fail(kind:Failure) {
        content.removeCallbacks(steps);content.removeCallbacks(connect);warming=false
        auto=Auto.FAILED;failure=kind;started=false;signature="";refresh()
    }
    private fun wifiChanged(available:Boolean) {
        content.removeCallbacks(retryAfterWifi)
        // Wi-Fi is back after a Wi-Fi failure: carry on by itself once Wireless debugging can listen again.
        if (phone() && !WorkerConnection.ready && auto != Auto.RUNNING) {
            if (!available && !DeveloperOptionsControl.wifiConnected(this)) { fail(Failure.WIFI); return }
            if (available && failure == Failure.WIFI) content.postDelayed(retryAfterWifi, 1200)
        }
        refresh()
    }

    private fun button(root:LinearLayout,id:Int,icon:Int=R.drawable.ic_worker,primary:Boolean=true,tag:String?=null,compact:Boolean=!primary,action:()->Unit) {
        root.addView(ui.button(id,icon,if(primary)MobileUi.Tone.FILLED else MobileUi.Tone.PLAIN,action).apply {this.tag=tag},LinearLayout.LayoutParams(if(compact)-2 else -1,-2).apply {topMargin=ui.dp(12);gravity=Gravity.CENTER_HORIZONTAL})
    }
    private fun refresh() {
        if(!::content.isInitialized || isFinishing || isDestroyed)return
        val ready=WorkerConnection.ready
        // Automatic recovery hands progress back to Home.
        if (auto!=Auto.RUNNING && LocalActivationState.busy && phone() && !ready) {
            waitingForDebugging = false
            auto=Auto.RUNNING
            started=true
        }
        if(auto==Auto.RUNNING) {
            when {
                ready->{showAuto(true);return}
                flow.notificationsBlocked->Unit // Android must allow notifications first: the usual screen below.
                started && !LocalActivationState.busy->{
                    val message=LocalActivationState.message
                    if(message==R.string.local_cancelled){auto=Auto.OFF;signature=""}
                    else if (message == R.string.reconnect_debugging) { fail(Failure.DEBUGGING); return }
                    else {fail(if(message==R.string.local_no_wifi)Failure.WIFI else Failure.WORKER);return}
                }
                else->{showAuto(false);return}
            }
        }
        if(ready){auto=Auto.OFF;failure=Failure.NONE}
        if (!ready && phone() && !DeveloperOptionsControl.readyForActivation(this)) waitingForDebugging = true
        if (!ready && phone() && waitingForDebugging && DeveloperOptionsControl.readyForActivation(this) &&
            DeveloperOptionsControl.wifiConnected(this) && !flow.notificationsBlocked) {
            waitingForDebugging = false
            @Suppress("DEPRECATION")
            finishActivity(704)
            startAuto()
            return
        }
        // A service attempt may have ended while Settings was open.
        else if(auto==Auto.FAILED && failure==Failure.DEBUGGING && DeveloperOptionsControl.readyForActivation(this)){startAuto();return}
        headerTitle.visibility=View.VISIBLE
        val developer=DeveloperOptionsControl.developerEnabled(this)
        val transport=if(phone())DeveloperOptionsControl.wirelessEnabled(this) else DeveloperOptionsControl.usbEnabled(this)
        val wifiMissing=phone() && !DeveloperOptionsControl.wifiConnected(this)
        val screen=RecoveryRoute.screen(ready,flow.notificationsBlocked,LocalActivationState.busy,developer,transport)
        val message=if(!ready && (flow.awaitingWorker || LocalActivationState.busy))LocalActivationState.message else 0
        val snapshot="$screen:$developer:$transport:${phone()}:${DeveloperOptionsControl.available(this)}:$message:$auto:$failure:$wifiMissing"
        if(snapshot==signature)return
        signature=snapshot
        val root=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;tag="recovery_${screen.name.lowercase()}"}
        val needsHelp = !ready && screen != RecoveryRoute.Screen.NOTIFICATIONS
        val needsWifi = needsHelp && (failure == Failure.WIFI ||
            (wifiMissing && screen != RecoveryRoute.Screen.WORKING))
        val autoFailed = needsHelp && !needsWifi && phone() && auto == Auto.FAILED && failure == Failure.WORKER
        when {
            needsWifi -> { failure = Failure.WIFI; wifiPage(root) }
            autoFailed -> automaticFailurePage(root, developer)
            else -> {
                if (needsHelp && auto == Auto.FAILED && failure == Failure.DEBUGGING) {
                    failureCard(root, R.string.fail_debugging_title, R.string.fail_debugging_body)
                }
                routePage(root, screen, message)
            }
        }
        if (needsHelp && !autoFailed && !needsWifi && !LocalActivationState.busy) {
            button(root, R.string.show_activation_guide, R.drawable.ic_activation_guide, false, "recovery_guide") {
                openActivationGuide()
            }
        }
        content.removeAllViews();content.addView(root,FrameLayout.LayoutParams(-1,-2));SukutTypography.apply(root)
    }
    private fun routePage(root:LinearLayout,screen:RecoveryRoute.Screen,message:Int) {
        val failed=auto==Auto.FAILED
        when(screen) {
            RecoveryRoute.Screen.READY->{
                val green=ActivationStatus.readyColor(this,ui.cardColor)
                root.addView(ui.card(22).apply {
                    gravity=Gravity.CENTER_HORIZONTAL;tag="recovery_ready_card"
                    addView(ui.icon(R.drawable.ic_worker,green,48),LinearLayout.LayoutParams(ui.dp(48),ui.dp(48)).apply {bottomMargin=ui.dp(16)})
                    addView(ui.text(R.string.worker_ready_short,23f,true,green).apply {gravity=Gravity.CENTER})
                    addView(ui.text(R.string.recovery_ready_detail,15f,color=ui.secondary).apply {gravity=Gravity.CENTER;setPadding(0,ui.dp(10),0,0)})
                })
                // Done: show it briefly, then return to Sukut by itself.
                content.post { if(!isFinishing && WorkerConnection.ready) close() }
            }
            RecoveryRoute.Screen.NOTIFICATIONS->{
                root.addView(ui.text(R.string.local_notifications_needed,16f,color=ui.secondary))
                root.addView(flow.notificationButton(ui).apply {visibility=View.VISIBLE})
            }
            RecoveryRoute.Screen.WORKING->{
                root.addView(ui.card(20).apply {
                    addView(ui.icon(R.drawable.ic_worker,ui.accent,32))
                    addView(ui.text(message.takeIf {it!=0}?:R.string.local_searching,17f,true).apply {tag="reactivation_message";setPadding(0,ui.dp(12),0,0);accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE})
                })
                button(root,R.string.cancel,0,false){PowerActivationRequest.cancel();flow.cancel()}
            }
            RecoveryRoute.Screen.DEVELOPER->{
                root.addView(ActivationStatus.card(this, ActivationStatus.DEVELOPER, explainMissing = !failed))
                if(failed && failure==Failure.DEBUGGING) {
                    button(root,R.string.guide_about_phone,R.drawable.ic_phone){AudioTools.openAboutPhone(this)}
                } else if(DeveloperOptionsControl.available(this)) {
                    button(root,if(failed)R.string.try_again else R.string.recovery_enable_debugging,R.drawable.ic_developer_tile,tag="recovery_enable") {enableAndActivate()}
                } else button(root,R.string.guide_about_phone,R.drawable.ic_phone){AudioTools.openAboutPhone(this)}
            }
            RecoveryRoute.Screen.TRANSPORT->{
                val transport = if (phone()) ActivationStatus.WIRELESS else ActivationStatus.USB
                root.addView(ActivationStatus.card(this, transport, explainMissing = !failed))
                if(failed && failure==Failure.DEBUGGING) {
                    button(root,R.string.guide_developer_options,R.drawable.ic_settings){openDebugging()}
                } else if(DeveloperOptionsControl.available(this))button(root,if(failed)R.string.try_again else R.string.recovery_enable_debugging,R.drawable.ic_developer_tile,tag="recovery_enable"){enableAndActivate()}
                else button(root,R.string.guide_developer_options,R.drawable.ic_settings){openDebugging()}
            }
            RecoveryRoute.Screen.ACTIVATE->{
                root.addView(ActivationStatus.card(this, ActivationStatus.WORKER))
                if (!failed && message != 0) {
                    root.addView(ui.text(message,14f,color=ui.warning).apply {tag="reactivation_message"})
                }
                if(phone()) {
                    button(root,if(failed)R.string.try_again else R.string.local_activate_button,tag="reactivation_start"){startAuto()}
                }
                else root.addView(ui.card(16).apply {
                    addView(ui.icon(R.drawable.ic_setup_pc,ui.accent,28))
                    addView(ui.text(R.string.recovery_pc_route,16f,true,ui.accent).apply {setPadding(0,ui.dp(10),0,0)})
                },LinearLayout.LayoutParams(-1,-2).apply {topMargin=ui.dp(12)})
            }
        }
    }
    private fun automaticFailurePage(root: LinearLayout, developerEnabled: Boolean) {
        root.tag = "recovery_auto_failed"
        val result = LocalActivationState.message
        val pair = result == R.string.reconnect_pair
        val detail = when (result) {
            R.string.reconnect_pair, R.string.reconnect_tls, R.string.reconnect_worker,
            R.string.reconnect_key, R.string.local_timeout -> result
            else -> R.string.fail_worker_retry
        }
        if (pair) PairingLost.offered()
        failureCard(root, if (pair) R.string.pair_again_title else R.string.fail_worker_title, if (pair) R.string.pair_again_body else detail)
        if (!pair) button(root, R.string.try_again, tag = "recovery_retry") { startAuto() }
        if (result == R.string.reconnect_worker || result == R.string.reconnect_key) return
        button(root, if (pair) R.string.local_pair_button else R.string.show_activation_guide,
            if (pair) R.drawable.ic_pair_key else R.drawable.ic_activation_guide, pair,
            "recovery_manual", compact = false) {
            openActivationGuide(startStep = when {
                !developerEnabled -> WorkerGuide.DEVELOPER
                !DeveloperOptionsControl.wirelessEnabled(this) -> WorkerGuide.PHONE_WIRELESS
                pair || result == R.string.reconnect_tls -> WorkerGuide.PHONE_PAIR
                else -> -1
            })
        }
        // Kept as a second choice: the pairing may be fine after all.
        if (pair) button(root, R.string.try_again, primary = false, tag = "recovery_retry", compact = false) { startAuto() }
    }

    private fun openActivationGuide(startStep: Int = -1) {
        if (WorkerConnection.ready) {
            refresh()
            return
        }
        flow.cancel()
        PowerActivationRequest.cancel()
        AppNavigation.openActivation(this, startStep = startStep)
    }

    /** What went wrong, in one short card above the usual steps. */
    private fun failureCard(root:LinearLayout,title:Int,body:Int) {
        root.addView(ui.card(18).apply {
            tag="recovery_failure";background=ui.rounded(ThemeColors.mix(ui.cardColor,ui.warning,.10f),22)
            addView(ui.text(title,18f,true,ui.warning).apply {isAccessibilityHeading=true;accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE})
            addView(ui.text(body,14f,color=ui.primary).apply {tag="recovery_failure_detail";setPadding(0,ui.dp(8),0,0)})
        },LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(12)})
    }
    /** Phone activation without Wi-Fi: the one thing to fix, said plainly. */
    private fun wifiPage(root:LinearLayout) {
        root.tag="recovery_wifi"
        root.addView(ui.card(22).apply {
            gravity=Gravity.CENTER_HORIZONTAL;tag="recovery_wifi_card"
            addView(ui.icon(R.drawable.ic_setup_wireless,ui.warning,44),LinearLayout.LayoutParams(ui.dp(44),ui.dp(44)).apply {bottomMargin=ui.dp(14)})
            addView(ui.text(R.string.fail_wifi_title,22f,true).apply {gravity=Gravity.CENTER;isAccessibilityHeading=true;accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE})
            addView(ui.text(R.string.fail_wifi_body,15f,color=ui.secondary).apply {gravity=Gravity.CENTER;tag="recovery_wifi_detail";setPadding(0,ui.dp(10),0,0)})
        })
        button(root,R.string.open_wifi,R.drawable.ic_setup_wireless,tag="recovery_open_wifi"){AudioTools.openWifi(this)}
    }
    private fun showAuto(ready: Boolean) {
        if (closing || (!ready && !started)) return
        // This is a handoff, not a cancellation. The foreground service owns discovery.
        closing = true
        content.post {
            if (!isFinishing && !isDestroyed) {
                startActivity(Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                finish()
            }
        }
    }
    private fun enableAndActivate() {
        if(phone()){startAuto();return}
        DeveloperOptionsControl.changeFromGuide(this,true);refresh()
    }
    private fun openDebugging(){if(phone())AudioTools.openWirelessDebugging(this,704) else runCatching {startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))}}
    private fun close(){content.removeCallbacks(steps);content.removeCallbacks(connect);content.removeCallbacks(retryAfterWifi);flow.cancel(keepReturn=WorkerConnection.ready);if(!WorkerConnection.ready)PowerActivationRequest.cancel();AppNavigation.closeSettings(this)}
    private fun watchWifi(on:Boolean) {
        val manager=getSystemService(ConnectivityManager::class.java)?:return
        if(on && !wifiWatching) {
            wifiWatching=runCatching {manager.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),wifi)}.isSuccess
        } else if(!on && wifiWatching) {runCatching {manager.unregisterNetworkCallback(wifi)};wifiWatching=false}
    }
    override fun onResume(){super.onResume();flow.resume();watchWifi(true);if(!observing){listOf(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,Settings.Global.ADB_ENABLED,"adb_wifi_enabled").forEach {contentResolver.registerContentObserver(Settings.Global.getUriFor(it),false,settings)};observing=true};refresh()}
    // Keep watching while the system Settings window covers this activity.
    override fun onPause(){flow.pause();super.onPause()}
    override fun onSaveInstanceState(state:Bundle) {
        flow.save(state)
        state.putInt("auto",auto.ordinal);state.putInt("auto_failure",failure.ordinal);state.putBoolean("auto_started",started)
        super.onSaveInstanceState(state)
    }
    override fun onRequestPermissionsResult(code:Int,permissions:Array<out String>,results:IntArray){super.onRequestPermissionsResult(code,permissions,results);flow.permissionsResult(code,results)}
    override fun onDestroy(){if(observing)contentResolver.unregisterContentObserver(settings);watchWifi(false);content.removeCallbacks(steps);content.removeCallbacks(connect);content.removeCallbacks(retryAfterWifi);flow.destroy();super.onDestroy()}
    @Deprecated("Legacy back dispatcher")override fun onBackPressed(){close()}
}
