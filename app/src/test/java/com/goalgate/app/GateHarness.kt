package com.goalgate.app

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.goalgate.app.data.Engine
import com.goalgate.app.detection.ForegroundProbe
import com.goalgate.app.detection.GateController
import com.goalgate.app.ui.PauseActivity
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Plays a user's day against the real GateController, with simulated time. */
class GateHarness(start: LocalDateTime = LocalDateTime.of(2026, 11, 23, 10, 0)) { // a Monday

    val app: Application = ApplicationProvider.getApplicationContext()
    val youtube = "com.google.android.youtube"
    val instagram = "com.instagram.android"
    val home = "com.sec.android.app.launcher"
    val messages = "com.google.android.apps.messaging"
    val own: String = app.packageName

    /** When true, Android's activity log is available, as with usage access. */
    var hasLog = true
    private val log = ArrayList<ForegroundProbe.Event>()
    private var inFront: String? = null
    var engine = Engine.USAGE

    init {
        startAt(start)
        GateController.resetForTest(app, setOf(youtube, instagram))
        GateController.isHome = { _, pkg -> pkg == home }
        GateController.readLog = { _, _ -> if (hasLog) log.toList() else null }
        screen(on = true)
        shown()
    }

    fun startAt(at: LocalDateTime) {
        val base = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val t0 = SystemClock.uptimeMillis()
        GateController.clock = { base + (SystemClock.uptimeMillis() - t0) }
    }

    fun now() = GateController.clock()
    fun pass(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    fun waitMinutes(m: Int) = pass(m * 60_000L)

    /** [pkg] really comes to the front: Android logs it, and the engine reports it. */
    fun open(pkg: String) {
        inFront?.let { log += ForegroundProbe.Event(false, it, now()) }
        log += ForegroundProbe.Event(true, pkg, now())
        inFront = pkg
        report(pkg)
    }

    /** The engine reports [pkg], whether or not it is really in front. */
    fun report(pkg: String) = GateController.onForegroundApp(app, pkg, now(), engine)

    fun screen(on: Boolean) = shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsInteractive(on)

    fun lock() {
        inFront?.let { log += ForegroundProbe.Event(false, it, now()) }
        screen(false)
        GateController.onScreenChanged(screenOn = false)
    }

    fun unlockInto(pkg: String) {
        screen(true)
        GateController.onScreenChanged(screenOn = true)
        inFront = null
        open(pkg)
    }

    /** The pauses shown since the last call: "OPEN", "TIME_CHECK", "BREAK_END"... */
    fun shown(): List<String> = shownIntents().map { it.getStringExtra("reason") ?: "OPEN" }

    fun shownIntents(): List<Intent> {
        val out = ArrayList<Intent>()
        while (true) {
            val i = shadowOf(app).nextStartedActivity ?: break
            if (i.component?.className == PauseActivity::class.java.name) out += i
        }
        return out
    }

    /** Opens [pkg], sees the pause and gives it [minutes]. */
    fun openFor(pkg: String, minutes: Int, goal: Long? = null) {
        open(pkg)
        pass(500)
        open(own)
        pass(8_000)
        GateController.openFor(pkg, minutes, goal)
        open(pkg)
        pass(500)
    }

    val notifications: NotificationManager get() = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
}
