# Architecture

This document describes the components of Retentiva, the event log that holds a learner's history, how state is derived
from it, how data survives failures and moves between devices, and what the host app, the app that embeds the engine,
provides. This document specifies the engine's behavior. It does not state what is implemented; see the status note in
the [README](../README.md). Scheduling is covered in [Learning model](learning-model.md), what is done on each day in
[The plan and the session](plan-and-session.md), grading in [Grading](grading.md), course files in [Course
format](course-format.md) and the files that hold a history in [Progress format](progress-format.md).

Four terms recur. An **item** is the smallest thing that is learned and reviewed. An **event** is a record of something
that happened, and it never changes. A **study** is one learner's history, over one or more courses. A **study day** is
the learner's local day, which ends at the hour that the host app's clock sets. The parts of a course, such as sections,
readings and passages, are defined in [Course format](course-format.md#overview).

## Design principles

| Principle | Consequence |
| --- | --- |
| Store events, not conclusions | What a learner knows is computed from what happened, so a new rule can be applied to old history |
| Everything can be undone | Undoing is another event. It erases nothing |
| The course is separate from the program | Course identifiers are permanent, because progress is attached to them |
| No hidden inputs | The engine receives the time and a place to store data, and what is drawn by chance comes from the time at which a session begins. The same inputs give the same session, so a failure can be replayed |
| Save first, then show | The learner never sees a result that could still be lost |
| Languages and subjects are plugged in | The core contains no vocabulary, grammar or subject matter |
| Every rule states its support | Published research or design choice. See [Evidence](evidence.md#how-to-read-this-review) |
| Offline and private | No network access, accounts or telemetry |

## Components

```mermaid
flowchart TB
    subgraph engine["Retentiva"]
        course --> plan
        course --> grading
        progress --> memory
        memory --> grading
        memory --> plan
        memory --> forecast
        plan --> forecast
        plan --> session
        grading --> session
        session -->|"new events"| progress
    end
    COURSES[("Courses")] --> course
    LOG[("Event log")] <--> progress
    session <--> HOST["Host app screens"]
```

| Component | Responsibility |
| --- | --- |
| `course` | Reads a course and reports every problem in it |
| `progress` | Owns the event log, backups and merging |
| `memory` | Derives how well each item is remembered and when it is due, and keeps the snapshot |
| `grading` | Decides whether an answer is acceptable, and why. When the course changes, grades the history again |
| `plan` | Distributes today's minutes, and measures how long things take this learner |
| `session` | Runs a session step by step. It can be interrupted at any step |
| `forecast` | Rehearses the coming days with the same planner that runs each day. Says whether the predictions were right, and which items resist |

`textmap` is a table by text that the modules share, so that names chosen on purpose do not slow a program down. No
function that an app uses gives or takes one.

The memory model is FSRS-6, from the open-source project [Open Spaced
Repetition](https://github.com/open-spaced-repetition). It sits behind an interface, so another model can replace it and
recompute every item from the stored events.

Three kinds of package stay outside the core: language plug-ins; the validator, which checks a course before
publication; and the simulator, which runs synthetic learners through months of study to compare rules. What it assumes
about them is not data: a rule that wins there is not proved, but one that loses is suspicious. A **language plug-in**
grades what is specific to a language. It implements the [`Language`](#extension-points) interface, and a course names
it in the `grader` [rule](course-format.md#rules).

## The event log

Each course has its own append-only log, split by month. The file header names the study and the course. Settings that
apply to the whole study, such as the daily minutes, go in a log of their own, whose header names no course. [Progress
format](progress-format.md) describes the files, and each event field by field.

Events about an item do not name its section, because the course does. An item can therefore move to another section
without losing its history. A setting that applies to one section names that section, and holds for the items that the
section has at each moment. The reset of a section lists the items that it had, so that one that moves in later keeps
its history.

### Event kinds

| Kind | Meaning |
| --- | --- |
| `answer` | The learner answered. See [What an answer records](#what-an-answer-records) |
| `reading` | The learner finished a reading, and how long it took |
| `introduction` | A new item was shown before being asked |
| `amendment` | The result of an earlier answer was corrected, for example because the learner's answer is also valid. The original stays. It has the parts that the learner appealed, and the version of the course and of the engine |
| `void` | Something was undone: one event, a range from one device or a whole imported file |
| `withdrawal` | An exercise was faulty. It is not asked again, and its answers stop counting |
| `exclusion` | The learner set an item aside, or brought it back |
| `advance` | Something outside the engine brought a review closer |
| `setting` | The learner changed how they study, such as the minutes or the target retention |
| `reset` | A section or an item was started over. Earlier events stay but stop counting |
| `activity` | The learner spent time on something the engine does not grade |
| `import` | A file was brought in: its name, the day and its contents |
| `baseline` | The starting point of an item whose earlier answers are not in the log: its memory state, its due date and the last answer already counted |
| `prior-answer` | An answer that a baseline already reflects. It informs only the [personal factor](learning-model.md#personalization) |
| `summary` | Totals for a period whose events are not in the log, such as minutes studied |

A withdrawal differs from retiring an exercise in the course. A retired exercise is no longer asked, but its answers
still count. A withdrawn one was wrong, so its answers say nothing about what the learner knew.

### Common fields

- **Time:** what the device's clock said. Events about studying also carry the study day.
- **Device:** a random identifier, created once and stored where backups do not carry it, and whether the device is a
  phone or a computer. Events converted from another program have none, so that two devices that convert the same file
  get the same events.
- **Order:** the logical position of the event, described below.
- **Origin:** for events imported from another study, the files they came in, including nested ones. Undoing any of
  those imports removes the copy that it brought, and the event still counts if there is another one. Events from
  another device of the same study have no origin.

Two events are [the same](progress-format.md#when-two-events-are-the-same) only if everything in them is, except their
origin. When an event has to name another one, it gives its kind, device, order, time and subject, which is
[what it is about](progress-format.md#references): an item, a section, an exercise or a reading, for example. Device and
order are not enough: two devices that share an identifier by mistake can give the same order to different answers.

### Logical order

Clocks can be wrong, and devices can work apart for days. Events are therefore sorted by a logical order, following the
idea of [Lamport clocks](https://doi.org/10.1145/359545.359563):

```text
order = max(time, highest known order for the same subject + 1)
```

An event recorded with knowledge of another sorts after it, even if the clock is slow. The device identifier breaks
ties, and [the rest of the event](progress-format.md#the-logical-order) those that remain.

The scope, "for the same subject", is essential. If the order looked at everything known, one event from a clock set a
year ahead would push every new event on every device behind it. For that year, order would count events instead of
reflecting time, and answers from separate devices would interleave wrongly. With the narrow scope, only the items
answered with the wrong clock are affected.

| Event | Sorts after |
| --- | --- |
| An answer, or another event about one item | The latest known event of that item |
| A setting | The latest known change of that setting, in any section. For `targetRetention` and `targetAfterCatchingUp`, that of either of them |
| A reset | The latest known event of the items that it starts over, including their resets |
| A void | The latest event it voids |

- Section-wide changes do not push item events. An answer names the latest target-retention change that its device knew,
  in any section, and the latest reset of its item. [What was undone](progress-format.md#answer) does not count there
  either. After a reset, an answer counts if it sorts after the reset or names it, or names a later one.
- Voided events are ignored when computing the highest known order.
- An answer of a mock exam whose corrections come at the end gets its order when it is given, and is recorded when the
  exam is finished. If something else about the item was recorded meanwhile, it arrives as a [late event](#late-events).
- A [baseline](progress-format.md#baseline) counts here with the last answer that it reflects, and not with its own
  order.
- A device never gives the same order twice in one log, not even if the first event has not been saved yet, and never
  places a new event inside a range that was voided.

Order settles two questions. When a setting has changed more than once, the change with the highest order holds. When an
item was answered several times on one study day, the answer with the lowest order is the first. By default, only the
first answer [counts for memory](learning-model.md#several-answers-on-the-same-day). The others are stored, and a
failure among them still brings the item back the next day.

### What an answer records

What is not recorded here cannot be recovered, so an answer stores what happened and not only the result.

| Aspect | Content |
| --- | --- |
| Question | The item, the exercise and the course version. For a generated exercise, its inputs |
| Response | What the learner answered, which parts were right, the result and the time taken. What the learner said of an answer that only they can judge, if the result does not say it |
| Conditions | [Daily session, mock exam, optional practice](learning-model.md#session-flow) or repetition of a failure. Hesitation, hints, whether the learner looked at the text or left it blank |
| Effect | Whether it counts. Practice that the learner asked not to count is stored, and so is a correct answer that was not the one asked for |
| Decision | The due date, and the date without [workload balancing](learning-model.md#workload-balancing) |
| Basis | The memory model version, the target retention, the learner's [personal factor](learning-model.md#personalization) (how long memories last compared with the average) and a fingerprint, or hash, of the item's history |
| Known changes | The latest target-retention change and the latest reset known to the device |

### Undoing

A voided event is treated as if it had never happened, whether the void arrives before or after it. A range is delimited
by order and by time, so that answers recorded again with the right clock do not fall inside it. To reverse an undo, the
learner voids the void. If several voids name the same event, it counts again only once all of them are voided.

### Late events

An event can arrive after others that sort behind it, typically from another device. The engine inserts it in order and
recomputes the item.

The due date is chosen when the item is answered, and stored with the answer. On recomputation, the stored date stands
if the fingerprint still matches the item's history and the result has not been amended. Otherwise the date is computed
again from that history and the values stored with its answers, without workload balancing, so that every device reaches
the same date. Voids and withdrawals work the same way. Other items keep their dates, unless a change of [target
retention](learning-model.md#target-retention) applies to them.

Course versions follow the same logic. When a passage is revised, answers given with earlier versions stop counting for
the items that depend on it, regardless of when each device received the new course.

### Events from newer versions

With two devices, one is always updated first. An engine keeps the event kinds and fields it does not know, publishes
them unchanged and goes on reading. Each kind added to the format declares whether an older engine can skip it. If not,
the older engine warns that it needs an update, because its dates may differ from those of the other device. It also
warns when another device decides with a memory model that it does not know. [How the format
grows](progress-format.md#how-the-format-grows) gives the rules.

## Derived state and snapshots

Memory states, plans and statistics are functions of the course and the log, and can be rebuilt at any time. The log is
a grow-only set, the simplest of the [conflict-free replicated data
types](https://doi.org/10.1007/978-3-642-24550-3_29). Merging is a union: arrival order does not matter, and receiving
an event twice changes nothing.

Replaying years of history at each start would be too slow on a phone, so the engine keeps a snapshot of the derived
state and applies only new events to it. A snapshot is disposable and belongs to one device. It names the engine version
that produced it, and is rebuilt if the version, the memory model, a rule or the place of an item differs, or if
something does not add up.

With a snapshot, only what happens next can be added: events recorded on the device itself, about anything, that sort
after everything known about it. Something that changes the past needs the whole history: an undo, a reset, an
amendment, a withdrawal or what comes in a file. The engine then says so before changing anything, and the host app
opens the history that it has saved. Both ways give the same dates.

A session in progress is stored separately after every step, so the learner can close the app and resume at the same
question. That record is not an event and is deleted when the session ends.

## Durability, backups and restore

An answer is graded, given its due date and written to durable storage before the host app receives the feedback. If the
write fails, the host app receives an error instead.

- **Backups hold every event** and are written daily to a folder that the learner chooses. The last one of each of the
  last seven days, of the last four weeks and of the last six months that have any is kept, because damage can go
  unnoticed for more than a week. The numbers are a design choice.
- **A new backup must contain everything in the previous one** from the same device. Otherwise it does not replace it,
  and the engine warns.
- **Files are written aside, verified and then swapped in,** so an interrupted write does not leave a broken backup. The
  library has a function that does it, for the JVM and Android.
- **Restoring adds events and never replaces them.** An old backup cannot overwrite newer work. The engine reports what
  a file contains before saving anything, and an import from another study can be voided as a whole.
- **Damaged data is set aside and reported.** The rest is used.
- **The engine warns when backups are not being made:** when something that was recorded a week ago or more is in none.

## Several devices without a server

Devices merge by exchanging events, either in a file passed by hand or through a folder that a service of the learner's
choice already synchronizes. The result is the same. The host app merges when it opens and when a session ends, never
during one.

### Shared folder rules

The folder is a mailbox, not the database: each device keeps its complete log in its own storage. Synchronization
services can deliver files late, truncated, out of order or not at all. The rules allow for that.

1. Each device writes only its own files, compressed, one per course and month. Two writers could create conflicting
   copies.
2. It publishes everything it knows, including events received from other devices.
3. Each file ends with an [event count and a checksum](progress-format.md#the-end-line). If they do not match, the file
   is left alone and tried again later.
4. There is no separate index, which could arrive before its data. A file is read again when its content changes,
   whatever its date says.
5. A missing file deletes nothing.
6. Before writing, a device reads its own file. If it holds unknown events, another device is using the same identifier
   or this one lost data. It merges them and takes a new identifier. If the file cannot be read, it writes another
   beside it.
7. If another device's files lack something that this device knows, it writes the file that carries it again, because
   some versions never arrive.
8. The study is identified inside the file. Files from another study are merged only after asking the learner.

These rules are a design choice. They make no claim about any particular service.

Due dates are provisional until the other device's events arrive. Merging does not redistribute the workload. The engine
reports how many events arrived and how many dates changed. Before adding a file, it says what is in it, whether it is
of this study and how many of its events are new.

### Limits

- **Duplicated work.** An item answered on two devices before they merge is answered twice. On the same study day the
  first answer counts. On different days both do.
- **Wrong clocks.** If a clock is a few hours slow and the devices have not merged, nothing reveals it, and a later
  answer can be taken as the first of the day. The study day also depends on the clock. The engine warns when something
  was already recorded at a later time, on any device, and when nothing was recorded for more than two months, because
  then the clock may be ahead. The affected range can be voided and recorded again.
- **What was recorded with a clock that was ahead, and was not voided.** Until that date comes, a reset or a change of a
  setting prevails over what another device does later without knowing it, and the answers are the most recent ones for
  the [personal factor](learning-model.md#personalization). The next answer to one of those items counts as if no day
  had gone by and, once that date comes, the days are counted from it.
- **An undone change of the target.** It can still move a date if it gave the target retention already in force, the
  target of another section was changed after it and another device raised the target without knowing any of this. The
  review only comes sooner, and every device gives the same date, as the [rules for `answer`](progress-format.md#answer)
  say.
- **Combined losses.** Events are lost if their only file is deleted before another device reads it and the device that
  wrote it never returns or is restored from an old copy.
- **Phones.** On Android, a synchronized folder usually needs another app that copies it to the device. A file that
  exists only in the cloud counts as not delivered.
- **Privacy.** Anyone who can open the folder can read what the learner studies and gets wrong. The host app must say so
  when the folder is chosen.

## Extension points

| Extension point | What the host app provides | Example |
| --- | --- | --- |
| `Storage` | Where data is kept | A database on Android, files on Windows |
| `Clock` | The time, the time zone and the hour at which the study day ends | The system clock, or a fixed one in a test |
| `Language` | A [language plug-in](grading.md#languages-as-plug-ins): equivalent forms, slips that make another word, the sign of the decimals and full grading of a sentence or dictation. Each of them is optional | *colour* and *color*; *its* and *it's* |
| `Generator` | Exercises built on demand, and the introduction of their item | Conjugating a verb |
| `Media` | Images and audio | The app's resources |
| `Activities` | Activities that depend on today's state and cannot be described in the course | "Your weakest topic" |

The host app also has these obligations:

- `Storage` confirms a write only when the data has reached durable storage.
- A damaged database is set aside, not deleted. Android deletes it by default.
- The live database stays out of synchronized folders. On Windows it belongs in the app's data folder, because
  "Documents" may be synchronized without the learner knowing.
- System backups and device transfers exclude the device identifier.
- Backups are kept outside the app's own data, which uninstalling can delete.

A host app talks to the study: what to do on a day, and the session in which it is done. In Kotlin, with the texts that
the app has saved and what it does to save more:

```kotlin
val study = Study(courses.map { CourseToStudy(it, history, languages = mapOf("fr" to French)) })
var session = study.start(study.plan(today), moment)
val reply = session.answer(Attempt(JsonPrimitive("la mer")), milliseconds = 4_200, moment)
save(reply.events)
session = study.take(reply)
```

In JavaScript, saving can take its time, and nothing has changed until it ends:

```js
const desk = StudyDesk.of([{ calendar, grader }]);
let session = desk.start(desk.plan(today), moment);
const reply = session.answer({ response: 'la mer' }, 4_200, moment);
for (const { course, lines } of reply.events) await save(course, lines);
session = desk.take(reply);
```

## Error model

Errors form a closed list, so that a host app can prepare a message for each one.

| Error | Effect |
| --- | --- |
| Invalid course | The course is not loaded. The error lists every problem found |
| Damaged data | The damaged part of the log or backup is set aside, and the rest is used |
| Newer format version | A file whose format version is newer is not opened or modified. The app needs an update. Unknown event kinds in a readable file are not an error: see [Events from newer versions](#events-from-newer-versions) |
| Storage not writable | The answer is not confirmed to the learner |

Warnings do not stop the engine. They cover a clock that does not fit the history, a backup that is overdue or lacks
earlier events, an event kind that cannot be skipped, and a file from another study.

## Non-goals

- A user interface.
- A server, accounts or telemetry.
- Real-time updates between devices.
- Several learners in one study or shared folder.
- Encryption of a shared folder. Its protection depends on the service that hosts it.
- Platforms other than Android, Windows and the web.

## Verification strategy

These checks apply to any implementation of the engine.

| Check | What it must show |
| --- | --- |
| Shared cases, stored as data and run on every platform | Android, Windows and the web give the same results |
| Properties, over random histories | Rebuilding equals updating step by step. Arrival order does not matter. No event is lost. A voided event leaves no trace in the derived state. Every session ends |
| Simulated courses lasting months | The daily plan fits the chosen minutes, and the forecast stays close to the outcome |
| Rule simulations, under several memory models, with a deliberately bad rule as a control | A new rule does not make synthetic learners remember less. If the simulation favors the control under a model, it cannot judge rules under that model |
| Mutation: the engine is broken on purpose | At least one test fails for each fault |
| Progress from earlier versions | Every published format can still be read |
| Damaged, random and hostile files | They are rejected early, without hanging the app |
| A faulty shared folder, wrong clocks, duplicated identifiers and mixed versions | The merging properties below hold |

Merging must satisfy four properties:

1. With the same events, course version and engine version, every device computes the same memory states and due dates.
2. No device forgets an event it knew, and merging twice changes nothing.
3. When only answers are exchanged, only items answered on more than one device change their dates.
4. A clock that was once ahead moves no date except those of the items answered with it. Resets and changes of a setting
   are the exception, as explained in [Limits](#limits).

An implementation keeps a machine-readable register with one entry per rule: its value, support, sources and limits. A
test compares the register with the values in the code, so that nobody changes a value without updating its entry. For
example:

```json
{
  "id": "target-retention",
  "statement": "Probability of recall at which an item comes back",
  "value": 0.85,
  "support": "design-choice",
  "sources": ["eglington-pavlik-2020"],
  "limits": "No known experiment compares 80, 85 and 90% over several months"
}
```
