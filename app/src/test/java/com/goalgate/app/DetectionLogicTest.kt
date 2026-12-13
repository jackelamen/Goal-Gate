package com.goalgate.app

import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.goalgate.app.data.AppDatabase
import com.goalgate.app.data.Engine
import com.goalgate.app.data.TriggerLog
import com.goalgate.app.detection.ForegroundProbe
import com.goalgate.app.detection.ForegroundProbe.Event
import com.goalgate.app.detection.GateController
import com.goalgate.app.ui.PauseActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * "GoalGate doesn't always have a logical reason why it pops up": each test
 * replays what a phone reports in one of those moments, through the real
 * GateController, and counts the pauses that open.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DetectionLogicTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val insta = "com.instagram.android"
    private val home = "com.sec.android.app.launcher"
    private val shareSheet = "com.android.intentresolver"
    private val photos = "com.google.android.apps.photos"
    private val settings get() = (app as GoalGateApp).settings

    /** What Android's activity log says, as the test sets it. Null: no usage access. */
    private var log: List<Event>? = null

    @Before
    fun setUp() {
        GateController.resetForTest(app, setOf(insta))
        val base = 1_800_000_000_000L
        GateController.clock = { base + android.os.SystemClock.uptimeMillis() }
        GateController.readLog = { _, _ -> log }
        GateController.isHome = { _, pkg -> pkg == home }
        shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsInteractive(true)
        settings.sessionLimitMinutes = 0
        drainPauses()
    }

    @After
    fun tearDown() {
        settings.sessionLimitMinutes = 0
    }

    private fun now() = GateController.clock()
    private fun report(pkg: String) = GateController.onForegroundApp(app, pkg, now(), Engine.ACCESSIBILITY)
    private fun advance(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)

    private fun drainPauses(): List<String> {
        val reasons = mutableListOf<String>()
        while (true) {
            val intent = shadowOf(app).nextStartedActivity ?: break
            if (intent.component?.className == PauseActivity::class.java.name) {
                reasons += intent.getStringExtra("reason") ?: TriggerLog.REASON_OPEN
            }
        }
        return reasons
    }

    /** Opens Instagram from home, answers its pause and taps Continue (cooldown [minutes]). */
    private fun openAndContinue(minutes: Int = 1) {
        report(home); advance(5_000)
        report(insta)
        assertEquals(listOf("OPEN"), drainPauses())
        report(app.packageName); advance(4_000)
        GateController.startCooldown(insta, minutes)
        report(insta)
    }

    // --- Android's activity log, on its own ---

    @Test
    fun probe_readsTheLog() {
        val t = 100_000L
        assertNull(ForegroundProbe.isInFront(emptyList(), insta, t))
        assertEquals(true, ForegroundProbe.isInFront(listOf(Event(true, insta, t - 60_000)), insta, t))
        // Left for the home screen.
        val left = listOf(Event(true, insta, t - 60_000), Event(false, insta, t - 900), Event(true, home, t - 850))
        assertEquals(false, ForegroundProbe.isInFront(left, insta, t))
        // Moving between two of its own screens.
        val inside = listOf(Event(true, insta, t - 60_000), Event(false, insta, t - 400), Event(true, insta, t - 300))
        assertEquals(true, ForegroundProbe.isInFront(inside, insta, t))
        // Paused a moment ago, nothing resumed yet: too early to tell.
        val settling = listOf(Event(true, insta, t - 60_000), Event(false, insta, t - 300))
        assertNull(ForegroundProbe.isInFront(settling, insta, t))
        assertEquals(false, ForegroundProbe.isInFront(settling, insta, t + 2_000))

        assertEquals(home, ForegroundProbe.frontApp(left))
        assertEquals(insta, ForegroundProbe.frontApp(inside))
        assertNull(ForegroundProbe.frontApp(settling))
    }

    // --- Detours: share sheet, photo picker, a link, a call ---

    @Test
    fun detourThroughAnotherApp_andBack_noNewPause() {
        openAndContinue(minutes = 1)
        advance(3 * 60_000L)                     // the cooldown is over; still scrolling
        report(shareSheet); advance(4_000)        // shares a post...
        report(insta)                            // ...and is back
        advance(3_000)
        assertEquals(emptyList<String>(), drainPauses())

        report(photos); advance(20_000)           // picks a photo to post
        report(insta)
        advance(3_000)
        assertEquals(emptyList<String>(), drainPauses())
    }

    @Test
    fun detourThatPassesTheHomeScreen_isARealOpen() {
        openAndContinue(minutes = 1)
        advance(3 * 60_000L)
        report(photos); advance(5_000)
        report(home); advance(5_000)              // went home in between: really left
        report(insta)
        advance(1_000)
        assertEquals(listOf("OPEN"), drainPauses())
    }

    @Test
    fun longDetour_isARealOpen() {
        openAndContinue(minutes = 1)
        advance(3 * 60_000L)
        report(photos); advance(GateController.DETOUR_MS + 1_000)
        report(insta)
        advance(1_000)
        assertEquals(listOf("OPEN"), drainPauses())
    }

    @Test
    fun pauseNeverAnswered_thenBackThroughAnotherApp_stillPauses() {
        report(home); advance(5_000)
        report(insta)
        assertEquals(listOf("OPEN"), drainPauses())
        report(app.packageName); advance(3_000)    // the pause is on screen...
        report(photos); advance(5_000)              // ...the user leaves it through recents...
        report(insta)                              // ...and comes back to Instagram
        advance(1_000)
        assertEquals(listOf("OPEN"), drainPauses())
    }

    // --- A stray report from a closing app ---

    @Test
    fun strayReportAsTheLastWord_noPause_andTheNextRealOpenIsNotMissed() {
        openAndContinue(minutes = 1)
        advance(3 * 60_000L)
        val t = now()
        report(home); advance(120)                  // Home...
        report(insta)                              // ...and a stray report, with nothing after it
        log = listOf(Event(true, insta, t - 200_000), Event(false, insta, t), Event(true, home, t + 40))
        advance(3_000)
        assertEquals(emptyList<String>(), drainPauses())

        // Later the user really opens Instagram: it pauses (it used to be missed).
        advance(20_000)
        log = log!! + Event(false, home, now()) + Event(true, insta, now())
        report(insta)
        advance(1_000)
        assertEquals(listOf("OPEN"), drainPauses())
    }

    @Test
    fun strayReportDuringCooldown_noTimeCheckOverTheHomeScreen() {
        settings.sessionLimitMinutes = 5
        openAndContinue(minutes = 10)
        advance(2 * 60_000L)
        val t = now()
        report(home); advance(120)
        report(insta)                              // stray, during the cooldown
        log = listOf(Event(true, insta, t - 200_000), Event(false, insta, t), Event(true, home, t + 40))
        advance(10 * 60_000L)                      // sitting on the home screen
        assertEquals(emptyList<String>(), drainPauses())
    }

    @Test
    fun timeCheck_whenTheLogSaysTheUserLeft_noPause() {
        settings.sessionLimitMinutes = 5
        openAndContinue(minutes = 1)
        advance(5 * 60_000L - 500)
        // The time check is due as the user leaves; the engine has not reported it yet.
        log = listOf(Event(true, insta, now() - 300_000), Event(false, insta, now()), Event(true, home, now() + 30))
        advance(4_000)
        assertEquals(emptyList<String>(), drainPauses())
    }

    @Test
    fun timeCheck_whenLeavingIsReportedLate_noPause() {
        settings.sessionLimitMinutes = 5
        openAndContinue(minutes = 1)
        advance(5 * 60_000L + 1_500)             // due, and the user pressed Home just before...
        report(home)                             // ...but the phone only says so now
        advance(3_000)
        assertEquals(emptyList<String>(), drainPauses())
    }

    @Test
    fun timeCheck_whenTheUserStays_stillShows() {
        settings.sessionLimitMinutes = 5
        openAndContinue(minutes = 1)
        log = listOf(Event(true, insta, now()))
        advance(5 * 60_000L + 3_000)
        assertEquals(listOf("TIME_CHECK"), drainPauses())
    }

    // --- GoalGate restarted (an update, or Android stopped it) ---

    @Test
    fun afterARestart_aMenuInsideTheAppIsNotAnOpen() {
        openAndContinue(minutes = 1)
        advance(3 * 60_000L)
        log = listOf(Event(true, insta, now() - 200_000))
        GateController.restartForTest(app)
        report(insta)                              // a dialog opens inside Instagram
        advance(2_000)
        assertEquals(emptyList<String>(), drainPauses())
    }

    // --- The longer wait before Continue ---

    /** Room refuses the main thread; run [block] on another one and pass its failures on. */
    private fun offMainThread(block: () -> Unit) {
        java.util.concurrent.Executors.newSingleThreadExecutor().submit(block).get()
    }

    @Test
    fun escalation_countsOnlyTimesTheUserWentIn() = offMainThread {
        val database: AppDatabase = (app as GoalGateApp).database
        val dao = database.triggerLogDao()
        val t = 2_000_000_000_000L
        fun row(at: Long, action: String, reason: String = TriggerLog.REASON_OPEN) =
            TriggerLog(packageName = insta, openedAt = at, delayMs = 100, engine = "USAGE", questionId = "", action = action, reason = reason)
        dao.insert(row(t + 1, TriggerLog.ACTION_CONTINUE))
        dao.insert(row(t + 2, TriggerLog.ACTION_CLOSE))           // stopped: not counted
        dao.insert(row(t + 3, TriggerLog.ACTION_NONE))            // a pause left unanswered
        dao.insert(row(t + 4, TriggerLog.ACTION_CONTINUE, TriggerLog.REASON_TIME_CHECK))
        assertEquals(listOf(t + 1), dao.openTimesSince(insta, t))
        assertTrue(dao.openTimesSince(insta, t + 2).isEmpty())
        assertFalse(dao.openTimesSince(insta, 0).contains(t + 2))
    }
}
