# Course format

This document is the reference for version 1 of the Retentiva course format. It covers the JSON objects that make up a
course, their fields, the rules that control how the course is studied, how a published course changes over time, and
the checks that a course must pass. It is written for course authors and for developers who produce or read courses.
This document specifies the engine's behavior. It does not state what is implemented; see the status note in the
[README](../README.md).

A course says what there is to know and how to ask about it. It is plain data and contains no code. The engine reads it,
reports everything that is wrong with it, and never modifies it. What a learner does is stored separately, in the
learner's history. This document defines fields and values. How the engine schedules items and grades answers is
described in [Learning model](learning-model.md) and [Grading](grading.md). The *host app* is the app that embeds the
engine.

- [Overview](#overview)
- [A minimal course](#a-minimal-course)
- [A course built on a text](#a-course-built-on-a-text)
- [Conventions](#conventions)
- [Course](#course)
- [Section](#section)
- [Reading](#reading)
- [Item](#item)
- [Exercise](#exercise)
- [Exercise types](#exercise-types)
- [Levels](#levels)
- [Rules](#rules)
- [Mock exams](#mock-exams)
- [Study plan](#study-plan)
- [Evolving a published course](#evolving-a-published-course)
- [Several courses at once](#several-courses-at-once)
- [Validation](#validation)
- [File layout](#file-layout)

## Overview

```mermaid
flowchart LR
    C["<b>Course</b><br>its identity, its license<br>and its rules"] --> S["<b>Section</b><br>Article I"]
    S --> R["<b>Reading</b><br>Section 1"]
    S --> I["<b>Item</b><br>who holds the<br>legislative power"]
    R -. "source of" .-> I
    I --> E1["<b>Exercise</b><br>choice"]
    I --> E2["<b>Exercise</b><br>gap-fill"]
```

| Object | What it is | Needed |
| --- | --- | --- |
| **Course** | The whole: its identity, its license, its rules and its contents | Yes |
| **Section** | A part of the course that can have its own rules: vocabulary, verbs, a chapter of a law. The engine estimates one [personal factor](learning-model.md#personalization) per section | No. Without sections, the course is one single part |
| **Reading** | Something to read, listen to or look at in one go, divided into passages | No |
| **Item** | The smallest thing that is learned and reviewed. Memory is tracked per item | Yes |
| **Exercise** | One way of asking about an item. Varied exercises are better than repeated ones | At least one per item |

Three principles shape the format:

- **One item, one answer.** If two questions ask for different answers, they belong to two items. Learners tend to
  retain what they are asked and little else, so each fact needs an item of its own. See [Evidence](evidence.md).
- **Identifiers are permanent.** A learner's history points to items and exercises by identifier. A published identifier
  is never renumbered or reused. See [Evolving a published course](#evolving-a-published-course).
- **Unknown fields are errors.** A misspelled field name is reported instead of being silently ignored. Data that only a
  host app understands goes in [`extra`](#the-extra-field).

## A minimal course

Two French words for English speakers. This is a complete course. It has every field that the format requires, including
those needed for publication.

```json
{
  "format": 1,
  "id": "french-bakery",
  "name": "French at the bakery",
  "language": "en",
  "teaches": "fr",
  "version": "2027-01-15",
  "license": "CC0-1.0",
  "attribution": "Words and sentences written for this example.",
  "items": [
    { "id": "le-pain", "introduction": { "text": "le pain", "translation": "bread", "example": "Le pain est encore chaud." } },
    { "id": "la-farine", "introduction": { "text": "la farine", "translation": "flour" } }
  ],
  "exercises": [
    { "id": "le-pain-1", "item": "le-pain", "type": "short-answer", "level": "recall", "prompt": "bread", "answers": ["le pain"] },
    { "id": "la-farine-1", "item": "la-farine", "type": "short-answer", "level": "recall", "prompt": "flour", "answers": ["la farine"] }
  ]
}
```

Each word is an item. Its `introduction` is what the learner sees the first time, before any question. Its exercise asks
for the word in French.

## A course built on a text

When the material is a text that must be known, such as a law, the text itself goes in the course as readings. Items
point to the passages they come from, and exercises quote the words that prove the answer. With the rule
`"citations": "required"`, an exercise without a quotation is an error.

This is also a complete course. Its text is taken from Article I of the Constitution of the United States, which is in
the public domain.

```json
{
  "format": 1,
  "id": "us-constitution-sample",
  "name": "U.S. Constitution, Article I (sample)",
  "language": "en",
  "version": "2027-01-15",
  "license": "Constitutional text: public domain. Questions: CC0-1.0",
  "attribution": "Text: U.S. National Archives, https://www.archives.gov/founding-docs/constitution-transcript",
  "rules": { "citations": "required" },
  "sections": [
    { "id": "article-1", "name": "Article I. The legislative branch" }
  ],
  "readings": [
    {
      "id": "a1.s1",
      "section": "article-1",
      "title": "Legislative powers",
      "reference": "U.S. Const. art. I, § 1",
      "passages": [
        {
          "id": "c1",
          "text": "All legislative Powers herein granted shall be vested in a Congress of the United States, which shall consist of a Senate and House of Representatives."
        }
      ]
    },
    {
      "id": "a1.s2",
      "section": "article-1",
      "title": "The House of Representatives",
      "reference": "U.S. Const. art. I, § 2",
      "passages": [
        {
          "id": "c2",
          "text": "No Person shall be a Representative who shall not have attained to the Age of twenty five Years, and been seven Years a Citizen of the United States, and who shall not, when elected, be an Inhabitant of that State in which he shall be chosen."
        },
        {
          "id": "c5",
          "text": "The House of Representatives shall chuse their Speaker and other Officers; and shall have the sole Power of Impeachment."
        }
      ]
    }
  ],
  "items": [
    { "id": "a1.s1.vesting", "section": "article-1", "reading": "a1.s1", "passages": ["c1"], "priority": 3, "objective": "Congress holds the legislative power" },
    { "id": "a1.s2.age", "section": "article-1", "reading": "a1.s2", "passages": ["c2"], "group": "representative-requirements", "objective": "A Representative must be at least 25" }
  ],
  "exercises": [
    {
      "id": "a1.s1.vesting-1",
      "item": "a1.s1.vesting",
      "type": "choice",
      "level": "recognize",
      "prompt": "In whom does Article I vest the legislative powers that it grants?",
      "options": ["Congress", "The President", "The Supreme Court", "The States"],
      "correct": 0,
      "citations": [
        { "reading": "a1.s1", "passage": "c1", "text": "All legislative Powers herein granted shall be vested in a Congress of the United States", "keywords": ["Congress"] }
      ]
    },
    {
      "id": "a1.s1.vesting-2",
      "item": "a1.s1.vesting",
      "type": "gap-fill",
      "level": "complete",
      "prompt": "Complete the clause",
      "text": "All legislative Powers herein granted shall be vested in a [[1]] of the United States",
      "gaps": [["Congress"]],
      "citations": [
        { "reading": "a1.s1", "passage": "c1", "text": "shall be vested in a Congress of the United States" }
      ]
    },
    {
      "id": "a1.s2.age-1",
      "item": "a1.s2.age",
      "type": "gap-fill",
      "level": "complete",
      "prompt": "Complete the requirement for a Representative",
      "text": "attained to the Age of [[1]] Years",
      "gaps": [["twenty five", "25"]],
      "citations": [
        { "reading": "a1.s2", "passage": "c2", "text": "attained to the Age of twenty five Years" }
      ]
    }
  ]
}
```

The remaining examples in this document are fragments. Unless the text says otherwise, they extend one of these two
courses, and some refer to items or sections that are not shown.

## Conventions

**Types.** `string`, `number`, `boolean`, `object` and `array` are the JSON types. A quoted value such as `"recall"` is
one of a closed list, and any other value is an error. `any` means that the format does not fix the shape and that the
validator accepts any JSON value. Positions, counts, priorities and numbers of days or minutes are whole numbers.

**Names.** Fields are written in camelCase and enumerated values in kebab-case.

**Identifiers.** An identifier is any string that is not empty or blank. It must be unique among the objects of its
kind: two items cannot share one, but an item and a reading can. A passage identifier only needs to be unique within its
reading.

**Versions.** Write them as a date, `YYYY-MM-DD`. Versions are compared as text, and only this form sorts in date order.
The version of a reading can also be a year, or a year and a month, such as the edition of a book. The same applies to
the `version` of a citation and of a change, which refer to it. The `date` of a passage or of a step is shown as it is
written, and can be any text.

**Positions.** Fields such as `correct` and the `citation` of an option hold a position in another list, counting from
0. The gaps of a text are the exception: they are numbered from 1, as in `[[1]]`.

**Formatted text.** Passages accept bold, italics, lists, tables and formulas, written in Markdown. HTML is not
supported.

### The `extra` field

`extra` holds data that only a host app understands. The engine stores it, returns it and never reads it. It can contain
any JSON value. These objects accept it: course, section, reading, passage, notice, example (when written as an object),
media, item, exercise, question of a set, citation, change, and the passages of a change. In any other object, `extra`
is an unknown field, so the data goes in the `extra` of the exercise, item or course that contains it.

## Course

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `format` | `1` | Yes | Version of this format |
| `id` | string | Yes | Identifier of the course |
| `name` | string, not blank | Yes | Name shown to the learner |
| `language` | string | To publish | Language in which the course is written, such as `en` |
| `teaches` | string | No | Language that the course teaches, if it teaches one |
| `version` | string | To publish, or with a [revision](#changes) | Publication date. It is stored with every answer |
| `license` | string | To publish | What others may do with the course |
| `attribution` | string | To publish | Who wrote it and where its texts come from |
| `rules` | [rules](#rules) | No | Rules for the whole course |
| `sections` | array of [sections](#section) | No | Parts of the course |
| `readings` | array of [readings](#reading) | No | Texts, audio and images to study |
| `items` | array of [items](#item) | Yes | What there is to learn |
| `exercises` | array of [exercises](#exercise), not empty | Yes | How it is asked |
| `changes` | array of [changes](#changes) | No | What changed in the text of the readings |
| `mockExams` | array of [mock exams](#mock-exams) | No | Exams that the learner can take |
| `studyPlan` | [study plan](#study-plan) | No | Activities and phases that the course suggests |
| `extra` | any | No | See [The `extra` field](#the-extra-field) |

"To publish" means that the field is optional while a course is private or in progress, and required when it is checked
for publication.

## Section

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | string | Yes | Identifier |
| `name` | string | Yes | Name shown to the learner |
| `parent` | string | No | Section that contains this one |
| `rules` | [rules](#rules) | No | Only the rules that differ from those of the containing section or the course |
| `extra` | any | No | Data for the host app |

Sections form a tree. An item takes its rules from its own section, then from the sections that contain it, and finally
from the course.

## Reading

A reading is what the learner reads, hears or looks at in one go: an article of a law, a dialogue, a map.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | string | Yes | Identifier |
| `title` | string | Yes | Title |
| `passages` | array of [passages](#passage) | Yes | The pieces that items and citations point to |
| `section` | string | No | Section to which it belongs |
| `reference` | string | No | How it is formally cited, such as `U.S. Const. art. I, § 1` |
| `context` | string | No | The situation, if it is needed to understand the text |
| `translation` | string | No | Translation of the title |
| `priority` | number | No | Same scale as in an [item](#item), plus `0`: the text is only read, and nothing is asked about it |
| `version` | string | No | Date of this text, such as the day of the last amendment, or the year of a book |
| `validFor` | string | No | Period that it describes, in historical material |
| `maxPlays` | number, at least 1 | No | How many times it can be played, if it is audio |
| `media` | array of [media](#media) | No | Images and audio |
| `notices` | array of [notices](#notice) | No | What the learner should know about the text itself |
| `extra` | any | No | Data for the host app |

```json
{
  "id": "a1.s3",
  "section": "article-1",
  "title": "The Senate",
  "reference": "U.S. Const. art. I, § 3",
  "passages": [
    {
      "id": "c1",
      "text": "The Senate of the United States shall be composed of two Senators from each State, chosen by the Legislature thereof, for six Years; and each Senator shall have one Vote."
    },
    {
      "id": "c6",
      "text": "The Senate shall have the sole Power to try all Impeachments. When sitting for that Purpose, they shall be on Oath or Affirmation. When the President of the United States is tried, the Chief Justice shall preside: And no Person shall be convicted without the Concurrence of two thirds of the Members present."
    }
  ],
  "notices": [
    { "kind": "amended", "text": "The Seventeenth Amendment gave the election of Senators to the people of each State.", "passages": ["c1"] }
  ]
}
```

### Passage

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | string | Yes | Identifier, unique within the reading |
| `text` | string | Yes | The text. Citations are checked against it |
| `title` | string | No | Heading of the passage, or who is speaking |
| `kind` | string | No | What sort of passage it is, such as `footnote`. The host app decides how to show each kind |
| `indent` | number | No | Nesting depth, for a paragraph inside another |
| `date` | string | No | Date of the passage |
| `translation` | string | No | Translation of the text |
| `speech` | [speech](#speech) | No | The passage is spoken by the device |
| `show` | `"before"`, `"during"`, `"after"` | No | When it is visible with respect to the questions. `before` is the default. `during` keeps the text in view, as in reading comprehension. `after` reveals it at the end, as in listening comprehension |
| `examples` | array of examples, not empty | No | Sentences that illustrate the passage. Each one is a string or `{ "text", "translation", "extra" }`, where only `text` is required |
| `remark` | string | No | A point that is easy to miss |
| `extra` | any | No | Data for the host app |

### Notice

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `kind` | string | Yes | What sort of notice it is, such as `amended` or `repealed` |
| `text` | string | Yes | What it says |
| `passages` | array of strings | No | Passages that it affects. Without it, the notice applies to the whole reading |
| `extra` | any | No | Data for the host app |

### Speech

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `language` | string | Yes | Language of the voice |
| `text` | string | No | What is spoken. Leave it out in a passage to speak the text of the passage |

### Media

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `file` | string | Yes | File name, or its path inside `media/`, such as `maps/europe.webp`. The host app resolves it to an image or a recording. Files that end in `avif`, `bmp`, `gif`, `heic`, `jpg`, `jpeg`, `png`, `svg`, `tif`, `tiff` or `webp` are images |
| `description` | string | Images, to publish | What the image shows, for learners who cannot see it |
| `extra` | any | No | Data for the host app |

## Item

An item is the smallest thing that is learned and reviewed. The engine keeps one memory state per item, whatever the
number of exercises.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | string | Yes | Identifier. The learner's progress is tied to it |
| `section` | string | No | Section to which it belongs. It sets the rules of the item. That of its `reading` is not taken instead: without this field, the item is in no section |
| `alsoIn` | array of strings | No | Other sections in which it appears. A word listed under "Home" and "City" is still learned once |
| `reading` | string | No | Reading from which it comes |
| `passages` | array of strings | No | Passages of that reading. A [revision](#changes) of any of them affects the item. Without it, or with an empty list, the item comes from the whole reading |
| `objective` | string | No | What the learner must know, in one line. It is meant for whoever writes the exercises |
| `priority` | number | No | `3` essential, `2` normal (the default), `1` a detail |
| `group` | string | No | Items with the same group give each other away: the two directions of a word, two facts from one sentence. They are not asked one right after the other |
| `introduction` | [introduction](#introduction) | No | What is shown the first time, if there is no reading |
| `tags` | array of strings | No | Labels for searching and for choosing what to practice |
| `retired` | boolean | No | The item is no longer asked |
| `replacedBy` | array of strings | No | Items that now cover what this one covered |
| `extra` | any | No | Data for the host app |

An item can move to another section without losing any progress, because the history refers to the item and not to its
section.

### Introduction

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `text` | string | Yes | What is being taught |
| `translation` | string | No | Its translation |
| `example` | string or object | No | An example, written like those of a [passage](#passage) |
| `remark` | string | No | A point that is easy to miss |
| `media` | array of [media](#media) | No | Images and audio |

## Exercise

These fields are common to all exercises. Each [type](#exercise-types) adds its own.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | string | Yes | Identifier |
| `item` | string | Yes | Item that it asks about |
| `type` | string | Yes | One of the [exercise types](#exercise-types) |
| `level` | `"recognize"`, `"complete"`, `"recall"`, `"apply"` | Yes | How demanding it is. See [Levels](#levels) |
| `prompt` | string, not blank | Yes | The question or the instruction |
| `translation` | string | No | Translation of the prompt |
| `context` | string | No | A case or a situation to read before the question |
| `explanation` | string | No | Shown with the correction |
| `citations` | array of [citations](#citation) | If the rules say so | The literal text that supports the answer |
| `speech` | [speech](#speech) | No | Spoken by the device. This is what a dictation plays |
| `media` | array of [media](#media) | No | Images and audio |
| `answerMedia` | array of [media](#media) | No | Images and audio of the answer. Shown with the correction, and not before |
| `validFor` | string | No | Period for which the answer holds, if it changes over time |
| `availableFrom` | `"mastered"` | No | The exercise is not used until its item is [mastered](learning-model.md#mastery-and-exercise-levels). Give the item other exercises too, or it cannot reach that point |
| `afterPassage` | string | No | The first time, the question appears in the middle of the reading, right after this passage. The reading is the one named by the exercise or, failing that, by its item |
| `retired` | boolean | No | The exercise is no longer asked |
| `authoring` | any | No | Who wrote it, when, and when it was last checked. The engine does not read it |
| `extra` | any | No | Data for the host app |

### Citation

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `reading` | string | Yes | Reading that is quoted |
| `passage` | string | Yes | Passage of that reading |
| `text` | string | Yes | The quotation. It must appear in the passage character by character, including capitals, spaces and Markdown marks |
| `keywords` | array of strings | No | The words that give the answer, for highlighting. They must appear in `text` |
| `role` | `"supports"`, `"refutes"`, `"context"` | No | Whether it supports the answer, shows that an option is false, or only provides context |
| `version` | string | No | Version of the reading against which it was checked |
| `extra` | any | No | Data for the host app |

Options, pairs, entries, steps and confusable values can have a `citation` of their own. It is a number: the position in
the `citations` list of the exercise, counting from 0.

## Exercise types

| Type | What the learner does |
| --- | --- |
| [`choice`](#choice) | Picks one option, or several |
| [`true-false`](#true-false) | Says whether a statement is true |
| [`gap-fill`](#gap-fill) | Fills in what is missing from a text |
| [`short-answer`](#short-answer) | Writes the answer |
| [`spot-error`](#spot-error) | Finds the word that was changed |
| [`match`](#match) | Joins pairs, or sorts entries into categories |
| [`order`](#order) | Puts steps or dates in order |
| [`self-assessed`](#self-assessed) | Answers aloud or mentally, sees the answer and judges the attempt |
| [`question-set`](#question-set) | Answers several questions about one text |
| [`external`](#external) | Does something that the engine does not grade |
| [`generated`](#generated) | Answers a question created on the spot |

[Grading](grading.md) describes how each answer is graded, including answers with
[several parts](grading.md#exercises-with-several-parts).

### `choice`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `options` | array, at least two | Yes | Each option is a string or an object with the fields below. No two have the same text |
| `correct` | number | Exactly one of the two | Position of the correct option. The first one is `0` |
| `correctOptions` | array of numbers | Exactly one of the two | Positions of the correct options, if there are several. The first one is `0` |
| `keepOrder` | boolean | No | Whether the options must be shown in the order in which they are written. See below |

| Field of an option | Type | Required | Meaning |
| --- | --- | --- | --- |
| `text` | string, not blank | Yes | The option |
| `rationale` | string | No | Why it is right or wrong. Shown with the correction |
| `citation` | number | No | Position of its citation |
| `translation` | string | No | Translation of the option |

**Options are shown in random order.** Otherwise their position would give the answer away: many authors write the
correct one first. `correct` and `correctOptions` always refer to the order in the file. If the order matters, as in a
list of years or with an option such as "All of the above", set `"keepOrder": true`.

```json
{
  "id": "a1.s2.speaker-1",
  "item": "a1.s2.speaker",
  "type": "choice",
  "level": "recognize",
  "prompt": "Who chooses the Speaker of the House of Representatives?",
  "options": [
    { "text": "The House itself", "citation": 0 },
    { "text": "The President", "rationale": "Article I gives the President no part in this choice." },
    { "text": "The Senate", "rationale": "The Senate chooses its own officers, not those of the House." }
  ],
  "correct": 0,
  "citations": [
    { "reading": "a1.s2", "passage": "c5", "text": "The House of Representatives shall chuse their Speaker and other Officers", "role": "supports" }
  ]
}
```

### `true-false`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `statement` | string, not blank | Yes | The statement to judge |
| `isTrue` | boolean | Yes | Whether it is true |
| `wrongWords` | string | No | If it is false, the words that make it false. They must appear in `statement` |
| `correctWords` | string | No | If it is false, the words that should be in their place |

```json
{
  "id": "a1.s2.impeachment-1",
  "item": "a1.s2.impeachment",
  "type": "true-false",
  "level": "recognize",
  "prompt": "True or false?",
  "statement": "The Senate has the sole power of impeachment.",
  "isTrue": false,
  "wrongWords": "The Senate",
  "correctWords": "The House of Representatives",
  "citations": [
    { "reading": "a1.s2", "passage": "c5", "text": "The House of Representatives shall chuse their Speaker and other Officers; and shall have the sole Power of Impeachment." }
  ]
}
```

### `gap-fill`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `text` | string | Yes | The text, with a mark for each gap: `[[1]]`, `[[2]]` and so on |
| `gaps` | array of arrays of strings, none empty | Yes | Accepted answers for each gap, in order |
| `distractors` | array of strings | No | Wrong words offered together with the right ones, if the learner taps words instead of typing. No gap can accept them |
| `gapOptions` | array of arrays of strings, none empty | No | The options for each gap, in order, if each gap has its own. The options of a gap must include one of its accepted answers |
| `given` | string | No | What the learner receives to build the word, such as its root |
| `nearMisses` | array of strings | No | Responses that come close and are graded `partial`. They apply to every gap |

Gaps that the learner types are graded like a `word` in [Written answers](grading.md#written-answers). Gaps filled from
`distractors` or `gapOptions` must match an accepted answer exactly.

```json
{
  "id": "lentement-1",
  "item": "lentement",
  "type": "gap-fill",
  "level": "complete",
  "prompt": "Complete the sentence with the adverb formed from the adjective",
  "translation": "The dough rises slowly.",
  "text": "La pâte lève [[1]].",
  "gaps": [["lentement"]],
  "given": "lent"
}
```

### `short-answer`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `answers` | array of strings, not empty | Yes | Accepted answers. The first one is shown as the solution |
| `answerKind` | `"word"`, `"sentence"`, `"dictation"`, `"number"`, `"exact"` | No | What kind of answer it is, which decides how strictly it is graded. `word` is the default. Use `exact` for abbreviations, codes, formulas and names of drugs, where one letter makes another answer. See [Written answers](grading.md#written-answers) |
| `validButNotAsked` | array of strings | No | Correct answers that are not the one being practiced. They are graded [`not-asked`](grading.md#result-values) |
| `trains` | string | No | What the exercise trains specifically. `"accents"` is the only value with an effect: a wrong accent is a wrong answer |
| `unit` | string | No | Unit of a number, such as `years`. The learner can write it or leave it out. It is only used if `answerKind` is `number`. With `number`, write only the number in `answers` |
| `confusables` | array of objects | No | Values that are easily confused with the answer |

| Field of a confusable | Type | Required | Meaning |
| --- | --- | --- | --- |
| `value` | string | Yes | The other value |
| `meaning` | string | Yes | What that value is |
| `citation` | number | No | Position of its citation |

**List what is easily confused.** Two technical words can be one letter apart, such as *sulfate* and *sulfite*, and look
like a [typing error](grading.md#typing-errors). In `confusables`, it is a mistake, and the learner can read what the
other one means. It is worth doing with months, points of the compass and numbers in words.

A [language plug-in](grading.md#languages-as-plug-ins) grades `sentence` and `dictation` entirely, so a `grader`
[rule](#rules) must apply to exercises of those kinds.

```json
{
  "id": "a1.s2.citizenship-1",
  "item": "a1.s2.citizenship",
  "type": "short-answer",
  "level": "recall",
  "prompt": "For how long must a Representative have been a citizen?",
  "answerKind": "number",
  "answers": ["7", "seven"],
  "unit": "years",
  "confusables": [
    { "value": "9", "meaning": "Years of citizenship required of a Senator" }
  ],
  "citations": [
    { "reading": "a1.s2", "passage": "c2", "text": "been seven Years a Citizen of the United States" }
  ]
}
```

### `spot-error`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `text` | string | Yes | The text, with one word changed |
| `wrongWord` | string | Yes | The changed word, or several in a row. It must be in `text` only once, as whole words. If the same word is there twice, add the one before it or after it |
| `correctWord` | string | Yes | The original word |

```json
{
  "id": "a1.s2.citizenship-2",
  "item": "a1.s2.citizenship",
  "type": "spot-error",
  "level": "recognize",
  "prompt": "One word is not in the original. Which one?",
  "text": "and been nine Years a Citizen of the United States",
  "wrongWord": "nine",
  "correctWord": "seven",
  "citations": [
    { "reading": "a1.s2", "passage": "c2", "text": "and been seven Years a Citizen of the United States" }
  ]
}
```

### `match`

It has two forms: `pairs`, or `categories` with `entries`. An exercise uses only one of them.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `pairs` | array of objects, not empty | In the first form | Each pair has a `left` (string), a `right` (string) and, optionally, a `citation` (number) |
| `categories` | array of strings | In the second form | Names of the categories |
| `entries` | array of objects, not empty | In the second form | Each entry has a `text` (string), a `category` (number, its position in `categories`: the first one is `0`) and, optionally, a `citation` (number) |

```json
{
  "id": "impeachment-roles-1",
  "item": "impeachment-roles",
  "type": "match",
  "level": "recognize",
  "prompt": "Match each role in an impeachment with who holds it",
  "pairs": [
    { "left": "Impeaches", "right": "The House of Representatives", "citation": 0 },
    { "left": "Tries the impeachment", "right": "The Senate", "citation": 1 },
    { "left": "Presides when the President is tried", "right": "The Chief Justice", "citation": 2 }
  ],
  "citations": [
    { "reading": "a1.s2", "passage": "c5", "text": "The House of Representatives shall chuse their Speaker and other Officers; and shall have the sole Power of Impeachment." },
    { "reading": "a1.s3", "passage": "c6", "text": "The Senate shall have the sole Power to try all Impeachments" },
    { "reading": "a1.s3", "passage": "c6", "text": "When the President of the United States is tried, the Chief Justice shall preside" }
  ]
}
```

```json
{
  "id": "bakery-genders-1",
  "item": "bakery-genders",
  "type": "match",
  "level": "recognize",
  "prompt": "Sort the nouns by gender",
  "categories": ["Masculine", "Feminine"],
  "entries": [
    { "text": "pain", "category": 0 },
    { "text": "farine", "category": 1 },
    { "text": "croissant", "category": 0 },
    { "text": "baguette", "category": 1 }
  ]
}
```

### `order`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `steps` | array, at least two | Yes | The steps, in the correct order. Each one is a string, or an object with a `text` (string) and, optionally, a `date` (string) and a `citation` (number) |
| `criterion` | string | No | What puts them in order, such as "From earliest to latest" |

This example belongs to a course in which `citations` is `optional`, because its events are not in the sample readings:

```json
{
  "id": "constitution-timeline-1",
  "item": "constitution-timeline",
  "type": "order",
  "level": "apply",
  "prompt": "Put these events in order",
  "criterion": "From earliest to latest",
  "steps": [
    { "text": "The Constitution is signed in Philadelphia", "date": "1787-09-17" },
    { "text": "New Hampshire becomes the ninth State to ratify it", "date": "1788-06-21" },
    { "text": "The First Congress convenes", "date": "1789-03-04" }
  ]
}
```

### `self-assessed`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `answer` | string | If there are no citations or `answerMedia` | The answer to compare with. Without it, the answer is the citation, and whatever `answerMedia` shows |
| `verbatim` | boolean | No | The answer must be known word for word |

```json
{
  "id": "a1.s1.text-1",
  "item": "a1.s1.text",
  "type": "self-assessed",
  "level": "recall",
  "prompt": "Recite Article I, Section 1",
  "verbatim": true,
  "citations": [
    {
      "reading": "a1.s1",
      "passage": "c1",
      "text": "All legislative Powers herein granted shall be vested in a Congress of the United States, which shall consist of a Senate and House of Representatives."
    }
  ]
}
```

### `question-set`

Several questions about the same text, answered in one go. The set counts as **a single answer** to its item. See
[Question sets](grading.md#question-sets).

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `reading` | string | Yes | Identifier of the [reading](#reading) that the questions are about. A case is a reading too, and goes in `readings` |
| `questions` | array, not empty | Yes | The questions. See below |
| `passMark` | number | Yes | How many questions must be right for the answer to be `correct`. From 1 to the number of questions |
| `nearPassMark` | number, at least 1 | No | How many questions must be right for the answer to be `partial`. It cannot exceed `passMark`. With fewer, the answer is `incorrect` |

A question has the fields of an [exercise](#exercise) and those of its type, with two differences. It has no `item`,
`level`, `availableFrom`, `afterPassage` or `retired`, because the set is answered in one go and those are fields of the
set. And it can have `marks`, a number that says how much it is worth in an exam where questions are not all worth the
same. Its `id` must be unique within the set. It must be possible to count it as right or wrong, so its type cannot be
`question-set` or `external`.

The text is hidden while the learner answers. To keep it in view, as in a clinical case or in reading comprehension,
write `"show": "during"` in its [passages](#passage).

The next example is a listening exercise. The first object is the reading. Its text is spoken, and shown only at the
end:

```json
{
  "id": "bakery-dialogue",
  "title": "À la boulangerie",
  "translation": "At the bakery",
  "context": "A customer is talking to the baker.",
  "maxPlays": 2,
  "passages": [
    {
      "id": "1",
      "text": "Bonjour ! Je voudrais deux baguettes et un croissant, s'il vous plaît.",
      "translation": "Hello! I would like two baguettes and a croissant, please.",
      "speech": { "language": "fr" },
      "show": "after"
    }
  ]
}
```

```json
{
  "id": "bakery-dialogue-1",
  "item": "bakery-dialogue",
  "type": "question-set",
  "level": "apply",
  "prompt": "Listen and answer",
  "reading": "bakery-dialogue",
  "passMark": 2,
  "questions": [
    { "id": "q1", "type": "choice", "prompt": "How many baguettes does the customer want?", "options": ["One", "Two", "Three"], "correct": 1 },
    { "id": "q2", "type": "true-false", "prompt": "True or false?", "statement": "The customer also wants a croissant.", "isTrue": true },
    { "id": "q3", "type": "short-answer", "prompt": "Which three words mean \"please\"?", "answers": ["s'il vous plaît"] }
  ]
}
```

### `external`

Something that the learner does and the engine does not grade, such as writing an essay or holding a conversation. The
engine only records that it was done and how long it took.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `kind` | string | Yes | What it is, such as `essay` or `conversation`. The host app decides what to do with each kind |
| `reading` | string | No | Text on which it is based |
| `minutes` | number | No | How long it is expected to take |

```json
{
  "id": "bakery-letter-1",
  "item": "bakery-letter",
  "type": "external",
  "level": "apply",
  "prompt": "Write a short letter to order bread for a party of twenty",
  "kind": "essay",
  "minutes": 20
}
```

### `generated`

Some exercises are not worth writing one by one: the forms of a verb, an operation with random numbers. A generator
creates them on the spot. The course says what to generate, and the host app supplies the generator. The answer is
stored together with what the question was generated from, so that it can be shown again.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `generator` | string | Yes | Name of the generator |
| `parameters` | any | Yes | What it receives. Each generator defines its own parameters |

```json
{
  "id": "vendre-future-1",
  "item": "vendre-future",
  "type": "generated",
  "level": "recall",
  "prompt": "Conjugate",
  "generator": "conjugation",
  "parameters": { "verb": "vendre", "tense": "future" }
}
```

## Levels

`level` says how demanding an exercise is. From least to most demanding:

| Level | What the learner does |
| --- | --- |
| `recognize` | Identifies the answer among what is shown |
| `complete` | Fills in what is missing |
| `recall` | Produces the answer from memory |
| `apply` | Uses what was learned, for example in a case or a task |

The engine chooses the level from how long the item is remembered.
[Mastery and exercise levels](learning-model.md#mastery-and-exercise-levels) gives the thresholds and defines when an
item is mastered.

## Rules

Rules hold what differs from one subject to another. They are set for the whole course, and each section can change its
own. A rule that a section does not mention is taken from the section that contains it, and finally from the course.

```json
{
  "rules": { "introduceFirst": true, "retryPartialNextDay": true, "grader": "fr" },
  "sections": [
    { "id": "words", "name": "Vocabulary" },
    { "id": "words-food", "name": "Food", "parent": "words" },
    { "id": "grammar", "name": "Grammar", "rules": { "schedule": [2, 10, 45], "afterLastStep": "stop", "introduceFirst": false } }
  ]
}
```

| Rule | Type | Default | What it decides |
| --- | --- | --- | --- |
| `citations` | `"optional"`, `"required"` | `"optional"` | Whether every exercise must quote its source. In a `question-set`, every question must |
| `introduceFirst` | boolean | `true` | Whether the item's introduction is shown before its first question. An item with a reading is introduced by the reading, whatever this rule says |
| `retryPartialNextDay` | boolean | `false` | Whether a `partial` answer brings the item back the next day, instead of when the schedule says |
| `targetRetention` | number, at least 0.5 and below 1 | `0.85` | [Probability of recall](learning-model.md#target-retention) at which an item returns. A course can propose any value from 0.5 up to, but not including, 1. A learner who changes it chooses between 0.80 and 0.95 |
| `schedule` | `"adaptive"`, or an array of positive whole numbers, not empty, each greater than the one before | `"adaptive"` | Whether the memory model sets the dates, or a [fixed list of steps](learning-model.md#fixed-schedules) in days |
| `afterLastStep` | `"repeat"`, `"stop"` | `"repeat"` | In a fixed schedule, whether an item keeps returning at the last step or stops returning |
| `maxIntervalDays` | number, at least 1 | 36,500 (about 100 years) | The longest interval between two reviews. It does not apply to a fixed schedule |
| `grader` | string | None | Name of the [language plug-in](grading.md#languages-as-plug-ins) for written answers, supplied by the host app, such as `fr`. Without one, only the checks common to all languages apply |

`targetRetention` is a probability, not a percentage: 85% is written `0.85`.

The steps of a fixed schedule are not exact by default. `balanceWorkload` also moves those of 10 days or more, by up
to a tenth, unless it is `false`.

### Advanced rules

The defaults suit most courses. Change these rules only to control the scheduler in detail.

| Rule | Type | Default | What it decides |
| --- | --- | --- | --- |
| `balanceWorkload` | boolean | `true` | Whether each review goes to the [least busy day](learning-model.md#workload-balancing) among those that are almost equally good. It also applies to fixed schedules |
| `personalize` | boolean | `true` | Whether the learner's [personal factor](learning-model.md#personalization) is applied to stability |
| `onTargetIncrease` | `"keep-dates"`, `"reschedule"` | `"keep-dates"` | Whether raising the target retention moves the reviews that already have a date. [Lowering it](learning-model.md#target-retention) always does |
| `sameDayRepeat` | `"failures-only"`, `"count"`, `"ignore"` | `"failures-only"` | Which [later answers on the same study day](learning-model.md#several-answers-on-the-same-day) have an effect. `failures-only`: only failures, which bring the item back the next day. `count`: all, like any other answer. `ignore`: none |
| `optionalPractice` | `"count"`, `"failures-only"` | `"count"` | Whether an answer in a session of [optional practice](learning-model.md#session-flow) counts in full, or only when it goes wrong |
| `struggling` | `{ "failures", "days" }`, both numbers and both required | Off | Brings back earlier the [items that fail often](learning-model.md#items-that-keep-failing). `failures` is the minimum number of failures for an item to qualify, and `days` is the longest that it then stays away |

[Learning model](learning-model.md) explains what these rules mean for the learner.

## Mock exams

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | string | Yes | Identifier |
| `name` | string | Yes | Name shown to the learner |
| `from` | array of objects | Yes | Where the questions come from. Each part has a `section` (string), with the sections inside it, and a `count` (number), both required |
| `minutes` | number | No | Time limit |
| `marks` | object | No | What each answer is worth: `correct`, `wrong` and `blank`, three numbers, all required |
| `passMark` | number | No | Marks needed to pass |
| `feedback` | `"at-end"`, `"immediate"` | No | When corrections are shown. `at-end` is the default |

```json
{
  "id": "legislative-exam",
  "name": "The legislative branch, 40 questions",
  "from": [
    { "section": "article-1", "count": 30 },
    { "section": "amendments", "count": 10 }
  ],
  "minutes": 60,
  "marks": { "correct": 1, "wrong": -0.25, "blank": 0 },
  "passMark": 24,
  "feedback": "at-end"
}
```

Answers in a mock exam count toward memory like any other. How the questions are chosen and how the mark is computed is
in [Mock exams](plan-and-session.md#mock-exams) of *The plan and the session*.

## Study plan

A course can suggest what else to do besides reviewing, and how that changes as an exam gets closer.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `activities` | array of activities | No | What there is to do |
| `phases` | array of phases | No | What changes as the exam approaches |

| Field of an activity | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | string | Yes | Identifier |
| `action` | `"review"`, `"learn"`, `"practice"`, `"external"` | Yes | Review what is due, learn new items, practice by choice, or do something that the engine does not grade |
| `from` | array of strings | No | Sections to which it is limited, with the sections inside them |
| `count` | number | No | How many exercises |
| `minutes` | number | No | How long it takes |
| `perWeek` | number | No | How many times a week. Without it, every day. With `0` it is not done, for example until a phase starts it. A `review` cannot have `0` |
| `fixed` | boolean | No | Its time is reserved even when reviews are overdue |

| Field of a phase | Type | Required | Meaning |
| --- | --- | --- | --- |
| `name` | string | Yes | Name shown to the learner |
| `weeksBefore` | number | Yes | How many weeks before the exam it starts |
| `overrides` | object | Yes | For each activity that changes, its identifier and the fields that take a new value. They are those of an activity, except `id` |

```json
{
  "activities": [
    { "id": "reviews", "action": "review" },
    { "id": "new-words", "action": "learn", "from": ["words"] },
    { "id": "dictations", "action": "practice", "from": ["dictation"], "count": 8, "perWeek": 2 },
    { "id": "letter", "action": "external", "minutes": 20, "perWeek": 1, "fixed": true }
  ],
  "phases": [
    { "name": "Final stretch", "weeksBefore": 6, "overrides": { "letter": { "perWeek": 2 } } }
  ]
}
```

- **The course suggests and the learner decides.** Minutes per day, the exam date, days off and any change to the plan
  are settings of the learner. This is why phases count back from the exam and contain no dates.
- **Fixed activities keep their place,** even with a backlog of reviews. See [Daily session
  budget](learning-model.md#daily-session-budget).
- **A plan is not needed.** Without one, everything that is due is reviewed and new material comes from the whole
  course. With a `learn` activity, it only comes from the sections that the plan names.
- **There is always something that reviews and something to learn.** A course in which no activity has the action
  `review` behaves as if it had `{ "id": "review", "action": "review" }`, and one in which none has `learn`, as if it
  had `{ "id": "learn", "action": "learn" }`. A phase and the learner can change them by that name. If `perWeek` is 0 in
  `learn`, nothing new comes in, and no `practice` asks anything new either. If the course uses that identifier for
  something else, its own activity is the one that changes.
- **When each activity is done, and what each field means for each action,** is in [The activities of the study
  plan](plan-and-session.md#the-activities-of-the-study-plan). Only one phase holds at a time, the last that has
  started, and what it changes is what `activities` says.
- **A description has limits.** "Start with whatever is weakest" depends on the learner's state and cannot be written as
  data. For such cases the host app can supply a function that receives the day and returns activities. See [Extension
  points](architecture.md#extension-points).

## Evolving a published course

A published course gets corrected and extended while learners are using it. Because their history refers to its
identifiers, a few rules apply.

| Change to the course | Effect |
| --- | --- |
| An item is added | It is scheduled as new material |
| An item moves to another section | It keeps all its progress and follows the rules of the new section |
| An item or an exercise is retired | It is no longer asked. Past answers are kept and still count |
| An accepted answer is added | Past answers that gave it and were marked wrong [are graded again](grading.md#when-the-course-changes), and most become correct |
| An accepted answer is removed | It counts for new answers. Past ones keep their result |
| Pairs, entries or gaps change places | Past answers to pairs and entries are not graded again. Those to gaps are [in a few cases](grading.md#when-the-course-changes), so one that two gaps accept can become right. The validator warns about it |
| The text of a reading changes, as a `correction` | Nothing |
| The text of a reading changes, as a `revision` | For the items that come from those passages, answers given with earlier versions stop counting. The learner sees what changed and is asked again. Nothing else is affected. An item comes from a passage only if its own `reading` and `passages` say so: a citation is not enough |

**Retire, do not delete.** Set `"retired": true` on an item or an exercise that should no longer be asked, and leave it
in the course. If other items take its place, name them in `replacedBy`. An identifier that has been published is never
deleted, renumbered or given to something else.

**Retiring does not mean that the exercise was wrong.** Withdrawing a faulty exercise, so that its answers stop
counting, is a separate [event](architecture.md#event-kinds) in the learner's history and not a field of the course. See
[Retired and faulty questions](grading.md#retired-and-faulty-questions).

### Changes

A program cannot tell a fixed typo from an amended law, so the author says which one it is, in `changes`.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | string | Yes | Identifier |
| `kind` | `"correction"`, `"revision"` | Yes | `correction`: the text was wrong and what there is to know is the same. `revision`: what there is to know has changed |
| `since` | string | Yes | First version of the course that contains the new text. It cannot be later than the `version` of the course |
| `reading` | string | Yes | Reading that changed |
| `version` | string | No | Version of the reading: the day on which the text itself changed |
| `passages` | array of objects | Yes | The passages that changed. Each one has an `id` (string) and a `before` (string, the previous text), both required, and can have `extra` |
| `extra` | any | No | Data for the host app |

This fragment belongs to a course on the rules of an invented library, which extended its loan period:

```json
{
  "version": "2027-03-01",
  "readings": [
    {
      "id": "loans",
      "title": "Loans",
      "version": "2027-02-15",
      "passages": [{ "id": "2", "text": "Books may be borrowed for 28 days." }]
    }
  ],
  "changes": [
    {
      "id": "2027-03-loan-period",
      "kind": "revision",
      "since": "2027-03-01",
      "reading": "loans",
      "version": "2027-02-15",
      "passages": [{ "id": "2", "before": "Books may be borrowed for 21 days." }]
    }
  ]
}
```

Every answer stores the version of the course with which it was given. The result is therefore the same on a device that
already has the new text, on one that does not have it yet, and on one that starts from scratch.

**After a revision, read again every exercise that quotes the passage.** The validator checks the quotation, and cannot
know whether the answer is still true.

**Quoting an earlier text.** A retired exercise stays in the course, and its citations are still checked. If the passage
that it quotes has changed, give the citation the `version` of the reading against which it was written. The quotation
is then looked up in the `before` text of the first later change that includes the passage. For this to work, the change
needs a `version` too. Of two changes with the same `version`, the one with the earlier `since` came first. If they
also have the same `since`, the quotation can be in the text of either. The order of the changes in the list does not
matter.

**Removing a passage.** A law can repeal one of its paragraphs. The passage can then disappear from the reading, as long
as a change keeps its text in `before` and says its own `version`. The items that come from it are retired, and so are
their exercises. The citations of those exercises need a `version`, as explained above. To repeal a whole reading, keep
it with `"passages": []` and a [notice](#reading) of the kind `repealed`. If the reading had no `version`, use in the
citations the version of the course in which they were written, and give the change a later one.

**Comparing two versions.** Before publishing a new version, compare it with the previous one:
`validate my-course --published old-course`. The validator reports identifiers that have disappeared or moved to another
question, texts that changed without a record and a version that did not move forward. Because a version is a date, a
course is published at most once a day.

## Several courses at once

A learner can study several courses at once with a single daily time budget. The engine gathers what is due in all of
them and divides the time.

What learners add themselves, such as a word heard in the street, goes in a course of their own, written in this same
format. The published course can then be updated without touching their additions.

## Validation

The validator is a command-line program called `validate`. The [README](../README.md#checking-a-course) explains how to
build it.

| Command | What it does |
| --- | --- |
| `validate my-course` | Checks a course that will be published. It can be a folder or a JSON file |
| `validate my-course --personal` | Checks a course that will not be published. It needs no language, version, license, attribution or image descriptions |
| `validate my-course --published old-course` | Also compares it with the version that is already published |

`validate --help` lists the other options. What is sent to a file or to another program is in UTF-8. A
[spreadsheet](spreadsheet-import.md#check-and-convert) is checked in the same way.

The validator reads the whole course and reports **every** problem it finds instead of stopping at the first one. Each
problem says the file, the line, the identifier of the object at fault and the field. An object with the wrong shape
does not hide what is wrong in the others, and is not reported again as missing. If a file cannot be read at all, the
others are still checked, and whatever it may contain is not reported as missing either. A course with errors is not
opened.

### Errors

**Files**

- A file is not well-formed JSON, or is not encoded in UTF-8. Half of a character that is written as two, such as
  `\ud83d` alone, is also an error.
- An object has more than 1,000 fields, or more than 200 objects and lists are nested inside one another. These limits
  protect whoever opens a file made to block the program.
- A field appears twice in the same object. Only the last one would count, and the other would be lost.
- `format` is newer than the validator. Nothing else is reported in that case.
- In a course kept in a folder, `course.json` is missing, or there is a JSON file outside the places that the
  [layout](#file-layout) defines. If one is out of place, nothing is reported as missing, because it may be there. Files
  that are not JSON are ignored, so drafts or scripts can be kept next to the course.
- An image or a recording is not in `media/`. For a course in a single file, this is checked only if there is a folder
  called `media` next to it.

**Shape**

- A required field is missing, or a field that the format does not define is present.
- A value has the wrong type or is not in its closed list.
- An identifier, the name of the course, a `prompt`, the `statement` of a `true-false` or the text of an option is empty
  or blank.
- A number is out of range: `priority` goes from 1 to 3 in an item and from 0 to 3 in a reading, `indent`,
  `weeksBefore` and `perWeek` start at 0, and every other count, number of minutes or number of days starts at 1.
- A version is not a [date](#conventions), or that day does not exist.
- The exercise type is unknown, or it is not accepted inside a question set.
- `targetRetention` is below 0.5, or is 1 or more, once it is rounded to six decimals.
- `schedule` is neither `"adaptive"` nor a list of positive whole numbers, each greater than the one before. An empty
  list is an error too.

**Publication.** These apply only when the course is checked for publication.

- `language`, `version`, `license` or `attribution` is missing, empty or blank.
- An image has no `description`.

**Identifiers and references**

- Two sections, readings, items, exercises, changes, mock exams or activities share an identifier. So do two passages of
  the same reading, or two questions of the same set. What refers to a repeated identifier is not checked, because it is
  not clear which of them it means.
- A section, reading, item or activity that is mentioned does not exist.
- An activity that reviews has `perWeek` set to `0`, on its own or in a phase: what is due would never be reviewed.
- A section is contained in itself, directly or through other sections, because `parent` forms a cycle.
- An item points to a passage that is not in its reading, or names a passage and no reading. Retired items are exempt,
  because their text may be gone.
- `afterPassage` or a notice names a passage that is not in the reading. Retired exercises are exempt.
- `since` in a change is later than the version of the course, or the course has a `revision` and no `version`. Such a
  revision takes no answers away. If it did, the new ones would not count either.

**Exercises**

- An item that is not retired has no exercise, or all its exercises are retired.
- An exercise cannot be answered or graded. The table lists the cases.

| Type | Error |
| --- | --- |
| `choice` | No correct option is given, `correct` and `correctOptions` are both given, a correct option is not among the options or is given twice, there is a single option, or two options look the same |
| `true-false` | `wrongWords` are empty, not in the statement or the same as `correctWords`, or the statement is true and has `wrongWords` or `correctWords` |
| `gap-fill` | A gap has no mark in the text, a mark has no accepted answers, an accepted answer is empty, the options of a gap include none of its accepted answers, there are options for more gaps than there are, a near miss is empty or some gap accepts it, or one of the `distractors` looks the same as an answer that some gap accepts |
| `short-answer` | There are no answers, one of them is empty, `answerKind` is `sentence` or `dictation` and no `grader` applies, or a text is in two lists that say different things about it: `answers`, `validButNotAsked` and `confusables`. Two texts are the same if [grading](grading.md#what-is-the-same-text) would not tell them apart |
| `spot-error` | The changed word is empty, not in the text, only a part of another word, more than once in the text or the same as the original one |
| `match` | There are no pairs and no categories with entries, both forms are used at once, an entry names a category that does not exist, two categories have the same name, or a category or the `right` of a pair is empty |
| `order` | There are fewer than two steps |
| `self-assessed` | There is no answer, or it is blank, and there is neither a citation nor `answerMedia` |
| `question-set` | One of its questions has any of these errors, `passMark` is not between 1 and the number of questions, or `nearPassMark` is greater than `passMark` |

A `gap-fill`, a `match`, an `order` or a `question-set` can have at most 1000 gaps, pairs, entries, steps or questions,
because an answer with more parts cannot be stored.

**Mock exams**

- A part asks for more questions than its section has, with those of the sections inside it. A `question-set` counts as
  many as it has, and `generated` exercises have no limit.
- With `marks`, `passMark` is more than all the questions answered right are worth.

**Citations**

- The quoted passage does not exist, or the quotation is empty or not in it character by character. A citation of an
  earlier version is checked against the text from before the change, which needs its own `version`.
- A keyword is empty or not in the quotation.
- An option, pair, entry, step or confusable value points to a citation that the exercise does not have.
- The rules require citations and the exercise, or a question of the set, has none.

**Compared with the previous published version**, if it is supplied

- An identifier has disappeared: that of a section, a reading, an item, an exercise, a question of a set, a change, a
  mock exam or an activity. In a spreadsheet a section is identified by its name, so renaming it starts a new one, and
  that is not reported.
- An exercise asks about another item, so its past answers would count for the wrong one.
- An exercise asks what was asked by one of another item, and that one no longer does. It is what happens if identifiers
  are swapped, or if a spreadsheet has a column of identifiers and that one or the questions are
  [sorted without the other columns](spreadsheet-import.md#identifiers). Capital letters, accents and punctuation do not
  count as a difference, and an image that is shown with the question does.
- An exercise asks for something else: neither its prompt nor its answer has a word in common with the published ones,
  and it is more than a corrected typo. In languages that do not separate the words, characters are compared.
  This is checked in `choice`, `short-answer` and `self-assessed`.
- The text of a passage is different, or the passage is gone, and no change records what it said before.
- A new change has a `since` that is not later than the published version, or names a passage that says the same as
  before or that is in neither version.
- A change that was already published has been edited.
- The version is missing, is earlier than the published one, or is the same and something has changed.
- The identifier of the course is different. In that case nothing else is compared.

### Warnings

Warnings point to choices that usually make a course less effective. They do not prevent it from being published. Each
kind is reported once, with how many times it happens and where. If it happens in more than half of the cases, the
places are listed only with `--all`, because then it is a feature of the whole course and not of some places. The last
three appear only if the previous version is supplied. Sheets have five more: about rows and courses [without an
identifier](spreadsheet-import.md#identifiers), about answers that [seem to have
moved](spreadsheet-import.md#identifiers) since the published version, about cells that [take several
lines](spreadsheet-import.md#saving-the-file), and about cells that [lost their
letters](spreadsheet-import.md#saving-the-file) or hold an error of the spreadsheet program. The last three are usually
a slip, so some of their places are always listed.

| Warning | When it appears | Support |
| --- | --- | --- |
| An item has a single exercise | Items whose only exercise is `generated` or `external` are not counted | [Moderate](evidence.md#asking-for-the-same-item-in-several-ways). How many exercises are needed is not known |
| Two exercises of an item ask for different answers | They have the same type, `choice`, `short-answer` or `self-assessed`, and their answers have no word in common, or no character in languages that do not separate the words. Sections with a fixed `schedule` are not checked, because there an item can be a whole lesson | [Moderate](evidence.md#one-item-one-answer) |
| The answer to one question can be read in another | An answer of at least three words and ten letters appears in the prompt, the context, the statement or the text of an exercise of another item of the same reading, and the two items do not share a `group` | [Design choice](evidence.md#separating-similar-items) |
| An option can be ruled out by its length | Among three options or more, the correct one is at least 1.5 times as long as every other option and 15 characters longer, or shorter to the same degree | [Moderate](evidence.md#multiple-choice-questions) for believable options. The threshold is a design choice |
| The correct option is usually the longest | It happens at least 1.5 times as often as chance would give, in 20 questions or more | The same |
| An exercise has many gaps | More than four. One missed gap makes the whole answer wrong. With five, someone who knows each one 85% of the time fails more than half of the attempts | [Design choice](evidence.md#all-or-nothing) |
| An item can never be asked | Every exercise in use has `availableFrom`, so none is used until the item is mastered. Usually a slip, so some places are always listed | Design choice |
| The first option is never correct | In the `choice` questions in use, when by chance that would happen less than 5 times in 100. Usually positions counted from 1 | Design choice |
| A number says something else | An answer of the kind `number` has digits and also a word or the sign of a unit, other than its `unit` | Design choice |
| Two options differ in a space | A space between a digit and a letter, as in `500 mg` and `500mg` | Design choice |
| A mistake adds marks | `marks.wrong` of a mock exam is above 0 | Design choice |
| An item without a section has a reading that has one | The section of the reading is not that of the item. Its rules and its target do not apply to it, a mock exam or an activity of that section does not ask it, and it goes on being reviewed when the learner stops studying the section. Usually a slip, so some places are always listed | Design choice |
| An activity called `review` or `learn` does something else | Its `action`, or the one that a [phase](#study-plan) gives it, is another one. Those are the names of what the engine adds when the course has nothing that reviews or learns, and whoever reads the history would take one for the other | Design choice |
| A written answer looks like two | A `short-answer` of the kind `word` or `exact` has an answer such as `walk / stroll`, with a letter on each side | Design choice |
| The same question has different answers | `short-answer` and `self-assessed` of different items have the same prompt, no `context`, `media` or `speech`, and no answer in common. Those of a `question-set` are not checked | Design choice |
| A number can be read in two ways | An accepted answer of a `short-answer` of the kind `word` or `number`, or of a gap that is typed and not chosen, has a number such as `1.000`, and [nothing says](grading.md#numbers) which of the two it is. Or only the texts say it, and they read it with decimals that end in zero, as thousands do: `1.000` in `es` with `12.5 %` in a text. Or the `language` reads it as a number with decimals, and the numbers of the texts that cannot be anything else say the opposite. Not where a `grader` rule applies, nor if another accepted answer writes it in a way that is only one of the two. Usually a slip, so some places are always listed | Design choice |
| The parts of an exercise have moved | The pairs, the entries or the gaps are not in the place that they had in the published version. Their answers are stored in order, so those of before could count for another one, or [cannot be graded again](grading.md#when-the-course-changes). Put them back, and add the new ones at the end | Design choice |
| Only the quotation of a revised passage has changed | Since the published version, an exercise or a question of a set has other citations and nothing else is new. A quotation with the role `context` does not count. Nor `self-assessed` without `answer` | Design choice |
| A revised passage is quoted by an item that does not come from it | The role is `supports` or there is none, and the `reading` and `passages` of the item, already published, do not include it | Design choice |

## File layout

A small course fits in one JSON file. A large one is easier to review and to keep under version control as a folder,
where a diff shows exactly which word changed:

```text
my-course/
  course.json
  readings/unit-1.json
  items/unit-1.json
  exercises/unit-1.json
  media/map.webp
```

Each file in `readings/`, `items/` and `exercises/` holds part of the list of the same name, as a JSON array. It can be
in a subfolder. `course.json` holds everything else, and can also hold part of those lists, which then comes first.
Files are read in the order of their names, with `unit-2` before `unit-10`. Images and audio go in `media/`. Both
layouts describe the same course, so identifiers must be unique across all its files and not only within each one.

A course with one question per row can also be written in a spreadsheet. See [Spreadsheet
import](spreadsheet-import.md).
