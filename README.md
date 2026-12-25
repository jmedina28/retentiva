# Retentiva

Retentiva is a study engine. Give it a course and a learner's history, and it decides what to study today, grades each answer and
schedules when every item comes back.

It is a library, not an app. The same engine is designed to run inside an Android app, a Windows program or a web page, without a server, an
account or a network connection.

> **Status:** early development. This repository contains the specification of the engine, not working software. There is no release, and
> interfaces may change without notice.

The specification has five documents: [Architecture](docs/architecture.md), [Learning model](docs/learning-model.md),
[Grading](docs/grading.md), [Course format](docs/course-format.md) and the [evidence behind the rules](docs/evidence.md).

## What it does

- **Any subject.** A course is a set of plain files: readings, items to learn, exercises and the quotation that supports each answer. Law,
  languages, medicine or history use the same format.
- **Scheduling by memory, not by calendar.** Each item returns when the estimated probability of recalling it falls to a target, adjusted to
  how that person learns each section.
- **A daily session that fits.** The learner sets the minutes. Reviews come before new material, and less new material comes in when the
  learner fails more than expected.
- **Fair grading.** A slip such as a typo or a missing accent, another valid answer and a real mistake are different things, and are
  treated differently.
- **The history is kept.** The engine stores what happened, not only its conclusions. Any answer can be undone, any rule can change and the
  schedule can be recomputed from the history.
- **Several devices, no server.** Histories merge by adding what is missing, in any order and as many times as needed.

## Principles

1. Facts are stored and conclusions are derived.
2. The course is data and never contains code.
3. The engine takes the date, the random seed and the storage from the app that hosts it, so every session can be reproduced.
4. Each rule states what supports it: published research or a design choice, which simulation may inform.
5. Learners are not tracked.

## The name

*Retentiva* is Spanish for retentiveness, the ability to keep what has been learned.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

[Mozilla Public License 2.0](LICENSE). Any app can use the engine, including closed-source ones. Whoever distributes a modified version of
these files shares those files under the same license.
