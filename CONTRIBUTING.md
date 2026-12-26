# Contributing

Issues are welcome: a mistake in a document, a source that does not say what we claim, or a case that the design does
not cover. For anything larger than a small fix, please open an issue before sending code.

Contributions are accepted under the [Mozilla Public License 2.0](LICENSE), the license of the project.

## Ground rules

- **English** for code, comments, documents, issues and commit messages.
- **One change per pull request.** The documentation that describes a behavior changes together with it.
- **Every rule states its support.** A new or changed rule cites published research or says that it is a design choice.
  See [Evidence](docs/evidence.md#how-to-read-this-review).
- **Published identifiers are permanent.** Learners' histories point to them, so they are retired, never renamed or
  reused.
- **No personal data** in examples, tests or logs, and no content that cannot be redistributed. Use invented or public
  domain texts.
- **No network access** in the engine, and no new dependency without discussing it first.
- **A failing test is fixed at its cause.** It is not skipped or loosened.

## Working on the code

JDK 21 and Node.js 24 are needed. The build downloads everything else the first time. On Windows, write `.\gradlew`
instead of `./gradlew`.

| Folder | What it holds |
| --- | --- |
| `course/` | The course format: reading, writing and validating courses, and importing spreadsheets. It runs on the JVM and in JavaScript, and opens no files |
| `progress/` | A learner's history: its events, how they are read and written, how histories are merged and how something is undone. It runs on the JVM and in JavaScript, and opens no files. Only on the JVM, it has a function that writes one safely |
| `memory/` | What is known of each item and when it comes back, computed from the history. It runs on the JVM and in JavaScript, and gives the same numbers on both. Its JavaScript library has the three modules |
| `validator/` | The `validate` program |
| `examples/` | A course in one file, a course in a folder and a spreadsheet |
| `tools/` | Programs that check the code itself |

| To | Run |
| --- | --- |
| Run every test, on the JVM and in JavaScript | `./gradlew check` |
| Build the validator | `./gradlew installDist`. It is left in `validator/build/install/validate/bin` |
| Build the JavaScript library | `./gradlew :memory:jsNodeProductionLibraryDistribution`. It is left in `memory/build/dist/js/productionLibrary`, as `retentiva.mjs`. Only to check courses, that of `course` is smaller |
| See whether the tests notice a fault | `node tools/mutate.mjs`, after `./gradlew check`, because it works offline. It breaks the course in about 350 ways, the history in more than 200 and the calendar in more than 160, one at a time. With the name of a module, only that one. It does not cover the `validate` program or what is exported to JavaScript |
| Write the table of accents again | `node tools/accents.mjs`. The identifiers of published sheets depend on it, so what a letter becomes never changes |

- **Test cases are data,** in `src/commonTest/cases` of each module, so that the same ones run on every platform. Add
  new ones there.
- **A new check needs a case and a fault.** Add to `tools/mutate.mjs`, `tools/progress-faults.mjs` or
  `tools/memory-faults.mjs` the fault that removes the check, and see that a test fails with it.
- **The classes in `Course.kt` and `Exercise.kt` are the format.** The validator takes from them which fields exist. A
  change there also changes `docs/course-format.md`, whose examples are checked by the tests.
- **The shapes in `FactShapes.kt` are the progress format.** They say which fields each event has and what each one
  accepts. A change there also changes `docs/progress-format.md`, whose tables and examples are compared with them by
  the tests. Read [How the format grows](docs/progress-format.md#how-the-format-grows) first: files written today
  must stay readable for as long as anyone uses them.
- **The three modules of the library must work on Java 11 and on Android 8.** They are compiled for Java 11, so anything
  newer is an error. What Java 11 has and Android 8 lacks, such as `String.isBlank` of Java or `List.of`, is not
  detected: do not use it.
- **Every platform has to compute the same, to the last digit.** Two devices compare what they compute. Use the `exp`,
  `ln` and `pow` of `Arithmetic.kt` and not those of the platform, and compare or store only whole numbers and texts. A
  test has the digest of thousands of random studies.
- **In JavaScript, a missing argument and `null` are not the same,** and Kotlin puts the default value in place of the
  first. Whatever comes from JavaScript has to become `null` before it is passed on.
- **`gradle-wrapper.jar` has the same files as the official one of Gradle 9.9.4,** packed again without metadata, so its
  checksum is another one. To get the original, run `./gradlew wrapper`.
- **Lines have 120 columns at most,** except in data files and tables. The rest of the style is in `.editorconfig`.

## Commit messages

Start with what changes for whoever uses the engine, in the imperative and in one line. Explain the reason in the body
when it is not obvious.
