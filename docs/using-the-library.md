# Using the library

How an app keeps a learner's history and asks when each item comes back. It covers the `progress` and `memory` modules,
in Kotlin and in JavaScript. [Architecture](architecture.md) says why things are this way, [Progress
format](progress-format.md) what each event has, and [Learning model](learning-model.md) how the dates are decided.

- [Who does what](#who-does-what)
- [Names](#names)
- [Opening a study](#opening-a-study)
- [Recording something](#recording-something)
- [What is known of an item](#what-is-known-of-an-item)
- [Correcting and undoing](#correcting-and-undoing)
- [Settings](#settings)
- [Another device](#another-device)
- [A file of another study](#a-file-of-another-study)
- [Backups](#backups)
- [Opening sooner](#opening-sooner)
- [What to tell the learner](#what-to-tell-the-learner)

## Who does what

The library opens no files, does not look at the clock and makes up no identifiers. The app gives it the time, the study
day, the identifier of the device and the text that it had saved. The library gives back what has to be saved.

Everything that is recorded goes through the same steps:

1. The app asks for the event with `eventFor`. Nothing has changed yet.
2. The app saves it. If that fails, nothing has happened.
3. The app adds it to the history, and tells every calendar with `update`.

The examples of this document are in JavaScript, run in this order and are checked by the tests. In Kotlin the steps are
the same.

## Names

| Kotlin | JavaScript | What it is |
| --- | --- | --- |
| `readCourse(text).course` | `CourseSource.fromFile(text)` | A course |
| `History(study)` | `StudyHistory.of(study)` | What a learner has done in every course of a study |
| `ReviewCalendar(history, course, syllabus)` | `StudyCalendar.of(history, course, source)` | When each item of a course comes back |
| `Event`, with a `Fact` | A line of text. What happened is an object with the fields of the [format](progress-format.md#kinds-of-event), without `time`, `order` and `device` | Something that happened |
| `readSavedLines(text)` | The same | Events that were saved one in each line |
| `readProgress(text)`, `writeProgress(logs)` | `ProgressSource.fromFile(text)`, `history.write()` | A file with a history, for a backup or for another device |
| `studyDay(time, minutesFromUtc, endsAt)` | `studyDay(time, endsAt)` | The study day of a time |
| `NEVER` | `null` | The date of an item that does not have to come back |
| `WholeHistoryNeededException` | An error for which `needsWholeHistory(error)` is `true` | A [snapshot](#opening-sooner) is not enough |

The name of a course in a history is its `id`. If another one is used, files from other apps end up in a log that no
calendar reads.

In JavaScript, lines are text and stay text. Do not parse a line and write it again with `JSON.stringify`: some numbers
change, and then it is another event.

## Opening a study

The app keeps one file for each log: that of the whole study, whose name is `null`, and that of each course. It reads
all of them, one event in each line, and makes a calendar for each course that is going to be studied. A line that was
left half written by a power cut is reported, and the rest is used:

```js
import { appendFileSync, existsSync, mkdirSync, readFileSync, readdirSync, statSync, writeFileSync } from 'node:fs';
import {
  CourseSource, ProgressSource, StudyCalendar, StudyHistory, backupsToKeep, countMissing, needsWholeHistory,
  openSnapshot, readSavedLines, referenceTo, studyDay, writeSnapshot,
} from './retentiva.mjs';

const course = CourseSource.fromFile(readFileSync('course.json', 'utf8'));
const name = 'us-constitution-congress';
const study = 's-7f3a9c';

// In hexadecimal, because the name of a course can have capitals, slashes or anything else.
const pathOf = (log) => `history/${log === null ? 'study' : Buffer.from(log).toString('hex')}.jsonl`;
const logOf = (file) => (file === 'study.jsonl' ? null : Buffer.from(file.split('.')[0], 'hex').toString());

/** Every log, from the byte that is said for each one, or whole. */
function* savedLogs(from = {}) {
  mkdirSync('history', { recursive: true });
  for (const file of readdirSync('history')) {
    const saved = readSavedLines(readFileSync(`history/${file}`).subarray(from[file] ?? 0).toString());
    if (saved.damagedLines.length > 0) console.log(`${file} has lines that cannot be read: ${saved.damagedLines}`);
    yield { log: logOf(file), lines: saved.lines };
  }
}

function open() {
  const history = StudyHistory.of(study);
  for (const { log, lines } of savedLogs()) history.add(log, lines);
  return { history, calendar: StudyCalendar.of(history, name, course) };
}

let { history, calendar } = open();
```

- **Read the log of the whole study too.** It says which imports were undone. Without it, what the learner took out
  comes back the next day.
- **Read also the courses that are not open.** If not, they would be missing from the next backup.

The identifier of the study is created once, at random, and goes with the history to every device of the learner. On a
new device, first ask whether there is another one, and [take it from its file](#another-device). That of the device is
created once on each one, and must not be copied to another.

## Recording something

```js
// Functions, and not values: an app can stay open for days.
const now = () => ({ time: Date.now(), device: 'd-41c8', deviceType: 'computer' });
const today = () => studyDay(Date.now(), 4);

function save(log, lines) {
  // With a line break on each side, half a line does not spoil the next one.
  appendFileSync(pathOf(log), lines.map((line) => `\n${line}\n`).join(''));
  return calendar.update(history.add(log, lines));
}

const answer = { kind: 'answer', item: 'a1.s1.text', exercise: 'a1.s1.text-1', day: today(), result: 'incorrect' };
const line = calendar.eventFor({ ...answer, response: 'Two', milliseconds: 5200 }, now());
save(name, [line]);
```

- **Ask for one event at a time.** Save and add each one before asking for the next. If the answers of a mock exam are
  all prepared at the end, each one still has its own order, but the date of the second is decided without the first.
- **`calendar.eventFor` is for what happens in a course.** It completes an answer with its date and how it was decided,
  and everything with the version of the course. `history.eventFor` in JavaScript, and `history.whole.eventFor` in
  Kotlin, are for the log of the whole study.
- **What the engine decides does not have to be given,** and is replaced if it is.
- **A mistake is an error,** and nothing is saved: a field that does not exist, a value that is not in its list, an
  event that goes in the other log, a `day` that is more than two days away from the `time`, or undoing something that
  is not in that log.
- **Repeating a failure in the same session** is an answer with `repeat`. It is stored and moves nothing.
- **With several calendars, tell all of them** about every change. One that has nothing to do with it does nothing.

By default, the calendar looks for the least busy day among those of its course. With several courses, say how busy each
day is with all of them: `calendar.eventFor(fact, now(), (day) => reviewsOn(day))`. A day without a value is free, and
one with `Infinity` is a day off.

## What is known of an item

```js
const { due, level, memorySpan, isMastered, isFailing } = calendar.state('a1.s1.text');
console.log(due === today() + 1, level, memorySpan, isMastered, isFailing);
console.log(calendar.dueOn(today() + 1).map(({ item }) => item));
for (const { line: event, effect, description } of calendar.historyOf('a1.s1.text')) {
  console.log(JSON.parse(event).kind, effect, description);
}
```

- **`state` gives `null`** if nothing is known about the item, or if the course does not have it.
- **`dueOn` gives what has to be reviewed on a day,** the most overdue first, without what was set aside or retired. An
  item that was only shown is due on that same day.
- **`historyOf` explains a date.** Each event says what it changed, or why it changed nothing.
- **`recallOn` gives the probability of recall** on a day. In a fixed schedule nobody knows it, and it is `null`.

## Correcting and undoing

Undoing is one more event, which names the other by its line or with `referenceTo`. To undo it, that one is undone:

```js
const correction = { kind: 'amendment', item: 'a1.s1.text', answer: referenceTo(line), result: 'correct' };
save(name, [calendar.eventFor({ ...correction, by: 'learner' }, now())]);

const undo = calendar.eventFor({ kind: 'void', event: line }, now());
save(name, [undo]);
save(name, [calendar.eventFor({ kind: 'void', event: undo }, now())]);

const { time, order = time } = JSON.parse(line);
const period = { device: 'd-41c8', order: [order, order + 3_600_000], time: [time, time + 3_600_000] };
save(name, [calendar.eventFor({ kind: 'void', range: period }, now())]);
```

- **A period only reaches the log in which it is recorded.** To undo an hour in several courses, record it in each one.
- **If something was undone several times, each of those has to be undone** for it to count again. That happens when it
  is undone on two devices, or on its own and in a period.

To start a section over, name its items. This also brings back those that had been set aside:

```js
const items = calendar.itemsIn(null);
save(name, [calendar.eventFor({ kind: 'reset', items }, now())]);
```

## Settings

The target retention is of a course, or of one of its sections. The minutes of each day are of the whole study:

```js
save(name, [calendar.eventFor({ kind: 'setting', name: 'targetRetention', value: 0.9 }, now())]);
save(null, [history.eventFor({ kind: 'setting', name: 'dailyMinutes', value: [30, 30, 30, 30, 30, 60, 0] }, now())]);
```

`update` gives how many dates are now another one.

## Another device

A file has the whole history. Ask what is missing, save it, and then add it. It does not matter in which order files
arrive, or how many times:

```js
function merge(file) {
  // It may still be arriving, or something may have changed on its way. Leave it, and ask for it again.
  if (!file.isWhole) return null;
  let changed = 0;
  for (const { course: log, lines } of history.missingFrom(file)) changed += save(log, lines);
  return changed;
}

const file = ProgressSource.fromFile(history.write('d-41c8', Date.now()));
console.log(`${merge(file)} dates have changed`);
```

**A new device takes the identifier of the study from the first file,** before it creates one of its own. With another
one, what the learner did there would be another study, and could only be [brought in](#a-file-of-another-study):

```js
const [{ study: known }] = file.logs();
console.log(known === study);
```

## A file of another study

First, show the learner what it has. If it is of another study, all of it can be undone later at once. If nothing of it
can be read, `isOfThisStudy` is `null`, and trying to bring it in is an error. `needsUpdate` says whether that is
because the file is of a newer version:

```js
const other = StudyHistory.of('s-02be11');
other.add(name, [line]);
const found = ProgressSource.fromFile(other.write());
const { isOfThisStudy, logs } = history.contentsOf(found);
console.log(isOfThisStudy, logs.map(({ course: log, events, newEvents }) => [log, events, newEvents]));

const brought = history.importOf(found, 'old-phone.jsonl', today(), now());
for (const { course: log, lines } of brought) save(log, lines);

// Later, if the learner regrets it.
const { id } = JSON.parse(brought[0].lines[0]);
save(null, [history.undoImport(id, now())]);
```

## Backups

A backup is a file with everything. Before a new one takes the place of the one before, check that nothing is missing:

```js
const backup = history.write('d-41c8', Date.now());
const missing = countMissing(file, ProgressSource.fromFile(backup));
if (missing === 0) writeFileSync('backup.jsonl', backup);
else console.log(missing === null ? 'The last backup cannot be read. Keep it apart' : `${missing} events are missing`);

const names = backupsToKeep([{ name: 'backup.jsonl', time: Date.now(), day: today() }], today());
console.log(missing, names);
```

- **`countMissing` gives `null`** if part of the earlier one cannot be read, because then nobody knows what it had.
- **`backupsToKeep`** gives the names of those that are kept. The rest can be deleted.
- **To restore one,** add it like the file of [another device](#another-device). It never erases anything. If it is
  damaged and there is no better one, use what is left of it: do not look at `isWhole`, and tell the learner that
  something may be missing.
- **On the JVM and on Android, use `writeSafely`** instead of writing over a file. If it is interrupted, there is always
  a whole one.

## Opening sooner

A snapshot keeps what was already computed, so that a study opens without going through its history. It is only for the
device and the version of the engine that wrote it, and can be thrown away at any time. `mark` is a text of the app, to
know which events were saved later. Here, it says how long the file of each log was, because they only grow:

```js
function writeQuick() {
  const sizes = readdirSync('history').map((file) => [file, statSync(`history/${file}`).size]);
  writeFileSync('snapshot.txt', writeSnapshot([calendar], JSON.stringify(Object.fromEntries(sizes))));
}

function openQuick() {
  const text = existsSync('snapshot.txt') ? readFileSync('snapshot.txt', 'utf8') : '';
  const quick = openSnapshot(text, study, [{ name, course }]);
  // It cannot be used: open the whole history.
  if (quick === null) return open();
  const [calendar] = quick.calendars;
  try {
    for (const { log, lines } of savedLogs(JSON.parse(quick.mark))) calendar.update(quick.history.add(log, lines));
  } catch (error) {
    if (!needsWholeHistory(error)) throw error;
    return open();
  }
  return { history: quick.history, calendar };
}
```

Write one now and then, such as when the learner leaves the app. Then it opens with `openQuick`:

```js
writeQuick();
({ history, calendar } = openQuick());
console.log(history.isWhole, calendar.dueOn(today()).length);

try {
  calendar.eventFor({ kind: 'reset', items: ['a1.s1.text'] }, now());
} catch (error) {
  if (!needsWholeHistory(error)) throw error;
  // Nothing has happened. Open everything, and ask again.
  ({ history, calendar } = open());
}
```

From a snapshot, the app can record answers, introductions, readings, settings and anything else that only adds
something at the end. These need the whole history, and the library says so before anything is saved:

- **What changes the past:** undoing, correcting, starting over, withdrawing an exercise or adding a file.
- **What looks at every event:** writing a backup, `contentsOf`, `missingFrom`, `historyOf` and `isBackupOverdue`.

A snapshot needs all the calendars of its history, up to date.

## What to tell the learner

| When | How to know it |
| --- | --- |
| The clock does not fit the history | `clockProblem(now)`, before recording anything. It gives `BEFORE_THE_LAST_EVENT` if something was recorded more than five minutes later than now, or `LONG_AFTER_THE_LAST_EVENT` after two months without anything |
| Backups are not being made | `isBackupOverdue(lastBackup, now)`: something that was recorded a week ago or more is in none. It looks at the time of each event, so what arrives late from another device is not noticed. That device has it too |
| A backup lacks something, or cannot be read | `countMissing(earlier, later)` |
| The program is old | `needsUpdate` of a calendar: there is something that this version does not know, and some date may be wrong |
| A file is of a newer version | `needsUpdate` of `contentsOf(file)`. If its format is newer, nothing of it can be read until the program is updated |
| A file is of another study | `isOfThisStudy` of `contentsOf(file)` is `false`. It is `null` if nobody knows, because nothing can be read |
| Part of a file is damaged | `problems` of what was read. Each one has its line |
