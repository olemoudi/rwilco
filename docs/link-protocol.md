# Rwilco links: `rwilco://new`

A `rwilco://new` link hands a reminder to [Rwilco](https://github.com/olemoudi/rwilco), an
offline reminders app for Android. When somebody opens the link (a tap on a web page, a QR code,
another app firing an intent), Rwilco opens its editor with the reminder already filled in.
The reminder can carry everything the editor can: dates, places, repeats, routines, alarms.

This document is for anybody writing an app, a page or a script that wants to offer reminders to
Rwilco. Available from Rwilco 0.225.0.

## In one minute

```
rwilco://new?r=<payload>
```

- `<payload>` is a JSON object describing the reminder (see [The payload](#the-payload)),
  **UTF-8 encoded and then base64url encoded** (RFC 4648 §5, `-` and `_`, padding optional).
- **Nothing is saved until the person taps Save.** A link fills in the form; it never creates a
  reminder by itself. Anything a link says can be changed before saving, and the editor shows the
  same warnings it shows when somebody writes the reminder by hand ("will never ring", "already
  past"…).
- `rwilco://new` with no `r` opens a blank new reminder.

The smallest useful payload, `{"v":1,"text":"Buy bread"}`, gives this link:

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiQnV5IGJyZWFkIn0
```

## The link

| Part | Value |
| --- | --- |
| Scheme | `rwilco` |
| Host | `new` |
| Query | `r=<payload>`. Other parameters are ignored. |

The payload may be given in either of two forms. Rwilco tells them apart by the first character:

1. **base64url of the JSON** (recommended). It is shorter, it survives chat apps and QR readers
   that mangle `{` and `"` in links, and it is what Rwilco's own "Copy as a link" writes.
2. **The JSON itself, percent-encoded** (handy while debugging): the parameter starts with `{`
   once decoded. Encode it as a URL query value, with `encodeURIComponent` in JavaScript or
   `URLEncoder.encode(json, "UTF-8")` in Java/Kotlin. As in an HTML form, `+` decodes to a space,
   so a literal `+` must be sent as `%2B`. Both of those encoders already do that.

The whole link may be up to 32 000 characters long. A QR code holds roughly 2 900 bytes, so keep
QR links to a reminder of ordinary size.

### What the person sees

| Situation | What happens |
| --- | --- |
| The payload reads in full | The editor opens with the reminder filled in. |
| Part of it is not understood by this version of the app (an unknown trigger type, an unknown action, a place label with no saved place behind it…) | The editor opens with everything it could read, and a message says that part of the link could not be read. Unknown parts are **left out**, never guessed at. |
| `v` is higher than the app supports | Nothing opens; a message asks the person to update Rwilco. |
| The payload is not JSON, or not an object | Nothing opens; a message says the link does not carry a reminder. |
| Rwilco is not installed | Nothing handles the link. Your app should catch that case (see [Producing links](#producing-links)). |

## The payload

A JSON object. **Every field is optional.** Unknown fields are ignored.

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `v` | integer | `1` | Version of this format. Send `1`. |
| `text` | string | `""` | The reminder's words, up to 500 characters. Empty leaves the editor asking for them. |
| `tags` | array of strings | `[]` | Tags, up to 24 characters each. |
| `rules` | array of [rules](#rules) | `[]` | When it rings the first time. |
| `match` | `"ANY"`, `"ALL"` or `"TOGETHER"` | `"ANY"` | How the rules combine (see [Combining rules](#combining-rules)). |
| `actions` | array of [actions](#actions) | the phone's own defaults | What happens when it rings. Leave it out to respect the person's settings. |
| `recurrence` | a [recurrence](#recurrence-vuelve) | `{"type":"none"}` | Whether it comes back after being dealt with, and when. A `since` recurrence makes the reminder a **routine**. |
| `deadline` | a [deadline](#deadline) | none | How long a set of rules under `ALL` or `TOGETHER` has to complete. |

### Value formats

| Kind | Format | Example |
| --- | --- | --- |
| Date | ISO-8601 local date | `"2026-12-24"` |
| Time of day | ISO-8601 local time, `HH:mm` | `"09:30"` |
| Date and time | ISO-8601 local date-time, **no zone**: it is read on the phone's own clock | `"2026-12-24T09:30"` |
| Instant | ISO-8601 instant in UTC | `"2026-12-09T18:00:00Z"` |
| Day of the week | English name in capitals | `"MONDAY"` … `"SUNDAY"` |
| A set of days | array of days; **empty means every day** unless said otherwise | `["SATURDAY","SUNDAY"]` |

Objects that can be of several kinds (a trigger, a condition, a recurrence, a deadline, a piece of
evidence…) say which kind they are in a `"type"` field.

## Rules

A rule is an event (the **trigger**) plus the conditions that have to hold when it happens:

```
{"trigger": {...}, "conditions": [ {...}, ... ]}
```

`conditions` is optional and all of them have to hold together (AND). Two more fields only matter
inside a [routine](#routines): `resets` and `confirm`.

### Triggers

| `type` | Fields | Rings |
| --- | --- | --- |
| `at_date_time` | `at` (date and time) | Once, at that moment. |
| `day_random` | `date`, optional `window` `{"from","to"}` | Once on that day, at no particular hour: when `window` opens, or when the person's day starts if there is no window. |
| `relative_date` | `day`, optional `time`, optional `window` | A day counted from the moment the reminder is **saved**: `day` is `{"type":"in","amount":1,"unit":"DAYS"}` (`DAYS`, `WEEKS`, `MONTHS`; amount 1–99) or `{"type":"weekday","day":"MONDAY"}` (the next Monday, never today). With `time` it rings at that hour; otherwise it behaves like `day_random`. **The best way to say "tomorrow at 9" in a link that is opened later.** |
| `countdown` | `minutes` (1–10080) | That many minutes after the reminder is saved. |
| `time_of_day` | `time`, optional `days` | The next such time on an allowed day; again the next allowed day while nobody deals with it. Finished by the first "done". For *every* day, use a [calendar](#recurrence-vuelve). |
| `weekday` | `days` (must not be empty) | On those days, at the person's default hour. Combine it with `time_of_day` under `TOGETHER` to give it an hour. |
| `interval` | `from`, `to` (times), optional `days` | A stretch of the day. It rings at `from`, and it is a *state* (true from `from` to `to`) when combined under `TOGETHER`. A `to` earlier than `from` crosses midnight. |
| `date_range` | `from`, `to` (dates, both included) | At the person's default hour on `from`, and on each later day of the range until dealt with; a state for `TOGETHER`. |
| `location` | see [Places](#places) | Being inside or outside a circle, or crossing into or out of it. |
| `random` | `timesPer` (1–5), `period` (`"DAY"` or `"WEEK"`), `from`, `to` (times), optional `days` | That many times per day or week at random moments inside the window. Pair it with `"recurrence":{"type":"by_trigger"}` to keep drawing after each "done". |

### Conditions

Conditions narrow a rule ("…and only if"). They are states, asked about at the moment the
trigger happens.

| `type` | Fields | Holds when |
| --- | --- | --- |
| `time_window` | `from`, `to` (times), optional `days` | The time is in the window (crossing midnight if `to` < `from`), on those days. |
| `date_range` | `from`, `to` (dates, both included) | The date is in the range. |
| `on_days` | `days` | It is one of those days of the week. |
| `on_month_days` | `days` (integers 1–31) | It is one of those days of the month. A day past the end of a short month means that month's last day. |
| `moving` | `minMps`, optional `maxMps` (metres per second) | The phone is moving at that speed. Rwilco's three choices are: on foot `{"minMps":0.7,"maxMps":5.0}`, in a vehicle `{"minMps":5.0}`, either `{"minMps":0.7}`. |
| `at_place` | `lat`, `lng`, `radiusM`, `label`, `inside` (default `true`) | The phone is inside the circle (or outside it, with `"inside":false`). See [Places](#places). |

### Places

A `location` trigger:

| Field | Type | Meaning |
| --- | --- | --- |
| `lat`, `lng` | numbers | Centre of the circle (WGS-84 degrees). |
| `radiusM` | integer, 50–1000 | Radius in metres. |
| `label` | string, up to 40 characters | The place's name, as shown on the reminder. Required. |
| `transition` | `"ENTER"` or `"EXIT"` | **`"ENTER"` = inside, `"EXIT"` = outside.** The names are historical: without `onCrossing` they are states ("while I am at home" rings straight away if the phone is already there). |
| `onCrossing` | boolean, default `false` | `true` makes it a doorway: it rings on *arriving* (`ENTER`) or *leaving* (`EXIT`), and a phone already on that side does not count until it has been seen on the other side first. |
| `dwellMinutes` | integer, 5–90 | With `onCrossing`: the side has to hold that long before it counts ("after ten minutes at home"). |

**A place by name.** Your app does not know where the person's "Home" is, but Rwilco might. Leave
out `lat` and `lng` and give only the `label`: Rwilco uses the person's **saved place** with that
name (matched without regard to case), with its circle and radius (a `radiusM` in the link
overrides the radius). The same works for `at_place`. If there is no saved place by that name,
that rule is left out and the person is told part of the link could not be read.

Watching a place needs the person's location permission, which Rwilco asks for when needed.

### Combining rules

| `match` | Meaning |
| --- | --- |
| `ANY` | Any one rule rings it (the default). |
| `ALL` | Every rule has to have happened, in any order; the last one to happen rings it. |
| `TOGETHER` | Every rule has to be true **at the same moment**. Places, `interval`, `weekday`, `date_range` and `day_random` are states; dates and times are moments. Typically one moment plus states ("at 18:00, while at home"), or states only ("at the supermarket, between 17:00 and 21:00"). Two moments never coincide, and the editor will say so. |

## Actions

What happens when it rings: an array of any of

| Action | Meaning |
| --- | --- |
| `NOTIFICATION` | A notification. |
| `FULL_SCREEN` | The full-screen alert, also over the lock screen. |
| `SOUND` | The alert sound, once. |
| `SOUND_UNTIL_ANSWERED` | The alert sound again every few minutes until answered. Do not combine with `SOUND`. |
| `VIBRATE` | Vibration. |

Leave `actions` out unless the reminder really needs a particular kind of alert: the person has
chosen their own defaults, one for reminders and one for routines.

## Recurrence ("Vuelve")

`rules` say when a reminder rings the first time; `recurrence` says whether it comes back after
it has been dealt with. Without one, "done" means finished.

| `type` | Fields | Comes back |
| --- | --- | --- |
| `none` | | Never (the default). |
| `calendar` | `repeat` (below), optional `conditions` | On the dates of a series. With no rules, the series is also when it first rings. |
| `after` | `amount` (1–99), `unit` (`HOURS`, `DAYS`, `WEEKS`, `MONTHS`, `YEARS`), optional `from`, `hour`, `landing` | That long after the last one. `from`: `"DEALT"` (from the "done", the default) or `"RANG"` (from the ring, so the rhythm does not drift). `hour` and `landing`: see below. With no rules, the first ring is that long after saving. |
| `since` | see [Routines](#routines) | Makes the reminder a routine. |
| `by_trigger` | | The rules decide again. Use it with a `random` trigger. |

The `repeat` of a `calendar`:

| Field | Type | Meaning |
| --- | --- | --- |
| `startsOn` | date, **required** | First possible day, and the anchor every block counts from. |
| `every` | integer 1–99, default 1 | How many units apart. |
| `unit` | `DAY`, `WEEK` (default), `MONTH`, `YEAR` | |
| `time` | time | The hour. Without one it rings when `window` opens, or when the person's day starts. |
| `window` | `{"from","to"}` | Only read without `time`. |
| `days` | set of days | For `WEEK` only. Empty means the weekday `startsOn` falls on. |
| `monthly` | `{"type":"day_of_month","day":26}` or `{"type":"nth_weekday","ordinal":4,"day":"WEDNESDAY"}` | For `MONTH` only. `ordinal` 1–4, or -1 for the last. Without it, the day of the month `startsOn` falls on. |
| `ends` | `{"type":"never"}` (default), `{"type":"on","date":"2027-06-30"}` or `{"type":"after","times":10}` | When the series stops. |

`hour` (for `after` and `since` in days or more): `{"type":"day_start"}` (the hour the person's
day starts, the default), `{"type":"same"}` (the hour of the moment it counts from) or
`{"type":"at","time":"21:00"}`.

`landing` (for `after`, when the rules allow only some days of the week): `"NEXT"` (the first
allowed day on or after the span, the default), `"NEAREST"` (the allowed day closest to it) or
`"EXACT"` (the span itself rings, and the rules' days stop deciding).

## Routines

A reminder with a `since` recurrence is a **routine**: something done every so often ("move the
car every three weeks"), where the only thing that resets the count is doing it. When the span
runs out it rings once. Before that, its rules do not ring: they **ask** "have you done it?" in the
last quarter of the span (or once `idealAmount` has passed).

`since` fields:

| Field | Type | Meaning |
| --- | --- | --- |
| `amount`, `unit` | as in `after` | The span, counted from the last "done". |
| `hour` | as in `after` | When in the day the span ends. |
| `idealAmount` | integer, less than `amount` | "Every 2–3 weeks": questions start after the ideal, and the deadline still rings at `amount`. |
| `startsAt` | instant | When the count starts, if not on the day it is saved. |
| `allPlacesWithinMinutes` | integer | Everything that counts as done (places with `resets` and `evidence`) only counts **together**: all of it within this many minutes. |
| `evidence` | array (below) | What else can mark it done by itself. |

The rules a routine offers are `location`, `time_of_day` and `weekday`. A `location` rule may
also carry:

- `"resets": true`: being there **counts as having done it** (leaving the garage is moving the
  car), rather than asking.
- `"confirm": true` (with `resets`): ask "shall I count it?" first.

**Evidence** that marks a routine done. Every piece needs an `id`: any short string of letters
and digits, unique within the routine (no `:`). Each can carry `"confirm": true` to ask first.

| `type` | Fields | Counts when |
| --- | --- | --- |
| `bluetooth` | `address` (MAC), `name`, `minMinutes` (default 0) | That paired device connects (and stays connected that long). |
| `app` | `packageName`, `appName`, `minMinutes` (default 0) | That app has been used that long since the last "done" (0 = opened at all). Needs usage access. |
| `call` | `numbers` (array of strings), `name`, `minSeconds` (default 60) | A call with one of those numbers lasting that long. Needs call-log access. |
| `activity` | `movement` (`WALKING`, `RUNNING`, `CYCLING`), `minMinutes` (default 20) | The phone recognises that much of that activity. |
| `routine` | `routineId`, `text` | Another routine on the same phone is done. `routineId` is that phone's own id, so this only makes sense in a link made on the same phone. |

## Deadline

Only under `ALL` or `TOGETHER`, with more than one rule. If the set has not completed in time, the
round is let go quietly.

| `type` | Fields | Meaning |
| --- | --- | --- |
| `window` | `from`, `to` (times) | Only what happens within those hours on the round's day counts. |
| `timer` | `minutes` | So long from the first moment of the round. `ALL` only. |

## Not carried by a link

- **Contacts** ("keep in touch"): their cadence and slots belong to the person's own list.
- Anything that happened to a reminder: history, snoozes, pauses, the last "done".
- Settings, presets, saved places. A link can *name* a saved place, but cannot create one.

## Examples

Each example is a complete payload, followed by its link.

**Buy bread, on 24 December at 10:00.**

```json
{"v":1,"text":"Buy bread","rules":[{"trigger":{"type":"at_date_time","at":"2026-12-24T10:00"}}]}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiQnV5IGJyZWFkIiwicnVsZXMiOlt7InRyaWdnZXIiOnsidHlwZSI6ImF0X2RhdGVfdGltZSIsImF0IjoiMjAyNi0xMi0yNFQxMDowMCJ9fV19
```

**Take the pizza out in 12 minutes**, with a loud alarm.

```json
{"v":1,"text":"Take the pizza out","rules":[{"trigger":{"type":"countdown","minutes":12}}],"actions":["FULL_SCREEN","SOUND_UNTIL_ANSWERED","VIBRATE"]}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiVGFrZSB0aGUgcGl6emEgb3V0IiwicnVsZXMiOlt7InRyaWdnZXIiOnsidHlwZSI6ImNvdW50ZG93biIsIm1pbnV0ZXMiOjEyfX1dLCJhY3Rpb25zIjpbIkZVTExfU0NSRUVOIiwiU09VTkRfVU5USUxfQU5TV0VSRUQiLCJWSUJSQVRFIl19
```

**Tomorrow at 09:00**, counted from when it is saved.

```json
{"v":1,"text":"Call the garage","rules":[{"trigger":{"type":"relative_date","day":{"type":"in","amount":1,"unit":"DAYS"},"time":"09:00"}}]}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiQ2FsbCB0aGUgZ2FyYWdlIiwicnVsZXMiOlt7InRyaWdnZXIiOnsidHlwZSI6InJlbGF0aXZlX2RhdGUiLCJkYXkiOnsidHlwZSI6ImluIiwiYW1vdW50IjoxLCJ1bml0IjoiREFZUyJ9LCJ0aW1lIjoiMDk6MDAifX1dfQ
```

**Some time next Saturday morning.**

```json
{"v":1,"text":"Clean the bikes","tags":["home"],"rules":[{"trigger":{"type":"relative_date","day":{"type":"weekday","day":"SATURDAY"},"window":{"from":"10:00","to":"13:00"}}}]}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiQ2xlYW4gdGhlIGJpa2VzIiwidGFncyI6WyJob21lIl0sInJ1bGVzIjpbeyJ0cmlnZ2VyIjp7InR5cGUiOiJyZWxhdGl2ZV9kYXRlIiwiZGF5Ijp7InR5cGUiOiJ3ZWVrZGF5IiwiZGF5IjoiU0FUVVJEQVkifSwid2luZG93Ijp7ImZyb20iOiIxMDowMCIsInRvIjoiMTM6MDAifX19XX0
```

**On arriving home, evenings only**, using the person's saved place called "Home".

```json
{"v":1,"text":"Water the plants","rules":[{"trigger":{"type":"location","label":"Home","transition":"ENTER","onCrossing":true},"conditions":[{"type":"time_window","from":"18:00","to":"23:00"}]}]}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiV2F0ZXIgdGhlIHBsYW50cyIsInJ1bGVzIjpbeyJ0cmlnZ2VyIjp7InR5cGUiOiJsb2NhdGlvbiIsImxhYmVsIjoiSG9tZSIsInRyYW5zaXRpb24iOiJFTlRFUiIsIm9uQ3Jvc3NpbmciOnRydWV9LCJjb25kaXRpb25zIjpbeyJ0eXBlIjoidGltZV93aW5kb3ciLCJmcm9tIjoiMTg6MDAiLCJ0byI6IjIzOjAwIn1dfV19
```

**On leaving a given place by car**, after being away from it ten minutes, on weekdays.

```json
{"v":1,"text":"Fill up the tank","rules":[{"trigger":{"type":"location","lat":40.4168,"lng":-3.7038,"radiusM":150,"label":"Office","transition":"EXIT","onCrossing":true,"dwellMinutes":10},"conditions":[{"type":"moving","minMps":5.0},{"type":"on_days","days":["MONDAY","TUESDAY","WEDNESDAY","THURSDAY","FRIDAY"]}]}]}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiRmlsbCB1cCB0aGUgdGFuayIsInJ1bGVzIjpbeyJ0cmlnZ2VyIjp7InR5cGUiOiJsb2NhdGlvbiIsImxhdCI6NDAuNDE2OCwibG5nIjotMy43MDM4LCJyYWRpdXNNIjoxNTAsImxhYmVsIjoiT2ZmaWNlIiwidHJhbnNpdGlvbiI6IkVYSVQiLCJvbkNyb3NzaW5nIjp0cnVlLCJkd2VsbE1pbnV0ZXMiOjEwfSwiY29uZGl0aW9ucyI6W3sidHlwZSI6Im1vdmluZyIsIm1pbk1wcyI6NS4wfSx7InR5cGUiOiJvbl9kYXlzIiwiZGF5cyI6WyJNT05EQVkiLCJUVUVTREFZIiwiV0VETkVTREFZIiwiVEhVUlNEQVkiLCJGUklEQVkiXX1dfV19
```

**At the supermarket, between 17:00 and 21:00** (both true at once).

```json
{"v":1,"text":"Buy batteries","match":"TOGETHER","rules":[{"trigger":{"type":"location","lat":40.43,"lng":-3.67,"radiusM":80,"label":"Supermarket","transition":"ENTER"}},{"trigger":{"type":"interval","from":"17:00","to":"21:00"}}]}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiQnV5IGJhdHRlcmllcyIsIm1hdGNoIjoiVE9HRVRIRVIiLCJydWxlcyI6W3sidHJpZ2dlciI6eyJ0eXBlIjoibG9jYXRpb24iLCJsYXQiOjQwLjQzLCJsbmciOi0zLjY3LCJyYWRpdXNNIjo4MCwibGFiZWwiOiJTdXBlcm1hcmtldCIsInRyYW5zaXRpb24iOiJFTlRFUiJ9fSx7InRyaWdnZXIiOnsidHlwZSI6ImludGVydmFsIiwiZnJvbSI6IjE3OjAwIiwidG8iOiIyMTowMCJ9fV19
```

**Fridays at 14:00**, every week from 4 December 2026.

```json
{"v":1,"text":"Submit the timesheet","recurrence":{"type":"calendar","repeat":{"startsOn":"2026-12-04","unit":"WEEK","time":"14:00","days":["FRIDAY"]}}}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiU3VibWl0IHRoZSB0aW1lc2hlZXQiLCJyZWN1cnJlbmNlIjp7InR5cGUiOiJjYWxlbmRhciIsInJlcGVhdCI6eyJzdGFydHNPbiI6IjIwMjYtMTItMDQiLCJ1bml0IjoiV0VFSyIsInRpbWUiOiIxNDowMCIsImRheXMiOlsiRlJJREFZIl19fX0
```

**The last Friday of every month at 19:00, for a year.**

```json
{"v":1,"text":"Pay the rent","recurrence":{"type":"calendar","repeat":{"startsOn":"2026-12-01","unit":"MONTH","time":"19:00","monthly":{"type":"nth_weekday","ordinal":-1,"day":"FRIDAY"},"ends":{"type":"after","times":12}}}}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiUGF5IHRoZSByZW50IiwicmVjdXJyZW5jZSI6eyJ0eXBlIjoiY2FsZW5kYXIiLCJyZXBlYXQiOnsic3RhcnRzT24iOiIyMDI2LTEyLTAxIiwidW5pdCI6Ik1PTlRIIiwidGltZSI6IjE5OjAwIiwibW9udGhseSI6eyJ0eXBlIjoibnRoX3dlZWtkYXkiLCJvcmRpbmFsIjotMSwiZGF5IjoiRlJJREFZIn0sImVuZHMiOnsidHlwZSI6ImFmdGVyIiwidGltZXMiOjEyfX19fQ
```

**On the 1st of each month, only if at home**, at 20:00.

```json
{"v":1,"text":"Read the meters","recurrence":{"type":"calendar","repeat":{"startsOn":"2027-01-01","unit":"MONTH","time":"20:00","monthly":{"type":"day_of_month","day":1}},"conditions":[{"type":"at_place","label":"Home"}]}}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiUmVhZCB0aGUgbWV0ZXJzIiwicmVjdXJyZW5jZSI6eyJ0eXBlIjoiY2FsZW5kYXIiLCJyZXBlYXQiOnsic3RhcnRzT24iOiIyMDI3LTAxLTAxIiwidW5pdCI6Ik1PTlRIIiwidGltZSI6IjIwOjAwIiwibW9udGhseSI6eyJ0eXBlIjoiZGF5X29mX21vbnRoIiwiZGF5IjoxfX0sImNvbmRpdGlvbnMiOlt7InR5cGUiOiJhdF9wbGFjZSIsImxhYmVsIjoiSG9tZSJ9XX19
```

**Every 8 hours, on the rhythm of the ring** (first one 8 hours after saving).

```json
{"v":1,"text":"Take the antibiotic","recurrence":{"type":"after","amount":8,"unit":"HOURS","from":"RANG"},"actions":["FULL_SCREEN","SOUND","VIBRATE"]}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiVGFrZSB0aGUgYW50aWJpb3RpYyIsInJlY3VycmVuY2UiOnsidHlwZSI6ImFmdGVyIiwiYW1vdW50Ijo4LCJ1bml0IjoiSE9VUlMiLCJmcm9tIjoiUkFORyJ9LCJhY3Rpb25zIjpbIkZVTExfU0NSRUVOIiwiU09VTkQiLCJWSUJSQVRFIl19
```

**Three times a day at random, 10:00–20:00, on weekdays, for good.**

```json
{"v":1,"text":"Straighten your back","rules":[{"trigger":{"type":"random","timesPer":3,"period":"DAY","from":"10:00","to":"20:00","days":["MONDAY","TUESDAY","WEDNESDAY","THURSDAY","FRIDAY"]}}],"recurrence":{"type":"by_trigger"}}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiU3RyYWlnaHRlbiB5b3VyIGJhY2siLCJydWxlcyI6W3sidHJpZ2dlciI6eyJ0eXBlIjoicmFuZG9tIiwidGltZXNQZXIiOjMsInBlcmlvZCI6IkRBWSIsImZyb20iOiIxMDowMCIsInRvIjoiMjA6MDAiLCJkYXlzIjpbIk1PTkRBWSIsIlRVRVNEQVkiLCJXRURORVNEQVkiLCJUSFVSU0RBWSIsIkZSSURBWSJdfX1dLCJyZWN1cnJlbmNlIjp7InR5cGUiOiJieV90cmlnZ2VyIn19
```

**Both done within the hour**: pick up the parcel and then the dry cleaning, any order, from 17:00 to 20:00.

```json
{"v":1,"text":"Errands","match":"ALL","rules":[{"trigger":{"type":"location","lat":40.42,"lng":-3.7,"radiusM":60,"label":"Parcel shop","transition":"ENTER","onCrossing":true}},{"trigger":{"type":"location","lat":40.421,"lng":-3.701,"radiusM":60,"label":"Dry cleaner","transition":"ENTER","onCrossing":true}}],"deadline":{"type":"window","from":"17:00","to":"20:00"}}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiRXJyYW5kcyIsIm1hdGNoIjoiQUxMIiwicnVsZXMiOlt7InRyaWdnZXIiOnsidHlwZSI6ImxvY2F0aW9uIiwibGF0Ijo0MC40MiwibG5nIjotMy43LCJyYWRpdXNNIjo2MCwibGFiZWwiOiJQYXJjZWwgc2hvcCIsInRyYW5zaXRpb24iOiJFTlRFUiIsIm9uQ3Jvc3NpbmciOnRydWV9fSx7InRyaWdnZXIiOnsidHlwZSI6ImxvY2F0aW9uIiwibGF0Ijo0MC40MjEsImxuZyI6LTMuNzAxLCJyYWRpdXNNIjo2MCwibGFiZWwiOiJEcnkgY2xlYW5lciIsInRyYW5zaXRpb24iOiJFTlRFUiIsIm9uQ3Jvc3NpbmciOnRydWV9fV0sImRlYWRsaW5lIjp7InR5cGUiOiJ3aW5kb3ciLCJmcm9tIjoiMTc6MDAiLCJ0byI6IjIwOjAwIn19
```

**A routine: water the plants every 4 days**, asking at 21:00, marked done after five minutes in
the plant app.

```json
{"v":1,"text":"Water the plants","recurrence":{"type":"since","amount":4,"unit":"DAYS","hour":{"type":"at","time":"21:00"},"evidence":[{"type":"app","id":"plantapp","packageName":"com.example.plants","appName":"Plants","minMinutes":5}]},"rules":[{"trigger":{"type":"time_of_day","time":"21:00"}}]}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiV2F0ZXIgdGhlIHBsYW50cyIsInJlY3VycmVuY2UiOnsidHlwZSI6InNpbmNlIiwiYW1vdW50Ijo0LCJ1bml0IjoiREFZUyIsImhvdXIiOnsidHlwZSI6ImF0IiwidGltZSI6IjIxOjAwIn0sImV2aWRlbmNlIjpbeyJ0eXBlIjoiYXBwIiwiaWQiOiJwbGFudGFwcCIsInBhY2thZ2VOYW1lIjoiY29tLmV4YW1wbGUucGxhbnRzIiwiYXBwTmFtZSI6IlBsYW50cyIsIm1pbk1pbnV0ZXMiOjV9XX0sInJ1bGVzIjpbeyJ0cmlnZ2VyIjp7InR5cGUiOiJ0aW1lX29mX2RheSIsInRpbWUiOiIyMTowMCJ9fV19
```

**A routine: move the car every 2–3 weeks.** Leaving the street by car counts as done, and so
does ten minutes connected to the car's Bluetooth (which asks first).

```json
{"v":1,"text":"Move the car","tags":["car"],"recurrence":{"type":"since","amount":3,"unit":"WEEKS","idealAmount":2,"evidence":[{"type":"bluetooth","id":"carbt","address":"00:11:22:33:44:55","name":"My car","minMinutes":10,"confirm":true}]},"rules":[{"trigger":{"type":"location","lat":40.5,"lng":-3.66,"radiusM":150,"label":"Street","transition":"EXIT","onCrossing":true},"conditions":[{"type":"moving","minMps":5.0}],"resets":true}]}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiTW92ZSB0aGUgY2FyIiwidGFncyI6WyJjYXIiXSwicmVjdXJyZW5jZSI6eyJ0eXBlIjoic2luY2UiLCJhbW91bnQiOjMsInVuaXQiOiJXRUVLUyIsImlkZWFsQW1vdW50IjoyLCJldmlkZW5jZSI6W3sidHlwZSI6ImJsdWV0b290aCIsImlkIjoiY2FyYnQiLCJhZGRyZXNzIjoiMDA6MTE6MjI6MzM6NDQ6NTUiLCJuYW1lIjoiTXkgY2FyIiwibWluTWludXRlcyI6MTAsImNvbmZpcm0iOnRydWV9XX0sInJ1bGVzIjpbeyJ0cmlnZ2VyIjp7InR5cGUiOiJsb2NhdGlvbiIsImxhdCI6NDAuNSwibG5nIjotMy42NiwicmFkaXVzTSI6MTUwLCJsYWJlbCI6IlN0cmVldCIsInRyYW5zaXRpb24iOiJFWElUIiwib25Dcm9zc2luZyI6dHJ1ZX0sImNvbmRpdGlvbnMiOlt7InR5cGUiOiJtb3ZpbmciLCJtaW5NcHMiOjUuMH1dLCJyZXNldHMiOnRydWV9XX0
```

**A routine: call Mum every week**, counted done by a call of at least two minutes, asked about
on Sundays.

```json
{"v":1,"text":"Call Mum","recurrence":{"type":"since","amount":1,"unit":"WEEKS","evidence":[{"type":"call","id":"mum","numbers":["+34600000000"],"name":"Mum","minSeconds":120}]},"rules":[{"trigger":{"type":"weekday","days":["SUNDAY"]}}]}
```

```
rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiQ2FsbCBNdW0iLCJyZWN1cnJlbmNlIjp7InR5cGUiOiJzaW5jZSIsImFtb3VudCI6MSwidW5pdCI6IldFRUtTIiwiZXZpZGVuY2UiOlt7InR5cGUiOiJjYWxsIiwiaWQiOiJtdW0iLCJudW1iZXJzIjpbIiszNDYwMDAwMDAwMCJdLCJuYW1lIjoiTXVtIiwibWluU2Vjb25kcyI6MTIwfV19LCJydWxlcyI6W3sidHJpZ2dlciI6eyJ0eXBlIjoid2Vla2RheSIsImRheXMiOlsiU1VOREFZIl19fV19
```

## Producing links

### Android (Kotlin)

```kotlin
val json = """{"v":1,"text":"Buy bread","rules":[{"trigger":{"type":"countdown","minutes":30}}]}"""
val payload = Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
val intent = Intent(Intent.ACTION_VIEW, Uri.parse("rwilco://new?r=$payload"))
try {
    startActivity(intent)
} catch (e: ActivityNotFoundException) {
    // Rwilco is not installed.
}
```

(`android.util.Base64`. With `java.util.Base64`: `Base64.getUrlEncoder().withoutPadding()`.) On
Android 11 and later, `resolveActivity` needs a `<queries>` entry to see Rwilco, so catching
`ActivityNotFoundException` is the simpler check.

### Web

```html
<a href="rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiQnV5IGJyZWFkIn0">Add to Rwilco</a>
```

```js
function rwilcoLink(reminder) {
  const bytes = new TextEncoder().encode(JSON.stringify({ v: 1, ...reminder }));
  const base64 = btoa(String.fromCharCode(...bytes));
  return "rwilco://new?r=" + base64.replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}
```

Browsers only follow a custom scheme after a tap, so put the link behind a button or an anchor.

### Shell and QR codes

```sh
json='{"v":1,"text":"Descale the coffee machine","recurrence":{"type":"since","amount":2,"unit":"MONTHS"}}'
link="rwilco://new?r=$(printf '%s' "$json" | base64 -w0 | tr '+/' '-_' | tr -d '=')"
qrencode -o reminder.png "$link"
```

Whether a QR reader offers to open a `rwilco://` link depends on the reader: try yours before
printing anything. Many chat and mail apps also show `rwilco://` as plain text rather than as a
link. For a reminder that travels by chat, a QR code is usually the surer way.

### Testing on a device

```sh
adb shell am start -a android.intent.action.VIEW -d "'rwilco://new?r=eyJ2IjoxLCJ0ZXh0IjoiQnV5IGJyZWFkIn0'"
```

(The inner single quotes stop the device's shell from splitting the link at `&` or `?`.)

### From Rwilco itself

In Rwilco's editor, the link icon at the top ("Copy as a link") copies the reminder on screen as
a `rwilco://new` link. That is also a quick way to see the payload of any arrangement: decode
it from base64url.

## Compatibility

- The `type` names, field names and enum values in this document are frozen: they are the
  format Rwilco stores reminders in, and renaming one would break every phone.
- New *optional* fields may appear in later versions. Older versions ignore them, so a link
  using them still opens, without that part. A change older versions could not safely ignore
  raises `v`, and older versions then refuse the link instead of misreading it.
- Unknown `type`s (a new trigger, condition, recurrence, piece of evidence) and unknown actions
  are left out, and the person is told part of the link could not be read.
- Formats Rwilco still reads from older versions (`on_date`, `at_time`, a `repeat` used as a
  rule, the `monthly_weekday` recurrence) work in links too, but are not described here. Use the
  forms above.
