package com.goalgate.app.detection

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import com.goalgate.app.GoalGateApp
import com.goalgate.app.data.Engine
import com.goalgate.app.data.TriggerLog
import com.goalgate.app.data.dayOffNow
import com.goalgate.app.ui.PauseActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The brain shared by both detection engines. An engine has one job: say
 * "app X is now in front". This object decides whether to show the pause.
 *
 * THE RULE. A pause appears only when BOTH are true:
 *
 *   1. a chosen app has just come to the front, and
 *   2. no time is running for it.
 *
 * On the pause the user either closes the app or gives it time ("open for 15
 * minutes"). That time is a [Pass]. While it runs nothing interrupts: not
 * changing videos, not a trip to another app or the home screen, not locking
 * the phone. When it runs out and the user is still in the app, one "time is
 * up" screen appears. If they already left, it ends silently.
 *
 * Breaks and downtime are the same thing, for every chosen app at once.
 *
 * Passes are saved on the phone after every change, so a restart of GoalGate
 * or of the phone does not lose them.
 */
object GateController {

    private const val TAG = "GoalGate"
    private const val KEY_PASSES = "passes"

    /** The packages the user picked. Kept up to date by [watchSelectedApps]. */
    @Volatile
    private var selectedPackages: Set<String> = emptySet()

    /** The app in front, according to the last report. Null while the screen is off, or when unknown. */
    private var front: String? = null

    /** When [front] came to the front. */
    private var frontSince = 0L

    /** The app that was in front when the screen turned off. */
    private var frontBeforeScreenOff: String? = null

    private val passes = PassBook()

    /** The passes running now, for the app's own screens. */
    val running: StateFlow<List<Pass>> get() = runningFlow
    private val runningFlow = MutableStateFlow<List<Pass>>(emptyList())

    /** The ended pass "time is up" was last shown for, so it is asked once and not again when another app's time ends. */
    private var asked: Pass? = null

    /** Telling real opens from the flicker while an app closes (see SwitchGuard). */
    private val guard = SwitchGuard()

    private val handler = Handler(Looper.getMainLooper())
    private val timeIsUp = Runnable { onTimeIsUp() }

    private var appContext: Context? = null
    private var initialized = false

    /** The engine that last reported, so a "time is up" screen is logged under it. */
    private var lastEngine = Engine.USAGE

    // ---- Replaced by tests ----

    /** The time now, in ms since 1970. */
    @VisibleForTesting
    internal var clock: () -> Long = { System.currentTimeMillis() }

    /** Android's activity log (null without usage access). */
    @VisibleForTesting
    internal var readLog: (Context, Long) -> List<ForegroundProbe.Event>? = ForegroundProbe::readLog

    /** Is this package a home screen? */
    @VisibleForTesting
    internal var isHome: (Context, String) -> Boolean = ForegroundProbe::isHomeScreen

    // ---- Starting up ----

    /** Called once when the app process starts (from GoalGateApp). Loads the saved passes. */
    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val app = context.applicationContext
        appContext = app
        passes.restore(statePrefs(app).getString(KEY_PASSES, null))
        // GoalGate restarted (an update, or Android stopped it). Ask Android which
        // app is in front, so an event from inside that app is not taken for an open.
        if (isScreenOn(app)) {
            val inFront = readLog(app, clock())?.let { ForegroundProbe.frontApp(it) }
            if (inFront != app.packageName) front = inFront
        }
        passesChanged()
    }

    private var screenReceiverRegistered = false

    /** Keeps the chosen apps in sync with the database while [scope] lives. Both services call this when they start. */
    fun watchSelectedApps(context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        init(app)
        registerScreenReceiver(app)
        val dao = (app as GoalGateApp).database.selectedAppDao()
        scope.launch {
            dao.observeAll().collect { apps -> selectedPackages = apps.map { it.packageName }.toSet() }
        }
    }

    // ---- An app comes to the front ----

    /**
     * Called by an engine when an app comes to the front.
     * @param openedAt when that happened (ms since 1970), to measure how long the pause took to appear.
     */
    @Synchronized
    fun onForegroundApp(context: Context, packageName: String, openedAt: Long, engine: Engine) {
        lastEngine = engine
        if (packageName == front) return // still the same app: a new screen, a new video, a menu
        val now = clock()
        val previous = front
        val previousFor = now - frontSince
        previous?.let { guard.left(it, now) }
        front = packageName
        frontSince = now
        cancelSecondLook() // it belonged to the app that was just left
        scheduleTimeIsUp()
        if (!needsPause(context, packageName, now)) return

        if (guard.isSuspicious(packageName, now)) {
            // Seen again right after it was left or closed. It may only be the app
            // closing (or its small floating video), so look again in a moment.
            if (previous != null && previousFor < SwitchGuard.TOO_FAST_TO_TAP_MS &&
                isHome(context, previous) && readLog(context, now) == null
            ) {
                // Without Android's activity log a second look has nothing new to see. But the home
                // screen came up only a blink ago, too short to have tapped an icon: still at home.
                front = previous
                return
            }
            lookAgain(SwitchGuard.CONFIRM_MS) {
                if (isReallyInFront(context, packageName) && needsPause(context, packageName, clock())) {
                    showPause(context, packageName, clock(), engine)
                }
            }
            return
        }
        showPause(context, packageName, openedAt, engine)
    }

    /** THE RULE, minus "just came to the front", which the caller knows. */
    private fun needsPause(context: Context, packageName: String, now: Long): Boolean =
        packageName != context.packageName &&
            packageName in selectedPackages &&
            passes.covering(packageName, now) == null &&
            !isDayOff(context, now)

    /** The full pause, or "time is up" if the time for this app ran out only moments ago. */
    private fun showPause(context: Context, packageName: String, openedAt: Long, engine: Engine) {
        val ended = passes.justEnded(packageName, clock())
        if (ended != null) asked = ended
        Log.d(TAG, "Pause for $packageName via $engine" + if (ended != null) " (time is up)" else "")
        val intent = if (ended == null) {
            PauseActivity.createIntent(context, packageName, openedAt, engine)
        } else {
            PauseActivity.createIntent(
                context, packageName, openedAt, engine,
                reason = when (ended.kind) {
                    PassKind.APP -> TriggerLog.REASON_TIME_CHECK
                    PassKind.BREAK -> TriggerLog.REASON_BREAK_END
                    PassKind.DOWNTIME -> TriggerLog.REASON_DOWNTIME_END
                },
                minutesUsed = ended.minutes,
                goalId = ended.goalId,
            )
        }
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            // Android refused to open the screen (usually a missing permission).
            Log.w(TAG, "Could not open the pause screen", e)
        }
    }

    // ---- What the user decides on the pause ----

    /** "Open for [minutes]": leave this one app alone until then. */
    @Synchronized
    fun openFor(packageName: String, minutes: Int, goalId: Long? = null) {
        val now = clock()
        passes.settle(packageName, now)
        passes.start(Pass(PassKind.APP, packageName, minutes, now + minutes * 60_000L, goalId))
        passesChanged()
    }

    /** A break or downtime: leave every chosen app alone until then. */
    @Synchronized
    fun startRest(minutes: Int, isBreak: Boolean) {
        val kind = if (isBreak) PassKind.BREAK else PassKind.DOWNTIME
        passes.start(Pass(kind, null, minutes, clock() + minutes * 60_000L))
        passesChanged()
    }

    /**
     * Close (or Back) on the pause for [packageName]. For a few seconds after,
     * a report of that app is checked twice before a new pause (see SwitchGuard).
     */
    @Synchronized
    fun noteClosed(packageName: String) {
        val now = clock()
        guard.closed(packageName, now)
        passes.settle(packageName, now)
        passesChanged()
    }

    /**
     * "End now", from the notification or the Goals tab.
     * Returns true if the user is in an app this pass was covering, so the caller can take them home.
     */
    @Synchronized
    fun endNow(id: String): Boolean {
        val pass = passes.remove(id) ?: return false
        passesChanged()
        val current = front ?: return false
        val inside = if (pass.packageName == null) current in selectedPackages else current == pass.packageName
        val now = clock()
        if (!inside || passes.covering(current, now) != null) return false
        guard.closed(current, now)
        return true
    }

    // ---- Time is up ----

    /** Something ran out. If the user is still in an app it covered, show "time is up". */
    @Synchronized
    private fun onTimeIsUp() {
        val context = appContext ?: return
        passesChanged()
        val packageName = front ?: return
        val ended = passes.justEnded(packageName, clock())
        if (ended == null || ended == asked || !needsPause(context, packageName, clock())) return
        // The user may be leaving at this very moment. This is never urgent, so look again shortly.
        lookAgain(SwitchGuard.CHECK_CONFIRM_MS) {
            if (isReallyInFront(context, packageName) && needsPause(context, packageName, clock())) {
                showPause(context, packageName, clock(), lastEngine)
            }
        }
    }

    /** Sets the alarm for the next pass that ends. Called on every report too, because the timer stops while the phone sleeps. */
    private fun scheduleTimeIsUp() {
        handler.removeCallbacks(timeIsUp)
        val now = clock()
        passes.nextEnd(now)?.let { handler.postDelayed(timeIsUp, it - now) }
    }

    /** Saves the passes, tells the screens and the notification, and sets the next alarm. */
    private fun passesChanged() {
        val context = appContext ?: return
        val now = clock()
        statePrefs(context).edit().putString(KEY_PASSES, passes.toJson(now)).apply()
        runningFlow.value = passes.running(now)
        PassNotification.update(context, runningFlow.value)
        scheduleTimeIsUp()
    }

    // ---- A second look ----

    /** A decision that waits a moment. Cancelled as soon as another app comes to the front. */
    private var secondLook: Runnable? = null

    private fun cancelSecondLook() {
        secondLook?.let { handler.removeCallbacks(it) }
        secondLook = null
    }

    private fun lookAgain(delayMs: Long, action: () -> Unit) {
        cancelSecondLook()
        val runnable = Runnable { synchronized(this) { secondLook = null; action() } }
        secondLook = runnable
        handler.postDelayed(runnable, delayMs)
    }

    /**
     * True if the screen is on and [packageName] is still in front: the last
     * report says so, and Android's activity log (when GoalGate may read it)
     * does not say otherwise.
     */
    private fun isReallyInFront(context: Context, packageName: String): Boolean {
        if (!isScreenOn(context) || front != packageName) return false
        val now = clock()
        val log = readLog(context, now) ?: return true
        if (ForegroundProbe.isInFront(log, packageName, now) != false) return true
        Log.d(TAG, "$packageName was reported in front, but Android says it left")
        front = null
        return false
    }

    // ---- The screen ----

    private fun isScreenOn(context: Context): Boolean =
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

    /** Screen off counts as leaving the app. Unlocking back into it counts as coming back. */
    @Synchronized
    @VisibleForTesting
    internal fun onScreenChanged(screenOn: Boolean) {
        val context = appContext ?: return
        if (!screenOn) {
            cancelSecondLook()
            front?.let { frontBeforeScreenOff = it }
            front = null
            return
        }
        passesChanged()
        val before = frontBeforeScreenOff ?: return
        frontBeforeScreenOff = null
        // The engine usually reports the app by itself. If it stays quiet, check it here.
        lookAgain(SwitchGuard.CONFIRM_MS) {
            if (front == null) {
                front = before
                if (isReallyInFront(context, before) && needsPause(context, before, clock())) {
                    showPause(context, before, clock(), lastEngine)
                }
            }
        }
    }

    private fun registerScreenReceiver(context: Context) {
        if (screenReceiverRegistered) return
        screenReceiverRegistered = true
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT) // unlocked
            addAction(Intent.ACTION_SCREEN_ON)    // on without a lock screen
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> onScreenChanged(screenOn = false)
                    Intent.ACTION_USER_PRESENT -> onScreenChanged(screenOn = true)
                    Intent.ACTION_SCREEN_ON -> {
                        // With a lock screen, wait for ACTION_USER_PRESENT instead.
                        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                        if (!keyguard.isKeyguardLocked) onScreenChanged(screenOn = true)
                    }
                }
            }
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    // ---- Days off, reset, tests ----

    /** True on a day the user switched GoalGate off (weekends or public holidays, see Settings). */
    private fun isDayOff(context: Context, now: Long): Boolean {
        val settings = (context.applicationContext as? GoalGateApp)?.settings ?: return false
        val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneId.systemDefault())
        return dayOffNow(context, settings, at) != null
    }

    private fun statePrefs(context: Context) = context.getSharedPreferences("gate_state", Context.MODE_PRIVATE)

    /** Forgets every pass and the last app seen (used by "Reset GoalGate"). */
    @Synchronized
    fun forgetEverything() {
        cancelSecondLook()
        guard.clear()
        passes.clear()
        front = null
        frontBeforeScreenOff = null
        frontSince = 0
        asked = null
        passesChanged()
    }

    /** For tests only: a clean controller with [packages] as the chosen apps. */
    @VisibleForTesting
    @Synchronized
    internal fun resetForTest(context: Context, packages: Set<String>) {
        appContext = context.applicationContext
        readLog = { _, _ -> null }
        isHome = ForegroundProbe::isHomeScreen
        forgetEverything()
        initialized = true
        selectedPackages = packages
    }

    /** For tests only: GoalGate is stopped and started again, keeping what it saved on the phone. */
    @VisibleForTesting
    @Synchronized
    internal fun restartForTest(context: Context) {
        handler.removeCallbacks(timeIsUp)
        cancelSecondLook()
        guard.clear()
        passes.clear()
        front = null
        frontBeforeScreenOff = null
        initialized = false
        init(context)
    }
}
