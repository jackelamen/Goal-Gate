# GoalGate

An Android app that shows you your own goals before you open a distracting
app, and asks one honest question: will this help, or is it a way to avoid
something? Then the choice is yours. Nothing is blocked, nothing is scored,
and nothing leaves the phone.

![The pause: goals, the question, the choice](docs/pause-screen.png)
![Goals, Reflections, Settings and setup](docs/app-screens.png)

The look is "sunrise on the trail": a dawn sky with mountain ridges and a
rising sun on the pause, warm paper elsewhere, and one bright colour per goal
(design rules at the top of `ui/theme/Theme.kt`).

GoalGate is built on WordGate's foundation (detection, permissions,
onboarding, cooldown, time check, escalation, widget, Korean support).

## Build and install

```
./gradlew installDebug     # build and install on a phone with USB debugging on
./gradlew test             # run the unit tests and the database update test
```

Needs JDK 17 or newer and Android SDK platform 35. Works on Android 8.0+.
Debug builds are signed with the committed key `app/debug.keystore`, so a new
APK installs over the old one as an update and keeps the user's data.

## The pause, step by step

1. **Your goals.** The goals you wrote, as cards. Tap the one you are working
   on, or "None right now". (With no goals left, this step is skipped.)
2. **The question.** Your goal on its own, exactly as you typed it; the app's
   name as a label; and one fixed question: *Does opening Instagram help this
   goal?* Answers: Yes, I need it for this / Maybe, I'm not sure / No, I'm
   avoiding something or I'm bored. The goal is never put inside the
   question, so any wording works, in English or Korean.
3. **The choice.** A short sentence that fits the answer (Settings > Tone:
   Gentle or Direct) and one of 40 original reflection lines. Then **Close**
   (the solid orange button) or **Continue** (quiet). The 3rd time you go into
   the same app within an hour, Continue waits 5 seconds (10 from the 5th).
   Only earlier Continues count: closing, leaving or a stray pause never
   makes the next wait longer.

Every pause writes one row to the log: app, time, delay, engine, reason
(open or time check), the goal picked, the answer, the line shown, and the
action (Close, Continue, or none).

## Downtime, workday goals and steps

- **Days off** (Settings > Days off): switch GoalGate off on weekends and/or
  public holidays. On those days there are no pauses, no time checks and no
  end-of-break checks, and the Goals tab says "GoalGate is off today" so a
  silent GoalGate does not look broken. This is different from downtime,
  which still pauses. Public holidays use the country chosen under Downtime.
- **"It's my downtime"** is offered on the pause only inside the user's
  scheduled downtime (Settings > Downtime: daily hours, up to 3, can run past
  midnight; weekends; public holidays). With nothing scheduled it is never
  offered. Choose 15, 30 or 60 minutes; Continue opens the app with no wait,
  and GoalGate leaves every chosen app alone for that time. If you are still
  in a chosen app when it ends, one check asks "Keep going, or stop here?".
- **"Take a break"** is offered at all other times: at most **3 a day**, each
  **10, 20 or 30 minutes**. It works like downtime. The row shows how many
  are left ("2 left today"); when all 3 are used it is greyed out and says
  "back tomorrow", until midnight. A break counts once the user continues
  with it (choosing one and tapping Close does not use it). The count is read
  from the log (`breakTimesSince`), so it survives restarts and needs no
  extra storage; limits are `MAX_BREAKS_PER_DAY` and `BREAK_LENGTHS` in
  `data/Schedule.kt`.
- Reflections counts downtime and breaks on their own lines, not as answers.
- **Public holidays** are bundled for South Korea, the US, the UK, Canada,
  Australia and Japan, 2026 to 2030 (`tools/make_holidays.py` regenerates
  them with the open-source `holidays` package; only the dates ship, and
  nothing is downloaded).
- **Workday goals**: each goal is Always or Workday. Workday goals only show
  during the workday set in Settings (days and hours, night shifts allowed),
  never on public holidays.
- **Steps inside goals** (optional, in order, up to 20): the first one not
  checked off is the goal's next step, shown with the goal on the pause,
  the Goals tab, setup, Reflections and the widget. Steps are checked off
  only in the Goals tab (with Undo). No dates, reminders, priorities or
  progress bars: it stays a goal list, not a task manager.

## How detection works

```
 Engine A (UsagePollingService)          Engine B (ForegroundAccessibilityService)
 asks UsageStatsManager every 300 ms     gets a "window changed" event from Android
                \                                   /
                    GateController.onForegroundApp()
                    - did the foreground app change?
                    - is it one of the chosen apps?
                    - is its cooldown over?
                    - is this just a detour back into it?
                                 |
                           PauseActivity
              goals -> question -> Close / Continue
                                 |
                    Room database (trigger_logs, goals)
```

Only the engine selected in Settings acts. **Time check** (Settings, off by
default): after Continue, GoalGate counts how long you stay in that app (5,
15 or 30 minutes) and pauses you again. A break of under a minute carries
on; a minute or more resets the clock (`SessionTimer.kt`, deliberately not a
setting).

**No pause while leaving an app.** While Android switches apps, the app
being closed can show up "in front" for a split second after the home
screen: after Close on the pause, after Home or the back gesture, or just as
a time check or the end of a downtime or break comes due. `SwitchGuard`
flags those moments (an app back within 2 s of being left, or within 3 s of
Close on its pause), and the controller then looks again after 0.8 s and
shows the pause only if the app is really still in front. The time check
and the end-of-downtime check wait 2 s instead, since they are never urgent.
Normal opens are not delayed. `SwitchGuardTest` replays these sequences
through the real controller.

**"Really still in front" asks Android.** The engines only say "X came to the
front", so a stray report from a closing app could be the last word, and the
second look above would believe it (a pause over the home screen, and the
next real open missed). Before any delayed pause, `ForegroundProbe` reads
Android's activity log (usage access, which Engine A needs anyway): if the
app was paused and something else resumed, there is no pause and the stray
report is forgotten. Without usage access it falls back to the last report.
After a restart (an update, or Android stopping GoalGate) the same log tells
the controller which app is in front, so a menu or dialog inside that app is
not taken for a fresh open.

**Detours are not opens.** Sharing a post, picking a photo, granting a
permission, following a link or taking a call briefly puts another app in
front. Back in the app you were allowed in (after Continue, or in a cooldown
or downtime) within a minute, straight from that other app, you carry on
with no new pause and the time check keeps counting. Passing the home
screen, a longer trip, or a pause you never answered still means a pause.
`DetectionLogicTest` covers each of these, plus the escalation count.

**Hourly count fix.** WordGate could count one open twice when the pause
screen was rebuilt (rotation, or Android recreating it): it logged a second
row and then counted its own earlier row plus one. GoalGate reuses the row
already written for an open and counts distinct open times
(`opensThisHour` in `data/Stats.kt`, unit-tested).

## Where things are

| Folder / file | What is in it |
| --- | --- |
| `tools/make_reflections.py` | The 40 reflection lines (English and Korean); run it to rebuild `assets/reflections.json` |
| `app/src/main/res/values/strings.xml` | Every piece of on-screen English text |
| `tools/strings_ko_source.xml` | Korean text; run `python3 tools/make_strings_ko.py` |
| `.../data/` | Room database and migrations, goals rules, reflections, weekly counts |
| `.../detection/` | Both engines, the shared rules, permissions, boot receiver |
| `.../ui/PauseActivity.kt` | The pause |
| `.../ui/GoalsScreen.kt` | Goals tab and the goal editor (also used in setup) |
| `.../ui/ReflectionsScreen.kt` | The last seven days |
| `.../ui/theme/Theme.kt` | Colours, fonts and shapes, with the design rules at the top |
| `.../ui/Ground.kt` | The pine ground with its contour lines |
| `.../ui/Components.kt` | Shared pieces: buttons, cards, labels, the summit mark |

## Screens

- **Goals**: up to 5 goals (60 characters each) with an optional one-line
  "why". Reorder with the arrows, edit or delete, mark achieved (a short,
  calm celebration). Achieved goals move to a list below and can be brought back.
- **Apps**: the apps that start with a pause.
- **Reflections**: the last seven days. How often you answered Yes, Maybe
  and No, one plain sentence ("This week you said No, you were avoiding
  something, 6 times. Most were in the evening."), Close and Continue
  counts, goals picked, and each app's week. No scores, no streaks.
- **Settings**: tone, reflection lines in Korean, cooldown, time check,
  detection engine and its permissions, user guide, about & legal, reset.
- **Widget**: today's goal and a Check in button that opens the Goals tab.

## Database

Room, version 4. `MIGRATION_2_3` adds the `goals` table and the `goalId` and
`answer` columns on `trigger_logs`, and drops WordGate's `question_progress`.
`MIGRATION_3_4` adds each goal's `schedule` (existing goals become "always"),
the `goal_steps` table and `downtimeMinutes` on the log. `MigrationTest`
builds real version 2 and version 3 databases, opens them with the app and
checks every old row survived. Any future schema change needs a new
migration and a test like it.

## Testing the two engines on your phone

1. Finish setup and switch on one or two apps.
2. Open those apps a few dozen times with Engine A selected.
3. In Settings choose Engine B, grant it, and repeat.
4. In Settings, tap the version number 7 times. The debug screen shows the
   trigger count, median delay and 90th-percentile delay per engine.

### Samsung Galaxy notes

- Engine B's switch is greyed out ("Restricted setting") when the app was
  installed from a downloaded APK. Try to switch it on once, then go to
  Settings > Apps > GoalGate > ⋮ > Allow restricted settings. The app shows
  these steps itself.
- Besides turning off battery optimization, add GoalGate to
  Settings > Battery > Background usage limits > Never sleeping apps.

## Languages

Settings > Language: System (follow the phone), English or 한국어. Settings >
Theme: System, Light or Dark. Both apply straight away. The theme is live
Compose state (`AppAppearance`); the language is applied when a screen is
created (`wrapWithLanguage`, in each Activity's `attachBaseContext`), so
the screen restarts once when it changes. This works the same on every
Android version from 8.0 (it does not depend on Android 13's per-app
language, which still works when Language is System). Korean is generated from
`tools/strings_ko_source.xml`, which glues each Korean word with invisible
word joiners so lines only wrap between words. Goals are shown exactly as
the user typed them, in any language.

## Before publishing on Google Play

- Choose the final name (check trademarks for "GoalGate") and package name
  (currently `com.goalgate.app`).
- Put a contact email in `legal_contact` (`res/values/strings.xml`) and in
  `docs/privacy-policy.md`, and host that policy at a public URL.
- Data safety form: no data collected, no data shared.
- The accessibility service needs a Play Console declaration and a video
  showing the in-app disclosure. `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` and
  the `specialUse` foreground service are reviewed too.
- Create a separate release signing key (never commit it).

## Legal and fonts

Settings > Help > About & legal: privacy policy (English and Korean),
open-source licences (`app/src/main/assets/licenses/`), trademarks.
Fonts: Bricolage Grotesque and Figtree, SIL Open Font License 1.1 (`licenses/`).
The reflection lines were written for GoalGate and quote no one.
