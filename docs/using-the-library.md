# Using the library

How an app says what to study today, runs the session, grades an answer and keeps a learner's history. It covers the
`plan`, `session`, `forecast`, `grading`, `progress` and `memory` modules, in Kotlin and in JavaScript.
[Architecture](architecture.md) says why things are this way, [Progress format](progress-format.md) what each event has,
[Grading](grading.md) what is right, [Learning model](learning-model.md) how the dates are decided and [The plan and the
session](plan-and-session.md) what is done on each day.

- [Who does what](#who-does-what)
- [Names](#names)
- [Opening a study](#opening-a-study)
- [Grading an answer](#grading-an-answer)
- [Recording something](#recording-something)
- [What is known of an item](#what-is-known-of-an-item)
- [Correcting and undoing](#correcting-and-undoing)
- [When the course changes](#when-the-course-changes)
- [A language plug-in](#a-language-plug-in)
- [Grading in Kotlin](#grading-in-kotlin)
- [Settings](#settings)
- [Another device](#another-device)
- [A file of another study](#a-file-of-another-study)
- [Backups](#backups)
- [Opening sooner](#opening-sooner)
- [Several courses](#several-courses)
- [What to do today](#what-to-do-today)
- [A session](#a-session)
- [Practice and mock exams](#practice-and-mock-exams)
- [A forecast](#a-forecast)
- [Whether the predictions were right, and what resists](#whether-the-predictions-were-right-and-what-resists)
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
| `Grader(course, languages)` | `CourseGrader.of(source, { languages })` | What says whether an answer is right |
| `Attempt(response, hints = 1)` | An object with the fields of an [`answer`](progress-format.md#answer): `{ response, hints: 1 }` | What the learner did |
| `Study(courses)` | `StudyDesk.of(courses)` | What says what to do on a day and runs the sessions |
| `ForecastRehearsal(study.planner, day)` | `StudyForecast.of(desk, day)` | What rehearses the days to come |
| `Verdict`, with a `Reason` | The same, with the name of the reason as a text | What the response is worth, and why |
| `Event`, with a `Fact` | A line of text. What happened is an object with the fields of the [format](progress-format.md#kinds-of-event), without `time`, `order` and `device` | Something that happened |
| `readSavedLines(text)` | The same | Events that were saved one in each line |
| `readProgress(text)`, `writeProgress(logs)` | `ProgressSource.fromFile(text)`, `history.write()`, `history.writeLog(course, month)` | A file with a history, for a backup or for another device |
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
import {
  appendFileSync, existsSync, mkdirSync, readFileSync, readdirSync, renameSync, statSync, writeFileSync,
} from 'node:fs';
import {
  CourseGrader, CourseSource, ProgressSource, StudyCalendar, StudyDesk, StudyForecast, StudyHistory, backupsToKeep,
  calibrationOf, countMissing, keepsFailing, needsWholeHistory, openSnapshot, readSavedLines, studyDay, writeSnapshot,
} from './retentiva.mjs';

function readTheCourse() {
  const source = CourseSource.fromFile(readFileSync('course.json', 'utf8'));
  const [problem] = source.validate(false);
  if (problem) throw new Error(`The course has an error in line ${problem.line}: ${problem.message}`);
  return source;
}

let course = readTheCourse();
const name = 'us-constitution-congress';
const study = 's-7f3a9c';

// In hexadecimal, because the name of a course can have capitals, slashes or anything else.
const pathOf = (log) => `history/${log === null ? 'study' : Buffer.from(log).toString('hex')}.jsonl`;
const logOf = (file) => (file === 'study.jsonl' ? null : Buffer.from(file.split('.')[0], 'hex').toString());

// How many bytes of each file have been read or written here. See "Opening sooner".
const seen = {};

/** Every log, from the byte that is said for each one, or whole. */
function* savedLogs(from = {}) {
  mkdirSync('history', { recursive: true });
  for (const file of readdirSync('history')) {
    const path = `history/${file}`;
    const bytes = readFileSync(path);
    seen[path] = bytes.length;
    const saved = readSavedLines(bytes.subarray(from[path] ?? 0).toString());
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

- **Do not open a course that has errors.** The library does not look for them on its own, and an exercise with one can
  grade a right answer as wrong. Looking for them once for each version is enough.
- **What the course says** is in its JSON, also if it came from a folder or from a spreadsheet:
  `JSON.parse(course.write())`.
- **Read the log of the whole study too.** It says which imports were undone. Without it, what the learner took out
  comes back the next day.
- **Read also the courses that are not open.** If not, they would be missing from the next backup.

The identifier of the study is created once, at random, and goes with the history to every device of the learner. On a
new device, first ask whether there is another one, and [take it from its file](#another-device). That of the device is
created once on each one, and must not be copied to another.

## Grading an answer

The learner has written an answer to the exercise that asks how old a Representative must be:

```js
let grader = CourseGrader.of(course);
const graded = grader.grade('a1.s2.age-1', { response: 'at least 25' });
console.log(graded.result, graded.verdict.reason, graded.verdict.solution);
for (const { kind, written, expected } of graded.verdict.differences()) {
  console.log(kind, written?.text, expected?.text);
}
```

It is `incorrect`, because it is `DIFFERENT` from the accepted answers. The solution that looks most like it is `25`,
and the differences say that *at* and *least* are not needed.

- **Save the answer before showing any of this,** as in [Recording something](#recording-something).
- **`result` is what is recorded,** with the hints, the doubt and the text that was looked at. `verdict` says what the
  response is worth on its own, and why. If they are not the same, `limit` says what lowered it.
- **The response has the shape in which it is stored,** which is in [Responses](progress-format.md#responses): a text
  for a word, a list for the gaps. If it does not, the error says what it has to be. If the learner answered nothing,
  say `blank: true`.
- **`verdict` has data, not sentences.** The app chooses the words that the learner reads. [What grading
  says](grading.md#what-grading-says) has the list of the reasons, of what can lower a result and of the kinds of
  difference. `confusable` is the position of the one that was given, among the `confusables` of the exercise.
- **Show `answerMedia` now, and never with the question.** Those images and recordings are in the course, next to
  `media`, and they are of the answer. In a `self-assessed` exercise they can be all of it: then it has no `answer`, and
  `solution` is `null`.
- **If the exercise has parts,** `partNames` says which ones, and `part('1')` has the same as `verdict` for one of them.
  The differences are there. A dictation has no more than the results of its words, in `answer.parts`.
- **What the learner has to judge** goes in `assessment: { knewIt: true, effort: 'hard' }`. The effort can be `none`,
  `normal`, which is the default, or `hard`. In a question set, it goes by the identifier of the question:
  `questions: { q4: { assessment: { knewIt: true } } }`.
- **In a `generated` exercise,** `generated` is what the generator made: the type and its fields, as in a course. Record
  also its `inputs`. Without them, nobody can grade it again or appeal it.
- **In a `spot-error`,** `wordAt(exercise, place)` gives the response for the place that was touched, counting the
  characters of the text from 0. If several words were changed, it gives all of them. It is `null` if there is no word
  there: wait for another touch.
- **Ask `canGrade(exercise)` before using an exercise.** It is `false` if it is `external`, or a sentence that no
  [plug-in](#a-language-plug-in) grades. `missingLanguages` has the plug-ins that the course asks for and the app has
  not given.
- **If the app knows the language of the course,** it can say which sign goes before the decimals, to know what `1.000`
  is: `CourseGrader.of(course, { decimalSign: ',' })`.
- **`prepare()` goes through the course,** to know its words. If it is not called, the first answer that looks like a
  slip does it, and takes longer.

## Recording something

```js
// Functions, and not values: an app can stay open for days.
const now = () => ({ time: Date.now(), device: 'd-41c8', deviceType: 'computer' });
const today = () => studyDay(Date.now(), 4);

function write(log, lines) {
  // With a line break on each side, half a line does not spoil the next one.
  const text = lines.map((line) => `\n${line}\n`).join('');
  appendFileSync(pathOf(log), text);
  seen[pathOf(log)] = (seen[pathOf(log)] ?? 0) + Buffer.byteLength(text);
}

function save(log, lines) {
  write(log, lines);
  return calendar.update(history.add(log, lines));
}

const answer = { ...graded.answer, day: today(), milliseconds: 5200 };
const line = calendar.eventFor(answer, now());
save(name, [line]);
```

- **`graded.answer` has what grading knows:** the item, the exercise, the response, the result and the conditions. The
  app adds the study day, the time taken and the session.
- **Ask for one event at a time.** Save and add each one before asking for the next. If the answers of a mock exam are
  all prepared at the end, each one still has its own order, but the date of the second is decided without the first.
- **`calendar.eventFor` is for what happens in a course.** It completes an answer with its date and how it was decided,
  a correction with the version of the engine, and whatever has a field for it with the version of the course.
  `history.eventFor` in JavaScript, and `history.whole.eventFor` in Kotlin, are for the log of the whole study.
- **What the engine decides does not have to be given,** and is replaced if it is.
- **A mistake is an error,** and nothing is saved: a field that does not exist, a value that is not in its list, an
  item or a section that the course does not have, an event that goes in the other log, a `day` that is more than two
  days away from the `time`, or undoing something that is not in that log or is already undone.
- **A `day` one or two days away from the `time` is accepted,** because of time zones. So compute it for each answer.
- **It does not know the exercises,** so an identifier of an exercise that does not exist is saved: the app has to
  check it.
- **Repeating a failure in the same session** is an answer with `repeat`. It is stored and moves nothing.

By default, the calendar looks for the least busy day among those of its course. With several courses, say how busy each
day is with all of them: `calendar.eventFor(fact, now(), (day) => reviewsOn(day))`. A day without a value is free, and
one with `Infinity` is a day off.

## What is known of an item

```js
const { due, level, memorySpan, isMastered, isFailing } = calendar.state('a1.s2.age');
console.log(due === today() + 1, level, memorySpan, isMastered, isFailing);
console.log(calendar.dueOn(today() + 1).map(({ item }) => item));
for (const { line: event, effect, description } of calendar.historyOf('a1.s2.age')) {
  console.log(JSON.parse(event).kind, effect, description);
}
```

- **`state` gives `null`** if nothing is known about the item, or if the course does not have it.
- **`dueOn` gives what has to be reviewed on a day,** the most overdue first, without what was set aside or retired. An
  item that was only shown is due on that same day.
- **`historyOf` explains a date.** Each event says what it changed, or why it changed nothing. Corrections are not in
  that list, and the answer has its first result there: if the date does not match it, look for an `amendment` in
  `history.lines(name)`.
- **`recallOn` gives the probability of recall** on a day. In a fixed schedule nobody knows it, and it is `null`.

## Correcting and undoing

If the learner says "my answer is also right", `appeal` gives what has to be recorded, or `null` if the result would be
the same. Offer it if `canAppeal` is `true`. `appeals` lists what was said, for whoever writes the course:

```js
const amendment = grader.appeal(calendar, line);
if (amendment) save(name, [calendar.eventFor(amendment, now())]);
for (const { exercise, response, times } of grader.appeals(history, name)) console.log(exercise, response, times);
```

- **It is private,** because it has what the learner wrote. Ask before it leaves the device.
- **In an exercise with several parts,** name the ones that the learner says are right: `appeal(calendar, line, ['2'])`.
  If the others are still wrong, there is nothing to record yet, and nothing remembers what was said: name all of them
  the next time, `appeal(calendar, line, ['2', '3'])`. Once an amendment is saved, its parts go with those named later.
  In the list of appeals, `parts` has all the parts that were not right.
- **If the exercise is `generated`,** the function that makes it again goes in fourth place, as [when the course
  changes](#when-the-course-changes). In `appeals`, too.

Undoing is one more event, which names the other by its line or with `referenceTo`. To undo it, that one is undone:

```js
const undo = calendar.eventFor({ kind: 'void', event: line }, now());
save(name, [undo]);
save(name, [calendar.eventFor({ kind: 'void', event: undo }, now())]);

const { time, order = time } = JSON.parse(line);
const period = { device: 'd-41c8', order: [order, order + 3_600_000], time: [time, time + 3_600_000] };
save(name, [calendar.eventFor({ kind: 'void', range: period }, now())]);
```

- **Undoing what is already undone is an error.** `historyOf` no longer has it: that is how to know.
- **A period only reaches the log in which it is recorded.** To undo an hour in several courses, record it in each one.
- **If something was undone several times, each of those has to be undone** for it to count again. That happens when it
  is undone on two devices, or on its own and in a period.

To start a section over, name its items. This also brings back those that had been set aside:

```js
const items = calendar.itemsIn(null);
save(name, [calendar.eventFor({ kind: 'reset', items }, now())]);
```

## When the course changes

With a new version of the course, or of the library, what is accepted now can count for the answers of before:

```js
// The new version is opened as on the first day: validated, and then the calendar and the grader are made from it.
course = readTheCourse();
({ history, calendar } = open());
grader = CourseGrader.of(course);

function regrade() {
  const { amendments, notGraded } = grader.regrade(calendar);
  for (const amendment of amendments) save(name, [calendar.eventFor(amendment, now())]);
  return { better: amendments.length, notGraded };
}

console.log(regrade());
```

- **The calendar and the grader have to be of the same version.** If not, `regrade` and `appeal` give an error.
- **Results only get better,** and doing it again gives nothing new. [Grading](grading.md#when-the-course-changes) says
  what is left alone.
- **Give the grader its [plug-ins](#a-language-plug-in) first.** Without one that the course asks for, what looks like a
  slip is not graded again.
- **`notGraded`** is how many answers that were not right could not be graded again. They stay as they were. Those that
  were left blank or have no response are not counted, nor those of items that the course does not have any more.
- **If the learner undoes one of these corrections,** it is not made again. Two devices that have graded the history on
  their own have recorded it twice, and then each one has to be undone.
- **It looks at every answer that was not right,** so do it once for each version, and after adding the file of another
  device. It needs the whole history.
- **If the course has `generated` exercises,** pass a function that makes one again from its identifier and its
  `inputs`: `regrade(calendar, (exercise, inputs, question) => …)`. In a set, `question` says which one, and `inputs`
  are its own: those of all its questions are stored as an object, by their identifiers. Without the function,
  they are among those that could not be graded.

## A language plug-in

A plug-in says what the engine does not know about a language. Every part can be left out, and the course names it in
its [`grader`](course-format.md#rules) rule:

```js
// Without capital letters, punctuation or spaces at the ends.
const bare = (text) => text.toLowerCase().replace(/[.,;:!?"]/g, '').trim();
const english = {
  decimalSign: '.',
  areEquivalent: (written, accepted) => written.replace('colour', 'color') === accepted.replace('colour', 'color'),
  isAnotherWord: ({ kinds, written }) => kinds.includes('HYPHEN') && written.toLowerCase() === 'its',
  gradeText: (written, { answers }) => (answers.some((answer) => bare(answer) === bare(written))
    ? { result: 'correct' }
    : { result: 'incorrect', explanation: 'Look at the verb', solution: answers[0] }),
};
const withEnglish = CourseGrader.of(course, { languages: { en: english } });
console.log(withEnglish.missingLanguages);
```

`gradeText` is for a sentence or a dictation. It gives an object:

| Field | Meaning |
| --- | --- |
| `result` | `correct`, `partial`, `incorrect` or `not-asked` |
| `explanation` | Optional. A text for the learner. It is what `verdict.explanation` has |
| `solution` | Optional. The accepted answer that is closest. By default, the engine looks for it |
| `parts` | Optional, and only in a dictation. A list with the result of each word that was dictated, in order |

The other functions answer `true` or `false`. The kinds of a slip are `ACCENTS`, `HYPHEN` and `TYPO`, and it can have
several. Each function also gets what was asked: the exercise, its answers and what it trains.

- **It has to give the same on every device,** and the same tomorrow. Do not use what each system does in its own way,
  such as the lowercase of the language of the phone. If its rules change, [grade again](#when-the-course-changes).
- **The texts arrive as they were written,** with their capital letters, spaces and accents. `isAnotherWord` gets one
  slip at a time: the words that have it and what was expected instead.
- **In `gradeText` the engine forgives nothing,** so case, spacing and punctuation are up to the plug-in.

## Grading in Kotlin

It is the same with other names. The response is a `JsonElement`, and what happened is a `Fact`:

```kotlin
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Course
import retentiva.grading.Asked
import retentiva.grading.Attempt
import retentiva.grading.Effort
import retentiva.grading.Grader
import retentiva.grading.Grading
import retentiva.grading.Language
import retentiva.grading.SelfAssessment
import retentiva.grading.Slip
import retentiva.grading.TextGrading
import retentiva.grading.regrade
import retentiva.memory.ReviewCalendar
import retentiva.progress.AnswerResult
import retentiva.progress.Event
import retentiva.progress.Fact

object French : Language {
    override val decimalSign get() = ','
    override fun isAnotherWord(slip: Slip, asked: Asked) = slip.written == "a" && slip.expected == "à"

    // Without this, sentences and dictations cannot be used, although `gradeText` is there.
    override val gradesTexts get() = true

    override fun gradeText(written: String, asked: Asked) =
        if (asked.answers.any { bare(it) == bare(written) }) TextGrading(AnswerResult.CORRECT)
        else TextGrading(AnswerResult.INCORRECT, explanation = "Look at the verb")

    // Without capital letters, punctuation or spaces at the ends.
    private fun bare(text: String) = text.lowercase().replace(Regex("[.,;:!?\"]"), "").trim()
}

/** One way of answering for each kind of screen. [record] saves what happened and adds it, as in the README. */
class Exercises(course: Course, private val calendar: ReviewCalendar, private val record: (Fact) -> Unit) {
    private val grader = Grader(course, mapOf("fr" to French))

    fun fillGaps(exercise: String, texts: List<String>, hints: Int, day: Int, milliseconds: Long): Grading {
        val grading = grader.grade(exercise, Attempt(JsonArray(texts.map(::JsonPrimitive)), hints = hints))
        record(grading.answerOn(day).copy(milliseconds = milliseconds))
        return grading
    }

    fun judge(exercise: String, knewIt: Boolean, wasHard: Boolean, day: Int): Grading {
        val said = SelfAssessment(knewIt, if (wasHard) Effort.HARD else Effort.NORMAL)
        return grader.grade(exercise, Attempt(assessment = said)).also { record(it.answerOn(day)) }
    }

    /** With the numbers of all the gaps that the learner says are right. Gives whether the result has changed. */
    fun appeal(answer: Event, gaps: Set<Int>): Boolean {
        val amendment = grader.appeal(calendar, answer, gaps.map { "$it" }.toSet()) ?: return false
        record(amendment)
        return true
    }

    /** The first time that a new version of the course is opened. */
    fun courseHasChanged() = grader.regrade(calendar).amendments.forEach { record(it) }
}
```

- **`gradesTexts` has to be `true`** in a plug-in that has `gradeText`.
- **A mistake of the app is an `IllegalArgumentException`** that says what is wrong: an exercise that does not exist, a
  response with another shape, or something that the learner has to judge and nobody has asked.
- **`appeals`, like `regrade`, is a function outside of the class,** and has to be imported. It takes the log of the
  course: `grader.appeals(history.log(course.id))`.
- **A `Generator`** makes again the exercises that are `generated`, for `appeal`, `regrade` and `appeals`.
- **Use a grader from one thread at a time.** `prepare()` can run in the background as long as nothing else uses that
  grader until it ends.

## Settings

The target retention is of a course, or of one of its sections. The minutes of each day are of the whole study:

```js
save(name, [calendar.eventFor({ kind: 'setting', name: 'targetRetention', value: 0.9 }, now())]);
save(null, [history.eventFor({ kind: 'setting', name: 'dailyMinutes', value: [30, 30, 30, 30, 30, 60, 10] }, now())]);

// The study day of a date of the calendar, and the date of a study day, to show it.
const dayOf = (year, month, day) => Date.UTC(year, month - 1, day) / 86400000;
// In UTC: west of Greenwich, the local time would show the day before.
const dateOf = (day) => new Date(day * 86400000).toLocaleDateString('en-US', { timeZone: 'UTC', dateStyle: 'long' });
console.log(dateOf(dayOf(2027, 6, 15)));
```

`update` gives how many dates are now another one. To go back to the default of a setting, leave `value` out: set to
`undefined`, it is an error. [Progress format](progress-format.md#setting) has the list of the settings.

- **`examDate` is the study day of the exam,** a [setting](progress-format.md#setting) in the log of the course. Make
  its `value` with `dayOf`, and not with `studyDay`, which is for something that has happened: at 0:00, which is what a
  calendar gives, and with a day that ends at 4, it gives the day before. In Kotlin, `LocalDate.toEpochDay()` gives the
  same day as `dayOf`.
- **`planChanges` takes the place of the one before, whole.** To change another activity, read the one in force and add
  to it.
- **The names inside `planChanges` and `sectionOrder` are not checked.** With one that the course does not have, the
  setting is saved and that name does nothing. Look them up in the course: its sections, the activities of its study
  plan, and [`review` and `learn`](course-format.md#study-plan), which it can have without naming them.
- **The library gives some of the values in force.** `calendar.targetRetentionOf(section)` is the target of a section,
  or of the course with `null`. The minutes of a day are in `millisecondsOfTheDay` of its
  [plan](#what-to-do-today), if it is asked without minutes.
- **For the others, read the log.** Of the `setting` events in `history.lines(log)` with that `name` and `section`, the
  last one in [the logical order](progress-format.md#the-logical-order) holds, and this needs the whole history. The
  lines also have what was undone, so first leave out what a [`void`](progress-format.md#void) covers, unless it was
  voided too: a `void` of an import is in the log of the whole study.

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

For a folder that a service synchronizes, write one file for each log and month, and follow the
[shared folder rules](architecture.md#shared-folder-rules). Bring in what is there before writing, also from the files
of this device. If those have events that it did not know, another device uses its identifier, or this one lost data:
it takes a new identifier.

```js
/** Gives the files that were left out, and why. */
function share() {
  const read = (path) => ProgressSource.fromFile(readFileSync(path, 'utf8'));
  const left = [];
  mkdirSync('shared/d-41c8', { recursive: true });
  for (const file of readdirSync('shared', { recursive: true })) {
    if (!file.endsWith('.jsonl')) continue;
    const found = read(`shared/${file}`);
    const { isOfThisStudy, needsUpdate } = history.contentsOf(found);
    if (isOfThisStudy === false) left.push({ file, why: 'another study' });
    else if (merge(found) === null) left.push({ file, why: needsUpdate ? 'newer version' : 'not whole' });
  }
  for (const log of [null, ...history.courses]) {
    for (const month of history.months(log)) {
      let path = `shared/d-41c8/${log === null ? 'study' : Buffer.from(log).toString('hex')}-${month}.jsonl`;
      // One that cannot be read whole, or that is of another study, is not written over.
      const isOurs = (found) => found.isWhole && history.contentsOf(found).isOfThisStudy;
      while (existsSync(path) && !isOurs(read(path))) path = path.replace('.jsonl', '-2.jsonl');
      const text = history.writeLog(log, month, 'd-41c8', Date.now());
      if (!existsSync(path) || countMissing(ProgressSource.fromFile(text), read(path)) !== 0) writeFileSync(path, text);
    }
  }
  return left;
}

share();
```

If a file is still not whole the next day, or `needsUpdate` is `true`, tell the learner.

## A file of another study

First, show the learner what it has. If it is of another study, all of it can be undone later at once. If nothing of it
can be read, `isOfThisStudy` is `null`, and trying to bring it in is an error. `needsUpdate` says whether that is
because the file is of a newer version:

```js
const other = StudyHistory.of('s-02be11');
other.add(name, [calendar.eventFor(answer, now())]);
const found = ProgressSource.fromFile(other.write());
const { isOfThisStudy, logs } = history.contentsOf(found);
console.log(isOfThisStudy, logs.map(({ course: log, events, newEvents }) => [log, events, newEvents]));

const brought = history.importOf(found, 'old-phone.jsonl', today(), now());
for (const { course: log, lines } of brought) save(log, lines);

// Later, if the learner regrets it.
const { id } = JSON.parse(brought[0].lines[0]);
save(null, [history.undoImport(id, now())]);
```

- **Do not bring in a file in which every `newEvents` is 0.** It has nothing new, and if it was brought in before, it
  would then have to be undone twice.
- **The `events` of `contentsOf(file).logs` are a count for each kind.** `file.logs()` gives, for each log, its `study`,
  its `course` and its `events`, which are lines.

## Backups

A backup is a file with everything. Before a new one takes the place of the one before, check that nothing is missing:

```js
const backup = history.write('d-41c8', Date.now());
// The first time, there is no earlier one to look at.
const earlier = existsSync('backup.jsonl') ? ProgressSource.fromFile(readFileSync('backup.jsonl', 'utf8')) : null;
const missing = earlier === null ? 0 : countMissing(earlier, ProgressSource.fromFile(backup));
if (missing === 0) {
  // If it were written over the earlier one, a power cut could leave neither of them whole.
  writeFileSync('backup.new', backup, { flush: true });
  renameSync('backup.new', 'backup.jsonl');
} else console.log(missing === null ? 'The last backup cannot be read. Keep it apart' : `${missing} events are missing`);

const names = backupsToKeep([{ name: 'backup.jsonl', time: Date.now(), day: today() }], today());
console.log(missing, names);
```

- **`countMissing` gives `null`** if part of the earlier one cannot be read, because then nobody knows what it had.
- **`backupsToKeep`** gives the names of those that are kept. The rest can be deleted.
- **On the JVM and on Android, `writeSafely`** does the same as the example, and reads what it has written before it
  changes the name. If it is interrupted, there is always a whole file.

To restore one, add it like the file of [another device](#another-device). It never erases anything. If it is damaged
and there is no better one, use what is left of it: do not look at `isWhole`, and tell the learner that something may be
missing. `missingFrom` leaves out the events that lost their header, so ask of which course they are:

```js
/** `courseOf` asks the learner of which course some events are: its name, or `null` for the whole study. */
function restore(file, courseOf) {
  // It is `null` if no header is left, and then `missingFrom` is an error.
  if (history.contentsOf(file).isOfThisStudy !== null) {
    for (const { course: log, lines } of history.missingFrom(file)) save(log, lines);
  }
  for (const { study: ofStudy, events } of file.logs()) {
    if (ofStudy !== null || events.length === 0) continue;
    const log = courseOf(events.length);
    const known = new Set(history.lines(log));
    save(log, events.filter((event) => !known.has(event)));
  }
}

restore(ProgressSource.fromFile(backup), (count) => name);
```

## Opening sooner

A snapshot keeps what was already computed, so that a study opens without going through its history. It is only for the
device and the version of the engine that wrote it, and can be thrown away at any time. `mark` is a text of the app, to
know which events were saved later. Here, it says how much of each file was read or written, because they only grow.
Only one window can have the study open:

```js
function writeQuick() {
  // If another window has saved something, this one has not read it, and the snapshot would say that it has.
  const isBehind = readdirSync('history').some((file) => statSync(`history/${file}`).size !== seen[`history/${file}`]);
  if (!isBehind) writeFileSync('snapshot.txt', writeSnapshot([calendar], JSON.stringify(seen)));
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
  calendar.eventFor({ kind: 'reset', items: ['a1.s2.age'] }, now());
} catch (error) {
  if (!needsWholeHistory(error)) throw error;
  // Nothing has happened. Open everything, and ask again.
  ({ history, calendar } = open());
}
```

From a snapshot, the app can record answers, introductions, readings, settings and anything else that only adds
something at the end. These need the whole history, and the library says so before anything is saved:

- **What changes the past:** undoing, correcting, starting over, withdrawing an exercise or adding a file.
- **What looks at every event:** writing a backup, `contentsOf`, `missingFrom`, `historyOf`, `isBackupOverdue`,
  `months`, `writeLog`, `regrade`, `appeals`, `history.lines`, `calibrationOf`, `keepsFailing`, the forecast and, of a
  desk, the plan, `open`, practices, exams and `offerToLower`.

A snapshot needs all the calendars of its history, up to date.

## Several courses

Each course has its name, its calendar and its grader, and every calendar is told of every change. One that has nothing
to do with it does nothing. `writeSnapshot` takes all the calendars, and `openSnapshot` all their courses:

```js
// In place of a second course, the same one with another identifier.
const second = CourseSource.fromFile(course.write().replace(name, 'us-states'));
const desks = new Map([
  [name, { calendar, grader }],
  ['us-states', { calendar: StudyCalendar.of(history, 'us-states', second), grader: CourseGrader.of(second) }],
]);
const calendars = [...desks.values()].map((desk) => desk.calendar);

function answerIn(id, exercise, response) {
  const desk = desks.get(id);
  const { answer: given } = desk.grader.grade(exercise, { response });
  const event = desk.calendar.eventFor({ ...given, day: today() }, now());
  write(id, [event]);
  const change = history.add(id, [event]);
  for (const each of calendars) each.update(change);
}

answerIn('us-states', 'a1.s2.age-1', '25');
const both = writeSnapshot(calendars, JSON.stringify(seen));
openSnapshot(both, study, [{ name, course }, { name: 'us-states', course: second }]);
```

## What to do today

A desk joins the calendar and the grader of every course, and knows what to do on a day:

```js
const desk = StudyDesk.of([...desks.values()]);
const moment = () => ({ ...now(), day: today() });

const plan = desk.plan(today());
for (const { kind, part, items } of plan.entries) console.log(part, kind, items.join(' '));
console.log(plan.waiting.reviews, plan.waiting.whyNew);
```

- **The plan is made again each time,** from what the learner has done until then. What was already studied today is
  taken away from its minutes. It is not saved.
- **`entries` has everything in order,** each with the `course` that it comes from, its `part` of the day, how long it
  is expected to take and, if some activity of the study plan asks for it, which one.
- **`waiting` says what does not go in,** and why. [What waits](plan-and-session.md#what-waits) explains each reason.
- **To study for some more minutes,** or for less, say how many from now on: `desk.plan(today(), 10)`.
- **It needs the whole history,** because it measures how long things take. That is so for the desk as a whole: the
  plan, sessions, practices and exams.
- **Everything that is recorded has to reach the desk.** What a session gives does with `take`. For the rest, use
  `desk.add(course, lines)` once it is saved, or `desk.update(change)` if it is already in the history. The desk tells
  the calendars, so do not tell them again.
- **The numbers of the planner** can be others: `StudyDesk.of(courses, { numbers: { minutes: 30 } })`. They have to be
  the same on all the devices of the learner. So does `activities`, a function that changes the
  [activities](plan-and-session.md#the-activities-of-the-study-plan) of a course on a day.

The app has to put words to the names that a plan gives, which are the `part` of each entry and the two reasons of
`waiting`:

| Field | Name | What it means |
| --- | --- | --- |
| `part` | `FIXED` | An activity that has its time, whatever else there is |
| `part` | `ROOM` | Something new that takes long, for which room was made |
| `part` | `REVIEWS` | A review |
| `part` | `ACTIVITIES` | An activity that is not fixed |
| `part` | `NEW` | New material |
| `part` | `LEFTOVER` | What is remembered worst, asked with the time that is left |
| `waiting.whyReviews` | `NO_TIME` | There is no time left today |
| `waiting.whyReviews` | `DO_NOT_FIT` | They do not fit in what is left |
| `waiting.whyReviews` | `ROOM_FOR_SOMETHING_LONG` | Room was made for something new that takes long |
| `waiting.whyNew` | `NO_TIME` | There is no time left today |
| `waiting.whyNew` | `REVIEWS_WAIT` | Some review waits |
| `waiting.whyNew` | `TOO_MANY_FAILURES` | The learner is failing more than the target allows |
| `waiting.whyNew` | `TOO_LONG` | The next thing to learn is long and waits |
| `waiting.whyNew` | `NOT_ITS_TURN` | It is not the turn of any activity that has it, or that activity admits no more today |

- **The plan says how much time there is.** `millisecondsOfTheDay` is that of the whole day, `millisecondsStudied` what
  was already studied and `millisecondsLeft` what is left. See [The time of
  today](plan-and-session.md#the-time-of-today).
- **A reason can be `null`:** `whyReviews` if no review waits, and `whyNew` if something new goes in or there is nothing
  to say. [What waits](plan-and-session.md#what-waits) says more.

After a break, the engine can offer a lower target until the learner catches up, and later to go back. Here there is
nothing to offer:

```js
function record(changes) {
  for (const { course: id, fact } of changes) {
    const event = desks.get(id).calendar.eventFor(fact, now());
    write(id, [event]);
    desk.add(id, [event]);
  }
}

// Ask the learner before recording either of them.
const offer = desk.offerToLower(today());
if (offer) record(offer.changes);
const back = desk.offerToRestore(today());
record(back);
console.log(offer, back.length);
```

- **`offerToLower(day)` gives `null` or an offer:** the `target`, how many reviews are due now in `reviewsNow`, how many
  would be with that target in `reviewsThen`, and the `changes`. [Returning after a
  break](plan-and-session.md#returning-after-a-break) says when there is one.
- **`offerToRestore(day)` gives a list of changes,** which is empty if there is nothing to go back to.
- **If the learner accepts, record each change in its order,** in the log of its `course`, with its `fact`.

## A session

A session gives one thing at a time in `step`. Each thing that the learner does gives a reply. Save its events, give the
reply to `take`, which returns the session with the next step, and save the text of the session. Save it also as soon as
the session starts:

```js
// The text is kept apart from the history.
function keep(session, file = 'session.txt') {
  writeFileSync(`${file}.new`, session.write());
  renameSync(`${file}.new`, file);
  return session;
}

function saveReply(reply, file = 'session.txt') {
  for (const { course: id, lines } of reply.events) write(id, lines);
  return keep(desk.take(reply), file);
}

let session = keep(desk.start(plan, moment()));
// The course and the line of the last answer.
let last;
function goThrough() {
  while (session.step !== null) {
    const { kind, item, exercise, reading } = session.step;
    if (kind === 'question') {
      const text = exercise.type === 'short-answer' ? exercise.answers[0] : 'nothing';
      const attempt = exercise.type === 'short-answer' ? { response: text } : { blank: true };
      const reply = session.answer(attempt, 4200, moment());
      console.log(exercise.id, reply.grading.result);
      [last] = reply.events;
      session = saveReply(reply);
    } else {
      console.log(kind, reading?.id ?? item?.id);
      session = saveReply(session.shown(9000, moment()));
    }
  }
}
goThrough();
console.log(session.summary.asked, session.summary.failed.length, session.isTimeOver);
```

| `kind` of the step | What the app shows | What the learner does |
| --- | --- | --- |
| `question` | `exercise`, with its options in the order of `shown` | `answer(attempt, milliseconds, moment)`, with the same attempt as [`grade`](#grading-an-answer) |
| `read` | The `passages` of `reading` that are read now. A question can come in the middle, and then `isLast` is `false` | `shown(milliseconds, moment)` |
| `introduce` | The introduction of `item` | `shown` |
| `activity` | What the plan calls `activity`, for `minutes`, and `exercise` if it has one | `shown` when it is done, or `skip(moment)` |
| `compare` | `item` and `other`, side by side | `shown`, or `skip(moment)` |

- **The reply of an answer has its `grading`,** as in [Grading an answer](#grading-an-answer). Show it once its events
  are saved. `isToBeWrittenAgain` says that it is worth writing the answer again from memory, and `canReadAgain`, that
  there is a reading or an introduction to offer.
- **`milliseconds` is what the learner has taken,** without the time with the app closed. The session adds up the rest.
- **A step says more.** `course` is the course that it comes from. In a question, `isRepeat` is that it was failed in
  this session and is asked again, `isTry` that the learner tries before reading, and `isLeftover` that it was not due
  or new and fills the time. In a `read`, `isFirst` is that the reading starts here. In an `activity`, `minutes` is how
  long it takes.
- **If `canTryFirst` is `true`,** the learner can ask to be asked before reading: `tryFirst()` gives a reply like any
  other.
- **`skip(moment)` asks for the moment** and, for an activity, gives an event to save, like any other reply: `skipped`
  in [`activity`](progress-format.md#activity). It does not come back that day. An app that reads the `activity` events,
  for a list or a count, has to look at `skipped`.
- **The open session is not filled with the reviews that wait.** To use the minutes of a skipped activity for them, make
  another plan and start another session.
- **In a `generated` exercise,** make the question from `seed`, so that it is the same if the app is closed. Give what
  the generator made in the attempt, and what it was made from as the last argument of `answer`.
- **The text is saved after each step.** If several are missing, no answer is lost, because they are in the history, but
  something can be asked before its time.

The time may be over before everything is done. Here the learner goes on:

```js
if (session.isTimeOver) {
  session = saveReply(session.goOn());
  goThrough();
}
const more = desk.plan(today());
console.log(more.isEmpty, more.waiting.reviews);
```

- **`step` is `null` in two cases.** With `isTimeOver`, the time is over, and `goOn()` gives a reply that goes on
  without a limit. Without it, nothing more comes from this session.
- **Before saying that the day is done, make another plan.** There can be reviews that did not fit and time for them, if
  the learner was quicker than expected, and it can already be another day. The plan is also empty with no time left:
  look at `waiting.reviews`.
- **`summary` only speaks of this session.** `asked` is how many items were asked; `right`, how many of them were right
  the first time, or nearly; `failed`, those that were not, as pairs of course and item; `milliseconds`, how long it has
  taken; and `reviewsLeft` and `newLeft`, how many reviews of the plan and new items are left in it. A failed try before
  reading only counts in `asked`.

A session goes on from its text with `open`, after closing the app or after taking something back. What it gives is a
reply too, because something may be left to save. It is `null` if the text cannot be used, because it is damaged or of
another day, and also if nothing is left to do or to save: make then another plan.

`reopen` does all this. Here the last answer of the session above is undone, and the item is asked again:

```js
function reopen() {
  const reply = desk.open(readFileSync('session.txt', 'utf8'), moment());
  return reply === null ? keep(desk.start(desk.plan(today()), moment())) : saveReply(reply);
}

const { course: itsCourse, lines: [given] } = last;
const takenBack = desks.get(itsCourse).calendar.eventFor({ kind: 'void', event: given }, now());
write(itsCourse, [takenBack]);
desk.add(itsCourse, [takenBack]);
session = reopen();
console.log(session.step?.item?.id === JSON.parse(given).item);
goThrough();
```

- **After undoing or amending an answer, or setting an item aside, with a session open, open it again from its text,**
  as `reopen` does. Until then, the session does not take in what was undone or amended, and what was set aside stays on
  the screen. [Stopping and going on](plan-and-session.md#stopping-and-going-on) says what opening does.
- **A change of a setting does not reach a session that has begun,** such as one of `studied` or `leastPriority`: make
  another plan.

After closing the app:

```js
session = reopen();
console.log(session.step);
```

If something arrives from another device in the meantime, take it in and open the text again: what was answered there
leaves the session.

## Practice and mock exams

The learner can practice any items, and says before starting whether it counts. It is a session like the one of the day:

```js
const practice = keep(desk.practice(name, desk.itemsWithin(name, null), 10, moment(), false), 'practice.txt');
console.log(practice.step.kind);
```

- **The last argument of `desk.practice` is `counts`.** With `false`, no answer counts. Left out, they do.
- **A practice does not expire with the day.** It is opened in the same way, with `desk.open` and its text, also another
  day. With `null`, there is nothing to start.
- **Its text goes in another file.** In the same one, it would take the place of the session of the day.
  `saveReply(reply, 'practice.txt')` goes on with it.

A mock exam of the course is another thing. `desk.exam(course, exam, moment)` gives its `questions`, and
`answer(place, attempt, milliseconds, moment)` answers one of them. If its corrections come at the end, which is what
happens if the exam does not say, the learner can go back and change any answer until then. With `immediate`, each one
is graded at once and cannot be changed. The course of these examples has no exam, so here is one with two:

```js
const json = JSON.parse(course.write());
const article = { name: 'Article I', from: [{ section: 'a1', count: 4 }], minutes: 10 };
const examCourse = CourseSource.fromFile(JSON.stringify({
  ...json,
  id: 'us-exams',
  sections: [{ id: 'a1', name: 'Article I' }],
  items: json.items.map((item) => ({ ...item, section: 'a1' })),
  mockExams: [{ ...article, id: 'at-end' }, { ...article, id: 'immediate', feedback: 'immediate' }],
}));
// An app has one desk for all its courses. This one is apart, for the example.
const examDesk = StudyDesk.of([
  { calendar: StudyCalendar.of(history, 'us-exams', examCourse), grader: CourseGrader.of(examCourse) },
]);

// A file for each exam: starting one does not write over another that was left.
function keepExam(id, exam) {
  writeFileSync(`exam-${id}.new`, exam.write());
  renameSync(`exam-${id}.new`, `exam-${id}.txt`);
  return exam;
}

// For what `answer` gives and for what `finish` gives.
function takeExamReply(id, reply) {
  for (const { course: log, lines } of reply.events) {
    write(log, lines);
    examDesk.add(log, lines);
  }
  return keepExam(id, reply.session);
}

for (const id of ['at-end', 'immediate']) {
  let exam = keepExam(id, examDesk.exam('us-exams', id, moment()));
  const place = exam.questions.findIndex((question) => question.exercise.id === 'a1.s2.age-1');
  // The learner looks at another question, and leaves it for later.
  exam = keepExam(id, exam.spend((place + 1) % exam.questions.length, 8000));
  const reply = exam.answer(place, { response: '25' }, 4200, moment());
  exam = takeExamReply(id, reply);
  // How it was graded. With the corrections at the end, there is nothing here yet.
  console.log(reply.gradings[0]?.result);

  // The app is closed. Later, the exam goes on from its text, and is finished.
  exam = examDesk.openExam(readFileSync(`exam-${id}.txt`, 'utf8'));
  console.log(exam.responseTo(place), history.lines('us-exams').length, exam.millisecondsLeft);
  exam = takeExamReply(id, exam.finish(moment()));
  const { marks, most, right, blank } = exam.mark;
  console.log(id, `${marks} of ${most}`, right, blank, history.lines('us-exams').length);
  console.log(examDesk.openExam(exam.write()));
}
```

- **Save what each reply gives, of `answer` and of `finish`:** first its `events`, with `write` and `desk.add`, and then
  the text of its `session`, in a file of its own. With `immediate`, the events come from `answer`, and `finish` does
  not repeat them. With `at-end`, `answer` gives none, and `finish` gives all of them. `gradings` goes with those
  events, one by one, and not with `questions`.
- **Each exam needs its own file.** Until `finish`, the answers of an exam with its corrections at the end are only in
  its text, and another exam written over it loses them all. Before starting again one that was left, ask the learner
  whether to go on with it. With several courses, name the file after the course too: two of them can have exams with
  the same `id`. An `id` can be any text: in the name, write it in hexadecimal, as `pathOf` does with that of a course.
- **`spend(place, milliseconds)` is the time of looking at a question without answering it.** In a list of several
  questions, give it to the last one that was looked at. It gives the exam, and its text is saved too.
- **The exam does not end on its own.** Show `millisecondsLeft` and, with 0, call `finish`. It is `null` if there is no
  limit. It only goes down with what `answer` and `spend` are told, so the app counts what passes in between.
- **The exam says how it is.** `questions` are steps like those of a session, `isAnswered` says which have an answer,
  `responseTo(place)` gives it and `isOver` whether all has been graded.
- **`mark` is `null` until the exam is over.** It has `marks`, `most`, `passMark`, `isPassed`, `right`, `wrong` and
  `blank`. Without a `passMark`, that one and `isPassed` are `null`.
- **An exam can be left and finished another day.** Each answer is recorded with the day on which it was given, so do
  not suppose that they are of today.
- **The mark is not recorded.** Show it when the exam ends, or keep it: `openExam` gives `null` if it was finished, and
  also if the text cannot be used.

## A forecast

A forecast rehearses the days to come, with the same plan of every day. It takes a while, and there is only one thread
for everything in a page, so it is done in pieces:

```js
const forecast = StudyForecast.of(desk, today(), { rehearsals: 10, days: 60 });
while (!forecast.advance(20)) await new Promise((next) => setTimeout(next));
const { finished, reviews, courses } = forecast.result();
console.log(finished, `${reviews.low} to ${reviews.high} reviews`, courses.length);
```

- **Everything is a range:** `low`, `middle` and `high`. Eight of each ten times, what happens is inside. It is `null`
  if it is not reached in the `days` that are rehearsed, which are five years if nothing is said.
- **`finished`** is the study day on which nothing new is left, and `caughtUp` the one on which no review waits.
  `courses` has `finished` for each one. A study day is a number, days since 1970, as in the rest: show it with
  `dateOf`, from [Settings](#settings).
- **`finished` is today, and not `null`, if nothing new is left.** Look at that before writing "you will finish today".
- **Each course also has `exam`, `recalled`, `seen` and `items`:** the day of its exam, if there is one ahead; how many
  items will be recalled and seen on it, both `null` without an exam; and how many items are studied.
- **`reviews`** are those of the next 30 days, or of `days` if they are fewer.
- **`until` is the last study day that was rehearsed.**
- **To see what would change,** give `minutes`, seven numbers from Monday to Sunday, `target` or `shareOfDays`, which is
  the part of the days that have minutes on which the learner studies.
- **`shareOfDays` of the result is what the learner has done until now.** It is `null` in the first two weeks: every day
  is then counted, unless `shareOfDays` was given, and it is better to say so.
- **With 20 rehearsals, which is what it does if nothing is said,** the ends of a range move a little from one day to
  the next. Show whole weeks rather than days when it is far away.

## Whether the predictions were right, and what resists

Both look at the whole history, so they are not for every screen:

```js
const { answers, expected, recalled } = calibrationOf([calendar]);
const [said, done] = [expected, recalled].map((part) => Math.round(part * 100));
if (answers >= 50) console.log(`Of the items expected at ${said}%, you recalled ${done}%`);
for (const { item, failures } of keepsFailing(calendar)) console.log(`${item} was failed ${failures} times`);
```

- **`calibrationOf` takes the calendars of all the courses,** because the learner is the same. `bands` has the same by
  how likely it was to recall each thing. `withoutFactor` and `ownRate` compare the engine with two simpler ways of
  predicting. If the `outcome` of one is `CLEARLY_WORSE`, something is wrong with the engine for this learner, and it is
  worth reporting. If it is `TOO_FEW`, there are not enough answers to know.
- **`keepsFailing` gives the items of a course that are failed more than luck explains,** and hardly ever any. Offer to
  change the question, to split the item or to set it aside. See [Items that keep
  failing](learning-model.md#items-that-keep-failing).

## What to tell the learner

| When | How to know it |
| --- | --- |
| The clock does not fit the history | `clockProblem(Date.now())`, before recording anything. It gives `BEFORE_THE_LAST_EVENT` if something was recorded more than five minutes later than now, or `LONG_AFTER_THE_LAST_EVENT` after two months without anything |
| Backups are not being made | `isBackupOverdue(lastBackup, Date.now())`, where `lastBackup` is also a time in milliseconds, or `null` if there is none. It is `true` if something that was recorded a week ago or more is in no backup. It looks at the time of each event, so what arrives late from another device is not noticed. That device has it too |
| A backup lacks something, or cannot be read | `countMissing(earlier, later)` |
| The program is old | `needsUpdate` of a calendar: there is something that this version does not know, and some date may be wrong |
| A file is of a newer version | `needsUpdate` of `contentsOf(file)`. If its format is newer, nothing of it can be read until the program is updated |
| A file is of another study | `isOfThisStudy` of `contentsOf(file)` is `false`. It is `null` if nobody knows, because nothing can be read |
| Part of a file is damaged | `problems()` of the file that was read. Each one has its line |
