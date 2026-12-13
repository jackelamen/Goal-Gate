package com.goalgate.app

import android.app.Application
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.goalgate.app.data.DayOffReason
import com.goalgate.app.data.Engine
import com.goalgate.app.data.dayOffReason
import com.goalgate.app.detection.GateController
import com.goalgate.app.ui.PauseActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** "Days off": GoalGate does nothing at all on weekends and public holidays. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DaysOffTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val settings get() = (app as GoalGateApp).settings
    private val insta = "com.instagram.android"
    private val home = "com.sec.android.app.launcher"
    private val own = app.packageName

    /** The simulated clock starts at this moment and moves with the simulated time. */
    private fun startAt(at: LocalDateTime) {
        val base = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val t0 = SystemClock.uptimeMillis()
        GateController.clock = { base + (SystemClock.uptimeMillis() - t0) }
    }

    @Before
    fun setUp() {
        GateController.resetForTest(app, setOf(insta))
        GateController.isHome = { _, pkg -> pkg == home }
        shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsInteractive(true)
        drain()
    }

    @After
    fun tearDown() {
        settings.daysOffWeekends = false
        settings.daysOffHolidays = false
        settings.holidayCountry = ""
        settings.sessionLimitMinutes = 0
    }

    private fun report(pkg: String) = GateController.onForegroundApp(app, pkg, GateController.clock(), Engine.USAGE)
    private fun advance(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private fun drain(): List<String> {
        val out = mutableListOf<String>()
        while (true) {
            val i = shadowOf(app).nextStartedActivity ?: break
            if (i.component?.className == PauseActivity::class.java.name) out += i.getStringExtra("reason") ?: "OPEN"
        }
        return out
    }

    // --- The rule ---

    @Test
    fun rule_weekendsAndHolidays_andWhy() {
        val holidays = setOf(LocalDate.of(2026, 12, 25)) // a Friday
        val monday = LocalDate.of(2026, 11, 23)
        assertNull(dayOffReason(monday, weekendsOff = true, holidaysOff = true, holidays = holidays))
        assertEquals(DayOffReason.WEEKEND, dayOffReason(LocalDate.of(2026, 11, 28), true, false, holidays))
        assertEquals(DayOffReason.WEEKEND, dayOffReason(LocalDate.of(2026, 11, 29), true, false, holidays))
        assertNull(dayOffReason(LocalDate.of(2026, 11, 28), false, true, holidays)) // weekends switch is off
        assertEquals(DayOffReason.HOLIDAY, dayOffReason(LocalDate.of(2026, 12, 25), false, true, holidays))
        assertNull(dayOffReason(LocalDate.of(2026, 12, 25), true, false, holidays)) // holidays switch is off
        // A holiday on a weekend counts as a weekend.
        assertEquals(DayOffReason.WEEKEND, dayOffReason(LocalDate.of(2026, 11, 28), true, true, setOf(LocalDate.of(2026, 11, 28))))
    }

    // --- Through the real controller ---

    @Test
    fun saturday_off_noPauseAtAll_butMondayPauses() {
        settings.daysOffWeekends = true
        startAt(LocalDateTime.of(2026, 11, 28, 10, 0)) // Saturday
        report(home); advance(5_000)
        report(insta)
        advance(2_000)
        assertEquals(emptyList<String>(), drain())

        // Next Monday it is back on.
        startAt(LocalDateTime.of(2026, 11, 30, 10, 0))
        report(home); advance(5_000)
        report(insta)
        assertEquals(listOf("OPEN"), drain())
    }

    @Test
    fun weekendSwitchOff_saturdayPausesAsUsual() {
        settings.daysOffWeekends = false
        startAt(LocalDateTime.of(2026, 11, 28, 10, 0))
        report(home); advance(5_000)
        report(insta)
        assertEquals(listOf("OPEN"), drain())
    }

    @Test
    fun publicHoliday_off_whenACountryIsSet() {
        settings.holidayCountry = "KR"
        settings.daysOffHolidays = true
        startAt(LocalDateTime.of(2026, 12, 25, 11, 0)) // Christmas, a Friday
        report(home); advance(5_000)
        report(insta); advance(2_000)
        assertEquals(emptyList<String>(), drain())

        startAt(LocalDateTime.of(2026, 12, 24, 11, 0)) // the day before: a normal Thursday
        report(home); advance(5_000)
        report(insta)
        assertEquals(listOf("OPEN"), drain())
    }

    @Test
    fun holidaysSwitchedOn_butNoCountry_changesNothing() {
        settings.holidayCountry = ""
        settings.daysOffHolidays = true
        startAt(LocalDateTime.of(2026, 12, 25, 11, 0))
        report(home); advance(5_000)
        report(insta)
        assertEquals(listOf("OPEN"), drain())
    }

    @Test
    fun timeCheck_dueOnADayOff_doesNotAppear() {
        settings.daysOffWeekends = true
        settings.sessionLimitMinutes = 5
        startAt(LocalDateTime.of(2026, 11, 27, 23, 57)) // Friday night: a normal day
        report(home); advance(5_000)
        report(insta); drain()
        report(own); advance(1_000)
        GateController.startCooldown(insta, 1)
        report(insta)
        advance(5 * 60_000L + 2_000) // the check is due at 00:02, already Saturday
        assertEquals(emptyList<String>(), drain())
    }

    @Test
    fun midnightFridayToSaturday_pausesStopWhenTheDayTurns() {
        settings.daysOffWeekends = true
        startAt(LocalDateTime.of(2026, 11, 27, 23, 59, 30))
        report(home); advance(1_000)
        report(insta)
        assertEquals(listOf("OPEN"), drain()) // still Friday
        report(own); advance(1_000)
        GateController.startCooldown(insta, 1)
        report(home); advance(120_000) // now Saturday 00:01:30
        report(insta); advance(2_000)
        assertEquals(emptyList<String>(), drain())
    }
}
