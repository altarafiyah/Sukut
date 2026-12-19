package com.osama.cleanwave

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.*
import java.util.concurrent.Executors

/** Exists for at most 150 seconds during recovery or an explicit pairing session. */
class LocalActivationService : Service() {
    override fun attachBaseContext(base: android.content.Context) { super.attachBaseContext(UiPrefs.wrapLocale(base)) }
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var discovery: LocalAdbDiscovery? = null
    private var session: LocalAdb? = null
    private var pairingPort = 0
    private var connectPort = 0
    private var manualConnect = false
    private var code: String? = null
    private var paired = false
    private var working = false
    private var preferPair = false
    private var destroyed = false
    /** Android accepted startForeground. Nothing else in this service runs before that. */
    private var promoted = false
    private var connectRetries = 0
    private val evidence = PairingEvidence()
    private var refusedPort = 0
    /**
     * Asks the port that refused Sukut's key once more, without waiting for discovery. That
     * port is the live one. Another port announced meanwhile is usually an old one.
     */
    private val checkAgain = object : Runnable {
        override fun run() {
            if (destroyed || preferPair || manualConnect || refusedPort == 0) return
            if (working) { main.postDelayed(this, 250); return }
            connectPort = refusedPort; refusedPort = 0
            attempt()
        }
    }
    private var lastFailure = R.string.local_timeout
    private val rediscover = Runnable {
        if (!destroyed && !working && !preferPair && !manualConnect) {
            if (WorkerConnection.ready) finish(R.string.local_ready)
            else if (!DeveloperOptionsControl.wifiConnected(this)) finish(R.string.local_no_wifi)
            else if (!DeveloperOptionsControl.wirelessEnabled(this)) finish(R.string.reconnect_debugging)
            else if (ReconnectPolicy.delay(connectRetries) == null) finish(exhausted())
            else {
                connectRetries++
                connectPort = 0
                pairingPort = 0
                discovery?.close()
                discovery = null
                discover()
            }
        }
    }
    private fun scheduleDiscovery() {
        main.removeCallbacks(rediscover)
        if (!preferPair && !manualConnect && !working) {
            main.postDelayed(rediscover, ReconnectPolicy.delay(connectRetries) ?: 5000)
        }
    }
    private fun exhausted() = if (evidence.mustPair(last = true)) R.string.reconnect_pair else lastFailure
    private val timeout = Runnable { finish(timedOut()) }
    private fun timedOut() = if (evidence.mustPair(last = true)) R.string.reconnect_pair else failure(R.string.local_timeout)
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.local_title), NotificationManager.IMPORTANCE_DEFAULT))
        manager.cancel(PAIR_NOTICE)
    }
    /**
     * Android can accept startForegroundService and still refuse here, for example for a
     * start it attributes to BOOT_COMPLETED. The caller cannot catch that, so it ends here.
     */
    @android.annotation.SuppressLint("ForegroundServiceType") // AGP8.7 false positive with compileSdk36; merged manifest + device test verify shortService.
    private fun promote(): Boolean {
        if (promoted) return true
        val note = notification(R.string.local_searching)
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            else startForeground(ID, note)
        } catch (problem: IllegalStateException) { // ForegroundServiceStartNotAllowedException on API 31+.
            android.util.Log.w("SukutLocalActivation", "Foreground start refused: ${problem.javaClass.simpleName}, api=${Build.VERSION.SDK_INT}, visible=${SukutApplication.uiVisible}")
            return false
        }
        promoted = true
        main.postDelayed(timeout, 150000)
        return true
    }
    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        if (!promote()) {
            val quiet = intent?.getBooleanExtra(QUIET, false) == true
            LocalActivationState.update(if (quiet) 0 else R.string.local_activate_failed, false)
            (application as SukutApplication).recovery.deferUntilOpened()
            // Only this start: a later one, such as the user's own tap, still gets its turn.
            stopSelf(id); return START_NOT_STICKY
        }
        if (intent?.action == CANCEL) { finish(R.string.local_cancelled); return START_NOT_STICKY }
        val reply = intent?.let { RemoteInput.getResultsFromIntent(it) }?.getCharSequence(CODE)?.toString()
        val supplied = reply ?: intent?.getStringExtra(CODE)
        if (supplied != null) {
            val entered = AdbWire.pairingCodeFromInput(supplied)
            if (entered == null) { update(R.string.local_bad_code); return START_NOT_STICKY }
            code = entered; preferPair = true
        }
        when (intent?.action) {
            PAIR -> preferPair = true
            ACTIVATE -> if (!working) preferPair = false
        }
        intent?.getIntExtra("pair_port", 0)?.takeIf(AdbWire::validPort)?.let { pairingPort = it }
        if (intent?.action == ACTIVATE && !working) {
            val port = intent.getIntExtra(CONNECT_PORT, 0)
            manualConnect = AdbWire.validPort(port)
            if (manualConnect) connectPort = port
        }
        if (WorkerConnection.ready && !preferPair) { finish(R.string.local_ready); return START_NOT_STICKY }
        // No Wi-Fi means no Wireless debugging: stop at once with a clear reason.
        if (!DeveloperOptionsControl.wifiConnected(this)) { finish(R.string.local_no_wifi); return START_NOT_STICKY }
        if (!manualConnect) discover()
        attempt(); return START_NOT_STICKY
    }
    private fun discover() {
        if (destroyed || discovery != null) return
        update(if (preferPair) R.string.local_pair_wait else R.string.local_searching)
        discovery = LocalAdbDiscovery(this) { pairing, port ->
            if (pairing) pairingPort = port else if (!manualConnect) connectPort = port
            attempt()
        }.also { it.start() }
        scheduleDiscovery()
    }
    private fun attempt() {
        if (working) return
        val pairing = preferPair && !paired
        if (pairing && (pairingPort == 0 || code == null)) { update(R.string.local_pair_wait); return }
        if (!pairing && connectPort == 0) return
        val port = if (pairing) pairingPort else connectPort
        main.removeCallbacks(rediscover)
        working = true
        val entered = code; code = null
        update(if (pairing) R.string.local_pairing else R.string.local_activating)
        val client = LocalAdb(); session = client
        executor.execute {
            val result = runCatching { if (pairing) client.pair(this, port, entered!!) else client.activate(this, port) }
            client.close()
            main.post {
                if (destroyed) return@post
                working = false; session = null
                if (result.isSuccess) { evidence.accepted(); PairingLost.set(this, false) }
                if (!pairing && WorkerConnection.ready) { finish(R.string.local_ready); return@post }
                if (result.isSuccess) {
                    if (pairing) {
                        paired = true
                        preferPair = false
                        connectRetries = 0
                        lastFailure = R.string.local_timeout
                        update(R.string.local_paired)
                        scheduleDiscovery()
                        attempt()
                    }
                    else finish(R.string.local_ready)
                } else {
                    // Never log a six-digit code or TLS/key material.
                    val failure = result.exceptionOrNull()
                    val refused = failure as? IdentityRefused
                    if (!pairing) {
                        if (refused != null) evidence.refused(refused.certain)
                        else if (client.stage.startsWith("worker")) evidence.accepted()
                    }
                    android.util.Log.w("SukutLocalActivation", "${client.stage}: ${failure?.javaClass?.simpleName}/${failure?.cause?.javaClass?.simpleName}")
                    if (pairing) { code = null; update(R.string.local_pair_failed) }
                    else if(preferPair) { update(R.string.local_pair_wait); attempt() }
                    else if (failure is PairingRequired || evidence.mustPair(last = manualConnect)) finish(R.string.reconnect_pair)
                    else if (manualConnect) finish(failure(R.string.local_manual_failed))
                    else {
                        lastFailure = when (client.stage) {
                            "worker bootstrap", "worker Binder" -> R.string.reconnect_worker
                            "ADB TLS" -> R.string.reconnect_tls
                            "saved identity" -> R.string.reconnect_key
                            else -> R.string.local_activate_failed
                        }
                        if (!DeveloperOptionsControl.wifiConnected(this)) finish(R.string.local_no_wifi)
                        else if (!DeveloperOptionsControl.wirelessEnabled(this)) finish(R.string.reconnect_debugging)
                        else if (ReconnectPolicy.delay(connectRetries) == null) finish(exhausted())
                        else {
                            update(R.string.local_searching)
                            if (refused?.certain == true) {
                                refusedPort = port
                                main.removeCallbacks(checkAgain); main.postDelayed(checkAgain, PairingEvidence.CHECK_AGAIN)
                                scheduleDiscovery()
                            } else if (connectPort != 0 && connectPort != port) {
                                connectRetries++
                                attempt()
                            } else {
                                connectPort = 0
                                discovery?.close()
                                discovery = null
                                scheduleDiscovery()
                            }
                        }
                    }
                }
            }
        }
    }
    private fun notification(text: Int): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, ReactivationActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val reply = PendingIntent.getService(this, 1, Intent(this, LocalActivationService::class.java).setAction(PAIR), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        val cancel = PendingIntent.getService(this, 2, Intent(this, LocalActivationService::class.java).setAction(CANCEL), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).apply {
            if(Build.VERSION.SDK_INT>=31)setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }.setSmallIcon(R.drawable.ic_sukut_tile)
            .setContentTitle(getString(R.string.local_title)).setContentText(getString(text))
            .setStyle(Notification.BigTextStyle().bigText(getString(text))).setContentIntent(open)
            .setOnlyAlertOnce(true).setOngoing(true)
            .apply {
                if (preferPair && !paired) addAction(Notification.Action.Builder(null, getString(R.string.local_enter_code), reply)
                    .addRemoteInput(RemoteInput.Builder(CODE).setLabel(getString(R.string.local_code)).build()).build())
            }
            .addAction(Notification.Action.Builder(null, getString(R.string.cancel), cancel).build()).build()
    }
    private fun update(text: Int) {
        getSystemService(NotificationManager::class.java).notify(ID, notification(text))
        LocalActivationState.update(text, true, posted = true)
    }
    private fun finish(text: Int) {
        main.removeCallbacksAndMessages(null)
        discovery?.close(); discovery = null
        code = null
        if (text == R.string.reconnect_pair) PairingLost.set(this, true)
        LocalActivationState.update(text, false)
        if (!SukutApplication.uiVisible && (text == R.string.reconnect_pair || text == R.string.reconnect_tls)) {
            val intent = Intent(this, ReactivationActivity::class.java).putExtra("recovery_failure", text)
            val open = PendingIntent.getActivity(this, PAIR_NOTICE, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val note = Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_sukut_tile).setContentTitle(getString(R.string.local_title))
                .setContentText(getString(text)).setStyle(Notification.BigTextStyle().bigText(getString(text)))
                .setContentIntent(open).setAutoCancel(true).build()
            getSystemService(NotificationManager::class.java).notify(PAIR_NOTICE, note)
        }
        stopSelf()
    }
    /** Wi-Fi dropped during the attempt: that is the reason to show, not a generic failure. */
    private fun failure(text: Int) = if (DeveloperOptionsControl.wifiConnected(this)) text else R.string.local_no_wifi
    override fun onTimeout(startId: Int) { finish(timedOut()) }
    override fun onTimeout(startId: Int, fgsType: Int) { finish(timedOut()) }
    override fun onDestroy() {
        destroyed = true
        code = null; main.removeCallbacksAndMessages(null)
        discovery?.close(); discovery = null; session?.close(); session = null
        executor.shutdownNow(); stopForeground(STOP_FOREGROUND_REMOVE)
        if (LocalActivationState.busy) LocalActivationState.update(R.string.local_cancelled, false)
        super.onDestroy()
    }
    companion object {
        const val PAIR = BuildConfig.APPLICATION_ID + ".LOCAL_PAIR"
        const val ACTIVATE = BuildConfig.APPLICATION_ID + ".LOCAL_ACTIVATE"
        const val CANCEL = BuildConfig.APPLICATION_ID + ".LOCAL_CANCEL"
        const val CODE = "pairing_code"
        const val CONNECT_PORT = "connect_port"
        const val QUIET = "quiet"
        const val CHANNEL = "local_activation"
        private const val ID = 41
        private const val PAIR_NOTICE = 4186
    }
}

