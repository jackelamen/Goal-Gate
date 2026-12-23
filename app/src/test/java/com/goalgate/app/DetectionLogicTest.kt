package com.goalgate.app

import com.goalgate.app.data.Engine
import com.goalgate.app.detection.GateController
import com.goalgate.app.detection.PassKind
import com.goalgate.app.ui.PauseActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Random

/** THE RULE, played out as real days: a pause appears when a chosen app is opened and no time is running for it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DetectionLogicTest {

    private lateinit var g: GateHarness
    private val nothing = emptyList<String>()

    @Before
    fun setUp() {
        g = GateHarness()
        g.open(g.home)
        g.pass(5_000)
    }

    @Test
    fun openingAChosenApp_pausesAtOnce_otherAppsNever() {
        g.open(g.youtube)
        assertEquals(listOf("OPEN"), g.shown())
        g.open(g.home); g.pass(5_000)
        g.open(g.messages); g.pass(5_000)
        assertEquals(nothing, g.shown())
    }

    // --- While time is running, nothing interrupts ---

    @Test
    fun changingVideos_neverPauses_withEitherEngine() {
        for (engine in Engine.entries) for (log in listOf(true, false)) {
            g = GateHarness().also { it.engine = engine; it.hasLog = log }
            g.openFor(g.youtube, 30)
            g.shown()
            // 25 minutes of videos. Swiping up on Shorts touches the home gesture: the
            // launcher flashes up, then YouTube again. This used to pause after 5 minutes.
            repeat(100) {
                g.report(g.youtube)
                g.pass(14_000)
                g.report(g.home); g.pass(300); g.report(g.youtube)
                g.pass(700)
            }
            assertEquals("$engine, log $log", nothing, g.shown())
        }
    }

    @Test
    fun leavingAndComingBack_whileTimeIsRunning_neverPauses() {
        g.openFor(g.youtube, 15)
        g.shown()
        g.open(g.messages); g.waitMinutes(3)
        g.open(g.youtube); g.waitMinutes(1)
        g.open(g.home); g.waitMinutes(4)
        g.open(g.youtube); g.waitMinutes(1)
        g.lock(); g.waitMinutes(2)
        g.unlockInto(g.youtube); g.waitMinutes(1)
        assertEquals(nothing, g.shown())
    }

    @Test
    fun timeForOneApp_doesNotOpenAnother() {
        g.openFor(g.youtube, 30)
        g.shown()
        g.open(g.instagram)
        assertEquals(listOf("OPEN"), g.shown())
        // And back in YouTube, its own time is still running.
        g.open(g.home); g.pass(5_000)
        g.open(g.youtube); g.pass(5_000)
        assertEquals(nothing, g.shown())
    }

    // --- When the time is up ---

    @Test
    fun timeUp_stillInTheApp_showsOneScreen_withTheGoalAndTheMinutes() {
        g.openFor(g.youtube, 15, goal = 42)
        g.shown()
        g.waitMinutes(14)
        assertEquals(nothing, g.shown())
        g.waitMinutes(2)
        val intents = g.shownIntents()
        assertEquals(1, intents.size)
        assertEquals("TIME_CHECK", intents[0].getStringExtra("reason"))
        assertEquals(15, intents[0].getIntExtra("minutesUsed", 0))
        assertEquals(42L, intents[0].getLongExtra("goal", 0))
        // A little longer: quiet again, then one more screen.
        g.open(g.own); g.pass(3_000)
        GateController.openFor(g.youtube, 5, 42)
        g.open(g.youtube); g.waitMinutes(4)
        assertEquals(nothing, g.shown())
        g.waitMinutes(2)
        assertEquals(listOf("TIME_CHECK"), g.shown())
    }

    @Test
    fun timeUp_afterTheUserLeft_isSilent_andTheNextOpenPauses() {
        g.openFor(g.youtube, 5)
        g.shown()
        g.waitMinutes(3)
        g.open(g.home)
        g.waitMinutes(30)
        assertEquals(nothing, g.shown())
        g.open(g.youtube)
        assertEquals(listOf("OPEN"), g.shown())
    }

    @Test
    fun timeUp_whileClosingTheApp_isSilent() {
        g.openFor(g.youtube, 5)
        g.shown()
        g.pass(5 * 60_000L - 400) // the time runs out a moment later...
        g.pass(500)
        g.open(g.home)            // ...just as the user goes home
        g.waitMinutes(5)
        assertEquals(nothing, g.shown())
    }

    @Test
    fun backMomentsAfterTheTimeRanOut_showsTimeIsUp_notTheWholePause() {
        g.openFor(g.youtube, 5)
        g.shown()
        g.waitMinutes(4)
        g.open(g.messages); g.waitMinutes(2) // it ran out here
        g.open(g.youtube)
        assertEquals(listOf("TIME_CHECK"), g.shown())
    }

    @Test
    fun timeUp_withTheScreenOff_asksAfterUnlocking() {
        g.openFor(g.youtube, 5)
        g.shown()
        g.waitMinutes(4)
        g.lock(); g.waitMinutes(2)
        assertEquals(nothing, g.shown())
        g.unlockInto(g.youtube); g.pass(3_000)
        assertEquals(listOf("TIME_CHECK"), g.shown())
    }

    @Test
    fun unlocking_isNoticed_evenIfTheEngineReportsNothing() {
        g.openFor(g.youtube, 5)
        g.shown()
        g.hasLog = false
        g.lock(); g.waitMinutes(20)
        g.screen(true)
        GateController.onScreenChanged(screenOn = true)
        g.pass(3_000)
        assertEquals(listOf("OPEN"), g.shown())
    }

    // --- Leaving never pauses ---

    @Test
    fun closeOnThePause_flickerOnTheWayHome_doesNotBringItBack() {
        for (log in listOf(true, false)) {
            g = GateHarness().also { it.hasLog = log }
            g.open(g.home); g.pass(5_000)
            g.open(g.youtube)
            assertEquals(listOf("OPEN"), g.shown())
            g.open(g.own); g.pass(4_000)
            GateController.noteClosed(g.youtube)
            g.report(g.youtube); g.pass(200) // the app underneath shows for a moment
            g.open(g.home); g.pass(400)
            g.report(g.youtube)              // a late, stray report while it closes
            g.pass(30_000)
            assertEquals("log $log", nothing, g.shown())
        }
    }

    @Test
    fun reopeningAfterClose_pausesAgain() {
        g.open(g.youtube); g.shown()
        g.open(g.own); g.pass(3_000)
        GateController.noteClosed(g.youtube)
        g.open(g.home); g.pass(1_500)
        g.open(g.youtube); g.pass(1_000) // reopened at once: checked twice, then paused
        assertEquals(listOf("OPEN"), g.shown())
    }

    @Test
    fun ignoringThePause_andGoingBackIn_pausesAgain() {
        g.open(g.youtube); g.shown()
        g.open(g.own); g.pass(3_000)
        g.open(g.home); g.pass(4_000) // swiped away without choosing
        g.open(g.youtube)
        assertEquals(listOf("OPEN"), g.shown())
    }

    // --- Breaks and downtime ---

    @Test
    fun aBreak_coversEveryChosenApp_thenAsksOnce() {
        GateController.startRest(10, isBreak = true)
        g.open(g.instagram); g.waitMinutes(4)
        g.open(g.youtube); g.waitMinutes(5)
        assertEquals(nothing, g.shown())
        g.waitMinutes(2)
        assertEquals(listOf("BREAK_END"), g.shown())
    }

    @Test
    fun downtime_ends_withItsOwnMessage() {
        GateController.startRest(15, isBreak = false)
        g.open(g.instagram); g.waitMinutes(16)
        assertEquals(listOf("DOWNTIME_END"), g.shown())
    }

    // --- Nothing is forgotten ---

    @Test
    fun aRestart_keepsTheTime_andStillAsksWhenItIsUp() {
        g.openFor(g.youtube, 30)
        g.shown()
        g.waitMinutes(10)
        GateController.restartForTest(g.app)
        g.report(g.youtube); g.waitMinutes(5)
        g.open(g.home); g.waitMinutes(1)
        g.open(g.youtube)
        assertEquals(nothing, g.shown())
        assertEquals(1, GateController.running.value.size)
        g.waitMinutes(15)
        assertEquals(listOf("TIME_CHECK"), g.shown())
    }

    // --- The countdown the user sees ---

    @Test
    fun theCountdown_isInTheNotifications_untilTheTimeIsUpOrEnded() {
        shadowOf(g.app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        g.openFor(g.youtube, 15)
        val shade = shadowOf(g.notifications)
        assertEquals(1, shade.allNotifications.size)
        val extras = shade.allNotifications[0].extras
        assertTrue(extras.getBoolean("android.showChronometer"))
        assertTrue(extras.getBoolean("android.chronometerCountDown"))
        assertEquals(GateController.running.value[0].until, shade.allNotifications[0].`when`)

        assertTrue("the user is in YouTube, so End now takes them home", GateController.endNow(g.youtube))
        assertEquals(0, shade.allNotifications.size)
        assertEquals(0, GateController.running.value.size)

        g.open(g.home); g.pass(5_000)
        g.openFor(g.instagram, 5)
        g.open(g.home); g.waitMinutes(6)
        assertEquals(0, shade.allNotifications.size)
        assertFalse(GateController.endNow(g.instagram))
    }

    @Test
    fun afterEndNow_theNextOpen_isTheFullPause() {
        g.openFor(g.youtube, 15)
        g.shown()
        GateController.endNow(g.youtube)
        g.open(g.home); g.pass(5_000)
        g.open(g.youtube)
        assertEquals(listOf("OPEN"), g.shown())
    }

    // --- The rule itself, against thousands of random moves ---

    @Test
    fun randomDays_aPauseOnlyEverAppears_inFrontOfAChosenApp_withNoTimeRunning() {
        for (seed in 1L..60L) {
            val random = Random(seed)
            g = GateHarness().also { it.engine = Engine.entries[random.nextInt(2)]; it.hasLog = random.nextInt(3) > 0 }
            val apps = listOf(g.youtube, g.instagram, g.home, g.messages)
            var current = g.home
            val runs = HashMap<String, Long>() // until when each app has time, by our own count
            repeat(150) { step ->
                when (random.nextInt(10)) {
                    0, 1, 2, 3 -> { current = apps[random.nextInt(4)]; g.open(current) }
                    4, 5 -> g.report(current) // a new screen inside the same app
                    6 -> { // a flash of the home screen
                        g.report(g.home); g.pass(random.nextInt(600).toLong()); g.report(current)
                    }
                    7 -> { g.lock(); g.pass(random.nextInt(300_000).toLong()); g.unlockInto(current) }
                    else -> g.pass(random.nextInt(240_000).toLong())
                }
                g.pass(random.nextInt(4_000).toLong())
                for (intent in g.shownIntents()) {
                    val target = intent.getStringExtra("package")!!
                    val about = "seed $seed, step $step, $target"
                    assertTrue(about, target == g.youtube || target == g.instagram)
                    assertEquals("$about: the app is not in front", current, target)
                    assertTrue("$about: time was still running", g.now() >= (runs[target] ?: 0L))
                    // The user decides: open for a while, or close.
                    g.open(g.own); g.pass(random.nextInt(9_000).toLong())
                    if (random.nextBoolean()) {
                        val minutes = listOf(5, 15, 30)[random.nextInt(3)]
                        GateController.openFor(target, minutes)
                        runs[target] = g.now() + minutes * 60_000L
                        g.open(target)
                    } else {
                        GateController.noteClosed(target)
                        current = g.home
                        g.open(g.home)
                    }
                    g.pass(500)
                }
            }
        }
    }

    @Test
    fun passes_areOnlyKeptWhileTheyMatter() {
        g.openFor(g.youtube, 5)
        assertEquals(PassKind.APP, GateController.running.value.single().kind)
        g.waitMinutes(6)
        assertEquals(0, GateController.running.value.size)
        assertTrue(PauseActivity::class.java.name.isNotEmpty())
    }
}
