package com.goalgate.app.detection

import org.json.JSONArray
import org.json.JSONObject

/** What a [Pass] is for: one app, or a rest that covers every chosen app. */
enum class PassKind { APP, BREAK, DOWNTIME }

/**
 * Time the user gave themselves. While it runs, GoalGate stays out of the way.
 *
 * An APP pass covers one app ("YouTube for 15 minutes"). A BREAK or DOWNTIME
 * covers every chosen app, so its [packageName] is null.
 *
 * It runs on the clock on the wall: leaving the app, locking the phone or
 * restarting it does not pause or lose it.
 */
data class Pass(
    val kind: PassKind,
    val packageName: String?,
    val minutes: Int,
    val until: Long,
    /** The goal picked on the pause, so the end screen can show it again. */
    val goalId: Long? = null,
) {
    /**
     * Running at [now]. The second half catches a phone clock that was moved
     * back: a pass can never have more time left than it was given.
     */
    fun isRunning(now: Long): Boolean = now < until && until - now <= minutes * 60_000L

    /** Two passes with the same id replace each other. */
    val id: String get() = packageName ?: REST_ID

    companion object {
        const val REST_ID = "rest"
    }
}

/**
 * Every pass, and the one question GateController asks: "is time running for
 * this app?" This is the only timing rule in GoalGate. There is no cooldown,
 * no separate time check and no special case for short trips to other apps.
 *
 * Plain Kotlin (no Android code), so the rules can be unit-tested.
 */
class PassBook {

    private val passes = LinkedHashMap<String, Pass>()

    /** Starts a pass. It replaces an earlier one for the same app (or an earlier rest). */
    fun start(pass: Pass) {
        passes[pass.id] = pass
    }

    /** The pass that covers [packageName] at [now], or null. If two do, the one that ends last. */
    fun covering(packageName: String, now: Long): Pass? =
        listOfNotNull(passes[packageName], passes[Pass.REST_ID]).filter { it.isRunning(now) }.maxByOrNull { it.until }

    /**
     * A pass for [packageName] that ran out moments ago and was not answered
     * yet. Then the "time is up" screen fits better than starting over with
     * the full pause.
     */
    fun justEnded(packageName: String, now: Long): Pass? =
        listOfNotNull(passes[packageName], passes[Pass.REST_ID])
            .filter { now - it.until in 0 until JUST_ENDED_MS }
            .maxByOrNull { it.until }

    fun running(now: Long): List<Pass> = passes.values.filter { it.isRunning(now) }

    /** When the next running pass ends, or null if none is running. */
    fun nextEnd(now: Long): Long? = running(now).minOfOrNull { it.until }

    /** Forgets the passes covering [packageName] that have already run out (the end screen was answered). */
    fun settle(packageName: String, now: Long) {
        for (id in listOf(packageName, Pass.REST_ID)) if (passes[id]?.isRunning(now) == false) passes.remove(id)
    }

    /** "End now". */
    fun remove(id: String): Pass? = passes.remove(id)

    fun clear() = passes.clear()

    /** For saving on the phone. Passes that ended long ago are left out. */
    fun toJson(now: Long): String {
        val array = JSONArray()
        for (pass in passes.values) {
            if (now - pass.until >= JUST_ENDED_MS) continue
            array.put(
                JSONObject()
                    .put("kind", pass.kind.name)
                    .put("package", pass.packageName ?: JSONObject.NULL)
                    .put("minutes", pass.minutes)
                    .put("until", pass.until)
                    .put("goal", pass.goalId ?: JSONObject.NULL)
            )
        }
        return array.toString()
    }

    /** Reads what [toJson] saved. Anything unreadable is skipped: at worst, GoalGate asks again. */
    fun restore(json: String?) {
        passes.clear()
        val array = try { JSONArray(json ?: "[]") } catch (e: Exception) { return }
        for (i in 0 until array.length()) {
            try {
                val o = array.getJSONObject(i)
                start(
                    Pass(
                        kind = PassKind.valueOf(o.getString("kind")),
                        packageName = if (o.isNull("package")) null else o.getString("package"),
                        minutes = o.getInt("minutes"),
                        until = o.getLong("until"),
                        goalId = if (o.isNull("goal")) null else o.getLong("goal"),
                    )
                )
            } catch (e: Exception) {
                continue
            }
        }
    }

    companion object {
        /** Coming back to an app this soon after its time ran out shows "time is up", not the full pause. */
        const val JUST_ENDED_MS = 2 * 60_000L
    }
}
