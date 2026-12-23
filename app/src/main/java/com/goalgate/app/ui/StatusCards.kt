package com.goalgate.app.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.goalgate.app.GoalGateApp
import com.goalgate.app.R
import com.goalgate.app.data.DayOffReason
import com.goalgate.app.data.dayOffNow
import com.goalgate.app.detection.GateController
import com.goalgate.app.detection.Pass
import com.goalgate.app.detection.PassKind
import com.goalgate.app.detection.Permissions
import com.goalgate.app.ui.theme.LocalAccent
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/** What GoalGate is doing right now, in one line at the top of the Goals tab. */
sealed interface GateStatus {
    data class On(val apps: Int) : GateStatus
    data object NoApps : GateStatus
    /** A permission is missing: no pause can appear. Without this card, GoalGate would just seem to ignore the user. */
    data object Broken : GateStatus
    data class DayOff(val reason: DayOffReason) : GateStatus
}

fun gateStatus(context: Context, chosenApps: Int): GateStatus {
    val settings = (context.applicationContext as GoalGateApp).settings
    val dayOff = dayOffNow(context, settings)
    return when {
        !Permissions.canDetect(context, settings.engine) -> GateStatus.Broken
        chosenApps == 0 -> GateStatus.NoApps
        dayOff != null -> GateStatus.DayOff(dayOff)
        else -> GateStatus.On(chosenApps)
    }
}

/** The status, and every running countdown. */
@Composable
fun NowSection(onChooseApps: () -> Unit, onFix: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val dao = (context.applicationContext as GoalGateApp).database.selectedAppDao()
    val apps by dao.observeAll().collectAsStateWithLifecycle(initialValue = null)
    val running by GateController.running.collectAsStateWithLifecycle()
    // Permissions are changed in Android's settings: look again each time the user comes back.
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val chosen = apps?.size ?: return
    val status = remember(refresh, chosen) { gateStatus(context, chosen) }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StatusCard(status, onChooseApps, onFix)
        for (pass in running) PassCard(pass, onEnd = { GateController.endNow(pass.id) })
    }
}

@Composable
internal fun StatusCard(status: GateStatus, onChooseApps: () -> Unit, onFix: () -> Unit) {
    when (status) {
        // All is well: one quiet line, not a card.
        is GateStatus.On -> Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).background(LocalAccent.current.accent, CircleShape))
            Spacer(Modifier.width(9.dp))
            Text(
                pluralStringResource(R.plurals.status_on, status.apps, status.apps),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is GateStatus.DayOff -> Notice(
            stringResource(R.string.day_off_title),
            stringResource(if (status.reason == DayOffReason.WEEKEND) R.string.day_off_weekend else R.string.day_off_holiday),
        )
        GateStatus.NoApps -> Notice(
            stringResource(R.string.status_no_apps), stringResource(R.string.status_no_apps_body),
            stringResource(R.string.status_no_apps_action), onChooseApps,
        )
        GateStatus.Broken -> Notice(
            stringResource(R.string.status_broken), stringResource(R.string.status_broken_body),
            stringResource(R.string.status_broken_action), onFix,
        )
    }
}

/** A tinted card with a title, one sentence and, when something can be done, a button. */
@Composable
private fun Notice(title: String, body: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(LocalAccent.current.accent.copy(alpha = 0.13f))
            .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = if (action == null) 14.dp else 16.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f), modifier = Modifier.padding(top = 2.dp))
        if (action != null) PrimaryButton(action, onAction, Modifier.padding(top = 14.dp))
    }
}

/** A running countdown: which app, until when, the time left, and "End now". */
@Composable
internal fun PassCard(pass: Pass, onEnd: () -> Unit, clock: () -> Long = System::currentTimeMillis) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(clock()) }
    LaunchedEffect(pass) {
        while (true) {
            now = clock()
            delay(1000 - now % 1000)
        }
    }
    val left = (pass.until - now).coerceAtLeast(0)
    val until = remember(pass.until) { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(pass.until)) }
    val packageName = pass.packageName
    val name = when (pass.kind) {
        PassKind.APP -> remember(packageName) { appLabel(context, packageName ?: "") }
        PassKind.BREAK -> stringResource(R.string.pass_break)
        PassKind.DOWNTIME -> stringResource(R.string.pass_downtime)
    }
    val leftDescription = stringResource(R.string.pass_left_description, ((left + 59_999) / 60_000).toInt())

    Column(Modifier.fillMaxWidth().card().clip(MaterialTheme.shapes.medium)) {
        // Two rows, so a long name, large text or a small phone never squeezes anything.
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp)) {
            if (packageName != null) AppIcon(rememberAppIcon(packageName), Modifier.padding(end = 12.dp), size = 34.dp)
            Text(
                name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Text(
                clockText(left),
                style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), // digits of equal width: nothing wobbles
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 12.dp).clearAndSetSemantics { contentDescription = leftDescription },
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 18.dp, end = 6.dp, bottom = 4.dp)) {
            Text(
                stringResource(if (packageName == null) R.string.pass_until_all else R.string.pass_until, until),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onEnd, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.pass_end_now), style = MaterialTheme.typography.labelLarge, color = LocalAccent.current.accent)
            }
        }
        // How much of the time is left.
        Box(Modifier.fillMaxWidth().height(4.dp).background(MaterialTheme.colorScheme.outlineVariant)) {
            Box(Modifier.fillMaxWidth((left / (pass.minutes * 60_000f)).coerceIn(0f, 1f)).fillMaxHeight().background(LocalAccent.current.accent))
        }
    }
}

/** 754000 ms -> "12:34"; an hour or more -> "1:00:00". */
internal fun clockText(ms: Long): String {
    val s = (ms + 999) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
