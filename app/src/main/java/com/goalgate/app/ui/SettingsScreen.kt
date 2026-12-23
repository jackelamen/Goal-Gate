package com.goalgate.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.goalgate.app.R
import com.goalgate.app.GoalGateApp
import com.goalgate.app.data.AppReset
import com.goalgate.app.data.Settings
import com.goalgate.app.data.Engine
import com.goalgate.app.data.LanguageChoice
import com.goalgate.app.data.ThemeMode
import com.goalgate.app.data.Tone
import com.goalgate.app.detection.Engines
import com.goalgate.app.detection.Permissions
import com.goalgate.app.ui.theme.LocalAccent
import java.time.format.TextStyle
import java.util.Locale

/** The Activity behind a Compose context, or null. */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** How many taps on the version number open the hidden debug screen. */
private const val TAPS_TO_OPEN_DEBUG = 7

/** The pages of Settings. HUB is the list; each other page holds one topic. */
enum class SettingsPage { HUB, PAUSE, DAYS_OFF, WORKDAY, DOWNTIME, HOLIDAYS, APPEARANCE, DETECTION }

/**
 * The Settings tab: a short list that shows what each setting is now, and one
 * page per topic behind it. Every change is saved the moment it is made.
 */
@Composable
fun SettingsScreen(
    page: SettingsPage,
    onPage: (SettingsPage) -> Unit,
    onRequestAccessibility: () -> Unit,
    onOpenDebug: () -> Unit,
    onOpenManual: () -> Unit,
    onOpenLegal: () -> Unit,
    onReset: () -> Unit,
) {
    val context = LocalContext.current
    val settings = (context.applicationContext as GoalGateApp).settings
    BackHandler(enabled = page != SettingsPage.HUB) { onPage(SettingsPage.HUB) }

    AnimatedContent(
        targetState = page,
        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(100)) },
        label = "settingsPage",
    ) { shown ->
        // Each page keeps its own scroll position and starts at the top.
        key(shown) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).readableWidth().padding(horizontal = 28.dp),
            ) {
                if (shown == SettingsPage.HUB) {
                    Hub(settings, onPage, onOpenDebug, onOpenManual, onOpenLegal, onReset)
                } else {
                    BackLink { onPage(SettingsPage.HUB) }
                    ScreenTitle(stringResource(pageTitle(shown)))
                    Spacer(Modifier.height(20.dp))
                    when (shown) {
                        SettingsPage.PAUSE -> PausePage(settings)
                        SettingsPage.DAYS_OFF -> DaysOffSection(settings.holidayCountry) { onPage(SettingsPage.HOLIDAYS) }
                        SettingsPage.WORKDAY -> WorkdaySection()
                        SettingsPage.DOWNTIME -> DowntimeSection(settings.holidayCountry) { onPage(SettingsPage.HOLIDAYS) }
                        SettingsPage.HOLIDAYS -> HolidaysSection()
                        SettingsPage.APPEARANCE -> AppearancePage(settings)
                        SettingsPage.DETECTION -> DetectionPage(settings, onRequestAccessibility)
                        SettingsPage.HUB -> Unit
                    }
                    Spacer(Modifier.height(36.dp))
                }
            }
        }
    }
}

private fun pageTitle(page: SettingsPage): Int = when (page) {
    SettingsPage.HUB -> R.string.settings_title
    SettingsPage.PAUSE -> R.string.settings_pause
    SettingsPage.DAYS_OFF -> R.string.settings_days_off
    SettingsPage.WORKDAY -> R.string.settings_workday
    SettingsPage.DOWNTIME -> R.string.settings_downtime
    SettingsPage.HOLIDAYS -> R.string.settings_holidays
    SettingsPage.APPEARANCE -> R.string.settings_appearance
    SettingsPage.DETECTION -> R.string.settings_detection
}

// ---------------------------------------------------------------------------
// The list
// ---------------------------------------------------------------------------

@Composable
private fun ColumnScope.Hub(
    settings: Settings,
    onPage: (SettingsPage) -> Unit,
    onOpenDebug: () -> Unit,
    onOpenManual: () -> Unit,
    onOpenLegal: () -> Unit,
    onReset: () -> Unit,
) {
    val context = LocalContext.current
    val notSet = stringResource(R.string.settings_not_set)
    Spacer(Modifier.height(36.dp))
    ScreenTitle(stringResource(R.string.settings_title))

    Spacer(Modifier.height(20.dp))
    val healthy = Permissions.canDetect(context, settings.engine)
    SettingsGroup {
        SettingsRow(stringResource(R.string.settings_pause), stringResource(toneName(settings.tone))) { onPage(SettingsPage.PAUSE) }
        GroupDivider()
        SettingsRow(
            stringResource(R.string.settings_detection),
            stringResource(if (healthy) R.string.settings_ok else R.string.settings_needs_fix),
            highlight = !healthy,
        ) { onPage(SettingsPage.DETECTION) }
    }

    Spacer(Modifier.height(28.dp))
    SectionLabel(stringResource(R.string.settings_group_schedule))
    Spacer(Modifier.height(10.dp))
    SettingsGroup {
        val weekends = stringResource(R.string.settings_downtime_weekends)
        val holidays = stringResource(R.string.settings_downtime_holidays)
        val hasCountry = settings.holidayCountry.isNotEmpty()
        val off = listOfNotNull(
            weekends.takeIf { settings.daysOffWeekends }, holidays.takeIf { settings.daysOffHolidays && hasCountry },
        )
        SettingsRow(stringResource(R.string.settings_days_off), off.joinToString(", ").ifEmpty { notSet }) { onPage(SettingsPage.DAYS_OFF) }
        GroupDivider()
        val rest = settings.downtimeWindows.map { formatTime(it.startMinute) + " " + stringResource(R.string.settings_time_to) + " " + formatTime(it.endMinute) } +
            listOfNotNull(weekends.takeIf { settings.downtimeWeekends }, holidays.takeIf { settings.downtimeHolidays && hasCountry })
        SettingsRow(stringResource(R.string.settings_downtime), rest.joinToString(", ").ifEmpty { notSet }) { onPage(SettingsPage.DOWNTIME) }
        GroupDivider()
        val days = settings.workdayDays.sorted().joinToString(" ") { it.getDisplayName(TextStyle.NARROW, Locale.getDefault()) }
        SettingsRow(stringResource(R.string.settings_workday), days) { onPage(SettingsPage.WORKDAY) }
        GroupDivider()
        SettingsRow(stringResource(R.string.settings_holidays), countryName(settings.holidayCountry)) { onPage(SettingsPage.HOLIDAYS) }
    }

    Spacer(Modifier.height(28.dp))
    SectionLabel(stringResource(R.string.settings_group_app))
    Spacer(Modifier.height(10.dp))
    var confirmReset by remember { mutableStateOf(false) }
    SettingsGroup {
        SettingsRow(stringResource(R.string.settings_appearance), stringResource(themeName(settings.themeMode))) { onPage(SettingsPage.APPEARANCE) }
        GroupDivider()
        SettingsRow(stringResource(R.string.manual_open), onClick = onOpenManual)
        GroupDivider()
        SettingsRow(stringResource(R.string.legal_title), onClick = onOpenLegal)
        GroupDivider()
        SettingsRow(stringResource(R.string.reset_title)) { confirmReset = true }
    }
    if (confirmReset) ResetDialog(onDismiss = { confirmReset = false }, onReset)

    // --- Version (tap it 7 times to open the debug screen) ---
    var taps by remember { mutableIntStateOf(0) }
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "" }
    Text(
        stringResource(R.string.settings_version, version),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .padding(vertical = 24.dp)
            // indication = null: no ripple, so the secret stays secret.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                taps++
                if (taps >= TAPS_TO_OPEN_DEBUG) {
                    taps = 0
                    onOpenDebug()
                }
            },
    )
}

/** Rows that belong together, in one card. */
@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().card().clip(MaterialTheme.shapes.medium), content = content)
}

@Composable
private fun GroupDivider() = HorizontalDivider(Modifier.padding(start = 20.dp), color = MaterialTheme.colorScheme.outlineVariant)

/** One line of the list: what it is, what it is set to now, and an arrow. */
@Composable
private fun SettingsRow(title: String, value: String = "", highlight: Boolean = false, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 58.dp)
            .padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        if (value.isNotEmpty()) {
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = if (highlight) LocalAccent.current.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(0.9f).padding(start = 12.dp),
            )
        }
        Chevron(MaterialTheme.colorScheme.onSurfaceVariant, Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun ResetDialog(onDismiss: () -> Unit, onReset: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reset_confirm_title)) },
        text = { Text(stringResource(R.string.reset_confirm_body), style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                // The saved language is cleared too, so this screen starts again in the phone's language.
                AppReset.resetEverything(context, onDone = { onReset(); context.findActivity()?.recreate() })
            }) {
                Text(stringResource(R.string.reset_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.reset_cancel), color = MaterialTheme.colorScheme.onSurface) }
        },
        containerColor = MaterialTheme.colorScheme.surface,
    )
}

// ---------------------------------------------------------------------------
// The pages
// ---------------------------------------------------------------------------

private fun toneName(tone: Tone): Int = if (tone == Tone.GENTLE) R.string.tone_gentle else R.string.tone_direct

private fun themeName(mode: ThemeMode): Int = when (mode) {
    ThemeMode.SYSTEM -> R.string.appearance_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
}

/** How the pause speaks, and whether repeat opens are slowed down. */
@Composable
private fun PausePage(settings: Settings) {
    var tone by remember { mutableStateOf(settings.tone) }
    var korean by remember { mutableStateOf(settings.koreanExplanations) }
    var slow by remember { mutableStateOf(settings.slowRepeatOpens) }

    SectionLabel(stringResource(R.string.settings_tone))
    Spacer(Modifier.height(12.dp))
    ChoiceRow(Tone.entries, tone, label = { stringResource(toneName(it)) }, onSelect = { tone = it; settings.tone = it })
    Hint(stringResource(R.string.settings_tone_hint))

    // Reflection lines in Korean too (only offered when the app is in English).
    if (LocalConfiguration.current.locales[0].language != "ko") {
        Spacer(Modifier.height(28.dp))
        SectionLabel(stringResource(R.string.settings_explanations))
        Spacer(Modifier.height(12.dp))
        ChoiceRow(
            options = listOf(false, true),
            selected = korean,
            label = { stringResource(if (it) R.string.explanations_with_korean else R.string.explanations_english) },
            onSelect = { korean = it; settings.koreanExplanations = it },
        )
    }

    Spacer(Modifier.height(28.dp))
    SwitchRow(stringResource(R.string.settings_slow), slow) { slow = it; settings.slowRepeatOpens = it }
    Hint(stringResource(R.string.settings_slow_hint))
}

@Composable
private fun AppearancePage(settings: Settings) {
    val context = LocalContext.current
    var themeMode by remember { mutableStateOf(settings.themeMode) }
    var language by remember { mutableStateOf(settings.language) }

    SectionLabel(stringResource(R.string.settings_theme))
    Spacer(Modifier.height(12.dp))
    ChoiceRow(
        ThemeMode.entries, themeMode,
        label = { stringResource(themeName(it)) },
        onSelect = { themeMode = it; settings.themeMode = it }, // repaints at once
    )
    Spacer(Modifier.height(28.dp))
    SectionLabel(stringResource(R.string.settings_language))
    Spacer(Modifier.height(12.dp))
    ChoiceRow(
        LanguageChoice.entries, language,
        label = {
            stringResource(
                when (it) {
                    LanguageChoice.SYSTEM -> R.string.appearance_system
                    // Each language is always written in itself, so it can be found from any language.
                    LanguageChoice.ENGLISH -> R.string.language_english
                    LanguageChoice.KOREAN -> R.string.language_korean
                }
            )
        },
        onSelect = {
            if (it != language) {
                language = it
                settings.language = it
                // Screens read the language when they are created, so this one starts again.
                context.findActivity()?.recreate()
            }
        },
    )
    Hint(stringResource(R.string.settings_language_hint))
}

/** The permissions first (that is what people come here to fix), then the way GoalGate notices apps. */
@Composable
private fun DetectionPage(settings: Settings, onRequestAccessibility: () -> Unit) {
    val context = LocalContext.current
    var engine by remember { mutableStateOf(settings.engine) }
    SectionLabel(stringResource(R.string.settings_permissions))
    Spacer(Modifier.height(12.dp))
    AnimatedContent(
        targetState = engine,
        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
        label = "permissions",
    ) { PermissionChecklist(engine = it, onRequestAccessibility = onRequestAccessibility) }

    Spacer(Modifier.height(32.dp))
    SectionLabel(stringResource(R.string.settings_engine))
    Spacer(Modifier.height(12.dp))
    for (option in Engine.entries) {
        val usage = option == Engine.USAGE
        EngineCard(
            title = stringResource(if (usage) R.string.engine_usage_title else R.string.engine_accessibility_title),
            description = stringResource(if (usage) R.string.engine_usage_description else R.string.engine_accessibility_description),
            selected = engine == option,
            onClick = {
                engine = option
                settings.engine = option
                Engines.apply(context) // start or stop the polling service right away
            },
        )
        Spacer(Modifier.height(12.dp))
    }
}

/** A selectable card describing one detection engine. The chosen one has a border and an accent dot. */
@Composable
private fun EngineCard(title: String, description: String, selected: Boolean, onClick: () -> Unit) {
    val borderColor by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
        label = "engineBorder",
    )
    val shape = MaterialTheme.shapes.medium
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .card(shape)
            .border(1.5.dp, borderColor, shape)
            .clip(shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(start = 20.dp, top = 18.dp, bottom = 18.dp, end = 14.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(3.dp))
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // A filled accent dot marks the selected engine (with the border, so colour is not the only sign).
        val dot by animateFloatAsState(if (selected) 1f else 0f, label = "engineDot")
        val accent = LocalAccent.current.accent
        Box(Modifier.size(10.dp).graphicsLayer { alpha = dot; scaleX = dot; scaleY = dot }.background(accent, CircleShape))
    }
}
