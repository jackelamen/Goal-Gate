package com.goalgate.app.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.goalgate.app.GoalGateApp
import com.goalgate.app.data.Answer
import com.goalgate.app.data.Engine
import com.goalgate.app.data.Goal
import com.goalgate.app.data.ReflectionBank
import com.goalgate.app.data.RestKind
import com.goalgate.app.data.ScheduleNow
import com.goalgate.app.data.TriggerLog
import com.goalgate.app.data.breaksLeft
import com.goalgate.app.data.continueDelaySeconds
import com.goalgate.app.data.goalsForNow
import com.goalgate.app.data.nextSteps
import com.goalgate.app.data.opensThisHour
import com.goalgate.app.data.pickLine
import com.goalgate.app.data.startOfDayMillis
import com.goalgate.app.data.wrapWithLanguage
import com.goalgate.app.detection.GateController
import com.goalgate.app.detection.PassKind
import com.goalgate.app.ui.theme.GoalGateTheme

/**
 * THE PAUSE: the full-screen check-in shown before a chosen app.
 *
 *   1. GOALS     the user's goals; they tap the one they are working on, or "None right now".
 *   2. QUESTION  that goal, and one fixed question: "Does opening [app] help this goal?"
 *   3. CHOICE    a short line that fits the answer. Then Close, or "open it for" 5, 15, 30
 *                or 60 minutes. Tapping a length opens the app; nothing interrupts until
 *                that time is up (see GateController).
 *
 * Close is there from the first moment, on every step. Back goes one step back.
 *
 * Or, on step 1, a REST that covers every chosen app:
 *   "It's my downtime"  only inside the user's scheduled downtime, 15, 30 or 60 min.
 *   "Take a break"      at any other time, 10, 20 or 30 min, at most 3 a day.
 *
 * TIME_UP  the same screen when the time the user chose runs out while they
 *          are still in the app: Close, or a little longer.
 *
 * Goals marked "Workday" only appear during the workday. A goal's next step
 * is shown read-only: steps are checked off in the Goals tab, never here.
 *
 * Nothing is ever blocked. This file loads and saves; PauseScreen.kt draws.
 */
class PauseActivity : ComponentActivity() {

    private val app get() = application as GoalGateApp

    // What triggered this screen (read from the Intent).
    private var targetPackage = ""
    private var openedAt = 0L
    private var engine = Engine.USAGE
    private var reason = TriggerLog.REASON_OPEN

    /** What the screen is showing. Compose redraws when it changes. */
    private var ui by mutableStateOf(PauseUi())

    /** The database row for this pause. Only touched on app.dbThread. */
    private var log: TriggerLog? = null
    private var shownLogged = false

    /** The goal to show again once the goals have loaded (after a rotation, or on "time is up"). */
    private var goalIdToShow: Long? = null
    private var lineIdToShow: String? = null

    /** The language chosen in Settings applies to this screen (see wrapWithLanguage). */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(wrapWithLanguage(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The pause is always dark, in light mode too.
        val dark = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        readIntent(intent)
        savedInstanceState?.let { restore(it) }
        load()
        setContent {
            GoalGateTheme {
                PauseScreen(
                    ui = ui,
                    appIcon = rememberAppIcon(targetPackage),
                    onShown = ::onPauseShown,
                    onGoal = ::onGoalPicked,
                    onRest = ::onRestChosen,
                    onAnswer = ::onAnswer,
                    onBack = ::onBack,
                    onClose = ::onClose,
                    onOpenFor = ::onOpenFor,
                    onRestLength = ::onRestLength,
                )
            }
        }
    }

    /** Called if a new trigger arrives while this screen already exists: start over. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
        shownLogged = false
        app.dbThread.execute { log = null }
        load()
    }

    private fun readIntent(intent: Intent) {
        targetPackage = intent.getStringExtra(EXTRA_PACKAGE) ?: ""
        openedAt = intent.getLongExtra(EXTRA_OPENED_AT, System.currentTimeMillis())
        engine = Engine.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_ENGINE) } ?: Engine.USAGE
        reason = intent.getStringExtra(EXTRA_REASON) ?: TriggerLog.REASON_OPEN
        goalIdToShow = if (intent.hasExtra(EXTRA_GOAL)) intent.getLongExtra(EXTRA_GOAL, 0) else null
        lineIdToShow = null
        val ended = when (reason) {
            TriggerLog.REASON_TIME_CHECK -> PassKind.APP
            TriggerLog.REASON_BREAK_END -> PassKind.BREAK
            TriggerLog.REASON_DOWNTIME_END -> PassKind.DOWNTIME
            else -> null
        }
        ui = PauseUi(
            appLabel = appLabel(this, targetPackage),
            step = if (ended != null) PauseStep.TIME_UP else PauseStep.GOALS,
            tone = app.settings.tone,
            koreanToo = app.settings.koreanExplanations,
            ended = ended,
            endedMinutes = intent.getIntExtra(EXTRA_MINUTES, 0),
        )
    }

    /** Keeps the user's place if the phone is rotated. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_STEP, ui.step.name)
        ui.goal?.let { outState.putLong(STATE_GOAL, it.id) }
        ui.answer?.let { outState.putString(STATE_ANSWER, it.name) }
        ui.line?.let { outState.putString(STATE_LINE, it.id) }
        outState.putString(STATE_REST, ui.restKind.name)
    }

    private fun restore(state: Bundle) {
        ui = ui.copy(
            step = PauseStep.entries.firstOrNull { it.name == state.getString(STATE_STEP) } ?: ui.step,
            answer = Answer.entries.firstOrNull { it.name == state.getString(STATE_ANSWER) },
            restKind = RestKind.entries.firstOrNull { it.name == state.getString(STATE_REST) } ?: RestKind.DOWNTIME,
        )
        if (state.containsKey(STATE_GOAL)) goalIdToShow = state.getLong(STATE_GOAL)
        lineIdToShow = state.getString(STATE_LINE)
    }

    /** Reads the goals, their next steps, today's schedule and how often this app was opened, on the background thread. */
    private fun load() {
        val openedAt = openedAt
        app.dbThread.execute {
            val schedule = ScheduleNow.of(this, app.settings)
            val logDao = app.database.triggerLogDao()
            // Only the goals that apply now: "Workday" goals stay out of the evening.
            val active = goalsForNow(app.database.goalDao().getAll(), schedule.workTime)
            val steps = nextSteps(app.database.goalStepDao().getAll()).mapValues { it.value.text }
            // Breaks started since midnight; when all are used, none until tomorrow.
            val breaksUsed = logDao.breakTimesSince(startOfDayMillis(System.currentTimeMillis())).size
            val lines = ReflectionBank.load(this) // also warms the cache, so answering is instant
            val opens = if (reason == TriggerLog.REASON_OPEN) {
                opensThisHour(logDao.openTimesSince(targetPackage, openedAt - 60 * 60_000L), openedAt)
            } else {
                0
            }
            runOnUiThread {
                ui = ui.copy(
                    goals = active,
                    nextSteps = steps,
                    goal = goalIdToShow?.let { id -> active.firstOrNull { it.id == id } } ?: ui.goal,
                    line = lineIdToShow?.let { id -> lines.firstOrNull { it.id == id } } ?: ui.line,
                    scheduledDowntime = schedule.downtime,
                    breaksLeft = breaksLeft(breaksUsed),
                    opensThisHour = opens,
                    waitSeconds = if (app.settings.slowRepeatOpens) continueDelaySeconds(opens) else 0,
                )
            }
        }
    }

    /**
     * Called once, right after the pause's first frame is drawn.
     * This is the moment we measure the delay and create the log row.
     */
    private fun onPauseShown() {
        if (shownLogged) return
        shownLogged = true
        val delayMs = (System.currentTimeMillis() - openedAt).coerceAtLeast(0)
        val row = TriggerLog(
            packageName = targetPackage, openedAt = openedAt, delayMs = delayMs,
            engine = engine.name, questionId = "", reason = reason,
        )
        app.dbThread.execute {
            val dao = app.database.triggerLogDao()
            // Rotated or rebuilt screen: keep using the row already written for this open.
            log = dao.findTrigger(row.packageName, row.openedAt, row.reason) ?: row.copy(id = dao.insert(row))
        }
    }

    /** Changes the log row of this pause, on the background thread. */
    private fun updateLog(change: (TriggerLog) -> TriggerLog) {
        app.dbThread.execute {
            log?.let {
                log = change(it)
                app.database.triggerLogDao().update(log!!)
            }
        }
    }

    /** Step 1: a goal was tapped, or "None right now" (null). */
    private fun onGoalPicked(goal: Goal?) {
        if (ui.step == PauseStep.GOALS) ui = ui.copy(goal = goal, step = PauseStep.QUESTION)
    }

    /** Step 1: "It's my downtime" or "Take a break". Next, the user chooses how long. */
    private fun onRestChosen(kind: RestKind) {
        if (ui.step != PauseStep.GOALS) return
        // Downtime only inside the scheduled hours; a break only while one is left today.
        if (kind == RestKind.BREAK && ui.breaksLeft <= 0) return
        if (kind == RestKind.DOWNTIME && !ui.scheduledDowntime) return
        ui = ui.copy(goal = null, restKind = kind, step = PauseStep.REST)
    }

    /** Step 2: the question was answered. Pick a line for that answer and save it all. */
    private fun onAnswer(choice: Answer) {
        if (ui.step != PauseStep.QUESTION) return
        ui = ui.copy(answer = choice, line = null, step = PauseStep.CHOICE)
        val goalId = ui.goal?.id
        app.dbThread.execute {
            val picked = pickLine(ReflectionBank.load(this), choice, app.database.triggerLogDao().recentLineIds(8))
            runOnUiThread { if (ui.answer == choice) ui = ui.copy(line = picked) }
            updateLog { it.copy(correct = true, answer = choice.name, goalId = goalId, questionId = picked?.id ?: "") }
            app.dbThread.execute { GoalGateWidget.refresh(this) } // "today's goal" may have changed
        }
    }

    /** One step back; on the first step, Back means Close. */
    private fun onBack() {
        ui = when (ui.step) {
            PauseStep.QUESTION, PauseStep.REST -> ui.copy(step = PauseStep.GOALS)
            PauseStep.CHOICE -> ui.copy(step = PauseStep.QUESTION)
            PauseStep.GOALS, PauseStep.TIME_UP -> return onClose()
        }
    }

    /** "Open it for [minutes]" (or a little longer): start the time and step out of the way. */
    private fun onOpenFor(minutes: Int) {
        if (isFinishing) return
        GateController.openFor(targetPackage, minutes, ui.goal?.id)
        updateLog { it.copy(action = TriggerLog.ACTION_CONTINUE, passMinutes = minutes) }
        finish() // the chosen app is right underneath this screen
    }

    /** How long the break or downtime is. It starts at once. */
    private fun onRestLength(minutes: Int) {
        if (isFinishing) return
        val isBreak = ui.restKind == RestKind.BREAK
        GateController.startRest(minutes, isBreak)
        updateLog {
            it.copy(
                correct = true, goalId = null, downtimeMinutes = minutes, action = TriggerLog.ACTION_CONTINUE,
                answer = if (isBreak) TriggerLog.ANSWER_BREAK else TriggerLog.ANSWER_DOWNTIME,
            )
        }
        finish()
    }

    /** "Close": send the user to the home screen instead of the app. */
    private fun onClose() {
        if (isFinishing) return
        // While the home screen appears, the app underneath can flicker into view for a
        // split second; tell the controller so that flicker does not bring this pause back.
        if (targetPackage.isNotEmpty()) GateController.noteClosed(targetPackage)
        updateLog { it.copy(action = TriggerLog.ACTION_CLOSE) }
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    /**
     * If the user leaves another way (Home button, recent apps), close this
     * screen so a stale pause is not waiting later. We keep it when the
     * screen simply turned off, so the pause is still there after unlocking.
     */
    override fun onStop() {
        super.onStop()
        val screenIsOn = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        if (!isFinishing && !isChangingConfigurations && screenIsOn) finish()
    }

    companion object {
        private const val EXTRA_PACKAGE = "package"
        private const val EXTRA_OPENED_AT = "openedAt"
        private const val EXTRA_ENGINE = "engine"
        private const val EXTRA_REASON = "reason"
        private const val EXTRA_MINUTES = "minutesUsed"
        private const val EXTRA_GOAL = "goal"

        private const val STATE_STEP = "step"
        private const val STATE_GOAL = "goal"
        private const val STATE_ANSWER = "answer"
        private const val STATE_LINE = "line"
        private const val STATE_REST = "rest"

        /** Builds the Intent the detection engines use to open this screen. */
        fun createIntent(
            context: Context,
            packageName: String,
            openedAt: Long,
            engine: Engine,
            reason: String = TriggerLog.REASON_OPEN,
            minutesUsed: Int = 0,
            goalId: Long? = null,
        ): Intent =
            Intent(context, PauseActivity::class.java)
                .putExtra(EXTRA_PACKAGE, packageName)
                .putExtra(EXTRA_OPENED_AT, openedAt)
                .putExtra(EXTRA_ENGINE, engine.name)
                .putExtra(EXTRA_REASON, reason)
                .putExtra(EXTRA_MINUTES, minutesUsed)
                .apply { if (goalId != null) putExtra(EXTRA_GOAL, goalId) }
                // NEW_TASK is required when starting a screen from a service.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
