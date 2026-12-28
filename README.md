# Retentiva

Retentiva is a study engine. Give it a course and a learner's history, and it decides what to study today, runs the
session, grades each answer and schedules when every item comes back.

It is a library, not an app. The same engine is designed to run inside an Android app, a Windows program or a web page,
without a server, an account or a network connection.

> **Status:** early development. Six parts work, on the JVM and in JavaScript. The course format: courses can be read,
> validated and written, and spreadsheets can be imported. The learner's history: it can be read, written, merged and
> undone. The calendar: what is known of each item and when it comes back. Grading: whether an answer is right, and why.
> The plan of each day with its session, question by question. And the forecast of the days to come, with whether the
> predictions were right and which items resist. There is no language plug-in. The code is compiled for Java 11 and
> avoids what Android 8 lacks. There is no release, and interfaces may change without notice.

The specification has eight documents: [Architecture](docs/architecture.md), [Learning model](docs/learning-model.md),
[The plan and the session](docs/plan-and-session.md), [Grading](docs/grading.md), [Course
format](docs/course-format.md), [Progress format](docs/progress-format.md), [Spreadsheet
import](docs/spreadsheet-import.md) and the [evidence behind the rules](docs/evidence.md). [Using the
library](docs/using-the-library.md) shows how an app calls the engine.

## What it does

- **Any subject.** A course is a set of plain files: readings, items to learn, exercises and the quotation that supports
  each answer. Law, languages, medicine or history use the same format.
- **Scheduling by memory, not by calendar.** Each item returns when the estimated probability of recalling it falls to a
  target, adjusted to how that person learns each section.
- **The history is kept.** The engine stores what happened, not only its conclusions. Any answer can be undone, any rule
  can change and the schedule can be recomputed from the history.
- **Fair grading.** A slip such as a typing error or a missing accent, another valid answer and a real mistake are
  different things, and are treated differently. If a new version of the course accepts more answers, those of before
  count too.
- **Several devices, no server.** Histories merge by adding what is missing, in any order and as many times as needed.
- **A daily session that fits.** The learner sets the minutes. Reviews come before new material, and less new material
  comes in when the learner fails more than expected. The session can be left at any question.
- **A forecast.** When the material will be finished with these minutes, how much will be remembered on the day of the
  exam, and what would change with more time, less time or another target.

## Checking a course

`validate` reads a course and reports everything that is wrong with it, and where. To build it, install JDK 21 and run
this in the folder of the project. The first time, it downloads what it needs:

```sh
./gradlew installDist
```

The program is left in `validator/build/install/validate/bin`. This checks one of the [examples](examples):

```sh
validator/build/install/validate/bin/validate examples/us-constitution
```

On Windows, write `.\gradlew installDist` and `validator\build\install\validate\bin\validate examples\us-constitution`.

The guides explain how to write a course [in JSON](docs/course-format.md) and how to make one
[from a spreadsheet](docs/spreadsheet-import.md).

## Using the library

There is no release yet. For now, a Kotlin project can include `session` as a module, which brings `plan`, `grading`,
`memory`, `progress`, `course` and `textmap` with it, and the JavaScript library is [built from the
source](CONTRIBUTING.md#working-on-the-code). This reads a course, checks it and writes it again:

```kotlin
import retentiva.course.findWarnings
import retentiva.course.readCourse
import retentiva.course.validate
import retentiva.course.writeCourse

fun check(text: String): String? {
    val result = readCourse(text)
    for (problem in validate(result)) println("Line ${problem.location.line}: ${problem.message}")
    for (warning in findWarnings(result)) println("${warning.kind.description}: ${warning.count}")
    // There is no course if part of the text could not be understood.
    val course = result.course ?: return null
    return writeCourse(course.copy(name = "Another name"))
}
```

The same in JavaScript, where `write` throws an error if part of the course could not be understood:

```js
import { readFileSync } from 'node:fs';
import { CourseSource } from './retentiva.mjs';

const source = CourseSource.fromFile(readFileSync('course.json', 'utf8'));
for (const { line, message } of source.validate(true)) console.log(`Line ${line}: ${message}`);
for (const { description, count } of source.warnings()) console.log(`${description}: ${count}`);
const text = source.write();
```

A learner's history is a list of events, and each one is a line of text that the app saves. This grades an answer and
records it. From the events, the calendar computes what is known of each item and when it comes back:

```kotlin
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Course
import retentiva.grading.Attempt
import retentiva.grading.Grader
import retentiva.grading.Grading
import retentiva.memory.ReviewCalendar
import retentiva.memory.syllabus
import retentiva.progress.History
import retentiva.progress.readSavedLines
import retentiva.progress.writeEvent

/** What a learner knows of a course. The app keeps the text, and gives the time and the study day. */
class Study(private val course: Course, savedText: String, private val save: (String) -> Unit) {
    private val history = History(study = "s-7f3a9c").apply { add(course.id, readSavedLines(savedText).events) }
    private val calendar = ReviewCalendar(history, course.id, course.syllabus())
    private val grader = Grader(course)

    /** Grades what the learner has written, and records it. */
    fun answer(exercise: String, text: String, day: Int, time: Long): Grading {
        val grading = grader.grade(exercise, Attempt(JsonPrimitive(text)))
        val event = calendar.eventFor(grading.answerOn(day), time, device = "d-41c8")
        // Save it first. If that fails, nothing has happened.
        save("\n${writeEvent(event)}\n")
        calendar.update(history.add(course.id, listOf(event)))
        return grading
    }

    fun dueOn(day: Int): List<String> = calendar.dueOn(day).map { it.item }
}
```

The same in JavaScript:

```js
import { appendFileSync, existsSync, readFileSync } from 'node:fs';
import { CourseGrader, CourseSource, StudyCalendar, StudyHistory, readSavedLines, studyDay } from './retentiva.mjs';

const course = CourseSource.fromFile(readFileSync('course.json', 'utf8'));
const saved = readSavedLines(existsSync('history.jsonl') ? readFileSync('history.jsonl', 'utf8') : '');
const history = StudyHistory.of('s-7f3a9c');
// In a history, the name of a course is its identifier.
history.add('us-constitution-congress', saved.lines);
const calendar = StudyCalendar.of(history, 'us-constitution-congress', course);

// Functions, and not values: an app can stay open for days.
const today = () => studyDay(Date.now(), 4);
const { result, verdict, answer } = CourseGrader.of(course).grade('a1.s2.age-1', { response: '25 years' });
const line = calendar.eventFor({ ...answer, day: today() }, { time: Date.now(), device: 'd-41c8' });
// Save it first. If that fails, nothing has happened.
appendFileSync('history.jsonl', `\n${line}\n`);
calendar.update(history.add('us-constitution-congress', [line]));
console.log(`${result}: ${verdict.description}. The answer is ${verdict.solution}`);
const { due } = calendar.state(answer.item);
console.log(due === null ? 'It does not have to come back' : `It comes back in ${due - today()} days`);
```

[Using the library](docs/using-the-library.md) goes on from here: the plan of a day and its session, what grading says,
undoing, several devices, backups and opening a long history sooner.

- **The library opens no files.** The app passes the texts and, if the course is spread over a folder, their names from
  that folder, such as `items/unit-1.json`. The functions are `readCourseFolder` in Kotlin and `CourseSource.fromFolder`
  in JavaScript, which takes a list of `{ name, text }`.
- **The names of images and recordings are given from inside `media/`,** like in the course: `map.webp` and not
  `media/map.webp`. With them, the missing ones are reported.
- **A spreadsheet** is read with `readSpreadsheet`, or `CourseSource.fromSpreadsheet`.
- **A course built in code** can be passed directly to `validate`, `findWarnings` and `compareWithPublished` in Kotlin.

## Principles

1. Facts are stored and conclusions are derived.
2. The course is data and never contains code.
3. The engine takes the date, the time and the storage from the app that hosts it. What is drawn by chance comes from
   the time at which a session begins, so every session can be reproduced.
4. Each rule states what supports it: published research or a design choice.
5. Learners are not tracked.

## The name

*Retentiva* is Spanish for retentiveness, the ability to keep what has been learned.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

[Mozilla Public License 2.0](LICENSE). Any app can use the engine, including closed-source ones. Whoever distributes a
modified version of these files shares those files under the same license.
