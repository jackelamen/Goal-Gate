package com.goalgate.app.detection

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * A second opinion on "is this app really in front right now?", asked just
 * before a delayed pause is shown (a possible flicker, the time check, the end
 * of a downtime).
 *
 * The engines only say "X came to the front". When Android sends one stray
 * report of an app while it is closing, that stray report is the last word,
 * and GoalGate would believe the app is still open. Android's activity log
 * (usage access, which Engine A needs anyway) says what really happened:
 * the app was paused and something else was resumed.
 *
 * Without usage access the answer is "can't tell" and GoalGate falls back to
 * the engines' last report, as before.
 */
object ForegroundProbe {

    /** How far back to read Android's activity log. */
    private const val LOOK_BACK_MS = 30 * 60_000L

    /**
     * An app paused this recently, with nothing resumed since, may just be
     * moving between two of its own screens: too early to say it left.
     */
    const val SETTLE_MS = 1_000L

    /** One line of Android's activity log: what happened, to which app, when. */
    data class Event(val resumed: Boolean, val packageName: String, val time: Long)

    /**
     * Reads [events] (oldest first) and answers "is [packageName] in front at [now]?".
     * True or false when the log says so; null when it cannot tell.
     * Plain Kotlin, so the rule can be unit-tested.
     */
    fun isInFront(events: List<Event>, packageName: String, now: Long): Boolean? {
        var inFront: Boolean? = null
        var pausedAt = 0L
        for (event in events) {
            if (event.resumed) {
                inFront = event.packageName == packageName
            } else if (event.packageName == packageName) {
                inFront = false
                pausedAt = event.time
            }
        }
        // Paused a moment ago and nothing else resumed yet: still settling.
        if (inFront == false && pausedAt > 0 && events.lastOrNull()?.resumed == false &&
            now - pausedAt < SETTLE_MS
        ) return null
        return inFront
    }

    /**
     * The app in front according to [events] (oldest first): the last one
     * resumed, unless it was paused after. Null when the log cannot tell.
     */
    fun frontApp(events: List<Event>): String? {
        var front: String? = null
        for (event in events) {
            if (event.resumed) front = event.packageName
            else if (event.packageName == front) front = null
        }
        return front
    }

    /**
     * Android's activity log for the last half hour, oldest first.
     * Null without usage access (or if Android refuses).
     */
    fun readLog(context: Context, now: Long): List<Event>? {
        if (!Permissions.hasUsageAccess(context)) return null
        return try {
            val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val found = usage.queryEvents(now - LOOK_BACK_MS, now)
            val event = UsageEvents.Event()
            val events = ArrayList<Event>()
            while (found.hasNextEvent()) {
                found.getNextEvent(event)
                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> events += Event(true, event.packageName, event.timeStamp)
                    UsageEvents.Event.ACTIVITY_PAUSED -> events += Event(false, event.packageName, event.timeStamp)
                }
            }
            events
        } catch (e: Exception) {
            Log.w("GoalGate", "Could not read the activity log", e)
            null
        }
    }

    private var homePackages: Set<String>? = null

    /** True for home screens (launchers). Leaving to one means the user really left. */
    fun isHomeScreen(context: Context, packageName: String): Boolean {
        val homes = homePackages ?: context.packageManager
            .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }
            .toSet()
            .also { homePackages = it }
        return packageName in homes
    }
}
