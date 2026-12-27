# Using the library

How an app grades an answer, keeps a learner's history and asks when each item comes back. It covers the `grading`,
`progress` and `memory` modules, in Kotlin and in JavaScript. [Architecture](architecture.md) says why things are this
way, [Progress format](progress-format.md) what each event has, [Grading](grading.md) what is right and [Learning
model](learning-model.md) how the dates are decided.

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
  CourseGrader, CourseSource, ProgressSource, StudyCalendar, StudyHistory, backupsToKeep, countMissing,
  needsWholeHistory, openSnapshot, readSavedLines, studyDay, writeSnapshot,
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
save(null, [history.eventFor({ kind: 'setting', name: 'dailyMinutes', value: [30, 30, 30, 30, 30, 60, 0] }, now())]);
```

`update` gives how many dates are now another one. To go back to the default of a setting, leave `value` out: set to
`undefined`, it is an error.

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
      // One that cannot be read whole is not written over.
      while (existsSync(path) && !read(path).isWhole) path = path.replace('.jsonl', '-2.jsonl');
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
- **What looks at every event:** writing a backup, `contentsOf`, `missingFrom`, `historyOf`, `isBackupOverdue`, `months`,
  `writeLog`, `regrade` and `appeals`.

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

## What to tell the learner

| When | How to know it |
| --- | --- |
| The clock does not fit the history | `clockProblem(now)`, before recording anything. It gives `BEFORE_THE_LAST_EVENT` if something was recorded more than five minutes later than now, or `LONG_AFTER_THE_LAST_EVENT` after two months without anything |
| Backups are not being made | `isBackupOverdue(lastBackup, now)`: something that was recorded a week ago or more is in none. It looks at the time of each event, so what arrives late from another device is not noticed. That device has it too |
| A backup lacks something, or cannot be read | `countMissing(earlier, later)` |
| The program is old | `needsUpdate` of a calendar: there is something that this version does not know, and some date may be wrong |
| A file is of a newer version | `needsUpdate` of `contentsOf(file)`. If its format is newer, nothing of it can be read until the program is updated |
| A file is of another study | `isOfThisStudy` of `contentsOf(file)` is `false`. It is `null` if nobody knows, because nothing can be read |
| Part of a file is damaged | `problems()` of the file that was read. Each one has its line |
