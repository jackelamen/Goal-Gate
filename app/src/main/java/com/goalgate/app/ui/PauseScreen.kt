package com.goalgate.app.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.goalgate.app.R
import com.goalgate.app.data.Answer
import com.goalgate.app.data.BREAK_LENGTHS
import com.goalgate.app.data.DOWNTIME_LENGTHS
import com.goalgate.app.data.Goal
import com.goalgate.app.data.MORE_TIME_LENGTHS
import com.goalgate.app.data.OPEN_LENGTHS
import com.goalgate.app.data.ReflectionLine
import com.goalgate.app.data.RestKind
import com.goalgate.app.data.Tone
import com.goalgate.app.detection.PassKind
import com.goalgate.app.ui.theme.LocalAccent
import com.goalgate.app.ui.theme.goalColor
import kotlinx.coroutines.delay

/** The parts of the pause. See PauseActivity for how they follow each other. */
enum class PauseStep { GOALS, QUESTION, CHOICE, REST, TIME_UP }

/** Everything the pause shows. PauseActivity fills it in; PauseScreen draws it. */
data class PauseUi(
    val appLabel: String = "",
    val step: PauseStep = PauseStep.GOALS,
    /** Null while loading. */
    val goals: List<Goal>? = null,
    val nextSteps: Map<Long, String> = emptyMap(),
    val goal: Goal? = null,
    val answer: Answer? = null,
    val line: ReflectionLine? = null,
    val tone: Tone = Tone.GENTLE,
    val koreanToo: Boolean = false,
    val opensThisHour: Int = 0,
    /** Seconds before a length can be tapped ("Slow down repeat opens"). Usually 0. */
    val waitSeconds: Int = 0,
    val scheduledDowntime: Boolean = false,
    val breaksLeft: Int = 0,
    val restKind: RestKind = RestKind.DOWNTIME,
    /** On TIME_UP: what ran out, and how long it was. */
    val ended: PassKind? = null,
    val endedMinutes: Int = 0,
)

/** The whole pause. Internal (not private) so the screenshot tests can draw it. */
@Composable
internal fun PauseScreen(
    ui: PauseUi,
    appIcon: ImageBitmap?,
    onShown: () -> Unit = {},
    onGoal: (Goal?) -> Unit = {},
    onRest: (RestKind) -> Unit = {},
    onAnswer: (Answer) -> Unit = {},
    onBack: () -> Unit = {},
    onClose: () -> Unit = {},
    onOpenFor: (Int) -> Unit = {},
    onRestLength: (Int) -> Unit = {},
) {
    val view = LocalView.current
    val loaded = ui.goals != null
    val decided = ui.step == PauseStep.CHOICE || ui.step == PauseStep.TIME_UP
    BackHandler(onBack = onBack)

    // Tell the Activity once the pause has really been drawn (for the delay log).
    LaunchedEffect(loaded) {
        if (loaded) {
            withFrameNanos { }
            onShown()
        }
    }
    // One soft tick when the answer lands. The same for every answer: none of them is wrong.
    LaunchedEffect(ui.answer) {
        if (ui.answer != null) {
            view.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM
                else HapticFeedbackConstants.VIRTUAL_KEY
            )
        }
    }

    HeroGround(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .readableWidth(maxWidth = if (isLandscapeWide()) 960.dp else 560.dp)
                .padding(horizontal = 24.dp),
        ) {
            Header(ui, appIcon, celebrate = ui.step == PauseStep.CHOICE, onBack = onBack)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (loaded) {
                    AnimatedContent(
                        targetState = ui.step,
                        transitionSpec = {
                            val direction = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                            (fadeIn(tween(260, delayMillis = 60)) + slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { direction * it / 14 }) togetherWith
                                fadeOut(tween(110))
                        },
                        label = "pauseStep",
                    ) { step ->
                        // Each step scrolls by itself and starts at its top. Short steps sit in the middle.
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            when (step) {
                                PauseStep.GOALS -> GoalsPart(ui, onGoal, onRest)
                                PauseStep.QUESTION -> QuestionPart(ui, onAnswer)
                                PauseStep.CHOICE -> ChoicePart(ui)
                                PauseStep.REST -> RestPart(ui, onRestLength)
                                PauseStep.TIME_UP -> TimeUpPart(ui)
                            }
                        }
                    }
                }
            }
            Column(Modifier.padding(top = 12.dp, bottom = 16.dp)) {
                if (isLandscapeWide() && decided) {
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Bottom) {
                        CloseButton(ui.appLabel, solid = true, onClose, Modifier.weight(1f))
                        OpenFor(ui, onOpenFor, Modifier.weight(1f))
                    }
                } else {
                    // Close keeps its place on every step. It turns gold when it is time to choose:
                    // it is the choice GoalGate exists to encourage.
                    CloseButton(ui.appLabel, solid = decided, onClose)
                    if (decided) OpenFor(ui, onOpenFor, Modifier.padding(top = 18.dp))
                }
            }
        }
    }
}

/** Which app this pause is for, how often it was opened, and a way back. */
@Composable
private fun Header(ui: PauseUi, appIcon: ImageBitmap?, celebrate: Boolean, onBack: () -> Unit) {
    val white = MaterialTheme.colorScheme.onBackground
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = if (isLandscapeWide()) 48.dp else 68.dp),
    ) {
        if (appIcon != null) {
            AppIcon(appIcon, size = 34.dp)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(ui.appLabel, style = MaterialTheme.typography.titleMedium, color = white, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (ui.opensThisHour >= 2) {
                Text(
                    pluralStringResource(R.plurals.pause_opened_times, ui.opensThisHour, ui.opensThisHour),
                    style = MaterialTheme.typography.bodyMedium, color = white.copy(alpha = 0.72f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (ui.step == PauseStep.QUESTION || ui.step == PauseStep.CHOICE || ui.step == PauseStep.REST) {
            Text(
                stringResource(R.string.manual_back),
                style = MaterialTheme.typography.labelLarge,
                color = white,
                modifier = Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onBack).padding(horizontal = 14.dp, vertical = 14.dp),
            )
        } else {
            SummitMark(breathing = true, celebrate = celebrate, lineColor = white.copy(alpha = 0.72f))
        }
    }
}

/** "Close YouTube". An outline while the user is still thinking, solid gold when it is time to choose. */
@Composable
private fun CloseButton(appLabel: String, solid: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = LocalAccent.current
    val interaction = remember { MutableInteractionSource() }
    val fill by animateColorAsState(if (solid) accent.accent else Color.White.copy(alpha = 0.10f), tween(300), label = "closeFill")
    val text by animateColorAsState(if (solid) accent.onAccent else Color.White, tween(300), label = "closeText")
    Button(
        onClick = onClick,
        interactionSource = interaction,
        shape = CircleShape,
        border = if (solid) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
        colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = text),
        modifier = modifier.fillMaxWidth().heightIn(min = 58.dp).pressScale(interaction),
    ) {
        Text(stringResource(R.string.question_close, appLabel), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

/** "Or open it for 5, 15, 30, 60 min". Tapping a length opens the app. */
@Composable
private fun OpenFor(ui: PauseUi, onOpenFor: (Int) -> Unit, modifier: Modifier = Modifier) {
    val timeUp = ui.step == PauseStep.TIME_UP
    // "Slow down repeat opens": the lengths wait a few seconds. Close never does.
    var waitLeft by remember { mutableIntStateOf(if (timeUp) 0 else ui.waitSeconds) }
    LaunchedEffect(Unit) {
        while (waitLeft > 0) {
            delay(1000)
            waitLeft--
        }
    }
    Column(modifier.fillMaxWidth()) {
        Text(
            when {
                waitLeft > 0 -> stringResource(R.string.pause_open_wait, waitLeft)
                timeUp -> stringResource(R.string.pause_more_time)
                else -> stringResource(R.string.pause_open_for)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        )
        LengthRow(if (timeUp) MORE_TIME_LENGTHS else OPEN_LENGTHS, enabled = waitLeft == 0, onLength = onOpenFor)
    }
}

/** A row of lengths. Each is a button: one tap decides. */
@Composable
private fun LengthRow(lengths: List<Int>, enabled: Boolean = true, onLength: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        for (minutes in lengths) {
            val interaction = remember { MutableInteractionSource() }
            Surface(
                onClick = { onLength(minutes) },
                enabled = enabled,
                shape = MaterialTheme.shapes.small,
                color = Color.White.copy(alpha = if (enabled) 0.12f else 0.04f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = if (enabled) 0.30f else 0.12f)),
                interactionSource = interaction,
                modifier = Modifier.weight(1f).pressScale(interaction),
            ) {
                Box(Modifier.heightIn(min = 52.dp).padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
                    FitText(
                        stringResource(R.string.minutes_short, minutes),
                        MaterialTheme.typography.labelLarge,
                        Color.White.copy(alpha = if (enabled) 1f else 0.45f),
                    )
                }
            }
        }
    }
}

/** Step 1: "What are you working on right now?" and the goals as cards. */
@Composable
private fun GoalsPart(ui: PauseUi, onGoal: (Goal?) -> Unit, onRest: (RestKind) -> Unit) {
    val goals = ui.goals.orEmpty()
    val compact = isCompact()
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }

    val title: @Composable () -> Unit = {
        Text(
            stringResource(R.string.pause_goals_title),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.fillMaxWidth().enterAnimation(entered, 0),
        )
    }
    val list: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)) {
            // In scheduled downtime, rest is offered first, with a small label saying why.
            if (ui.scheduledDowntime) {
                Column(Modifier.enterAnimation(entered, 1)) {
                    SectionLabel(stringResource(R.string.pause_downtime_hours), color = LocalAccent.current.accent)
                    Spacer(Modifier.height(8.dp))
                    QuietRow(stringResource(R.string.pause_downtime), onClick = { onRest(RestKind.DOWNTIME) })
                    Spacer(Modifier.height(8.dp))
                }
            }
            goals.forEachIndexed { index, goal ->
                GoalChoiceCard(goal, ui.nextSteps[goal.id], compact, { onGoal(goal) }, Modifier.enterAnimation(entered, 1 + index))
            }
            // Quiet rows, not cards, so the goals lead.
            Column(verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp), modifier = Modifier.enterAnimation(entered, 1 + goals.size)) {
                QuietRow(stringResource(R.string.pause_no_goal), onClick = { onGoal(null) })
                // When the breaks are used up the row stays, dimmed, and says when they come back.
                if (!ui.scheduledDowntime) {
                    QuietRow(
                        stringResource(R.string.pause_break_label),
                        detail = if (ui.breaksLeft > 0) {
                            pluralStringResource(R.plurals.pause_breaks_left, ui.breaksLeft, ui.breaksLeft)
                        } else {
                            stringResource(R.string.pause_break_none)
                        },
                        enabled = ui.breaksLeft > 0,
                        onClick = { onRest(RestKind.BREAK) },
                    )
                }
            }
        }
    }
    TwoParts(title, list, gap = if (compact) 14 else 22)
}

/** A heading and a list: under each other, or side by side when the phone is on its side. */
@Composable
private fun TwoParts(first: @Composable () -> Unit, second: @Composable () -> Unit, gap: Int) {
    if (isLandscapeWide()) {
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(1f)) { first() }
            Column(Modifier.weight(1f)) { second() }
        }
    } else {
        first()
        Spacer(Modifier.height(gap.dp))
        second()
    }
}

/**
 * One goal to tap: the user's words, large. Underneath, the goal's next step
 * if it has one (read-only), otherwise its "why".
 */
@Composable
private fun GoalChoiceCard(goal: Goal, nextStep: String?, compact: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val shape = MaterialTheme.shapes.medium
    Surface(
        onClick = onClick,
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        interactionSource = interaction,
        modifier = modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .shadow(10.dp, shape, ambientColor = Color.Black.copy(alpha = 0.35f), spotColor = Color.Black.copy(alpha = 0.35f)),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .goalStripe(goalColor(goal.id)) // the goal's own colour
                .heightIn(min = if (compact) 50.dp else 60.dp)
                .padding(start = 24.dp, end = 18.dp, top = if (compact) 10.dp else 14.dp, bottom = if (compact) 10.dp else 14.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            FitBlock(goal.text, MaterialTheme.typography.titleLarge, MaterialTheme.colorScheme.onSurface, maxLines = 2)
            val detail = if (nextStep != null) stringResource(R.string.pause_next_step, userText(nextStep)) else goal.why?.takeIf { it.isNotBlank() }?.let { userText(it) }
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun QuietRow(text: String, onClick: () -> Unit, detail: String? = null, enabled: Boolean = true) {
    val white = MaterialTheme.colorScheme.onBackground
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        color = Color.White.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = if (enabled) 0.24f else 0.1f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.heightIn(min = 52.dp).padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Text(text, style = MaterialTheme.typography.labelLarge, color = white.copy(alpha = if (enabled) 1f else 0.55f), modifier = Modifier.weight(1f))
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = white.copy(alpha = if (enabled) 0.72f else 0.55f), textAlign = TextAlign.End)
            }
        }
    }
}

/** The goal, exactly as the user wrote it. It is never put inside a sentence, so any wording works. */
@Composable
private fun GoalReminder(goal: Goal, nextStep: String?, big: Boolean) {
    Column(Modifier.fillMaxWidth()) {
        SectionLabel(stringResource(R.string.pause_your_goal), color = goalColor(goal.id))
        Spacer(Modifier.height(6.dp))
        FitBlock(
            goal.text,
            if (big && !isShort()) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
            MaterialTheme.colorScheme.onBackground,
            maxLines = 3,
            minFontSize = 18.sp,
        )
        if (nextStep != null) {
            Text(
                stringResource(R.string.pause_next_step, userText(nextStep)),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Step 2: the chosen goal, the fixed question and its three answers. */
@Composable
private fun QuestionPart(ui: PauseUi, onAnswer: (Answer) -> Unit) {
    val compact = isCompact()
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val goal = ui.goal

    val question: @Composable () -> Unit = {
        if (goal != null) {
            Box(Modifier.enterAnimation(entered, 0)) { GoalReminder(goal, ui.nextSteps[goal.id], big = true) }
            Spacer(Modifier.height(if (compact) 16.dp else 28.dp))
        }
        Text(
            stringResource(if (goal != null) R.string.pause_question else R.string.pause_question_no_goal, ui.appLabel),
            style = if (goal != null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.fillMaxWidth().enterAnimation(entered, 1),
        )
    }
    val answers: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)) {
            Answer.entries.forEachIndexed { index, option ->
                AnswerCard(option, goal == null, compact, { onAnswer(option) }, Modifier.enterAnimation(entered, 2 + index))
            }
        }
    }
    TwoParts(question, answers, gap = if (compact) 14 else 18)
}

/** The text of an answer, and an example under it. With no goal, the question asks what the app is for. */
private fun answerText(option: Answer, noGoal: Boolean): Pair<Int, Int?> = when (option) {
    Answer.YES -> if (noGoal) R.string.answer_yes_nogoal to R.string.answer_yes_nogoal_example else R.string.answer_yes to R.string.answer_yes_example
    Answer.MAYBE -> (if (noGoal) R.string.answer_maybe_nogoal else R.string.answer_maybe) to null
    Answer.NO -> (if (noGoal) R.string.answer_no_nogoal else R.string.answer_no) to null
}

/** One of the three answers. All three look the same: none of them is "wrong". */
@Composable
private fun AnswerCard(option: Answer, noGoal: Boolean, compact: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val shape = MaterialTheme.shapes.medium
    val (main, example) = answerText(option, noGoal)
    Surface(
        onClick = onClick,
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        interactionSource = interaction,
        modifier = modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .shadow(8.dp, shape, ambientColor = Color.Black.copy(alpha = 0.35f), spotColor = Color.Black.copy(alpha = 0.35f)),
    ) {
        Column(
            Modifier.heightIn(min = if (compact) 48.dp else 60.dp).padding(horizontal = 20.dp, vertical = if (compact) 10.dp else 14.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(stringResource(main), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            if (example != null && !compact) {
                Text(
                    stringResource(example), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** Step 3: a sentence that fits the answer, large, and a reflection line. The two ways out are at the bottom. */
@Composable
private fun ChoicePart(ui: PauseUi) {
    val answer = ui.answer ?: return
    val white = MaterialTheme.colorScheme.onBackground
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }

    if (ui.goal != null) {
        Box(Modifier.enterAnimation(entered, 0)) { GoalReminder(ui.goal, ui.nextSteps[ui.goal.id], big = false) }
        Spacer(Modifier.height(if (isCompact()) 16.dp else 32.dp))
    }
    Text(
        stringResource(responseFor(answer, ui.tone)),
        style = MaterialTheme.typography.headlineMedium,
        color = white,
        modifier = Modifier.fillMaxWidth().enterAnimation(entered, 1),
    )
    val line = ui.line
    if (line != null) {
        val korean = LocalConfiguration.current.locales[0].language == "ko"
        Column(Modifier.padding(top = 14.dp).enterAnimation(entered, 3)) {
            Text(
                if (korean) keepKoreanWordsTogether(line.ko) else line.en,
                style = MaterialTheme.typography.labelSmall, color = white.copy(alpha = 0.82f),
            )
            if (!korean && ui.koreanToo) {
                Text(keepKoreanWordsTogether(line.ko), style = koreanStyle(), color = white.copy(alpha = 0.72f), modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

/** The sentence after answering, by answer and by the tone set in Settings. */
private fun responseFor(answer: Answer, tone: Tone): Int = when (answer) {
    Answer.YES -> if (tone == Tone.GENTLE) R.string.response_yes_gentle else R.string.response_yes_direct
    Answer.MAYBE -> if (tone == Tone.GENTLE) R.string.response_maybe_gentle else R.string.response_maybe_direct
    Answer.NO -> if (tone == Tone.GENTLE) R.string.response_no_gentle else R.string.response_no_direct
}

/** A break or downtime: how long? One tap starts it. */
@Composable
private fun RestPart(ui: PauseUi, onLength: (Int) -> Unit) {
    val isBreak = ui.restKind == RestKind.BREAK
    val white = MaterialTheme.colorScheme.onBackground
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    Text(
        stringResource(if (isBreak) R.string.break_how_long else R.string.downtime_how_long),
        style = MaterialTheme.typography.headlineMedium, color = white,
        modifier = Modifier.fillMaxWidth().enterAnimation(entered, 0),
    )
    Text(
        stringResource(R.string.rest_note),
        style = MaterialTheme.typography.labelSmall, color = white.copy(alpha = 0.82f),
        modifier = Modifier.padding(top = 10.dp, bottom = 24.dp).enterAnimation(entered, 1),
    )
    Box(Modifier.enterAnimation(entered, 2)) { LengthRow(if (isBreak) BREAK_LENGTHS else DOWNTIME_LENGTHS, onLength = onLength) }
    if (isBreak) {
        // The limit is never a surprise.
        Text(
            pluralStringResource(R.plurals.break_left_after, ui.breaksLeft - 1, ui.breaksLeft - 1),
            style = MaterialTheme.typography.bodyMedium, color = white.copy(alpha = 0.72f),
            modifier = Modifier.padding(top = 14.dp).enterAnimation(entered, 3),
        )
    }
}

/** The time the user gave themselves has run out and they are still in the app. */
@Composable
private fun TimeUpPart(ui: PauseUi) {
    val white = MaterialTheme.colorScheme.onBackground
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val minutes = ui.endedMinutes
    Text(
        when (ui.ended) {
            PassKind.BREAK -> pluralStringResource(R.plurals.break_end_title, minutes, minutes)
            PassKind.DOWNTIME -> pluralStringResource(R.plurals.downtime_end_title, minutes, minutes)
            else -> pluralStringResource(R.plurals.time_up_title, minutes, minutes, ui.appLabel)
        },
        style = MaterialTheme.typography.headlineLarge, color = white,
        modifier = Modifier.fillMaxWidth().enterAnimation(entered, 0),
    )
    Text(
        stringResource(R.string.time_up_question),
        style = MaterialTheme.typography.labelSmall, color = white.copy(alpha = 0.82f),
        modifier = Modifier.padding(top = 12.dp).enterAnimation(entered, 1),
    )
    if (ui.goal != null) {
        Spacer(Modifier.height(if (isCompact()) 18.dp else 36.dp))
        Box(Modifier.enterAnimation(entered, 2)) { GoalReminder(ui.goal, ui.nextSteps[ui.goal.id], big = false) }
    }
}

/** True on a phone whose usable height is small for this layout (small phones, large text). */
@Composable
private fun isShort(): Boolean {
    val c = LocalConfiguration.current
    return c.screenHeightDp / c.fontScale < 600
}

/** True on a short screen, such as a phone turned sideways. */
@Composable
private fun isCompact(): Boolean = LocalConfiguration.current.screenHeightDp < 560

/** True on a wide, short screen, such as a phone turned sideways. */
@Composable
private fun isLandscapeWide(): Boolean {
    val c = LocalConfiguration.current
    return c.screenHeightDp < 560 && c.screenWidthDp > c.screenHeightDp && c.screenWidthDp >= 600
}

/** Fades an item in and slides it up a little. Items with a higher [index] start later. */
@Composable
private fun Modifier.enterAnimation(entered: Boolean, index: Int): Modifier {
    val amount by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(durationMillis = 320, delayMillis = 30 + index * 45),
        label = "enter",
    )
    return this.graphicsLayer {
        alpha = amount
        translationY = (1f - amount) * 14.dp.toPx()
    }
}
