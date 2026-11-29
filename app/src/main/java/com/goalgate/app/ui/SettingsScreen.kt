package com.goalgate.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import com.goalgate.app.R
import com.goalgate.app.GoalGateApp
import com.goalgate.app.data.AppReset
import com.goalgate.app.data.Engine
import com.goalgate.app.data.LanguageChoice
import com.goalgate.app.data.ThemeMode
import com.goalgate.app.data.Tone
import com.goalgate.app.detection.Engines
import com.goalgate.app.ui.theme.LocalAccent

/** The Activity behind a Compose context, or null. */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** How many taps on the version number open the hidden debug screen. */
private const val TAPS_TO_OPEN_DEBUG = 7

@Composable
fun SettingsScreen(
    onRequestAccessibility: () -> Unit,
    onOpenDebug: () -> Unit,
    onOpenManual: () -> Unit,
    onOpenLegal: () -> Unit,
    onReset: () -> Unit,
) {
    val context = LocalContext.current
    val settings = (context.applicationContext as GoalGateApp).settings

    // Each value is kept twice: in Compose state (so the screen redraws)
    // and in Settings (so it is saved). The helpers below update both.
    var tone by remember { mutableStateOf(settings.tone) }
    var themeMode by remember { mutableStateOf(settings.themeMode) }
    var language by remember { mutableStateOf(settings.language) }
    var holidayCountry by remember { mutableStateOf(settings.holidayCountry) }
    var cooldown by remember { mutableIntStateOf(settings.cooldownMinutes) }
    var timeCheck by remember { mutableIntStateOf(settings.sessionLimitMinutes) }
    var korean by remember { mutableStateOf(settings.koreanExplanations) }
    var engine by remember { mutableStateOf(settings.engine) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .readableWidth()
            .padding(horizontal = 28.dp),
    ) {
        Spacer(Modifier.height(36.dp))
        Text(
            stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )

        // --- Appearance: theme and language ---
        Spacer(Modifier.height(32.dp))
        SectionLabel(stringResource(R.string.settings_theme))
        Spacer(Modifier.height(12.dp))
        ChoiceRow(
            options = ThemeMode.entries,
            selected = themeMode,
            label = {
                stringResource(
                    when (it) {
                        ThemeMode.SYSTEM -> R.string.appearance_system
                        ThemeMode.LIGHT -> R.string.theme_light
                        ThemeMode.DARK -> R.string.theme_dark
                    }
                )
            },
            onSelect = { themeMode = it; settings.themeMode = it }, // repaints at once
        )

        Spacer(Modifier.height(32.dp))
        SectionLabel(stringResource(R.string.settings_language))
        Spacer(Modifier.height(12.dp))
        ChoiceRow(
            options = LanguageChoice.entries,
            selected = language,
            label = {
                when (it) {
                    LanguageChoice.SYSTEM -> stringResource(R.string.appearance_system)
                    // Each language is always written in itself, so it can be found from any language.
                    LanguageChoice.ENGLISH -> stringResource(R.string.language_english)
                    LanguageChoice.KOREAN -> stringResource(R.string.language_korean)
                }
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
        Text(
            stringResource(R.string.settings_language_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp),
        )

        // --- Tone of the pause ---
        Spacer(Modifier.height(32.dp))
        SectionLabel(stringResource(R.string.settings_tone))
        Spacer(Modifier.height(12.dp))
        ChoiceRow(
            options = Tone.entries,
            selected = tone,
            label = { stringResource(if (it == Tone.GENTLE) R.string.tone_gentle else R.string.tone_direct) },
            onSelect = { tone = it; settings.tone = it },
        )
        Text(
            stringResource(R.string.settings_tone_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp),
        )

        // --- Reflection lines in Korean too (only offered when the app is in English) ---
        if (LocalConfiguration.current.locales[0].language != "ko") {
            Spacer(Modifier.height(32.dp))
            SectionLabel(stringResource(R.string.settings_explanations))
            Spacer(Modifier.height(12.dp))
            ChoiceRow(
                options = listOf(false, true),
                selected = korean,
                label = { stringResource(if (it) R.string.explanations_with_korean else R.string.explanations_english) },
                onSelect = { korean = it; settings.koreanExplanations = it },
            )
        }

        // --- Days off: GoalGate does nothing at all ---
        Spacer(Modifier.height(32.dp))
        DaysOffSection(holidayCountry)

        // --- Workday (for goals marked "Workday") ---
        Spacer(Modifier.height(32.dp))
        WorkdaySection()

        // --- Downtime: hours, weekends, public holidays ---
        Spacer(Modifier.height(32.dp))
        DowntimeSection(holidayCountry) { holidayCountry = it }

        // --- Cooldown ---
        Spacer(Modifier.height(32.dp))
        SectionLabel(stringResource(R.string.settings_cooldown))
        Spacer(Modifier.height(10.dp))
        ChoiceRow(
            options = listOf(1, 5, 15),
            selected = cooldown,
            label = { stringResource(R.string.cooldown_minutes, it) },
            onSelect = { cooldown = it; settings.cooldownMinutes = it },
        )
        Text(
            stringResource(R.string.settings_cooldown_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp),
        )

        // --- Time check ---
        Spacer(Modifier.height(32.dp))
        SectionLabel(stringResource(R.string.settings_time_check))
        Spacer(Modifier.height(12.dp))
        ChoiceRow(
            options = listOf(0, 5, 15, 30),
            selected = timeCheck,
            label = { if (it == 0) stringResource(R.string.time_check_off) else stringResource(R.string.cooldown_minutes, it) },
            onSelect = { timeCheck = it; settings.sessionLimitMinutes = it },
        )
        Text(
            stringResource(R.string.settings_time_check_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp),
        )

        // --- Detection engine ---
        Spacer(Modifier.height(32.dp))
        SectionLabel(stringResource(R.string.settings_engine))
        Spacer(Modifier.height(10.dp))
        val selectEngine = { chosen: Engine ->
            engine = chosen
            settings.engine = chosen
            Engines.apply(context) // start or stop the polling service right away
        }
        EngineCard(
            title = stringResource(R.string.engine_usage_title),
            description = stringResource(R.string.engine_usage_description),
            selected = engine == Engine.USAGE,
            onClick = { selectEngine(Engine.USAGE) },
        )
        Spacer(Modifier.height(14.dp))
        EngineCard(
            title = stringResource(R.string.engine_accessibility_title),
            description = stringResource(R.string.engine_accessibility_description),
            selected = engine == Engine.ACCESSIBILITY,
            onClick = { selectEngine(Engine.ACCESSIBILITY) },
        )

        // --- Permissions for the selected engine ---
        Spacer(Modifier.height(32.dp))
        SectionLabel(stringResource(R.string.settings_permissions))
        Spacer(Modifier.height(10.dp))
        AnimatedContent(
            targetState = engine,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
            label = "permissions",
        ) { current ->
            PermissionChecklist(engine = current, onRequestAccessibility = onRequestAccessibility)
        }

        // --- Help ---
        Spacer(Modifier.height(32.dp))
        SectionLabel(stringResource(R.string.settings_help))
        Spacer(Modifier.height(12.dp))
        LinkRow(
            title = stringResource(R.string.manual_open),
            description = stringResource(R.string.manual_open_desc),
            onClick = onOpenManual,
        )
        Spacer(Modifier.height(12.dp))
        LinkRow(
            title = stringResource(R.string.legal_title),
            description = stringResource(R.string.legal_desc),
            onClick = onOpenLegal,
        )

        // --- Data: reset everything, after a confirmation ---
        var confirmReset by remember { mutableStateOf(false) }
        Spacer(Modifier.height(32.dp))
        SectionLabel(stringResource(R.string.settings_data))
        Spacer(Modifier.height(12.dp))
        LinkRow(
            title = stringResource(R.string.reset_title),
            description = stringResource(R.string.reset_desc),
            onClick = { confirmReset = true },
        )
        if (confirmReset) {
            AlertDialog(
                onDismissRequest = { confirmReset = false },
                title = { Text(stringResource(R.string.reset_confirm_title)) },
                text = { Text(stringResource(R.string.reset_confirm_body), style = MaterialTheme.typography.bodyMedium) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmReset = false
                        // The saved language is cleared too, so this screen starts again in the phone's language.
                        AppReset.resetEverything(context, onDone = { onReset(); context.findActivity()?.recreate() })
                    }) {
                        Text(stringResource(R.string.reset_confirm), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmReset = false }) {
                        Text(stringResource(R.string.reset_cancel), color = MaterialTheme.colorScheme.onSurface)
                    }
                },
                containerColor = MaterialTheme.colorScheme.surface,
            )
        }

        // --- Version (tap it 7 times to open the debug screen) ---
        var taps by remember { mutableIntStateOf(0) }
        val version = remember {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
        }
        SectionLabel(
            stringResource(R.string.settings_version, version),
            modifier = Modifier
                .padding(top = 28.dp, bottom = 28.dp)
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
}

/** A card that opens something: a title, one line of description, and an arrow. */
@Composable
private fun LinkRow(title: String, description: String, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .card(shape)
            .clip(shape)
            .clickable(onClick = onClick)
            .padding(start = 20.dp, top = 16.dp, bottom = 16.dp, end = 16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(2.dp))
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
