# Architecture

Kept current on purpose: when the model, the persistence or the screen structure changes, this
file changes in the same commit.

## Modules

- `:core-model` — pure Kotlin (`java.time`, kotlinx-serialization), no Android. The domain
  model (`Reminder`, `Trigger`, `Action`, `Status`, `AppSettings`), which circles the place
  watch owes a position (`PlaceGate.kt`) and how they are named (`GeofenceIds`), tag
  normalisation, and — as
  milestones land — the trigger JSON codec, next-fire computation, Home grouping, search and
  validation. Fully unit-tested with JUnit 5.
- `:app` — the Android app: Room + DataStore persistence, the Compose UI, the self-updater.

## Domain model

A `Reminder` is text + tags + a list of `Trigger`s + a set of `Action`s + a `Status`.

A tag is not a record of its own: it is read off the reminders carrying it (`tagsInUse`,
`suggestedTags`), which is why the last reminder to lose one makes it stop existing.
`AppSettings.tagPrefs` (`TagPref`, `Tags.kt`) is the exception, and holds only the two things a
reminder cannot say: which tags lead Home's row (`pinnedFirst`), and a tag written down before
anything wears it (`knownTags`). A pinned tag nothing wears still gets no chip — a filter that
finds nothing is not a filter — but the editor offers it from the moment it exists.

A reminder rings by **rules**: a list of `TriggerRule`, each an event plus the conditions that
have to hold when it happens. `RuleMatch` says how the rules combine — ANY (either of them
rings it, the default) or ALL — and a rule's own conditions always all have to hold (ANDed). That shape — an OR of ANDs — expresses any combination somebody can
reasonably mean and, unlike a free-form tree, can be read off a phone screen: *"al llegar a
casa, y sólo si es entre las 18:00 y las 22:00"*.

**ALL** is the other honest reading of a list of events: not "true at the same instant" (that is
what conditions are for) but *the last of them to happen*. So the ones that already have are
remembered — `Reminder.firedRules`, by index — the scheduler wakes at each pending moment in
turn to write it down (`nextWake`), and only the moment that completes the set rings
(`outcomeOfFiring`). Dealing with the firing clears the set and starts the round again.

**A set can be given a deadline (`Deadline`, 0.83.0).** "Todos" remembers what has happened for
ever and "a la vez" waits for the next opening for ever, and neither could say "and if it has not
all happened by then, forget it". `Reminder.deadline` is that: a **window** of hours of the day
(`Deadline.Window`), under either reading, or a **timer** counted from the first *moment* of the
round (`Deadline.Timer`, under "todos" only — "a la vez" has no first trigger, and a state being
ticked is nothing anybody would call one: a place is ticked the moment the phone is seen inside
it, possibly days early, so only an hour, a date, a countdown or a doorway starts the clock,
`timerExpiry`). One runtime slot, `expiresAt`, is the whole of the bookkeeping: a window's close
on the round's day, written wherever a round starts (the editor's save when the set changed,
"hecho", the lapse itself — `roundExpiry`); a timer's end, written by the `Wait` branch of the
firing; cleared by the ring (`markFired`), because a set that rang is not given up on. **The
round's day is the day of the set's earliest moment**, walked with the window's hours as a fence
on every rule (`windowExpiryOf`): a date trigger's date, the next Friday, tomorrow's 20:00 when
today's has gone — never "the day it was written", which would leave "los viernes, y en casa"
written on a Monday to die on the Monday. The window is then folded into every rule of the round
as a *dated* `TimeWindow` (`deadlineFence`, through `ruleInSet`, which is why it needed almost no
new machinery: the walk, the place gate and the fire-time judgement all read a rule's fences), so
"el 12 a las 19:00, y en casa, de 18 a 22" does not tick the place on the 10th. When the deadline
passes with the set incomplete the round is **let go without a sound** (`Reminder.lapsed`): a
"hecho" nobody tapped — the ticks cleared, the anchor moved to the deadline, DONE unless
something asks it to come back, and the history says "se pasó el plazo" (`FiringKind.LAPSED`).
Anything the person did outranks it (`deadlineOutranked`): a ring waiting for an answer or a
snooze not yet rung means the deadline is dropped, never applied. `deadlineApplies` is the half
of `hasDeadline` a draft can answer, and `warnings` folds the same fence so a rule that cannot
land inside the window is `NeverFires` before anybody waits a day. `DeadlineTest` and
`DeadlineJourneyTest` pin all of it, the second through `Simulation`.

Conditions (`Condition.kt`) are states, asked "were you true at that moment?", which is what
makes them safe to AND with anything: `time_window` (hours + days, crossing midnight allowed),
`date_range` (two days of the calendar, both ends included), `on_days` (the days of the week
alone, which is what `Trigger.Weekday` reads as), `on_month_days`, `moving` and `at_place`. A window also carries an optional **date**, which nobody ever types — the "y
sólo si" sheet offers hours and days — and which exists for one thing: a *dated* rule folded
into its siblings as a state. "El domingo de 20:30 a 22:00, y a la vez en casa" is a state about
one Sunday evening, and folded as hours alone it became every evening: the set rang on the
Friday somebody walked through their own front door, and the circle was paying for a position
every night until it did. It is `@EncodeDefault(NEVER)`, so nothing anybody has typed changes
shape on disk.

**Two of them nothing can answer in advance, and that is the whole of how they are judged**
(`knownInAdvance`): `at_place` and `moving`. The scheduler leaves them out, arms the alarm anyway,
and `ReminderFiring.firstFailing` asks them for real when it goes off — the fences a clock can
settle first, because they cost nothing, and the place watch read only once something actually
needs a position or a speed. That split **was** `it is Condition.AtPlace` (fixed 0.110.0), which
left `moving` among the hours: asked with no fix, and so always true. "Y sólo si voy en coche"
fenced nothing — and at the one gate where the app acts on its own, a place that counts a routine
as done (`TriggerRule.resets`), the fence was inverted end to end, since `speedUnvouched` had
already turned away every fix without a speed: a speed nobody could read stopped the reset, and a
walking pace did not. The gate is pure now and `FiringGateTest` walks it.

The house rule holds either way round it: **what nobody can vouch for holds**, because the failure
somebody notices is the one that never arrives. A speed is asked of the *moment the firing is
about* and not of the hour it arrives, so a nine o'clock the phone slept through and caught up at
noon is a question about nine, and a fix from noon does not answer it.

**And the speed is asked where it is used.** It is a condition like any other and "y sólo si" can
still set it, but the question — how was I travelling when I crossed this line? — is about one
circle, so `LocationSheet` asks it beside the line itself (`SpeedRow`, 0.110.0), under the doorway
reading and gone with it, exactly where the rate to be stayed at already is: both are about the
crossing, and a state has no instant to ask either of. Written from there it lands as a `moving`
condition on that rule and is edited from either screen after. Under the state reading the sheet
does not put the question, so it does not answer it: `commitTrigger` rewrites the fence only for a
doorway (`asked`), and a place read as a state keeps whatever "y sólo si" gave the rule.

**Three answers, because three is what people mean** (`MovingKind`, 0.112.0): *andando*, *en
coche*, *cualquiera*. A floor alone had only two honest readings — moving at all, and moving fast —
and the pair that reads best said something false, since a car clears the walking floor too. So
`Condition.Moving` grew a ceiling (`maxMps`, `@EncodeDefault(NEVER)`): *andando* is the band
`[ON_FOOT_MPS, DRIVING_MPS)`, *en coche* is `[DRIVING_MPS, ∞)`, and *cualquiera* is `[ON_FOOT_MPS, ∞)`
(the walking floor was `WALK_MPS`, 1.5 m/s, until 2026-11-04; fences written with it read as the
new 0.7, `Condition.Moving.floorMps`, see Firing) —
which is exactly what every bare floor already on a phone means, so nothing changes shape or
meaning and there is no migration. `movingOf`/`kind` are the only place the numbers are named, and
both screens plus the card, the sentence and the diagnostics line read them; a line under the
choice says where each band ends, which two words cannot.

**A place is a state, and the doorway is the exception** (`Trigger.Location`). It used to be an
event and only an event — "al llegar" meant a line the phone had to be *seen* going through —
and that one decision spread: a reminder written at home would not ring until you had left and
come back, a set under "todos" could not tick off a place you were already standing in, and the
first fix of a session had to be biased towards silence so it did not invent an arrival. Most of
the time nobody means the doorway; they mean "cuando esté en casa". So `presence`
(`Presence.INSIDE`/`OUTSIDE`) says which side of the line the rule is about and nothing more: it
holds whenever the phone is on that side, whether or not anybody watched it get there. A reminder
that is only "mientras esté en casa", written at home, rings at once. `onCrossing` asks for the
doorway back — "al llegar", "al salir" — and means exactly one thing: **a side nobody has seen
yet does not count as the other side**, which is a single line in `stepPlaceWatch` and was
already there. It also decides which of the two a set folds in (`Trigger.asState`): **a doorway
is a moment, a side of a line is a state.** Read as a state, "al salir del club, y a la vez a
las 13:30" became "estando fuera del club, a las 13:30" — the crossing quietly dropped, the
reminder announcing itself as next, and ringing at half past one for the mere fact of being
somewhere else. As a moment it is two moments beside an hour, which never coincide: nothing is
armed, no circle is watched, and the editor says so. Beside a *window* it is the shape that
sentence was reaching for — the crossing is the moment, the window the state it has to land
in — and the window's own opening rings nothing, with one exception: a doorway with a rate (below) says *at least* so many minutes, so a stay met before the window opens is held and rung at the opening if the phone is still there. Four readings, two questions, and the same four words on every screen
(`placeReading`). **A place being added opens on the doorway** (`LocationSheet`): "al llegar a
casa" is the sentence somebody writes at the moment they reach for a place, and the state
reading is the same switch, one tap away. That is the editor's opening answer and nothing else:
`onCrossing` keeps its `false` on disk, where it is what every place written before the field
existed decodes to.

The on-disk shape did not move: `Presence.INSIDE` is `@SerialName("ENTER")` under the frozen key
`transition`, and `onCrossing` is a new field with a default. **The default is the migration** —
every place written before this reads as a state, which is the reading it almost always meant,
and `ReminderCodecTest` pins both halves. What it costs is stated plainly: somebody's existing
"al llegar a casa", sitting at home, will ring on the next look.

**And a doorway can be asked to be stayed at (0.85.0, `dwellMinutes`).** Crossing a line is the
loudest thing a place can do and the least reliable — walking past a door, a trip to the bins, a
position that wobbles over the line and back are all crossings, and all of them ring. So a
doorway may carry a rate: "al llegar a casa, y cuando lleve diez minutos allí". What is counted
is time on **the side the rule is about** — inside for "al llegar", outside for "al salir", where
it is what tells going out from going out *for the evening* — and the whole of the arithmetic is
in the place watch below. Only a doorway is asked (`Trigger.Location.dwell` reads the field
through `onCrossing`): a side of a line already holds for as long as somebody is on it, and a
state asked to last is the same state, so the editor offers the switch under the doorway reading
and nowhere else. `dwellMinutes` is `@EncodeDefault(NEVER)`, so no place already on a phone
changes shape on disk over a field it does not use, and a build older than this one meets an
unknown key, ignores it and rings at the line — erring towards ringing, which is the right way
round. `MIN_DWELL_MINUTES`/`MAX_DWELL_MINUTES` are 5 and 90, and the ninety is not taste: a count
runs for its rate plus a third of it in tolerance, and ninety plus thirty is exactly the two
hours the watch gives up at (`PlaceWatchPolicy.DWELL_CEILING`).

Triggers (`core-model/.../Trigger.kt`), with their frozen JSON discriminators:

| Kind (UI tile)        | Stored as                          | `type`         |
|-----------------------|------------------------------------|----------------|
| Date                  | `AtDateTime(at: LocalDateTime)`    | `at_date_time` |
| Date (no hour chosen) | `DayRandom(date, window?)` — the stretch it opens with: the one it was given, or that day's waking hours | `day_random` |
| Date range            | `DateRange(from, to)` — a stretch of the calendar, both ends included | `date_range` |
| Time of day           | `TimeOfDay(time, days)` — an hour, on the days it counts | `time_of_day` |
| Day of the week       | `Weekday(days)` — the days alone, a state for the whole of one | `weekday` |
| Countdown             | `Countdown(minutes, startedAt?)`   | `countdown`    |
| Interval              | `Interval(from, to, days)` — a stretch of the day | `interval` |
| Place                 | `Location(lat, lng, radiusM, INSIDE/OUTSIDE, label, onCrossing, dwellMinutes?)` | `location` |
| Random                | `Random(timesPer, DAY/WEEK, from, to, days)` | `random` |
| *(not a tile)* Calendar | `Repeat(startsOn, every, unit, time?, days, monthly?, ends)` | `repeat` |
| *(read only)* Date only | `OnDate(date)` — rings at the default time (a setting) | `on_date` |
| *(read only)* Time that repeats | `AtTime(time, days)`     | `at_time`      |

The last three are written by no version of the app as a *rule*. A date is one tile now, with an
hour in it or with the day's own hours behind it; a weekly time is the `WEEK` case of `Repeat`;
and `Repeat` itself is no longer a way of starting at all — it is the calendar inside
`Recurrence.Calendar`, reached from "Vuelve". All three still decode and still mean exactly what
they meant, because the discriminators are frozen and somebody's phone is full of them.
`foldRepeats` (`LegacyRepeats.kt`) turns a stored `Repeat`/`AtTime` rule into the calendar it
always was on the way in — see **Persistence** below.

A `Repeat` is a sequence of *blocks* — days, weeks, months or years, `every` apart, counted
from the block `startsOn` falls in — and each block yields the dates it names (`Repeats.kt`).
Blocks and not occurrences, so "every two weeks on Monday and Thursday" is two rings a
fortnight rather than a series that drifts a week every time it rings twice. Nothing ever
skips a block: a monthly "day 31" rings on the 28th in February, a yearly 29 February rings on
the 28th, and the ordinals stop at *fourth* and *last* — which is what makes the count behind
`RepeatEnd.After` exact, and what stops a reminder from silently missing a month. **A year takes
the same `monthly` rule a month does**, its month coming from `startsOn`: "el primer miércoles
de mayo" is a yearly, and every other way of saying it is arithmetic on a date that moves — the
first Wednesday of May is the 6th in 2026 and the 5th in 2027. With nothing set the rule is the
day `startsOn` falls on, which is what plain year arithmetic gave and keeps 29 February right.

**The hours somebody is up** (`Awake.kt`). A trigger with no `time` rings when that day's waking
window opens, rather than at some hour of the twenty-four. `AwakeHours` holds two
pairs — weekday and weekend — and `AppSettings.weekendDay`/`weekendTime` and
`weekendEndDay`/`weekendEndTime` say where the weekend span begins and ends, so the two ends of
a day are asked separately: a Friday gets up for work and goes to bed at the weekend, and a
Sunday keeps the lie-in and loses the late night. `DayShape` is that read-only view of the
settings, threaded through `nextFire`/`nextWake`/`nextFireOfRule`, and a change to it re-arms
everything (`RwilcoApplication`) because it moves real armed moments. The moment itself is
`openingOf`, the first minute of the stretch, so the screen and the scheduler agree without
storing anything. An explicit `time` ignores all of it.

**A day with no hour is a stretch, not a lottery** (`openingOf`). It used to be a moment drawn
from the waking hours by (reminder, day), and that reading only ever survived while the shape
depended on nothing else: the moment it sat in a set beside a place, the draw had to be rewritten
into the window's *opening* or the ring would land at 15:37 while the other half was false. Two
readings of one control, and which one you got depended on what else was on the card — so the
opening is the only reading now. "El jueves, me da igual la hora" rings when Thursday's waking
hours start and goes on being true all day, which is exactly what `Trigger.Interval` has always
been, one unit up. Two reminders on the same stretch therefore ring together, which is the
visible cost and the honest one: chance is a thing to ask for on purpose, and `Trigger.Random` is
the tile that asks for it.

**The opening is moved inside the fences, never judged against them afterwards.** A rule's "y
sólo si" hour windows (`TriggerRule.windows()`), a calendar's own fences **and a window's own**
(0.109.0, `nextInterval`) reach `openingOf`,
which walks to the first minute they all allow. A door that opened at eight for a rule saying
"sólo de 16 a 17" was a moment the fence rejected, so the rule answered *never*: "el jueves a
cualquier hora, y sólo si es entre las 16 y las 17" opens at 16:00, and "el primer viernes de
cada mes, sólo de 16 a 17" with no hour rings that Friday rather than about once a year. When no
minute of the stretch clears the fences the plain opening comes back for the walk to reject,
which is what a fence naming *other days* ("sólo los lunes") has to do to a daily calendar. The
`Trigger.Interval` was the shape this had never been done to: its opening was taken bare,
so "de 09:00 a 11:00, y sólo si es de 10:00 a 12:00" offered nine, was refused by its own fence,
offered the next day's nine, and after `MAX_CANDIDATES` of that answered *never* — a range with
any hours on it was silently a reminder that could not ring, said so in the editor, and the same
silence reached every "a la vez" holding two ranges, since the fold makes each one the other's
fence. It rings at ten. With no fences the walk is what it always was, minute for minute
(`IntervalFenceTest`). The
random tile (`Trigger.Random`) is drawn inside them too (`RandomDraw.draws` takes the rule's
windows): the minutes each day allows are listed first and the draw is one of those, so "una
vez a la semana al azar, y sólo los sábados" is drawn on a Saturday rather than drawn over the
week and thrown away six times in seven — which waited seven weeks on average and could be
called *never* by the walk. A dated window folded in under "a la vez" names the one period
worth drawing. With no fence every call on the generator is the one it always was, so nothing
without a fence moved. Its window may end before it
starts, and then it crosses midnight like every other window in the model (`windowMinutes`):
"de 22 a 2" is an evening, and its small-hours draws belong to the day the window opened on,
which is the day its `days` are judged by.

**A day written while it is under way starts from what is left of it** (`settleDays`, beside
`startCountdowns` and applied at the same two saves). "Hoy, me da igual la hora" saved at five in
the afternoon has an opening — eight in the morning — that has already gone, so the reminder was
born overdue and never rang. The window is narrowed to the next whole minute → the day's end, so
it opens at 17:04 and rings within the minute, which is what "en cuanto estemos en ese día" says.
`warnings` runs the same narrowing, so what the editor says and what is saved agree. Both
`toReminder`s take a `zone` for it — required, so no save can bypass it. A day still open past
midnight — the small hours of a Saturday belong to a Friday's waking window — is laid on the
day it is now: a window on the Friday cannot start on the Saturday, and left as written the
reminder was born overdue for a stretch the same trigger read as *open* when asked as a state.

**Three answers to "when in the day", not two** (`DayWindow`). Between an hour somebody picked
and the whole of the day they are up for sits a stretch they named: "a la hora de comer". Both
shapes that leave the hour to the day carry an optional one — `Trigger.DayRandom` (the date
tile) and `Trigger.Repeat` (the calendar behind "Vuelve") — and it is only ever read when there
is no `time`, because an hour somebody typed is not a thing anything else may argue with. A
named stretch is the same `openingOf` over a narrower window. `SavedWindow` in the settings is a
name over two times, offered as chips wherever a stretch is asked for (the date tile, the
calendar, the window trigger) and never referenced: what a trigger keeps is the two times, so
renaming or deleting one never reaches back into a reminder — the same rule a place follows.
The fields are always there under the chips, so a stretch nobody has named is one tap further
and not a trip to the settings.

**And the calendar opens on whatever the rules already answered** (`DayTiming`, `dayTimingOf`).
"El 26 a las 20:00, y vuelve cada mes" is one sentence, and asking for 20:00 twice — once in the
trigger, once in "Vuelve", three rows apart — is asking somebody to notice the second control
exists and then to agree with themselves. The first rule that says anything about the time of
day seeds the calendar sheet: an hour, a stretch, or "me da igual". The first and not a vote,
because a reminder with two clocks in it has no single answer; nothing is stored, because every
trigger already carries its own; and only for a calendar that does not exist yet, because an
answer somebody has given is not something a trigger may reach back and change. A countdown, a
place, a random window and a date range say nothing here, and neither does `OnDate`, whose hour
is the settings' rather than one anybody typed.

**A stretch of the calendar is a stretch of a day, one unit up** (`Trigger.DateRange`). Some
things are true for a while: "renovar el abono" is not a Tuesday, it is the fortnight the window
is open, and writing it as a date meant picking a day out of that fortnight and hoping. It names
no hour on purpose — the sheet offers none — so it rings at `defaultTime` on `from` and is a
state (`Condition.DateRange`) for every day through to `to` inclusive, both ends counted. The
state is the half that does the work: "al llegar a casa, y a la vez entre el 1 y el 15" is the
sentence it exists to make writable. It rings on `from` and on each later day it is still open,
until somebody deals with it — the same thing `Trigger.Interval` does with a stretch of the day,
one unit up, and what stops a range written at six in the evening from being a reminder that
never rings. Bounded by the range and spent on the first "hecho", so it is not the open-ended
repeat that "Vuelve" alone is allowed to say.

**And an hour is the point that stretch is made of** (`Trigger.TimeOfDay`). "A las 09:00, y a la
vez entre el 1 y el 15" and "a las 09:00, y a la vez en casa" are sentences nothing else could
write: a date names one day, a window has to be given a width it does not have, and a calendar in
"Vuelve" cannot sit in a set at all. So the tile exists to be the *moment* of a set, with
everything else the state it has to land inside — which is the shape "a la vez" was built around.
Alone it is the next such time on a day it allows, and again on the next one if nobody deals with
it, exactly as `Trigger.Interval` behaves. It is **not** `Trigger.AtTime`, which is the same two
fields: that one is the retired "una hora que se repite" tile, a rule holding one is folded into
the calendar it always was (`foldRepeats`), and reviving it would resurrect every repeat that
move retired. An unbounded "todos los días a las nueve" is still `Recurrence.Calendar`'s to say —
a calendar names dates, carries a start and an end, and answers "¿y vuelve?".

**And the days are the other half of that hour** (`Trigger.Weekday`). `TimeOfDay` welds an hour
to the days it counts on, and the weld was the problem: "los viernes a las 14:00" is two answers
to two questions, and one control for both meant somebody who only wanted the first had to invent
an hour to say it with, and somebody changing their mind about the hour had to go looking for it
inside a day picker. Two triggers joined by "a la vez" say it once and read back as what was
meant. It is a **state** — true for the whole of an allowed day, `Condition.OnDays` — so in a set
it is the day everything else has to land inside, and `SpanLandingJourneyTest` pins that the two
spellings ring on the same dates, round for round. Alone it rings at the opening of that day's
waking hours, exactly as a date with no hour does (`openingOf`, so an hour fence moves the
opening rather than killing it). Empty days is `DAYS_EMPTY` and not "every day", unlike every
other tile that carries days: here the days *are* the trigger, and the sheet's confirm button
stays out of reach until one is marked.

**A second trigger means "a la vez"** (`EditorUiState.commitTrigger`). Somebody writing one
"cuándo" and then another almost always means one arrangement with two halves; read as
"cualquiera" it was two arrangements, and the reminder went off twice. The exception is the one
shape where "a la vez" means silence: two triggers that are each true at an instant never
coincide (`momentsCannotCoincide`), so a pair of moments — "a las 09:00" beside "a las 21:00",
or beside a doorway — keeps "cualquiera". The editor warns about that set, and a default whose
warning is load-bearing is a bad default. Only on the *second* rule, and only while the choice
is still the untouched `ANY`. **And the same argument one step further** (0.109.0,
`silentTogether`): a pair that is not two moments and still cannot coincide — two stretches with
no hour in common, a stretch and an hour outside it — was the same silence with the same warning
holding it up. The chosen `TOGETHER` is now put to `warnings()` under that very reading, which
is the walk that would have drawn the warning, and falls back to `ANY` when it answers
`NeverFires`, `NeverCompletes` or `MomentsCannotCoincide`. It needs a clock, so `commitTrigger`
takes one; without it the old answer stands, deliberately — this is a better default, not a new
rule.

**A favourite is always one of the tiles** (`kindsOrdered`). `AppSettings.defaultTriggerKind` is
stored by name and outlives the tile it names, so it is read through `offered()` both in
`SettingsStore`'s decode — the repo's usual place for a shape that moved — and in the ordering
itself, which is the function that breaks without it: the favourite went on the top of the list
and was subtracted from nothing, so one outside the list came out as an *extra* row. It was a
phantom from the day `DATE_TIME` was retired; renaming the date tile "Fecha y hora" is only what
made it visible, as a row word for word identical to the one under it, badged "el que sueles
usar" and opening the same sheet.

**A set no longer rewrites a rule, because there is nothing left to rewrite** (`Reminder.ruleInSet`).
This is where `Trigger.whenCombined` used to live: a window meant a draw on its own and its own
opening in company, so a combining set had to swap one for the other. With the opening as the
only reading, a rule in a set is the rule as written and `ruleInSet` has one job left — under
TOGETHER, folding every *other* rule into it as a condition (`asState`), so the ring lands the
instant the whole set is true. It is the one funnel for "the rule as its own set makes it", and
`warnings` folds the same way and in the same order. Under ALL and ANY a rule now comes back
untouched. `DayWindowTest` holds it: the same trigger, the same moment, alone and in company.

**A state beside a place is the place's hours, not a moment of its own** (`nextFire`). Under "a
la vez", a `Scheduled` whose trigger is a state is dropped from the running for what to show,
and the place is the answer: its opening only rings if the phone is already there, so Home
counting down to it is a clock on a reminder that rings on arrival. It is still armed
(`nextWake`), for the morning somebody is there already. Written for `Trigger.Interval` and now
asked of every state (`isMoment`), because a day with no hour and a stretch of the calendar are
openings in exactly the same way — and a day that reached here as its own *rewritten* opening
used to slip through as a plain moment.

Wall-clock values are stored without a zone; the zone is applied when the next fire is computed.
A countdown stores the **length**, not the moment: `startedAt` is stamped by `startCountdowns`
where a reminder is written (the editor's save, or straight from a preset) and stripped by
`clearCountdowns` where a preset is, so a shape holds "half an hour" rather than one particular
half hour. Null reads as "from now", which is what the editor shows while one is being written, and `countdownOf` is what keeps a length nobody changed from becoming a *new* timer at the next save.
Reminders written before this hold their countdown as the `AtDateTime` it once produced, which
is what it always was.

`nextFireOfRule` walks a rule's candidate moments until its conditions hold. A walk that keeps
failing stops at a **horizon** (`SEARCH_HORIZON`, five years) so a rule that can never be
satisfied ("a las 09:00, y sólo si es entre las 18:00 y las 22:00") answers *never* instead of
looping; a candidate that holds is the answer wherever it lies. It used to stop after
sixty-four *candidates*, which for a daily moment is nine weeks: "a las nueve, sólo del 1 al 15
de agosto" written in April was called never — by the editor, the scheduler and the net alike.
A stretch of the calendar (`Condition.DateRange`) still ahead is not walked up to a day at a
time either: nothing before its first day can clear it, so the walk jumps to its eve
(`skipTo`), and one already behind never holds again and is not walked at all (`overFor`). `Simulation` (a test harness beside `Fixtures`) is a phone
in memory — the row, the alarm, the person answering, a phone switched off — driven exactly as
`ReminderScheduler`/`ReminderFiring` drive the real one, so `FiringAuditTest` and
`SnoozeJourneyTest` can wind a shape through a year of alarms and say of every ring when and
why; a scenario that fails there is a finding about the model, not about the test.

`nextFire(reminder, now, zone, defaultTime)` (`NextFire.kt`) picks, under ANY, the earliest
definite moment (`Scheduled`), else the earliest random draw (`Sometime`, shown as a window),
else a place (`WhenAt`); under ALL it answers with the *last* of the pending ones, or with the
place when one is among them, because then there is no date to give. `nextWake` is the other
question — what the alarm is set for — and is always the earliest pending moment.
**The hero is picked by `nextWake`, not by `nextFire`** (`heroOf`): the soonest thing that *can*
happen rather than the soonest thing with a date on it. On a phone whose reminders are mostly
places almost nothing has a date, and a single appointment five months out was winning the top
of the screen — counting down 138 days — while five others were going to ring that evening. A
place with hours on it has a floor (it cannot ring before its window opens, which is exactly
what the alarm is set for) and says so: *como pronto*. A bare place has no floor and stays in
"cuando ocurra"; a random draw is never lifted out, because a random reminder that announces
its time is not random; and nothing past `HERO_HORIZON` (a week) is lifted at all.
`groupForHome` (`HomeSections.kt`) lifts that hero out and
files the rest under Overdue / Today / Tomorrow / This week (rolling 7 days) / Later / Whenever /
Paused. **A snooze is said on the card, not only on the hero**: the hero has always worn it in
its own words (*pospuesto hasta*), and everywhere else the rows went on describing the rule, so
a fortnightly reminder put off for two hours read as a fortnight away — one card telling
somebody the opposite of what would happen. `ReminderCardUi.snoozedUntil` carries it and
`SnoozedRow` says it, above the rules it outranks. Random moments come from `RandomDraw.kt`: SplitMix64 seeded by (reminder id, period
index), pinned by golden values in its test.

Dealing with a firing (`statusAfterDismissal`) finishes a reminder unless its `Recurrence` says
otherwise — `None` by default, because "hecho" means finished and a place can always come round
again. `Recurrence.kt` is the whole vocabulary, and it is **the only place in the app where
anything repeats**:

- `Calendar(repeat, conditions)` — the dates a series names, with an hour in them and an end.
  The shape is `Trigger.Repeat` itself, carried rather than copied: it is what every phone
  already holds on disk, its discriminators are frozen, and a second copy of the same seven
  fields is a second place for the arithmetic to disagree. `conditions` are the "y sólo si"
  fences the rule it used to be could carry.
- `After(amount, unit, from, hour, landing)` — a span counted from something that happened. Hours are
  exact; days, weeks, months and years land on an hour of the day and never before the span is
  up. **Which hour is a question too** (`RecurrenceHour`): the hour the day starts at
  (`AppSettings.dayStart`, the default and what every reminder written before the field means),
  **the same hour** as the moment it is counted from — a reminder answered at bedtime every
  night wants to come back at bedtime, not at nine — or **one of its own**. Only read where the
  recurrence's moment is the ring: with rules that name an hour the span says which *day* and
  they say when in it (`restUntil`: the rest ends at that day's midnight), which the editor says
  out loud rather than offering a control that decides nothing. **A rule names an hour when its
  trigger does or a "y sólo si" window on it does** (`TriggerRule.namesAnHour`, 0.208.0): "al
  llegar al trabajo, y sólo si es de 8 a 11" asked only the trigger, a place names none, and the
  rest ended at the day's start — or, under "a la misma hora", at the hour of the last "hecho" —
  standing in front of the very window it was handing back. **And a window still open at that
  midnight is the night that was dealt with** (`pastLastNight`): "en casa, de 22 a 2" rests until
  two, not until twelve, or it rang again ten minutes after the "hecho".

  **And which *day*, when the rules only allow some of them** (`SpanLanding`). "Los viernes a las
  14:00, y vuelve cada 30 días": thirty days after a Friday is a Sunday, and there are three
  honest readings of what happens then — the app used to pick one silently. `NEXT` waits for the
  first Friday on or after the span, which is what it has always done, stays the default so
  nothing already written moves, and turns thirty days into thirty-five every round. `NEAREST`
  takes the allowed day closest to the span, before it or after it (ties go forward), which is
  the only reading that can land a rest *earlier* than the span it counts — so it is applied in
  `restUntil` rather than left to the rules' own walk, which only ever looks forward. `EXACT`
  rings the span's own moment and takes the rules out of the loop entirely, place rules included;
  `nextFire`/`nextWake` answer with `recurrenceMoment` the moment there is a rest — and so do
  the watch, the fences and the firing, through `Reminder.spanHasTakenOver`. That predicate is
  said without a clock on purpose (`geofenceChoices` has none) and it is the whole of what
  "takes the rules out of the loop" means: a clock rule is safe because nothing arms one again,
  but a place has no armed moment by design, so without asking at all three doors its circle
  went on ringing the reminder once a round for ever. A place a *snooze* is waiting at outranks
  it, as it outranks the rules themselves. The days come
  from `Reminder.daysNamedByRules` — the union across the rules *and* their fences, because under
  "a la vez" the rule that carries the days is not the rule that rings. Asked in "Vuelve" only
  where it means anything (a span, not in hours, and rules that name days), and picking `EXACT`
  hands the recurrence the hour the rules were naming, or the reminder would quietly start
  ringing at breakfast.
- `Since(amount, unit, hour, startsAt)` — **a routine** (0.95.0, `Routines.kt`): a count of time
  since the last time something was done. "Mover el coche cada 21 días" is not an appointment and
  not a series; what matters is how long it has been, and the only thing that resets that is
  doing it.
  `Reminder.isRoutine` is exactly this predicate, and everything a routine does follows from the
  one reading: the span is **always the ring**, counted from `lastDealtAt ?: routineStart()`
  (`routineAnchor`, `routineDeadline`); **"hecho" is now** (or, asked for, the deadline:
  "lo hice a su hora", `doneOnTimeAt`, 0.157.0), never "the one that was coming"
  (`momentDealtWith` answers null, and `recurrenceAnchor` ignores a `dealtThrough` left behind
  by an `After` edited into a `Since`); and **the rules never ring and never rest** —
  `nextFire`/`nextWake` answer with the deadline before `restUntil` is even asked, `restUntil`
  is null, and `ReminderFiring.fire` (and `Simulation.fire`) drop a rule's moment for a routine
  the way they drop one under `spanHasTakenOver`. A rule under a routine is a *question* — "¿lo
  has hecho?" — on an alarm of its own, or a place that counts as having done it (`Prompt.kt`,
  `Reminder.askedAt`, `TriggerRule.resets`; see **Firing**). `ringCadence` measures a routine by its span on purpose: through the fresh-copy path the
  cadence came out as zero and the net switched itself off for the one reminder that most
  needs one. **"Sí"/"No"** is the row's state (`routineDone`: the deadline is still ahead), and
  it is never `Status.DONE` — a routine is done *for now*. Home lists no routine
  (`groupForHome`, `tagsInUse` leave them out — a tag only routines wear would be a chip that
  finds nothing on Home); it keeps one line about the overdue ones (`overdueRoutines`) and the
  routines screen has the rest (`routinesFor`: what is owed first, longest-waiting on top, then
  the rest and the ones put off by how soon, paused last; `routineFilters`: "vencidas", "en
  pausa" and "aún no empieza" while any is each, then the routines' own tags).
  **Owed is one predicate** (0.107.0, `routineOwed`): active, span up, and *not put off* — a
  snooze to a clock still ahead or to a place is an answer given (`routinePutOff`), so Home's
  line, the launcher and the "vencidas" chip leave a put-off routine alone while its row says
  "pospuesta" and carries the `SnoozedRow`. `nextDueRoutine` is the one whose plazo runs out
  soonest, for Home's door to name when nothing is owed.
  **Where the count starts is asked** (0.104.0): `startsAt` is the moment somebody named and
  null is the day it was written, which is what every routine already on a phone says — written
  only when it is set (`@EncodeDefault(NEVER)`), so nothing on disk changes shape. `routineStart`
  is the pair of them, `routineWaitingToStart` is a count that has not begun (nothing is owed,
  and the routines screen says "empieza el martes" rather than counting time that has not
  passed), and `recurrenceMoment` reads the anchor through `routineAnchor` so the deadline is a
  span past the start.
  **The editor is a routine's own form** (0.104.0): "Nueva rutina"/"Editar rutina" over it
  (`editor_title_new_routine`), a "Cuándo empieza" card that is `startsAt` and reads the plazo
  back under it (`RoutineStartSection`, the same `FutureMomentSheet` "posponer a una fecha"
  uses), "Cada cuánto" instead of "Vuelve" and **only the plazo** on it — the spans, "otro
  plazo" and the hour, with "no repetir", "días concretos", "lo decide el azar" and the "desde
  la última vez" chip all gone, because each of the first three would stop it being a routine
  and the last two were the same answer twice (`withSpanOf` turned the `After` "cada cierto
  tiempo" built straight back into this `Since`) — "Y además" instead of "Cuándo", offering the
  three kinds a question can be asked at (`ROUTINE_KINDS`: place, time of day, weekday, with
  hints that say what they do under a routine) and no quick row of moments, and no set reading
  and no deadline (forced `ANY`, `EditorState.setRecurrence`). A place under a routine is
  **written as it is read**: a doorway ("al salir del garaje") or a state ("mientras esté en el
  garaje"), the same choice every other place rule has — the coercion to a doorway
  (`asDoorway`, `LocationSheet(doorwayOnly)`) is gone, because "ya estás allí" is exactly the
  case where nobody is ever seen crossing the line and the question was lost for good.
  `sameSpanAs`/`withSpanOf` treat a routine's
  span as a span, so the "cada semana" button lights up for a weekly routine and picking a
  span on a routine keeps it a routine (and keeps its start).
  **The start takes either side of now** (0.106.0): "la última vez fue el lunes" is the same
  anchor as "empieza el 1 de octubre", so `MomentSheet(allowPast)` (the sheet "posponer a una
  fecha" uses, which keeps refusing the past) serves both, and the sentence over "Guardar" says
  which (`SentencePart.Start`).
  **A pause freezes the count** (0.106.0, the owner's call): `pausedAt` (Room v14) is written
  on pause and read as the clock the count is judged against (`routineClock`, `routineDone`,
  the row's "hace" and track), so nothing is owed while it rests; lifting it moves the count on
  by exactly the time it rested and clears the column in one statement — the count continues
  where it stopped, and does not ring the second the pause is lifted.
  **Which slot the rest moves depends on what the routine counts from** (0.110.0). Done at least
  once, it is `lastDealtAt = routineAnchorAfterPause(now)` (`ReminderDao.resumeRoutine`). Never
  done, the count runs from the routine's own start, and that is what moves:
  `recurrence = recurrenceAfterPause(now)` (`ReminderDao.resumeRoutineStart`), with `lastDealtAt`
  left alone. Writing the anchor into `lastDealtAt` there was a **"hecho" nobody gave**, and what
  it cost was everything hung off "never done": `routineWaitingToStart` wants that column null, so
  "aún no empieza" went for good and — with a start still ahead — the row was left counting from an
  anchor in the future; and `promptQuietUntil` went from null to a tenth of the span, holding the
  routine's questions quiet over a "hecho" that never happened.
  **A "hecho" leaves a pause standing** (0.172.0). `statusAfterDismissal` answers PAUSED for a
  paused row that is not finished — a card left in the shade from before the pause, or a swipe on
  the paused card. It used to answer ACTIVE with `pausedAt` still set: the reminder rang again, a
  routine's count stayed frozen for good, a contact left the queue for good. A "hecho" given during
  the pause starts the count there, so the clock freezes at the later of the two
  (`routineClock`) and the resume adds only the rest after it (`routineAnchorAfterPause`) —
  the whole pause on top put the anchor in the future. And pausing from Home or Routines takes the
  reminder's cards and its repeating sound down (`ReminderFiring.paused`). Two guards for rows that arrive by other roads (a vault, a preset
  shaped before): `foldRepeats` never touches a `Since`, and `hasDeadline` is false on one
  (a lapse would have written a silent "hecho"). And the edit that *makes* a routine sheds the
  old ring (`becomesRoutine`, `EditorViewModel.save`): a routine's first deadline can be older
  than the reminder's last ring, and `recurrenceMoment` spends a moment at or before it — the
  routine never armed, never asked, and the net had already said its word. `AppSettings.routineActions` is what a blank routine's
  deadline does, beside `defaultActions`. `RoutinesTest` pins all of it, a year of the car
  through `Simulation` included.
  **A contact — "keep in touch" — is a routine that belongs to somebody** (0.117.0, reworked in
  0.118.0; `Contacts.kt`): the same `Since` count wearing a `contactKind` (Room v15, WORK or
  PERSONAL) and a `contactCloseness` (Room v16, CLOSE or DISTANT; null, read as close, on a 0.117.0
  contact). `Reminder.isContact` is the predicate, and three things about it are its own.
  **Nothing else triggers it** — only its cadence; the form drops "Y además" and the actions card
  outright, because asking "¿has llamado a tu madre?" at the door of the supermarket is not the
  shape of this, and how it is told is not a preference inside the feature but the feature itself
  (`CONTACT_PLAN`, fixed in `ReminderFiring.fire` rather than read from the row, so a vault row
  carrying `FULL_SCREEN` still cannot take the screen). Everywhere it is asked about it reads
  «¿Has llamado a Ana?», never «¿He hecho «Ana»?».
  **Its cadence, days and window come from Settings, and follow them** — one `ContactSchedule`
  per kind (`AppSettings.workContacts`/`personalContacts`: days, a `DayWindow`, months for close
  and for sporadic; Wednesdays 9–12 at 3/5 months and Fridays–Saturdays 17–19 at 2/5 by default),
  reaching **the contacts already written too, except what was set by hand on one**. Days and
  window are nullable overrides on the row (`contactDays`, `contactWindow`), read through at draw
  time. The cadence lives in the recurrence, where everything that reads a routine's span already
  looks, so a change in Settings is *carried into the rows*: `contactsOutOfStep` finds the
  contacts with `contactCadenceByHand` false whose months no longer match, and a collector in
  `RwilcoApplication` writes their recurrence alone (`ReminderDao.setFollowedCadence`, guarded by
  the flag, so neither a ring written in between nor a cadence set by hand meanwhile is put back).
  The editor sets the flag on any change of how often, and "Volver a Ajustes" clears it.
  Creating a contact asks for the name alone (0.119.0) — kind and closeness were answered in the
  chooser and Settings answer the rest — and the sections it is changed by hand with appear once
  it is opened again.
  **And it is told at a drawn moment, one of each kind a day at most** (`contactQueue`). Walked a
  day at a time: for each kind not yet told about that day, every window its contacts use gets a
  moment drawn inside it (seeded by kind, window and day, so it holds still across passes), and
  at the first moment where a contact is due and its own window holds the moment, the best of
  them is that kind's turn — the close before the sporadic, then the one told about longest ago
  (`lastFiredAt`, or its anchor when never told), then chance seeded by id and day. When both
  kinds' turns fall in coinciding windows, the earlier moment goes to whoever ranks first,
  personal before work at equal closeness (`inOwnersOrder`): one of each, in the owner's order.
  **"Due" is itself shaken** (`contactDeadline`, 0.120.0, the owner's choice): a contact never
  spoken to (`lastDealtAt` null) is due anywhere inside its first cadence, drawn from its id —
  contacts get typed in bursts, and half an address book counted from one evening would come due
  on one day and be told about a turn at a time for months — and once spoken to, the cadence
  give or take `CONTACT_JITTER_PERCENT` (10), drawn from the id and the day of the last "hablado",
  so it holds for the round and is drawn afresh by the next. The plain `routineDeadline` is left
  as it is; the draw reads the shaken one, and so does a contact's row when it has no turn.
  **The queue is worked out and never written down.** It is a function of the whole set, so a
  stored answer would be a second truth to keep in step with "hablado"; `nextFire`/`nextWake`
  answer **null** for a contact on purpose and the two callers that hold the list ask for it —
  `ReminderScheduler.rearmAll` and `buildRoutinesState`. Every turn is **strictly ahead of now**,
  and a kind that already rang today (`lastFiredAt` on today's date) has no turn left today:
  without both, marking one contact done at ten past nine hands the next one what is left of the
  morning. Past the first turn the walk assumes each telling is answered; every ring re-arms from
  the rows as they are. A telling nobody answered keeps its contact out of the draw until the
  start of the day a week later; "Posponer 1 semana" (`contactPutOffUntil`,
  `AlertActionReceiver.ACTION_PUT_OFF_WEEK`) writes that same moment as a snooze, which also
  silences the net. `ReminderFiring.fire` drops a second contact of a kind on a day one already
  rang — only a catch-up after the phone was off across two turns can get there.
  **The safety net's word about a contact is its own** (`netDue`'s first branch): the next day at
  the same wall-clock time (`contactNetAt`), about a telling nobody answered, never after a
  put-off, on the contact's own mute card under "ICYMI:" posted over the telling rather than
  beside it, and not counted against the day's budget. None of the generic reasoning fits — a
  contact has no rhythm of rings, and "never rang" is what every contact is until its turn, which
  in 0.117.0 put a card in the shade the day after every contact was written.
  Home shows a contact only once `contactOwed` — `awaitingAnswer`, with no put-off since the
  telling — so somebody waiting their turn is invisible there rather than red, and
  `overdueRoutines`/`nextDueRoutine` exclude contacts for the same reason.
  **And since 0.123.0 the routines screen reads the same way** (`listedAsOwed`): its "vencidas"
  chip, its filter and its order all used to ask the *plazo*, which for a contact is not what its
  own row shows — one written months ago sorted to the top as overdue while its card read "Sí",
  and the chip could offer a list made entirely of contacts saying yes. One predicate now answers
  all three. **The order is the turn each row shows** (`routinesFor(turns = …)`, handed the queue
  `buildRoutinesState` already computes for the rows); a contact with no turn inside the year
  sorts to the back of its group rather than the front of it. **The turn is said as a day** —
  «le toca el viernes por la tarde» (`turnPhrase`, `dayPartOf` in `DayTiming.kt`): the weekday
  inside the week, the date past it, because a turn months out has no weekday anybody can plan
  by, and a countdown ("en 6 d") is a number somebody has to turn into a plan for themselves.
  **And Settings says when there are more people than turns** (`contactLoad`, `contactWarning`,
  pure): capacity is days a week × 52 — the draw tells about one person of a kind a day, on that
  kind's days — and demand is the sum of one over each contact's own cadence, so twenty close
  colleagues on one Wednesday ask eighty turns of fifty-two. Past that the queue never reaches
  its own back, and the only thing that ever said so was a row reading "sin turno en el próximo
  año", which names the fact and not the cause. The card says it under the days that decide it,
  with the way out in the two terms somebody can act on (`daysNeeded`, `monthsNeeded`), the fold
  wears an `AttentionDot` so it is not something you have to open the group to find, and a kind
  with **no day at all** — which is how a kind is turned off, and stays allowed — says that too. The card is
  `ContactRow`, deliberately **not** in the error wash: a routine that ran out is a thing you
  failed to do, a contact whose turn came is an invitation. The alarm is the ring's own URI and
  `armedFor` (so `missedFire` and the catch-up work unchanged) but always **inexact** — a
  `setAlarmClock` would announce the quietest thing the app does on the lock screen. The card goes
  out on `CHANNEL_CONTACT`, mute at the channel and at the card. `ContactsTest` pins the draw, the
  net and the carrying into step; `ContactsWiringTest` the two screens.
- `ByTrigger` — hands the question back to a trigger that names its own dates, which is now only
  a random window ("tres veces al día" is its own answer to "¿y vuelve?").
- `MonthlyWeekday(ordinal, day)` — read-only. It is `Calendar` of a month with a `MonthlyOn.Nth`
  in it, said twice; nothing writes one, and opening one in "Vuelve" rewrites it as the calendar
  it always was.

**A repeat used to be two things and that was the whole problem.** A "una hora que se repite"
tile wrote a `Trigger.Repeat` *rule*, this wrote a recurrence, the two overlapped almost exactly,
and nothing on either screen said which of them a given reminder had — the anchor row in "Vuelve"
even had a button that reached across and opened the trigger sheet. A repeat is not a way of
starting; it is the answer to "¿y vuelve?". What the move costs is the *simultaneous* AND: a
calendar can no longer sit in a `RuleMatch.ALL`/`TOGETHER` set beside a place. What it does not
cost is the sentence people actually write — "el día 26, y cuando llegue a casa" is a place rule
with a monthly calendar in "Vuelve", and the rest semantics below say exactly that.

**The anchor is a question only a span has** (`RecurrenceFrom`). "Cada semana" is half a
sentence — the other half is which moment the week is counted from — and there are two answers,
asked once in "Vuelve" and nowhere else: the **ringing** (`RANG`, `lastFiredAt`: answer it late
and the rhythm holds, which is what anybody who set 08:00 / 14:00 / 20:00 meant), or **dealing
with it** (`DEALT`, `lastDealtAt`: the clock starts when you do, and six hours between doses is
six hours between doses). `DEALT` is the default and what every install before the field wrote,
so old JSON reads as itself. `recurrenceAnchor` picks the instant and falls back to `lastDealtAt`
when there is no firing to count from — a reminder swiped done on Home never rang, and "cada 6 h
desde que suena" must still come back. A `Calendar` is never asked: its dates are its own, and it
answers `null` to `nextRecurrence` (the span question) on purpose. `Reminder.calendarMoment`
walks its dates instead, applying its fences the same way `nextFireOfRule` applies a rule's —
the same horizon and the same jump to a stretch still ahead — so a calendar that can never
clear them answers *never* rather than looping, which is what `recurrenceWarning` says out loud
in the editor. Its *place* fences ("todos los lunes a las 9, y sólo si estoy en casa") are the
ones nothing can ask in advance, and `ReminderFiring.fire` asks them at the calendar's moment
the way it asks a rule's — a moment with no rule behind it and no snooze pending is the
calendar's. The place watch does not yet spend a fix on a calendar's circle (`watchedCircles`
lists rules only), so the answer is whatever fix the watch has that still speaks for the moment,
and with none it holds — the house rule.

The triggers say when it rings the FIRST time and the recurrence when it comes back, so
`recurrenceMoment` takes over once it has been dealt with once — or straight away when there
are no triggers at all, which is what makes "cada 6 h" and "todos los lunes a las 9" whole
reminders on their own.
A recurrence's moment is **spent once it has rung**, the same way a rule's is: under `DEALT` the
anchor only moves when somebody deals with the firing, so a reminder that rang and was ignored
would otherwise be handed the same past moment for ever — armed for ever, and an alarm already
in the past arrives at once. Spent, it answers *nothing*, which Home reads as overdue. Under
`RANG` the anchor moves with the firing instead, so an unanswered one comes back on its rhythm
rather than waiting to be acknowledged — which is the whole difference between the two, and the
thing to know before choosing it. **With rules on the reminder, the rest counts from the ring
too** (`restUntil`, `recurrenceMoment`): "a las ocho, y luego cada 6 h desde que suena" rings at
eight, is ignored, and comes back at two — read off `lastDealtAt` alone it never spoke until
somebody answered, which is the one thing that anchor was chosen not to need.
**A rest in hours ends on the minute, and a rule may ring on it** (0.172.0): `restUntil` floors an
hours span to the minute (the ring is written when the alarm *arrives*, a moment past the hour),
and `rulesLookFrom` looks from a breath before the rest, because the rules want moments strictly
after where they start. "A las 9, y vuelve cada 24 h desde que suena" landed its rest exactly on
nine — or just past it — and rang every other day.
**A pause can carry the day it lifts itself** (0.228.0, the owner's ask; `Pause.kt`):
`pausedUntil` (Room v19) is a local date, not an instant, so "hasta el viernes" is Friday in
whatever zone the phone is in. **The day named is the first whole day it rings again**: the pause
ends at that day's midnight, except for what would ring *because* it was lifted then — a place read
as a state, a bare span, a routine's count — which comes back at the hour somebody is up
(`pauseEndsOn`). The lifting is the re-arm pass's own first step
(`ReminderScheduler.liftEndedPauses`), with an inexact alarm (`rwilco://unpause/`) to bring a pass
round on the day, so a boot or the six-hourly worker lifts one whose alarm never came. It is
lifted **as of the moment the pause ended**: `resumedAt` is that moment and not now, and a ring
already due since (the phone was off until ten, the reminder is at nine) is written as armed and
rung late rather than lost. Giving a standing pause another day moves only the day
(`ReminderRepository.pauseUntil`): `pausedAt` is where a routine's count froze. Asked from the held
menu (`PauseUntilSheet`), which says when a one-shot's only moment falls inside the pause
(`pauseLeavesNothing`) and lets it be. `PauseUntilTest` and `ResumeStampTest` pin it.
**A span's moment that fell due during a pause is not owed** (0.206.0, a beta tester's report):
`recurrenceMoment` counts the span again from `resumedAt` when the moment it worked out is
before the resume and was never rung. "Cada 3 h", done at noon, paused at one and resumed the
next morning, used to arm yesterday's 15:00 — an alarm in the past, rung the second the pause
was lifted — and only began the next three hours once that stale ring was answered. A moment
still ahead of the resume is kept (as `roundOnResume` keeps a round whose deadline is still
open), a ring left unanswered before the pause keeps waiting for its answer and comes back a span
after the resume (`comeBackMoment`), a calendar already looked from now, and a routine is left
out on purpose: its pause freezes the count. `ResumeSpanTest` pins all of it.
`RecurrencePreset`s (in the settings, four built in unnamed) put the usual **spans** on buttons;
a calendar is not one of them, because a calendar carries a `startsOn` that is that reminder's
own. Room v4 added the boolean this replaced; v5 turns it into a shape (`by_trigger` for whatever
repeated) and rebuilds the table to drop it. The `calendar` shape needed no Room version at all:
the column is JSON, and what it holds is folded on read.

`Validation.problemOf(Recurrence)` blocks a save on a calendar that is nonsense in itself (a
series told to stop before it starts), reusing the checks the trigger already had, and
`recurrenceWarning` says — without blocking — that a series has run out or can never clear its
own fences.

**A day can be counted instead of pointed at** (`Trigger.RelativeDate`, 0.49.0): "mañana",
"dentro de tres días", "el próximo lunes", with the same three answers about the hour a date has
(`RelativeDay.In(amount, unit)` / `NextWeekday`). It exists for presets. A preset carrying
"mañana a las nueve" as a date carries one particular morning for ever: used on that day it is
already today, and after it Home refuses to write the preset blind at all
(`ValidationWarning.InPast` → the form opens instead). What somebody means by that shape is "the
day after I press this", which the app could say about a span ("Vuelve") and about minutes
(`Countdown`) and not about a day with an hour on it. It is **a shape and never a moment**:
`settleRelativeDates` turns it into the plain `AtDateTime`/`DayRandom` it means where the
reminder is written — beside `startCountdowns` and `settleDays`, and for the same reason — so no
alarm, card or catch-up has to know a second way of saying "a date". A draft and a preset carry
it; a saved reminder never does. Asked before it is written (the editor's "Suena…", the preset
list) it answers for the day it would be written on, and `warnings` settles it first for the same
reason it settles a day (`settleRelativeDates` beside `settleDays`): left as a shape, the walk
that looks for a moment re-reads it from wherever it has reached and it behaves like something
that comes round again — stepping over a fence the saved date can never pass, and saying nothing.

`Validation.kt` decides what blocks a save, which is only the words and a trigger that is
nonsense in itself: a reminder needs **neither a trigger nor an action**. One with neither is a
note kept under its tags, and Home files it under "kept, not timed" rather than calling it
overdue. `Snooze` offers ten minutes, a length of the person's own (`CUSTOM`,
`AppSettings.snoozeCustomMinutes`, half an hour by default), two hours, tomorrow morning (at
`dayStart` — a 23:40 alarm put off to "tomorrow" was coming back at 23:40), tomorrow at the same
time, the weekend (a setting: Friday at 20:30 by default) and next week — the wall-clock ones
keeping the time rather than adding hours. The notification has room for two of them
(`AppSettings.notificationSnoozes`, chosen in Settings → Alertas; `withNotificationSnooze` keeps
it at exactly two); the alert screen offered them all until 0.137.0, and offers the ones the
person keeps on it since (`snoozeBoard`, below). Since 0.138.0 these seven are not all there is:
a snooze of the person's own is a `SnoozeSpec`, and both kinds are one `SnoozeOffer` everywhere.
It travels as a **key** everywhere it is kept or sent — the intent extra, those two in the
settings, the hidden set, the uses — which is the enum's name for the app's own and a key that
says what it is for the person's, and never the enum itself: a settings blob is decoded all at
once, so a member an older build has no word for would not cost a snooze offer, it would reset
the theme, the sound, the presets and the saved places with it. `notificationOffers` drops what
it does not recognise and falls back to the two defaults rather than leaving a notification with
no way to postpone.

**Three things the review round after 0.57.0 changed in the machinery (0.58.0).** `accept`'s
*strict* reading — a doorway that has rung is owed the other side before it rings again — is
keyed to the circle now (`lastFiredRule == triggerIndexOf(placeId)`) and never to a snooze
circle: keyed to the reminder's `lastFiredAt`, a sibling's nine o'clock held the office
doorway to the second-ring rule, and the circle a snooze waits at — which exists *because* the
reminder rang — was strict from its first crossing, so with no side yet seen the arrival home
was dropped and not written, the next look baselined *inside*, and the reminder went quiet for
good. `look()`'s hand-off of the crossings is `NonCancellable` and per-event `runCatching`: it
writes `inside` before it rings, so a crossing cut off by the receiver's budget was one no
later look could report. And the safety net's word has a notification id of its own
(`nudgeNotificationId`): on the ring's id it replaced the alert it was about.

**And the reliability round after it finished the job (0.59.0).** The geofence *door* now hands
crossings on the way `look()` does — per-place `NonCancellable`, the receiver's timeout landing
only between places — because `accept` writes the side before `fire` runs, and a budget cut
between the two consumed the crossing for good. The place *echo* is per rule now (`isPlaceEcho`,
core-model): a sibling's nine o'clock no longer silences a genuine arrival minutes later, while
a ring with no rule behind it (a snooze's own crossing) still holds every circle of its own pin.
`accept` no longer fails towards silence either: a repository or settings read that throws
leaves the memory unwritten and the crossing to the next look, instead of writing it down and
dropping it. And a snooze circle's *first* side is the person's word rather than a doubtful fix
(`insideAfter`): waiting to arrive starts outside, waiting to leave starts inside — the lean
that once read "al llegar a casa" said from the metro as already home, with no clock and no net
behind the silence. The wait has a net of its own now too (`NetWord.WAITING`, below).

**Put off until a place (0.57.0, `Reminder.snoozedToPlace`, `SnoozePlaces.kt`).** The answers to a
ring were clock-shaped only, and on a phone whose reminders are mostly places the honest answer
to "comprar filtros" ringing on the metro is "cuando llegue a casa". Two offers and no more, on
the alert screen and in a held card's menu (never the notification, which has three buttons, nor
the strips): **"al llegar a ‹the saved place this person's reminders name most›"**
(`mostUsedPlace`, counted over rules and fences, open and done, within eleven metres; hidden when
the watch knows the phone is already inside it, `arriveOffered`) and **"al salir de aquí"**, a
150 m circle drawn around wherever the phone is at the tap (`hereCircle`; the watch's own last
fix when it is two minutes fresh and tight enough, else one asked of the platform the way the
place picker asks — `hereFix` — and with nothing to draw around, the screen says so and writes
nothing). Neither is offered without the background location grant: the fences and the watch that
would keep either do not run without it, and the watch prunes its memory on every sync. The
reminder carries the circle as a
`Trigger.Location` that is **always a doorway** (`onCrossing`): "when I get there" is said from
somewhere else. It is the same field of meaning as `snoozedUntil` and **the two are never both
set** — `ReminderDao.setSnooze` writes them together, `markFired` and `dealtWith` clear both.
What it changes, in one sentence: **the circle is the alarm.** `nextWake` answers null (nothing
on the clock), `nextFire` answers `WhenAt(place, snoozed = true)` (Home files it under "cuando
ocurra", never the hero, and the card wears a `SnoozedPlaceRow`), `awaitingAnswer`, `missedFire`
and `netDue` read it as an answer like a clock snooze, `watchedCircles` hands the watch **that
circle and nothing else** (`SNOOZE_RULE`, ungated, `Crossing.RINGS`) and `GeofenceManager.sync`
registers the same one — under an id of its own shape, `‹id›#s@…!` (`GeofenceIds.encodeSnooze`,
`isSnooze`; `triggerIndexOf` answers null for it as for a condition). The scheduling key carries
the field, which is what puts the circle in front of the fences and the watch the moment it is
written. `ReminderFiring.snoozeToPlace` also tells the watch which side of the line the phone
starts on (`remembering`) when a fix says, so the first crossing it sees is a crossing and not a
first look; the receiver and the watch's own look route a crossing for such an id to
`fire(viaSnoozePlace = true)`, which skips the guards that are about rules and armed moments,
refuses a crossing for a snooze no longer waiting, and rings through the ordinary plan with the
reason line saying "pospuesto hasta llegar a casa". A clock alarm arriving meanwhile is a stray
and is dropped. Room v10 adds the column; the vault carries it as one more frozen name; a history
line keeps `arrive:‹label›`/`leave:‹label›` in its detail. `SnoozeJourneyTest` winds the
journeys through `Simulation` (which grew `Deal.Elsewhere` and `cross()`), `SnoozeToPlaceTest`
pins the rest of the model, and `SnoozePlaceFiringTest`, `AlertSnoozePlaceTest` and
`HomeMenuTest` walk the phone.

**Put off until its own rules ring it again (0.196.0, `Reminder.snoozedToRules`,
`SnoozePlace.NextTime`, `nextTime` in `SnoozePlaces.kt`).** The two circles above are somewhere
else; the answer the owner asked for at the very door that rang is *here, next time*: "al llegar a
Mercadona" rings at Mercadona, and "comprar filtros" cannot be done now. So a third place offer
that is not a circle at all: **"La próxima vez que llegue a Mercadona"** writes no moment and no
line, only that the ring has been answered, and **outranks nothing** — the rules go on deciding,
with their hours, their days, their "y sólo si" and every sibling, which is the whole point ("que
se posponga conservando las condiciones que ya tenía"). That works because a doorway left
unanswered already rings again at the next crossing by itself (the watch and the fences are owed
the other side first; `presenceAlreadyRang` never spends a crossing), so the flag only has to stop
the ring being owed: `awaitingAnswer` reads it as an answer (the alert leaves, Home's waiting card
lets it go, the net says nothing — it is neither a ring let go nor a wait at a circle),
`deadlineOutranked` as a snooze, and `momentDealtWith` as a ring still being answered, so a
"hecho" given meanwhile spends nothing ahead. `nextFire`, `nextWake`, `watchedCircles` and the
fences are what they were. **Offered only where it is true** (`nextTime`): a pending *doorway*
that can still ring (its fences not over for good), under a reminder that is not a routine, a
contact or a span that has taken over, and only while a ring is owed (`nextTimeOffer`). A state
that has had its say is quiet until a "hecho", so "la próxima vez que esté en casa" would be a
promise nothing keeps — left out on purpose, with clock-only reminders, which have the clock
snoozes and "saltar la próxima". **The button names the door only when it is all there is**;
another door, a sibling moment ahead, a state that has not rung or a set read "a la vez" would
ring it too, so it says "Cuando vuelva a tocar" instead of promising one place and ringing at
another. It is the first place offer (`placeOffersFor`), and takes the place of "al llegar a
‹most used›" when that is the same door; without the background grant there are no place offers
and so not this one (the rules' circles are not watched either). The next ring, a "hecho", a lapse
and any other snooze clear it (`ReminderDao.setSnooze` writes all three; `markFired`, `dealtWith`);
an edit keeps it whatever the rules become — they are what it was left to — except the edit that
makes a routine. The history line is `SNOOZED` with `next[:arrive:‹label›|:leave:‹label›]`
(`nextTimeDetail`), counted as a snooze, so the ring after it is the same round. Room v17 adds the
column; the vault carries it as one more frozen name. `SnoozeToRulesTest` holds the model and the
journey, `AlertSnoozePlaceTest` and `HomeMenuTest` the phone.

`Search.kt` answers the magnifier: one query over the reminders and the tags the open ones use,
returning `SearchHit.OfReminder`/`OfTag` so the screen can say which is which. Matching is
folded (case and accents dropped) and banded — whole, prefix, word start, anywhere, then letters
in order — because the cost of being forgiving is nil on a list this size, and the cost of being
strict is asking somebody to remember how they spelled it. **The last band has to start where a
word does** (0.84.0): "ramon" was finding "prueba al llegar a mesas ping pong club" — `r` inside
"p_r_ueba", `a` inside "prueb_a_", `m` at "mesas", `o` inside "p_o_ng" — so a name typed in full
came back with a reminder about table tennis. What gives that away is where the run *starts* and
not how thinly it is spread: "pan" over "poner la lavadora antes de nada" is spread just as thin
and is exactly the abbreviation the band exists for. Nobody abbreviates from the middle of a
word, so the run must begin at the start of one, which costs the useful matches nothing and
takes the mid-word coincidences out. **And it may skip into the middle of a word only once**
(0.147.0, `fewestDives`): "termo" found "Temporizador 10 minutos" — t, e, r out of the first word,
m, o out of the second — landing mid-word twice, which no abbreviation does: they are initials
("cp") or one word's skeleton ("cmp", "tmpo"). Counted over the best way through rather than the
greedy one, so "pan" is still poner, antes, nada. **What was done is searched where it lives** (0.146.0). From 0.51.0 Home's magnifier fed `search`
`open + done`, the done ones last and said as such; it now reads what is open and nothing else,
and the Hechos screen has its own magnifier (`DoneViewModel.found`: the same `search` over the done
rows, best first, the chart and the bands stepping aside while something is typed). **And a result
opens into its Home card, in place**: `HomeUiState.cards` holds every open reminder's card by id,
unfiltered by the chip — the very cards the sections hold where they hold one, built again without
the chip only while one is set — so the search row swaps for the same `SwipeableCard` +
`ReminderCard`: the swipes for "hecho" and "eliminar", the pencil for the form, the hold for the
menu, and the tap folding it back into the row. A routine still opens its own screen: it has no card.

### Rounds and streaks (0.149.0)

A reminder's history (`firing_event`, `History.kt`) is read as **rounds** (`Rounds.kt`): each time
it came up and what became of it — done, not done, let pass, or still under way. The statistics
on the form, the Hechos screen and the encouragement lines are all worked out of that one reading.

**A streak breaks only by not doing it** (the owner's rule, 2026-09-25): a ring left without a
"hecho" — overtaken by the next ring, or chased by the net (`NET` with `LET_GO`) and still
unanswered — and, for a routine, its deadline ringing before the "hecho" (overdue: done, but the
streak goes). A snooze and then the "hecho" keeps it, and is counted apart as not "a la primera".
`SKIPPED` ("saltar la próxima") and `LAPSED` neither add nor break: a deadline only lapses when
nothing rang (`deadlineOutranked`), so there was nothing to answer. "Todavía no" is filed as a
`SNOOZED` with `LATER_DETAIL` and is not a snooze. A place's `RESET` is a "hecho", and each
`UNRESET` takes the latest one before it back.

`RoundShape` says how a reminder's rounds are read: **REPEATING** — it comes back on its own clock
(a span from the ring, the trigger's own draws, a calendar ringing its own dates), so an
unanswered ring overtaken by the next is a miss; **UNTIL_DONE** — it comes back from the "hecho"
(a span from the answer, or a calendar resting rules until it), and until the answer the rules go
on asking, so a second ring is the same round asking again and a miss is only the net's word left
unanswered (the review of 0.152.0 found "al llegar a casa, vuelve cada día", ignored at six and
done at the second arrival, counted as a miss); **ONE_OFF** (it may ring twice, a place crossed
twice, and it is still one thing to do); **ROUTINE** (a ring is the deadline); and **QUIET** — a
contact, a reminder with no actions, or a to-do with nothing that can ring — whose "hechos" are
counted and nothing else. "A la primera" is done having rung at most once, with no snooze and no
word from the net; the net's word also clears a snooze taken back, which writes no line.

The history is read **in the order it was written** (the table's id, `FiringEventDao.written`),
never sorted by date: "lo hice el sábado" said on Tuesday writes a `DEALT` dated Saturday *after*
Monday's deadline ring. In written order it closes the round it was said in, and a ring or snooze
dated after the hecho's own moment is taken back — what `Reminder.doneEarlier` does to
`lastFiredAt`. Sorted by date, the ring would fall into the next round and make it overdue.
The one exception is a `DEALT` carrying `ON_TIME_DETAIL` ("lo hice a su hora", 0.157.0): dated
to the deadline, a breath before the ring's own line, and read as done *as it rang* — every ring
of the round counts, and it is not late.

`ReminderStats` (`reminderStats`) is the count: done, not done, skipped, snoozes, first-time
answers, the current and the best streak, the mean gap between hechos, the oldest line kept
(`since` — every number is "since then", the history being capped), and the last
`RECENT_ROUNDS` rounds as marks for the form's strip. `RoundsTest` holds every rule above.

### Encouragement (0.151.0)

`Cheers.kt`: a quiet line on Home under what fires next, and a silent notification every two or
three days — the owner's "lo estás haciendo genial, sigue así", with his condition that it never
feel canned. **What keeps it from being canned is that every line carries a real number or a
reminder's own words**: there is no generic "vas bien" (`cheers` offers only true and good
things — a streak of three or more, a run longer than any before it, a reminder never once left
undone, most of the month at the first ask, a week up on the last, a good week, a busy day,
things done before they rang, a milestone earned in the last three days — and nothing true and
good to say is silence). Then freshness, in `pickCheer`: the same fact (its `key` carries the
numbers, so a streak that grew is a new fact) not for a week, the same reminder not for a day and
a half, not the kind said last when there is any other, weighted towards the better news, and the
phrasing never the one that kind used last; a kind said in the last day waits while any other has
something to say. **Home's line is one per part of the day**
(`daySlot`, the person's own three hours in clock order; before the first it is still last
night's): drawn with a seed made from the slot and remembered in it, so the screen does not change
its mind every time it is opened in the same afternoon, and the next slot moves on — held by its
kind and subject rather than its exact numbers, so a "hecho" turns "llevas 12" into "llevas 13" in
the same words instead of a new line. The phrasings
are the app's — a string-array per kind in each language, six each, concrete and with humour that
never needs to understand the reminder's words — and every number offered is two or more, so no
phrasing needs a singular. **The notification** (`nextCheerAt`) goes at a minute drawn from the
waking hours two or three days on, an hour clear of each end; a run that finds the person asleep
or something waiting for an answer (`calmForCheer`, the question Home's "esperando respuesta"
card answers) tries again ninety minutes on, or at the next waking morning (`cheerRetryAt`) —
praise over an unanswered alarm would be the app not listening — and with nothing new to say says
nothing. With notifications off or its channel silenced it says nothing and counts nothing, and a
run that fails still books the next. Home's line goes quiet on the same condition.

## Persistence

- Room (`app/.../data/`): one table, `reminder(id, text, tags, triggers, ruleMatch, actions,
  status, createdAt, updatedAt, doneAt, …, armedFor, armedRule, firedRules, repeats)`; tags/triggers/actions are JSON text columns written by
  `ReminderCodec`, read leniently (unknown trigger kinds and actions are dropped, never fatal).
  **The read path is also where a shape that moved is migrated**, which is why the repeating
  time needed no Room version: `foldRepeats` (`LegacyRepeats.kt`, pure and idempotent) lifts a
  stored `Repeat`/`AtTime` **rule** into `Recurrence.Calendar` in `ReminderEntity.toDomain` —
  keeping the shape byte for byte and carrying the rule's conditions across as the calendar's
  fences — and moves `armedRule`/`firedRules` with the rules it removes, one place for every
  one of them (`Folded.removed`). The row itself is rewritten the next time anything saves it.
  A *second* repeating rule on one reminder is dropped: two calendars is a thing the app can no
  longer say, and a rule nothing can edit is worse than one that is gone. `SettingsStore` folds the presets the same way on the way out of
  DataStore, because a preset written then holds a repeating rule too. Room v8 adds
  **Room v9 adds a second table, `firing_event` (0.54.0)**: what happened to a reminder, one row
  per happening — rang, rang late, the net spoke, dealt with, a round skipped, put off (until
  when), a place rule come undone — capped at `HISTORY_KEEP` per reminder (fifty until 0.149.0,
  a thousand since: about a year of a daily one, which is what a streak needs) and gone with it
  (a foreign key cascade; a restore replaces the reminders and, since 0.168.0, the history with
  them — the vault's own copy of it).
  The row keeps one of each stamp and `DiagLog` keeps a week of everything, so "¿sonó ayer?" —
  the question under half the reports from the phone — had no answer anywhere a person could
  find; `ReminderFiring` writes these where it writes its diagnostic notes, the editor shows the
  last fortnight of them on a card of their own (`HistoryList`), and the report carries five
  per reminder (`hist=`). It was kept out of the vault as diagnostic, like the place watch's log;
  **since 0.168.0 it travels** (`VaultSnapshot.events`, additive, frozen columns in
  `VaultSchemaTest`), because once the statistics were read from it a lost phone or a restore
  wiped the streaks, the undo of a restore included. `ReminderDao.replaceAll(rows, events)` puts
  back only the lines whose reminder came back (the foreign key would fail the whole restore),
  with their ids, so the order written survives; the fingerprint does not watch it — every line
  comes with a change to its row. **Since 0.149.0 it is also what the statistics are read from** (see "Rounds and
  streaks"), which made three things about it matter that did not before. It is read and put
  back **in the order written** (`historyAsWritten`; a delete's undo re-inserts it as given,
  where it used to reverse it). **Every undo takes its own line back**: Home's and the
  routines' undo of a "hecho" (`forgetNewest` of `DEALT`/`SKIPPED` after the restored row's
  `lastDealtAt`, as the shade's undo already did) and of a snooze (the `SNOOZED` line written
  after the moment the event carries) — left behind, each was a hecho or a snooze the numbers
  counted and nobody gave. **Since 0.152.0 by the line's own id** (`record` returns it, the
  answer carries it to its event, `forgetLine` deletes that row and no other): "the newest line of
  its kind after the row's last hecho" was the right line almost always, and a real earlier one
  when a clock was wrong, a routine's anchor had been pushed ahead by a pause, or another door
  answered in between. A snooze's line stays if the reminder has rung since — taken back, it would
  leave two rings with no answer between them, which reads as a miss. And **the word a dismissal writes is the person's**:
  `ReminderFiring.dismiss(skip = true)` for "saltar la próxima", `DEALT` for everything else. It
  used to be guessed from the moment spent, which also filed a "hecho" given to a snoozed round
  (a snooze is an answer, so nothing awaits one) and a round done ahead of its ring as skipped.
  The diagnostics read a fixed `DIAG_HISTORY_LINES` rather than a multiple of the cap.
  `lastFiredRule` (see the place watch below): additive, null on every older row, and one more
  name on the vault's frozen column list.
  `RwilcoDatabase.VERSION` + `MIGRATIONS` are guarded by `MigrationChainTest` (JVM) and
  `DatabaseMigrationTest` (device). Schemas are exported to `app/schemas`.
- `ReminderRepository`: reactive `open`/`done` flows for the screens, suspend writes.
- `SettingsStore`: Preferences DataStore with one JSON blob (`AppSettings`: theme, default time
  for date-only reminders, the trigger kind offered first, when "the weekend" starts, haptics,
  last-seen version for What's New, the saved places, the tag preferences). Additive changes need
  no migration.
  **What's New is guarded (0.51.0):** `RELEASES` went silent at 0.20.0 and nobody noticed for
  forty-five builds, because a sheet with nothing to say says nothing. `WhatsNewTest` now
  refuses a build whose code is not the head of the list, so a release cannot be cut without its
  line; the thirty unannounced versions are one entry keyed to the build that brought the notes
  back, so a phone that last saw 0.20.0 is told once what happened since.
  **The blob is decoded all at once, so every part of it reads what it can (0.58.0).** A theme, a
  favourite tile, an action or a sound from a newer build used to throw in the middle of the
  object and hand back `AppSettings()` — with the saved places, the presets and the sound gone,
  and the next write making it permanent. `coerceInputValues` reads an unknown enum name as the
  property's default; `TolerantActions`, `TolerantSound`/`TolerantSoundOrNull` (beside
  `TolerantRules`/`TolerantRecurrence`) read what they can of a set and a sealed shape.
  `SettingsToleranceTest` swaps real encoded values, never splices a duplicate key.
  `PlaceWatchStore` is a second DataStore for the place watch's memory (last fix, which places
  it is inside, its still streak, the next look) — its own file because it is written on every
  check.
- `RwilcoApplication` is the dependency container (manual DI); ViewModels get it through a
  `Factory`.
- **A save re-arms by hand.** The editor writes a row with no armed moment (editing re-decides
  when a reminder rings), and the collector that re-arms wakes only on `schedulingKey`, which
  leaves out the words, the tags and the actions — rightly, since they change nothing about
  when it rings. So editing only the text left an alarm still set and a row saying nothing was
  armed, and `ReminderFiring` drops a firing it has no armed moment for: the reminder went
  quiet until some other re-arm came round. `EditorViewModel` calls the scheduler itself now,
  and `SchedulingKeyBlindSpotTest` holds the reason.
- **Room v11 adds the set's deadline (0.83.0)**: `deadline`, the `Deadline` as JSON (unreadable
  reads as none, `ReminderCodec.decodeDeadline`), and `expiresAt`, when the round under way runs
  out. Null on every existing row, which is exactly what it was. Two more frozen names in the
  vault; a preset carries the deadline under a tolerant serializer of its own.

The diagnostics' state line says `asked=`, `nudged=`, `paused=`, and for a routine `ask=`
(`nextPrompt`), `quiet=` and `deadline=` — "it did not ask" was a question the report could not
answer before (0.106.0).

**A routine's other surfaces** (0.107.0): Home lists up to `HOME_ROUTINE_ROWS` overdue rows,
each a `SwipeableCard` like every card (done / delete), and counts the rest in one
(`MoreOverdueRoutinesRow`); the door names the next one due; the count ticks by the minute. The
widget's overdue count includes the routines owed; the launcher gives them `ROUTINE_SLOTS` (two)
so the pinned presets keep theirs. The ask card and the place's undo card join the app's bundle
and wear `routineColor`. A "hecho" given from the shade gets an undo card
(`AlertNotifications.doneNotice`) — every reminder's, not only a routine's, since 0.122.0: it is
the door with no snackbar to take an answer back with. It went from the alert in 0.126.0
and from the shade in 0.128.0 (a card saying "Hecho" after the thing just told "Hecho" repeats the
answer) and came back to both in 0.129.0 **for one minute** (`DONE_NOTICE_MS`), at the owner's
word: long enough for a mis-held thumb, gone before it is clutter. **The alert screen gave it up
again in 0.162.0**, at his word too: its "Hecho" is a hold, and `AlertActivity` answers with
`notice = false`; the shade's buttons (`AlertActionReceiver`) keep it. **Since 0.194.0 it is
half a minute and one line** (the owner's: "30 segs como máximo", "minimizadas y casi sin
texto"): its own channel, `CHANNEL_DONE` at IMPORTANCE_MIN — the shade's "minimizar", nothing in
the status bar — out of the bundle (Android does not minimize a child among ringing cards),
and the title alone, no body and no tags. "Deshacer" is behind expanding the line. The card
carries the **row as it stood** (`ReminderFiring.dismiss(notice = true)` reads it inside the same
lock; `undoDismiss` writes it back), because a "hecho" writes nine columns in one statement and
putting the anchor back alone is not an undo. It refuses a reminder deleted since (a card
outlives its row), it goes in a minute — past that the undo is "Hechos"; a place's own reset card
keeps ten (`UNDO_NOTICE_MS`), because nobody was looking when it was given — and it writes
nothing to the history, which is the silence Home's own undo already keeps and deliberately not
`UNRESET`: that word is a place's, and the statistics (`rounds`) read it as cancelling the reset
before it. A place's own "done" keeps `resetNotice`/`undoReset` — and **that undo asks the history
whether anything counted the routine as done after the reset's own line** (0.156.0,
`ReminderRepository.doneSince`, the line carried on the card): it used to compare the moment the
count ran from before the reset with the count as it stood, and the first is always the older, so
it never refused, and a reset undone after a "hecho" by hand rolled the count back past it while
the history still counted the hecho. A card from an older build, with no line, keeps the old
question. "Ver" on a
routine's ring and its question card both land on the routines with it in view. The alert says
the plazo where a rule's line would be ("su plazo: cada 21 días desde la última vez"), heads its
offers "todavía no" and puts "a una fecha" first ("a otro momento…" since 0.137.0, with the
calendar as its first row); the ring card's reason line says the span even
with no rules. The form warns on a rule that is not a question under a routine
(`Draft.rulesNotQuestions`), a preset kept from a routine drops its `startsAt`, and the history
card under a routine drops the questions. What the "hechos" come to — how many, how far apart —
is the statistics card over it since 0.149.0 (`StatsCard`); the old "hecha N veces" line
(`routineHistory`) counted only the fourteen lines shown and went in 0.156.0.

**The polish round** (0.107.1): "Sí" is an outlined button with its word, not a bare glyph, and
not before the count begins; the folded card carries a `stateDescription` ("Sí · hace 1 d · vence
en 19 d") and the open card's question and answer are one spoken sentence, not an arrow; the pause
control names the routine as its neighbours do; Home's overdue row tells a screen reader its
header first; Back closes the search and then the chip, as on Home; the screen's snackbars and
labels are the routine's own words ("Eliminada", "Acciones de la rutina", "Clonar rutina", the
read-failure title, the history note); a routine found by Home's search says "Rutina" in its
colour and opens the routines with it in view; the span chips under a routine read as what they
will be ("cada día desde la última vez", not "al día siguiente"); `nextFire`'s snooze branch
carries no rule under a routine, `lastMomentGone` answers null for one, and `landingAt` says out
loud what DST and a change of zone do to a landing.

## UI

- Single activity, `navigation-compose` type-safe routes (`Routes.kt`): Home, Editor(id?),
  Done, Settings. Sheets, the place picker and the alert preview are ViewModel state. Two more
  doors in from outside (0.48.0), both worked out by `Destinations` (pure, tested) from the
  intent's parts. **A home-screen widget (0.55.0, `widget/NextWidget.kt`, Glance)** says what
  Home says first: the next reminder and when, how many are due today, and "Nuevo" — two cells
  wide the words and the moment, four the count and the button beside them; the words open that
  reminder. It reads the same grouping Home does (`groupForHome`, its hero) and is redrawn by
  the Application whenever the scheduling key of the open reminders or the settings changes,
  plus every half hour by the system (`updatePeriodMillis`), which is how "hoy" becomes "mañana"
  at midnight with no worker of its own. No live countdown: Glance draws with RemoteViews and
  redraws when told, so it says *a las 18:30*. **Always the dark scheme**, reading
  `RwilcoDarkColors` directly rather than copying values — Glance reads none of the Compose
  theme — and in the launcher's own typeface, since a widget cannot carry a font; both are the
  compromises of the surface, said here so nobody goes looking for the tokens in it.
  Holding the launcher icon offers "Nuevo" — **and, since 0.53.0, the pinned
  presets** (`PresetShortcuts`: dynamic shortcuts republished whenever what one is made of
  changes — a pin, a name, a colour — each a disc in the preset's colour with its initial, and
  an intent with `ACTION_PRESET` that `Destinations` turns into `preset:<id>`; Home writes it
  the way its own button does, or asks for the words when the shape left them open, and pops
  back to itself first if the app was elsewhere) — (`res/xml/shortcuts.xml`, action
  `dev.rwilco.action.NEW`) straight into a blank form, and a line of text shared from another
  app (`ACTION_SEND` `text/plain`) opens the form with that line as the words
  (`Routes.Editor(sharedText)`). **An intent is answered once**: `getIntent()` survives a rotation
  and a process-death restore, so it is read only on a fresh start and cleared once consumed —
  otherwise every rotation pushed the shared text back on top of whatever the person was doing.
  Settings → Aspecto has a language row on API 33+ that opens the
  system's per-app page (`locales_config.xml` names the two).
- **What is waiting for an answer is the first thing on Home** (0.141.0, `core-model`'s
  `Waiting.kt`, `ui/home/WaitingCard.kt`). One card above everything, the readiness strip
  included — a permission that might stop a future ring is a smaller matter than a ring that has
  already happened and is standing there — with one row per thing waiting, longest first, and
  **the tap is the alert screen** (`openAlert`, silent and held: `EXTRA_TAPPED` + `EXTRA_ANYWAY`).
  That is the whole point of it: the alert is the one door that can actually answer a reminder —
  "hecho", every snooze, the places — and nothing on Home led there. It opens whatever the
  reminder asked for, because "pantalla completa" is a setting about what an alarm does at three
  in the morning, not about where a person may answer it from.
  **Two witnesses** (`Reminder.answerOwed`): the row itself says a ring was left unanswered
  (`awaitingAnswer`), which is true whether or not the card is still in the shade — one swiped
  away half asleep is exactly the one worth showing; and the shade says what the row cannot,
  because "todavía no" on a routine's question takes the card down and writes nothing, and the
  net's notes are about reminders that are *not* owed an answer. The second is read by
  `AlertNotifications.openCards`/`cardOpen` (the ring's id, the net's, the ask's — never the
  "hecha · deshacer" notice, which is about something already done) inside Home's own rebuild:
  every minute, every row that changes, every resume. There is no telling when a card is swiped
  — a listener for that is a system-wide permission — so a row can outlive its card by up to a
  minute, which is the cheap way round.
  **A firing that asked for nothing is never here**: its moment passes without a word on purpose
  and it is simply overdue after. **And neither is a contact**, although its telling is a card in
  the shade with two answers on it: its row is the one thing in this app built on purpose not to
  look like a debt (`Contacts.kt`), and this card is a complaint. Asked and answered by the owner
  (2026-09-20).
  **Lifted, not repeated**: `groupForHome(lifted = …)` drops them from the hero and the sections
  and `buildHomeState` drops them from the overdue-routine rows, the way the hero is dropped from
  its section — so while a reminder is waiting it has no card down the list, and its swipe and its
  held menu are the alert's answers instead. The widget passes no `lifted` and goes on counting
  them among its "vencidos", which is what it should count. `homeCardIndex` mirrors the card as
  one row (`waitingRow`), whatever is on it.
- **The routines have a screen of their own, and Home keeps one line about them** (0.95.0,
  `ui/routines/`, `ui/home/RoutinesLine.kt`). `Routes.Routines` is reached from that line —
  a full-width row under the chips and over the hero, always there once the list has been
  read, because the owner asked for a door a thumb finds and not an icon in the header. With a
  routine whose span is up it turns the error wash and names it ("todavía no has hecho lo
  siguiente: mover el coche", up to three and then "y N más"); with nothing owed it is the
  neutral "rutinas periódicas · al día". Never amber: amber is what fires next, and this is
  what has not been done. `homeCardIndex` mirrors it (`routinesLine`). The screen
  (`RoutinesScreen`, `RoutinesViewModel`, `buildRoutinesState` — pure, JVM-tested) lists every
  row as the question the routine is — «¿He hecho «mover el coche»? → Sí/No», the answer at the
  end of the sentence, "No" in the error ink — with "hace 10 d · vence en 11 d" in mono and a
  thin track of the span under it (a routine whose count has not begun says "empieza en 5 d"
  instead: "hace" is a word about time that has passed, and none of it has). **A swipe to the right, held, is "sí, la he hecho"**: the
  same `SwipeableCard` Home's cards answer with, through the same door (`ReminderFiring.dismiss`,
  which under a routine is the reset), with a snackbar that says when it will ask again; a
  swipe to the left, held, deletes with Home's minute of undo (`UndoDeleteRow`); a tap opens the
  editor; a held press offers `ReminderActionsMenu` (pause, snooze where the deadline rang,
  clone, keep as preset). The chips are "todas", the app's own "vencidas" while any is, and the
  routines' tags in their own colours; a filter on something no longer offered clears.
  **"Sí" is a button** (0.107.0): first in the open card's footer, the swipe's own door
  (`markDone`), because the answer to the card's question was a swipe-and-hold, a held menu and
  a screen-reader action and none of those is a thing a thumb finds; not while it rests.
  **The list folds** (0.105.0), the way Home's does and through the same pieces: a small button
  over "Nueva rutina" toggles `AppSettings.compactRoutines` (its own flag — the two lists are
  read for different things), a tap on a card is the fold both ways, and the exceptions to the
  mode live in the ViewModel as a flipped set (`shownOpen`, shared with Home). A folded routine
  is its words and the track of its plazo and nothing else: what a folded list answers is "how
  much is owed, and how badly", which is exactly what a column of tracks says. Arriving from
  Home's overdue line opens the row it landed on (`expandRow`).
  **The screen carries the routines' own colour**: `routineColor` down the leading edge of every
  card (`RwilcoCard(rail)`, as Home rails a card in its tag's colour) and in the track while the
  plazo is still running — grey while paused. Before that it was grey cards with a grey hairline
  each, which said nothing until you read it.
  **An overdue routine is red from the edge in** (0.105.1): the rail, a wash of `errorContainer`
  under the whole card (`OVERDUE_WASH_ALPHA`, a tint and never a red card), the track at full
  strength — and folded away the track is `Strokes.track` rather than the hairline, because
  there it is the card's whole answer — and the **"No"** at the end of the line (0.105.2), which
  is the colour saying what it is. Only on a "No": a column of "Sí"s down the right-hand side
  would be six answers to a question the folded shape does not ask. The first cut said it with a 2dp line at 55% alpha, which
  on a phone at arm's length was the difference between pink and red and nothing else. "Nueva
  rutina" opens the editor as a routine (`Routes.Editor(routine = true)`: a week since the last
  time, with `routineActions`), on a form that says so — see `Since` under **The model**. A tap on a routine's prompt (next release) lands here
  (`MainActivity.DESTINATION_ROUTINES`).
- **A sheet answers a swipe with nothing rather than with a spring** (`NoBounce`, 0.63.0). A
  sheet already as far up as it goes has two things that overscroll — the content's own scroll
  and the sheet's own drag — and neither has anywhere to go, so a swipe upwards got two
  stretches and a rebound and said nothing whatever. Overscroll is how a *list* says it has
  ended; on a form whose end is a button in plain sight it is noise, and a screen that bounces
  at a repeated gesture reads as broken. `LocalOverscrollFactory provides null` around the whole
  `ModalBottomSheet` (the drag included, which is the louder of the two), for `SheetScaffold`,
  `TriggerKindSheet` and `PickSheet`. The refusal to settle into `Hidden` is untouched: that is
  a different mechanism and it is what a downward fling still meets.
- **A list inside a box says that it goes on** (`Modifier.scrollFade`, 0.63.0). A capped list
  whose rows divide neatly into the height it is given is the worst case there is: the last
  visible row ends flush with the bottom, nothing is cut, and it reads as a list that finishes
  there — the shorter the list the more convincing the lie, since there is no scrollbar to look
  for either. The edge that has list behind it is faded into the *container's own colour*, so it
  reads as the rows going under the edge rather than as a shadow, and only that edge: a fade at
  an end that really is the end says the opposite of what this is for. Paired with a
  `contentPadding` of about half a row — the fade says there is more, the half-row says how
  much. `NewReminderChooser` (where it was reported), the pinning panel and
  `RecurrenceListDialog`, which had no scroll at all past its cap.
- **A sheet's height is capped** (`SheetScaffold`, 0.49.0). The confirm row is outside the
  scrolling content so it can never sink below the fold — which was a wish, not a fact: a bottom
  sheet measures its content with no height limit (that is how a sheet taller than the screen can
  be dragged), so the `weight(1f, fill = false)` did nothing and the row was simply placed after
  however tall the content wanted to be. It held while every sheet happened to be short enough,
  and stopped the day the date sheet grew a row. It is bounded now to the height the slot is
  actually given, and — when it is given none — to the window less the sheet's own furniture (the
  drag handle above the content and the gap under the status bar); capping against the whole
  window instead asks for more room than the sheet has and clips the row all the same, only by
  less. With a real bound the weight means what it says.
- **Tags are administered from Home, and asked for in a dialog** (0.87.0). The editor's tag
  section is one horizontally-scrolling row — `[+]`, the tags on this reminder, the two most
  used, and the dots for the rest (`TagsSection`, `PickSheet`) — because tags are the part of a
  reminder most people leave alone and this used to be three or four rows deep between the words
  and the "cuándo". The `+` opens `TagNameDialog`, which also retires the `pendingTag` workaround
  the unfolding field needed (0.49.0: the field committed on losing the focus and "Guardar"
  cleared the focus on its way in, one snapshot too late, so a reminder saved straight from a
  half-typed tag was saved without it). A dialog is answered or cancelled; it cannot be left
  half-typed. Renaming, removing, ordering and writing one down live behind the `+` at the end of
  Home's row of chips (`TagsPanel`), the door the presets already have — the hold on a chip that
  used to be the only way there was a gesture nobody found. That `+` is *docked* rather than the
  row's last item, because the row holds every tag there is: at the end of it, it would be two
  screens away. `TagReuseTest` covers all three.
- The backup is the one row in the settings index that is not a fold (a group whose whole
  content is one link costs a tap and hides a row), so it is set like the headings it stands
  among — `SettingsLinkRow(topLevel = true)`, `titleMedium`, and `heading()` in the semantics so
  a screen reader walking the index by its headings does not step over it. In the same face as
  its neighbours, because the same word in a lighter one looks like a mistake.
- **Every "fix" button goes through `openSettingsPage`** (0.67.0, `ui/settings/SettingsIntents.kt`):
  a page this phone does not have — `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`,
  `ACTION_USAGE_ACCESS_SETTINGS` and the DND policy page are absent or blocked on plenty of OEM
  builds and on Android Go — opens the app's own page and says so in the snackbar, where it
  used to kill the app from a red row. Battery asks with the one-tap
  `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` dialog (the manifest carries the permission; a
  sideloaded app is allowed it) and falls back to the list; the list opened filtered to "not
  optimised", which this app is never in, so "Excluir" was a search. **And a muted channel is
  named** (`AlertReadiness.mutedChannelId`): the fix opens that channel's own page rather than
  the app's list of four channels wearing the same names. Every `alert_*` channel left on the
  phone is one the chosen tone and rhythm ring, because `ensureChannels` sweeps the rest —
  see the channels note under firing — so a muted one is a real problem, and the strip that
  used to say "1 cosa por arreglar" for ever about a tone nobody rang any more is gone.
- **Settings is an index, not a scroll** (`SettingsScreen.kt`, `SettingsGroup.kt`). Thirty-odd
  controls in one column is past every published ceiling for a settings screen, so they fold
  into ten rows, each carrying its own current value — the sound's name, "08:00–23:30", "3
  lugares" — and each opening where it stands. The rows are independent (closing one because
  another opened moves a header out from under the thumb that tapped it), all start closed, and
  a caret means "opens here" where an arrow means "goes somewhere else". Grouping is by
  meaning rather than by what happened to be adjacent: `NEW` is what a blank reminder starts
  as, `DAY` is the shape of the week, `PLACES` folds the permission and the saved places
  together because they were two sections saying the same thing.
  **And it can be searched** (0.124.0, `SettingsSearch.kt`): an index is only an index to
  somebody who knows where things live, and "no molestar" is a permission inside `ALERTS`, the
  quiet hours are inside `DAY`, and neither word is on the closed screen anywhere. The magnifier
  in the top bar swaps the title for Home's own `SearchField` (with this screen's question in it),
  and what does not answer is **not drawn at all** — every row takes a `matches` set and returns
  before it draws, which is one parameter at eleven call sites rather than eleven conditionals
  around them. `settingsMatches` is pure and JVM-tested, over the app's own `fuzzyScore`/`fold`
  (so accents and case do not matter), asked of the row's title and of a `<string-array>` of the
  words people actually use for it — the summaries are deliberately not indexed, because each is
  worked out where its row is drawn and a second copy would be eleven sentences to keep in step.
  `SETTINGS_INDEX` is the one place a new row can be forgotten, so a test counts it.
  Rows come back **closed**: what the search does is narrow eleven rows to the one that answers,
  and opening it is the tap it has always been.
- **A fold may never hide a phone that will not ring.** `AlertReadiness` (ten grants and
  blocks) and `PlaceReadiness` are held outside their cards so a closed row can say "3 cosas
  por arreglar" in the error colour with the badge to match, and the groups in trouble open
  themselves once on arrival. It is the only automatic thing on the screen, and the reason is
  that every one of those states fails silently. **Nor may Home** (0.48.0): the same readiness,
  re-read on every resume, puts a strip at the top of Home (`ReadinessStrip`, error colour,
  never amber) with "Arreglar" into Settings and "Ahora no", which remembers *these* problems by
  name (`AppSettings.dismissedAlertProblems`, `stripShows`, pure and tested) — a phone that
  breaks in a new way is told again. **What keeps that promise is pruning, not emptying**
  (`liveDismissals`, 0.48.1): a problem that has been fixed drops out of the set, so it is news
  if it comes back; emptying only at "todo en orden" meant that with one other thing still in the
  way, a channel muted a second time was never mentioned again. And **the default reading is a
  guess** (`AlertReadiness.read`): everything starts granted so no screen flashes red before it
  has looked, which means nothing may act on "all good" until a real read has landed — done
  blindly, every recomposition of Home threw away the "ahora no" that had just been given.
  **And the strip counts the location grant too** (0.109.0, `stripProblems`): "todo el tiempo" is
  the one permission that silences a place reminder, it lived in a card of its own in Settings
  behind a fold, and by the strip's own test — these are the things that decide whether a
  reminder *arrives* — it belongs with the other seven. Only on a phone with something to watch
  (`HomeViewModel.hasPlaceReminders`, off the whole open list rather than Home's chips: a routine
  is not on Home and its vouching circles need the grant just as much), and `null` there means
  "nothing to watch", which is not the same as ready. The reads themselves are **off the main
  thread** (`readAlertReadiness`, on `Dispatchers.IO`, and `rememberPlaceReadiness` with it since
  it is now asked on Home's hot path — with a `read` flag of its own for the same reason):
  binder calls on every resume of the screen somebody actually looks at. One consequence
  worth knowing: the groups in trouble now open themselves a beat *after* Settings arrives, and a
  test that toggles a group has to check whether it is already open (`EditorTourTest.openGroup`).
  The Do Not Disturb row is two rows now: the red one only under total
  silence (the one mode that blocks an alarm), and otherwise a plain offer to grant policy
  access in advance — total silence is what people put on for the night, and the grant cannot
  be given from inside it. That grant is read with the other ten (`AlertReadiness.policyAccess`)
  and deliberately not counted among them: it is an offer, not a fault. The channels that carry the grant in their id are re-made the moment
  it changes (`Grants.policyAccess` in `resyncIfGrantsChanged`).
- **"Probar una alerta"** (`TestAlert`, 0.48.0) is a real row ten seconds out with every action
  on, and **only ever one at a time** (0.48.1: a rehearsal nobody answers stays a row, and three
  taps while testing left three overdue cards, each with a net of its own a day later): saved and
  nothing else, so the scheduling watcher arms it, `AlarmReceiver` fires it and
  `AlertPresenter` shows it — the whole path the ten rows above are about, lock screen included.
  A synthetic reminder handed to the presenter would prove nothing (`AlertActivity` re-reads the
  row and drops one it cannot find). Its id is marked, and `ReminderFiring.dismiss` deletes it
  instead of finishing it: a rehearsal is not a thing that got done, and "Hechos" counts the
  week. **And it asks what to try** (`TestAlertCard`, 0.49.0): everything at once answers "does
  anything arrive", but the questions people have are narrower — the full screen over the lock,
  the alarm sound at alarm volume, the buzz in a pocket — and each wants the others out of the
  way, so the rehearsal takes the reminder's own action tiles. `ReadinessAndRehearsalTest` (device) watches the notification arrive and go. **"Vibración al tocar" is the same shape of
  problem in one row**: Android gates every app's touch feedback behind its own switch and there
  is no asking it nicely, so with that off ours can only ever turn the tick *off* — somebody
  turns it on, nothing happens, and the app looks broken. It gets the same red row and the same
  one button rather than a fix of our own: driving the motor ourselves would override a
  preference somebody set on purpose, and would feel worse than the haptics the phone has
  already tuned.
- Theme (`ui/theme/`): hand-authored dark/light schemes (amber `primary` = "what fires next"),
  `RwilcoTypography` on three bundled variable fonts (Bricolage Grotesque display, Manrope body,
  JetBrains Mono for times/dates), `RwilcoShapes`, tokens (`Spacing`, `Motion`, `Sizes`) and
  `Haptics` behind one setting. Trigger families (time / place / chance) have their own colours
  in `FamilyVisuals.kt` — a `color`, a `tint` for keycaps, a `wash`/`edge` for a trigger's own
  row in the editor, and `onColor` for text on a solid fill. Every card also carries a
  **rail** (`RwilcoCard(rail = …)`): a 5dp band down the leading edge, in **the colour of the
  reminder's first tag**, and nothing for an untagged one — a state Home already has a chip for.
  It started as the family of whatever fires next, which is the honest reading and the wrong one
  to look at: on a real list nearly everything next is a clock, so nearly every card came out the
  same blue and the rhythm the band exists for never appeared. A tag is what actually varies from
  one card to the next, and it is the person's own word for the thing. It costs nothing to be
  sure of, either — the tag hues already have the amber and the three family hues cut out of
  them, so a rail can never be read as a keycap. Drawn *inside* the surface, so the card's clip
  curves it into the corner; the hero has none (it already wears the amber); a paused card's goes
  grey with the rest of it. The keycap wash went up alongside it (0.22/0.14 → 0.28/0.18): beside
  a solid band the old one read as a grey-blue square.
  `SectionHeader` was raised to `titleMedium` at full contrast with the count in a pill for the
  same reason — on a screen of full-contrast cards, "Vencidos 1" in muted `titleSmall` was the
  least visible thing on Home and it is the one somebody is looking for. **A selected neutral control is
  inverted** (`onSurface` fill, `surface` ink: tags, presets, action tiles, segments, AM/PM),
  the same swap as the primary button, because three greys never read as "on"; a selected day
  is a solid disc of the time family. Plain `MaterialTheme`: material3 1.4.0 keeps the
  expressive theme internal.
- A card's one control is `HoldButton` (`ui/components/`): a control's own line and the verb
  ("Pausar"/"Reanudar", never a bare glyph, which reads as the state rather than the action), in
  one of two shapes — a 48dp disc with the verb underneath where the control is the point, and a
  `compact` pill with the verb beside the glyph on a card, at the end of the footer's read-only
  action glyphs. The pill is what it wears on Home: as a disc in the top row it took a column
  ~96dp wide out of the one line of the card anybody actually reads, and the reminder's own words
  were wrapping around it. It fires only after a 500ms hold, and what reports on the hold is
  `HoldOverlay` — the whole screen dimmed behind one ring filling in the middle of it, which
  is the one place no thumb is ever over. The overlay lives at the root of `RwilcoApp` and is
  reached through `LocalHoldOverlay`, because a control in the corner of a card cannot dim the
  rest of the screen from there; it only draws, so the touch it reports on still reaches the
  button underneath. A screen reader gets a plain click action instead: a double tap is already
  deliberate. `HoldButtonTest` (device) drives the gesture against a hand-driven clock.
- Home's swipes do not act on the swipe alone: opening the card past 35% starts a 500ms fill —
  the glyph fills like a glass of water — and only then does it take, so a card cannot be dealt
  with on the way past during a scroll. Letting go or sliding back empties it and nothing has
  happened, and a gesture that outlives the app being on screen is called off. The dismiss box
  is never allowed to settle at its dismissed end: the row is leaving the list anyway, and a box
  left resting there outlives the row (the list reuses it by key), which once handed a reminder
  back from "undo" frozen halfway across the screen. `SwipeableCardTest` drives the gesture
  against a hand-driven clock; `HomeSwipeTest` walks swipe → undo → swipe on the real screen.
  **And nothing moves until the hand leaves**: the glass fills under a thumb that is still on the
  screen, so acting there and then pulled the next card up into the space this one was being
  held in — and a reminder that comes back is worse, since it is dealt with, sorted, and lands
  back in the same place, so the card under the thumb turns into a different reading of itself.
  The row goes blank at once (the action has taken: the glass is full and the phone has said so)
  and keeps its height, leaving the hole it made; **the hole closes on the release**, when there
  is no finger left for it to move anything under — the card below sliding up as the row leaves,
  or this same one fading back in with its next moment on it, which is what a reminder that
  comes round again does. Left blank instead it stayed blank: the row is still in the list under
  the same key, and nothing rebuilt it until a scroll took it off screen and back. Which way it went is remembered from when the
  glass filled, not read off the box at release — by then the box is sliding back and would
  answer "neither".
- **A delete can be undone for a minute** (0.67.0, `HomeViewModel.pendingDelete`,
  `UndoDeleteRow`). A delete is the one thing on Home with no other way back — "hecho" is on
  the Hechos screen, a pause is a tap, a snooze is on the card — and its only door was the
  snackbar: four seconds, and replaced by the next one. Delete a card and swipe the next one
  "hecho", which is how a list gets cleared, and the first was gone with a vault restore as
  the only way back. The ViewModel keeps the last delete for `UNDO_DELETE_MS` and Home draws a
  row at the top of the list with the same undo; the snackbar is untouched, and `homeCardIndex`
  counts the row (`undoRow`) so a save still scrolls to its card. `HomeSwipeTest` deletes one,
  swipes the next, and brings the first back from the row.
- **"Vencidos" is ordered by the moment that got away, and says it** (0.67.0,
  `HomeEntry.missedAt`). Overdue entries tied on `Instant.MAX` and fell through to `createdAt`,
  so five overdue cards came out in the order they were typed, and the card itself read the
  rule ("09:00 · lunes") exactly as a future card's does — the heading was the only tell. The
  missed moment is the ring when there was one, else the alarm the phone slept through
  (`armedFor`), else the last moment the rules named (`lastMomentGone`, the safety net's own
  walk); oldest first, so the list reads from the past to the future like the sections under
  it; and `ReminderCard.MissedRow` says "debía sonar hace 3 h" in the error ink, ticking by
  the minute. `HomeSectionsTest` and `HomeStateTest` pin both halves.
- **The header gives up the name before the buttons** (0.67.0). A `Row` measures its unweighted
  children first, so the wordmark at 28sp plus the cog took what they needed and at a large font
  scale search, Hechos and diagnostics were clipped off the edge. The wordmark block is weighted
  with `fill = false` and ellipsises; the controls keep their width.
- **Held, a card says what can be done to it** (`ReminderActionsMenu`), and the menu opens at the
  **top of the screen**: a held press lands wherever the card is, which on a list is the middle,
  and a menu that opens under the thumb that opened it has to be read around the hand holding it.
  "Nuevo" can ask its question in the middle because by then the thumb is on a button at the
  bottom; this one has no such luxury. The reminder's own words are the title, because a long
  press does not say which card it caught. One action so far: **clonar**
  (`Routes.Editor(cloneOfId)`), a new reminder wearing this one's tags, rules, reading, actions
  and recurrence with **the words left blank and the keyboard already up** — the same `focusText`
  a preset with no wording uses, and for the same reason: everything else has been answered. A
  countdown is cleared on the way (`clearCountdowns`), so "dentro de media hora" copied at noon
  is half an hour from the save; nothing that *happened* to the original comes with it, because
  `toDraft` carries the shape alone. Nothing is written until Guardar. `HomeCloneTest` walks the
  hold → menu → editor on the real screen. **Since 0.47.0 the menu does the rest too**: hecho,
  pausar/reanudar and borrar as a row of three tiles under the title (the three answers a swipe
  or a hold already gives, here for the hero — which has no pause control of its own — and for
  a hand that would rather not swipe), then **posponer**, **quitar el posponer**, clonar, and
  **guardar como preset** (`Routes.Editor(cloneOfId, newPreset = true)`: the clone path with the
  words kept, because they are the name the shape is filed under). Posponer goes through
  `ReminderFiring.snooze`, the same door as the notification, and is offered **only where it is
  an answer** (`ReminderCardUi.snoozeOffered`, pure and tested): the reminder rang and nobody
  dealt with it since (`awaitingAnswer`), or it is already put off. A card whose moment is still
  ahead gets no offer — a snooze outranks every rule and is spent on its own, so putting a future
  reminder off to before its moment would ring it twice; moving a moment that has not come is
  editing. Every one of these says what it did in the snackbar at the top with an undo, the
  snooze's undo restoring whatever snooze the row had before. `HomeMenuTest` walks put off →
  let back → keep as preset on the real screen.
  **And "saltar la próxima" (0.51.0)**, for a reminder that comes back and is not ringing: the
  act is not new — a "hecho" given to such a reminder already spends its next round
  (`momentDealtWith`) — but "hecho" on something that has not rung reads as a lie, and the one
  honest word for it was nowhere, so the only way to miss one Tuesday of "cada martes" was to
  pause it and remember to come back. `ReminderCardUi.skipsMoment` (pure, tested) is the moment
  that would be let pass, said on the row as a hint; the act goes through `ReminderFiring.dismiss`
  like the swipe and comes back in the snackbar as "saltada" with the same undo. Not offered for
  a ring waiting for an answer: that answer is "hecho". The hero got the pause pill every other
  card had in the same release; it was the one card that could only be paused through this menu.
- **The month's name is a door (0.52.0).** `MonthCalendar` paged one month per swipe with
  nothing between that and typing, so a date a year out was twelve swipes. Tapped, the grid
  gives way to the year and its twelve months (`MonthJump`, stepped within `MonthGrid`'s pages)
  and a month tapped there turns the pager to it.
- **The three "cuándo" chips everybody starts with stay (0.51.0).** `QuickWhenRow` used to
  *replace* "en 30 min / esta noche / mañana por la mañana" with the shapes learnt from history
  the moment there was any, so "esta noche" was gone for good after the first reminder ever
  saved. They are merged now — suggestions first, then whichever starters none of them already
  amounts to (`shapeOf`, made public for it), six at most.
- **The words say when (0.56.0, `WhenInText.kt`).** "Sacar la basura mañana a las 9" carries
  its own trigger, and asking for it again through a tile and a sheet was asking somebody to
  say the same thing twice. `whenInText(text, now, zone)` — pure, Spanish and English always
  both, `fold`ed so accents and case do not matter — reads the sentence for a length ("en 20
  min" → `Countdown`), a day counted ("mañana", "el jueves", "en 3 días" → `RelativeDate`), a
  day pointed at ("el 26", "el 3 de septiembre" → `AtDateTime`/`DayRandom`), an hour alone (today
  while it is ahead, else tomorrow: `reanchor`'s rule) or something that comes back ("cada
  martes a las 8", "todos los días", "every other day" → `Recurrence.Calendar`; "cada 6 horas" →
  `Recurrence.After`). A repeat outranks a moment in the same sentence and a length outranks an
  hour beside it. **It is an offer and never an act**: `EditorUiState.understood` is re-read on
  every keystroke and offered (`understoodOffer`) as the *first* chip of `QuickWhenRow`, wearing
  a quote glyph so it reads as a reading of the text and not one more habit — a moment only
  while there is no rule, a repeat only while "Vuelve" still says no — and the tap goes through
  `commitTrigger`/`commitCalendar` like a sheet's result. The words are never rewritten. What it
  refuses is a bare number: "las 3 bolsas" is not three in the morning, an hour needs "a las",
  "at", a colon or an am/pm, because a false chip costs trust in every chip after it and a false
  silence costs one tap on a tile. `WhenInTextTest` is the table; `WhenChipTest` walks the
  screen.
- **The words also say where, and for how long (0.175.0).** The first piece of reminders by
  voice (see the plan of 2026-10-11): what a voice will say is what the text already reads, so
  the reader learnt it first and the editor's chip gets it for free. **Places**: `whenInText`
  takes the saved places (`places`, default none) and reads the four readings the place sheet
  offers — "cuando llegue a / al llegar a" (doorway in), "cuando salga de / me vaya de" (doorway
  out), "mientras esté / cuando esté / estando en" (inside, a state, as a place nearly always
  is), "mientras no esté en / cuando esté fuera de" (outside) — and the English of each. Only a
  place somebody saved can be named, so "limpiar la casa" is nothing; the name is never turned
  into a pattern (a label is the person's words, and a bracket in one would be a pattern nobody
  meant — on ICU, possibly one that throws), so a fixed lead finds the preposition and the label
  is a plain prefix after it, with or without an article, longest label first. The rule carries
  the place's key (`placeId`), as one chosen in the sheet does. **Stretches**: "esta semana" →
  `DateRange(today, Sunday)` (the owner's reading, 2026-10-11), "la semana que viene", "este
  finde" (Saturday–Sunday, or what is left of the one under way), "el finde que viene" (the one
  after that), "este mes", "el mes que viene" → `DateRange`; "en algún momento de hoy" →
  `DayRandom(today)`. Plain "hoy" still needs an hour. Order: the clock first (a repeat, a
  length, a day, a date), then a stretch — offered only with no hour beside it, two answers to
  one question being no answer — then the hour, and a place last, so no sentence that offered a
  chip before offers a different one now.
- **A reminder said out loud (0.176.0, `Spoken.kt`, `ui/voice/VoiceSheet.kt`, `voice/`).** No
  model of any kind: the owner's phone (a Pixel 8 Pro) is outside Gemini Nano's API, a bundled
  small model is thirty-odd times the APK, and the sentences people say to a reminders app are
  the closed vocabulary `whenInText` already reads. So `readWhen` is `whenInText` with *where in
  the text* each part of the answer was said — `Words` folds a character at a time and keeps
  each one's origin, because `fold` trims and an NFD accent is two characters that come out as
  one — and `hear(text, now, zone, settings, here?, hereLabel)` takes the "when" out of the words
  ("comprar pan cuando llegue a casa" → "Comprar pan", with the small words that only tied it on:
  "para el sábado") and answers `Heard.Read(Spoken)`, `NeedsHere` ("cuando me vaya de aquí" — a
  circle round a fresh fix, `hereCircle`, the snooze's own "aquí", and the side seeded ENTER
  after the save as the snooze seeds it) or `Unsure(NOTHING | PARTIAL | NO_WORDS)`. **A
  half-reading is never written**: what is left of the words is checked against the readers' own
  vocabulary (`soundsLikeWhen`, every pattern `whenInText` holds plus the place leads), so
  "mañana cuando llegue a casa" — read as tomorrow, a doorway left over — goes to a person.
  Routines too: "rutina: …" at the start, or "desde la última vez / desde que lo haga", turn
  the repeat into `Recurrence.Since` (a week when none is said, as the editor opens one; nothing
  a routine cannot be — weekdays, an hour, a moment). `Spoken.toReminder` settles the rules the
  way a one-tap preset does and refuses anything `warnings`/`recurrenceWarning` would flag
  (but `BetterAsCondition`): written unseen means nothing to warn about. Actions are the
  person's defaults (`routineActions` for a routine). The app side: `PlatformListener` is
  Android's recognizer *on the phone* when it can be (API 31+; a missing language pack is asked
  for on 33+ and that sentence goes to the ordinary recognizer, offline preferred), behind a
  `Listener` a device test fakes (`VoiceInput.factory`); `voiceStep` is the sheet's pure state
  machine; `HomeViewModel.fromVoice` writes or says why not, and `preview` gives the sheet the
  reading as the words arrive, in the editor's own coloured sentence. Written → "Creado" with
  Deshacer/Editar in the sheet for four seconds; anything else → the editor with the words and a
  line saying why. Three ways in: a floating microphone button beside "Nuevo" **held for
  `HOLD_MILLIS`** like "hecho" (`VoiceDoor`, the owner's call — a microphone must not open under
  a resting thumb; a full-width row at the top of Home from 0.176.0, moved in 0.195.0 so the left
  thumb reaches it with the phone in the left hand), the "Dictar" launcher shortcut (`ACTION_DICTATE`; it costs the preset shortcuts one
  slot, `STATIC_SHORTCUTS`), and a 2×1 widget that shrinks to the mic alone (`DictateWidget`,
  a tap: a launcher cannot report a hold). `RECORD_AUDIO` is asked on first use. `DiagLog`
  notes the shape of each outcome under `voice`, never the words. `SpokenTest`, `VoiceStepTest`,
  `VoiceDictationTest` (fake ear, through the real sheet and Home).
- **Sentences with more than one "when" (0.177.0, `SpokenGrammar.kt`).** `composeWhen` cuts the
  sentence at the words that join clauses — "o", "y", "y sólo si", "a la vez", "y luego" —
  except inside a phrase with a "y" of its own ("entre las 5 y las 7", "a las 9 y media", "los
  lunes y jueves", `HOLDS_A_Y`), and a join only counts when a "when" touches it on both sides
  (`touchesEnd`/`touchesStart`, small words and punctuation aside): "comprar pan y leche cuando
  llegue a casa" keeps its "y", and the clauses either side are read as one. Each clause is
  read until nothing is left (`readClause`, peeling one piece at a time): the readers only a
  spoken sentence needs first — a doorway with its rate ("al llevar 10 min en Casa", and "10 min
  después de llegar a Casa", the way the app says it back since 2026-11-04), a bare rate, a speed (with its "si"/"cuando"; bare only after "sólo
  si"), a timer and an "antes de las 22", chance ("tres veces al día"), date spans ("del 1 al 15
  de octubre"), "hasta el viernes", windows ("entre las 18 y las 22"; one to seven with nothing
  beside it is the afternoon's), kinds of day and days of the month (only beside another
  "when"), weekdays as a fence after "sólo si", a saved window by its name, and a part of the
  day *as a window* where a place, a stretch or "sólo si" makes it a fence ("al llegar a casa
  por la tarde") — then `readWhen`. A place said with only its preposition after one said in
  full ("en el gimnasio o en la oficina") is read the same way (`elliptic`). **The rules**
  (`rulesOf`), the owner's readings: "o" is ANY; "sólo si" fences the rule before it (a state's
  `asState`, a saved place keeping its key); plain "y" with one moment and states is one fenced
  rule, with only states is TOGETHER, with only moments is ANY ("a las 9 y a las 21" rings
  twice); "a la vez" and "y luego" are TOGETHER and ALL; "las dos cosas", "lo que pase antes",
  a trailing "a la vez" say the set in so many words (`MARKERS`). "O" and "y" in one sentence,
  a fence with nothing to fence, a rate or a speed with no doorway before it, two repeats, two
  deadlines: `Ambiguous`, a person decides. A deadline applies to a set (`deadlineApplies`) and
  beside one rule a window becomes its fence; a calendar with the one date said beside it starts
  there ("el 3 de marzo cada año"), unless their hours disagree; fences with no rule go on the
  calendar; "tres veces al día" is `ByTrigger`. **One day of several (0.214.0, `anyDayOf`, the
  owner's call of 2026-11-19):** "cualquier día de lunes a jueves", "algún día entre semana",
  "any weekday" is one day, never a series — read before anything takes the days for a calendar
  or a fence, and composed on its own: the first of those days from the start said ("a partir del
  1 de febrero", `saidAsStart`) or from today whose stretch is still ahead, written as
  `DayRandom(day, window)` with the window said beside it. Beside anything else, or beside a date
  not said as a start, it is `Ambiguous`; Gemini is told the same, and its DAY may carry a
  window. Without "cualquier día" a run of weekdays is still the series it was ("fichar de lunes
  a viernes"). How to be told is said with the rest ("con
  pantalla completa", "que suene hasta que conteste", "sin sonido", "solo una notificación",
  `SpokenActions`, applied to the person's own defaults). `hear` asks for a position only when
  the rest would be written (it reads once with a stand-in for "aquí"). A reading `toReminder`
  refuses goes to the editor **with the reading in it** (`spokenFormJson` → `Routes.Editor
  .spokenForm` → the saved-form restore), warning in view. `SpokenCompositionTest` is the table;
  `SpokenRoundTripTest` fills the editor's own sentence templates from both `strings.xml` and
  hears them back.
- **Gemini, when the grammar cannot read it (0.178.0, `SpokenJson.kt`, `voice/GeminiClient.kt`,
  `voice/GeminiStore.kt`).** Opt in, in Settings › Voz, with the person's own key (a free AI
  Studio one; the owner accepted that the free tier lets Google use what is sent). Asked only for
  `Unsure(NOTHING | PARTIAL)` — never for a sentence that is only a "when". What goes: the text,
  the moment, the person's hours and the *names* of their saved places and windows
  (`geminiInstruction`) — never audio, never a coordinate. The answer is held to a flat schema
  (`geminiSchema`: one event per rule, a kind and the fields it uses, the places an enum of the
  saved labels built for each request), read by `GeminiReading.toHeard` — a place must be saved,
  every date and hour must parse — and then through **the same gate** as the grammar
  (`Spoken.toReminder`). And it is **proposed, not written** (`VoiceState.Confirm`, "Guardar" /
  "Editar"; the owner's call): a guess is seen before it exists. "Guardar" settles it again at the
  tap. The client is plain OkHttp, no SDK: the key in `x-goog-api-key`, no redirects followed, a
  "latest" Flash-Lite alias first and named models after it, the next tried only on a 404; a
  refused key says so (Settings is where it is fixed), anything else is "no answer" and the
  editor takes the words. The key lives in its own DataStore (`rwilco_voice`), out of the
  settings and so out of the vault, as the vault's own token does. `GeminiReadingTest`,
  `GeminiClientTest` (MockWebServer), and `VoiceDictationTest` with a fake answer
  (`GeminiInput.ask`). **"Probar la clave" (0.180.0, `voice/GeminiCheck.kt`)** asks one sample
  sentence exactly as a dictation would — same instruction, schema and models — so "works" means
  dictation will (the person's settings and places, as a dictation sends them). It tests the key
  in the field without saving it; `GeminiCheckState` remembers which key a result was for, so an
  edited key shows none, and deleting the key or switching Gemini off cancels and forgets a test.
  `GeminiCheckTest`, `VoiceSettingsTest`.
- **A bare hour is a waking one (0.179.0, the owner: "favorece siempre horas despierto, yo no
  pongo recordatorios cuando estoy durmiendo").** An hour from two to eleven said with nothing
  to settle its half of the day — no am/pm, no "de la tarde", no part of the day, no leading
  zero — is *open* (`isOpenHour`, `Hour.twin`); one is lunchtime and twelve is noon, as ever. With a
  day (`mañana a las 5`, a date, a calendar — judged on the first day it rings on) it is the hour
  as said when that is inside the person's waking hours on that day (`DayShape.wakingOf`, weekend
  hours included), the other half when only that one is; alone it is the next of the two to come
  round among the waking ones (`a las 9` at 15:00 is tonight). The same rule reads a bare window
  as a whole (`windowOf`: as said, the end twelve hours on, or both — the first that runs forward
  inside waking hours) and a bare "antes de las 5" (`awakeHour`), and Gemini is told it. The
  editor's chip follows it too, so typed and dictated agree: `whenInText` takes the `DayShape`.
  The reading not chosen travels with the reading (`Reading.twin`, `Piece.When.twin`) for one case:
  "a las 9 y a las 21" — the nine alone was tonight's, which the 21 already is, so the composer
  turns it into the other nine instead of writing one rule twice (and when there is no other nine
  to turn to — "hoy a las 9 y a las 21", the morning gone — the sentence goes to a person); and a
  calendar that only agrees with an open hour by reading it as the evening's is two hours a day
  after all. A bare window that runs forwards nowhere stays the overnight it was said as.
- **The ways people actually say it (0.181.0).** A corpus of ~200 dictations was run through
  `hear`, and what it missed — or worse, read by halves and wrote with the rest of its "when" left
  in the words ("…y media", "Fichar todos") — is now read, by the chip's own readers wherever the
  chip benefits too: an hour's fraction in a length ("una hora y media", "in 2 and a half hours",
  `IN_HOURS_AND`), the minutes around an hour ("menos cuarto", "y diez", "21 horas", "en punto",
  "sobre/hacia/a eso de las 5" — about five is five; `ES_TIME`, `EN_PAST`, `fractionOf`),
  midnight, "temprano" right after a day and "a primera hora" (the morning's hour, `EARLY`), a
  weekday with its number ("el lunes 14" is one date, the first that is both within three months —
  `weekdayDateIn`; one that never meets is no reading), the end and start of the month, a month
  alone or a third of one ("en septiembre", "a finales de octubre", `monthStretch`), the nth
  weekday and a day of every month (`MonthlyOn.Nth`/`Day`, `monthly`), a run of weekdays and the
  kinds of day as a weekly series when said as one or beside an hour ("de lunes a viernes a las
  8", "entre semana a las 8", "every weekday"; alone, "los fines de semana" may be the thing),
  plural parts of the day ("todas las noches"), and getting up / going to bed by the person's own
  hours (`readRoutine`: the day's waking start, half an hour before its end — a Friday's bedtime
  past midnight is Saturday's small hours). Spoken only: more lead-ins ("que no se me olvide"),
  "la próxima vez que" and going to / passing by / being near a place as the doorway in, bare
  "hoy" as what is left of today, and kinds of day as fences only where a fence is being said.
  **A reading now says how it was read** (`Heard.Read`): `parts` — where in the sentence each
  "when" was said, with its family (`HeardSpan`); `doubts` — words left in the reminder that
  sound like a "when" nobody read (`doubtsIn`: words only ever about time anywhere, or an ordinal
  or "cada" right beside a "when"; kept to words that are rarely the thing itself); and
  `alternatives` — the other half of an open hour, for one rule or one calendar, only when it is
  a waking hour too and passes the gate. `SpokenPhrasesTest` is the corpus as a table.
- **Checking what was written (0.182.0, `ui/voice/VoiceSheet.kt` `CheckView`, `voice/VoiceState.kt`
  `VoiceCheck`).** The owner asked that a dictated reminder be easy to check against what was
  meant. "Creado" is now the reminder as Home will show it — its words and each rule as the card's
  `TriggerRow` (with "o"/"y"/"a la vez" between rules), the recurrence and deadline rows — and when it
  first rings ("Sonará mañana a las 08:00 · en 11 h", from `nextFire`; just the distance under a lone
  moment's row). Under it, the sentence as heard with each "when" in its family's colour, how it was
  said dimmed and the doubts underlined in the error ink and named ("No sé si «antes de» cambia
  cuándo suena"); `VoiceCheck.marks` lays them, clamped, JVM-tested. The other reading of an open
  hour is a neutral chip: it is written under the same id (`useAlternative`), so the undo and
  "Editar" still find it, and the one it replaced becomes the chip (`VoiceCheck.swapped`). **The
  sheet goes by itself only when there is nothing to look at twice** (no doubt, no alternative): after
  six seconds, the countdown a bar running out along "Listo", stopped for good by any touch on the
  sheet (the owner's call). Otherwise it waits for "Listo". Gemini's guess is shown the same way
  before "Guardar". `VoiceStepTest`, `VoiceDictationTest` (an alternative chosen; a doubt that waits).
- **Gemini when the grammar is not sure (0.183.0, `HomeViewModel.refine`, `VoiceCheck.refined`).**
  The owner: as clever as possible without Gemini, and Gemini when unsure, saying so — "piensa que
  gemini puede fallar o tardar en responder". So a reading **with doubts** is still **written
  first**, as any reading is, and Gemini is asked beside it ("Creado · mejorando la captura con
  Gemini…", a progress bar, the sheet not closing by itself meanwhile). Its answer goes through the
  same gate, settled at the moment the sentence was written, and only ever *offers*: the same
  reading (`sameReading`: words with case, accents and punctuation aside, and the same rules, set,
  recurrence, deadline, actions) clears the doubt ("Gemini lo ha entendido igual"); a different one
  is shown as a whole sentence with "Usar esta" (`VoiceAlternative.Kind.GEMINI`), never applied
  unseen, and once used the grammar's own reading is offered back (`ORIGINAL`; the other half of an
  open hour, which belongs to the grammar's reading, is hidden meanwhile); no reading or no answer
  within `GEMINI_PATIENCE_MS` (8 s) leaves it as written and says so. The unsure path (nothing
  written yet) waits the same 8 s at most, and offers "Escribirlo yo" while it waits. Offline
  (`isOnline`), Gemini is not asked at all. Letting the sheet go cancels the ask; the reminder stays.
  `VoiceStepTest`, `VoiceDictationTest` (an offer used; a Gemini that never answers; the editor
  while it thinks).
- **The review round over 0.181–0.183 (0.183.1).** Two reviews, one over the grammar with probes
  against the old build and one over the sheet. Grammar: "sobre/hacia/para las N" is an hour only
  when what follows ends it (`saysAnHour`: nothing, a small word, a when, an infinitive) — "para las
  4 personas" counts people; a weekday or "el" before a number is not a date when an am/pm or a
  plural follows ("saturday 10 am", "el sábado 3 barras de pan"); a getting-up or bedtime calendar
  takes a typical working day's hour, and a series whose every night goes past midnight is not
  read; "los días 1 y 15 de cada mes" is not the 15th alone; "el primer/último día de cada mes" and
  "el último viernes del mes" (once, `nthOnceIn`) are read; "desde hoy", "a partir de" go with the
  day; twelve and one said with the night are 0:00 and 1:00; a nap is not bedtime; midnight with a
  day is the end of that day; "y diez" holds its "y" among joins; a daily's other half is offered
  when it is awake on any day it rings on; ages, durations, "cada", "mediodía" are no doubts; bare
  "hoy" is not read beside an hour that the chip would not take. Sheet: every change to `_voice`
  that does not come from the ear is a pure step applied atomically (`refinedWith`, `choosing`,
  `refiningStopped`, `MutableStateFlow.update`), so a late Gemini answer cannot bring back a sheet
  closed meanwhile nor undo a choice; "aquí"'s position travels with the reading it was drawn for
  and Gemini reuses it; once Gemini's reading is chosen the grammar's marks and doubts are not shown
  as if they described it; the auto-close follows the accessibility "time to take action" and never
  runs under a screen reader, and the touch that stopped it survives a rotation; a chip whose moment
  has gone is withdrawn rather than written.
- **A dictated reminder is not lost on the way back to Home (0.184.0, the owner's ask).** When the
  sheet of a written reminder goes — "Listo", by itself, or swiped away — Home goes to its card,
  opens it (compact Home too) and marks it for a moment: the `JustSaved(created = true)` answer a
  save from the editor already gets, through a `dictatedId` HomeScreen keeps for the purpose. Not
  after "Deshacer" (nothing to go to) or "Editar" (the editor's own save does it), and not for a
  routine, which has no card on the list. `VoiceDictationTest` puts fourteen cards before it.
- **Dictation listens until "Terminado" (0.186.0, the owner's ask: say it calmly, with pauses).**
  Android's recognizer stops at the first pause; `PlatformListener` starts it again at once, so a
  pause only closes a stretch (`VoiceEvent.Segment`) and the next is heard on; `stop()` asks for the
  last one (`Final`). Five rounds in a row that end at once with nothing in them are a broken
  recognizer, said as one, not a loop. `VoiceState.Listening` keeps the stretches (`said`), the one
  being said (`partial`) and, after "Terminado", `finishing` — whatever the ear says on its way out,
  or nothing within `FINISH_GRACE_MS`, the stretches are the sentence (`Thinking.stretches`).
  Nothing ends it by itself, but no microphone is left open either: 30 s without a new word, or the
  app stopped (not a rotation), **pauses** it with the words kept — "Seguir" or "Terminado", never
  written unseen. The screen is kept on while the ear is open. `VoiceStepTest`, `VoiceDictationTest`
  (two stretches read as one sentence; a pause by leaving the app).
- **A dictation is repaired before it is read (0.187.0, `SpokenRepair.kt`).** Said calmly, people
  correct themselves, and both halves of "a las cinco, no, a las seis" are a "when" to the grammar.
  `repaired(stretches, …)` does what a listener does first: hesitations go ("eh", "mmm"; "bueno",
  "pues", "o sea" opening a stretch); a correction marker ("no", "mejor", "perdón", "digo", "quiero
  decir", "mejor dicho", "I mean", "sorry"…) takes out what it corrects — **only when something lines
  up**: the same two words opening both sides ("a las cinco, no, a las seis"), a "when" corrected by
  a "when" ("mañana, no, pasado mañana"; narrowed to the part the same word opens: "tomorrow at five,
  no, at six" keeps the day), one word in common after a marker that can only correct, a pause or a
  comma, or a word of substance ("comprar leche no comprar pan"); a correction with no "when" of its
  own keeps the "when" it reached over ("…mañana a las cinco, no, a Pedro"). Not after "si", "que",
  "pedir", an article…: "si no llueve", "pedir perdón", "comprar el pan, no el de molde" stay. A
  stretch opening with the two words the previous one opened something with is that thing said again
  ("comprar pan… comprar pan y leche"); a word or two said twice in a row is said once, never digits
  (a phone number). The grammar reads `text`; the sheet shows `heard`, the reading's offsets mapped
  back (`inHeard`) and what was taken out struck through, live while it is said and in the check,
  named in words for a screen reader; a check with something taken out waits for "Listo". Gemini is
  asked with what was said, since its second look is worth most where the repair went wrong.
  `SpokenRepairTest` (and the 700-odd sentences of the grammar tests left untouched),
  `VoiceStepTest`, `VoiceDictationTest`, `PatternsOnDeviceTest`.
- **The review round over 0.185–0.187 (0.187.1).** Two reviews, one over the ear and the sheet and
  one over the grammar and the repair, with ~150 dictations probed against the old build. Ear: a
  recognizer started again too soon (`ERROR_CLIENT`/`BUSY`/`SERVER_DISCONNECTED`) is replaced a
  moment later instead of ending the dictation; a stretch closes once even when the recognizer
  answers twice; one that breaks after words were said pauses with them kept; leaving the app
  closes the microphone on the spot (a stopped app's composition does not run its effects until it
  is back); nothing the sheet was doing moves it once it is leaving (a "Terminado" whose wait runs
  out under "Cancelar" no longer writes); the wait for the last stretch restarts on each new word;
  a missing language pack is asked for once per sheet. Repair: never after "y", "pero", "sino"…
  ("comprar pan y no comprar bollos" is a contrast); after a weak "no" one word in common needs a
  break after the "no" or a pause and a word of substance ("llamar a Ana mañana, no a Marta" stays);
  a stretch said again counts only word for word ("ir a la peluquería… a las 5" goes on); a "when"
  that reads as one with the one before narrows it ("el lunes, mejor a las diez" is Monday at ten),
  and a verb said again with only a "when" after it keeps its object ("llamar al médico, mejor llamar
  por la mañana"); a number for a number ("a las cinco, no, seis"); "espera", "actually", "bueno",
  "en realidad" only with a break after them; no repeats of numbers or names, no "mm"/"em". A rate
  is only read after a place was said, so "pasar 10 minutos fuera con el perro" is the thing itself
  again, a doubt; amounts that are articles ("take a minute") are no doubts. Marks no longer span
  struck words (`inHeard` gives pieces), and the editor gets everything said when something was
  taken out, since it shows nothing struck.
- **The ear listens through the pauses itself where it can (0.188.0).** Restarting the recognizer
  after each pause (0.186.0) loses the words said while it starts again — the owner's "y llevar 10
  minutos allí" kept arriving as the arrival alone. From API 33 `PlatformListener` asks for a
  segmented session (`EXTRA_SEGMENTED_SESSION` by `EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS`, five
  minutes): stretches come through `onSegmentResults` and the session ends with
  `onEndOfSegmentedSession` once `stop()` asks. A recognizer that ignores it stops at the pause and
  is restarted as before; one that fails before it is even ready is not asked again by that
  listener. Each listening ends with a `voice` diagnostics note — recognizer, mode (`segmented`,
  `restarting`, `segments asked, none given`), rounds, segments, errors — never the words, so the
  owner's report says which mode his phone runs. The grammar also reads what a lost start leaves:
  "10 minutos allí" after a doorway, "lleva", "estar allí 10 minutos".
- **The person's own words (0.189.0, `Vocabulary.kt`).** A recognizer trained on everybody's
  Spanish does not know "Vito" (the owner's wife). `vocabularyOf` gathers the person's words from
  what is already on the phone — names in reminders and routines (capitalised mid-sentence), every
  word of a keep-in-touch contact, tags, saved places — most used first, and they work three ways:
  asked for (`EXTRA_BIASING_STRINGS`, API 33, the first 50), chosen (five readings per stretch are
  asked for, and the one with most of them wins over the first; a tie keeps the first), and put
  right (a word the recognizer capitalised in mid-sentence — its guess at a name — that sounds like
  one of them, `soundOf`'s rough Spanish phonetics, is written as theirs). Never an ordinary word in
  lower case ("leche de vaca" whatever the contacts say about Baca), never the first word. Applied
  in `HomeViewModel.personal` to every partial, stretch and final, so the name is right as it is
  said. `VocabularyTest`, `VoiceDictationTest` ("Bito" → "Vito" once "Llamar a Vito" exists).
- **Putting a dictation right without leaving the sheet (0.190.0).** Beside "Lo que he oído", two
  ways: the pencil turns the sentence into a field, and "Volver a leer" reads the words as put right
  (`VoiceInputEvent.Reread`); the mic listens again *on from* what was heard (`SayMore`), so "…no, a
  las seis" corrects it through `SpokenRepair`. Both go through `Thinking`/`Listening` carrying
  `replacing`, and the reading is written under the same id — the undo, "Editar" and Home's
  scroll-to-card still find it; a re-reading that goes to the editor deletes the old one first, and
  Gemini's pending look at the old words is cancelled. A name put right by hand is learned
  (`fixesBetween`: words swapped one for one where the rest lines up, names only, keyed by the word
  before — "a visto" → "Vito", so "he visto" stays seen) into `AppSettings.voiceFixes` (newest 300)
  and applied by `Vocabulary.corrected` from then on. `VocabularyTest`, `VoiceStepTest`,
  `VoiceDictationTest` (fixed by hand and learned; more said onto the same reminder).
- **The review round over 0.188–0.190 (0.190.1).** Three reviews (code, ~190 probed sentences and
  edits, and a UX study). Learning: only what was *misheard* — a name that sounds close to what was
  heard (`soundsClose`, sound edit distance ≤ a third), or the same word capitalised mid-sentence —
  never a change of mind ("Comprar"→"Recoger", "la fontanera"→"Juan Pérez"), a small word, or a
  time or day. Vocabulary: only words the person writes capitalised are ever written in, so a tag
  never lowercases a word; `choose` counts each unusual name once, as written by the recognizer, so
  "más", "pilas" or a saved place's common noun never win over its first reading; a sound shorter
  than three letters, and common given names spelled right ("Sara", whatever is bought at Zara), are
  never corrected away; line starts, colons, dashes and list lines are not names. Repair: a marker
  opening a stretch ("Bueno, el martes") is asked about as a correction before it is taken for a
  hesitation. Grammar: "N minutos allí" alone and "lleva N" are a rate only right after the doorway
  (`endsWithDoorway`), so "pagar el parking 2 horas ahí" is not a stay. Ear: segmented sessions are
  given up only on a refusal of the very first round, a segmented round that hands over nothing is
  hollow, results after a segmented round's stretches are not taken twice, and the note is written
  once. A fix that goes to the editor opens *that* reminder with the new words (Back leaves it as it
  was) instead of deleting it; the state machine carries `replacing` through a guess, a failure,
  "Otra vez" and the editor. The vocabulary is rebuilt only when words, tags, places or fixes change.
- **Easier to use, from the UX study (0.191.0).** The sheet says "Preparando el micrófono…" with a
  hollow disc until the ear's `Ready` (`Listening.ready`), then fills it and gives a haptic, so
  nobody talks into a microphone not yet open; `voice` notes say how long the ear took to be ready
  and the answer to come after "Terminado". The two ways to put a reading right are chips with
  words ("Corregir texto", "Corregir hablando"), not bare icons. Shorter text while speaking and
  while paused. When the sheet goes with a reminder written, Home's snackbar keeps "Creado: … ·
  Deshacer" a moment longer — the auto-close is safe. A tap on the dictation bar (short of the
  hold) says "Mantén pulsada la barra para dictar" with a reject haptic. And commands said to the
  dictation, opening a stretch after a pause (`SpokenRepair.commands`): "borra eso", "quita lo
  último" take the stretch before away; "empieza de nuevo", "borra todo" everything before.
- **Correcting by touch (0.192.0, the owner: "lo de corregir tocando mola"; "grande, no pequeñita
  abajo").** "Lo que he oído" is a card of its own on a written reminder's sheet, the sentence at
  headline size, every word a link (`LinkAnnotation.Clickable`). A tap picks out the "when" or the
  correction it falls in, or the stretch the recognizer also heard otherwise, or the word, and a row
  of full-size buttons below offers: for words, what the recognizer also heard there
  (`wordAlternatives` lines the five readings of each stretch up word for word; the readings travel
  as `Listening/Thinking.readings` into `VoiceCheck.options`) and the person's names that sound
  like it (`Vocabulary.soundingLike`), filled and first, then "Escribir…" (the fix field, that word
  selected) and "Quitar"; for a "when", "No es un cuándo"; for a correction, "No era una
  corrección". Every choice is a `Reread` into the same reminder, learned as a hand fix. Words kept
  as words are marked by a word joiner between their letters (`LITERAL`, `literally`): invisible,
  matched by no reader and no repair marker, and taken out of everything written (`plain`) and of
  what Gemini and the editor get. `ReadingsTest`, `VoiceStepTest`, `VoiceDictationTest`.
- **The review over correcting by touch (0.192.1).** A sentence put right (by touch or by hand) is
  read again *with its pauses where they were* — `VoiceCheck.pauses` and `restretched` keep the
  stretch boundaries before and after what changed — since "borra eso", a start said again or a
  correction after a pause are about what a pause closed; and it keeps the recognizer's other
  readings (`VoiceCheck.readings`) for the next word put right. A tap is judged on the word without
  its punctuation ("mañana," picks the "when"); a "when" tapped offers what the recognizer also heard
  in it ("manzana"/"mañana"); a word of one letter kept as a word carries the mark after it; the fix
  field shows plain words (the selection mapped past the marks); "Quitar" is not offered for the only
  word. Words kept as words are no cue to ask Gemini (`mightSayWhen` skips them), and a reading with
  any of them never asks Gemini at all — the person has said how to read it.
- **The microphone opens while the finger still holds it (0.209.0, the owner: "empiezo a hablar
  demasiado pronto y la captura empieza con retardo").** The recognizer only started once the
  500 ms hold had gone through and the sheet was up, and the hold ends in a buzz that reads as
  "go", so the first words went into a microphone still opening. The ear is now Home's
  (`EarlyEar`, around the `VoiceInput.factory` one, made at first use so a device test's fake
  still takes): `VoiceDoor` watches its own press, and a press past any tap (150 ms) *warms* it —
  listening, what it hears kept — and the sheet's `start` takes it over as it is, replaying the
  ready and the first words. A press let go before the hold went through, or a hold whose sheet
  never took the ear (1.5 s), `cool`s it; `cool` never touches an ear the sheet took, and Home
  going cancels it. The sheet sends `VoiceInputEvent.Opening` before each `start`, so a new ear —
  a rotation's — is "Preparando" until it says it is ready, and while nothing has been heard the
  hint says to wait for the microphone instead of giving an example to say. The language pack the
  phone's own recognizer lacks is remembered per language for the life of the process
  (`noPackFor`; each sheet used to pay a failed round for it), while a segmented session refused
  is given up only for the listening it was refused in. The `voice` diagnostics note now says how
  long the recognizer took to be ready. **The review round with it:** every recognizer callback
  answers only while its recognizer is the one listening (a recognizer kept for its language pack
  shared the round's flags with its replacement); a segmented round's results come with no
  readings (a reading chosen for the empty stretch brought the sentence back and it was written
  twice — `personal` also leaves an empty stretch empty); a refusal counts on *that recognizer's*
  first round; rounds that keep ending at once while asked for a segmented session are asked the
  old way before the ear is called broken; and a language fallback after "Terminado" ends rather
  than opening a second microphone. `EarlyEarTest`, `VoiceStepTest`, `VoiceDictationTest` (the
  held door opens one ear; a tap opens none; a sentence sent again at the end is written once).
- **A held stepper keeps counting (0.51.0).** A step is one unit on purpose (three minutes has
  to be sayable, and the countdown sheet says why), and the price was seventeen taps from thirty
  to forty-seven. `Stepper` repeats after `Motion.holdRepeatDelay`, quickening to
  `holdRepeatFloor`, and swallows the click Material fires on release when the hold has already
  stepped; every repeat ticks like a tap so the thumb can count.
- **Each rule of a set carries a mark** (`RuleStanding`, pure): under ALL, ticked off or still
  to happen (`firedRules`); under TOGETHER, true at this moment or not — a window against the
  clock, a place against the watch's own memory of which circles the phone is inside, and a
  question mark when nothing has looked yet. **The mark answers two questions and keeps them
  apart**: the colour is the rule (green and filled when it is met), the shape is the battery
  (a pause instead of a dot when the watch is spending nothing on that circle,
  `TriggerRowUi.watched` ← `Gated.opensAt`). Which is what makes a green pause mean something —
  a circle whose gate is shut still knows where the phone is, because it is judged for free on
  the positions the other circles pay for; costing nothing and holding are not the same news. It changes back when the rule stops holding,
  because that is the whole difference between the two words, and it was invisible: a card said
  "todos" and nothing about what it was still waiting for. A moment under TOGETHER gets no mark
  — it is not a state, it is what rings when the states around it hold — and neither does ANY.
  **A resting set gets none either** (`restUntil`): dealt with and coming back on a span, its
  rules are not being asked at all, and what it waits for is the rest, which the recurrence row
  already says. The place marks would be worse than merely idle — the watch keeps a resting
  circle's last judgement on purpose (`Watching.remembered`), so a mark there stated last
  night's memory as this minute's fact.
- **A set of rules is drawn as a set** (`RuleTree`, `ui/components/`): a root carrying the
  reading's glyph, and a branch per rule hanging off a trunk. Three rows used to be three rows
  with a small grey word over them — and no word at all on the commonest reading — so "al llegar
  a casa" and "a las nueve" on one card read as a list, and a list reads as an OR whatever it
  means. The trunk is **dashed for "cualquiera"**, where the rows are alternatives and any one of
  them is the whole thing, and **solid for "todos" and "a la vez"**, where none of them means
  anything alone; the glyph separates those two — a list being ticked off for the one that
  accumulates over days, two overlapping circles for the one that has to be true at a single
  instant. The word is still only written for those two: "cualquiera" is what a list already
  looks like, and the glyph says it to a screen reader. Never drawn for one rule, which is not a
  set. `RuleTreeTest` renders the three side by side (`docs/screenshots/rule-trees.png`), for the
  same reason the standing marks have a test of their own: a dashed line and a 16dp glyph cannot
  be judged from the code.
- A card shows one row per rule, and — when the recurrence works out its own moments
  (`Calendar`, `After`, `MonthlyWeekday`) — a row for that too, last, because that is the order
  the two answer in. It is the only way a reminder whose whole arrangement is "cada 6 h" or
  "todos los lunes a las 9" says anything about when it rings: it carries no trigger at all, so
  without it the card was blank. Its second line says the part people get wrong — that the clock
  starts at the "hecho" and not at the ring, or that a calendar keeps its own dates — and a
  calendar's fences read under it exactly as a rule's do. `ByTrigger` gets no row: the random
  window above it already IS that answer.
- **The corner where things go wrong** (`Header`): beside the magnifier and the history there is
  a bug, and one tap puts the whole diagnostic report on the clipboard with a line to say so. It
  has always existed three screens deep in the settings, which is the wrong depth for the thing
  somebody reaches for at the exact moment the app has just done something inexplicable — by the
  time they have found it, the log has moved on. Built in `RwilcoApp` and not in Home's
  ViewModel: a report is a snapshot of the whole app, and that ViewModel knows about none of it.
- **The undo lives at the top of the screen**, which is the only part of it nothing else wants.
  At the bottom it landed squarely on "Nuevo" — the one button every screen puts in the thumb's
  way on purpose — so the price of being told a reminder was deleted was not being able to write
  the next one for five seconds. An undo is a thing to read; the reaching is the button under it.
  Pause and resume get one too (0.45.0): a paused card goes grey and slides to the bottom of
  the list, which from the middle of a scroll is a card that vanished, and the hold that did it
  was the same gesture as a pause on a different card.
  **Everything that can be deleted has one now (0.51.0).** Four rules governed the app's
  destructive acts — hold-to-confirm, snackbar-undo, a dialog, and nothing at all — and the
  last covered a preset, a saved place or window, a recurrence preset, a restore from the done
  list, the two logs and the curation panel. The rule is one: **an undo where there is an
  inverse, a question where there is not.** A preset comes back through
  `EditorEvent.PresetDeleted` and `RwilcoApp`'s host, because the editor's scope dies with the
  screen; a place or window goes back at the index it left (`restorePlace`/`restoreWindow`); a
  restored done reminder goes back *as the row it was* (`repository.restore`), not as one done
  now. Emptying a log asks (`ClearDialog`), and so does removing a tag from every reminder or
  hiding a phrase — in the row it is about (`ConfirmRemoveRow`, 0.229.0), as a sheet asks
  "¿descartar?" where its own buttons were (`SheetScaffold`): no dialog over a dialog — there is no row to put back from a rewrite of forty rows, and a hidden
  phrase has no door back through. A rename asks nothing: rename it back — **unless it lands
  on a tag that already exists**, which is a merge and has no way back, so it asks (0.132.0,
  `tagMergeCount`).
- **Home folds away** (0.64.0, `AppSettings.compactHome`). A small button over "Nuevo" takes
  every card down to a line: the words, one row of 16dp glyphs for what rings it and what it
  does, and the tags against the right edge. It is a way of reading the *list* — thirty cards at
  full height is a lot of scrolling to answer "what have I got on" — so it is a setting rather
  than anything per reminder, and deliberately **not amber**: amber is what fires next, and this
  button is about reading rather than about ringing.
  **The mode is the answer and the flipped cards are the exceptions to it**
  (`HomeViewModel.flippedCards`, `compact = compactHome != (id in flipped)`). Kept that way
  round because a reminder nobody has touched then never has to be listed at all, and because
  the toggle can empty the set — a mode that left yesterday's exceptions behind is one that does
  not quite do what it says. Screen state, in the ViewModel so it survives a rotation.
  **The tap is the fold, both ways** (0.71.0): a card opens out under it and closes back under
  it, and the form is behind a pencil in the corner of an open card — at the size every icon
  that *acts* is drawn rather than the 16dp of the read-only marks under it. Until then the tap
  meant "open out" on a folded card and "leave for the form" on an open one, so the same gesture
  on the same card did two unrelated things depending on what the card happened to be doing;
  and the one gesture the whole list answers to is now the one that costs nothing and undoes
  itself. Leaving the list is asked for by name. The hero is never folded, so its tap goes on
  opening the form and it wears the same pencil in its footer beside the pause: "the pencil is
  the form" has to hold on every card or it holds on none. The card carries an `onClickLabel`
  (`card_expand` / `card_compact`) because a screen reader cannot see which way it is about to
  go, and `Cards.kt`'s `editCard(words)` is how the instrumented tests ask for the form.
  What it costs is stated rather than hidden: a rule keeps its kind and loses its words, the
  standing marks go with them, and the pause pill goes (the held menu still has it). The hero is
  never folded — it is the one card the screen is about. The tags use `FittingRow`, which places
  what fits and marks the rest, because a `Row` that clips draws half a chip and "the first two"
  says the same nothing whether there are two or five. It reports the width it *used* so the
  compact card can hang it off the right edge — but never under the minimum it was measured
  with (0.70.0): a layout that under-reports is stretched back up by the parent with its
  contents **centred** in the difference, which is how one tag in the footer's `weight(1f)`
  sat 147dp adrift of the margin it was placed at. `FittingRowTest` holds both ends.
- **A save is taken to its card** (0.64.0, `homeCardIndex`). Editing the words leaves a card
  where it was, and Home keeping the scroll is exactly right there — that is what
  `HomeScrollTest` has pinned since the ordering was fixed. Editing *when* it rings moves it, to
  another section and sometimes to the bottom under "cuando ocurra", and then keeping the scroll
  means looking at where it used to be. The id travels on `EditorEvent.Saved` and is held in
  `RwilcoApp` (the editor's ViewModel dies with it, and Home's is a scope the editor cannot
  reach); Home scrolls to it **only when it is not already on screen**, because a list that
  jumps when nothing has moved is worse than one that does not move, and marks it for
  [MARK_MS] — a step brighter, not amber, since "the one you were editing" is not "what fires
  next". **A reminder that has just been *written* gets the other answer** (0.73.0,
  `EditorEvent.Saved.created` → `JustSaved`): there is no place on the list to keep, because a
  moment ago there was no card, so the list goes to wherever it landed whether or not it happens
  to be on screen, and that one card is opened out (`HomeViewModel.expandCard`, `shownOpen`,
  pure) — the words to read back and the pencil one tap away. "Guardar" ending on a screen that
  looks exactly as it did is the app saying nothing about the one thing that just happened, and
  with the list folded away the new reminder was one more line among the others. An **edit**
  keeps both the place and the fold: `HomeScrollTest` pins that half, `HomeCompactTest` the new
  one. The visibility test asks after the hero's key as well as the reminder's own
  (`HERO_KEY_PREFIX`), since the hero's row is keyed by its slot — without it an edit to what
  fires next threw the list to the top to "go to" a card already sitting on it. `homeCardIndex` is a **mirror of the order the LazyColumn is built in** — a column only
  knows the keys it has composed, and scrolling wants an index — so it is pure and pinned by a
  test rather than counted out at the call site where nothing would notice it drifting. The hero
  counts as a row: it is lifted out of its *section*, not out of the column, and a list scrolled
  well down has it off the top — which is exactly where an edit that gives a reminder the
  soonest moment on the phone sends it.
- **A card that is resting says when it comes back** (0.74.0). Reported from a phone: "los
  lunes" with "vuelve cada semana", swiped done on a Thursday, and the card went on saying it
  would ring on Monday. The swipe was right all along — `ReminderFiring.dismiss` spends the
  round, keeps the reminder ACTIVE and arms the Monday after, which `HomeSwipeTest` has pinned
  since 0.64.0 — but nothing on the screen said so, and two things were wrong with what it did
  say. First, every card row was asked for its next moment **from `now`**, while the reminder
  itself looks from past what it has spent and past its rest: the row named the very Monday
  that had just been dealt through. That expression had been written out twice, in `nextFire`
  and `nextWake`, and Home had a third version of it; it is one name now
  (`Reminder.rulesLookFrom`, pure) and the card asks it too. Second, a plain card has nowhere
  to *say* a moment — the rules describe every Monday, and past a week (`HERO_HORIZON`) a
  weekly reminder just dealt with is never the hero, which is the one card that says its moment
  in words. So the recurrence row — the row about coming back — answers "vuelve lun 14 sept
  08:00" in place of its "desde que la haces" line, for as long as the rest lasts
  (`ReminderCardUi.returnsAt`, null the rest of the time, because the rules speak for
  themselves then). The same fact reaches the snackbar the swipe leaves behind
  (`HomeEvent.Removed.comesBackAt`, read off the row the dismissal wrote rather than worked out
  again): "Hecho · vuelve el lunes 08:00" where it used to say the one word that reads as *this
  is over*. It is the same complaint the snooze row answers one round further out, and the same
  rule behind both: **a card may not say the opposite of what will happen.**
- Home: `HomeViewModel` combines the open reminders, settings, the tag filter and a minute pulse
  into `HomeUiState` (`buildHomeState`, pure and tested). The hero card's countdown ticks in its
  own composable (`rememberNow`) so nothing else recomposes. The magnifier has a flow of its own
  (`buildSearchState`, also pure): a keystroke must not put Home through grouping and next-fire
  again. Results replace the list while it is open; a reminder opens, a tag becomes the filter.
  **Before the first emission Home draws card shapes** (`ListPlaceholder`, static — nothing on
  Home moves on its own), never the empty state: `HomeUiState.loaded` is what separates "nothing
  to remember" from "not read yet", and a blank screen for the two seconds a cold start takes
  said the first. The empty state carries the invitation as a button ("Escribe uno"), the same
  door as "Nuevo". "Hechos" wears the same placeholder before its list arrives.
- **The top row goes away going down and comes back going up** (0.60.0, `HeaderScroll.kt`). The
  wordmark, the cog and the three icons were the list's first item, so wanting Settings from
  three screens down meant scrolling all the way back to a button that had not moved — the
  reach was the length of the list rather than the length of a flick. It is the Scaffold's own
  `topBar` now, moved by a `NestedScrollConnection`: **it travels by what the list actually
  consumed, and consumes nothing itself.** Both halves of that are the point — a list too short
  to scroll cannot have its row dragged off it, and while the row is leaving it moves exactly as
  far as the cards under it, so its bottom edge stays on the first card and no gap can open. A
  Material top bar would eat the scroll and shrink its own height instead, re-measuring the
  screen every frame of a drag; here the list's top padding never changes and a drag costs one
  layer offset. Let go of half way it finishes the journey it was on (`headerSettleTarget`), and
  while the magnifier is open the row is **pinned** — the field up there is what the thumb is
  aiming at, and it no longer scrolls away mid-search either. The arithmetic is pure and tested
  (`HeaderScrollTest`); `HomeScrollTest` walks it on the real screen.
  **And the top of the list is where the row lives** (0.63.0). Travelling by what the list
  consumed is what keeps the row glued to the cards, and it has one corollary: a list at rest at
  the very top consumes nothing, so a row hidden *while* the list is up there cannot be brought
  back by any gesture — the only way out is to scroll away and come back. Scrolling by hand
  never reaches that state (the two move 1:1 and arrive together), but anything that moves the
  list without scrolling it does, and `performScrollToIndex` in `EditorTourTest` is exactly
  that: the tour had been unable to reach Settings from Home for some releases, tapping a cog
  that was off the top of the screen. `show()` on
  `firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0`.
- **"Hechos" opens with a number and a fortnight**, not with a list: how many were dealt with in
  the last seven days in `displayLarge` — the one Material role this app sets in JetBrains Mono,
  the size a number is read at when it is the only thing being said — over `DayBars`, one bar per
  day for a fortnight (`countByDay`, pure and tested; until 0.150.0 `doneByDay` counted the
  finished rows by `finishedAt()`, and every hecho is counted now). A list of what got done answers "did I do it?"; this answers "how is it going?",
  which is the question somebody opens that screen with and which no amount of scrolling was
  going to answer — it was a title, two cards and half a phone of nothing. The bars are ink and
  never amber, an empty day is a dash on the floor rather than a gap, and the scale has a floor
  of three so a week with one "hecho" in it does not draw a full-height bar about a Tuesday.
  **Since 0.150.0 the number and the bars count every "hecho"** (`globalStats`, over every
  reminder's rounds — see "Rounds and streaks"), not the rows that are DONE: a pill taken every
  morning and a routine done every Sunday had never once reached the week's number. Under it, a
  line said only when it is good news — "N más que la semana anterior" when the week is up, and
  "N de M a la primera en el último mes" from ten hechos in the last thirty days, and only at
  eight in ten or better (`firstTimeIsGood`) — below it the number is not news, and the screen
  does not scold. The numbers are worked out in a try of their own, so a history or settings read
  that fails costs the numbers and never the list; they move with the day, not the minute. Then, before the bands
  (`DoneStats.kt`): **"Rachas en marcha"** (active, three or more, the top three, the best run
  beside it when different — a broken streak leads with the best one on the form), **"Nunca
  fallas"** (five closed rounds or more, none left undone or overdue; not the ones already on the
  streaks, whose row says the same), and **"Logros"** — the milestones earned, newest first, five and then "ver los N",
  and the nearest one still ahead ("Próximo: 30 seguidas con «X» · faltan 3", `nextGoal`). Every
  row opens its reminder. Only a contact's or an action-less reminder's hechos are counted and
  never ranked. The bands, the search and "vaciar" are about the rows, as before; the screen is
  empty only when there are no rows, no hechos and no milestones.
- **Achievements are earned once and kept** (0.150.0, `Achievements.kt`,
  `AppSettings.achievements`). Four families — so many in a row of one reminder (7, 30, 100), so
  many hechos (50 to 1000), so many finished weeks with five rounds or more and none left undone
  (1, 4, 12), so many done before they had to ring (10, 50; not routines, which are always ahead
  when on time). A week with a round still open does not count until it closes, because a milestone
  is never taken back. Worked out of the history (`achievements`) and merged into what is kept
  (`mergeUnlocked`, `SettingsStore.keepUnlocked`: only ever adds, keeps the earlier date, writes
  nothing when nothing is new), because what proves one does not last — the history is capped,
  finished one-offs are swept after three months, a reminder can be deleted — and "500 hechos"
  must not be un-earned by the sweep. Dated by the round that crossed the milestone, so what a
  first reading finds in months of history is dated in the past and is not news. The list is
  read element by element (`TolerantUnlocks`): a family a build has no word for drops itself,
  not the settings.
- The chip row is a `TagFilter` (`core-model/TagFilter.kt`), not a string: `Named` for a tag
  somebody typed, and three the app keeps for itself — `Untagged`, `Paused` and `Place`. Those
  three are not tags (never stored on a reminder, never suggested, never edited) and they appear
  **only while they have something in them**, at the end of the row, because "sin etiqueta" is a
  job to do rather than a filing category and a row that always ends in chips nobody can act on
  is a row people stop reading at the third one. `Place` is the one the app works out best: a
  place is the thing people write most and remember least — *¿qué tenía puesto para cuando
  llegue?* — and it is **the pin and no word at all**, in the place family's own green. A pin is
  what a place looks like everywhere else here, and that hue is one no tag can have (the tag
  circle has the three family hues cut out of it), so a wordless chip cannot be read as
  somebody's word for something. Only a *trigger* counts: a place used as a fence ("a las nueve,
  y sólo si estoy en casa") is a reminder about nine o'clock, and filing it under the places
  would answer a question nobody asked.
  Every real tag carries a colour worked out from its own name (`ui/theme/TagColors.kt`):
  nothing stored, so the same word is the same colour on every screen and after a reinstall.
  It is a **palette of sixteen hues in two shades**, not a continuum — two tags either get the
  same colour or a plainly different one, never one that is *almost* the same, which is the
  reading that helps nobody. The hue circle has four holes cut in it, the amber and the three
  family hues, so a tag can never read as a place or as the next thing due. The app's own three
  chips stay neutral: they are not somebody's word for something.
- Presets (`core-model/Preset.kt`, kept in `AppSettings.presets`): a reminder somebody makes
  often, by name — the words become the name, and the tags, rules and actions come with it.
  Nothing about a preset waits to ring, which is why it lives in the settings rather than the
  reminder table. Each gets a colour (`nextPresetColor` shares the eight out evenly;
  `ui/theme/PresetVisuals.kt` says what they are) because a preset is found by colour before it
  is read — the app's third and last colour job, and the only one that means nothing in itself.
  `presetsByPopularity` puts the ones actually used first. A preset's `name` labels the shape;
  its `text` is the optional wording a reminder made from it starts with — empty means the
  editor opens with the cursor in the words and the keyboard up (the one place in the app where
  it opens by itself, because a preset has already answered everything else), and set means the
  reminder arrives written. Home's "New" asks blank-or-preset
  (`NewReminderChooser`) **whenever a preset exists, pinned or not** (0.65.3). The friction
  pass (0.63.0) had it stop asking once a preset was pinned, on the argument that the row above
  the list had already answered — and the owner reported the menu as gone: the row is a
  shortcut to the presets *on* it, not the door to the rest, and the question is cheap next to
  a preset that cannot be reached. With nothing kept under a name there is no question to ask.
  Picking one opens the editor pre-filled (`Routes.Editor(fromPresetId=…)`) rather than writing
  the reminder outright, because a preset can hold a date that has since passed and the form is
  where that gets seen.
- **A save keeps the snooze, unless the edit re-decided the "when"** (0.63.0). It used to drop it
  every time, and the argument — editing re-decides when a reminder rings, so "recuérdamelo en
  diez minutos" from the old shape means nothing — is true of a change to the rules and false of
  every other edit: a snooze is an *instant somebody chose*, and it outranks the rules anyway.
  What it cost, reported from a phone: a reminder put off until the next evening was edited, lost
  the snooze, left the section the snooze had put it in for the bottom of Home under "cuando
  ocurra", and read as rung-and-ignored again — so the safety net went off at ten to seven about
  an alert answered the night before. `EditorViewModel` decides ("the when" is the rules, the
  match and the recurrence, the same shape of test `firedRules` already used) and `toReminder`
  only says what it is given. `snoozedToPlace` travels with it, which also retires the note in
  TODO.md about a wait at a place being dropped by an edit.
- **Removing a rule can be taken back** (`restoreTrigger`, `EditorEvent.TriggerRemoved`, 0.63.0).
  It was the editor's one destructive act with no inverse, and its bin sits one `IconButton`
  from the pencil that edits — so a slip cost a place with its radius dragged or a calendar with
  its end date, and the only way back was to build it again. The undo carries the *index* and
  the *recurrence*, because taking the last random window out clears `ByTrigger`: put back
  without it, the arrangement handed back is not the one that was removed.
- **"Mañana por la mañana" in the editor is `dayStart`** (0.63.0), which is what
  `Snooze.TOMORROW_MORNING` has always landed on and what the setting says in the same three
  words. It was nine o'clock written into `QuickWhenRow`, so the two controls disagreed the
  moment anybody moved their morning. "Esta noche" has nothing to read — `awake`'s far end is
  bedtime rather than the evening — and stays a named constant.
- **A sheet that greys its button says why, and cannot build what the save refuses** (0.67.0).
  `CalendarSheet` couples the end to the start the way `DateRangeSheet` always has — moving the
  start past a chosen end drags the end along, switching to "termina en una fecha" lifts a
  default that sits before the start, and `confirmEnabled` refuses the pair — because the
  save's `ENDS_BEFORE_START` arrived as "la forma de volver no está bien" with nothing on the
  sheet to point at. And the three sheets that went quiet with no word beside the grey button
  (a place with no name, a countdown of nought, a week with no day) carry the red line their
  siblings already had (`IntervalSheet`, `WeekdaySheet`). `LocationSheet` gives a permission
  refused twice its own `PermissionFixRow` with a door to the app's page, shown whether or not
  a pin is down: the coordinates used to take the refusal's line, so with a pin from a saved
  place the crosshair spun, stopped, and said nothing.
- Editor: `EditorUiState` + pure reducers (`EditorState.kt`, tested). A save replaces the whole
  row and deliberately drops the snooze and the armed moment — editing re-decides when a
  reminder rings — but carries `lastDealtAt` and `lastFiredAt`. The first is the anchor a
  recurrence counts from; the second is what makes a moment spent, and for an anchored
  recurrence it is the only thing that does, so without it a save hands back a moment already
  gone — on Home as "lo siguiente" in the past, and armed for an alarm that arrives at once. A toggle turns the form
  into a preset editor (`asPreset`); the same four cards, saved to the settings instead of the
  database. The form is four cards
  (`EditorSection`), each with an icon badge and its name — the words, the tags, when, what
  happens — because four headings down one flat column read as more text. Interactive edges use
  the `Strokes` tokens (a control's line is thicker and brighter than a card's) so the screen
  says what can be pressed. With more than one trigger a segmented control chooses between
  "cualquiera" and "todos". Text, tags and
  the "when" itself are offered before they are asked for — `suggestedTexts`/`suggestedTags`/
  `suggestedTriggers` rank what has been used before by how often and how recently (a 30-day
  half-life), and nothing is auto-focused, because a keyboard that opens by itself hides the list
  that would have saved the typing. A trigger is offered by its *shape*, never its instant: a
  length comes back as a length, an hour comes back re-hung on today or tomorrow, a place comes
  back whole, and a bare date has nothing to reuse. A repeating time is deliberately not offered
  back either: no tile opens one any more, and a chip that opens nothing is worse than a chip
  that is not there. Settings can also let `triggerKindsByUse`
  sort the five tiles, which is a favourite nobody has to keep choosing. A stored favourite that
  is no longer a tile (`DATE_TIME`, `REPEAT_TIME`) falls back to the date rather than opening
  nothing: the enum keeps every name it ever had, because one that loses a name loses the whole
  settings file with it. Each row shows
  `VISIBLE_SUGGESTIONS` of them and puts the rest behind `MoreChip` → `PickSheet` (a searchable
  list), because a row that grows with every reminder ever written stops being a shortcut.
  Holding one of those chips (the shared `Modifier.holdable`, the same 500ms and the same overlay
  as `HoldButton` — a watcher that consumes nothing, so the chip keeps its own click and only
  stands it down when a hold has just completed) opens `CuratePanel` to mend the list: the pure functions in
  `core-model/Curation.kt` rename a tag or a phrase across the reminders that carry it —
  returning only the rows that changed, and leaving `updatedAt` alone so a rename is not read as
  a use — while dropping a phrase only adds it to `AppSettings.hiddenTexts`, because the
  reminders that used it are somebody's history rather than a list to tidy. While a draft
  has no trigger, "when" offers the three answers people give most (in half an hour, tonight,
  tomorrow morning) as one-tap chips that append a rule without a sheet. `TriggerKindSheet` puts the kind
  chosen in Settings (`AppSettings.defaultTriggerKind`) first and marks it; the other five keep
  their order behind it. One configurator sheet per trigger kind under `editor/sheets/`, plus `ConditionSheet` for the
  "y sólo si" fences and `CalendarSheet`, which belongs to "Vuelve" rather than to the tiles and
  is where the whole calendar is built (how often, what inside that, when in the day, from when,
  until when, read back in the words the card will use); the countdown sheet produces an
  `AtDateTime`; the place
  sheet offers the places kept by name in Settings (`AppSettings.savedPlaces`, managed by
  `SavedPlacesCard` through the same sheet without the arriving/leaving choice) as one-tap
  chips — **copied, and keyed** (0.144.0). The rule keeps its own circle, so it rings by that
  alone and a place deleted in Settings takes nothing with it; beside the copy it keeps the
  place's fixed key (`SavedPlace.id` → `Trigger.Location.placeId`/`Condition.AtPlace.placeId`,
  written only when set), stamped by the chip, by "guardar este lugar" and by a snooze to a saved
  place, and dropped when the pin is put down any other way. An edit in Settings then asks
  "update everything that uses it?", listing the rows by their words (`movePlaceIn` in
  `Curation.kt`; `SavedPlaceMoveTest` on the JVM and on the device): *using* it is the key, or —
  for a rule from before keys — the same pin or the same name, and carrying it over stamps the
  key. The pin moves whenever the edit moved it; the radius and the name only where the copy
  still had the old ones. DONE rows are history and stay as written. A place kept before keys
  gets one worked out from what it is and where it sits (`withPlaceIds`, in the settings read
  path), the same on every read until the next write stores it. A moved circle is a new fence
  id, so its watch starts afresh. **Deleting** a place something still rings by asks too
  (0.145.0, `placeUsersOf`): the list, then "dejarlos" — each goes on with its own copy, its key
  pointing at nothing — or "borrar también", which is asked a second time ("¿Seguro?") because it
  deletes things; the snackbar's undo brings back the place and every reminder with its history.
  Nothing rings by it, nothing is asked, as before. The
  sheet also searches addresses through the platform `Geocoder` (`PlaceSearch.kt` — which tells
  "no such address" from "could not look", 0.132.0, since the geocoder needs a network), and asks every
  enabled provider at once for a fix (`CurrentLocation.kt`: fine *or* coarse is enough, the
  freshest last-known answers instantly, and nothing is refused because GPS alone had nothing
  to say indoors) and shows an
  osmdroid map (`OsmMap.kt`: pin by long-press, by search result or from one `LocationManager`
  fix, a crosshair button to centre on where you are, radius circle, inverted tiles on the dark
  scheme, tile cache in `cacheDir`). **A new place asks the phone where it is as it opens** —
  only when the permission is already given, because a sheet that arrives under a system dialog
  is a worse first second than a map with a crosshair on it, and that quiet fix loses to any pin
  chosen while it was in flight and says nothing when it fails — **it loses the pin, never the
  dot** (see below): where the phone is standing is true either way.
  **And the map says where the phone is** (0.63.0, `HereOverlay`): the blue dot, with a slow
  faint wave going out of it. **It is asked for on every opening of the sheet, and it has the
  watch's own memory behind it** (0.76.0). Both halves were the same mistake — the dot was a
  side effect of the *pin*: the sheet asked the phone where it was only when it was about to
  open on it (`initial == null && lat == null`) and only through the platform's providers. So a
  place that already existed opened as a circle on a map with nothing to measure it against,
  which is exactly the screen where "is this circle where I actually am?" is the only question
  worth asking — and on a phone whose platform providers answer slowly or not at all indoors,
  there was no dot even for a new one, while the app's own place watch (Play Services, a fix
  every quarter of an hour) knew perfectly well where it was. Now the sheet always asks
  (`locate(asked = false)`, which is already built to draw the dot and give the pin up the
  moment there is one, so an existing place is never moved), and the watch's last position is
  drawn at once while the platform is asked (`Fix.worthDrawing`, `MAP_FIX_MAX_AGE` — fifteen
  minutes, the watch's own cadence at its most awake). It is never the pin: a remembered
  position is for looking at, and what may be written into a circle somebody will be woken by is
  the stricter `speaksForHere`. Aiming a circle at a doorway is a question about the distance
  between *two* things and only one of them was ever drawn — the fix has never been a position
  on the map, it is written straight into `lat`/`lng` and becomes the pin — so `LocationSheet`
  now keeps it in a `here` of its own and hands it to `OsmMap` and `FullScreenMap` alike. The
  blue is a token (`hereBlue`) and the one colour in the app that means nothing in the app's own
  vocabulary: on a map it is the whole world's word for "you", and spending a family colour on
  it would paint "me" the same as "a place" — which is exactly the pin beside it. **The beat is driven from
  the composable and throttled**, and both halves were paid for. Reading an infinite Compose
  transition inside the `AndroidView`'s `update` re-runs that whole lambda — `pointsAsCircle`,
  the camera decision — every frame, for a dot; and the View-shaped answer, asking the map for
  another frame from inside `draw`, leaves a Choreographer callback pending for ever, which is a
  main looper that never idles. That one is not only a battery cost: no Espresso-driven test can
  synchronise with it, and `EditorTourTest` hung outright the first time the emulator had a fix
  to draw. So the frames come from `withInfiniteAnimationFrameNanos` — the clock the test
  framework deliberately leaves out of idleness — in a `LaunchedEffect` that exists only while
  there is a position, throttled to twenty-five a second, which is more than a wave crossing
  twenty dp in two and a half seconds can show. The overlay draws the phase it is handed and
  schedules nothing. The overlay is added once, in
  `init`, before the circle and the pin, so it can never end up drawn over the thing being aimed
  at. The one infinite animation in the app, and it is not on Home. **And the map opens on a circle
  that fits in it** (`zoomFittingCircle`): the zoom is worked out from the 260dp the map is tall
  and the circle it has to hold — never tighter than a 300-metre one, because the radius starts
  at 200 and the first thing anybody does is drag it. The four-bucket table it replaces was too
  close in at every bucket: 800 metres of circle in 476 metres of view, with the thing the sheet
  is *for* running off the top and the bottom. **The map is a share of the window now, and
  opens full screen (0.52.0).** 260dp was a letterbox on a tall phone; it is `Sizes.mapShare` of
  the window's height with 260dp as the floor, `OsmMap` takes its height from the caller and
  `zoomFittingCircle` follows it, and a button in the map's corner opens `FullScreenMap` — the
  same pin, the same long-press, the same radius (`RadiusControl`, shared) — for looking rather
  than aiming: panning out along a street to find the corner is what a map in a sheet cannot
  do. The dialog holds no state of its own; "Listo" only closes the door. **And a place made
  here can be kept** ("Guardar como lugar", `onKeepPlace` → `EditorViewModel.keepPlace`, which
  replaces a namesake because the chips are read by name): a saved place could only ever be
  made in Settings, and the condition sheet — which offers nothing but saved places — was
  unreachable until somebody had been there. `ConditionSheet` offers the place kind always now,
  with "Nuevo lugar" opening the place sheet in its Settings shape over itself, and tracks its
  choice by name rather than index so the chip that lights is the one just made. The countdown
  sheet produces a `Trigger.Countdown` (the note above saying `AtDateTime` was stale). The alert
  preview is `AlertScreen`, the same composable `AlertActivity` hosts under a full-screen intent.
- **The polish round** (0.69.0), the last third of the review: `UnderstoodChip` under the words
  as they are typed (the same chip the "Cuándo" card offers); the date sheet's next seven days
  by name after the four shortcuts; the pin panel's pencil (`PinPresetsPanel(onEdit)`) so one
  list pins and edits; `FullScreenMap(onLocate)`; the calendar's cells read "martes 14 de
  octubre, hoy"; `scrollFade` on `CuratePanel` and `PickSheet`; `SEARCH_LIMIT` said on Home when
  reached; the hero's tags through `FittingRow`; "Subir" raising the alarm stream itself;
  `InfoBadge(title)` naming its setting; `Trigger.Countdown` read in the app's zone; haptics on
  the header buttons, the FABs, the fold and the restore; `MonoStyles.tally` for the counts;
  `Sizes.glyphSmall/glyphMedium/dialogMax` and `Tracking` for the loose dp/sp; and the copy:
  "Eliminar" everywhere a reminder is deleted and "Limpiar" for the field, "Pausado" as the
  event, `common_close` for the dialogs that only close, "Cuando suena / Cuando lo marco hecho",
  the landings capitalised, "del 1 sept al 15 sept", "Suena por", the widget's description.
  Deliberately left: the time wheel's semantics (the keypad is the labelled route), `RuleTree`
  in the editor (the segmented control already says the reading, and a root word would say it
  twice), the search rows' "when" line, and solo/sólo (the app writes "sólo" more often than
  not, and an adverb is not safe to accent by script).
- **The guard's countdown is for a screen that took somebody by surprise** (0.68.0).
  `rememberPressGuard(key, openedOnPurpose)` skips the countdown — never the hold — for a
  reminder opened from a card or a note (`AlertActivity` passes `id in silenced`), and for a
  new key on a screen whose last guard was already armed (a strip answered, the rest left):
  a dead countdown per answer on a screen of five was the guard costing more than the accident
  it guards against. Both only for the *first* arming; a screen shown again counts down as
  ever. The preview's "Cerrar la vista previa" is a plain tap (a control of the preview, not an
  answer); its "Hecho" and snoozes keep the guard, which is what the preview is for. While the
  digits run the indicator says "un momento…", and once armed it shows the hint for a moment as
  a promise rather than a correction; the indicator is a live region and a disarmed control
  carries the wait as its `stateDescription`, so TalkBack is not told "disabled" with no why.
- **The line under the editor says what a span from the "hecho" does** (0.68.0,
  `UpcomingLine(recurrence)`). Its next moments are the rules' own — "a las 20:45", every day —
  because nothing has been dealt with yet, so under "vuelve cada 4 años" it read "luego vie 4
  sept · luego sáb 5 sept": true, and read from the phone as the years being missing. After the
  first two moments it now says "y así hasta que lo hagas · después vuelve cada 4 años". A
  place reminder gets its line too (`upcomingMoments` keeps a `WhenAt` as the first and only
  entry): "suena al llegar a Casa" where a blank line read as the app having nothing to say.
  **And what it says under "No repetir"** (0.140.0, `upcomingTail`): the walk pretends each moment
  rang and asks again, so two weekday rules under "cualquiera" give three dates in a row — which
  is true (they are what would ring if nobody ever answered) and reads as a rhythm, under a form
  that has just said it does not repeat. The three shapes are one decision now, pure and tested:
  a recurrence that repeats on its own says nothing after the moments, a span counted from the
  "hecho" keeps its own sentence, and no recurrence at all says both halves in that same shape —
  "y así hasta que lo hagas una vez · después, nunca más" — because either alone is a misreading:
  the list is a rhythm without them, and "hasta que lo hagas" leaves open what follows.
- **Readiness is two groups** (0.68.0): `AlertReadiness.problems` counts the seven that decide
  whether a reminder *arrives* (notifications, a muted channel, the alarm volume, total-silence
  DND, exact alarms, a restricted background, battery optimisation) and `quirks` the three that
  only decide how it shows itself (the full screen, the overlay, usage access) — listed under
  their own line in the ordinary ink, because refusing one is a choice, not a fault. Home's
  strip names the worst problem in its own words (`readinessShortRes`) and counts the rest.
  A fresh install hears one sentence (`NotificationsRationaleDialog`) before Android's own
  dialog. `UpdateCenter.manual` keeps the periodic check from dropping the system's install
  dialog on top of whatever somebody is doing: in the background the notification asks; an
  update the app may not install says so in the shade (`notifyInstallPermissionNeeded`).
- **The light scheme meets AA** (0.68.0): `AmberDeep` #8F5500 (5.5:1 on the ground, it was
  3.65:1) and `outline` #7E8A9A / `outlineVariant` #B3BDCA (3.2:1, it was 2.06:1); checked
  with the WCAG formula, not by eye — the owner never runs the light theme.
- **Home's smaller answers** (0.68.0): "Nuevo" in the inverted neutral every other primary
  wears; the just-saved mark on the hero (`HeroCard(marked)`); the swipes' accessibility
  actions on `SwipeableCard` itself, hero included, and the swipe glass silent (it was a stray
  "Eliminar" between every two cards for a screen reader); the tags under an empty search
  field; the tag filter as a chip with an × on the header while it is on; "nada para hoy"
  (`HomeUiState.quietToday`, counted by `homeCardIndex`) when the day is clear; the widget
  redrawn on the words (`id to text` in its key) and counting the overdue in the error ink; the
  pin panel a checkbox with a check glyph; `HomeUiState.failed` and `DoneView.failed` in place
  of a placeholder that never ended; `DoneViewModel` grouping off the main thread with a minute
  pulse; `compose_stability.conf` so the cards skip when nothing of theirs changed, and `today`
  through `derivedStateOf` so the minute tick reaches nothing until the day changes.
- **The editor's smaller answers** (0.68.0): a refused save scrolls to the card it is about
  (`sectionTops`) and marks the rule or the "Vuelve" with `FieldError`; `SheetScaffold(dirty)`
  asks before back or the scrim throw a place or a calendar away; `RecurrenceButton` says
  `selected`; the custom-span dialog reads the anchor chosen on the card instead of asserting
  one; deleting a kept recurrence closes the list so the undo can be seen; a preset's name is
  capped where it is typed; the chooser reads a preset's rules back (`triggerPhrase`) instead of
  counting them; "preset guardado · fijar"; the sentence over "Guardar" bounds its words
  (`MAX_SENTENCE_WORDS`) so the "when" survives; a place rule without the location it needs gets
  the fix rows under it — **Settings' own** since 0.109.0 (`LocationFixRows`, lifted out of
  `LocationPermissionCard`), because the editor had a flat "necesita la ubicación todo el tiempo"
  of its own with a button into the app's system page: the wrong sentence for a phone with no
  grant at all, an approximate one, or its location switch off, and a longer way round when it
  was right; a rename opens focused and selected; the countdown preview
  names the day; the big map's "Listo" is all button; Save and every sheet's confirm sit at
  `Sizes.primary`.
- **The alert screen takes no tap** (0.66.0, `PressGuard`, `ui/components/PressGuard.kt`). The
  screen that takes over a phone at three in the morning, or lights up under a hand reaching
  into a pocket, gives the one kind of answer the app cannot take back, and it used to give it
  to any touch. Now, for `Motion.guardArm` (1 s since 0.70.0; it was two, which was longer
  than the thumb it outlasts) after the screen shows, nothing but Silence
  answers — a ring at the top drains under the digit "1", and every button is faded and
  reports itself disabled — and after that "Hecho", every snooze and "Ver" answer only to a
  finger *kept* on them for `Motion.guardHold` (500 ms since 0.74.0, the same `HOLD_MILLIS` as a
  card's pause; it was 700 ms and began as a full second — half a second is still nothing a
  thumb already in flight can produce, which is the whole of what the hold is for, and the
  swipe's own confirmation came down with it: `SWIPE_HOLD_MILLIS` 500 → 300): the ring fills, the tick pops in, and the
  answer is given **when the finger lifts**, not when the second ends, so the tick is seen and
  a screen that closes is one that was let go of. Let go early and nothing happens but the
  hint ("mantén pulsado para contestar", `guardHint`). Silencing is exempt because it confirms
  nothing. The rules are a plain class (`PressGuard.begin/complete/release/disarm`, pinned by
  `PressGuardTest` with no clock); the timing lives in `rememberPressGuard` (keyed on the
  content, so the next reminder taking over the screen — right under the thumb that answered
  the last — starts the countdown again, and re-run on every RESUMED, so a phone picked up a
  minute after it lit up is protected too; leaving the screen forgets whatever a finger was
  doing) and in `Modifier.guarded`, which is the touch, the ripple and the semantics of a
  guarded control (a screen reader gets an ordinary click: a double tap is already deliberate).
  `GuardIndicator` draws the one spot all three phases report to, at the top — the one place a
  hand holding a button at the bottom is never over. The strips screen and the editor's preview
  wear the same guard; "Hecho con todos" moved from `HoldButton` to it so one screen has one
  gesture, and the hold is now the one length the whole app has. `AlertGuardTest` stops the test clock to prove a press begun
  during the countdown counts for nothing however long it is kept, and that a tap does nothing
  but bring up the hint; the other alert tests answer through `holdToAnswer` (`Holds.kt`).
- **The privacy guard covers the words** (0.226.0, `AppSettings.alertPrivacy`, off by default;
  `ui/alert/Veil.kt`). For a phone that rings in company: the full-screen alert — single or
  strips — comes up with fixed bars and "toca para leer" where the words are (the same bars for
  every reminder, so their shape says nothing; not a blur, which is a no-op on API 29–30), and
  everything else that would tell them away is kept in its place but neither drawn nor read out
  (`coveredWhile`: the "suena por" line, which names places, and the words' own call/link rows);
  tags go with the words. TalkBack hears "recordatorio oculto", never the text. It is a state of
  the guard, not a second mechanism: `PressGuard.veiled`, and `answers = armed && !veiled` is what
  every guarded control, `asleepUntilArmed` and `begin` read, so nothing answers until the cover
  is lifted — Silence excepted, as ever. **A tap anywhere lifts it** (0.227.0, the owner's call,
  `uncoverOnAnyTap`): the screen's root listens in `PointerEventPass.Initial`, ahead of every
  button, and consumes the touch, so a snooze pressed through the cover only uncovers; the one
  box it lets through is the button marked `sparedFromUncover` while there is a noise — Silence
  (the single alert's big button only while it *is* Silence). The words' own click stays for
  TalkBack, which acts on semantics and never reaches the pointer handler. The countdown runs regardless; uncovering re-shows the
  hold hint, which is suppressed while covered. `AlertActivity.uncovered` holds the ids tapped
  open: a newcomer arrives covered, a rotation keeps them, and **`onStop` clears them** (a phone
  put down open and picked up later, in company, is exactly the moment it is for). One tap
  uncovers every strip on the screen. Only the full screen: the notification is Android's to
  draw, and its lock-screen copy is already `VISIBILITY_PRIVATE`. `PressGuardTest`, `AlertVeilTest`.
- **On the alert screen the words are what gives** (0.48.1). They sat between two weighted
  spacers, which centres them and lets everything below overflow: seven snooze offers and a
  six-line reminder at a large font scale pushed "Hecho" — the one answer the screen is asking
  for — off the bottom of a ringing alarm, with no scroll to reach it. The words and tags are one
  weighted, centred block now, so they are measured with whatever is left once the buttons have
  had theirs, and the auto-sizing text steps down into it.
- **The time picker's AM/PM is its own state** (0.48.1, `afternoonAfterTyping` in `core-model`):
  read off the hour, it moved with every keystroke, so typing 1-3-0 for half past one passed
  through "13" — which reads as the afternoon, and 01:30 came out as 13:30 with a PM button
  nobody had pressed. A keystroke is not a press; only once the minutes are being typed is the
  hour settled enough to speak for itself, and then "1730" is the evening whichever button was
  lit. "Ahora" and "En 15 min" read the app's own clock (`LocalClock`) rather than the system
  default zone.
- Six ways into the editor (`EditorViewModel.init`): an existing reminder, a preset being edited,
  a new reminder wearing a preset's shape, a copy of another reminder, that copy kept as a
  preset, and a blank one.
- **The draft reads itself back over the button that saves it** (`ReminderSentence`, and
  `sentenceParts` beside it — pure, so the shape of the sentence is JVM-tested and the wording is
  the composable's job). The form is five cards down a scrolling column: by the time somebody
  reaches "Guardar" the words are three screens up, and what is about to be saved has to be
  assembled in the head out of four separate places. The line says it in one sentence — the
  words, the rules with the reading's own word between them ("o", "y", "y, a la vez,"), each
  rule's fences, and the recurrence last — with **each piece in the colour of what it is**, the
  same family code the keycaps use. Every "when" has a **clause of its own** for this
  (`triggerPhrase`, beside `triggerLine` and deliberately not a flag on it): a row is two halves
  laid one over the other, and folding those gives "Casa mientras no estoy", which is a label
  with a space in it. Prose puts the preposition where speech puts it — *mientras no estoy en
  Casa*, *durante la franja 18:30–20:00 laborables*, *al llegar a la oficina* — and every phrase
  carries its own, so it drops in after the words and after "o"/"y" with nothing to patch around
  it. The fences read the same way (`conditionPhrase`): "sólo" said once, then clauses joined
  with the same "y" the rules use. `SentenceTest` renders every shape
  (`docs/screenshots/sentences.png`), because a phrase is right or wrong by ear and no assertion
  ever caught "Casa mientras no estoy". It stays off the screen until there is
  something to say beyond the words themselves (`saysMoreThanWords`), which is also what keeps it
  from sitting under the keyboard while somebody types into a blank draft.
- **And under the sentence, what it comes to** (`UpcomingLine`, 0.46.0): "Suena mañana 09:00 ·
  luego vie 09:00 · luego sáb 09:00", worked out by `upcomingMoments` (`core-model/Upcoming.kt`,
  tested) — `nextFire`, then the same question again with that moment spent the way the firing
  spends it (`lastFiredAt`), up to three times. The sentence says what was asked for; this says
  what will happen, which for a rule with fences and a recurrence behind it is the only way to
  check the arrangement without saving it and waiting. **Asked of the row a save would write**
  (`rowToSave`, 0.132.0), not of a bare draft, so it knows a pause, a snooze and the anchor a
  routine counts from. The walk stops where the next moment is
  not the model's to know: after a random draw (the window is shown, never the draw), after a
  snooze, after the ring of an "all of them" set, and a span from the "hecho" stops on its own
  because nothing has been dealt with. A place is no moment at all and a list starting with one
  says nothing. The first moment is amber, because that is exactly what amber means. **A day
  outside this year says its year** (0.66.2, `TimeText.dayDate(date, locale, today)`, through
  `dayWord` and so everywhere a moment is read back — this line, the cards, the history): "cada
  4 años" from tomorrow read as "luego mar 3 sept · luego dom 3 sept", the same day twice with
  the weekday its only tell. Now "luego mar 3 sept 2030 · luego dom 3 sept 2034".
  **And with no moments at all it drew nothing** (0.109.0), so the save bar under an arrangement
  that can never ring was the save bar under a note nobody had answered the "when" for — while
  the warning that says so is a small line under a rule three cards up. It says
  `editor_will_never_ring` there now, in the error ink, off `Reminder.cannotRing` — which is
  [warnings] underneath rather than arithmetic of its own, so what it claims is what the person
  was already shown: **a shape with no possible moment** (`NeverFires`, `PlacesConflict`,
  `MomentsCannotCoincide`, and under "todos" the `NeverCompletes` one dud rule inflicts on the
  set) is this; **a moment that has been and gone** (`InPast`) is not and has its own sentence.
  That line is the one thing it could not be read off `lastMomentGone` for: a date already past
  when the reminder was written leaves that walk empty too, and it is merely late. **Home says
  the same sentence on the card** (`HomeEntry.cannotRing` → `CannotRingRow`), asked only where
  there is no missed moment to name — which is exactly the overdue card that used to say nothing
  at all — and the net has `NetWord.CANNOT_RING` for it, anchored on `createdAt` because that is
  the only honest moment there is, once, and never wearing "ICYMI" (`saysItGotAway` is false:
  nothing got away, nothing was coming). `CannotRingTest` pins all three.
- **A refused save says so** (0.46.0): "Guardar" on a draft that cannot be saved used to set
  `showErrors` and stop, and the only sign was a red line under a field three cards up — a button
  that does nothing looks broken, not refused. `EditorEvent.Invalid` carries the first error to a
  snackbar (the words, too long, a rule, the calendar), and for the words it also scrolls to the
  top and puts the cursor in the field (`focusKey` on `TextSection`, the one other thing besides
  a preset that opens the keyboard by itself).
- **The date sheet has chips again** (`DateShortcut`, 0.46.0): hoy, mañana, el lunes que viene,
  este finde. The first set was taken out because each also picked the hour; these touch the date
  alone (`WhenInTheDay` is untouched) and the grid turns to the day they name
  (`MonthCalendar` follows `selected` across pages). The weekend is the calendar's Saturday, on
  purpose not `Snooze.WEEKEND`'s Friday evening: that one answers an alarm, this one is a day.
- **The time wheel has a keypad behind a toggle** (`TypedTime` in `TimeWheel.kt`, 0.46.0): a time
  somebody knows to the minute is two flicks and a correction on a wheel and four digits on a
  keypad. The digits are read the way the time is said (`parseTypedTime`, `core-model`: "7",
  "930", "1730"; on a 12-hour phone AM/PM decides and an hour past twelve is taken at its
  word), the reading follows them live, a typo leaves the last good time where it was and
  disables "Hecho". "Ahora" and "En 15 min" sit under both, read off the phone's clock in the
  dialog — a moment of the screen, not of the model.
- **The navigation round** (0.93.0), the first half of a fifth review — this one asking the
  questions the earlier rounds could not: what a configuration change, a double tap or a
  notification tapped from the wrong screen does. What it settled, as rules:
  **A door in from outside opens over Home, whatever was open** (`RwilcoApp`): every deep
  link pops the stack to Home before it navigates, as the preset shortcut always did, so
  Settings never lands over a half-written reminder and a second vault notice tapped from the
  Backup screen no longer builds Home → Backup → Settings → Backup. The watch's notices open
  the log they name (`DESTINATION_WATCH_LOG`), not the Settings index. **A tap navigates once**
  (`navigateOnce`): a second tap landing while the first screen is on its way in used to push a
  second editor; the test is whether the current entry is still RESUMED. **A silenced alarm
  stays silent through a rotation** (`AlertActivity.hushedOnPurpose`, saved as `STATE_HUSHED`):
  the recreated screen tracks every reminder again and bumps the epoch, which is what starts
  the noise, so the alarm somebody had just answered rang a fresh minute under a phone turned
  sideways; the flag is set by the button and the minute, not by leaving the screen, and a
  reminder joining the screen clears it. Since 0.165.0 a tone said once (sound, no buzz, not
  insistent) sets it as soon as it starts: nothing silences a tone that ends by itself, so a
  screen rebuilt after it had rung said it again — one alert heard three times as the phone
  was picked up and turned (`AlertSilenceTest.aToneSaidOnceIsNotSaidAgainWhenThePhoneIsTurnedSideways`). **Search has a list state of its own**, so a search
  opened twenty cards down starts at the top of its results and Home keeps its place. **Back
  walks search → filter → exit.** **The row of chips is drawn whenever there is a tag to
  administer** (`tagsRowShown`, mirrored into `homeCardIndex(tagsRow)`): a tag left on finished
  reminders alone is the one 0.90.0 made deletable from the panel, and the panel had no door.
  **Every configurator sheet passes `dirty`** — it was two of eleven, and a scrim tap threw a
  configured date or interval away with no question. **Sheets are bounded** (`SheetBounds`,
  shared with the kind picker and `PickSheet`, which took whatever height their rows added up
  to). **A configurator opened from the picker cancels back to the picker** (`closeSheet`).
  **A delete from the editor gets Home's minute-long row** (`JustDeleted`, handed the way a
  save is, history included). **A rename says how far it reached** (`HomeEvent.TagRenamed`),
  and offers itself the other way round where that is the inverse — not onto a tag that
  already existed. And the small ones: the fold FAB no longer over the last card's pill, "Nuevo"
  with a way back from its list of presets and a "Cerrar" on both steps, the weekday sheet and
  a pinless place saying in red why the button is grey, AM/PM at the 48dp floor, the keyboard
  down before every sheet, "Sonará mañana 09:00" (it read "Sonará a las mañana 09:00"), the
  safety net after the vibration as the enum always had it, "Novedades" called that in
  Settings too, Hechos reading both horizontal insets and naming each "Recuperar" to a screen
  reader. The second half — structure, accessibility, tokens — is 0.94.0.
- **The structure round** (0.94.0), the second half of that review. **A door to the menu that
  can be seen**: an open card wears a `⋯` beside its pencil (`card_more`, named after the
  reminder), opening the same `ReminderActionsMenu` the held press does; the hold still works,
  and the empty screen's tuition names the button first. **The form is five cards in the order
  people answer them**: the words, "Cuándo", "Vuelve", then the tags, then "Qué pasa" — the
  tags had sat between the words and the when, a card's height apart, since 0.87.0 halved their
  contents without moving the card. **Warnings are not amber** (`FieldWarning(severe)`): the
  muted ink with a glyph for a thing worth knowing, the error ink for `NeverFires` and
  `NeverCompletes` (`SEVERE_WARNINGS`), which kill the reminder as surely as an error does.
  **One selectable chip**: `RecurrenceButton` was `PresetChip` with different padding and a
  `selected` said only when true; it is `PresetChip` now, which says `selected` either way.
  **Every screen under Home shares `RwilcoTopBar`** (`ui/components/TopBar.kt`): the title is
  weighted, trimmed and a heading — two of the five copies clipped their title at a large font
  scale and none was a heading, so a screen reader walking by headings met "Avisos" with no
  "Ajustes" above it. **The alert's bottom control comes first to a screen reader**
  (`isTraversalGroup` on the column, `traversalIndex = -1f` on the control): it was the last
  node after up to nine snooze offers. The alert pads the cutout (`safeDrawingPadding`), and
  the wordmark is read as the word. **A group opened by a tap scrolls into view**
  (`SettingsGroup`, `BringIntoViewRequester` after the fold's motion — never for one that opened
  itself or was restored open); closed rows keep two lines of summary. And the smaller ones: a
  counter under the words as they near their cap (forty for a preset's name), "Guardar lo
  devuelve a la lista" over the button on a finished reminder (`EditorUiState.revives`), row
  controls named after their row (`editor_edit_trigger_named` and its kin), `liveRegion` on
  `FieldError`/`FieldWarning`, the DND offer a `PermissionFixRow` like its siblings, Hechos'
  purge through `ClearDialog` and its empty state centred, the hero's `clickLabel`, the menu's
  scrim named, the last unbuzzed hand-rolled controls buzzing, `Sizes.glyphLarge/dot/tile/
  choice` and `MUTED_ALPHA` for the numbers the screens had been spelling out, and `" · "`
  through `common_join`/`common_separator` (`ui/format/Join.kt`). Left alone, judged on the
  screenshot: "Qué pasa"'s fifth tile at full width (three columns leave a hole too, and the
  pips lose their words), and the sheets vanishing rather than sliding on Confirm — `hide()`
  against a sheet that refuses `Hidden` is not a change to make blind (made, with its eyes
  open, in 0.133.0: see **The editor round** below).
- **The truth round (0.132.0): six places where a screen said something the app did not do.**
  **The line over "Guardar" reads the row a save would write** (`EditorUiState.rowToSave`, pure,
  in `EditorState.kt`; `EditorViewModel.save()` is a call to it). What is carried across an edit
  and what is not — the anchor, the last ring, a pause, a snooze unless the "when" changed, the
  round's deadline — was the body of `save()`, and the line was worked out from a bare draft
  instead: written now, never rung, always active. So a paused reminder's form promised "Suena
  mañana 09:00", one put off until Friday promised its rule's own hour, and an existing routine's
  "Vence…" counted its three weeks from the second the form opened. `EditorUiState.existing` is
  the row as it stood at load, and `standing(row, now)` (`Standing`: `Plain`, `Paused`,
  `SnoozeKept`, `SnoozeDropped`) is what the row says that a draft cannot: a pause is said
  *instead of* any moment, in the plain ink because nothing there is next; a snooze that stands
  is the first moment in its own words ("Pospuesto hasta…") with a line under it saying which
  edit would take it away; one this edit drops is said before the button, even when nothing
  else is coming — which is when losing it matters most. `cannotRing` is still asked of the bare
  shape, and not of a row that rests. **`revives` had never once been true on screen**: it was
  set in an update of its own a line before the state was rebuilt whole, which wiped it, so
  "Guardar lo devuelve a la lista" (0.94.0) was dead code with a string; it is part of that
  state now. **A form is not called "Nuevo recordatorio" while it loads** (`titleFromRoute`,
  `editorTitle`, `EditorTitle`): the state is born knowing what the way in says (`isNew`,
  `asPreset`), the title is null — blank — where only the row can say whether it is a reminder,
  a routine or a contact, and the body is `ListPlaceholder` until `loaded`, with the preview and
  the bin held back. **A rename onto a tag that exists is a merge, and a merge is asked about**
  (`tagMergeCount`, `Curation.kt`; `HomeViewModel.tagMerge`): it has no inverse, and it used to
  be neither asked nor undoable. A respelling lands on itself and is a rename — the old check
  ignored case and so took the undo away from "casa" → "Casa" too. `known` is the tags that
  exist without being worn: the panel's own rows and the presets'. **An address search that
  got no answer says so** (`PlaceSearch.Unavailable`, `placeSearchOutcome`): the geocoder
  missing, erroring, timing out — or answering "nothing" with no network, which is what an
  offline one does — all used to be the empty list that means "no such address". And
  Settings' paragraph about the safety net stopped describing the per-reminder switch that
  went long ago (see **It is not asked for**, under Firing).
- **The editor round (0.133.0): six frictions, none of them a redesign.**
  **A half-written form outlives the process** (`SavedEditor.kt`). The draft lived in a
  `MutableStateFlow` and nowhere else — a rotation never lost it, the ViewModel survives that —
  so a process reclaimed while somebody looked up an address came back as a blank form (noted as
  open since 0.93.0). `EditorViewModel` takes a `SavedStateHandle` (`Factory.create(modelClass,
  extras)` → `createSavedStateHandle()`) and registers one saved-state *provider*: the form is
  encoded only when the system asks, so a keystroke costs nothing, and only when it is loaded and
  dirty. **The saved shape is the row's own** — `SavedEditor(row: ReminderEntity, asPreset,
  presetText)` — because a draft is a reminder minus its bookkeeping and a second serial form
  would be a second thing to keep frozen; it gets every tolerance a read has. `toSavedJson` does
  **not** go through `toReminder`, which is for a save: a trailing space stays, a countdown that
  has not started stays not started. `withRestored` puts back only what somebody types into, so
  `initial` stays the row's and the form comes back *dirty* — Back asks before the words are
  thrown away a second time — and the keyboard does not open by itself. `restored` is declared
  before `init` on purpose: the load starts running on the spot (`Main.immediate`), and a
  property further down the class would still be null when it got there. `SavedEditorTest` (JVM)
  pins the round trip; `EditorDraftRestoreTest` (device) hands one ViewModel's saved state to a
  second over the real repository, which is what process death is.
  **The offers under the words do not leave with the first letter** (`textsMatching`,
  `Suggestions.kt`; `EditorUiState.matchingTexts`): every word typed has to *start* a word of the
  phrase, accents and case aside, in any order; the row sits under the field with no heading
  (the keyboard is up), gives way to the words-reading chip when there is one, and taking a
  phrase lets go of the field — the text is a `String`, and the caret would be left standing in
  the middle of it. **Tags wear their colour in the form** (`tagColor`, the one place they had
  none), and **"Etiqueta nueva" says what already exists** (`tagsLike`, `Tags.kt`): the tags the
  name is on its way to *or has just gone past* — "Compras" beside "Compra" — under the field,
  and taking one puts that tag on (never off) instead of making another. **The three small
  removals got the undo a removed rule had** (`restoreCondition`, `restoreRecurrenceCondition`,
  `restoreDeadline`): a condition only back onto the rule it left (the event carries its
  trigger; the snackbar outlives edits), a fence only while "Vuelve" is still a calendar, a
  deadline only onto a set it still applies to (`deadlineApplies`) and never over one set since.
  **And the sheets slide away when they are answered** (`SheetScaffold.leave`). `hide()` could
  not simply be called: in Material 3 1.4.0 it asks `confirmValueChange` first, and this sheet's
  refuses `Hidden` — the refusal that stops a fling from throwing a form away. So the refusal
  steps aside while somebody has *asked* to leave (`leaving`, read by a remembered lambda,
  because that lambda is a key of the sheet state): Confirm, Cancel, Back and "descartar" go
  through `leave`, which slides the sheet out and then tells the caller — in a `finally`, so a
  finger that catches the sheet on its way down has still pressed the button. A drag never sets
  the flag and still meets a no. **Found reading Material's source: the scrim was never a way
  out of these sheets.** `Scrim` calls `animateToDismiss`, which is gated by the same
  `confirmValueChange`, so a tap outside has always done nothing — this file and the sheet's own
  KDoc said otherwise, and both are corrected. Whether it *should* close is a question left open.
- **Search finds a place, and a result says when** (0.134.0). `search` matched a reminder's words
  and the tags and nothing else, so "casa" found the word in a sentence and never the pin called
  Casa — a place's name lives on the rule. `placeScore` (`Search.kt`) reads every place a
  reminder names (`placeLabels`: the ones it rings at, the ones it is fenced to — the calendar's
  fences too — and the one it is waiting for), takes a *real* match only — never the
  letters-in-order band: "cs" abbreviates words somebody wrote, not the name of a pin — and
  squeezes it into a band of its own (`PLACE`) under every real match in the words: somebody
  typing on Home is looking for what a reminder says before where it rings. And the row gained
  the line left open since 0.69.0: `SearchHitUi.OfReminder.source` carries the reminder, and
  `SearchResultRow` words it with `reminderSummary` — the editor's and the notification's own
  sentence — so two reminders with the same words are told apart. Not on a finished one.
  `reminderSummary` had opened a rule-less routine's line with ", y vuelve cada 21 días": with
  nothing in front of it the span is the whole sentence now.
- **The words are good for something** (0.135.0, `core-model/Actionables.kt`,
  `ui/components/WordActions.kt`). A reminder's words were text and nothing else, everywhere: a
  number in "llamar al dentista 912 345 678" was carried by eye into the dialer, and a link
  shared into the app could be opened from nowhere. `actionablesIn(text)` finds telephones and
  links — **offered, never acted on**, and with the words-reading chip's own bias: a missed
  number costs the typing somebody was going to do anyway, a date offered as a telephone costs
  the trust in every row after it. So links go first and are blanked out (an order number inside
  one is not a telephone), then **dates, hours and prices** ("27.08.2026 10.30" is twelve digits
  with dots between them), and a telephone is the *whole* run of 9–15 digits in groups: not the
  tail of an IBAN, not the first fifteen of a card, not glued to a letter. **Only `http`/`https`
  open** — the words may have arrived from another app's share, and a row that opened whatever
  scheme it was handed would be that app's way into every other one. Two surfaces, one opener
  (`Context.open`: `ACTION_DIAL`, which needs no permission and rings nobody, or `ACTION_VIEW`;
  tried and caught, since the manifest declares no `<queries>`): rows in `ReminderActionsMenu`
  — only for what is there, and "Copiar el texto" always, through `rememberWordActions` so Home
  and the routines say it one way (no "copiado" of the app's own from Android 13 on: the system
  says so itself) — and up to two quiet, **held** rows over "Ver" on the alert. `AlertActivity`'s
  unlock became `throughTheLock(then)`, which "Ver" and `act` both go through; **`act` does not
  let the reminder go**: ringing somebody is how a thing gets done, not the same as having done
  it, so the alert is still there when the call is over. Not on a notification (three actions,
  all spoken for) and not on the strips.
- **A shared page keeps its title** (0.135.0, `Destinations.sharedWords`). A browser's share puts
  the link alone in `EXTRA_TEXT` and the page's name in `EXTRA_SUBJECT`, which was never read, so
  the reminder was a bare URL. Only when the text is a link and nothing else: words of somebody's
  own *are* the reminder. The title gives way to the 500 cap, never the link.
- **The parts of a day are the person's own** (0.136.0, `core-model/DayParts.kt`). `DayParts(morning,
  afternoon, evening)`, where the morning is `AppSettings.dayStart` and the other two are new
  settings (`afternoon` 17:00, `evening` 20:00, in Settings → Tu día; additive, so a blob from
  before reads the defaults — which are what the words already meant). Three things it puts
  right. **The afternoon had no hour**, so `whenInText` refused any sentence that named it
  (`Hour.refused`, gone) and took the day with it: "mañana por la tarde" gave no chip, not even
  for "mañana". **The morning in the words was nine o'clock whatever Settings said**, while the
  quick chip had followed `dayStart` since 0.63.0 — the same three words, two hours, depending on
  whether they were tapped or typed — and the evening was eight o'clock in two unconnected
  constants (`WhenInText.NIGHT_HOUR`, `Sections.EVENING`, both gone). `whenInText(text, now, zone,
  parts)` and `QuickWhenRow(dayParts)` read the one thing now, and the row gained "esta tarde".
  **And "esta mañana" read as tomorrow**: the word for the morning is the word for the next day,
  and `TOMORROW`'s lookbehinds kept "por la", "de la", "en la" and "pasado" from it but not
  "esta". A part of today is today (`THIS_PART`), offered while it is still ahead and not at all
  once it has gone. The three hours are **not ordered against each other** on purpose: every
  reader takes one on its own, and somebody who works nights is allowed an evening before their
  morning. The snoozes that name a part of the day (0.138.0) read the same three.
- **Home carries one quiet line of encouragement, under the hero** (0.151.0, `CheerRow`,
  `HomeViewModel.cheer`, `cheer/`). The weight of "nada para hoy" — a small glyph and a line in
  the second ink, no card and no colour, because it is a remark and not a thing to do — and the
  whole row is the door to Hechos. Its own `StateFlow`, never part of the per-minute rebuild of
  Home's state: worked out once a slot on `Dispatchers.Default` from the whole history
  (`Cheering.lineFor`, which also keeps any milestone the reading proves), and null while the
  switch is off, while something is waiting for an answer, while searching, or when there is
  nothing to say. **It is a row in the column, so `homeCardIndex` counts it** (`cheerRow`,
  after the hero and before "nada para hoy"). What was said is remembered in a store of its own
  (`CheerStore`, "rwilco_cheers", the last forty), not in the settings: it changes three times a
  day, and the settings blob is what the backup watches. The silent word is `CheerWorker`, a
  chain of one-time jobs like the backup's, booked while `AppSettings.cheerNotifications` is on
  (KEEP at launch, so a launch never pushes it away) and cancelled when it is off; it posts on its
  own low, silent channel ("rwilco_cheers", notification id 47), which the readiness strip never
  counts, and a tap opens Hechos (`MainActivity.DESTINATION_DONE`). Both switches live in
  Settings → Aspecto, on by default. `CheerStringsTest` holds every phrasing to exactly its kind's
  placeholders, in both languages, with no emoji.
- **A reminder's form says what its history comes to** (0.149.0, `StatsCard`, `RoundStrip`). Over
  the history card, for anything that comes back or counts from the last time: the streak in mono
  with the best run beside it when it is a different number, the last `RECENT_ROUNDS` rounds as a
  strip (a solid square done the first time, its outline done after a snooze, a dash let pass,
  the error colour not done — the only colour, because it is the only mark that is news; no amber,
  no family hue), then "N hechos · cada X de media" and "N de M a la primera · se pospuso K
  veces · J sin hacer". A routine's "a la primera" is "a tiempo". A contact, and a reminder with no
  actions, say only their hechos (a contact's as conversations). A one-off gets none: "done once"
  is what its card already says. The section's note is "desde" the oldest line kept. The numbers
  arrive a beat after the form (`EditorUiState.stats`, worked out on `Dispatchers.Default` from
  the one read the history card is also cut from), and the routine's old "hecha N veces" line —
  which counted only the fourteen lines the card shows, and read "cada en 21 d" — is gone from it.

## Firing

- **The alert shows the snoozes somebody chose, and "a otro momento" is the door to the rest**
  (0.137.0, `core-model/SnoozeBoard.kt`, `ui/components/SnoozeMoreSheet.kt`). The alert carried
  every answer there is, every time — seven lengths, the places, the calendar: up to ten *held*
  buttons on the one screen answered half awake. `snoozeBoard(settings)` splits the `Snooze`s
  into `shown` (not in `AppSettings.hiddenSnoozes`, in the order they always had) and `more`
  (hidden, **by how often they are used** — `AppSettings.snoozeUses`, stable among the unused),
  and `SNOOZE_PLACES` hides the place answers as one: they are the phone's offers rather than
  the person's. **Nothing hidden is gone**: `SnoozeOffers`' last button is "A otro momento…"
  (`onMore`/`moreFirst`; it *was* "a una fecha", `onPickDate`/`dateFirst`), always there, first
  on a routine as the calendar was. It opens `SnoozeMoreSheet`: the calendar first (it is
  literally "another moment"), then `more`, then `shown` — so nobody has to remember which list
  an answer lives in (until 0.160.0: `shown` is no longer there, see below) — then the places
  when they are kept off the alert; every row says the
  moment it would come back at, because "el finde" is a word and the hour it means is a setting
  three screens away (`SnoozeTerms`, the four settings a snooze's moment is worked out from, as
  one value). Held on the alert like every answer there; the rows behind it are plain taps, by
  the same reasoning as the calendar's own "Listo". One board for the alert, a card's menu on
  Home and the routines' (`HomeViewModel.snoozeBoard`, `RoutinesViewModel.snoozeBoard`), and
  the editor's preview. **Counted in one place** — `ReminderFiring.putOff`, by the name it was
  already handed (`withSnoozeUsed` ignores "a date" and "a week"), *after* the row and the
  re-arm and inside a `runCatching`: a settings write that fails costs a ranking, never the
  snooze. `settingsKey` does not read it, so nothing re-arms for it. **With nothing hidden the
  board is exactly what the alert was**, which is what an update has to be. The strips and the
  notification are untouched: they carry the notification's two. No wire changed — the keys are
  the enum's names; the person's own snoozes, and the wire that carries them, are 0.138.0.
- **The review round after it (0.139.0).** Six things the round itself had left: the guard that
  keeps "esta mañana" from reading as tomorrow had no word boundary, so every word ending in
  *esta* — propuesta, respuesta, encuesta, fiesta, siesta — swallowed it, and with a part of the
  day beside it the chip was not lost but wrong (`WhenInText.TOMORROW`, now `(?<!\besta )`).
  A notification's snooze button carried `Snooze.CUSTOM` by name, whose length is read when it is
  pressed, so a card saying "45 min" did twenty after the setting moved: the key is frozen as the
  label is drawn (`SnoozeOffer.frozen`), which is the whole point of a key that describes itself.
  The undo of a "hecho" put the row back and left its `DEALT` line, which the routine's count read,
  so it now takes the line with it (`ReminderRepository.forgetNewest`, bounded by the restored
  row's own `lastDealtAt` so it can never reach the real "hecho" before it). A tap on a sheet's
  veil did nothing at all on twelve sheets (Material asks the same `confirmValueChange` the fling
  meets): `SheetScaffold` now tells the two apart by **where the finger was** — a fling handed
  over by the content, and a drag of the body, both start on the sheet — and a tap outside leaves
  the way Back does. `SnoozeMoreSheet` slides out before it answers, as every sheet has since
  0.133.0. And in `Actionables`, a closing bracket the address opened itself stays (Wikipedia's
  disambiguations) while the sentence's does not, and a date is only a whole one, so a landline
  written `91.234.56.78` is no longer eaten by its own tail.
  **And the phone's regex is not the JVM's.** Android's `java.util.regex` is ICU's engine and is
  stricter in places nothing on the desktop complains about: the date guard's `[\d.,:]` reads
  there as an unterminated POSIX property, threw at class initialisation and took every use of
  `Actionables.kt` down with it — a `NoClassDefFoundError` while the alert screen was drawing —
  behind a fully green JVM suite. A colon is never the last thing in a character class now, and
  `PatternsOnDeviceTest` compiles every pattern-bearing file on the device so the next one fails a
  test instead of a screen.
- **Snoozes of the person's own** (0.138.0, `core-model/SnoozeSpec.kt`, the rest of
  `SnoozeBoard.kt`, `ui/settings/SnoozeDraft.kt` + `SnoozeBuilderSheet.kt`). The app's seven are
  the answers most people give an alarm; "esta noche", "mañana por la tarde" and "el finde por la
  noche" are answers too, and which of them somebody actually gives is theirs to say. A
  `SnoozeSpec` is one of two shapes — `After(minutes)` (whole days on the wall, the rest on the
  clock) or `On(day, hour)` where the day is today, tomorrow, the weekend as this person drew it
  or a day of the week (strictly after today) and the hour is one of `DayParts`' three or a fixed
  one. `until` returns **null** for a part of today that has gone, which is the only offer that
  can stop being one; everything else is always ahead. The weekend's hour is the first such hour
  *inside* the weekend and still ahead, which is why "el finde por la noche" is Saturday's when
  the weekend starts on Friday at 20:30 (walked over today and the seven days after it, so every
  hour of a week is asked once).
  **The key is the contract**: `after:45`, `on:tomorrow:evening`, `on:weekend:evening`,
  `on:mon:08:00` — parsed with `split(":", limit = 3)` so an hour keeps its own colon, refused
  (null, never an exception) for anything else, and `snoozeOfferOf(key)` reads either kind
  *without asking the settings*, because a button in the shade has to keep its word after the
  snooze it came from was deleted. `AppSettings.customSnoozes` holds the keys in the order they
  were added; `snoozeOffers` is every offer there is in one **hour-independent** order (lengths
  by length, then today, tomorrow, the weekend, the days of the week, next week — the app's own
  keeping the places they always had among themselves, so an update does not rearrange the alert
  somebody knows). `customSnoozeRefusal` says why one is not added — a copy of what the app
  already offers (with *its* name: `builtInSaying`), one already there, more than
  `MAX_CUSTOM_SNOOZES` — and `removedCustomSnooze`/`withCustomSnoozeBack` make the delete a whole
  undo (place in the list, hidden, uses, the notification's pair). `SnoozeBoard.standingAt` is
  what a screen draws: the board minus the parts of today that have gone.
  **The wire.** `ReminderFiring.snoozeBy(id, key)` is the one door (the old `snooze(id, offer)`
  delegates); a key nothing can read, or one whose moment has gone while the card sat in the
  shade, puts the reminder off ten minutes — an alert that was answered must never ring on as if
  it had not been. The `PendingIntent`'s request code is `SnoozeOffer.code`, worked out from what
  the offer *is* rather than where it sat on the card (the app's own keep `ordinal + 1`, so a card
  posted by an older build still means what it says); a position would have been shorter and wrong
  the day the notification's pair changes while a card is in the shade. `notificationOffers`
  leaves out anything that `expires`: a part of today on a notification is a button about an
  afternoon already gone. Labels are **generated**, never typed (`ui/format/SnoozeText.kt`), so
  there is no name to keep in step with the hours under "Tu día"; the builder is a pure
  `SnoozeDraft` (both halves kept whichever is showing) and a sheet that only draws, showing the
  label and the moment it would come back at as it is built.
- **"A otro momento…" has answers of its own, and none of the alert's** (0.160.0,
  `SnoozeBoard.laterAt`, `SNOOZE_SUGGESTIONS`). For somebody who had hidden nothing, the door
  opened on the very buttons just walked past. Its rows are now `more` plus fourteen suggested
  `SnoozeSpec`s — 30 min, 1 h, 4 h, esta tarde/noche, mañana a mediodía/por la tarde/por la
  noche, 2 and 3 days, the weekend's morning, Monday's morning, 14 and 30 days — as **one list,
  the most used first, then by the moment they come back** (`SnoozeBoard.uses` rides along for
  that, and `withSnoozeUsed` counts a suggestion's key as well). **Nothing on the alert, by
  moment**: a row that would come back at the same instant as a `shown` button, or as a row above
  it, is that button under another name and is dropped — "esta tarde" at three is the "2 h", the
  suggested half hour is the default own length, "el finde por la mañana" on a Saturday is
  "mañana por la mañana". No suggestion is one of the app's `Snooze`s, since every one of those
  is already `shown` or `more`. **"A mediodía" is `MIDDAY`, a fixed 14:00**, not a fourth part of
  "Tu día": it travels as `on:tomorrow:14:00`, so no wire changed; only the label
  (`snoozeLabel`) says "mediodía", for any snooze at that hour. Lengths in the sheet read as
  sentences (`snoozeRowLabel`: "Dentro de 2 días") where a button keeps the bare length.
- **A "hecho" can be dated: "lo hice otro día"** (0.134.0, `ReminderFiring.doneEarlier`,
  `Reminder.doneEarlier`/`doneEarlierRefusal` in `Routines.kt`). "Hecho" on a routine is always
  *now*, which is right for the tap and wrong for the day after — and once a routine has been
  done, the start chip moves nothing (`routineAnchor` reads `lastDealtAt` first). It is a row in
  the routines' `⋯` menu (not on a routine that rests: a day named into a frozen count is a
  sentence nobody can read back), and `MomentSheet(allowPast, allowFuture = false, initialDate =
  yesterday, refuse)` asks the day; `refuse` is the asker's own veto, so the sheet did not have to
  learn what a routine is. **The grid's bounds follow the sheet's** (0.216.0): until then
  `MomentSheet` never passed `minDate` to `MonthCalendar`, whose default is today, so with
  `allowPast` every past day was inert — the sheet opened on yesterday already selected (the only
  past day anybody could confirm, and the only one the tour test ever did) and no other could be
  tapped, here and on a routine's start chip alike. Now `allowPast` opens the past
  (`minDate = null`) and `allowFuture = false` shuts tomorrow (`maxDate = today`,
  `MonthGrid.selectable`). **Three fences**: not the future (a plan is not a deed); not at or before the last
  "hecho" (that is un-doing, which has its own door); not onto a span already up — except for a
  **contact**, whose plazo running out is a turn in the draw and not an alarm, so "hablamos en
  mayo" is exactly what puts somebody back in it. **A door of its own, not `dismiss` with a date
  on it**, for two reasons found in the code: `dealtWith` stamps `updatedAt` with the moment it
  is given, and a row that claimed to have been written last Saturday is owed every question
  since (`promptLookFrom` reads it) and gets the first the second it lands; and its nine columns
  do not include the last ring — which is the one a dated "hecho" may have to let go of. **A
  ring that came after the day named is shed**, with the net's word about it and the armed
  moment: it rang for a span that was never up, and kept it would read as rung-and-never-answered
  for ever (`awaitingAnswer` wants a "hecho" *after* the ring) while `missedFire` found a firing
  the phone "slept through". The same shedding an edit does across `becomesRoutine`. A ring older
  than the day belongs to a round already over and stays. So the whole row is written, under
  the lock, with the refusal asked again there; the history's word is the ordinary `DEALT`, on
  the day it was done. `RoutinesTest` pins the fences and the shedding, and a `Simulation`
  journey (`doneEarlier`) walks rung-Wednesday / done-Monday / said-Thursday to the next ring.
  Known edge: a contact told today and then dated back frees its kind's turn for the day
  (`anotherContactToldThatDay` reads the ring that was shed).
- **"Lo hice a su hora": the "hecho" counted from when it was due** (0.157.0, the owner's
  "cuando venció originalmente"; `Reminder.doneOnTimeAt` in `Routines.kt`,
  `ReminderFiring.doneOnTime`). "Hecho" is now, and a routine answered after the fact drifted:
  due Monday, done Monday, said Wednesday, and a weekly one lived on Wednesdays for good. This is
  the dated "hecho" above on the one day that needs no calendar — the deadline — written through
  the same `Reminder.doneEarlier` and the same fences (`doneEarlierRefusal`), worked out under
  the lock rather than trusted from the surface that offered it. **What it means was asked**:
  "lo hice a su hora", a claim that it was done when due, not "keep the rhythm however late" —
  so **it keeps the streak** and **it is not offered past a whole span** (counted from its
  deadline the routine would be owed again at once; `ALREADY_DUE`), rather than rolled on to a
  later deadline the routine never had. Not on a contact (its plazo is a turn, not a moment it
  was due) nor on a paused routine. The deadline's ring is stamped with the moment it rang *for*
  (`lastFiredAt = armedFor`), which is exactly this moment, so `doneEarlier` keeps it and the
  "hecho" answers it (`awaitingAnswer` wants the hecho at or after the ring). The history line is
  `DEALT` with **`ON_TIME_DETAIL`**: the ring's own line carries the millisecond the alarm
  arrived, a breath after the deadline, and read by date the round would be "done before it
  rang" (`ahead`, which the cheers and the achievements count); `rounds` reads the detail as
  done at its ring, at the first ask and not late. **Four doors**, the owner's list: the
  routines' `⋯` menu and **Home's overdue rows, which now answer a held press** with the same
  `ReminderActionsMenu` (less "otro día", whose calendar lives on the routines screen); the
  alert screen, a quiet held row over the big button (`AlertContent.onTimeAt`), which the
  waiting card reaches too — a rung routine is lifted off the overdue rows onto it; and the
  ring's card and the net's word about it, where "A su hora" takes the **second snooze's
  place** (three actions is the cap). A card is fixed when it goes out, so pressed a whole span
  later it is refused and a toast says why (`AlertActionReceiver.ACTION_DONE_ON_TIME`), rather
  than the button doing nothing. From the shade it leaves the undo card (one line since 0.194.0,
  which dropped the body that said where the count runs from); `undoDismiss` takes the
  line back as it does any "hecho" (it is dated after the restored row's anchor). Not on the
  stacked alert's strips (their "Ver" opens the single alert, which has it) nor on a routine's
  question ("¿lo has hecho?" is asked before the deadline, and its "Sí, ahora" says what it
  does). `RoutinesTest`/`RoundsTest` pin the moment, the fences and the streak;
  `RoutinesStateTest`/`HomeStateTest` the rows; `RoutinesTourTest`, `AlertRoutineTest` and
  `UndoAndNetNotificationTest` the four doors on a device.
- **A routine's rules never ring** (0.95.0, `Reminder.isRoutine`). `nextWake` arms a routine's
  deadline and nothing else, so no clock rule of one is ever armed; a place rule's circle still
  reports crossings, and a stale alarm can still carry a rule index, so `ReminderFiring.fire`
  drops a firing with a rule behind it for a routine the way it drops one under
  `spanHasTakenOver` — the door every firing comes through, and `Simulation.fire` mirrors it.
- **A routine's rules ask, or count as done** (0.96.0, `Prompt.kt`). A clock rule under a
  routine is a moment to *ask* at: **a fourth alarm per reminder**, `rwilco://ask/‹id›`
  (`ReminderScheduler.armAsk`, inexact like the net's, `EXTRA_RULE` riding as the ring's does),
  set from `Reminder.nextPrompt` — the earliest asking clock rule from `promptLookFrom`, which is
  **never "now"** (0.106.0): past `askedAt` and its echo (`PLACE_ECHO`, one rule for both doors
  — the garage at 08:58 and the clock at 09:00 are one question), **never before the last
  quarter of the span** (`promptOpensAt`, `PROMPT_OPEN_FRACTION`, 0.198.0, the owner's ask:
  "¿Has hecho «Cargar teclado y ratón»?" every weekend with fifty days to go was noise — counted
  from `routineAnchor()`, so a routine never done asks in the last quarter from its start too;
  until 0.197.0 the floor was a tenth of the span after a "hecho" and nothing before one), past
  the **quiet** that follows a "hecho" (`promptQuietUntil`: a tenth of the span, the net's
  proportion — now only what holds a *place that counts as done*, `resetBy` and its circle: a
  garage door counting the car as moved twice in an afternoon; the quarter would lose a deed
  done early), never before `routineStart()`, and never before `updatedAt` (a rule added this
  morning is not owed yesterday's question). A doorway that asks opens its circle with the
  questions (`routineCircles`: `promptOpensAt`), one that counts as done with the quiet. A moment
  earlier than now is a question the phone slept through, armed as it is and delivered at once;
  a question tried and dropped at its fence stamps `askedAt` too, or the next look would hand
  the same past moment back and the alarm would loop. An `askedAt` ahead of now (a clock put
  right) is ignored rather than obeyed. Off `armedFor` on purpose, as the net's is, and out of `SchedulingKey` for the same
  reason (`SchedulingKeyTest` pins both): a question is not a firing owed, and `ask` re-arms on
  its way out. `AlarmReceiver` routes it to `ReminderFiring.ask(id, ruleIndex, viaPlace)`,
  which drops — writing nothing — when nothing asks, when nothing may (`promptsAllowed`: the
  deadline has rung and is asking louder, or the routine is put off), inside the quiet, as an
  echo of a doorway that asked within `PLACE_ECHO`, or outside the rule's own fences (asked in
  full, `askAll = true`, because the alarm is inexact and may land after the window); put, it
  stamps `askedAt`, records `FiringKind.ASKED` and posts the question (`AlertNotifications.ask`:
  «¿He hecho «X»?» on `CHANNEL_ASK`, IMPORTANCE_DEFAULT with the phone's own sound, silent
  outside waking hours, "sí, ahora" = `ACTION_DONE`, "todavía no" = `ACTION_LATER` which takes
  the card down and records `SNOOZED`/`LATER_DETAIL` so the history tells it from a card never
  seen, the body opening the routines through `DESTINATION_ROUTINES`). **And the history says
  what that was** (0.122.0, `snoozeWordOf`/`SnoozeWord`): it is filed as a snooze because there
  is nothing else to file it as, but nothing was postponed, and the line read «pospuesto» all the
  same — now it reads «dijo que todavía no», while a detail that is a place still says the place
  and one that is a moment still says the moment. Read at the render rather than stored as a kind
  of its own, which is also what fixes the lines already written. **An unanswered
  deadline is the ring once and the net's one word** — `max(30 min, span/10)` after it, capped by
  the net's longest wait — and nothing else: no re-ring, no re-ask (the owner's expectation,
  2026-09-07; `RoutinesTest` pins it). The word keeps the question form ("ICYMI: ¿Has hecho
  «X»?"). A place
  under a routine asks the same way when its rule is met — `Crossing.ASKS`,
  from `watchedCircles`' routine branch (`routineCircles`: no rest, no "already rang" cut, the
  hours gate kept, the quiet as a gate of its own so no fix is spent on a crossing that would
  only be dropped), routed by `GeofenceReceiver` and `PlaceWatcher.look()` — **and it is met as
  it is written** (0.104.0): a doorway is the line being crossed, a state is being on that side
  at all, which is the reading a phone that never crosses needs ("si ya estás en el garaje").
  `stepPlaceWatch` is where the difference lives and it is one line — the first judgement that
  finds the phone on a state's own side is news — so a routine's circle carries `onCrossing` as
  the rule wrote it rather than a forced `true`. **And a routine's gated circle keeps its
  memory** (0.106.0): the quiet gates the circle, a gated routine circle is `resting`, and
  `PlaceWatcher.watching` remembers a resting routine circle whatever its reading — an ordinary
  state under a recurrence must be forgotten across its rest (or "mientras esté en casa, y
  vuelve cada día" rings once), but forgetting a routine's state across the quiet made the
  first look after it call the phone's unchanged side news, and a place that counts as done
  counted the routine done again at the end of every quiet; the deadline never came. Kept, a
  state fires when the phone comes to that side, or is already there the first time anybody
  looks, and not again until it has left. A routine put off to a place keeps its vouching
  (`RESETS`) circles beside the snooze's (`watchedCircles`), so leaving the garage still counts.
  `undoReset` never moves the count forward past a later "hecho", and records `UNRESET`. **A question dropped at a fence nobody could judge in advance, inside a window
  still open, is tried again** every quarter of an hour until the window closes (0.107.0,
  `ASK_RETRY`, `closesFrom`, `ReminderScheduler.armAskRetry` — kept in memory so the next re-arm
  does not put tomorrow's question in its place; a process death loses it, which is the day's
  question lost the way it always was; a `ConcurrentHashMap` since 0.108.0, because it is read
  under the scheduler's lock and written under `ReminderFiring`'s, and two locks are no lock). **Or the place counts as
  having done it** (`TriggerRule.resets`, `Crossing.RESETS`, `ReminderFiring.resetBy`): leaving
  the garage *is* the car moving. The reset is the write "hecho" makes on a routine, recorded as
  `FiringKind.RESET` with the doorway in its detail, and said in the shade **mute, with
  "deshacer"** (`AlertNotifications.resetNotice` on the net's channel, `ACTION_UNDO_RESET`
  carrying the previous anchor → `undoReset` → `ReminderDao.setLastDealtAt`) — a thing the app
  did on its own has to be visible and reversible. A resetting doorway is not held back while
  the deadline rings: leaving answers the ring as surely as the button does. `PlaceWatcher.accept`'s
  *strict* reading is keyed to the ring, which a routine's doorway never writes, so under a
  routine a doorway is strict once the routine has asked or been done at all. The editor's
  `LocationSheet` puts the role under the side of the line (`RoleChoice`, "cuenta como hecho"
  pre-selected for a place being added — the owner's own reading of what a place is for on a
  routine), and `commitTrigger(index, trigger, resets)` carries it beside the place; the rule
  row wears "cuenta como hecho". `PromptTest` pins the model and a year of the car through
  `Simulation` (which grew `promptAt`, `ask`, `resetBy`, `crossRule`, and an `answer` beside
  `deal`); `PlaceGateTest` the circles; `RoutinePromptDeviceTest` the phone.
  **Places that count only together** (0.216.0, `AllPlaces.kt`, the owner's ask: «varios lugares
  como disparador de hecho, y que al visitarlos todos en un espacio de tiempo X se considere la
  rutina hecha»). A routine with two or more places that count as done can say
  `Recurrence.Since.allPlacesWithinMinutes`: every one of them crossed as its own rule says
  (arriving or leaving, doorway or state), inside that many minutes, and the last of them is the
  "hecho". Kept in the recurrence JSON (additive, `EncodeDefault.NEVER`, so no Room migration and
  no vault change; `withSpanOf` carries it across a change of span, and a preset keeps it). The
  places before the last are written down only — `FiringKind.VISITED` with the doorway in its
  detail, no count moved, nothing in the shade — and **the round is read off the history**
  (`placesVisited`), so it survives a process death between two shops: a line counts for a rule
  when it is that rule's index *and* its doorway as the rule stands now (an edit that replaced the
  place is not the place visited), inside the window counted back from the crossing (sliding), and
  after the last "hecho", reset or undo of one (undone, a reset's visits must not complete the next
  round by themselves). `ReminderFiring.resetBy` keeps every gate it had (paused, quiet, echo,
  speed, fences) and adds two: the same rule visited within `PLACE_ECHO` is one visit (the fence
  and the watch report the same crossing), and an incomplete round records the visit instead of
  resetting. The reset that completes it names every place in its mute word (`notif_reset_all`).
  `Rounds` ignores VISITED. The editor's "Y además" card asks «cada uno / todos» above the rules
  only once two places count as done (`AllPlacesChoice`, lengths as chips from 30 min to a week).
  `AllPlacesTest` pins the model; `RoutinePromptDeviceTest` and `RoutinesTourTest` the phone.
- **Evidence: what can vouch for a deed besides a place** (0.217.0, `Evidence.kt`, the owner's
  A1/A2/B3/B6 of `docs/propuestas-rutinas.md`). A routine's rules used to do two jobs on one card,
  asking and vouching; vouching is not a moment to tell anybody anything, and most deeds have no
  place. So `Recurrence.Since.evidence` is a list of its own (additive, `EncodeDefault.NEVER`,
  read element by element through `TolerantEvidence` so an unknown kind is dropped, not the span;
  `withSpanOf` carries it), and the editor gives it its own card, **«Se marca sola cuando…»**
  (`EvidenceSection`): the places marked «cuenta como hecho» — **still rules**, because every part
  of the watch reads rules and a place under a routine already is the evidence it should be — and
  the rest. Which card a place is added from decides whether it asks or vouches
  (`EditorSheet.Configure.vouches`), so `LocationSheet` lost its role choice and asks instead
  **how far to trust it** (`TrustChoice`): counted by itself (the old reset, mute card with
  "deshacer") or **asked first** (`TriggerRule.confirm`, `Evidence.confirm`): a card on the
  question channel, «¿Cuento «X» como hecha?», whose «sí» is `ReminderFiring.confirmVouch` — the
  reset dated to the moment it was seen — and whose «no» is a `DECLINED` line and nothing else;
  unanswered, nothing changes. A place added as evidence opens with its stay asked for (B3:
  `dwellMinutes` already existed; walking past the gym is not training).
  `Voucher` (`AllPlaces.kt`) is the one name for both kinds — `Place(ruleIndex)` or
  `Source(evidenceId)` — and the round of «todas en X» is now every voucher (`vouchers`,
  `vouchersVisited`, `completesRound`): an evidence line is matched by its id, read off its
  detail, `ev:<id>:<kind>:<label>` (`Evidence.detail`, `evidenceWordOf`), which also carries the
  words the history card says once the evidence is gone. `ReminderFiring.vouchLocked` is the gate
  every voucher shares (active, not inside the quiet, not done since `at`, not an echo, the round,
  asking first, the write — dated back through `doneEarlier` when `at` is past), `resetBy` keeps
  only what is a place's own (the rule, the speed, the fences) and `vouchBy` is the door for the
  rest. **The first kind is another routine** (`Evidence.OtherRoutine`, B6): every routine
  "hecho" — `dismiss` (not a skip), `writeDated`, a reset, a confirmed vouch — is passed on
  (`passOn`, `vouchedBy`) to the active routines that name it, **one hop**: what an
  `OtherRoutine` counted is not passed on again, so a chain written by accident cannot mark half
  the list from one tap. `EvidenceTest` pins the model, `EditorStateTest` the form,
  `RoutinePromptDeviceTest` the firing and `RoutinesTourTest` the card.
- **A paired device as evidence** (0.218.0, B2 and B7, `Evidence.Bluetooth`, `BluetoothLinks.kt`,
  `evidence/BluetoothLinkReceiver.kt`): "conectado al coche al menos 10 min". `ACL_CONNECTED` /
  `ACL_DISCONNECTED` are among the few implicit broadcasts a manifest receiver still gets (and are
  protected, so only the system sends them); **car mode is not** (`ACTION_ENTER_CAR_MODE` reaches a
  running app only), which is why B7, Android Auto, is read through the car's Bluetooth and has no
  kind of its own. Android says nothing about how long a link has lasted, so the receiver keeps a
  device-only `LinkBook` (SharedPreferences, never the vault, kept only while some routine names a
  device): open links by address, and links just closed so that one back within `LINK_BLIP` (2 min:
  a tunnel, a petrol station) resumes its session; a session longer than `LINK_STALE` (a day) is a
  disconnect that was missed and says nothing. `bluetoothVouches` is the decision — `minMinutes` 0
  on connecting, otherwise on disconnecting with the session's length, dated to the disconnect —
  and `ReminderFiring.vouchBy` the write. `BLUETOOTH_CONNECT` is asked for in the sheet that picks
  the device (`BluetoothPickerSheet`, the paired list read off the main thread), the card says so
  when it is missing (`BluetoothPermissionRow`), and the diagnostics' permissions line carries
  `bluetooth=`. `BluetoothLinksTest` pins the book and the decision.
- **Evidence read after the fact, before the app bothers anybody** (0.219.0, A3 + B4 + B5,
  `PullEvidence.kt`, `evidence/PhoneRecords.kt`, `evidence/EvidenceWorker.kt`). An app's time on
  screen (`Evidence.AppUse`: the usage log's resumes and pauses as `foregroundSpans`, added up from
  the count's anchor by `usageReachedAt`, 0 = opened at all) and a call (`Evidence.Call`: the call
  log, `sameNumber` on the last nine digits, `callReachedAt` the end of the first call long
  enough) tell nobody as they happen and can be asked what happened since a moment. So
  `ReminderFiring.pullLocked` asks them **before a question is put** (`ask`: counted, no question;
  asked first, its card replaces the question and `askedAt` is stamped), **before a routine's
  deadline or a contact's turn rings** (`fire`, `ruleIndex == null`: counted, not rung; a card
  that asks first goes up beside the ring), and on an hourly `EvidenceWorker` round
  (`lookForEvidence`) so the list does not say "No" about a thing done. What is found is dated to
  when it happened (`vouchLocked` with a past `at`). Evidence read every hour would ask every hour,
  so asking first now writes an `ASKED` line carrying the evidence's detail and `vouchLocked` does
  not ask again about anything at or before it (a `DECLINED` counts as asked). An app asks first by
  default (`addAppEvidence`), a call counts by itself. **Contacts get the evidence card**, offering
  a call alone (`EvidenceKindSheet(contact)`). The person is picked through the system's phone
  picker (`PickPhone`, `ACTION_PICK` on `Phone.CONTENT_URI`: readable without the contacts
  permission); `READ_CALL_LOG` and usage access are asked for in their sheets. Unreadable is the
  same as nothing found. `PullEvidenceTest` pins the reading, `RoutinePromptDeviceTest` a call
  written into the emulator's log by the shell.
- **Walking, running or cycling** (0.220.0, B8, `Evidence.Activity`, `ActivityKind`,
  `evidence/ActivityWatch.kt`): Play Services' activity transitions (ENTER/EXIT of WALKING,
  RUNNING, ON_BICYCLE) through an explicit mutable PendingIntent to `ActivityReceiver`. The
  stretches are kept in the same `LinkBook` a Bluetooth link uses (`bookKey`, its own file through
  `SessionBook`), so a stop at a crossing under `LINK_BLIP` does not end a walk, and an ending
  vouches through `activityVouches`, dated to the event's own moment (its elapsed-realtime turned
  into the wall clock). Asks first by default. **What costs something to watch is watched only
  while it is asked for** (the owner's battery rule, 2026-11-28): one collector in
  `RwilcoApplication` reads the open reminders and registers the transitions for exactly the
  kinds the active routines ask for (removing them and clearing the book when none), and books
  the hourly `EvidenceWorker` only while some active routine has evidence read after the fact.
  `ACTIVITY_RECOGNITION` is asked for in `ActivityPickerSheet`.
- **A flexible span, «cada 2–3 semanas»** (0.221.0, D4; `Recurrence.Since.idealAmount`, `ideal`,
  `routineIdeal`). The span is the limit and the deadline rings there as always; the ideal (same
  unit, below the limit; anything else is no ideal) is where the questions open — `promptOpensAt`
  answers it instead of the last quarter, which reopens the owner's 2026-10-24 rule *per
  routine* at his own choice (`docs/propuestas-rutinas.md`, D4): the quarter stays the default.
  Questions come strictly after the moment they open, as with the quarter. `withSpanOf` keeps the
  ideal while it still sits below the new limit in the same unit. The label reads «Cada 2–3
  semanas desde la última vez» (`rangeRes`), the editor's «Cada cuánto» card carries a «Con
  margen» switch and stepper under the span (`FlexibleSpanRow`), and the routines row says
  «lo ideal en 3 d · vence en 10 d» or «ya toca» (`RoutineRow.ideal`).
- **«¿Cuándo lo haces?»** (0.222.0, D2; `Plans.kt`, `Reminder.plannedAt` — Room v18, a column
  carried by the vault as an additive one). An implementation intention: a moment before the
  deadline (`isPlan`) is kept; `promptsAllowed` keeps the rules quiet until it; `planOwed` is what
  the asking alarm is set for instead (`nextPrompt`, a `Wake` with no rule), and `ask(ruleIndex =
  null)` puts one question worded as the promise (`notif_plan_question`, `ASKED` with
  `PLAN_DETAIL`), which stamps `askedAt` past the plan (`planAsked`) and lets the rules ask again.
  The plan is **spent, not cleared**, by that question, so a deadline that still rings says what
  was promised (`routineRingReason`, `notif_routine_reason_plan`); every "hecho" clears it
  (`dealtWith`'s SQL, `doneEarlier`). A moment past the deadline is a put-off and goes through
  `putOff` (`ReminderFiring.plan` returns false). The doors: a third button on the question card,
  «¿Cuándo?», landing on the routines with the sheet open (`routinePlanDestination`,
  `Routes.Routines.plan`), and the row's ⋯ menu while it is not owed (`onPlan`). `PlanSheet` offers
  `planChoices` — this afternoon, tonight, tomorrow morning/afternoon, Saturday and Sunday mornings
  when they are not tomorrow, in the person's own hours, none past the deadline — and «otro
  momento» (`MomentSheet`). The history says «dijiste que lo harías…» (`FiringKind.PLANNED`, the
  moment in the detail). `PlansTest` pins the model, `RoutinePromptDeviceTest` the doors.
- **Each voucher's record, and the trust it suggests** (0.223.0, E3, `VoucherRecords.kt`). Read
  off the history as written (`voucherRecords`): a RESET is a count, an UNRESET takes the latest
  RESET before it back (the pairing `Rounds` uses), an ASKED line *carrying a detail* is a time it
  asked first (a rule's question carries none), a DECLINED a «no»; filed under `voucherKey` —
  an evidence's id, or a place rule's index and doorway, so a place replaced by an edit starts a
  record of its own. The editor reads the keys off the routine **as saved** (`voucherKeyOf` on
  `existing`) and shows each row's line under it (`RecordLine`), and `trustAdvice` offers a
  button only when the numbers are plain: counting alone and taken back at least twice and a
  third of the time → ask first; asking, answered «sí» at least three times, never «no», never
  undone → stop asking. Nothing changes until the button is pressed (and the form saved).
  `VoucherRecordsTest` pins the reading and the thresholds.
- **Battery and review round** (0.224.0, after the owner's «no pierdas de vista la batería»). What
  costs something to watch is on only while asked for, now including the **Bluetooth link
  receiver**, which is `android:enabled="false"` in the manifest and switched by
  `EvidenceNeeds.listenToBluetooth` (enabled, every earbud and watch woke the process). The hourly
  `EvidenceWorker` is booked only while the phone can answer it (usage access for an app, the call
  log for a call; `EvidenceNeeds.of`, re-asked when `resyncIfGrantsChanged` sees those grants
  change). The activity transitions are re-sent only when the kinds or the boot changed
  (`ActivityWatch.sync`'s stamp), and forced from `RearmWorker` every six hours, because a Play
  Services update drops them silently. The widget has **no `updatePeriodMillis`** (48 wakes a day).
  "Hoy" becomes "mañana" through `NextWidget.bookMidnight`, a non-wakeup RTC alarm, booked only while
  a widget is placed. Review fixes: `IntentCompat.getParcelableExtra` (the typed one is API 33;
  ACL broadcasts crashed Android 10–12L). The after-the-fact read starts past the quiet, and per
  evidence past its last ASKED/DECLINED (`pullLocked`); "al abrir" counts a new opening, not a
  session already open. Evidence dated so far back that the routine would be owed at once is
  refused (`datedTooLate`, the ALREADY_DUE fence of "lo hice otro día"). The ask-first echo is
  `PLACE_ECHO` wide. A plan survives an edit while it is still a plan (`rowToSave`). One hop is
  decided from the line's kind in `confirmVouch`. `plan()` answers PLANNED / PUT_OFF / REFUSED.
  Known and left: undoing A's "hecho" does not undo B's reset passed on from it (B has its own
  card with "deshacer").
- `ReminderScheduler` keeps one `setAlarmClock` armed per reminder — the only kind of alarm Doze
  never defers and the rate limiter never holds back — and writes the armed moment back to the
  row. **One pass at a time** (a mutex): passes come from six doors, and two side by side could
  read a row either side of an edit and let the older reading write last — the row and the alarm
  then named a moment somebody had just edited away. Nothing that holds another lock calls back
  into it, so there is no order to get wrong. **The clock's zone is read live**
  (`SystemZoneClock`): `Clock.systemDefaultZone()` copies the zone once, and a process the place
  watch keeps alive for days re-armed every wall-clock moment in the zone it started in, after a
  `TIMEZONE_CHANGED` that had already reached it.
  That, next to `lastFiredAt`, is what makes a firing the phone slept through detectable:
  an armed moment in the past with no ring to match it (`missedFire` — and no answer either: a
  "hecho" or a "posponer" given after the moment, from the card, is an answer to it). **A pass
  holds a missed moment; it never moves it on.** `nextWake` only answers with a moment still
  ahead, so a pass that wrote it back over one that had come and not yet rung was spending
  that moment: two reminders due at nine, the first one's ring re-arming everything while the
  second's broadcast was on its way, and the second arriving to a row saying "nothing armed" and
  dropped as a stray — a day skipped in silence, or a one-shot that never rang. The row and its
  alarm are left as they stand for the delivery in flight, or the next catch-up, to ring. What
  spends a moment is the ring, a judgement in `fire` that dropped it (which writes `armedFor` off
  itself, `spendArmed`, or it would be held and re-judged for ever), a "hecho", a "posponer" or an
  edit. `Simulation.arm` holds the same way, and `HeldMomentTest` pins it. **The row is written
  before the alarm is set, and no alarm is set at all when the row will not take the moment**
  (0.108.0): an alarm the row does not back is the worst of the two ways of failing — the
  delivery arrives, `fire` reads a column saying nothing is armed and drops it as a stray, and
  `missedFire` cannot see it either, because seeing it is exactly what the unwritten column was
  for. The failure is named in the report, whatever the row still holds stays armed-for as far
  as the catch-up is concerned, and the next pass writes it again: late, not never. A pass that
  cannot read the rows at all — `openNow()` throwing, which arms nothing, cancels nothing and
  hands back no missed reminders — says so in the report too, or the report showed an unbroken
  run of "armed=n" with a hole in it that nothing named. What a change has to touch before the
  whole list is worked out again is `schedulingKey` — the rules, the match, what is ticked off,
  the snooze, the recurrence and the moment it counts from — and deliberately not what the
  scheduler itself writes back, or every re-arm would come round as a change and arm everything
  again. `lastDealtAt` is in it for the undo: taking a "hecho" back puts the whole row as it
  was, and on a reminder that stayed ACTIVE either side of it nothing else in the key moves.
  The settings have a key of their own (`settingsKey`): the default hour, the day's start, the
  shape of the day and the safety net's numbers — the last because the net's word is an alarm
  too, and a net re-tuned in Settings used to stay armed on the old numbers until something
  else re-armed. Under ALL only the earliest pending moment is armed, so a phone off across two of them wakes
  owing both and only one is detectably missed; `owedUnderAll` (pure) lists the one-shot
  moments after the missed one that have since passed, and `rearmAndCatchUp` fires them in
  turn, so the set completes late rather than never.
- **A receiver's budget bounds the wait, never the answer** (0.172.0). `AlarmReceiver` and
  `AlertActionReceiver` run the firing as its own job in `appScope` and wait up to nine seconds
  for it; past that they let the broadcast go and the job carries on. They used to cancel it, so a
  ring queued behind another door holding the firing lock (a snooze waiting on a slow settings
  store) was dropped before `markFired`: the re-arm held its moment as missed and nothing caught
  it up until the app was opened or the six-hourly worker came — hours late, and silent by then.
  A ring that outlasts its broadcast also arms itself again a minute on (`armRetry`), in case the
  process does not live to finish it; the armed-moment check drops the retry when it did, and the
  job re-arms once it is done, because the retry wears the reminder's alarm identity and stands
  over whatever the work had armed. A "hecho" from the shade takes its card down at the tap: left
  up while the answer waited for the lock, a second tap spent the next moment as done ahead.
  `rearmAndCatchUp` catches up each reminder on its own: a throw out of one used to end the pass,
  leaving every missed reminder after it unarmed and uncaught on every pass after.
- **A "hecho" deals with whatever is owed** (`momentDealtWith`, pure). Usually that is the firing
  waiting for an answer, and then it spends nothing else. When nothing is waiting, what is being
  dealt with is the moment that was *coming*: a daily at two o'clock ticked off this morning
  means tomorrow's two o'clock is done, the day after is what is next, and ticking it off again
  sends it on another day. The moment goes into `Reminder.dealtThrough` (Room v7), which
  `searchFrom` reads like a ring and `recurrenceAnchor` counts a span from — so "cada día" moves
  a day per "hecho" rather than a day per afternoon somebody happened to tick it off in. It is
  kept apart from `lastFiredAt` on purpose: that one means "it rang", which is what tells a
  firing the phone slept through from one that was answered, and a moment that never rang has no
  business in it. A place answers null: nothing about arriving somewhere can be done in advance.
  **What the reminder becomes is asked of the row as the "hecho" leaves it** — the anchor
  stamped, the moment spent — and not of the row one write behind: without the anchor a
  calendar beside a date already gone had no rest to hand its rule, the date was spent, and "el
  26 a las 20:00, y vuelve cada mes" was filed DONE by the first "hecho" it ever got. The
  mirror holds too (`statusAfterDismissal`): a calendar with no date left finishes the rules
  with it, because a series that has ended has no rest to hand them and, left ACTIVE, a daily
  window beside it spoke again on its own, every day, unfenced. **And a "hecho" only does the
  round that is coming**: with a recurrence on the reminder the moment it may spend is one
  inside the next step, counted from now or from what was already done ahead (which is what
  makes a second "hecho" do the next round). "Al llegar a casa, o el 31 de diciembre" with
  "cada día", swiped done in August, used to spend the 31st of December — the anchor then
  counted a day from *that*, and the place was neither watched nor armed until January.
- `ReminderFiring` is the single place that decides what a firing, a "Hecho" and a snooze do, so
  the alarm, the notification buttons, the alert screen **and Home's swipe** cannot drift apart.
  Every answer it gives is written down before the notification comes down, and its settings read
  is caught and bounded (`settings()`): the other way round, a store that would not answer took
  the whole answer with it — a "posponer" that only cleared the shade, leaving the reminder
  counting down to its own next moment as if nobody had said anything.
  Home's used to file the reminder as DONE itself, which is right for most of them and wrong for
  every one asked to come back: a "cada 6 h" was finished by the swipe instead of starting its
  next round, and the anchor its recurrence counts from was never written down. Under ALL it
  writes the moment down and returns; only the last one goes on to ring. Nothing rings for a
  moment that is not armed: a place happens when it happens, but everything else is checked
  against the row's armed moment, so a stray delivery — a stale alarm, the same broadcast twice
  — is dropped instead of ringing a timer nobody has got round to. A ring is recorded against
  the moment it rang *for* (`momentRungFor`, pure and JVM-tested), not the millisecond the alarm
  arrived, and `nextFire`/`nextWake`
  only look for moments after it (to the millisecond, which is the grain everything is stored
  at). That is what makes a moment spent: an alarm may arrive a breath early, and without it the
  same moment would still be in the future when the scheduler next looks, and ring twice. A
  place is the exception and must not reach for the armed moment at all: it has none of its own,
  and under ANY the armed one belongs to whatever else the reminder is waiting for — recording
  an arrival against it would mark tomorrow's appointment spent before it ever came. A catch-up
  (`late`) must not either: by the time it rings, the re-arm that found the missed moment has
  already written the *next* one into the row, and taking it would spend tomorrow before it came
  — which is how a daily reminder once skipped a day after every night the phone was off. A
  catch-up is recorded as rung now, and stands down if the row already shows a ring at or after
  the moment it is about (the alarm for a past moment arrives at once, racing it). Every entry
  into `ReminderFiring` — a firing, a repeat, "hecho", a snooze — takes one mutex, so two doors
  opening on the same second read each other's writes instead of both ringing. **"Hecho" is one
  write** (`ReminderDao.dealtWith`: the snooze, the round, the anchor and the status together),
  because four writes could be cut in two by a process dying, and a round closed with its anchor
  unmoved is a reminder that never comes back. **A place fence on a catch-up is asked about the
  moment, not about now** (`Fix.speaksFor`): "a las nueve, y sólo si estoy en casa", slept
  through and caught up at noon from the office, is a question about nine o'clock, a fix from
  noon does not answer it, and what nobody can vouch for holds.
  **An anchored recurrence on a reminder with rules is a rest, not a ring.** Dealt with, the
  rules say nothing until the span is up (`Reminder.restUntil`, counted from `lastDealtAt`):
  nothing is armed, no place is watched, a crossing is written down but does not ring. From
  then they speak again — a place is watched again and rings on a *fresh* arrival, a clock
  finds its first moment past the rest. Only when no rule has anything left to say (a date
  that has been, a countdown that ran out) does the recurrence's own moment ring, which is what
  "a las ocho, y luego cada seis horas" means; and rung and ignored, that moment is spent like
  any other (`recurrenceMoment`). With no rules at all the recurrence is the whole arrangement
  and its moment is always the ring.
- **Nothing makes a noise while somebody is asleep** (0.63.0, `hushedByTheHour`,
  `FiringPlan.hushed`). Between bedtime and getting up (`DayShape`, the person's own hours) every
  firing arrives silent and still, whatever its tiles say — the argument the net's own voice was
  already held to (`netSpeaksAloud`), applied to the alarm it was an argument about: a reminder
  asked for at three in the morning is still an alarm at three in the morning. **Two questions,
  either one enough**: asleep *now*, and asleep at the moment the firing is *for*. The second is
  what makes a night moment stay quiet when it is finally seen — a countdown that ran out at four
  on a phone that was off until nine is four o'clock's moment, and ringing it over breakfast is
  that alarm arriving late rather than not arriving. It is still shown, on the card and on Home;
  it is shown without a sound. `hushed()` drops `insistent` with the other two on purpose: a
  repeat *is* the sound again in a few minutes, so leaving it on would schedule a chain of silent
  re-posts through the night, and `playAgain` ends the chain outright rather than posting one.
  **A ring a place set off is the one exception** (0.210.0, owner 2026-11-18: «si un "cuando
  salga de casa" salta a las 4am, debe sonar»; `ringsByPlace`): a place trigger or a «posponer
  hasta llegar a…» rings with everything it asked for, repeats included — walking out of the door
  at four means somebody is up, and a silent card there is the reminder lost at its one moment.
  Only a place that *rang* it: a clock rule fenced by a place, a clock snooze after a place ring
  and a routine's questions keep the night. The row cannot say it (a place snooze rings with no
  rule), so the firing carries it as `EXTRA_BY_PLACE` to the screen, the card's tap and the repeats.
  **It is a switch** (0.212.0, `AppSettings.placesRingAtNight`, on by default), under the hours in
  Settings → Tu día: off, places keep the night like everything else.
  Asked at three doors — `ReminderFiring.fire`, `ReminderFiring.playAgain`, and `AlertActivity`,
  which builds its own plan from the row and would otherwise start the alarm for anybody tapping
  the card at three in the morning. **The rehearsal is the one exemption** (`TestAlert.isTest`):
  somebody pressing "probar una alerta" is asking whether the noise works, and silence is the one
  answer that must never be given to that question.
  **And it is said where it is decided** (0.109.0). The rule is deliberate; what was not was that
  the editor went on promising "Suena mañana 04:00" for a moment it would silence, and that
  `settings_awake_hint` said in so many words that a trigger with an hour of its own *ignored*
  all of this — true when it was written in 0.18.0, false since 0.63.0. `UpcomingLine` marks the
  first moment ("en silencio, estarás durmiendo") when `dayShape.awakeAt` says no and the draft
  asked for a noise at all, and the hint says what actually happens. The first moment only: it is
  the one that reads as the promise, and marking all three is noise.
- **"Al salir de aquí" is as small as the fix can defend, and says how big it came out**
  (0.79.0, 0.80.0). It used to draw a flat 150 m around the position and say none of it: a
  person hears "when I leave here" and pictures the doorstep, while leaving a circle takes the
  radius *plus* the fix's own doubt (`insideAfter`'s `true` branch) — a good two hundred metres
  with an ordinary indoor fix. A reminder put off in a park next door to the house never came
  back, and the app was keeping a promise nobody could read. `hereRadiusM` is the radius now:
  **twice the fix's own accuracy, floored at `SNOOZE_HERE_MIN_RADIUS_M` (100 m)**, so under the
  open sky at ±15 m "aquí" is a hundred metres and the walk home rings it, while indoors at
  ±70 m it is a hundred and forty and nothing is claimed the fix cannot carry; the ceiling is
  free, since nothing sloppier than `HERE_FIX_MAX_ACCURACY_M` may draw "aquí" at all. The floor
  is the guard the flat radius used to be: a wifi position indoors can jump 180 m with the phone
  on a table (it is in the owner's own watch log), and a circle smaller than that noise comes
  back for standing still. The offer carries the metres it would draw right now
  (`SnoozePlace.LeaveHere.radiusM`, from the watch's last position) — an estimate on purpose,
  and the fresh fix the tap asks for only ever makes it tighter, which is the direction that
  rings sooner.
- **The safety net** (`core-model/SafetyNet.kt`) is the one thing the app does about a reminder
  that got away. **There are three ways one does** (`NetWord`), and one switch for all of them, because
  nobody knows in advance which it will be: it **rang and was never answered** (`LET_GO`), it
  **never rang at all** (`NEVER_RANG`) — the moment came while a fence was shut, or while the
  other half of an "a la vez" was false, and there is no moment left for it to ring at
  (`nextFire == null`, never rung, never dealt with). The second one is anchored on
  `lastMomentGone`: the last moment the shape named that came and went, walked forwards from the
  day it was written, because forwards is the only direction any of this arithmetic goes — and
  only ever asked of a reminder with nothing left ahead, which is why the walk is short. The
  third is the wait with nothing under it: **put off until a place whose crossing has not come**
  (`WAITING`, 0.59.0) — nothing on the clock, and if the fence is dropped and the watch blind,
  nothing behind it at all — said two of the longest waits after the ring the snooze answered
  (`placeSnoozeWait`, about two days).
  **Every card about a reminder opens the alert screen, the net's two words included** (0.63.0).
  They used to go elsewhere — `NEVER_RANG` to the form, `WAITING` to Home — for one good reason:
  that screen holds a reminder only while it is owed an answer (`awaitingAnswer`), and neither of
  those is, so the tap would have flashed and done nothing. `ReminderScheduler.EXTRA_ANYWAY` is
  that reason answered instead of worked around: the note's own PendingIntent says the reminder
  is not owed an answer, `AlertActivity` holds it until one is given there, and it **arrives
  silent** — the ringer's plans are built from the reminders *not* opened that way, because a
  note about a moment that already got away is not an alarm whatever its tiles say. The extra is
  also what tells the two cards' PendingIntents apart (a request code; extras are not part of a
  PendingIntent's identity). What it costs is the one door Home was: from the alert screen
  "hecho" ends a wait at a place and a snooze replaces it, but taking that wait *back* without
  answering is still Home's long-press menu.
  **It is not asked for.** It began as a switch on each reminder, which was a switch about the
  one thing nobody can answer in advance — which of your reminders is going to be the one that
  gets away — and anybody who could answer it would not need a net. So it holds for every
  reminder; the switch, the red mark on the card and the chip that filtered by it are all gone,
  and what is left to decide is only how long it waits. Said **once per moment**
  (`Reminder.nudgedAt`) and **only where nothing about the reminder is in the shade already**
  (0.211.0, owner 2026-11-18): with its ring's card, its question or an earlier word still showing
  (`AlertNotifications.cardOpen` over `activeNotifications`), the word is held back. **Held, not
  spent** (0.213.0): "open" means visible in the drawer — a card swiped away or lost to a reboot is
  not — so the word looks again every hour (`NET_RECHECK`, the device-only `NetHolds`, armed through
  `netAlarmAt`) and goes out at the first look that finds the shade clear; `nudgedAt` is stamped only
  when it is said. **At any hour**, quietly: `CHANNEL_NET` is
  `IMPORTANCE_LOW`, silent, still, never a screen and never pinned — the same card with the same
  three buttons — "hecho" and the two snoozes the settings chose — on a line that says *puede
  que se te haya pasado* and a clock counting up from
  the ring. **And, since 0.75.0, on the words themselves: "ICYMI: sacar la basura"**
  (`notif_net_prefix`, both languages). The line that says which kind of card this is sits
  beside the app's name in the smallest type the shade has and is the first thing a narrow row
  drops, so a note about something that got away read exactly like the alarm it was about. The
  mark goes in the title and in the expanded text, where nothing can crop it, and only for the
  words that mean something was missed (`NetWord.saysItGotAway`, pure): `WAITING` is a reminder
  still waiting at its place, and telling somebody they missed it would be the net's one job
  done backwards. **`CANNOT_RING` has a first word of its own** (0.122.0,
  `notif_net_prefix_cannot`, «No suena nunca»): it is neither late nor waiting — its hours and its
  moments never meet, which is the one thing here the app has *proved* — and it used to be the
  only word with no prefix and no subtext at all, so the card the app was surest about was the one
  it explained least. **And the two buttons beside "Hecho" are now what each word needs**:
  `CANNOT_RING` and `NEVER_RANG` get «Arreglarlo», which opens that reminder's form, because a
  snooze cannot help a moment that is not coming; `WAITING` gets «Quitar el posponer»
  (`ACTION_UNSNOOZE` → `ReminderFiring.unsnooze`) — the answer that card is *for*, and until now
  the only door to it was Home's long-press menu; `LET_GO` keeps the two snoozes it always had. What it waits for is `nudgeAt`: the whole wait (`afterHours`, a day) when the
  reminder has nothing left to ring, and otherwise a **tenth** (`fraction`) of the gap to its
  next ring, whichever is shorter — the point being to catch it before the next one buries it.
  Under `minCadenceMinutes` (an hour) it cannot be armed at all: there the next ring already is
  the net.

  **It is heard, and that costs it the licence it had.** A word nobody notices is a word that
  does not do its job, so the app plays the ordinary, non-insistent tone itself
  (`AlertAudio.playOnce`) at **half** an alarm (`NET_GAIN`) — the channel stays mute, because a
  channel's tone plays at whatever the slider says and there is no such thing as half a
  notification. Half is amplitude, which is what a volume control is; a perceptual half would
  be a quarter of it and inaudible in a room with anything else going on. The licence it loses
  is "at any hour": that was built on being mute, and half of an alarm at three in the morning
  is still an alarm at three in the morning. So the noise is kept to the hours this person is
  up (`netSpeaksAloud` → `DayShape.awakeAt`, which asks *two* days because a bedtime past
  midnight puts one in the morning inside the night before) and outside them the card is posted
  exactly as mute as it always was. Nothing is lost: the word is in the shade either way, and
  the net is by definition about something that has already got away. `playOnce` is the other
  way of making a noise here — [AlertRinger] builds a player somebody holds and stops, this one
  is reached from a broadcast with no screen behind it, so it releases the player and gives the
  audio back on its own, on completion **and** on error, or a file that would not open would
  leave the app holding transient focus over somebody's music for ever. The gap is `ringCadence`, asked of the *shape* rather than of the row (nothing
  rung, dealt with or done ahead) — a six-hourly
  reminder that rang and was ignored has no next moment of its own (an anchored recurrence
  counts from the "hecho") and its rhythm is six hours all the same. It keeps **its own alarm**,
  on its own `PendingIntent` (`nudgeUri`), deliberately not touching `armedFor`: that column
  means "a firing is owed here", and a net's moment recorded in it would have the catch-up ring
  the reminder rather than whisper about it. And that alarm answers to `nudgeAt` and to nothing
  else: a reminder with nothing left to ring loses its *ring* alarm (`cancelRing`) and keeps the
  net's, because "nothing left to ring" is exactly the reminder the net has a word for — it rang
  and was let go, or its moment came while a fence was shut. Until 0.41.0 the two were cancelled
  together, three lines after the net was armed, so the word was never said about the reminders
  it existed for and only survived on the ones with a next ring — where the next ring already
  is the net. Inexact (`setAndAllowWhileIdle`), because a word a
  quarter of an hour late is the same word and the exact kind would announce the quietest thing
  the app does in the loudest surface the phone has. Everything is asked again at fire time
  (`ReminderFiring.nudge`): a day is long, and dealt with, paused, put off and rung again all
  happen inside it. The three numbers live in Settings, under their own group, which is also
  where the rule is written down — and one line at the foot of the editor (`SafetyNetNote`) says
  what they come to for the reminder being written, because "un aviso discreto 36 min después"
  is a number somebody can agree or disagree with and "una décima parte de la cadencia" is a
  rule they would have to work out.
- `AlertPresenter` decides *where* a firing shows itself: an app open in front of somebody gets
  the banner, and the home screen, a dark screen or the lock screen get the whole screen.
  **Except in car mode, which never gets the screen** (0.174.0, `alertPresentation(driving)`,
  `UiModeManager` — what Android Auto puts the phone in). Android Auto shows no card of ours, so
  a full screen rung on the road waited on the lock until the phone was pulled off the mount, and
  was answered by the hand doing it: back up at 18:17 as the car was left, "Hecho" from it seven
  seconds later, given by nobody who remembers giving it. In the car the card rings as any banner
  does and waits in the shade. The `show` line says `car=`, and every "hecho" says the door it
  came through (`via=alert|shade|home|routines`, `ReminderFiring.dismiss`/`doneOnTime`).
  **The card carries the sound and the buzz either way** (0.163.0, `FiringPlan.notificationSound`).
  Until then the noise followed the presentation — a full-screen ring went out on the silent
  channel and the screen alone made a sound — and when Android did not open the screen (twice in
  a day on the owner's phone, locked, the report with no `opened` line for either) nothing rang
  at all. Now the card rings from the first instant, and the alert screen, when it starts its own
  noise, quiets it in place (`AlertNotifications.quiet`: the same card on the silent channel, only
  once, without its full-screen intent — posted again with it, the system could start the screen
  over itself, and a screen started again rings again). The cost, the owner's choice over a
  watchdog: a second where both are heard, on every screen that does open. And any
  action at all implies a notification (`firingPlan`): a sound or a buzz is made by a channel,
  so "sonido" with "notificación" unticked is still a notification rather than nothing. **A
  reminder written from nothing makes one** (0.109.0): `DEFAULT_ACTIONS` was a card and a buzz,
  which in a pocket is a reminder that did not happen and "no sonó" is what somebody says about
  it, never thinking to look in "Qué pasa" for a tile that was never ticked. It carries
  `Action.SOUND` now. Only a default — a reminder keeps its own set in its own column — but the
  constant alone would have reached nobody: the settings blob is encoded with every field and is
  written on the first launch of every build, so `SettingsStore`'s read path carries it across
  (`withSound`, tested) **and only over the old pair exactly**, because a set with the insistent
  tone, a set with the full screen, and an empty set (which means "let the moment pass in
  silence") are all somebody's answer. That
  needs two permissions granted by hand — usage access (to tell an app from the launcher) and
  "display over other apps" (Android forbids a background activity start without it). Missing
  either falls back to the banner, which is what the system does on its own, and Settings says
  so. The decision itself is a pure function with JVM tests. "Hecho" finishes
  a one-shot and leaves anything that can come round again.
- **What the shade actually shows** (`AlertNotifications`): the reminder's words as the title,
  **why it rang** on the line under them, the tags beside the app's name, three actions
  ("Hecho", ten minutes, two hours — three is what a notification shows), the amber on the glyph
  and the app-name line (`AMBER_ARGB`, the one place that cannot ask a Compose theme for a colour
  because it is built in a receiver), and the time. A missed one counts *up* from the moment it
  should have rung — "this should have reached you an hour and ten minutes ago" is the whole
  point of that notification, and a bare timestamp makes somebody work it out. One asked to
  insist (`SOUND_UNTIL_ANSWERED`) is `setOngoing`, so the half-asleep swipe that clears the shade
  cannot take it; everything else stays swipeable, because most reminders are read and let go.
- **The size of the buttons is the system's, not ours.** Every card adds its actions the same
  way (`addAction(0, words, intent)`), and Android draws them as full-height pills across the
  width — its "emphasized mode" — only on a notification that carries a full-screen intent (or
  is a `CallStyle`): `Notification.java`, `applyStandardTemplateWithActions`, `emphasizedMode =
  mN.fullScreenIntent != null || p.mCallStyleActions || FLAG_FSI_REQUESTED_BUT_DENIED`. So the
  ring's "Hecho" and snoozes are big, and the "deshacer" card's, a routine's question's, a
  contact's, a missed ring's and the ring's own when the app is in front are the small text
  ones. Asked and answered on 2026-09-14: it stays that way. The two ways to even it out were a
  full-screen intent the quiet cards never launch (a channel raised to "urgent" by hand would
  launch it) or a custom `RemoteViews` layout under `DecoratedCustomViewStyle` (an approximation
  the OEMs each draw their own way), and neither was worth it.
- **The line under the title is why it arrived, not the title again.** It was the reminder's own
  words in the title and the same words underneath — one sentence twice, and the second one
  carrying nothing at the moment somebody most needs telling *why their phone just went off*. It
  is now the sentence the editor shows over its save button, minus the words themselves
  (`reminderSummary`): "al llegar a Casa", "a las 18:30 cualquier día, y vuelve cada semana",
  the rules joined by the word their reading joins them with and the fences said as "sólo …".
  The tags move to the sub-text, beside the app's name, which is where a label belongs — and
  give that place up to the net's word or a missed ring's, which is about *this* arrival rather
  than about the reminder. A reminder with no rules at all leaves the line off rather than
  printing a blank one.
  **Except a routine's** (0.159.0, `routineRingReason`, `Reminder.ringReason`): "Su plazo: cada 5
  días desde la última vez · venció ayer 10:00". A routine rings for its plazo alone — its rules
  only ask, or count it as done — so the rules' sentence named something that did not happen. The
  owner's card for "entrenar, al llevar 15 min en el parque" came back from "mañana a la misma
  hora" a day after its deadline, with the phone nowhere near the park, and read as if the park
  had rung it. The alert screen already said the plazo (`alert_routine_span`); the card now says
  it too, with the moment it ran out (`dayStart` is threaded through `AlertPresenter.show` and
  `post` for that), since a snooze's return arrives long after it. `NotificationReasonTest` pins it.
  **Which is why the phrasing stopped being a Compose thing.** `triggerPhrase`, `conditionPhrase`
  and `recurrenceLabel` read their strings out of the composition, which is fine while the only
  reader is a screen and impossible from a receiver — and two functions saying the same sentence
  drift, which on a notification means the shade quietly disagreeing with the form about what a
  rule means. So the three things composition was being asked for (the strings, the language, the
  clock's shape) are carried in `Words` instead: a screen fills it from composition
  (`rememberWords`), anything else from a `Context` (`Context.words()`), and there is one
  function per sentence. `recurrenceLabel` and its two helpers moved out of `RecurrenceSection`
  into `ui/format` at the same time, beside the trigger wording they belong with.

  All of them join one bundle with a summary line, and **the summary comes down only when there
  is nothing left**: cancelling a group's summary cancels its surviving children too, so pulling
  it at "fewer than two" — the reading that sounds right — cleared the shade of an alert somebody
  still had to deal with. `NotificationBundleTest` found that and holds the door shut. **How many
  are left is counted from what the call just did** (`bundleChildren`), not from what the system
  answers: cancelling is handed to a thread of its own and is not done when the call returns, so
  asking straight afterwards could still be told about the notification on its way out — and the
  summary posted for it then stayed behind alone, an empty line reading "1 recordatorio" over
  nothing, to be swiped away by hand. There is
  nothing above `IMPORTANCE_HIGH` + `PRIORITY_HIGH` + `CATEGORY_ALARM` for an ordinary
  notification; anything more prominent than this means `MessagingStyle` conversations or
  `CallStyle`, which are a different kind of thing to be.
- **A chosen sound is copied into the app's own storage** (`SoundStore`). A picked file belongs
  to whoever picked it: it can be deleted, moved, emptied out of a downloads folder, or live in
  an app that gets uninstalled, and the persistable permission goes with any of those. An alarm
  whose tone quietly stops existing is the failure this app exists not to have, so the file is
  copied in the moment it is chosen and the reminder points at the copy from then on. It is
  handed out through a `FileProvider` and not as a bare path, because a channel's tone is played
  by **the system**, which cannot read anything inside an app's own files; the read is granted to
  `com.android.systemui` and `android` every time the channels are ensured, since a grant does
  not survive a reboot. `SoundStoreTest` checks that grant against systemui's real uid, because
  a channel the system cannot open is silent and silence is the one failure worse than a wrong
  tone. The channel id already hashes the Uri, so adopting a sound makes a new channel with the
  new tone rather than reusing one whose sound is frozen.
- **At launch and after a restore the two tones are settled** (`RwilcoApplication.settleSounds`):
  one of our copies is kept, somebody else's is adopted while it can still be read — which is
  what carries a sound chosen before any of this existed — and anything that cannot be opened at
  all goes back to the phone's own alarm. A vault from another phone names files that were never
  on this one, and the honest answer to that is the default tone, not silence and not a broken
  setting. It is written back only when something actually changed, because a settings write
  re-encodes the whole blob and a restored one from a newer build carries fields this build has
  no words for. Copies nothing points at are then dropped; the one thing that costs is undoing a
  restore that had changed the sound, which lands on the default tone like any missing one.
- **Channels of a tone or rhythm nobody rings any more are deleted** (0.67.0,
  `staleAlertChannels`, pinned by `AlertChannelsTest`; the sweep is in `ensureChannels`). A
  channel is made per tone, rhythm and DND grant and nothing ever deleted one, so the phone's
  list grew a channel per choice ever made — and one muted under an old tone counted as "a
  reminder channel is muted" on Home for good. Only the four the current settings ring are kept
  (`missed_`/`net_` are not alert channels and stay). Which is why the application no longer
  makes the channels with the defaults at start-up: it waits for the settings and makes them
  with the chosen tone, or every launch would have swept the chosen ones and remade them at the
  next ring. A ring that arrives before the settings do makes its own (`post` calls
  `ensureChannels`). **And expanded, a card shows the words whole** (`bigText` is the text and
  then the reason): the title is one ellipsised line collapsed and expanded, so a long reminder
  could not be read from the shade at all.
- **Two tones, split by what the reminder was asked to do** (`AppSettings.soundFor`): "sonido"
  says it once, "hasta que reciba caso" comes back every few minutes until somebody answers, and
  a tone that is right for the first is often wrong for the second — you are going to hear the
  second one five times. `insistentSound` is null until somebody draws that distinction, and null
  means "the same one": a default of its own would have quietly changed what half of everybody's
  reminders sound like on the update, which is the one thing an alarm may never do. The switch
  that turns it on starts from whatever is already chosen, for the same reason. The alert screen
  can be carrying several reminders at once and takes the insistent tone if any of them asks for
  it. The channel id already carries the tone, so a second one is simply a second channel.
  **The choice is offered whether or not anything is asking for it yet**: the switch sat inside
  the fold that hides the round's two numbers (how many times, how far apart — those do only
  mean something to a reminder that has asked for one, and they stay there), so with nothing
  insistent written yet the row was simply absent, and somebody who went to Settings to choose
  that tone found no such setting. A preference that appears only after you have written the
  reminder is, to anybody looking for it, a preference the app does not have.
- `AlertNotifications` has one channel per sound/vibration combination, because a channel's
  sound is fixed the moment it is created — which is also how the vibration setting reaches a
  notification: the chosen rhythm is part of the channel id, so changing it means a different
  channel rather than an edit Android would ignore. Only the rhythm; a channel's pattern is
  durations and nothing else, with no way to say how hard, so a gentle notification and a strong
  one are the same notification. A full-screen alert's notification stays silent: the
  screen does its own ring (`AlertRinger`) — **several times in a row only if that is what was
  asked for** (`insistsOnScreen`, `tonesInARow`): "sonido" says the tone once here as it does
  anywhere else, and "hasta que reciba caso" says it `soundPlays` times back to back (0.154.0;
  until then it looped for the minute), after which that alert's noise is over, buzz and all, as
  if the minute had run out. It looped whatever it was given until 0.36.1, which made the two
  tiles the same thing on the one surface where the difference is loudest — a reminder asked to
  say it once said it over and over for a minute. It gives up at the latest **when the buzz
  does** — one minute,
  `VibrationLimits.LONGEST` — and so does its hold on the screen (`FLAG_KEEP_SCREEN_ON`, set
  while there is a noise and cleared with it). **The hold was dropped in 0.63.0 and is back in
  0.155.0**, at the owner's word: the noise is the screen's own and stops when the screen stops
  being seen (`onStop`), which is right for the power button and wrong for a lock screen dimming
  by itself a few seconds after the alert lit it — three evening timers "did not ring", one of
  them re-alerting four times in half an hour. The report now says what the sound did: a `ring`
  line when it starts (the tone and how many times, vibration, speaker or headphones, the alarm
  volume), when it moves to the speaker, when the tone fails to play, and when it stops and why
  (answered, silenced, a volume key, the round over, the minute run out, the screen gone).
  **A locked phone gets its lock screen back after a minute untouched** (0.193.0,
  `LockScreenReturn`, the owner's call: "nunca más de 1 minuto"). An activity shown over the
  keyguard covers it, and the keyguard's own ~10 s timeout with it, so the display stayed up for
  the phone's screen timeout — measured on the emulator with it at ten minutes: still lit at
  200 s; with the return, dark at ~65 s. An app cannot turn a display off, so the alert steps out
  of the way (`moveTaskToBack`) and the lock screen puts it out; the card stays in the shade, and
  a tap on it, or the next reminder, brings the alert back to the front (both checked on the
  emulator: the second one "joined the screen" and lit it). A touch, a key, or a window over it —
  a sheet, a dialog, the shade, the bouncer, whose touches the activity never sees — starts the
  minute over; an unlocked phone is left to its own timeout. The noise's minute ends at the same
  moment, so leaving first silences it as "the minute ran out", not as a screen gone away.
  The two are one alarm, and they used to end a minute apart: the motor
  stopped at its limit and the looping tone went on alone. Nobody answered in
  a minute because nobody is there, and a display lit at full brightness until somebody comes
  home costs more battery than everything else in this app together. The alert is still on the
  screen when they do, and the notification is still in the shade either way.
- **The bundle is counted once per change, knowing everything that changed** (0.65.2). Cancelling
  a notification is handed to a thread of the system's own and is not done when the call returns,
  which is why `bundleChildren` counts the summary from what the app *did* rather than from what
  `activeNotifications` says. `AlertNotifications.cancel` takes down both of a reminder's cards —
  the ring and the net's word about it — and used to declare them one at a time, in two passes:
  the second subtracted the note from a list that still had the ring in it, counted one, and put
  the summary back over a bundle that was by then empty. So `cancelled` is a **set** now and
  there is one pass. The leftover is the one state that is visible and wrong — while a child is
  there the shade draws the group as the child, so the line is only ever seen when it has nothing
  to stand for — and it is what somebody finds reading "1 recordatorio" and nothing else. The
  platform does not clean it up (checked on API 35, `NotificationBundleTest`) and it is not
  pinned by anything of ours: the line reports itself clearable, and what makes it feel stuck is
  that a swipe on a summary is a dismissal of the *group*. `sweepSummary` — the count against
  nothing of our own — runs at launch beside the other sweeps, because otherwise nothing counts
  the bundle again until the next reminder rings, which on a quiet week is days.
- **The bundle tapped while collapsed opens every ring under it** (0.197.0, the owner's ask). The
  summary line had no intent, so a tap on two bundled rings opened nothing of ours, and each had
  to be tapped on its own. Now the summary carries one (`ReminderScheduler.bundleUri`) while a
  ring is among its children — a bundle of routine questions and notes keeps the system's tap —
  and the shade hands that tap to it (checked on API 35: the body of the collapsed group fires the
  summary's intent, the chevron still expands it). The alert screen then reads the shade *at the
  moment of the tap* (`AlertNotifications.bundleTaps`), not when the line was last posted, since a
  card swiped away since is not on the screen: each ring's card says in its own extras what its tap
  opens (`CardTap`: reminder, rule, held, rings — a PendingIntent cannot be read back), and each is
  opened as its own tap would open it (`tapIntent`), one per reminder, oldest first, the ring's
  card before the net's word about the same reminder. So they arrive the way rings that come in
  together do: strips or one after another, as Settings → Avisos says, quiet unless a card's own
  tap rings (an insistent full screen). `BundleTapsTest` holds the order and the merging,
  `AlertStackTest` the screen. **Never auto-cancel the summary**: taking it down takes the cards
  under it with it.
- **A card that is tapped opens the alert screen without ringing it again** (0.65.1,
  `ReminderScheduler.EXTRA_TAPPED`). `AlertActivity` builds its own plan from the row and rings
  for it, which is right while the moment is arriving and wrong every other time: the noise had
  already been made once — by that screen, or by the notification's own channel when the screen
  was never taken (`soundHere`) — so pulling the shade down half an hour later started the whole
  alarm over, and a card that was deliberately quiet (the missed one on `CHANNEL_MISSED`, or an
  hour somebody is asleep at) made the noise it had just been careful not to make. The extra
  rides on the card's **content** intent and nothing else. The full-screen intent is the same
  reminder and used to be the same `PendingIntent`, and it is the one start that must still ring
  — it *is* the moment arriving, the system bringing the screen up on a phone that is asleep or
  locked — so the two are built apart now and told apart by request code (extras are not part of
  a PendingIntent's identity). `AlertActivity` holds the ids in `silenced`, saved across a
  rotation like the rest of the screen, and takes one out — starting the noise, `ringEpoch` — the
  moment its own alarm does arrive for a card already open: a wait at a place whose door opens
  while somebody is looking at it. `EXTRA_ANYWAY` implies it; what it adds on top is the holding.
  **The one exception is "hasta que reciba caso" on a full screen** (0.162.0, `FiringPlan.tapRings`,
  reported as a bug): that noise is not over until the reminder is answered, and opened from the
  shade it came up quiet with "Hecho" as the big button — the reflex the silence step exists to
  catch. Its ring card carries `EXTRA_TAP_RINGS` beside `EXTRA_TAPPED`, and the screen opens
  ringing, "Silenciar" first, every time that card is tapped. Never the missed card or the net's
  (they are about a ring, not the ring), and never at night (`hushed()` drops `insistent`). The
  diagnostics write that start as `tapped open`, so it does not read as the system's full-screen
  intent arriving late.
- **The audio is handed back when the sound ends, not when the screen is answered** (0.63.0).
  Ducking is not a volume this app sets: `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` asks every other
  app to drop a few decibels and stay there until the focus is abandoned. `AlertRinger` only ever
  abandoned it in `stop()` — the alert answered, or the minute running out — and nothing watched a
  *one-shot* tone finish, so two seconds of chime held somebody's music down for the rest of that
  minute. It is the same seam as the silence step and `AlertAudio.playOnce`'s own listener: a
  sound that says itself once has an end nobody was looking at. `soundOver()` is that end — the
  player, the focus and the pending handover to the speaker — and it is deliberately **not** the
  buzz, which has its own minute to run and outlives the tone by fifty-eight seconds. A looping
  tone has no completion to listen for and rightly holds the focus until it is silenced.
- **Where the sound comes out, and what it does to the rest** (`AlertAudio`): the alarm stream
  always, but routed to the headphones when a pair is connected (`setPreferredDevice`, looked up
  at the moment of playing so a pair unplugged a minute ago cannot swallow a reminder;
  `AppSettings.alertToHeadphones`, on, and off is the honest setting for earbuds that live in a
  drawer). **And ten seconds later it comes out of the phone anyway** (twenty until 0.153.0)
  (`AlertAudio.HEADPHONES_GRACE_MS`, `toSpeaker`, scheduled by `AlertRinger` and cancelled by
  its `stop`): a pair of earbuds is not proof that anybody is listening through them. Bluetooth
  headphones routinely hold two devices, and while the other one has the channel the alarm is
  played into a link that is not carrying it — with nothing visible from here, because the
  headset is connected, the routing is accepted and the player says it is playing. Twenty
  seconds is long enough for somebody actually wearing them to have reached for the screen and
  leaves forty of the noise's own minute out loud. The speaker is named outright
  (`TYPE_BUILTIN_SPEAKER`) rather than the preference simply cleared, because the platform's
  answer for an alarm with A2DP connected is not the same on every phone, which is the exact
  uncertainty this exists to end. And the focus request is `TRANSIENT_MAY_DUCK`, not `EXCLUSIVE`: a ten-second chime
  has no business ending somebody's podcast, so the music drops a few decibels underneath and
  comes back by itself. The previews in Settings use the same two, or they are previews of
  something else — one for the tone, one for the continuous ring a full-screen alert makes
  (capped at half a minute), one for the insistent round with its waits shortened; each button
  is its own "parar" while it plays, and the alarm volume is a slider right there, since
  choosing a sound without it is guesswork.
- **The sound is a choice, in two parts.** *Which* one — `AppSettings.alertSound`: one of four
  chimes the app brings with it, the phone's own alarm tone, or a file somebody picked. The
  chimes are synthesised rather than sourced (`scripts/chimes.py`, run it and the same files
  come out), so they are the app's own and licensed by nobody, and they are built the way a car
  builds one — the door-left-open chime rather than the buzzer: a low note (330–800 Hz, *below*
  the band that makes a tone shrill) struck and left to decay like a bar hit with a mallet,
  carrying its own octave underneath for warmth and almost nothing above, and then silence.
  The first four sat at 660–1568 Hz with flat-topped envelopes, which is what "beep" is made of. A car does not shout, and a phone that only wants you to
  look at it should not either. A custom file is kept only once `takePersistableUriPermission`
  has succeeded — a picker Uri is readable while the app is in the foreground and an alarm three
  days out is not, so without that it would work while being chosen and be silent when it
  mattered — and anything that will not resolve at play time falls back to the phone's alarm
  tone, because the wrong sound beats no sound.
  And *how insistently* — `Action.SOUND` plays once; `Action.SOUND_UNTIL_ANSWERED` alerts with
  the tone `soundPlays` times in a row, again every `soundGapMinutes` until the reminder is dealt
  with, and `soundRounds` alerts at most (five in a row, five minutes apart, three alerts by
  default — **the owner's shape, 0.154.0**: there used to be two numbers, the first was the
  alerts and each looped for a minute, and "5 veces cada 5 min" read, naturally, as five tones
  and a five-minute rest, for ever). A stored `soundPlays` keeps its number and takes the new
  reading. All three are always in Settings → Sonido, not only once something asks for that
  sound — a setting nobody can find before writing the reminder that needs it is not one. On a
  banner (the phone in somebody's hand) the tone is the notification's own, once per alert: the
  system plays a channel's sound once a post. The two are one choice in the editor, since asking for a sound once and also
  until answered is asking for two contradictory things. The round is a chain of one-shot alarms
  (`SoundRepeater`), each carrying how many plays have gone out and which ring they belong to:
  no column, no migration, nothing written down, because a chain that lives in its own alarms
  needs no memory and a cancelled one leaves none behind. Each link re-posts the notification
  rather than playing a fresh sound — it re-alerts on its own channel, which *is* the sound, and
  it puts the card back in front of somebody who scrolled past — and **takes the screen a second
  time only from nobody** (0.148.0, `alertPresentation(repeat = true)`): in somebody's hand it is
  the banner it always was, but on a locked or dark phone a banner is a sound nothing can stop
  without unlocking — the tap on a lock-screen card asks for the PIN, and an insistent card is
  pinned — so there it is the alert screen again, whose "Silenciar" needs nothing. It rings on a
  screen still up from the first ring, silenced or hushed by the dark (`track(again = true)`, from
  `onNewIntent` only: a rotation rebuilds from the start it was created with and stays quiet),
  because its notification is quiet while a screen makes the sound. **And the volume keys silence
  that screen** (`onKeyDown`, only while there is noise): the control a hand finds in a pocket,
  over the lock, as on an alarm clock. Power already did — the display going dark stops the
  activity, and `onStop` hushes. Everything that ends a round is asked at fire time rather than
  remembered: gone, paused, finished, snoozed, or dealt with since it rang.
- **The vibration is built whole and finite** (`core-model/Vibration.kt`): strength and rhythm
  from `AppSettings.vibration`, and a waveform long enough to last exactly its minute
  (`VibrationLimits.LONGEST`) with **no repeat count**. The obvious way to buzz until somebody
  answers is a repeating waveform stopped by hand, and it is what this app did — but "later" is
  then a promise the app has to keep through a killed process, a crash, a `stop()` that never
  ran, and what is on the other side of a broken promise is a motor buzzing until the battery is
  flat. Handing the whole minute to the system removes the promise. A minute is also as long as
  a coil driving a weight should be asked to work in a stretch, and an alarm that has buzzed for
  one has made its point. Even the unbroken rhythm is a train of two-second stretches with a
  150 ms gap between them rather than one continuous minute: unbroken full-amplitude drive is
  the highest-power state the motor has, the gap is about the length of an LRA's own spin-down
  so it reads as texture rather than as a pause, and it hands back a sixteenth of the minute
  with the coil unpowered. Cheap insurance; the honest protection is still the minute itself.
  Amplitude needs a motor that can do it (`hasAmplitudeControl`); where it cannot, gentle and
  strong are the same vibration and Settings says so.
- **The alert does not hold the screen awake** (0.63.0). It used to pin the phone lit for the
  minute the noise lasted, on the reasoning that an alarm nobody can see is not an alarm. But a
  takeover that keeps a phone lit is a decision about somebody's battery and their bedroom that
  the phone's own screen timeout has already made, and this screen is not more entitled to
  override it than anything else here. `setTurnScreenOn` still brings the display up so the alert
  is seen; from there it goes off when the system says so.
- **On the strips screen "Hecho" is never squeezed out** (0.67.0). A strip's answers were one
  `Row` with no weights, so two long offers ("Mañana a la misma hora" beside "Mañana por la
  mañana", both one tap away in Settings) were measured first and "Hecho" got what was left,
  down to nothing — the 0.48.1 bug on the screen that never got the fix. The offers are a
  `FlowRow` that wraps above "Hecho" when they do not fit beside it, and every pill keeps one line.
- `AlertActivity` shows over the lock screen and turns it on; it is its own task so dismissing
  an alarm at three in the morning does not drop anybody into the app's back stack.
  **"Ver" on a locked phone asks for the unlock first** (0.122.0, `AlertView.viewStep`, pure and
  JVM-tested): `MainActivity` is not `showWhenLocked` and must not be — the whole app over a
  locked phone is every reminder readable by whoever picks it up — so the step is OPEN, ASK, or
  STAY, and **the reminder is let go only inside the step that opens** (`openApp`). It used to be
  let go before the start, so "Ver" at three in the morning took the alert away and left the lock
  screen, with nothing to come back to but the notification. A refused or failed unlock leaves
  the alert exactly as it was, which is the honest answer and needs no words of its own; one
  bouncer at a time (`askingUnlock`, cleared in `onStop` for the skins whose callback never
  comes). The keyguard is the one thing here no test on the emulator can answer: the image has
  none, and `requestDismissKeyguard` on an unlocked phone answers "succeeded" before the call
  returns. "Hecho" is
  the bottom-most control on it, because the bottom of the screen is where a half-awake thumb
  lands and it belongs to the one answer the screen is asking for; "Ver" (which opens the form)
  sits above it, having once sat below.
  **While it is making a noise, that button is "Silenciar" instead.** Half awake with the phone
  buzzing, "make it stop" and "I have done that" are the same reflex and only one of them is
  true — and a reminder dismissed without being read is gone for good. So the noise gets its own
  answer, in the `errorContainer` red nothing else on the screen wears, and the reminder is left
  exactly as it was: the words, the snoozes and "Ver" all still there to decide with. One button
  and not two, so nothing moves under the thumb — it changes colour, glyph and word in place
  (animated), which is the whole of the feedback that the tap did something; two buttons stacked
  would put "Hecho" where the eye already is and make the silence a step people skip. What it
  asks about is whether there is a noise *now* (`AlertActivity.noise`, set with the ringer and
  cleared by `hush`), so it goes back to "Hecho" when the minute runs out on its own as well as
  when somebody presses it. **And only a noise that outlives the tap counts** (`asksToBeSilenced`,
  `core-model`): the buzz, which is built as a whole minute of waveform whatever its rhythm, and
  the insistent tone, which loops for as long. A plain "sonido" says its tone once and stops
  after a second or two, and nothing ever cleared the flag — so the red button stood over "Hecho"
  for the remaining fifty-eight seconds of a silent room, which is a step somebody pays for and
  gets nothing back from. The argument for the step is about answering a *noise* by mistake; with
  no noise there is no mistake to make. `AlertStackScreen` gets the same answer as a full-width row above
  the strips rather than a swap: there is no one button on that screen to take over, and every
  strip's own "Hecho" belongs to a reminder somebody has to have read.
  **Two reminders within moments of each other both reach the screen.** It is `singleTask`
  and no start clears its task any more (every start once carried `CLEAR_TASK`, so the second
  alert destroyed the first — whose notification, posted on the silent full-screen channel,
  then read as "never rang"); the second arrives through `onNewIntent` and joins. What the
  screen does with it is `AppSettings.alertStacking`: one after the other (the next appears the
  instant the first is answered, with "N más esperando" over the words) or as strips
  (`AlertStackScreen`, each with its own "Hecho"). **"Ver" on a strip is that reminder given the
  whole screen** (0.73.0, `AlertActivity.focused`), not the edit form: a strip is the alert in
  small — two snoozes out of seven, no place answers, four lines of words — and what somebody
  reaches for when they cannot deal with one *among* the others is the rest of the alert, not a
  form, which is the last thing wanted with a phone buzzing. The arrow beside the wordmark
  (`AlertScreen(onBack)`) and the back gesture hand it back; answering it does the same, since
  `drop` clears the focus and the strips come back with one fewer — and the last one left is the
  single alert anyway, so the arrow is only there while there is a stack behind it. It is a
  **tap**, not a hold: it answers nothing and undoes itself, like "Posponer todos" unfolding —
  though it sleeps through the guard's countdown with the rest of the strip, and it carries the
  reminder's own words in its description (`alert_view_one`), because three strips are three
  "Ver"s and the verb alone names none of them. The full screen it opens skips the countdown
  (`openedOnPurpose`): the eyes arrived first, on a screen that was already armed. **Under the strips, one answer for all of
  them (0.52.0)**: "Hecho con todos" is a `HoldButton` — it is three in the morning and five
  reminders are gone on release — and "Posponer todos" unfolds the strip's two offers once for
  everyone; `AlertActivity.answerAll` empties the screen first and answers each in turn through
  the same `ReminderFiring` doors. The hold ring draws in the screen's own `HoldOverlay`, since
  the app's host is not under an alert. Every reminder on the screen is watched in
  the database and leaves when it stops being `awaitingAnswer` (pure, `Firing.kt`) — so
  "Hecho" from the shade takes it down here too — and the ring's minute starts
  over for each arrival.
- `GeofenceManager` registers the place rules with Play Services, wholesale, and re-registers on
  boot and from `RearmWorker` (a reboot or a Play Services update drops them all) — and on the
  spot when Play Services says it has dropped them (`GeofenceReceiver`, an event with
  `GEOFENCE_NOT_AVAILABLE`: location switched off, the network provider gone), which used to go
  to the log and nowhere else, leaving the places blind until the six-hourly pass.
  **And again once they can be** (0.172.0, `syncIfLost`, `fencesWorthRetrying`): the on-the-spot
  attempt runs with location still off and fails, so a phone whose location went off for the
  night had no fences until the worker came round. After every look that got a fix, and whenever
  somebody opens the app, a sync whose last attempt left no fences in is tried again if location
  is on — free otherwise, and no more than every half hour (`RETRY_FENCES_EVERY`): Play Services
  can refuse with location on, and every look near a place was a full remove-and-add. Syncs are
  one at a time now (a lock): each is a remove and an add, and two side by side could land one's
  remove after the other's add.
  **Wholesale, but no longer on every process start (0.53.0).** `sync()` runs from
  `Application.onCreate`, and the place watch's own alarm starts the process every few minutes
  to an hour on a phone that kills it — so the fences were torn down and put back at the
  watch's cadence, and a crossing in the gap between the remove and the add was a crossing
  nobody saw. A sync first works out what it *would* register (`geofenceFingerprint`, pure: the
  ids, which carry their circles and which way they are waited on, plus whether the grant is
  there) and compares it with what it last did (`GeofenceStore`, its own file); the same
  answer leaves Play Services alone and says `fences=n unchanged` in the log. The memory is of
  the *outcome* — written once the fences are known to be in, cleared when Play refused, so a
  refusal is asked again. `RearmWorker` alone forces a fresh registration, because it is the one
  caller that runs *because* the system's copy may be gone: boot, an update, `NOT_AVAILABLE`,
  the six-hourly net. The remove
  before each registration is awaited: both go through the same `PendingIntent`, and a remove
  completing after the add took every fence just registered with it. Whether that remove was
  *answered* is part of the outcome too (0.59.0): unanswered, the fingerprint is not written
  even when the add went in — the stale remove can still land on top of it — so the next sync
  from any door registers again. The list itself, which circles deserve one of the hundred
  fences with the snooze circle never among the ones cut, is `geofenceChoices` (core-model,
  tested); the manager keeps the radios. That is the
  net: free, always on, the system's own word on where the phone is. Settings says where that
  grant stands, whether or not a place reminder exists yet (`LocationPermissionCard`), because
  a refusal discovered later is a reminder that never arrives. A place is judged against its
  conditions when it happens, not when it is armed.
- **Three readings of a list of rules.** `RuleMatch.ANY` ORs them; `ALL` accumulates (every one
  has to have happened, in any order, and the *last* of them rings — see `Reminder.firedRules`)
  **except that a place under ALL is a state and can come undone**: "cuando salga de la oficina,
  y de 18:30 a 20:00" is met by being out of the office, and somebody who goes back for their
  keys is not, so the crossing opposite the one the rule waits for takes its tick off again
  (`Crossing.TAKES_BACK`, `ReminderFiring.untick`). Nothing else on a list of rules can — a date
  that has passed has passed;
  `TOGETHER` is the conjunction, every rule true at the same moment, ringing the instant the
  last one becomes true. That last one needs each trigger read as a *state* (`Trigger.asState`):
  a place asked for as a side of a line is being on it, a `Trigger.Interval` ("de 17 a 19") is
  being in its window, and everything else — a place asked for as a **doorway** included — is a
  **moment**, true at an instant and false either side. So it
  is implemented by folding: `Reminder.togetherRule(i)` hands back rule *i* with every other
  rule's state as one of its conditions, and firing, scheduling (`nextFire`/`nextWake`, which
  once armed the bare rule's moment and rang "a las nueve, y de ocho a diez los lunes" every
  day), Home's rows, the place watch and `warnings` all then run the ordinary conditioned-rule
  machinery. Under TOGETHER the earliest folded moment is the ring, as under ANY; "the last of
  the pending" is ALL's reading alone. Two moments asked to coincide never do, which the fold
  reports as null and `momentsCannotCoincide` says out loud — and "en casa Y a las nueve" is
  *not* that trap, because a place is a state: it means being at home at nine, and it is the
  clock's rule that rings it.
- **The deadline's own alarm (0.83.0).** A third PendingIntent per reminder
  (`rwilco://lapse/<id>`, inexact like the net's, `ReminderScheduler.armLapse`) at
  `Reminder.expiresAt`; the receiver routes it to `ReminderFiring.expire`, which lets the round go
  (`Reminder.lapsed`, through the same one-write `dealtWith` a "hecho" uses, plus the armed moment
  cleared — a moment armed past the deadline is not a firing owed, and the re-arm pass holds
  those). One already past is delivered at once, which is how a deadline the phone slept through
  is applied on the next pass; but a firing still owed (`missedFire`) goes first, so the catch-up
  decides about the moment it was for, and every fire re-arms the lapse behind it. **A held one is
  not armed at all** (`Reminder.lapseAt`, 0.111.0): the moment it names is already behind the
  clock, so the alarm arrived at once, `expire` stood down for the firing owed, and the next pass
  set it again — a wake-up and a decision to do nothing, on every change to any row in the list.
  It was also what made "re-arm on the way out" unsafe there, so that stand-down was the one exit
  in `ReminderFiring` that did not re-arm; both are fixed together, and the deadline comes back
  with the catch-up that resolves the firing. `fire` itself
  asks `expiryDue` of the moment it is about (`late ?: now`), before the note or the ring, and
  only for a rule's own moment: a late event under a timer, which has no fence to refuse it, is
  dropped there and the round let go; a snooze's ring has no rule behind it and is the person's.
  `Simulation` mirrors all of it (`expire`, `lapseAt`), so the journeys run on the JVM.
- **Conditions are the other way into the same conjunction.** They always were, and there are
  two kinds: `Condition.TimeWindow` and
  `Condition.AtPlace` ("y sólo si estoy en casa"). A place condition is the one thing nothing
  can answer in advance, so `nextFireOfRule` leaves it out and arms the alarm anyway
  (`knownInAdvance`), and `ReminderFiring` asks it for real when the alarm goes off — **from the
  watch's memory of which side of that circle the phone is on** (`PlaceWatchState.sideOf`),
  matched on the circle's geometry, because the same doorway is watched under a different id by
  every rule that names it and a condition carries the place with no id to look it up by.
  Measuring the last raw fix against the circle instead — which is what it did — is a second and
  worse opinion about a question that map already answers: it knows nothing of the system's
  geofences (a crossing writes straight into it, with no fix of its own) and it has to resolve
  its own doubt, which `holdsAt` does towards *yes* whenever the fix is sloppier than the circle.
  Fifty metres is the tightest circle the app allows and is smaller than an ordinary network fix
  is accurate, so on exactly the circles somebody draws when they mean "at home and not next
  door" the fence was never a fence: a "a la vez" set rang in the street twenty minutes after
  the phone's own geofences had recorded it leaving. `TogetherPlaceFiringTest` walks that
  evening. The house rule is untouched — a circle nobody has judged still holds, and the memory
  counts only while a fix still speaks for now; past the speed memory it is old news like
  everything else, and no answer means the condition holds. `warnings()` says what can be said
  before somebody waits a week to find out: a rule whose moments never meet its own hours
  (`NeverFires`, which is just `nextFireOfRule` giving up), circles that cannot both be true
  (`PlacesConflict`), either of those under ALL taking the whole reminder down with it
  (`NeverCompletes`), and a bare place rule beside a bare clock rule under ALL, which is legal
  and usually meant as one conditioned rule (`BetterAsCondition`). None of it blocks saving.
  **It is asked with the id the draft will be saved under**, which is minted when the editor
  opens (`EditorViewModel.draftId`) rather than at the save: a random window's moments are drawn
  from that id, so read off any other seed `NeverFires` is a coin flip about a different
  reminder — said of one that rings, unsaid of one that never will. The same reason a countdown
  is stamped and a day left to the day is narrowed where the reminder is written. (The
  calendar's own `recurrenceWarning` needs no id: a calendar with no hour draws *inside* its
  fences, so whether any minute clears them is the same answer on every seed.)
- `PlaceWatcher` is the second opinion, and the one that decides its own cost. However many
  places are being waited on there is **one** alarm, **one** fix and **one** decision: no rule
  polls on its own account. The cadence is the most impatient circle's (`planNextCheck` takes
  the soonest wait any one of them asks for) and the answer is everybody's (`stepPlaceWatch`
  judges them all against that one fix), so a place across town that would settle for half an
  hour is judged every five minutes anyway, at the doorstep's expense and nobody else's. What it watches is every circle still worth watching, and three
  things take circles off that list. A rule's trigger counts only while the rule is still
  pending (`pendingRules` — under ALL a place already ticked off has nothing left to report, and
  both the watch and the hundred-geofence allowance stop spending on it), and not while it
  rests (`restUntil`): a resting circle is left alone but **keeps its memory** of which side of
  the line the phone was on (`Watching.remembered`, merged back on every write), because that
  memory is what the next crossing is judged by. **A place that has rung is owed a leaving
  before it rings again**: the watch's own events already need the memory to say "outside"
  first, and the geofence's word is held to the same standard once `lastFiredAt` is set
  (`crossingIsNews(strict = true)`: a crossing the app has not seen the other side of is not
  news, however stale the last fix). To feed that memory the geofences register *both*
  crossings for every place; `PlaceWatcher.accept` writes either down and answers with what the
  circle says a crossing is worth (`Crossing`: rings it, takes its tick back, or nothing at
  all), and only on a circle that is live — not resting, not outside its hours. The first ring
  keeps the benefit of the doubt.
  The circles named by
  `Condition.AtPlace` are watched for their state alone (`Crossing.NOTHING`, so
  `stepPlaceWatch` never turns one into a firing) and never geofenced, because a geofence
  reports a crossing and a condition has none.
  **The whole of the gating below is pure** (`core-model`, `PlaceGate.kt`:
  `Reminder.watchedCircles`), because the same answer serves two callers — the watch, deciding
  what to spend, and a card, saying whether it is spending — and because none of it could be
  asked anything but a phone while it lived in the watch.
  And **a circle is left alone entirely while the
  hours the rest of its set needs cannot hold** (`List<Condition.TimeWindow>.openFrom`): "en la
  oficina, entre las cinco y las siete" cannot ring at three in the morning however far anybody
  walks, so the watch spends nothing on it and sleeps instead of cancelling. The conjunction of
  windows begins where one of them begins, but not necessarily at its *next* beginning: with
  days on the windows ("los sábados de 10 a 12" and "viernes y sábados de 11 a 13") the first
  opening both allow is Saturday at eleven, which is neither window's next opening — so each
  window's next sixteen openings are probed, and a null is a set whose hours never meet at all. It wakes
  `PlaceWatchPolicy.WINDOW_LEAD` (two hours) *before* the window, not at it: a watch that began
  at the stroke of five would spend its first fix learning which side of the line the phone was
  on, so somebody who walked in at one minute past would have arrived nowhere — and a circle
  judged for the first time at the moment it can ring has had no run-up for its cadence to find
  the phone. Two hours is the run-up; a window once a day still costs two hours of looking
  rather than twenty-four, which is the whole point of gating.
  **A look that finds nothing worth a fix forgets what it can no longer vouch for**: `inside`
  is filtered down to the resting circles (`Watching.remembered`) — listeners included, for the
  reason above — because an answer left standing from before the window closed would have a card
  say "no se cumple ahora mismo" about a circle nothing has looked at since last night. `sync()` always did this; `look()`
  did not, and the mark a person saw then depended on whether the process happened to restart.
  **A state has had its say only if the ring was its own** (`Reminder.lastFiredRule`, Room
  v8): under "cualquiera" a clock sibling ringing at nine and going unanswered used to count as
  the place having spoken, and the arrival at six was dropped for a ring that belonged to a
  different rule. The column is which rule `lastFiredAt` rang for; null — a snooze, a
  recurrence's own moment, every row written before it — is read as it always was.
  **A state that has already had its say is not watched at all.** "Mientras esté en casa" rings
  once a round (`presenceAlreadyRang`), so once it has rung every firing of that rule is dropped
  until somebody deals with it — and a circle that can only produce dropped firings is a radio
  spent to learn nothing. On a real phone it was the one circle with no gate whatsoever: a
  single-rule set has no window to close it and a recurrence cannot rest a reminder nobody has
  dealt with, so it bought a fix every few minutes, GPS included. Only when it is the reminder's
  *only* rule, though: with siblings the circle is still wanted, because under "a la vez" it is
  folded into every other rule as a state and those rules are not spent.
  **Under "todos" a place is never gated by its siblings, only slowed.** It was, once, and that
  was wrong in the way that costs a reminder rather than a battery: a place under ALL is a
  *state*, the crossing that meets it happens when it happens, and a circle switched off until
  a moment six weeks out lost every crossing in between — the set then waiting for a leaving
  that had already happened and would not happen again. So the circle stays on and pays for the
  waiting instead: `WatchedPlace.floor` holds it to `PlaceWatchPolicy.MAX_WAIT` (an hourly wifi
  position, never the GPS) while the soonest sibling moment is more than a run-up away, and
  hands it back to the ordinary distance arithmetic once the set is within `WINDOW_LEAD` of
  being able to ring at all. A floor is that circle's own: a doorstep three streets away still
  sets the cadence for everybody, and this one is judged on the way past for nothing. A place
  already ticked off is watched too, wearing the crossing that would take the tick back.
  **A circle that is only ever asked about is left alone until just before it is asked**:
  "a las nueve, y sólo si estoy en casa" needs the phone's position at nine and at no other
  time, so the condition's circle — and, under "a la vez", a place that cannot ring on its own
  and is only asked at a sibling's moment — is watched from `PlaceWatchPolicy.ASK_LEAD` (five
  minutes) before that rule's next moment (`nextFireOfRule`, after any snooze) and not before;
  the one look it gets is fresh when the alarm asks, and the ordinary cadence carries it there.
  A sibling place cannot gate another place, because answering it would
  need the very fix this exists to avoid spending. The geofences are *not* gated: they are the
  free eye and the net under all of this, and one firing outside its hours costs a condition
  check that says no.
  **A shut gate stops a circle from buying a look; it does not stop it from being told what one
  found.** Every gate above saves the same thing — the radios — and none of them is a reason to
  throw away an answer somebody has already paid for. So a gated circle is handed to
  `stepPlaceWatch` as a *listener* (`Watching.listening`): judged into `inside`, never given to
  `planNextCheck` (it cannot pull the cadence towards itself or wake the GPS) and never turned
  into an event — a reminder that cannot ring must not report a crossing, and `places()`, which
  is what `accept` reads, still excludes it, so neither eye can fire it. The circle behind "el
  26, y cuando llegue a casa" therefore spends the month knowing which side of its line the
  phone is on, at nobody's expense, and the morning its gate opens the first fix is a crossing
  rather than a baseline. What a listener is *not* owed is memory through a look that takes **no
  fix**: what nothing is refreshing is dropped, because a judgement left standing for weeks and
  then subtracted from a fresh one invents a crossing nobody made — and a rule ticked off under
  "todos" by a crossing nobody made is the one mistake here that cannot be seen from the card.
  **A state that rings is not a listener** (0.172.0, `Gated.listens`). A doorway needs the side
  it starts from; "mientras esté en casa" needs the opposite — *not asked yet* — because being
  there when its gate opens is exactly what it is waiting for. Told "home" by every look another
  reminder paid for, a state gated by its hours or resting after a "hecho" opened to a side that
  had not changed and said nothing: "mientras esté en casa, y vuelve cada día" rang once and
  never again, but only on a phone with a second place reminder being watched, which is why it
  looked like it worked. Gated, it is now left out of `listening` (so `sync` drops its memory as
  well), and the first look after the gate finds it true and says so. The fence keeps out of it
  too: `accept` writes no side for a circle that is neither asking nor listening — registered all
  the same, its ENTER at six wrote "home" and the look at the opening found nothing new. And a
  look that would take no fix (`stepWithoutLooking`) is taken after all when the stored fix finds
  something: a state reopened has no side, so a phone lying still found "home" at once, and the
  rest wrote it down and threw the ring away.
  On each check (an allow-while-idle alarm to `PlaceCheckReceiver`,
  exact only for a look under a quarter of an hour away — above that the exactness buys nothing
  Doze was going to honour anyway, and an inexact alarm is one the system may batch with
  everybody else's) it reads one fix from the fused provider at one of three tiers (`FixTier`):
  the satellites only when the nearest line is close and the phone moving, the towers alone when
  the line is still ten kilometres off and the only question is "am I still far?", and the
  wifi/cell blend — which is a wifi scan, and the ordinary cost of a look — for everything
  between, and always from inside a place. A coarse fix cannot invent a crossing, which is what
  makes it safe to spend so little on: `insideAfter` refuses a fix sloppier than the circle on
  the way in and keeps the phone where it was on the way out, and `gapToLine` eats the doubt
  before any of it reaches a cadence, so a vague fix asks to be looked at sooner, never later.
  **Moving is not approaching** (0.82.0). The cadence is "time to the line at the speed the line
  is being approached", and for circles the phone was *outside* of it used to be time-to-the-line
  at the speed the phone happened to be going — which reads a life being lived indoors as an
  approach. A phone two hundred metres from a watched line, carried about its own four walls all
  evening, is never `still` (the sensor fires), so it never earned the back-off, and
  time-to-the-line at walking pace is the two-minute floor: **thirty looks an hour, above the
  rate the log itself calls a fault** (`BUSY_POLLS`). So `planFor` backs off for a phone that is
  still *or* wandering — near a line and no nearer it than last time (`closingM`, the measure
  "when I leave" has always planned by) — and `stepPlaceWatch`'s streak counts those looks too.
  Measured: 2, 2, 4, 8, 15, 15 minutes across an evening instead of 2 for ever, and back to two
  minutes on the first look that closes on anything. **Only near the line**, and that bound is
  the safety of it: far out the distance arithmetic already answers, and a coarse fix's own
  doubt can swallow a kilometre of genuine approach (a car five kilometres off on tower fixes
  measures as closing nothing, and is planned at half an hour by distance alone either way).
  **And a crossing is never a look that found nothing**: walking *into* a place is getting
  further from its line, so the streak resets on any side that changed — which `PlaceWatchDeviceTest`
  caught, an arrival having stopped resetting the count.
  **A circle waiting to be left keeps its own ceiling** (0.82.0). `leavingWait` says half an
  hour is what that case is worth and why — the geofence is the prompt eye, this is the cheap
  second opinion — and the still back-off used to double straight past it to the hour, which is
  what the owner's log showed with a place snooze pending. The cap is on the back-off and never
  on the distance answer: deep inside a place kilometres wide, time-to-the-line is still the
  better number and still wins.
  **Walking past a small circle is arriving at it** (0.199.0). Two minutes is 170 m on foot and a
  fifty-metre circle is 100 m across, so a walk past fitted between two looks with neither inside
  — "sacar dinero, al llegar a la Caixa" was walked past on the way home and never rang, and the
  geofence, which Play Services does not promise under about a hundred metres, said nothing
  either. Two answers, because neither is enough alone. `passFloor`: on foot (moving by fix,
  under `DRIVING_MPS`) and closing on a circle that rings on arrival, the floor under the next
  look drops from two minutes to the time it takes to cross the circle at the planning speed,
  never under `PASS_MIN_WAIT` (30 s) — one closing step is the evidence, because waiting for
  three is further than the whole near zone on foot; a 150 m circle takes longer than the floor
  to cross and nothing changes for it; under half a battery the battery's floor won as before,
  until 2026-11-04 (below: the pass now keeps its looks down to a fifth of a battery).
  Those quick looks ask the provider for a fix no older than a third of the wait
  (`CurrentLocationRequest.maxUpdateAge`): its default hands back the last look's own position,
  which reads as standing still and backs the watch off at the door. And `passedThrough`: two
  looks that both found the phone outside, whose straight line runs within the radius, are an
  arrival (`WatchStep.passed`, an event like any other; the side stays "outside"), because a
  street that clips the edge is inside for twenty seconds and no alarm cadence promises a look
  there. Only while the line is a fair account of the walk — both fixes as sharp as an arrival
  needs, at most `PASS_MAX_M` (250 m) and `PASS_MAX_SPAN` (5 min) apart — and only for circles
  that ring on arriving with no stay asked (`ringsOnPassing`): not a leaving, not a routine's
  question or reset, not before a rule's hours. Wrong, it rings somebody who walked down the next
  street, which is the right way round. The report says `walked through #tag between two looks`,
  since a ring off two "outside" looks otherwise reads as a bug. `PlacePassTest` walks the street
  at several distances from the middle; `PlaceWatchDeviceTest` walks it on a real provider.
  **And what that costs is now said out loud** (0.77.0, `WatchLog.typicalAccuracyM` /
  `radiusOutOfReach`, pure and tested; the line under the radius slider). Arriving takes a fix at
  least as tight as the circle, so on a phone whose positions come back at ±70 m — indoors, on
  wifi, which is where somebody's home circle is judged — a **fifty-metre circle can never be
  entered at all**. The rule is right (a fix vaguer than the circle cannot tell inside from
  outside, and guessing is how a reminder rings twenty minutes after you left) and no rule can
  mend it: the information is not in the fix. What was wrong is that nothing said so — the app
  offers fifty metres, the map draws a neat little circle, and the reminder simply never rings.
  So `LocationSheet` reads the middle of the accuracies the watch's own log carries (eight looks
  at least, or it says nothing about a phone it has barely watched) and, while the radius sits
  under that, says it in the error colour where the radius is chosen. Reported from a phone whose
  home was a 50 m circle and whose evening fixes were 50–72 m.
  **And the card says it too** (0.80.0, `TriggerRowUi.doubtM`). The editor's line reaches the
  next place somebody writes and none of the ones written months ago — which are exactly the
  reminders that are quietly unreliable. Home's rows carry the same note, on the rule it is
  about: the number comes down the same way everything else on that screen does
  (`HomeViewModel`'s `fixAccuracy`, the watch log's own flow, folded into the state combine
  beside the place watch, since the two are one question about where the phone is).
  **It is a situation, not a verdict** (0.81.0), and both halves of that were wrong first time.
  The words said "smaller than this phone can measure", and the owner answered that these
  reminders have been working for months — which is true and is the point: the same fifty metres
  is entered off the ±15 m the street gives and missed off the ±70 m of a wifi position indoors.
  So `typicalAccuracyM` is bounded in time (`ACCURACY_WINDOW`, three hours, at least
  `ACCURACY_MIN_SAMPLE` looks inside it) — a morning of open sky cannot answer for an evening
  indoors, and the mark comes and goes with the situation it is about. And the line is in the
  rule's own muted ink rather than the error colour, saying what is happening now ("ahora mismo
  el móvil te sitúa con ±70 m: puede tardar en ver que llegas aquí"): the app is still trying,
  the next good fix settles the same circle, and the system's own geofences are a second eye
  with signals the app never sees. All of this is best-effort by nature, and the note says so.
  **The cheapest fix is the one already taken.** Before any radio is spent the provider's own
  last position is read — kept warm by whatever else on the phone asks for one, at no cost here —
  and when it answers the question this look was going to ask (`Fix.answersFor`: young next to
  how long the watch has been away from a fresh reading, and its doubt stopping short of the line
  it has to judge) that is the look, and it cost nothing. It is its own kind in the log
  (`NoteKind.CACHE`) and deliberately not a poll, because a saving counted as a poll is a saving
  nobody can see. It hands the fix to
  `stepPlaceWatch` (`core-model`, `PlaceWatch.kt`), which judges every place with hysteresis
  (in takes a fix inside and no sloppier than the place; out takes a fix clearly beyond the
  line), reports the crossings that match a rule, and plans the next look: the time to reach the
  nearest line at the measured speed with headroom, floored at 2 minutes, doubling while the
  phone stands still up to 15 minutes near a line. With no speed to go on (the first look of a
  session) it plans for a slow car and looks again within 15 minutes regardless — an hour blind
  is ninety motorway kilometres — and the speed memory (90 min) outlasts the longest wait, so
  the average over a look-away is the next plan's speed.
  The ceiling is an hour, which **distance alone can lift** (`reachCeiling`): a gap takes
  120 km/h to close, the fastest anybody averages by road, so a place 300 km off cannot be
  arrived at for two and a half hours and is not worth looking at until then. Past 500 km a
  flight is on the table, no road speed bounds anything, and it falls back to the plain hour —
  which next to any flight, door to door, is still short.
  The GPS is only ever asked for near a line and with the phone *known* to be moving, on the
  evidence of two fixes; a drive straight through a place between two looks is not arriving, and
  is the geofence's to call. A place with no history
  — a new rule, first launch — is judged by the next fix, and what that judgement *means*
  depends on the reading: a **state** that finds itself true says so at once (which is how
  "mientras esté en casa", written at home, rings), while a **doorway** (`onCrossing`) is
  baselined without an event and waits until the watch has seen the phone on the far side. Doubt
  in that first fix leans the same way for both — towards the side the rule is about
  (`insideAfter`) — and it buys the state its ring and the doorway its silence.
  **A doorway a fix cannot settle is not baselined at all** (0.72.0, `Fix.settlesFirstSideOf`):
  the app was stricter about arriving than about deciding somebody was already there, and the
  sloppy answer was the one that silenced. Getting in from a side already seen wants a fix at
  least as tight as the circle, so a 100 m fix can never arrive at a 50 m one; but with no
  history that same fix wrote *inside*, because the lean puts anything within `radius +
  accuracy` on the side the rule waits on. "Al llegar" written in the car at the end of the
  street ate its own arrival and then waited for a leaving. So a doorway whose circle is
  smaller than the doubt keeps no entry, and the next look that can answer answers — nothing is
  delayed that could have rung, since a fix that cannot settle the first side could not have
  carried a crossing from the second either. A state and a snooze circle are not asked: the
  state's lean is what buys its ring, and the snooze's first side is the person's own word.
  Only a *first* judgement is ever skipped; a side already seen is held by `insideAfter`.
  While a doorway waits it costs the least of anything in the app.
  **A rate turns the crossing into the start of a count, and the count into the event** (0.85.0,
  `stepDwell`, `Dwelling`, `PlaceWatchState.dwelling`). A circle carrying
  `WatchedPlace.dwell` does not ring when the line is crossed: the crossing opens a count —
  both eyes open one, `stepPlaceWatch` for the one it saw itself and `PlaceWatcher.accept` for
  the one the geofence saw first, without which the side would be written down and the next look
  would find no crossing left to report. Each look after that credits the span since the last
  one to one of three buckets and asks three questions in order: **met** (`heldMs` has reached
  the rate — the crossing happens *now*, which is also the moment any hours on the rule are
  judged at, and that is the honest reading: "en la oficina entre las cinco y las siete, y diez
  minutos allí" is asking about the ten minutes — and asking for *at least* ten, see the hold
  below); **strayed** (more than `dwellTolerance`, a
  third of the rate, spent on the wrong side — dropped in silence, and the circle waits for
  another crossing, because somebody who left has to arrive again); **out of time**
  (`dwellCeiling`).
  **A rate met before its hours is held for them** (0.170.0, `PlaceWatchState.held`,
  `WatchedPlace.ringsFrom`). Ten minutes at home is *at least* ten: home at 18:45, met at 18:55,
  and "de 19:00 a 21:30" beside it used to ring into a firing that refused it as early, after
  which nothing offered it again — a doorway is crossed once (the owner's phone, 2026-09-30).
  The gate hands a rate its rule's next opening (`openFrom` over its windows and, folded in, its
  siblings'), a count met before it becomes a hold instead of an event, and the look the plan
  never lets fall past that opening releases it — if the phone is still on the rule's side — as
  the event the count would have been. The look is armed exact (it is the ring), a rest never
  releases one (a rest reports nothing), and the system's own loitering holds one the same way
  (`holding`). A hold is the tail of a count and lives like one: only while its circle asks for a
  position, and only while the side holds, so a phone seen leaving, a reminder dealt with or a
  gate shut takes it along. Only windows hold (and days, since 2026-11-04) — another fence that
  says no at the opening still drops it, as before — and only an ordinary reminder's doorway
  that rings: a bare doorway was an instant until 2026-11-04 (see "A place does what its rule
  says", below), and a routine's questions keep their own gates. Arriving before the run-up
  (`WINDOW_LEAD`) is still not counted at all.
  **A state with hours of its own is held the same way** (0.172.0). "Mientras esté en casa, y
  sólo si es de 20:00 a 22:00", home since seven: the side was reached early, handed to a firing
  that dropped it, and at eight nothing had changed — silent for the whole evening. Its rule now
  carries the opening too, the step holds a state reached before it (`thereEarly`) exactly as it
  holds a rate met early, and `PlaceWatcher.accept` holds the fence's word on it the way
  `acceptDwell` holds a loitering. Only where folding leaves the rule as it is: under "a la vez"
  a sibling window's own opening asks about the place, and holding as well would ring it twice.
  And **«desde que suena» starts a round of its own** (0.172.0, the owner's call): a state that
  rang and was never answered is quiet only until the rest counted from that ring is over
  (`presenceAlreadyRang` with the clock), and then asks again — as the clock rules always did.
  While it waits it is gated by that rest rather than dropped, because the rest is the moment the
  watch has to wake for and a place arms none of its own; and the round is open from the run-up
  the watch starts asking it at (`MIN_WAIT` before), or a reading taken there was dropped with
  its side written down, and the end of the rest had no change left to report.
  **It counts time, not readings, and that is the whole of why it survives an adaptive cadence.**
  A percentage of the last N positions cannot mean the same thing twice when the cadence itself
  moves, and moving the cadence is what this watch does for a living — the same "75% inside"
  means one thing at a look every two minutes and another at a look every fifteen. It is also
  brutal at the start, where one position on the wrong side is 100% of everything measured. So
  the tolerance is a **budget in minutes**: it only grows, it lands on exactly a quarter of the
  series at the finishing line (3:20 of 13:20 for a ten-minute rate), and one look on the wrong
  side costs a look rather than the reminder.
  **A look vouches for exactly what the count asked it to wait** (`dwellWait`, the rate over
  `DWELL_SAMPLES`, floored at `MIN_WAIT`). The cadence can slip — a battery floor, a process the
  system keeps killing — and the arithmetic cannot: a gap stretched to an hour still credits two
  and a half minutes, and the rest is `blindMs`, which belongs to neither side. That is what
  makes it impossible to ring early off one fix after a silence.
  **While a count runs it outranks every floor in this file**, because every one of them is a
  reason to look away for longer and each is exactly what a count cannot afford: `INSIDE_MIN_WAIT`
  is half an hour, which measures a ten-minute stay as nothing at all, and the "todos" floor is
  the hour. Never GPS and never the towers — the question is "still on the same side of a line I
  am standing next to", which the blend answers and neither of the others does. It also refuses
  the rest (`stepWithoutLooking`): the premise of a rest is that there is nothing to see, and a
  count is the one thing there is — a rest that met one would produce the ring in a branch whose
  contract is that it produces none. **The battery still has the last word**, which is the
  owner's call and the honest one: a phone too low to be looked at often enough cannot measure a
  rate at all. Rather than count for ever it gives up at the ceiling and **says so** — a
  `NoteKind.UNMEASURED` line and a notification (`WatchNotices.notifyUnmeasured`, on by default,
  unlike the busy notice), because nothing rang and nothing was wrong is the one failure a person
  cannot see from any screen.
  **And the system times it too, for free** (`GEOFENCE_TRANSITION_DWELL`). A fence behind a rate
  asks for the transition and carries the rate as its `setLoiteringDelay` — the loitering delay
  that had sat inert since the fences were written, kept so that adding this could not throw.
  Play Services times the same wait out of signals the app never sees, and it is *stricter* than
  the count (its own timer resets on any leaving), so a loitering it reports is a stay by
  anybody's reckoning: `PlaceWatcher.acceptDwell` takes it and the watch's four positions are
  never spent. Only inwards — there is no such transition for staying *away* from a circle, and
  that half is the watch's alone. What guards the two eyes against ringing twice is the count
  itself and not `isPlaceEcho`: five minutes is too narrow when a rate of an hour lets them
  finish a quarter of an hour apart, so whichever finishes it clears it and the other arrives at
  nothing. Which also leaves the watch's own count as the one authority on *giving up*: it
  measures against the circle somebody drew, with this app's hysteresis. The rate is in the
  geofence id (`~10` after the crossing mark, `GeofenceIds`) for the reason the geometry is:
  change ten minutes to twenty and the count that was running was counting something else.
  A state says it *once*: the watch reports the moment it becomes true and holds its tongue
  while it stays true, and what stops a second ring after that is the round it already rang in
  (`presenceAlreadyRang`), which dealing with the reminder starts again. That is also why a
  resting circle keeps its baseline only when it waits for a doorway (`Watching.remembered`): a
  state has to be *asked afresh* when a recurrence's rest is over, or "mientras esté en casa, y
  vuelve cada día" would ring once and never again for a phone that never left.
  Both ways of being inside a place are cheap, for different reasons. Waiting for an *arrival*
  from inside is half an hour a look and never GPS: the only thing that can happen indoors is
  going out, and stepping out and back inside that half hour is not arriving either. Waiting for
  a *leaving* from inside is the case the plain answer gets worst — standing inside a place is
  standing next to its line, so "time to the line" would ask for the fastest cadence in the app,
  all evening, for a door nobody walks through — so it starts at half an hour too and buys its
  way down only with evidence (`leavingWait`).
  **The evidence is how much nearer the line the phone got, and for a while it was how much
  ground the phone covered, which is not the same thing and is the more expensive mistake of the
  two.** A life being lived inside a place covers a radius' worth of floor in half an hour
  without once approaching the door, and the old rule read that as most of the way to leaving:
  the wait sat on its five-minute floor from tea time until bed, twelve fixes an hour for a line
  nobody crossed. It is the one thing in this app that ever announced itself on a battery page —
  by way of the app's own busy notice, which is what it is there for. So the measure is
  `closingM`: the change in *this circle's* gap between the last two fixes, deadbanded by their
  own doubt the way `speedBetween` is, and the plan is the ordinary one after all — time to the
  line, at the rate the line is actually being approached, with the usual headroom, clamped
  between five minutes and the half hour. Walking about closes nothing and costs nothing; walking
  to the door shortens the wait on its own. Never GPS either way, and never the towers either:
  inside is exactly where a fix vaguer than the circle has nothing to say.
  What would otherwise be the price of that rest — a leaving noticed up to half an hour late — is
  bought back by the sensor below: it fires as somebody actually walks out, and the look moves to
  five minutes from now (`stirredWait`). Only ever earlier, only within `NEAR_M` of a line (a
  stir three provinces from the only place being watched means nothing), and the sensor's
  one-shot re-arming caps it at one early look per check.
  **And from inside, a stir has to be going somewhere.** Significant motion means the phone's
  location changed, and a kitchen is a change of location, so a phone being carried about its own
  place stirs every few minutes all evening — every one of which used to buy a look at five
  minutes' notice, which is the same twelve fixes an hour coming back through the other door. So
  stirs from inside a circle are counted, and each one that the following look finds on the same
  side of the same line doubles the next one's notice, 5 to 10 to 20 to the half hour the case
  started at; a look that finds a crossing, or any circle changing sides, starts the count again.
  From *outside* nothing is counted: a phone that has settled near a line and then sets off is
  precisely what the sensor is for. The streak lives in the watcher's memory rather than its
  store, for the same reason the planned moment does — the sensor speaks only for the process
  that armed it.
  Each place plans its own look and the soonest one wins, so an errand across town still sets
  the pace for a phone sitting at home.
  `MotionSensor` is the third witness and the free one: `TYPE_SIGNIFICANT_MOTION`, a one-shot
  hardware trigger evaluated by the sensor hub, no permission, no Play Services, and it keeps
  answering while the app is asleep (Activity Recognition classifies better and costs a runtime
  permission dialog; this app does not spend one on it). Its word is taken **one way only**,
  because a phone flat on a train table feels nothing: firing means the phone moved and ends
  whatever back-off it had earned, while not firing is believed only alongside a pair of fixes
  that say the same — and then it lifts the near-a-line still cap from a quarter of an hour to
  the full one, and lets the watch skip the fix entirely (`stepWithoutLooking`), because a fix taken
  of a phone that has not moved is one already in hand. That skip is bounded by the fix's own
  age: everything downstream is measured from it, so a rest is never allowed to outlive the
  speed memory. If the process died between two checks the registration died with it, and the
  honest answer becomes *I was not listening* — null, and the watch plans as it did before there
  was a sensor. (The same process-local truth is why `plannedAt`/`plannedGapM` live in memory
  rather than the store: the sensor only speaks for the process that armed it, so they are valid
  together or not at all.)
  **The battery has the last word** (`batteryFloor`, read once a check from `BatteryGauge` —
  one property, no broadcast to keep alive; charging reads as nothing to hold back for). Above
  half there is nothing to discuss. Below it the floor under every plan climbs *geometrically*,
  so the half of the fall nobody worries about costs almost nothing (37% left: a two-minute floor
  becomes ten, where a straight line would say thirty-one) and the last quarter costs everything:
  at 25% it is the hour, and the GPS goes with it — an hourly look is not the last few hundred
  metres of an approach, which is the only thing the GPS was ever for. The span it climbs is
  exactly MAX_WAIT / MIN_WAIT, so the fastest cadence the app has becomes the slowest one it has
  and there is nothing under that to fall to. A floor and never a cap, because the alternative
  eats itself: a place 300 km off has already bought two and a half hours, and an empty battery
  is no reason to go and look sooner than that.
  All of that argues in the dark, so the watch keeps its own account of it: `PlaceLogStore` (a
  third DataStore, the one thing in the app that is fine to lose) holds two hundred lines,
  one per look — what it came to (a fix and which tier of radio it woke, a look answered out of
  the cache, a rest, no fix at all, a stir, a crossing, an echo) and every number it decided
  from. `WatchLogScreen`, behind a button in the Location section of Settings, is that list; it
  is a diagnostic screen and reads as one, every figure in the mono face so the rows can be
  compared down the column.
  **And it is written for the person who opens it, not for the person who wrote it.** It was the
  log itself for a while: a kind ("lectura", "eco") and then every number the cadence was argued
  from — metres to the line, speed, what the sensor felt, the still streak, the battery, the
  radio tier — which is a diagnostic trace on the one screen somebody opens to find out whether
  their phone is following them about. All of that is real and all of it is in the diagnostics
  report already (`DiagReport`, "-- place watch --"), which is where a number that needs this
  code open to be understood belongs. So each line here says what happened, in a sentence: *Miró
  dónde estabas · a 210 m de Casa · volvería a mirar en 2 min*, *No hizo falta mirar · ya sabía
  dónde estabas*, *Saliste de Casa*. The wait is said in the tense it is in — it is the plan that
  line made, not a promise being kept now, and on a line from Tuesday the present tense was the
  screen's only lie. Above them, the day in the two numbers that answer the
  question actually being asked (`WatchTally`) — how often it looked, how often it decided not
  to — and which place was nearest, because the cadence is always the nearest circle's ask.
  Two things the raw log was getting wrong on a real phone. A crossing that arrives for a circle
  the watch is no longer spending anything on — one ticked off, one whose hours are shut — has no
  live `WatchedPlace` to read a label from, and fell back to **the geofence id**: a UUID and a
  pin, printed on screen instead of "Club". It now finds the name on the rule itself, and says
  nothing rather than an id when even that is gone.
  Fixing the writing does nothing for a log already written, though, and this one keeps two
  hundred lines — days of somebody's afternoons, ids and all. So there is a guard at the reading
  end too: `GeofenceIds.looksLikeId` knows the shape of one (matched on the `@lat,lng,radius,side`
  tail, because a person may well call a place "Café #1 @ Sol" and nobody calls one
  "@40.50074,-3.66413,150,E"), and `WatchNote.placeName` is what everything that shows a name
  reads. A line whose name is an id has no name, which is what it always meant. And a place named by six rules is six
  geofences, so walking through its door wrote six identical lines; `asEvents` folds a run of
  crossings of the same circle, the same way, inside a minute into the one thing that happened.
  Neither touches the store: the report still has all six, which is where the fact that there
  were six is worth having.
  **Three more the phone found later, all of them the same fault: a line that is true and says
  nothing.** *"El teléfono repitió un aviso de Santiago Bernabéu"* is an echo, and an echo is not
  a crossing — it is Play Services saying again which side of a line the phone is on. So it is
  written as a side and not as a movement (*El teléfono dijo que estabas fuera de Santiago
  Bernabéu · ya estabas fuera antes · no cambió nada*), which needs the claim itself:
  `WatchNote.reported`, because `inside` is what the watch *believed* and on the ordinary echo the
  two agree by definition. They do not agree on the other silence this kind holds — a crossing
  dropped because the app never saw the far side of it (`crossingIsNews(strict = true)`), where
  there is no belief at all — and that one is exactly the answer to *"¿por qué no sonó cuando
  llegué?"*, which is what the screen is for. It says so: *no se te vio salir antes · no sonó nada*.
  **A crossing that came to nothing said so too.** `accept` writes the line either way but acts
  only on a live circle asked for that way round, so *"Saliste de Casa"* read the same whether it
  rang the phone or fell on the floor with the rule's hours shut. `WatchNote.acted` is what came
  of it, decided before the line is written; and it is the one field `asEvents` has to *fold*
  rather than drop, because the six geofences of a place share a circle and not an outcome —
  keeping the head's own answer would print "no sonó nada" over a walk through a door that rang.
  **And the list says which day it is looking at** (`byDay`, `WatchLogScreen`'s day headers: *Hoy*,
  *Ayer*, then `TimeText.dayDate`). A row shows an hour and this log keeps two hundred lines with
  no age on them — four to eight days of a quiet watch, where `DiagLog` expires at seven — so a
  line from last Tuesday at 06:44 read exactly like one from this morning. That is not a small
  thing on the one screen somebody opens to work out what their phone did: it had an entry looking
  like it predated the place it named. A look that spent
  radio counts as a *poll* and a rest does not, which is the whole point of the distinction: with
  `AppSettings.busyWatchNotice` on — off by default — more than `BUSY_POLLS` polls in an hour
  posts one quiet notification (`WatchNotices`), at most one an hour because the window it is
  about is an hour. MIN_WAIT is two minutes, so thirty an hour is all the watch can physically
  do and `BUSY_POLLS` sits at three fifths of it: reaching it takes over half the hour at the
  fastest cadence there is, which is a very long approach on foot or something going wrong.
  A check that gets nothing — location switched off, a cold provider — retries at ten minutes,
  doubling to the hour (`blindRetry`): the answer to "where are you" cannot change until somebody
  opens Settings, and asking every ten minutes all day is the one drain nobody would ever see
  coming. `sync()` (which runs on every process start, and the process starts every time an
  alarm reaches an app the system had cleaned up) leaves a pending look standing unless a place
  has never been judged or nothing is pending at all; looking soon unconditionally would mean a
  second fix five seconds after every check, all day, for a list of places that had not changed.
  A watched circle's id (`GeofenceIds`) carries the circle itself — pin, radius, which way it
  is waited on — and not just the rule's index, because `inside` is remembered by that id: a
  rule deleted above another once handed the survivor the memory of a place that was gone, and
  rang an arrival at somebody who had not moved. An edited circle is a new id, which costs one
  baseline look and rings nothing — which is also the way a place reminder edited *at* the place
  goes quiet until the next real arrival, and the reason `settlesFirstSideOf` exists. With no history the baseline resolves doubt towards silence
  (`insideAfter`): a place waiting for an arrival is inside when the fix *could* be, one waiting
  for a leaving is outside unless the fix is clearly in — a cold provider's first fix is often a
  cell tower's kilometre, and the plain answer off its centre is a guess the next good fix
  "corrects" with an event. The same doubt is no answer to a place condition
  (`Condition.holdsAt`): a fix sloppier than the circle holds it, like no fix at all.
  A crossing Play Services reports is judged the same way (`crossingIsNews`): an arrival
  announced while the app's own recent fix still has the phone inside is a line nobody crossed
  and is dropped, and one that stands is written into the same `inside` map so the other eye
  knows it is old news. Its `strict` reading — "already rung, so it is owed the far side" — is
  now asked only of a doorway; a state needs none of it, because what stops it ringing twice is
  the round, not the geometry. Anything the watch cannot vouch for — no fix, one older than the speed
  memory, a place never judged — is news, because ringing once too often beats never arriving.
  And what it will not vouch for it does not judge by: a fix older than the speed memory — the
  stale one the provider hands back when nothing fresh answers — is treated as no fix at all,
  because writing this morning's position into `inside` is how a real arrival later gets
  dismissed as a place the app thought you were already in.
  Every note says **which circle** it is about — the geometry, rounded to about a kilometre like
  everything else here, never the label, because a place name is somebody's life and a circle is
  a fact about a bug — and how wide the fix's doubt was. Without those, a page of geofence
  crossings says only that *something* was crossed, and a false ring and a real one look
  identical afterwards; both were learnt chasing a real one.
  State lives in
  `PlaceWatchStore` (its own DataStore; written every check). Doze holds allow-while-idle
  alarms to one per nine minutes, and a phone in Doze is a phone not moving, so nothing is
  lost. Both eyes seeing the same arrival ring once: `ReminderFiring` drops a place firing
  that repeats within five minutes of the last ring.
  **The chain of looks is the watch**, so nothing may drop a link. `sync()`, `check()` and
  `accept()` take one mutex — they arrive through different doors at once (the alarm that
  starts a dead process runs the check while the process's own start-up runs the sync) and,
  interleaved, the later write handed the store the earlier one's stale reading and planned a
  "look soon" five seconds after the look just taken. Within a check the next look is armed
  *before* anything rings (ringing is the slow part, and the receiver's budget is ten seconds),
  a check that blows up retries like a blind one, and `PlaceCheckReceiver` calls `recover()` on
  a check it had to cut short, which arms a retry unless a future look is already planned.
  `GeofenceManager.sync()` is bounded too: it sits in the start-up chain ahead of the watch's
  sync, and a Play Services that never answered would have held that behind it for ever.
  Both grants the firing depends on are given by hand in system settings while the app keeps
  running, so `RwilcoApplication.resyncIfGrantsChanged()` (from `MainActivity.onResume`) arms
  what a new grant unlocks — background location: geofences and the watch; exact alarms: the
  alarms — rather than waiting for the six-hourly worker.
- **A place does what its rule says, in the five shapes where it did not** (2026-11-04, the
  owner's «arregla todo» on the trigger-contract audit; `PlaceGate.kt`, `PlaceWatch.kt`,
  `Condition.kt`, `PlaceWatcher`, `ReminderFiring.fire`). Each of these was a reminder meaning one
  thing to its owner and doing another, and every one of them failed the quiet way.
  **A speed is the one after the line.** "Y sólo si voy en coche / andando" was read off the
  average since the last look — inside a place half an hour of it, most on the sofa — and the
  geofence's crossing read a fix from before the crossing at all; "andando" also started at
  1.5 m/s, above a normal pace. Now the speed goes on the fix only when the look before is at
  most `FENCE_SPAN` (5 min) older, and over a longer gap nobody knows, which holds and rings. A
  crossing of a circle whose rule asks how fast (`WatchedPlace.timesSpeed`) with no fresh speed
  in hand is held (`PlaceWatchState.timing`) and the next look comes `SPEED_LOOK` (90 s) later;
  the speed between the two is what the firing reads. The fence's crossing is held the same way
  in `accept`, which asks for a look at once — so it is two looks after the line, never one
  before it — and the wait is bounded by `FENCE_SPAN`, after which it goes on unanswered.
  Walking starts at `ON_FOOT_MPS` (0.7 m/s); every fence written with the old 1.5 reads as the
  new floor (`Condition.Moving.floorMps`), so nothing on a phone is rewritten. Cars stay out of
  the walk-past logic (`passFloor`, `PASS_MAX_M`) as they were. A routine's reset still asks
  `speedUnvouched` and stands back from an unknown speed: the held crossing makes that rare.
  **A walk past keeps its looks on a low battery.** Under half a battery `batteryFloor` spaced
  every look to four minutes and more, three hundred metres on foot, and 0.199.0's walk past a
  small circle never happened. A plan on that last stretch (`WatchPlan.passing`: `passFloor`
  under two minutes) may undercut the floor down to `PASS_SPARING_FLOOR` (20 %); every other
  plan is floored as before, and the GPS still goes at a quarter.
  **What happens before a place's clock opens is held for it, days included.** Three shapes
  judged early, dropped, and never asked again: a doorway with hours ("al llegar a casa, y sólo
  si de 18 a 22", home at 17:30), a state under "todos" with a window plazo (home since three,
  emitted at four when the circle opened and dropped by the window), and a state fenced by days
  ("mientras esté en casa, y sólo el día 1", home since the 31st). Where nothing else in the set
  asks at the opening — alone, under "cualquiera", and under "todos", whose fold is the rule and
  the plazo — the circle's own fences are its clock, so it carries their opening
  (`WatchedPlace.ringsFrom`, now for doorways and under "todos" too) and the step holds what it
  finds before it, as it already did for a rate and a state with hours. Days open with the
  person's day (`TriggerRule.fencesOpenFrom`, `DayShape.awakeOn`), as `Weekday` and a day with no
  hour always have — midnight would ring hushed and spend the round before breakfast — and they
  gate the circle like hours do, two hours before. Under "a la vez" a state is as it was — a
  sibling's own moment asks about it — and a doorway carries its opening there too, as a rate
  does: it is a moment, which no sibling can fold in, so nothing else asks at the window.
  **A doorway crossed while it only listens is held for its gate.** "Al llegar a casa, y vuelve
  cada 24 h desde el hecho": home during the rest and still there when it ended rang nothing —
  the listener had written the side down on the way past and the gate opened onto no change. A
  ringing doorway with no rate (`listensForTheDoor`) seen crossing from a side seen first now
  keeps the moment in `held`, through looks that take no fix as well (`Watching.heldWhileListening`),
  and the first look that asks for it again hands it on if the phone is still there; `accept`
  holds the fence's crossing for such a circle the same way. Arrivals and leavings alike.
  **A stretch with a place in its fences rings when the phone gets there while it is open.** "De
  18 a 20, y sólo si estoy en casa" was asked at six and at no other time, and "el jueves, me da
  igual la hora, y sólo si estoy en la oficina", out at the opening, was lost for good. While a
  stretch (an interval, a day with no hour, a weekday, a range of dates) is open and owed its ring
  — `Reminder.stretchOwed`: no ring of the rule, "hecho" or moment done ahead since it opened, and
  no snooze or rest in front of it — its place condition's circle is a state that rings, and the
  watch hands it to `ReminderFiring.fire(viaCondition = true)`, which takes it as an event
  (`GeofenceIds.conditionRuleOf`) and only while the stretch is still owed. Once a round, alarm
  or place, whichever is first; a moment ("a las nueve, y sólo si…") is still asked once.
  **And a state about being away waits for a reading that can tell.** "Mientras no esté en casa",
  saved on the sofa off a fix as wide as the circle, leaned *outside* on its first judgement and
  spent its ring at once. An EXIT circle that acts is now first judged only off a fix whose whole
  circle of doubt is inside the place or wholly outside it (`settlesFirstSideOf`); "mientras esté
  en casa" keeps its lean towards being there. The words caught up too: a rate names its door
  ("10 min después de llegar a Casa", where "al llevar 10 min en Casa" read as a state), Settings
  says how the watch looks now, and the line under "mientras esté en…" says it rings once.
  Each is pinned by its own regression, in `MovingConditionTest`, `PlacePassTest`, `PlaceGateTest`,
  `PlaceStateTest`, `PlaceHoldTest`, `PlaceConditionTest` and `PlaceArrivalTest`.
- **Diagnostics** (`diag/`): the app's own account of itself, because a reminder that never
  arrived leaves nothing behind — no crash, no error, an empty screen. `Diag.note(tag, text)` is
  written from every decision that could be the one (a firing dropped and why, a re-arm, the
  presentation decision and its five inputs, the vault, the updater, a boot) — and, since
  0.108.0, from the three that used to fail in silence: a pass that could not read the rows at
  all, a card `notify()` refused, and a place crossing consumed on its way to ringing, which is
  the one no later look can report again because `accept()` has already written down which side
  of the line the phone was on. It lands in a ring of
  its own (`DiagLog`: 300 lines, a week, and a repeat of the same line inside a minute replaces
  it rather than piling on), and `Diagnostics.report()` — pure, JVM-tested — turns it and the
  state around it into one block of text to copy: the build and the clock, the ten things the
  phone can do to hold a reminder back, the settings that decide when things ring, the backup,
  and one two-line entry per reminder with every stamp the firing path judges by. It carries no
  reminder text, no tag or place names and no token: a bug lives in the moments, not in the
  words, and a circle rounded to two decimals still tells two of them apart. Behind the last row
  in Settings.
  **What was added after reading one in anger** (0.78.0), which is the only reason anything is
  in it: four circles in one neighbourhood rounded to the same two decimals, so a rule, a watch
  line and a fence count could not be told to be about the same place or three different ones —
  every circle now carries a **tag** (`GeofenceIds.tag`, four hex characters of its own key,
  the same on every line and every report, naming nowhere). A **places section** gathers them,
  one line per circle rather than per reminder: how many rules name it, which side the watch
  believes the phone is on, when it last said anything about it, whether its gate is open or
  shut until when, which reminders it belongs to — and, when the circle is smaller than the
  doubt this phone's own fixes come back with, `UNDER FIX DOUBT (~70m): no arrival can be seen`,
  which is a whole afternoon's puzzle in one clause. The permissions block gained that number
  (`fixAcc`, `WatchLog.typicalAccuracyM`) and the **platform providers** that are switched on,
  because the map's dot and the crosshair knock at that door while the watch uses Play Services'
  — a phone finding positions every quarter of an hour and drawing no dot is telling you they
  are two doors. A **dropped firing names the condition that dropped it**, in the report's own
  vocabulary (`Condition.diagLine`, shared with `ReminderFiring` so the log and the report
  cannot say the same fence two ways) and, for a place, what the watch believed: "you were
  somewhere else", "it was the wrong hour" and "it was the wrong day" used to be the same eleven
  words. And **a reminder the log talks about is never one of the ones left out** of the list —
  the cut is the thirty most recently edited, which is the right cut for a phone at rest and the
  wrong one for a bug: the reminder that was dropped had not been touched in weeks.
  **And a place line says how far the phone is from the middle of the circle** (0.79.0,
  `d=247m` beside `150m in=y`), which is the hysteresis made readable: leaving takes the radius
  *plus* the fix's own doubt (`insideAfter`'s `true` branch), so a watch that still holds a
  phone inside a circle it is well outside the middle of is the app being right and
  unreadable — the second half of the same afternoon, where "al salir de aquí" set in a park
  next door never rang because a hundred and fifty metres plus a fifty-metre doubt is two
  hundred metres of walking, and the park is not that far from the house.
- `SystemEventsReceiver` re-arms after a reboot, an install over ourselves, the clock moving — a
  wall-clock promise is not an instant until a zone says so — and the exact-alarm grant changing
  hands (`ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`): on Android 12 and 13 taking
  "Alarms & reminders" away cancels every exact alarm the app had, and given back, nothing else
  would set them again until the app was opened.
- **Before the first unlock** (0.172.0, `alarm/LockedBoot.kt`). `BOOT_COMPLETED` only arrives once
  somebody unlocks the phone — the database and the settings are in storage it has not decrypted —
  so a phone that restarted at three in the morning armed nothing, and the seven o'clock reminder
  arrived at twenty to eight, unlocked, as a quiet "did not ring on time" card. Every `rearmAll`
  now mirrors each reminder's next moment into device-protected storage (`LockedMirror`: id,
  instant, rule and whether it would make a sound, `soundsWhileLocked` — **never the words**, the
  owner's call; a silent full screen is not said, because the locked channel's one tone is the
  alarm's). A
  `directBootAware` `LockedBootReceiver` hears `LOCKED_BOOT_COMPLETED` and arms them
  (`lockedPlan`, pure: ahead → an alarm; passed during the restart, within `LATE_IS_MISSED` → at
  once; older → the catch-up's); `LockedAlarmReceiver` rings a generic "Tienes un recordatorio" on
  a channel of its own (`locked_v1`, the phone's alarm tone: a chosen tone is in locked storage)
  with `LockedAlertActivity` over the lock screen — silence it (every generic card goes: the screen
  names none), or unlock to see it. Once unlocked, `rearmAndCatchUp` tells a moment already said
  that way as the reminder it was, quietly and without the screen, rather than as missed
  (`fire(announced = true)`), and takes the locked alarms and the generic cards down — the alarms
  as the mirror stood before the re-arm rewrote it, and keeping the mark of any whose catch-up
  threw, so the next pass tells it quietly too rather than ringing it a second time. The process those receivers start must not touch anything
  else: `RwilcoApplication.onCreate` builds nothing before the unlock and waits for
  `ACTION_USER_UNLOCKED`; every dependency is a `Built` delegate, so anything that asks first —
  a component started just after the unlock, ahead of the broadcast — builds the container itself.
  Nothing in `start()` may throw once the container is marked ready, or the collectors after it
  never launch: WorkManager's provider reaches a process started locked only at the unlock, so
  the one call there that can fail is caught.
- **Nothing on the way to the person is allowed to fail quietly.** Every way `fire` has of
  *not* ringing re-arms before it leaves (the alarm that brought it is spent; a drop that left
  nothing behind was a reminder silent until the six-hourly net); `rearmAll` writes the armed
  moment *before* setting the alarm (an alarm for a past moment arrives at once and read the
  row first); the settings are read — with the defaults as the answer to a read that fails —
  *before* `markFired`, so no moment is spent by an exception nothing showed for; the app scope
  has an exception handler and every collector survives a bad pass, because the collector on
  `repository.open` is the only thing that arms a reminder just saved; the settings DataStore
  replaces a corrupt file instead of throwing on every read (so do the place watch's, the
  watch log's and the vault's); `AlarmReceiver` and `AlertActionReceiver` bound themselves
  under the broadcast budget; `MainActivity.onResume` catches up (guarded to once every few
  minutes), so a timer the phone slept through is said when the app is opened. A catch-up under
  `LATE_IS_MISSED` (15 min) rings as the moment itself; past it, it is the quiet note. From the
  moment a ring is written down to the screen it shows on, `fire` runs `NonCancellable` — the
  receiver's timeout cannot land between `markFired` and the showing and spend a moment nothing
  showed — and whatever the showing throws, the re-arm at the end still runs. The place watch
  counts a look as planned only once its alarm exists (`scheduleAt`): planned first, a set that
  threw left `recover()` standing down for a look that was never coming. **And the chain has a second
  way back** (0.108.0). `recover()`'s two callers are both a look that has just been attempted,
  so its only door was the alarm that had failed to be set, and the six-hourly worker was the
  whole recovery. `recoverIfStalled()` is the same thing asked from a door with no look behind
  it — `catchUpIfStale()`, on the app being opened, already rate limited — and it has to ask
  first, because *no alarm* is equally what a watch with nothing to watch looks like: the store
  tells them apart, since `nextCheckAt` is written by the look that planned one and is now
  cleared when the watch stands down (`sync()` always did; `look()` did not, so a resting watch
  named a moment in the past as its next look, wrongly in the report and useless as a signal).
  On the showing side: every alert channel carries **alarm** audio attributes, silent ones
  included, and the live notification is `CATEGORY_ALARM` — which is what lets Do Not Disturb
  tell it from a chat and the ringer switch keep its buzz; with notification-policy access
  granted the channels bypass DND outright (`_dnd` channels). `alertPresentation` asks whether
  the system will honour a full-screen intent at all (Android 14+ can refuse it) and answers
  BANNER on a dark screen when it will not, so the notification makes the noise a screen that
  never came would have made; with the screen on the alert is started *before* the notification
  is posted, and the channel follows whether it took. Notifications switched off make the
  post a no-op, so the screen is tried from anywhere. `AlertRinger` asks for transient audio
  focus that may duck (see the sound bullet above) and buzzes with alarm usage. `AlertPermissionsCard` reads ten states, the five grants
  and the five ways the phone holds a reminder back — battery optimisation, a restricted
  background, total-silence DND, the alarm volume at zero, a muted channel.
- **The trigger-contract round, 1: what a snooze promises** (0.200.0, 2026-11-04). An audit of
  places × hours × days, snoozes and "Vuelve" (six reviewers, a verifier that pinned every claim
  in a probe test) found reminders that meant one thing to their owner and did another; he
  answered «arregla todo». This release is the snooze half.
  **A snooze's ring is the ring it put off** (`ruleRungBy`, `Firing.kt`): `markFired` wrote it
  with no rule, and a null `lastFiredRule` reads to `presenceAlreadyRang` as a legacy row where
  the place may have rung — so "mientras esté en casa, o a las 21:00" with the 21:00 snoozed kept
  the place quiet for the round. It now keeps the row's rule (a place snooze's crossing still
  writes none, so the same pin's rule crossing stays an echo). **«Desde que suena» counts from the
  rule's hour** (`rangFor`, `NextFire.kt`): the anchor is the last moment of the rule the ring is
  written against, up to a day back, so "a las 9, cada 24 h" put off ten minutes no longer rests
  until 9:10 and skips the next nine; `SnoozeJourneyTest`'s "pinned rather than chosen" case is
  now the other way. **A "hecho" on a ring put off on the clock spends nothing ahead**
  (`momentDealtWith`, `ringUnanswered`): the snooze's moment was being taken for the one done in
  advance, eating tomorrow's ring; a snooze from Home before any ring still counts as ahead.
  **"Mañana" is the day you wake up to** (`DayShape.wakingDate`, `Awake.kt`): from midnight to
  halfway between last night's bedtime and this morning's waking, "today" is still the evening
  before — for `Snooze.until(terms)` (TOMORROW_MORNING), `SnoozeSpec.On`, `settleRelativeDates`
  (which now takes the shape), the date sheet's chips, typed and dictated words. "Hoy" and a
  weekday by name stay on the calendar. **A moment the app chooses never lands asleep**
  (`DayShape.awakeHourOn`): a part of the day for a snooze, a date with no hour (`OnDate`) and a
  `DateRange`'s days open at the hour the person gets up when [defaultTime] or the morning part
  would find them asleep (nine on a Saturday for somebody up at ten rang hushed); an hour somebody
  chose is never moved. Spans landing at `dayStart` are left as they were. **"La próxima vez que
  llegue" skips the rest** (`restUntil` answers null while `snoozedToRules`). **«Desde el hecho»
  unanswered comes back** (`unansweredComesBack`, `comeBackMoment`): a reminder whose rules have
  nothing left to say, rung and not answered, is armed again one span after the ring — in
  `nextWake` only, so Home still files it under Vencidos and a later "hecho" spends nothing; the
  card says a swipe is not a "hecho" (`notif_swipe_not_done`, DEALT spans only) and the card's
  delete intent writes a `swiped away` line to the diagnostic log (`ACTION_SWIPED`). A state place
  under DEALT that has rung is still quiet until a "hecho". **What a long snooze costs is said**:
  `ringsSkippedUntil` walks the reminder's own wakes up to the snooze, shown on the held button's
  indicator and under the rows of "A otro momento" from two up (`skipsWorthSaying`; 0 under
  "todos", where a moment is a note); "Quitar el posponer" on a reminder left with nothing to ring
  says so (`unsnoozeLeavesNothing`). Tests: `SnoozeContractTest`, `WakingDayTest`.
- **The trigger-contract round, 2: what "Vuelve" promises** (0.202.0, 2026-11-04; 0.201.0 was a tag pushed onto the 0.200.0 commit by mistake and is skipped). **Under
  "todos", «desde que suena» ends the round at the ring** (`Reminder.ticksOnRing`, `Firing.kt`):
  the ring used to tick every rule, so nothing was pending when the rest was up and the span rang
  alone at the day's start, every day, asking neither the place nor the hour; it now clears the
  ticks and the next round starts from nothing (under «desde el hecho» the set still waits,
  complete, for its "hecho"). **A calendar comes back on its dates, answered or not**:
  `unansweredComesBack` now covers `Recurrence.Calendar` too, and `comeBackMoment` arms its next
  date after an unanswered ring when the rules have nothing left — `nextWake` only, as for spans;
  a rule that keeps speaking (a Friday window under "el primer viernes") is left to speak, as
  `FiringAuditTest` pins. **A "hecho" that answers a ring counts from the ring's day**
  (`answeredRingDay`, «desde el hecho» in whole days): the latest ring not after the "hecho",
  and the "hecho" before the span from it was up; the hour stays the "hecho"'s. A hecho at 00:15
  on a 22:00 daily no longer skips the evening, nor one on Tuesday morning a weekly Monday.
  **Legacy "lunes 9:00 o al llegar a casa"** (`foldRepeats`, now given the reminder's match):
  under "cualquiera" with more than one rule, every legacy repeat a time of day can say
  (`AtTime`, a daily or weekly-on-days `Repeat` with an hour and no end) stays among the rules as
  a `TimeOfDay`, and the first still becomes the calendar; anything else folds as before.
  **The editor takes a dated rule's hour for a span** (`Recurrence.adoptingHourOf`, on picking a
  span only, while the hour is the default and every rule is one-shot with one hour), and the
  hour note says the date only sets the first time and its conditions go with it
  (`recur_hour_once_note`). **A routine's question that can never be put is said**
  (`questionsNeverAsked`, `Prompt.kt`: a daily hour outside the last quarter before the
  deadline, for day spans under four days). And a calendar card with rules says it listens again
  from each date (`card_recurrence_from_calendar_rules`). Tests: `RecurrenceContractTest`,
  `LegacyRepeatsTest`.
- **The trigger-contract round, 3: sets of days, hours and places** (0.203.0, 2026-11-04). The
  places half was done on its own branch (see the bullet before **Diagnostics**); this is the
  rest. **Under "todos" a clock state re-reads itself** (`ticksStanding`, `Firing.kt`;
  `outcomeOfFiring` now takes the moment, zone and shape): a ticked day, stretch of the day or of
  the calendar that no longer holds stops counting, as a place left behind does, and while one is
  in the set a remembered moment that comes round again counts only if its latest occurrence is
  inside the stretch the state is in now — "los viernes" + "a las 20:00" written on a Saturday
  rang at Friday's opening off Saturday's 20:00; it rings Friday at 20:00. One-shot moments are
  never dropped (that would be a set that cannot complete). **A date range opens at its own
  hours** (`nextFireOf`, `DateRange` through `openingOf` when fenced), which ends the false
  "nunca sonará" and the `silentTogether` that read it as "cualquiera". **A stretch open when it
  is written counts from then** (`openAtWriting`, `Reminder.freshlyWritten`: an interval, a
  weekday or a range holding at the minute of writing and still holding rings the minute after,
  inside its fences and the waking hours; `warnings` asks it too, so a range on its last day is
  not "ya ha pasado"). **Resuming past a closed deadline starts a fresh round**
  (`Reminder.roundOnResume`, written by `ReminderRepository.setStatus` before the status so no
  lapse is armed for a round already gone). **«Desde el hecho» state places ask again a span after
  an unanswered ring** (`unansweredRest`, in `presenceAlreadyRang` and `watchedCircles`, which
  gates the single-state circle on it instead of dropping it). The editor: the plazo clause says
  both ends; `BetterAsCondition` covers a time of day; the next-ring line carries a `SetCaveat`
  ("sólo si a esa hora estás en Casa" under "a la vez", "cuando haya ocurrido todo" under "todos")
  and offers `Draft.widenedMoment` — the hour as the start of a three-hour stretch; an edit that
  turns a moment into a state or back asks the match again (`commitTrigger`'s `flipped`); the
  deadline sheet says a plazo with no "Vuelve" ends there. Tests: `CombinationContractTest`,
  `EditorContractTest`.
- **The trigger-contract round, 4: a draw on its days, and the settings' words** (0.204.0,
  2026-11-04). A random draw is made on the days its rule's day fences allow (`RandomDraw.draws`'s
  `days`, reached through `nextFireOf`'s `dayFences` from `nextFireOfRule`; `nextRandom` scans a
  year of periods when there are any): "dos veces por semana, y sólo el día 15" drew from the
  whole week and rang on the 15th about one month in four. With no day fences the draw is,
  to the bit, the one it was. "Tu día" and the default hour are described as what they do now
  (`settings_awake_hint`, `settings_default_time` + its hint), and the days hint says "cualquier
  día de la semana". The audit's probe file (`AuditProbeTest`) was never committed; every claim it
  confirmed is a regression test in the files the four rounds name.
- **The trigger-contract round, 5: the reliability review** (0.205.0, 2026-11-04). Three fresh
  reviewers (time/snooze/recurrence, places, app/editor/words) went over the whole round; 90 tests
  were added (`TimeReliabilityTest`, `PlaceReliabilityTest`, `JourneyReliabilityTest`,
  `AppReliabilityTest`) and every bug they proved is a regression test (`ReviewFindingsTest`,
  `PlaceFindingsTest`). **No alarm in the past**: `openAtWriting` only while the minute after
  writing is ahead, and `comeBackMoment` never answers a moment at or before now (a fence that
  turned a moment away handed the same past moment back, armed, delivered at once, for the rest
  of the evening; and an upgrade would have rung every stale unanswered reminder together).
  **"Todos"**: a ring that ends the round writes the next round's close (`expiryAfterRing`); an
  unanswered round's come-back restarts the round instead of ringing alone, when the set can
  complete again (`roundRestartedOnComeBack`, in `fire` before the outcome); a doorway ticked
  before the stretch that completes the set is dropped (`ticksStanding`), and a random tick is
  judged inside its rule's hours. **Recurrence**: `unansweredRest`/`unansweredComesBack` cover
  calendars and legacy monthly weekdays; `answeredRingDay` takes the person's day start and never
  anchors before the ring; whole days said in hours keep the wall clock across a change of time
  (`restUntil`); a weekday or range written in the small hours opens at that day's waking hour;
  a draw fenced to dates far ahead starts its scan there; a preset folds by its own match; the
  person's own "mañana a las 9:00" is no longer the app's morning (`builtInSaying`).
  `questionsNeverAsked` judges the widest window a round can have. **Places**: the unanswered
  wait gates a circle only where nothing else asks it (not under "a la vez"); a doorway is gated
  by hours, not days (unless no day can ever hold); a stretch's place circle keeps no side from a
  wait (`Gated.keepsSide`), so being there when the rest ends rings; `stretchOwed` walks a date
  range from a day back; a hold from before the round (`WatchedPlace.owedSince`, the last
  "hecho" or resume) is not released; a fence's crossing is released only by two looks after the
  line; a zero over two blurry fixes (`STILL_DOUBT_M`) is no speed; a released hold that asks
  how fast hands on an unknown speed. **App**: a resumed reminder forgets an armed moment that
  passed during the pause; the alert's skip counts are remembered per reminder and the sheet's
  per list; the calendar card says "en sus propias fechas" unless a rule keeps speaking; the date
  sheet's weekday chips start tomorrow. Left as known limits: a speed-timed crossing at the very
  end of its window, a legacy pair of hours resting on the first one's calendar, the skip count
  on Home's and Routines' sheets.

## Links in (`rwilco://new`, 0.225.0)

A reminder can be handed to the app as a link, `rwilco://new?r=<payload>`, from a page, a QR code
or another app; the protocol other apps build against is `docs/link-protocol.md`, and
`LinkProtocolDocTest` reads every example in it so the document cannot drift from the code.

- **The payload is the model's own JSON** (`LinkedReminder`, `ReminderLinks.kt`): text, tags,
  rules, match, actions, recurrence and deadline in the shapes and frozen discriminators
  `ReminderCodec` stores, base64url (or plain, percent-encoded). So every arrangement the editor
  can make is one a link can carry, and the model grows without the protocol having to. It carries
  `v` (`LINK_VERSION`); a later one is refused whole (`LinkReading.TooNew`), never guessed at.
- **A link never writes anything.** `Destinations` turns a `VIEW` of `rwilco://new` into a landing,
  `RwilcoApp` reads it off the main thread and opens the editor on it through the same door a
  dictation that needs looking at uses (`linkFormJson` → `Routes.Editor.spokenForm` →
  `SavedEditor`); Guardar is the person's. Any page or app can send one, and an alarm somebody
  never saw being set is the thing this app must not do.
- **Read whole or in pieces.** A strict decode first; failing that, field by field through the
  codec's tolerant reads, and the editor is opened on what survived with a snackbar saying part of
  the link was left out (`LinkReading.Read.partial`). Evidence is tolerant wherever it is read, so
  its losses are counted separately.
- **A place by label.** A `location` or `at_place` with no `lat` is the saved place of that label
  (case-insensitive), its circle and its key; no such place costs that rule, said the same way.
- A link describes a shape, not a past: a countdown is read and written without its start, and
  «Copiar como enlace» (`EditorUiState.toLink`) drops a routine's `startsAt` as a preset does.
  Contacts are not offered a link: their cadence and slots are this phone's list.

## Backup (the vault)

`vault/`, optional and off by default; with it off nothing here runs and nothing leaves the
phone. On, it is **one file, `rwilco.vault`, in a private GitHub repository of the person's**,
replaced whole through the Contents API — each replacement a commit, so the repository's
history is the backup's history for free — with a fine-grained token scoped to that repository.

- **What goes**: `VaultSnapshot` — the `reminder` rows as rows (their columns are already a
  frozen contract and their JSON columns are read by `ReminderCodec`, so a vault inherits every
  lenient read the database has) and the raw `settings_json` blob, whole. Nothing is stripped:
  the armed moments are what lets a restore ring, late, what fell due meanwhile. The place
  watch's two stores stay out (device state, a location trail), and so does the vault's own.
  So does the `firing_event` history — and with it every streak and number the statistics show:
  a restore starts them again. The achievements they earned travel, because they live in the
  settings blob (`AppSettings.achievements`, 0.150.0).
- **Sealed before it leaves** (`VaultCrypto`): a JSON envelope with a plaintext KDF header
  (PBKDF2-HMAC-SHA256, 600k, the vault's own salt) and two AES-256-GCM boxes under the derived
  key — a tiny `check` so a wrong passphrase fails cleanly, and the gzipped snapshot. The KDF is
  the app's own dozen lines over the platform HMAC, pinned to the RFC 7914 vectors on the JVM
  and on the device, over the NFC-normalised passphrase. The remote learns a size and a time.
- **The phone keeps the key, never the passphrase** (`VaultStore`, its own DataStore next to
  the token, the salt and the cursors — never inside the settings, which are part of what it
  backs up). A new phone has no store, so the only way in is the passphrase.
- **When** (`VaultWorker`, `BackupCadence`): **the way anacron counts** — not "every four hours
  on the hour" but *four hours after the last run that came to something*, which is a copy made
  or a look that found nothing to copy (`VaultState.lastRunAt`). A run that could not reach
  GitHub is retried with a growing wait until it goes through, and only then does the clock
  start again: three days failing, a copy on the fourth and a weekly cadence puts the next one
  on the eleventh day. So there is no periodic request — each run books the next — and the
  cadence is a setting (hourly to weekly, four hours by default), as is whether copies wait for
  wifi. A run whose fingerprint is the last uploaded makes no call. The blob sha (`git hash-object`, computed locally) is
  written down before the PUT and compared with GitHub's answer: a 409 whose remote sha is our
  own attempt is an upload that landed after its reply was lost; any other is **another
  writer**, and the run stops, records `CONFLICT` and says so — never a silent clobber. Auth
  and a missing repository stop the same way; network trouble retries with backoff.
- **Back** (`VaultRestore`, the Backup screen): open first — derive with the *file's* salt,
  show when, from which phone and how much — then apply in a fixed, idempotent order: rows in
  one transaction, settings, the vault's state (adopting the salt, key and sha), then the alarms.
  What the phone held first goes into `files/vault/before-restore.vault`, sealed under the
  incoming key, behind an "undo" row. Enabling against a repository that already holds a vault
  asks: restore it here, or replace it. The same envelope goes through the file picker as an
  export/import, for any other cloud or none. **And a copy anybody can read (0.52.0)**:
  `readableExport` writes everything as plain text in the app's own sentences
  (`reminderSummary`, the line the notification and the save button say), open ones first and
  done ones after, to a `.txt` or the share sheet. The vault is the copy that survives; this is
  the copy that can be looked at, pasted, and opened in ten years by whatever is around then —
  which a sealed envelope with a key derived on this phone is not. It says it is not sealed.
- **What is waiting** (`pendingChanges`, pure): the reminders written or edited since the last
  copy, plus one if the settings moved — and at least one whenever the fingerprint says a copy
  is owed, because a deletion leaves nothing to count. It is the red disc in the corner of Home
  (`BackupBadge`), which exists only while it has something to say: a tap makes the copy on the
  spot, turns into a ring while it goes up and a tick when it lands, and then goes away.
- **And how long it has been waiting** (0.122.0, `backupFreshness`/`backupNoticeDue`, pure and
  JVM-tested): a copy is behind when **changes are waiting**, not when it is old — an old copy of
  a phone nobody has written on is no fault at all, since the remote has everything, which is what
  `pendingChanges` already answers. Behind is past three cadences with something waiting, and
  never before `BACKUP_STALE_FLOOR` (48 h), so three hours of a poor connection is not worth a
  word. It matters because the outcome this happens under is `TRANSIENT` — the one every run is
  right to retry in silence: `needsAttention` never covered it, the Settings row went on reading
  "the last attempt failed; it will try again" for however long that lasted, and the disc on Home
  showed a number that had quietly stopped moving. Now the row asks for attention and says since
  when (`vault_card_stale`), the disc becomes a warning glyph rather than a count, and
  `VaultBackup.record` says it **once per staleness window** through `onStale` →
  `VaultNotifications.notifyStale`, on the vault's own notification id so it replaces rather than
  piles up and the next copy that lands takes it down with everything else.
  `VaultState.lastStaleNoticeAt` is only what keeps it to once — it records nothing about the
  copy, and its KDoc says so. The Settings row reads "something is waiting" off the last outcome
  instead of hashing every reminder again for one line in a list; Home's badge has the real count
  and asks the same question with it.
- **What it will not copy** (0.125.0, `wentEmpty`, pure and JVM-tested): a run decides what to send
  by comparing fingerprints, and a fingerprint cannot tell a reminder deleted on purpose from every
  reminder gone at once. Things empty this phone without anybody asking — a settings file
  `ReplaceFileCorruptionHandler` replaced with an empty one because it would not parse, app data
  cleared, and until 0.167.0 the database dropped by `fallbackToDestructiveMigrationOnDowngrade`
  when an older build was installed by hand over a newer one (gone: a downgrade now fails to open
  the database and leaves the rows on disk) — and the next run would have copied that faithfully
  over the one copy that still had everything. Settings that parse as a file but not as
  `AppSettings` are a different failure: since 0.167.0 the lists in them (presets, places,
  windows) drop a bad element instead of the blob (`TolerantList`), and a blob that lost anything
  on read — whole, or an element — is kept as `files/settings-unreadable-<millis>.json` on the
  write that would make the loss permanent (`SettingsStore.update`, off the main thread; once per
  distinct blob), with the sound sweep held for a month after (`sweepHeld`). So the run stops before it seals anything: `VaultOutcome.COLLAPSED`,
  `needsAttention`, a notice, and GitHub exactly as it was. What it compares against is
  `lastUploadedRows` / `lastUploadedSettingsLength`, written down by each upload; null — a vault
  that has not uploaded since these existed — says nothing, never "it was zero". **Only nothing,
  never "less"**: zero is not somewhere ordinary use gets to (a reminder dealt with stays as a row,
  the settings blob is rewritten on the first launch of every build), so there is no honest number
  between "fewer" and "gone", and a fraction would only buy false alarms. The two ways on are the
  conflict's: bring the copy here, or say it was a person who emptied it (`uploadAnyway`, which
  forgets the two sizes so the next run has nothing left to refuse).
  **Settings reset to the factory are a collapse too** (0.172.0, `settingsWentBare`). A settings
  file that will not read is replaced by the defaults, and the first write after it — the "what's
  new" sheet makes one at every launch — stores the whole factory blob: never empty, so the length
  guard let the next run (fifteen minutes after that write) copy it over every place, preset and
  sound the last copy had. Each copy now writes down whether its settings held anything only a
  person puts there (`lastUploadedSettingsOwn`, from `settingsHoldTheirOwn`: places, windows,
  presets, hidden words, tag prefs, own snoozes — read off the JSON as written, so a blob this
  build cannot decode still says what it carries), and a run whose settings hold none of it over a
  copy that did stops as COLLAPSED, with the same two ways on — **but only when the settings were
  lost since that copy** (`SettingsStore.lostAt`: a blob kept aside because it would not read, or
  the file replaced because it would not parse, which leaves `replaced_at` in the empty one).
  Nothing of the person's left is also what deleting the last saved place leaves, and without
  the evidence every backup after that deletion stopped as "this phone went empty". A remote
  restore writes the flag from the copy it brought; `uploadAnyway` forgets it with the sizes.
- **The passphrase, asked of yourself**: the phone keeps the key and never the phrase, so the day
  somebody found out whether they still knew it was the day it was the only way in. The Backup
  screen derives what is typed with the vault's own salt and compares it to the key
  (`checkPassphrase`, `MessageDigest.isEqual`): nothing is read, written or sent, and the token has
  had its own rehearsal (`testConnection`) since the beginning.
- **A new passphrase, the old one forgotten** (0.171.0): the key is all that seals, and this phone
  holds the data, so the old phrase is never asked for. `changePassphrase` derives a new key under
  a new salt; `VaultRestore.rekey`, under the backup's lock (a run sealing with the old key must
  not write its fingerprint over the forced upload), stores it with `rekeyed` — which drops
  `lastUploadedFingerprint` and keeps `remoteSha` — and reseals the undo copy when the old key
  opened it. The next run replaces the file. What the old phrase sealed elsewhere stays sealed
  with it: exported files, and the older versions the repository's history keeps.
- **Off, or lost**: the vault's store is replaced by an empty one when its file will not parse —
  the right trade, a screen that says the backup is off beats one that crashes — but an empty store
  reads exactly like a backup nobody ever set up, and the copies stop with nobody told. A zero-byte
  mark beside the undo copy (`files/vault/on`, written by `VaultStore.update`, deleted by `clear`)
  outlives it: off *with* the mark is a loss, and the screen says so and offers the form.
- **Versions**: `VAULT_SCHEMA` for the data, `VAULT_FORMAT` for the container; a newer either is
  refused. `VaultSchemaTest` freezes the row's column list and demands a fixture per data
  version, so a change that would make old vaults unreadable fails in CI (the rule is in
  `CLAUDE.md`). A vault written by a newer *build* under the same schema is warned about in the
  preview: the rows keep what this build cannot read, but the editor's next save would not.
  The **settings blob** is the one part with no element-by-element tolerance of its own — it is
  decoded whole — so anything inside it that an older build cannot name is a reset of every
  setting rather than a loss of one. From 0.49.0 the two places where that can happen are read
  leniently (`TolerantRules`, `TolerantRecurrence`: a preset drops the rule or the recurrence it
  cannot read and keeps the rest), which protects every build from here on; a vault carrying a
  0.49 preset restored on an *older* build than that still costs the settings, and the schema is
  deliberately not bumped for it — a bump would make those builds refuse a vault whose reminders
  they can read perfectly well, which is the worse trade for a phone that only moves forward.

## Self-update

`update/`: `UpdateWorker` (periodic + boot/focus; the launch check is `MainActivity`'s, not the
`Application`'s, because the place watch starts the process every few minutes and each start
was a trip to GitHub) runs `Updater`, which reads the manifest of the channel this phone follows
(`Distribution.manifestUrl`), decides with the pure `nextUpdateStep` table, downloads over OkHttp
(no plaintext redirects), validates the APK through the platform parser and commits a
`PackageInstaller` session; `InstallReceiver` turns "needs confirmation" into a notification and
keeps a declined APK for the one-tap retry in Settings (`AppUpdateCard`). `BootReceiver` re-arms
after boot and after the update itself.

**Updates go in without asking** (0.215.0, the owner: "como znhr"). The session always asked for
`USER_ACTION_NOT_REQUIRED`, but without `UPDATE_PACKAGES_WITHOUT_USER_ACTION` in the manifest the
platform ignores it, so every update prompted (`InstallMomentTest` holds the permission in place).
The first update installed *by* a build without it still asks; later ones do not, on Android 12+.
And since an install replaces the process with nobody asked, it never starts while Rwilco is on
screen (`ProcessLifecycleOwner` STARTED: Home, the editor, an alert ringing) or under a screen it
opened (a sound picker, Android's settings: another package on top of one of its `appTasks`),
unless it was asked for by hand (`installMayStartNow`). It waits as `UpdateUiState.Waiting` ("se
instalará cuando salgas de la app", the "Instalar ahora" button beside it), and leaving the app
installs it (`RwilcoApplication`, `UpdateWorker.installOnLeaving`); a process that died meanwhile
finds the staged APK at the next check, in the background.

**The download resumes, and that is what makes it arrive** (0.113.0). The APK is sixty megabytes
and a worker gets ten minutes, so a weak connection cannot finish one in a single attempt — and
every attempt used to start at byte zero, so the five retries WorkManager schedules spent three
hundred megabytes of somebody's data and installed nothing (`updatesWifiOnly` is false by
default). Each attempt now asks for the rest with a `Range` header and appends, so the retries add
up instead of repeating each other; the APK has its own OkHttp client because a manifest is a
hundred bytes and shares none of that problem. Three answers the server can give, all pure and
tested: 206 continues what is on disk (`continuesPart`), 200 means the range was ignored and the
part is written over, and 416 means there is nothing past what we hold — the part IS the file
(`partIsWhole`), which is the trap that would otherwise be permanent, since a part completed a
moment before the process died would be refused for ever. **The line in Settings says how far it
has got** (0.132.0, `downloadPercent`, `UpdateUiState.Downloading(target, percent)`): the copy is
a loop of its own rather than `copyTo`, reporting only when the whole number moves, and a resumed
download counts the part already on disk — a body with no length gets no number at all.

The bytes land in `update-<versionCode>.part` and are only given the staged name once the body
ended where it said it would. Keyed by the build, so a release that moves on mid-download starts a
clean file rather than splicing two builds together, and named apart from `update.apk`, so a
download cut short can never be mistaken for an update ready to install — which is also what stops
a failed attempt leaving sixty megabytes behind under a name nothing sweeps (`staleParts`).
Whatever the file turns out to be is settled where everything else is: by `apkIsInstallable`, on
the way to the installer.

**A staged APK is only installed while it is the latest** (0.172.0, `stagedIsCurrent`). Bytes on
disk outrank every network gate (`nextUpdateStep`), which is what makes a cancelled prompt a
one-tap retry — but not a newer release. Before, a build left waiting for a confirmation was
committed again on every check after the one that fixed it had shipped, and one the platform
answered with `STATUS_FAILURE_BLOCKED` (kept, see `keepsApkAfterFailure`) was offered for ever with
nothing newer ever downloaded. A staged build older than the manifest's is now deleted before the
step is decided, which also frees its space for the download that replaces it.

Choosing a channel asks straight away (`UpdateChannelCard.follow`). It used to write the setting
and nothing else, so the answer arrived with the next periodic check — up to twelve hours later,
from a control somebody had just touched and was looking at for evidence that it did anything.

### Two channels (0.88.0)

`UpdateChannel.BETA` is the tested stream and the default; `ALPHA` is builds as they are written.
The choice is `AppSettings.updateChannel`, made in Settings → Updates, and three files have to
agree about it: the **tag** (`v0.88.0-beta` / `-alpha`), the **manifest** CI commits
(`channels/beta.json`, `channels/alpha.json`, APK url pinned to that tag rather than to a `latest`
that can move mid-download), and the **version name inside the APK**.

That last one is the check that makes a channel a channel. `apkIsInstallable` refuses a
downloaded file whose version name does not end in the followed channel's suffix
(`belongsToChannel`), and it is asked of the *file* rather than of the manifest that named it: a
manifest is a document on the internet, and one edited wrongly — a copy-paste between the two
channels — would otherwise move a phone onto a lineage nobody chose, silently. A version name
from before the channels ends in neither suffix and is refused by both rather than accepted by
both.

The asymmetry is the design and the screen says it out loud (`UpdateChannelCard`,
`channelSwitch`): going to alpha lands at the next check, coming back cannot — Android will not
install an older version over a newer one — so beta is chosen without a dialog and rejoined when
beta passes the phone. `ChannelSwitch.AlreadyOnIt` is deliberately distinct from
`WaitsForNextRelease`, or every up-to-date phone on beta would be told it was stranded.

`version.json` at `releases/latest` is still published, for installs that predate all of this:
alpha releases are GitHub pre-releases, so `latest` is always a beta and those copies land on the
beta channel by themselves with nothing to do.

## The launch notice

`DisclaimerDialog`, over Home, once per launch: this is experimental software written for one
person and updated every few days, and somebody should be told that before they trust an alarm to
it. "OK" is the filled button and only closes it — `Disclaimer.readThisRun` is process-scoped, so
a rotation or a trip to Settings is the same launch and starting the app again is not. The quiet
text button is the one that sets `AppSettings.disclaimerRead` and stops it for good, which is why
the flag defaults to false: a phone that already has the app is shown the notice too. The
instrumented suite answers it once for the whole run in `RwilcoTestRunner`; `DisclaimerTest`
unanswers it for itself.

**And one screen that explains the app** (0.124.0, `ui/guide/GuideScreen.kt`). There is still no
onboarding and there is not going to be one — a wizard in front of somebody who wants to write a
reminder is a toll — but until now the *only* place a gesture was ever taught was the paragraph in
Home's empty state, which is gone the moment the first reminder exists, and nothing anywhere said
that routines, keep-in-touch, presets, places or the backup were things at all. So: a screen you
go to, prose in cards, seven pieces (the cards and their gestures, routines, keep in touch,
presets, places, the backup, the net), no pictures and no "next". Two doors, both quiet: a row in
Settings → Acerca de, and a text button under the invitation on the empty Home (`EmptyState`'s
`secondaryLabel`, which every other caller leaves null). It matters most for the people the owner
hands the app to, who are on the beta channel and did not write any of it.

## Performance

Home is a list of rich cards and it is scrolled fast, so the only thing that has ever cost a
frame here is **composing a card**. Measured with `scripts/scroll-bench.sh`, which reads the
phase timestamps out of `gfxinfo framestats` rather than the frame times (the frame time is the
GPU too, and on the emulator that half swamps everything): against ~90 cards, measure and layout
came to 0.2 ms and recording the display list to 3.2 ms, while the composition phase took 10-16
ms at the median and 53-95 ms at the 90th. At a fast fling the list's prefetch cannot stay ahead
and that composition lands on the critical path, which is the stutter people notice.

Three things follow, and the third is the one that was missing.

**Recomposition is not the problem and has not been for a while.** Every composable under
`ui.home` compiles `restartable skippable` — which is what `app/compose_stability.conf` buys, by
telling the compiler that `java.time` and `dev.rwilco.model` are immutable — the state is built
on `Dispatchers.Default`, `HomeUiState` is a data class so the minute pulse conflates in the
`StateFlow` instead of rebuilding every card, `today` sits behind a `derivedStateOf`, and the
header's offset is read inside a `graphicsLayer {}` block rather than in composition. Nothing on
this screen recomposes per scroll frame.

**A row is only reusable as the same kind of row** (`CONTENT_CARD` and friends, `HomeScreen.kt`).
A `LazyColumn` hands a scrolling row the nodes of a row that has just left, so that composing it
can skip what the two have in common — and the pool is keyed by content type. Left at the
default every row is the same type, `null`, so a card could be given the slot a section heading
had just vacated and the tree would be thrown away and built from nothing. The two card heights
are two types for the same reason: they are different trees.

**And the app's own code is compiled ahead of time** (`app/src/main/baseline-prof.txt`). Without
it the release APK carried a 12 KB profile that was only the merge of what the libraries ship;
everything in `dev.rwilco` started interpreted and was JIT-compiled while somebody scrolled. It
matters more here than in most apps because this one updates itself every few days, and every
install throws away the profile ART had been collecting on its own — so it never stayed warm. The
file is a wildcard over the app's package rather than a generated profile: coarser and bigger,
but it cannot go stale, which for a repo that ships a release per feature is the trade worth
making. It expands to about 18,600 methods and costs 1.4 KB of APK. **A rule that matches nothing
fails silently**, so the file's own header carries the `profgen dumpProfile` incantation that
says what actually went in; the profile's *size* answers nothing, being a compressed bitmap.

What has not been done, and is the next lever if this is still not enough: every card carries a
whole `SwipeToDismissBox` at rest — the "glass" background composed under it whether or not
anything is being swiped, an `Animatable`, an `animateFloatAsState`, two `LaunchedEffect`s, a
lifecycle observer and a `pointerInput` loop. That is roughly ten nodes and four coroutines per
card for a gesture that is almost never in progress.

## Distribution

GitHub Actions: `ci.yml` (tests, coverage badge, debug APK, compiles instrumented tests) and
`release.yml` (tag `v*-beta` or `v*-alpha` → `rwilco.apk` + `version.json` on a GitHub Release,
plus the channel manifest committed to `main`; a tag naming neither channel fails the workflow,
and so does a `versionName` that disagrees with it). Signed with the committed
`rwilco-release.jks`. Self-update — milestone 7.

**The release is shrunk by R8** (0.158.0): 61 MB of APK, 18 MB to download, was 92% dex nobody
had shrunk — most of it `material-icons-extended`, of which the app draws about a hundred. Now
about 8 MB. `isMinifyEnabled` + `isShrinkResources` with the default optimize rules, and
**`-dontobfuscate`** (`app/proguard-rules.pro`): about a megabyte more, for class names the
diagnostics print (`::class.simpleName` in `Diag.note`, `DiagReport`, `Updater`) and stack
traces that read as they are, with no mapping file to keep per release. `localeFilters` keeps
English and Spanish (a megabyte of the libraries' other languages, stored uncompressed in
`resources.arsc`), and `packaging` drops what only kotlin-reflect and the coroutines debug agent
read. Dex and `resources.arsc` stay stored uncompressed on purpose: Android maps them in place,
and compressed they would only be unpacked into a second copy on the phone. The debug build is
not minified, so **the instrumented suite never sees R8**. Before 0.158.0 went out it was run
against the release build with the shared libraries and our own code kept (the in-process tests
reach into both, and R8 strips what only a test uses), which exercised the third-party code
shrunk — osmdroid, which ships no rules, among it — and the real APK was installed over seeded
data and walked screen by screen. Anything added that reaches for a class by name needs a keep
rule here.

