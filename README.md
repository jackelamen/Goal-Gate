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

GoalGate started from WordGate's foundation (detection, permissions,
onboarding, widget, Korean support). Its timing rules are its own.

## Build and install

```
./gradlew installDebug     # build and install on a phone with USB debugging on
./gradlew test             # run the unit tests and the database update test
```

Needs JDK 17 or newer and Android SDK platform 35. Works on Android 8.0+.
Debug builds are signed with the committed key `app/debug.keystore`, so a new
APK installs over the old one as an update and keeps the user's data.

## The one rule

A pause appears only when **both** are true:

1. a chosen app has just come to the front, and
2. no time is running for it.

On the pause the user closes the app, or opens it for 5, 15, 30 or 60
minutes. That time is a *pass* (`detection/PassBook.kt`). While it runs,
nothing interrupts: not changing videos, not a trip to another app or the
home screen, not locking the phone. It runs on the clock, like a parking
ticket, so it is always clear when it ends:

- a silent notification counts down, with **End now**;
- the Goals tab shows the same countdown, with the same button;
- when it ends and the user is still in the app, one "time is up" screen
  offers Close, or 5 or 15 minutes more;
- when it ends and they already left, nothing happens. (Coming back within two
  minutes shows the short "time is up" screen instead of the whole pause.)

Breaks and downtime are passes that cover every chosen app. All passes are
saved after every change, so restarting GoalGate or the phone loses nothing.

There is no separate cooldown, session limit or detour rule. GoalGate used to
have five timers that overlapped, and it could pause someone in the middle of
a video when one of them ran out.

## The pause, step by step

1. **Your goals.** Tap the one you are working on, or "None right now". (With
   no goals left, this step is skipped.)
2. **The question.** Your goal exactly as you typed it, and one fixed
   question: *Does opening Instagram help this goal?* Yes / Maybe / No. The
   goal is never put inside the question, so any wording works, in English or
   Korean. With no goal chosen, it asks what you are opening the app for.
3. **The choice.** A short sentence that fits the answer (Settings > The
   pause: Gentle or Direct) and one of 40 original reflection lines. Then
   **Close**, or a length that opens the app in one tap.

**Close** is on every step, and Back goes one step back. *Slow down repeat
opens* (Settings > The pause, off by default) adds a wait of 5 seconds from
the 3rd open of the same app within an hour, 10 from the 5th. Close never waits.

Every pause writes one row to the log: app, time, delay, engine, reason, the
goal picked, the answer, the line shown, the action, and the minutes chosen.

## Downtime, workday goals and steps

- **Days off** (Settings > Days off): switch GoalGate off on weekends and/or
  public holidays. On those days there are no pauses at all, and the Goals tab
  says "GoalGate is off today" so a silent GoalGate does not look broken. This
  is different from downtime, which still pauses. Public holidays use the
  country chosen in Settings > Public holidays.
- **"It's my downtime"** is offered on the pause only inside the user's
  scheduled downtime (Settings > Downtime: daily hours, up to 3, can run past
  midnight; weekends; public holidays). With nothing scheduled it is never
  offered. Tap 15, 30 or 60 minutes and it starts: GoalGate leaves every
  chosen app alone for that time.
- **"Take a break"** is offered at all other times: at most **3 a day**, each
  **10, 20 or 30 minutes**. It works like downtime. The row shows how many
  are left ("2 left today"); when all 3 are used it is greyed out and says
  "back tomorrow", until midnight. A break counts once its length is tapped
  (choosing one and tapping Close does not use it). The count is read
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
                    - is no time running for it?
                    - is today not a day off?
                                 |
                           PauseActivity
              goals -> question -> Close / open for N minutes
                                 |
                    Room database (trigger_logs, goals)
```

Only the engine selected in Settings acts. Engine B reports every new window,
also dialogs and menus, so it only counts windows that are one of the app's
real screens.

**No pause while leaving an app.** While Android switches apps, the app being
closed can show up "in front" for a split second after the home screen.
`SwitchGuard` flags those moments (an app back within 2 s of being left, or
within 3 s of Close), and the controller then looks again after 0.8 s and
shows the pause only if the app is really still in front. "Time is up" waits
2 s, since it is never urgent. Normal opens are not delayed.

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

**Tests.** `DetectionLogicTest` plays whole user days through the real
controller with both engines: 25 minutes of changing videos with a flash of
the home screen each time, leaving and coming back, time running out in and
out of the app, screen off, restarts, breaks. Its random test makes thousands
of random moves and checks the rule itself after each one.

## Where things are

| Folder / file | What is in it |
| --- | --- |
| `tools/make_reflections.py` | The 40 reflection lines (English and Korean); run it to rebuild `assets/reflections.json` |
| `app/src/main/res/values/strings.xml` | Every piece of on-screen English text |
| `tools/strings_ko_source.xml` | Korean text; run `python3 tools/make_strings_ko.py` |
| `.../data/` | Room database and migrations, goals rules, reflections, weekly counts |
| `.../detection/GateController.kt` | The rule: when a pause appears |
| `.../detection/PassBook.kt` | The time that is running, and saving it |
| `.../detection/` | Both engines, permissions, boot receiver, the countdown notification |
| `.../ui/PauseActivity.kt`, `PauseScreen.kt` | The pause: what it does, and how it looks |
| `.../ui/StatusCards.kt` | Goals tab: is GoalGate on, and the countdowns |
| `.../ui/GoalsScreen.kt` | Goals tab and the goal editor (also used in setup) |
| `.../ui/ReflectionsScreen.kt` | The last seven days |
| `.../ui/theme/Theme.kt` | Colours, fonts and shapes, with the design rules at the top |
| `.../ui/Ground.kt` | The pine ground with its contour lines |
| `.../ui/Components.kt` | Shared pieces: buttons, cards, labels, the summit mark |

## Screens

- **Goals**: whether GoalGate is on (or what to fix), any time that is
  running, and up to 5 goals (60 characters each) with an optional one-line
  "why". Reorder with the arrows, edit or delete, mark achieved (a short,
  calm celebration). Achieved goals move to a list below and can be brought back.
- **Apps**: the apps that start with a pause.
- **Reflections**: today and the six days before it. How often you answered
  Yes, Maybe and No, one plain sentence, closed and opened per day, the time
  you gave your apps (chosen, not measured), goals picked, and each app's
  week. No scores, no streaks.
- **Settings**: a short list that shows each current value, with one page per
  topic: the pause, permissions and detection, days off, downtime, workday,
  public holidays, theme and language; then the guide, legal and reset.
- **Widget**: today's goal and a Check in button that opens the Goals tab.

## Database

Room, version 5. `MIGRATION_2_3` adds the `goals` table and the `goalId` and
`answer` columns on `trigger_logs`, and drops WordGate's `question_progress`.
`MIGRATION_3_4` adds each goal's `schedule` (existing goals become "always"),
the `goal_steps` table and `downtimeMinutes` on the log. `MIGRATION_4_5` adds
`passMinutes` (the length chosen). `MigrationTest`
builds real version 2 and version 3 databases, opens them with the app and
checks every old row survived. Any future schema change needs a new
migration and a test like it.

## Testing the two engines on your phone

1. Finish setup and switch on one or two apps.
2. Open those apps a few dozen times with Engine A selected.
3. In Settings > Permissions and detection choose Accessibility (Engine B), grant it, and repeat.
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

Settings > Theme and language: System (follow the phone), English or 한국어;
System, Light or Dark. Both apply straight away. The theme is live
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

Settings > About & legal: privacy policy (English and Korean),
open-source licences (`app/src/main/assets/licenses/`), trademarks.
Fonts: Bricolage Grotesque and Figtree, SIL Open Font License 1.1 (`licenses/`).
The reflection lines were written for GoalGate and quote no one.
