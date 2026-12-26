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
| `validator/` | The `validate` program |
| `examples/` | A course in one file, a course in a folder and a spreadsheet |
| `tools/` | Programs that check the code itself |

| To | Run |
| --- | --- |
| Run every test, on the JVM and in JavaScript | `./gradlew check` |
| Build the validator | `./gradlew installDist`. It is left in `validator/build/install/validate/bin` |
| Build the JavaScript library | `./gradlew :course:jsNodeProductionLibraryDistribution`. It is left in `course/build/dist/js/productionLibrary` |
| See whether the tests notice a fault | `node tools/mutate.mjs`, after `./gradlew check`, because it works offline. It breaks the reading and the validation of courses in about 340 ways, one at a time. It does not cover the `validate` program or what is exported to JavaScript |
| Write the table of accents again | `node tools/accents.mjs`. The identifiers of published sheets depend on it, so what a letter becomes never changes |

- **Test cases are data,** in `course/src/commonTest/cases`, so that the same ones run on every platform. Add new ones
  there.
- **A new check needs a case and a fault.** Add to `tools/mutate.mjs` the fault that removes the check, and see that a
  test fails with it.
- **The classes in `Course.kt` and `Exercise.kt` are the format.** The validator takes from them which fields exist. A
  change there also changes `docs/course-format.md`, whose examples are checked by the tests.
- **The `course` module must work on Java 11 and on Android 8.** It is compiled for Java 11, so anything newer is an
  error. What Java 11 has and Android 8 lacks, such as `String.isBlank` of Java or `List.of`, is not detected: do not
  use it.
- **`gradle-wrapper.jar` has the same files as the official one of Gradle 9.9.4,** packed again without metadata, so its
  checksum is another one. To get the original, run `./gradlew wrapper`.
- **Lines have 120 columns at most,** except in data files and tables. The rest of the style is in `.editorconfig`.

## Commit messages

Start with what changes for whoever uses the engine, in the imperative and in one line. Explain the reason in the body
when it is not obvious.
