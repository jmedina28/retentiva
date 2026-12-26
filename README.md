# Retentiva

Retentiva is a study engine. Give it a course and a learner's history, and it decides what to study today, grades each
answer and schedules when every item comes back.

It is a library, not an app. The same engine is designed to run inside an Android app, a Windows program or a web page,
without a server, an account or a network connection.

> **Status:** early development. The course format works: courses can be read, validated and written, and spreadsheets
> can be imported, on the JVM and in JavaScript. Scheduling, grading and study sessions are specified but not written
> yet. There is no release, and interfaces may change without notice.

The specification has six documents: [Architecture](docs/architecture.md), [Learning model](docs/learning-model.md),
[Grading](docs/grading.md), [Course format](docs/course-format.md), [Spreadsheet import](docs/spreadsheet-import.md) and
the [evidence behind the rules](docs/evidence.md).

## What it does

- **Any subject.** A course is a set of plain files: readings, items to learn, exercises and the quotation that supports
  each answer. Law, languages, medicine or history use the same format.
- **Scheduling by memory, not by calendar.** Each item returns when the estimated probability of recalling it falls to a
  target, adjusted to how that person learns each section.
- **A daily session that fits.** The learner sets the minutes. Reviews come before new material, and less new material
  comes in when the learner fails more than expected.
- **Fair grading.** A slip such as a typo or a missing accent, another valid answer and a real mistake are different
  things, and are treated differently.
- **The history is kept.** The engine stores what happened, not only its conclusions. Any answer can be undone, any rule
  can change and the schedule can be recomputed from the history.
- **Several devices, no server.** Histories merge by adding what is missing, in any order and as many times as needed.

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

There is no release yet. For now, a Kotlin project can include `course` as a module, and the JavaScript library is
[built from the source](CONTRIBUTING.md#working-on-the-code). This reads a course, checks it and writes it again:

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
import { CourseSource } from './retentiva-course.mjs';

const source = CourseSource.fromFile(readFileSync('course.json', 'utf8'));
for (const { line, message } of source.validate(true)) console.log(`Line ${line}: ${message}`);
for (const { description, count } of source.warnings()) console.log(`${description}: ${count}`);
const text = source.write();
```

- **The library opens no files.** The app passes the texts and, if the course is spread over a folder, their names from
  that folder, such as `items/unit-1.json`. The functions are `readCourseFolder` in Kotlin and `CourseSource.fromFolder`
  in JavaScript.
- **The names of images and recordings are given from inside `media/`,** like in the course: `map.webp` and not
  `media/map.webp`. With them, the missing ones are reported.
- **A spreadsheet** is read with `readSpreadsheet`, or `CourseSource.fromSpreadsheet`.
- **A course built in code** can be passed directly to `validate`, `findWarnings` and `compareWithPublished` in Kotlin.

## Principles

1. Facts are stored and conclusions are derived.
2. The course is data and never contains code.
3. The engine takes the date, the random seed and the storage from the app that hosts it, so every session can be
   reproduced.
4. Each rule states what supports it: published research or a design choice.
5. Learners are not tracked.

## The name

*Retentiva* is Spanish for retentiveness, the ability to keep what has been learned.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

[Mozilla Public License 2.0](LICENSE). Any app can use the engine, including closed-source ones. Whoever distributes a
modified version of these files shares those files under the same license.
