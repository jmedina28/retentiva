# Contributing

Issues are welcome: a mistake in a document, a source that does not say what we claim, or a case that the design does not cover. For anything
larger than a small fix, please open an issue before sending code.

Contributions are accepted under the [Mozilla Public License 2.0](LICENSE), the license of the project.

## Ground rules

- **English** for code, comments, documents, issues and commit messages.
- **One change per pull request.** The documentation that describes a behavior changes together with it.
- **Every rule states its support.** A new or changed rule cites published research or says that it is a design choice, which a reproducible
  simulation may inform. See [Evidence](docs/evidence.md#how-to-read-this-review).
- **Published identifiers are permanent.** Learners' histories point to them, so they are retired, never renamed or reused.
- **No personal data** in examples, tests or logs, and no content that cannot be redistributed. Use invented or public domain texts.
- **No network access** in the engine, and no new dependency without discussing it first.
- **A failing test is fixed at its cause.** It is not skipped or loosened.

## Commit messages

Start with what changes for whoever uses the engine, in the imperative and in one line. Explain the reason in the body when it is not obvious.
