package com.osama.cleanwave

/** Only short status text, never pairing codes/keys. No retained Activity. */
internal object LocalActivationState {
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    var computerPending = false; private set
    private val endWait = Runnable {
        computerPending = false
        listeners.toList().forEach { it() }
    }
    fun waitForComputer() {
        computerPending = true
        main.removeCallbacks(endWait)
        main.postDelayed(endWait, 20000L)
        listeners.toList().forEach { it() }
    }
    fun computerReady() {
        if (!computerPending) return
        main.removeCallbacks(endWait)
        endWait.run()
    }
    var message = 0; private set
    var busy = false; private set
    var notificationReady = false; private set
    private val listeners = LinkedHashSet<() -> Unit>()
    fun add(listener: () -> Unit) { listeners.add(listener) }
    fun remove(listener: () -> Unit) { listeners.remove(listener) }
    fun update(text: Int, running: Boolean, posted: Boolean = false) {
        message = text; busy = running; notificationReady = running && posted
        listeners.toList().forEach { it() }
    }
}
