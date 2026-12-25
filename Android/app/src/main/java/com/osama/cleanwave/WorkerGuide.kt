package com.osama.cleanwave

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.FrameLayout

/** One resumable guide. Never opens another guide in response to a worker event. */
internal object WorkerGuide {
    const val PHONE = 0
    const val WINDOWS = 1
    const val DEVELOPER = 0
    const val PHONE_WIRELESS = 1
    const val PHONE_PAIR = 2
    val supportsPhoneActivation get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    /** Computer route only: install Sukut on the computer. Runs first, before Developer options. */
    const val GET_APP = 4
    class Controller(
        private val activity: Activity, state: Bundle?, initial: Int = UiPrefs.activationMethod(activity), private val showProgress: Boolean = true,
        private val pair: () -> Unit, private val cancelPair: () -> Unit,
        private val changed: () -> Unit
    ) {
        private val ui = MobileUi(activity)
        val view = FrameLayout(activity)
        /** Step count and bars. Outside [view], so they stay in place while the steps slide. */
        val header = LinearLayout(activity).apply {orientation=LinearLayout.VERTICAL;tag="guide_header"}
        private lateinit var content:LinearLayout
        var method = if(!supportsPhoneActivation) WINDOWS else (state?.getInt("guide_method",initial)?:initial).coerceIn(PHONE,WINDOWS)
            private set
        var step = (state?.getInt("guide_step",-1)?:-1).coerceIn(-1,GET_APP)
            private set
        // Every page asks for something: the computer route starts by getting Sukut on the
        // computer and ends on Activate (connecting the cable is part of it); the phone route
        // explains the code beside the Pair button. Steps run in list order.
        private val steps get() = if(method==PHONE) listOf(DEVELOPER,PHONE_WIRELESS,PHONE_PAIR) else listOf(GET_APP,0,1,3)
        val progressCount get()=steps.size+1 // Choosing a method belongs inside Activation too.
        val progressIndex get()=if(step<0)0 else steps.indexOf(step)+1
        private var snapshot=""
        /** The computer is activating this phone, or has just done it: a picture of that instead of the steps. */
        private var arrival:ComputerArrival?=null
        val canNext get() = when {
            step<0 -> true
            method == PHONE && step == PHONE_WIRELESS -> WorkerConnection.ready || DeveloperOptionsControl.wirelessEnabled(activity)
            step == steps.last() -> WorkerConnection.ready
            else -> true
        }
        val nextLabel get()=if(step==steps.last())R.string.guide_continue else R.string.next
        init {
            if(step>=0 && step !in steps) step=if(step==GET_APP)steps.first() else steps.firstOrNull {it in 0..3 && it>=step}?:steps.last()
            render(false,0)
        }
        fun save(state:Bundle) {state.putInt("guide_method",method);state.putInt("guide_step",step)}
        fun back():Boolean {
            if(step<0)return false
            if(arrival!=null) {arrival=null;LocalActivationState.computerReady()}
            cancelPair();val at=steps.indexOf(step);step=if(at>0)steps[at-1] else -1;render(direction=-1);return true
        }
        fun next():Boolean {
            if(!canNext)return false
            if(step==steps.last()) {DeveloperOptionsControl.dismissCleanup(activity);if(!WorkerConnection.ready)PowerActivationRequest.cancel();return true}
            if(step<0) UiPrefs.setActivationMethod(activity,method)
            if(step<0 && method==WINDOWS) {step=GET_APP;render(direction=1);return false}
            if(step<0 || step==GET_APP) {
                // Skip what is already done: Developer options on, and USB debugging for the computer route.
                val developer=DeveloperOptionsControl.developerEnabled(activity)
                step=when {
                    method==WINDOWS && developer && DeveloperOptionsControl.usbEnabled(activity) -> 3
                    method==WINDOWS && developer -> 1
                    method==PHONE && developer && DeveloperOptionsControl.wirelessEnabled(activity) -> PHONE_PAIR
                    method==PHONE && developer -> PHONE_WIRELESS
                    else -> 0
                }
                render(direction=1);return false
            }
            val at=steps.indexOf(step);step=steps.getOrElse(at+1){steps.last()};render(direction=1);return false
        }
        fun refresh() {
            if(LocalActivationState.computerPending && !WorkerConnection.ready && arrival==null) {
                // First remembered, then told: cancelling reports back here at once.
                arrival=ComputerArrival(activity,ui);method=WINDOWS;UiPrefs.setActivationMethod(activity,WINDOWS);step=steps.last();cancelPair();render(direction=1);return
            }
            arrival?.let {shown->
                if(WorkerConnection.ready) shown.done() else if(!LocalActivationState.computerPending) {arrival=null;render()}
            }
            val now="${WorkerConnection.ready}:${WorkerConnection.debuggingTethered}:${DeveloperOptionsControl.available(activity)}:${DeveloperOptionsControl.developerEnabled(activity)}:${DeveloperOptionsControl.usbEnabled(activity)}:${DeveloperOptionsControl.wirelessEnabled(activity)}:${DeveloperOptionsControl.tileAdded(activity)}:${LocalActivationState.message}:${LocalActivationState.busy}"
            if(now!=snapshot) {snapshot=now;render()}
        }
        private fun body(id:Int) {content.addView(ui.text(id,15f,color=ui.secondary).apply {setPadding(0,ui.dp(8),0,ui.dp(18));setLineSpacing(ui.dp(2).toFloat(),1f)})}
        private fun title(id:Int,icon:Int) {
            content.addView(ui.icon(icon,ui.accent,30),LinearLayout.LayoutParams(ui.dp(30),ui.dp(30)).apply {bottomMargin=ui.dp(12)})
            content.addView(ui.text(id,25f,true).apply {isAccessibilityHeading=true})
        }
        private fun action(id:Int,icon:Int=R.drawable.ic_settings,primary:Boolean=false,tag:String?=null,click:()->Unit) {
            content.addView(ui.button(id,icon,if(primary)MobileUi.Tone.FILLED else MobileUi.Tone.TONAL,click).apply {this.tag=tag},LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(12)})
        }
        private fun picture(p:GuidePictures.Picture) {content.addView(GuidePictures.button(activity,p),LinearLayout.LayoutParams(-1,-2).apply {topMargin=ui.dp(8);bottomMargin=ui.dp(14)})}
        private fun openSettings() {runCatching {activity.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))}.onFailure {AudioTools.openAboutPhone(activity)}}
        private fun instruction(heading:Int,detail:Int,icon:Int,color:Int=ui.accent,number:Int?=null) {
            val headingText = activity.getString(heading)
            val label = if (number == null) headingText
                else activity.getString(R.string.guide_numbered_step, number, headingText)
            content.addView(ui.card(14).apply {
                addView(LinearLayout(activity).apply {
                    gravity=Gravity.CENTER_VERTICAL
                    addView(ui.icon(icon,color,22))
                    addView(ui.text(label,16f,true,color),LinearLayout.LayoutParams(0,-2,1f).apply {marginStart=ui.dp(10)})
                })
                if(detail!=0)addView(ui.text(detail,14f,color=ui.secondary).apply {setPadding(0,ui.dp(8),0,0)})
            },LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(12)})
        }
        private fun progress() {
            if(!showProgress)return
            header.removeAllViews()
            header.addView(ui.text(activity.getString(R.string.guide_progress,progressIndex+1,progressCount),13f,true,ui.secondary).apply {tag="guide_step_counter";accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE},LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(10)})
            header.addView(LinearLayout(activity).apply {
                tag="activation_progress_segments";importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                repeat(progressCount) {i->addView(View(activity).apply {isSelected=i<=progressIndex;background=ui.rounded(if(i<=progressIndex)ui.accent else ui.dividerColor,2)},LinearLayout.LayoutParams(0,ui.dp(4),1f).apply {if(i>0)marginStart=ui.dp(5)})}
            },LinearLayout.LayoutParams(-1,-2))
            SukutTypography.apply(header)
        }
        private fun statuses(vararg indices:Int) {
            content.addView(ActivationStatus.card(activity,*indices),LinearLayout.LayoutParams(-1,-2).apply {topMargin=ui.dp(12);bottomMargin=ui.dp(20)})
        }
        private fun choice(value:Int,title:Int,detail:Int,icon:Int) {
            val selected=method==value
            val recommended = value == (if (supportsPhoneActivation) PHONE else WINDOWS)
            content.addView(ui.card(18).apply {
                tag=if(value==WINDOWS)"guide_choose_computer" else "guide_choose_phone"
                background=ui.rounded(if(selected)ui.selectedColor else ui.cardColor,20).apply {setStroke(ui.dp(if(selected)2 else 1),if(selected)ui.accent else ui.dividerColor)}
                isSelected=selected;isClickable=true;isFocusable=true
                accessibilityDelegate=object:View.AccessibilityDelegate() {override fun onInitializeAccessibilityNodeInfo(host:View,info:AccessibilityNodeInfo) {super.onInitializeAccessibilityNodeInfo(host,info);info.className="android.widget.RadioButton";info.isCheckable=true;info.isChecked=selected}}
                contentDescription = buildList {
                    add(activity.getString(title))
                    if (recommended) add(activity.getString(R.string.guide_recommended))
                    add(activity.getString(detail))
                }.joinToString(". ")
                addView(LinearLayout(activity).apply {gravity=Gravity.CENTER_VERTICAL;addView(ui.icon(icon,if(selected)ui.accent else ui.secondary,26));addView(ui.text(title,19f,true),LinearLayout.LayoutParams(0,-2,1f).apply {marginStart=ui.dp(12)})})
                if(recommended)addView(ui.text(R.string.guide_recommended,12f,true,ui.accent).apply {setPadding(0,ui.dp(10),0,0)})
                addView(ui.text(detail,14f,color=ui.secondary).apply {setPadding(0,ui.dp(8),0,0)})
                ui.springPress(this)
                setOnClickListener {if(value==PHONE && !supportsPhoneActivation)return@setOnClickListener;ui.tap(this);cancelPair();method=value;UiPrefs.setActivationMethod(activity,value);render()}
                if(value==PHONE && !supportsPhoneActivation){isEnabled=false;alpha=.55f}
            },LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(14)})
        }
        private fun render(notify:Boolean=true,direction:Int=0) {
            content=LinearLayout(activity).apply {orientation=LinearLayout.VERTICAL}
            view.tag=if(method==WINDOWS)"guide_windows" else "guide_phone"
            progress()
            val arriving=arrival
            if(arriving!=null) {
                (arriving.view.parent as? android.view.ViewGroup)?.removeView(arriving.view)
                content.addView(arriving.view,LinearLayout.LayoutParams(-1,-2))
            } else if(step<0) {
                title(R.string.guide_choose_title,R.drawable.ic_worker)
                body(R.string.guide_why)
                if (supportsPhoneActivation) choice(PHONE, R.string.guide_method_phone, R.string.guide_phone_benefit, R.drawable.ic_phone)
                choice(WINDOWS, R.string.guide_method_windows, R.string.guide_computer_benefit, R.drawable.ic_setup_pc)
                if (!supportsPhoneActivation) choice(PHONE, R.string.guide_method_phone, R.string.guide_wireless_min_api, R.drawable.ic_phone)
            } else {
                when {
                    step==0 -> {
                        title(R.string.guide_dev_title,R.drawable.ic_developer_tile)
                        statuses(0)
                        if(!DeveloperOptionsControl.developerEnabled(activity) && method==WINDOWS && DeveloperOptionsControl.available(activity)) {
                            body(R.string.guide_developer_body)
                            action(R.string.dev_enable_usb,R.drawable.ic_developer_tile,true) {DeveloperOptionsControl.changeFromGuide(activity,true);refresh()}
                        } else if(!DeveloperOptionsControl.developerEnabled(activity)) {body(R.string.guide_developer_body);action(R.string.guide_about_phone,R.drawable.ic_phone){AudioTools.openAboutPhone(activity)}}
                    }
                    method==WINDOWS -> computerStep()
                    else -> phoneStep()
                }
                if (method == PHONE && !WorkerConnection.ready && !LocalActivationState.busy) {
                    content.addView(ui.button(R.string.watch_phone_tutorial, R.drawable.ic_tutorial_video, MobileUi.Tone.FILLED) {
                        AudioTools.website(activity, ReleaseLinks.PHONE_TUTORIAL)
                    }.apply {
                        tag = "guide_phone_video"
                        // A calm video red, so it does not look like another step of the guide.
                        setTextColor(android.graphics.Color.WHITE)
                        compoundDrawableTintList = null
                        background = android.graphics.drawable.RippleDrawable(
                            android.content.res.ColorStateList.valueOf(0x33FFFFFF), ui.rounded(0xFFB9474A.toInt(), 18), ui.rounded(android.graphics.Color.WHITE, 18))
                    }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(12) })
                }
            }
            SukutTypography.apply(content)
            StartupMotion.slidePage(view,content,direction,wrapContent=true)
            if(direction!=0)view.post {var p=view.parent;while(p!=null){if(p is android.widget.ScrollView){p.scrollTo(0,0);break};p=p.parent}}
            if(notify)changed()
        }
        /** Sukut on the computer: Microsoft Store first (most people use Windows), then a small Snap Store row for Ubuntu. */
        private fun getApp() {
            title(R.string.guide_get_app_title,R.drawable.ic_setup_pc)
            body(R.string.guide_get_app_body)
            content.addView(ui.card(18).apply {
                tag="guide_store_windows"
                background=ui.rounded(ui.selectedColor,20).apply {setStroke(ui.dp(2),ui.accent)}
                addView(LinearLayout(activity).apply {
                    gravity=Gravity.CENTER_VERTICAL
                    addView(android.widget.ImageView(activity).apply {setImageResource(R.drawable.ic_store_microsoft);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO},LinearLayout.LayoutParams(ui.dp(44),ui.dp(44)))
                    addView(ui.text(R.string.guide_store_windows_title,18f,true),
                        LinearLayout.LayoutParams(0,-2,1f).apply {marginStart=ui.dp(14)})
                })
                addView(ui.button(R.string.guide_store_windows_button,0,MobileUi.Tone.FILLED){AudioTools.website(activity,ReleaseLinks.MICROSOFT_STORE)}.apply {tag="guide_open_microsoft_store"},LinearLayout.LayoutParams(-1,-2).apply {topMargin=ui.dp(14)})
            },LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(12)})
            content.addView(LinearLayout(activity).apply {
                tag="guide_open_snap_store"
                gravity=Gravity.CENTER_VERTICAL;minimumHeight=ui.dp(58)
                setPaddingRelative(ui.dp(16),ui.dp(10),ui.dp(14),ui.dp(10))
                background=ui.pressable(ui.cardColor,20);isClickable=true;isFocusable=true
                contentDescription=activity.getString(R.string.guide_store_linux_title)+". "+activity.getString(R.string.guide_store_linux_detail)
                setOnClickListener {ui.tap(this);AudioTools.website(activity,ReleaseLinks.SNAP_STORE)}
                addView(android.widget.ImageView(activity).apply {setImageResource(R.drawable.ic_store_ubuntu);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO},LinearLayout.LayoutParams(ui.dp(40),ui.dp(40)).apply {marginEnd=ui.dp(14)})
                addView(LinearLayout(activity).apply {
                    orientation=LinearLayout.VERTICAL
                    addView(ui.text(R.string.guide_store_linux_title,16f))
                    addView(ui.text(R.string.guide_store_linux_detail,14f,color=ui.secondary).apply {setPadding(0,ui.dp(2),0,0)})
                },LinearLayout.LayoutParams(0,-2,1f))
                addView(ui.icon(R.drawable.ic_chevron,ui.secondary,18).apply {alpha=.7f})
            },LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(12)})
            content.addView(ui.text(R.string.guide_get_app_done,13f,color=ui.secondary).apply {setPadding(0,ui.dp(6),0,0)})
        }
        private fun computerStep() {when(step) {
            GET_APP -> getApp()
            1 -> {title(R.string.guide_usb_title,R.drawable.ic_phone);statuses(1);if(!DeveloperOptionsControl.usbEnabled(activity)){body(R.string.guide_windows_1_body);action(R.string.guide_developer_options){openSettings()};picture(GuidePictures.Picture.DEVELOPER)}}
            3 -> {
                if(WorkerConnection.ready) {
                    title(R.string.guide_phone_ready_title,R.drawable.ic_worker)
                    statuses(0,1,2)
                    instruction(R.string.ready_start,R.string.ready_start_usb_body,R.drawable.ic_power,ui.readyColor)
                    body(R.string.dev_turn_off_note)
                } else {
                    title(R.string.guide_activate_title,R.drawable.ic_worker)
                    statuses(2)
                    instruction(R.string.guide_connect_title,R.string.guide_windows_2_body,R.drawable.ic_setup_pc,number=1)
                    instruction(R.string.route_open_computer,R.string.route_open_computer_body,R.drawable.ic_setup_pc,number=2)
                    instruction(R.string.route_phone,R.string.route_phone_body,R.drawable.ic_phone,ui.warning,number=3)
                    instruction(R.string.route_activate,R.string.route_activate_body,R.drawable.ic_worker,number=4)
                    body(R.string.dev_turn_off_note)
                }
            }
        }}
        private fun phoneStep() {when(step) {
            PHONE_WIRELESS -> {
                title(R.string.guide_wireless_title, R.drawable.ic_setup_wireless)
                statuses(3)
                if (!DeveloperOptionsControl.wirelessEnabled(activity)) {
                    body(R.string.guide_wireless_body)
                    action(R.string.guide_open_wireless, R.drawable.ic_setup_wireless, true, "guide_open_wireless") {
                        AudioTools.openWirelessDebugging(activity, 704)
                    }
                    picture(GuidePictures.Picture.WIRELESS)
                }
            }
            PHONE_PAIR -> {
                if (LocalActivationState.busy && LocalActivationState.message in listOf(R.string.local_searching, R.string.local_activating, R.string.local_paired)) {
                    title(R.string.auto_title, R.drawable.ic_worker)
                    body(LocalActivationState.message)
                    action(R.string.cancel, R.drawable.ic_info) { cancelPair() }
                } else if (WorkerConnection.ready) {
                    title(R.string.guide_phone_ready_title, R.drawable.ic_worker)
                    statuses(0,3,2)
                } else {
                    title(R.string.guide_pair_title, R.drawable.ic_pair_key)
                    statuses(2)
                    val result = LocalActivationState.message
                    if (result == R.string.local_pair_failed || LocalActivationState.busy) body(result)
                    if (!LocalActivationState.busy) {
                        if (result != R.string.local_pair_failed) body(R.string.guide_manual_pair_short)
                        action(R.string.local_pair_button,R.drawable.ic_pair_key,true,"guide_pair_phone",pair)
                        if (!DeveloperOptionsControl.wirelessEnabled(activity))
                            action(R.string.guide_open_wireless, R.drawable.ic_setup_wireless) { AudioTools.openWirelessDebugging(activity, 704) }
                    } else action(R.string.cancel, R.drawable.ic_info) { cancelPair() }
                    picture(GuidePictures.Picture.NOTIFICATION)
                }
            }
        }}
    }
}

/** The same connecting button as on Home while the computer starts Sukut, and then that it worked. */
internal class ComputerArrival(activity:Activity,private val ui:MobileUi) {
    private var finished=false
    private val power=PowerButton(activity,ui.palette,170).apply {isClickable=false;isFocusable=false;setMode(CleanerPrefs.sourcePreset(activity),ui.accent)}
    private val title=ui.text(R.string.auto_title,25f,true).apply {isAccessibilityHeading=true;accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE;gravity=Gravity.CENTER;textAlignment=View.TEXT_ALIGNMENT_CENTER}
    private val detail=ui.text(R.string.pc_auto_step,16f,color=ui.secondary).apply {gravity=Gravity.CENTER;textAlignment=View.TEXT_ALIGNMENT_CENTER;setPadding(0,ui.dp(8),0,ui.dp(18));minLines=2}
    val view=ui.card(20).apply {
        tag="computer_arrival";gravity=Gravity.CENTER_HORIZONTAL
        addView(power,LinearLayout.LayoutParams(-2,-2).apply {topMargin=ui.dp(18);bottomMargin=ui.dp(10)})
        addView(title,LinearLayout.LayoutParams(-1,-2));addView(detail,LinearLayout.LayoutParams(-1,-2))
    }
    init {power.show(PowerButton.State.CONNECTING,activity.getString(R.string.auto_title))}
    fun done() {
        if(finished)return
        finished=true
        power.setMode(CleanerPrefs.SOURCE_MUSIC_FILTER,ui.readyColor);power.show(PowerButton.State.OFF,ui.activity.getString(R.string.guide_phone_ready_title))
        title.setText(R.string.guide_phone_ready_title);title.setTextColor(ui.readyColor);detail.setText(R.string.pc_auto_ready_detail)
    }
}
