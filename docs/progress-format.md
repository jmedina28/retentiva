# Progress format

This document is the reference for version 1 of the Retentiva progress format: how a learner's history is written to a
file, what each kind of event contains, and what a program does with a file that is damaged or newer than itself. It is
written for developers who store, exchange or convert histories. This document specifies the engine's behavior. It does
not state what is implemented; see the status note in the [README](../README.md).

A history is a list of **events**. An event is a record of something that happened, and it never changes. What the
learner knows is not in the file, because it is computed from the events. The date on which an item comes back is stored
with each answer, so that every device uses the same one. Why it works this way, and how histories are merged and
undone, is described in [Architecture](architecture.md#the-event-log). What follows from each answer is described in
[Learning model](learning-model.md). Items, exercises, readings and sections are those of the [Course
format](course-format.md). The *host app* is the app that embeds the engine.

- [A small example](#a-small-example)
- [Conventions](#conventions)
- [The file](#the-file)
- [Fields of every event](#fields-of-every-event)
- [Kinds of event](#kinds-of-event)
- [Studying](#studying)
- [Correcting and undoing](#correcting-and-undoing)
- [Deciding how to study](#deciding-how-to-study)
- [Bringing in a history](#bringing-in-a-history)
- [The fingerprint](#the-fingerprint)
- [How the format grows](#how-the-format-grows)
- [Problems in a file](#problems-in-a-file)

## A small example

The learner sees a new word, is asked for it and gets it wrong. A minute later, the learner gets it right.

```jsonl
{"format":1,"study":"s-7f3a9c","course":"french-bakery"}
{"kind":"introduction","time":1800000000000,"device":"d-41c8","deviceType":"phone","item":"le-pain","day":20833,"version":"2027-01-15"}
{"kind":"answer","time":1800000060000,"device":"d-41c8","deviceType":"phone","item":"le-pain","exercise":"le-pain-1","day":20833,"version":"2027-01-15","response":"la pain","result":"incorrect","milliseconds":5200,"due":20834,"engine":"0.1","model":"fsrs-6","targetRetention":0.85,"personalFactor":1,"fingerprint":"cd2294ac","knownTargetChange":0}
{"kind":"answer","time":1800000120000,"device":"d-41c8","deviceType":"phone","item":"le-pain","exercise":"le-pain-1","day":20833,"version":"2027-01-15","response":"le pain","result":"correct","milliseconds":3100,"repeat":true}
{"events":3,"checksum":"a0b9dc06"}
```

The first line is the header, the last one closes the log, and each line between them is an event.

## Conventions

**Lines.** Each line is one JSON object, written without spaces outside its strings. Line breaks are a line feed (`\n`).
The file is encoded in UTF-8. The examples of a single event have spaces only to make them easier to read.

**Types.** `string`, `boolean`, `object` and `array` are the JSON types. A quoted value such as `"answer"` is one of a
closed list. `any` means that the format does not fix the shape and that any JSON value is accepted. The others are:

| Type | What it is |
| --- | --- |
| number | A whole number, from 0 to 2,147,483,647 unless the table says otherwise |
| milliseconds | A whole number, from 0 to 9,007,199,254,740,991. If a clock gives fractions, they are rounded before writing |
| decimal | A number with at most six decimals |
| identifier | A string that is not empty |
| time | Milliseconds since 1970-01-01 00:00 UTC. A whole number from -8,640,000,000,000,000 to 8,640,000,000,000,000 |
| order | A position in the [logical order](architecture.md#logical-order), which is almost always a time. A whole number from -9,007,199,254,740,991 to 9,007,199,254,740,991 |
| day | A [study day](architecture.md), as days since 1970-01-01. The learner's local day, and not that of UTC. A whole number from -100,000,000 to 100,000,000 |

**Numbers.** There is only one way to write each number. A whole number has no decimals and no exponent, and zero has no
sign: `20` and `0`, and not `20.0`, `2e1` or `-0`. A decimal has no exponent and no zeros at the end: `0.85` and `1`,
and not `0.850` or `1.0`. In a field of this format, a number written in any other way makes the line damaged. Inside
`any`, and in fields that are not known, any JSON number is accepted and returned as it was.

**Rounding.** A program that has computed a decimal rounds it to six decimals *before* it uses it, and not only when it
writes it. It then works with the same number that other devices will read.

**Text.** Characters are written as they are. Only the quotation mark, the backslash and the control characters from
`U+0000` to `U+001F` are escaped: as `\b`, `\t`, `\n`, `\f` and `\r`, and the rest as `\u` and four digits in lowercase.
Half of a surrogate pair cannot be stored: if a learner's text has one, `U+FFFD` is written instead. A line that
contains one, even escaped, is damaged.

**Comparing text.** Wherever this document sorts or compares text, it does so by UTF-16 code units, as Java and
JavaScript do.

**Missing fields.** A field without a value is left out. It is never `null`, except inside `any`. Where a table gives a
default, leaving the field out means exactly that value, and a program does not write a field that has it.

**Order of the fields.** A program writes them in the order of the tables, with the fields it does not know at the end.
In an event that it [does not understand](#how-the-format-grows), all the fields that not every event has go together,
as they came, between `deviceType` and `origin`. It reads them in any order. A field that appears twice in an object
makes the line damaged.

**Limits.** An object has at most 1,000 fields. At most 200 objects and arrays are nested inside one another, without
counting the object of the line. These limits protect whoever opens a file made to block the program. A program does not
write what it could not read back.

## The file

A file holds one or more **logs**. A log is the history of one course, or of what concerns the whole study. It has a
header, any number of events and an end line. The library gives and receives text. Whether it is compressed is up to the
host app.

A line with a `kind` is an event. Without it, a line with a `format` is a header, and one with a `checksum` is an end
line. Any other line is a damaged header if a log should start there, and a damaged event if not. That includes what is
not well-formed JSON and what goes beyond the [limits](#conventions). A line with nothing but spaces and tabs is blank,
and is ignored. A header never has a `kind`, and an end line has neither a `kind` nor a `format`. An end line where a
log should start is a damaged header too, and gives no log. A field that appears twice does not change which kind of
line it is.

### The header

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `format` | `1` | Yes | Version of this format. Any greater whole number, however large, is a newer version |
| `study` | identifier | Yes | The study. It is created once and shared by all the devices of the learner |
| `course` | identifier | No | The course. Without it, the log is that of the [whole study](#the-log-of-the-whole-study) |
| `device` | identifier | No | The device that wrote the file, which is not always the one where its events happened |
| `time` | time | No | When the file was written |
| `part` | number, from 1 to `parts` | With `parts` | Which log of the file this is, counting from 1 |
| `parts` | number, at least 1 | With `part` | How many logs the file has. Both are left out if there is only one |

Fields that are not known are ignored. The name of the file means nothing: what counts is the header.

### The events

Events can be in any order, and the same one can appear twice. Reading a file again, or reading an event that is already
known, changes nothing.

### The end line

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `events` | number | Yes | How many lines there are between the header and this one |
| `checksum` | identifier | Yes | CRC-32 of the log, as eight hexadecimal digits in lowercase |
| `part` | number, at least 1 | If the header has it | The `part` of the header that it closes |

As in the header, fields that are not known are ignored.

The checksum is that of gzip and PNG (polynomial `0xEDB88320`). It covers the header and the events, in the order of
the file: the UTF-8 bytes of each line, followed by one line feed. Blank lines, a byte order mark at the beginning and a
carriage return at the end of a line do not count, so a file whose line breaks were converted on the way is still
whole.

A log is **whole** if its header and its end line are correct and both values match: it is as it was written. If the end
line is missing or not correct, the log was cut short. If its values do not match, something changed on the way. In both
cases the events that can be read are given. What to do with them depends on where the file came from:

| The file is | What the program does if a log is not whole |
| --- | --- |
| The device's own log, or a backup being restored | It uses the events that can be read, sets the file aside and tells the learner |
| In a [shared folder](architecture.md#shared-folder-rules) | It leaves the file alone and tries again later, because it may still be arriving |

A log can be whole and have a line that cannot be read, if the program that wrote it made a mistake. Waiting would not
repair it, so the rest is used in both cases.

**Adding events.** A program can write the whole file again. If the file ends with a correct end line, it can also write
the new events and the new end line over the old one. If this is interrupted, the events that were already there can
still be read. A file that was cut short is always written again, because what is added after half a line is lost with
it.

### Several logs in one file

A backup, or a file passed by hand, can hold every log of a study, one after another. Each one has its own header and
its own end line. `part` and `parts` reveal a file that was cut exactly between two logs:

```jsonl
{"format":1,"study":"s-7f3a9c","part":1,"parts":2}
{"kind":"setting","time":1799990000000,"device":"d-41c8","deviceType":"phone","name":"dailyMinutes","value":[30,30,30,30,30,60,0]}
{"events":1,"checksum":"2c4e19f7","part":1}
{"format":1,"study":"s-7f3a9c","course":"french-bakery","part":2,"parts":2}
{"kind":"introduction","time":1800000000000,"device":"d-41c8","deviceType":"phone","item":"le-pain","day":20833,"version":"2027-01-15"}
{"events":1,"checksum":"d8a7e2bf","part":2}
```

If the end line of a log and the header of the next one are lost, their events would seem to belong to the same course.
The end line reveals it, because its `part` is not that of the header. Its last lines, as many as `events` says, are
given as a log without a header. The ones before them belong to the log that did have one, which was cut short. If more
than one log was lost there, nobody knows which one they belong to, and they are given without a header too. In a log
that has lost its end line and is not the last of the file, neither is anything after a line that cannot be read taken
for certain, unless the next log is the one that should follow.

### Several files for one log

A log grows for years, so a device can split it into one file per month. An event goes in the month of its `time` in
UTC, and not in that of its study day, so that every device puts it in the same one. Each file has its own header and
its own end line. Together, they are the same log. The header does not name the month, because the events already say
it.

### The log of the whole study

Settings that apply to every course, such as the minutes of each day, go in a log of their own, whose header has no
`course`. So does anything else that belongs to no course. Only these kinds go in it: `setting`, `activity`, `summary`,
`import` and `void`. A program keeps any other kind that it finds there, but it has no effect.

Each [import](#import) is recorded there, once, because a file can bring events of several courses. So is the
[void](#void) that undoes it, which holds for every log of the study, also for one that arrives later. In the log of a
course, a void of an import has no effect.

Apart from that, the log of a course has everything needed to compute the state of its items. The minutes of each day
only serve to choose a new date, which is then stored. A file that is passed by hand always has the log of the whole
study, so that what was undone does not come back.

## Fields of every event

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `kind` | identifier | Yes | One of the [kinds](#kinds-of-event) |
| `time` | time | Yes | What the clock of the device said. It can be wrong |
| `order` | order | No | Position in the [logical order](architecture.md#logical-order). By default, the same as `time` |
| `device` | identifier | No | Where it happened. An identifier that the host app creates at random, once for each device |
| `deviceType` | string | No | `phone`, which includes tablets, or `computer`. Any other value is accepted, and says nothing to the engine |
| *the fields of its kind* | | | See below |
| `origin` | array of identifiers | No | The [imports](#import) that brought it, if it comes from another study. The first is the innermost: a file can contain events that came from another file. Whoever converts a file can put [a name of its own](#import) before them. The default is `[]` |
| `skippable` | boolean | No | `true` if a program that does not know this kind of event can ignore it. The default is `false`. See [How the format grows](#how-the-format-grows) |
| `extra` | any | No | Data that only the host app understands. The engine stores it, returns it and never reads it |

Every event that the engine records names its device. Events converted from another program have no `device`, so that
the same file converted on two devices gives the same events.

### When two events are the same

Two events are the same if all their fields are, except `origin`. Two events that differ in anything else are two, and
both are kept, even if two devices that share an identifier by mistake gave them the same order. Merging therefore loses
nothing.

The order of the fields does not matter. Numbers inside `any`, and in fields that are not known, are compared as they
are written: `1.5` and `1.50` are different. A program that passes events on has to keep them as they were, which
`JSON.parse` in JavaScript does not do. Otherwise, one answer would become two.

**Imports.** Merging keeps one copy of an event for each different `origin`, and the event counts once. Undoing an
import undoes only its own copies, and the event stops counting when none is left. If there is a copy without `origin`,
the others are not needed: undoing an import cannot remove what the learner did in this study. Until its import is
undone, an event from another study counts like any other, even if it is a reset or a setting.

**Conversions.** Two devices can convert the same file in slightly different ways, for example because they are in
different time zones or because one of them has a newer version of the app. If several events without a `device` have
the same [reference](#references), they are kept, but only the last one in the logical order counts. Baselines have [a
rule of their own](#baseline), and every reset counts, because two of the same moment can be of different items.

### The logical order

Events are sorted by `order`. How it is chosen is described in [Architecture](architecture.md#logical-order). The only
exception is a [baseline](#baseline), whose place is that of its `through`. If two events have the same place, they are
sorted by `device`, and those that have none go first. If that is the same too, they are sorted by `time`, then by
`kind`, and then by the text of the whole event without its `origin`, with the fields of each object sorted by name.

A program that converts a history has to give a different `order` to events about the same item that have the same time,
in the order in which they happened. If only the day is known, the time is 12:00 UTC of that day, so that it does not
depend on the time zone of the device that converts.

The order of a new event never goes above the largest that the format accepts. If it would, it is the largest, and the
device and the time decide. No clock gives orders like that, so a file of another study that has any above the latest
[time](#conventions) is not brought in: nothing could go after it, not even undoing it. The same goes for the
`through` and the `practiceThrough` of a baseline.

### References

Some events name another one. A **reference** is an object with these fields, written as in the event: its `kind`,
`time`, `order` and `device`, and those that say what it is about. As in the event, `order` is left out if it is the
same as `time`.

```json
{ "kind": "answer", "time": 1800000060000, "device": "d-41c8", "item": "le-pain" }
```

| Kind | Fields that say what it is about |
| --- | --- |
| `answer`, `introduction`, `amendment`, `exclusion`, `advance`, `prior-answer` | `item` |
| `baseline` | `item`, `through` |
| `reading` | `reading` |
| `withdrawal` | `exercise` |
| `activity` | `activity` |
| `setting` | `name`, `section` |
| `reset` | `section` |
| `import` | `id` |
| `summary` | `from`, `to` |
| `void` | `event`, `range`, `import` |

The reference names every event that has the same values in all of them, whatever its `origin`. A field that the event
does not have is not in the reference either. An answer without a device [needs one more](#answers-without-a-device). If
the kind of an event is not in the table, the reference has all the fields of the event except `deviceType`, `origin`,
`skippable` and `extra`. So it does if the kind is in the table, but the program does not understand the event and finds
none of those fields in it. A program that knows the kind compares only the fields of the table and ignores the others.

A reference to an event that has not arrived has no effect until it arrives.

#### Answers without a device

An answer that was converted from another program names no device, and if only its day is known, its time is that of any
other answer to its item on that day. Once its import is undone, a different answer that another file brings can take
its place. What was recorded about the first one must not hold for the second: a failure would count as a success, or an
answer would be lost.

So what names an `answer` or a `prior-answer` that has no `device` also has a `checksum`: the reference, and the
`answer` of an [amendment](#amendment). It is an identifier: the CRC-32 of what the answer said, written like [that of
the end line](#the-end-line). It is that of one line, which is an object with these fields, those that the event has:

| Kind | Fields |
| --- | --- |
| `answer` | `exercise`, `inputs`, `response`, `blank`, `result`, `parts`, `assessment` and `milliseconds` |
| `prior-answer` | `exercise`, `result` and `milliseconds` |

The fields of each object are sorted by name, as in [the logical order](#the-logical-order), and a value that is the
default is left out. When the answer comes back is not among them, and neither is its day, so the reference still names
it if the same file is converted again in another time zone.

With a checksum, only what has it is named. Without one, with one that is not text, or with a `device`, it is as in any
other event. Two events of any other kind without a device and with the same name say the same, so they need none: that
an item was shown on a day, for example.

```json
{ "kind": "amendment", "time": 1800500000000, "device": "d-9b20", "item": "le-croissant", "answer": { "time": 1798886400000, "checksum": "ef28e181" }, "result": "correct", "by": "learner" }
```

That one is of this answer:

```json
{ "kind": "answer", "time": 1798886400000, "item": "le-croissant", "exercise": "le-croissant-1", "day": 20820, "response": "la croissant", "result": "incorrect", "origin": ["d-41c8-1800400000000"] }
```

The checksum is that of this line:

```text
{"exercise":"le-croissant-1","response":"la croissant","result":"incorrect"}
```

## Kinds of event

| Kind | What happened | Changes dates |
| --- | --- | --- |
| [`answer`](#answer) | The learner answered | Yes |
| [`introduction`](#introduction) | A new item was shown before being asked | Yes |
| [`reading`](#reading) | The learner finished a reading | No |
| [`activity`](#activity) | The learner spent time on something that the engine does not grade | No |
| [`amendment`](#amendment) | The result of an earlier answer was corrected | Yes |
| [`void`](#void) | Something was undone | Yes |
| [`withdrawal`](#withdrawal) | An exercise was faulty | Yes |
| [`exclusion`](#exclusion) | An item was set aside, or brought back | No |
| [`advance`](#advance) | Something outside the engine brought a review closer | Yes |
| [`setting`](#setting) | The learner changed how they study | Some |
| [`reset`](#reset) | A section or an item was started over | Yes |
| [`import`](#import) | A file was brought in | No |
| [`baseline`](#baseline) | The starting point of an item that comes from another program | Yes |
| [`prior-answer`](#prior-answer) | An answer that a baseline already reflects | Yes, through the personal factor |
| [`summary`](#summary) | Totals for a period whose events are not in the log | No |

All fifteen kinds belong to version 1, so every engine knows them. The last column matters to a program that reads only
some of them, such as one that draws statistics: if it ignores a kind marked *Yes*, its dates will differ from those of
the engine.

## Studying

### `answer`

What is not recorded here cannot be recovered, so an answer stores what happened and not only its result.

**The question**

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `item` | identifier | Yes | The item |
| `exercise` | identifier | Yes | The exercise |
| `day` | day | Yes | The study day |
| `version` | identifier | No | Version of the course with which it was asked. If a [revision](course-format.md#changes) comes later, the answer stops counting. Without a version, here and in any other event, it is taken as earlier than any other |
| `inputs` | any | No | In a `generated` exercise, what the question was generated from, so that it can be shown again. In a `question-set`, an object with that of each generated question, by its identifier |

**The response**

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `response` | any | No | What the learner answered. See [Responses](#responses) |
| `blank` | boolean | No | The learner left it blank. The default is `false` |
| `result` | `"correct"`, `"partial"`, `"incorrect"`, `"easy"`, `"not-asked"` | Yes | See [Result values](grading.md#result-values) |
| `parts` | object | No | In an exercise with several parts, the result of each one. See [Responses](#responses) |
| `assessment` | object | No | In a `self-assessed` exercise, what the learner said: `knewIt`, `true` or `false`, and `effort`, `"none"`, `"normal"` or `"hard"`, which is left out if it is `normal`. Only if the hints, the doubt or having looked at the text made the `result` another one: if not, the result already says it |
| `milliseconds` | milliseconds | No | Time taken, as it was measured, however long. If a limit is needed, it is applied when the number is used |

**The conditions**

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `session` | `"daily"`, `"mock-exam"`, `"optional-practice"` | No | The [session](learning-model.md#session-flow) in which it was asked. `daily` is the default |
| `sessionStart` | time | No | When that session began. It joins the answers of one sitting, and separates two attempts at the same exam |
| `exam` | identifier | No | In a mock exam, which one |
| `repeat` | boolean | No | The question was asked again in the same session because the learner had failed it. The answer helps, but it does not say how much was remembered. The default is `false` |
| `doubtful` | boolean | No | The learner marked it as doubtful. The default is `false` |
| `hints` | number | No | How many hints were given, asked for or not. The default is 0 |
| `lookedAtText` | boolean | No | The learner looked at the text before answering. The default is `false` |
| `counts` | boolean | No | `false` in two cases: it was agreed beforehand that it would not count, as in practice without consequences, or the learner failed something that [had not been shown yet](plan-and-session.md#kinds-of-session). The default is `true`. An answer whose result is `not-asked` never counts |

**The decision**

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `due` | day, or `"never"` | No | When the item comes back. `never`: it has completed a fixed schedule that ends. It holds only while the item also ends there with the rules that the course has now |
| `unbalancedDue` | day | No | The same day before [workload balancing](learning-model.md#workload-balancing). It is left out if balancing did not move it |
| `engine` | identifier | No | Version of the engine that decided it. If a version turns out to have a fault, it tells which answers were affected |
| `model` | identifier | No | The memory model that decided it, and its version: `fsrs-6`. It is left out in a fixed schedule |
| `targetRetention` | decimal, at least 0.5 and below 1 | No | The [target retention](learning-model.md#target-retention) with which it was decided |
| `personalFactor` | decimal, above 0 and at most 1,000 | No | The [personal factor](learning-model.md#personalization) with which it was decided |
| `fingerprint` | identifier | No | What the device knew about the item. See [The fingerprint](#the-fingerprint) |
| `knownTargetChange` | order | No | The order of the latest change of target retention that the device knew, in any section of the log. It is 0 if the device knew none. Without this field, it is assumed that it knew every one that sorts before the answer |
| `knownReset` | order | No | The order of the latest [reset](#reset) of the item that the device knew. It is left out if it knew none |

An answer with `counts` set to `false`, or with `repeat`, has no decision. Any other that did not set a date has no
`due`, but the engine stores the rest of the decision, because it can come to count: a `not-asked` answer can be
amended, and the void of another one can make it the first of its day.

The stored date holds if the fingerprint matches what is known now about the item, and if the result is still the one
that was recorded: an amendment does not change the fingerprint of the answer that it amends. Otherwise, the date is
[computed again](architecture.md#late-events) with the values stored with the answer. If the answer does not say its
`targetRetention`, it is the one that was in force for the item according to its `knownTargetChange`. If it does not say
its `personalFactor`, it is 1. A date without a fingerprint, from a program that did not store it, holds.

`knownTargetChange` and `knownReset` exist because a change to a whole section does not push the order of the answers
that follow it. They show that the answer came after the change, even if its clock was slow. Three rules complete them:

- If the reset that `knownReset` names was undone, it is as if the field had the `knownReset` of that reset, and so on.
  If the change that `knownTargetChange` names was undone, the same goes for its [`knownChange`](#setting), and it is 0
  if that one knew none. Otherwise, one made with a clock that was ahead would hide the next ones for as long as it was
  ahead. If what they name has not arrived, they are taken as they are.
- If the `targetRetention` of an answer came from a change that was undone, it is as if the answer did not have that
  field. That is so if it is the target that would be in force up to its `knownTargetChange` if nothing had been undone,
  and without what was undone another one would be.
- If the `targetRetention` of an answer is not the one that results from the changes up to its `knownTargetChange`, the
  device did not know them all, or the course proposed another one. The difference counts as a change that came after
  the answer.

```json
{
  "kind": "answer",
  "time": 1800432000000,
  "order": 1800432000417,
  "device": "d-9b20",
  "deviceType": "computer",
  "item": "bakery-dialogue",
  "exercise": "bakery-dialogue-1",
  "day": 20838,
  "version": "2027-01-15",
  "response": { "q1": "Two", "q2": false, "q3": "s'il vous plaît" },
  "result": "correct",
  "parts": { "q1": "correct", "q2": "incorrect", "q3": "correct" },
  "milliseconds": 48200,
  "session": "optional-practice",
  "sessionStart": 1800431400000,
  "due": 20851,
  "unbalancedDue": 20850,
  "engine": "0.1",
  "model": "fsrs-6",
  "targetRetention": 0.9,
  "personalFactor": 1.12,
  "fingerprint": "5a0b77c4",
  "knownTargetChange": 1800172800000
}
```

And one to an exercise that the learner judged: it took no effort, but there was a hint.

```json
{ "kind": "answer", "time": 1800432100000, "device": "d-9b20", "item": "proofing", "exercise": "proofing-1", "day": 20838, "version": "2027-01-15", "result": "partial", "assessment": { "knewIt": true, "effort": "none" }, "hints": 1 }
```

#### Responses

The engine keeps the response so that it can be graded again, shown to the learner or compared with what the learner
answered to another item. It is written with the words that the learner saw and not with their positions, because a new
version of the course can move them. In a `gap-fill` and in a `match` each text is still in the place of its gap or of
its pair, so if they moved nobody knows it: see [When the course changes](grading.md#when-the-course-changes).
[Grading](grading.md) takes it with this same shape.

| Exercise type | `response` | `parts` |
| --- | --- | --- |
| `choice` | The text of the option. An array of them in an exercise with `correctOptions` | None |
| `true-false` | `true` or `false` | None |
| `gap-fill` | An array with what was put in each gap, in order. An empty string if it was left blank | By the number of the gap: `"1"`, `"2"` |
| `short-answer` | What the learner wrote | In a dictation, by the number of the word |
| `spot-error` | The word that was pointed out. If it is any part of `wrongWord`, the whole `wrongWord`, as it is in the course | None |
| `match` | An array with what the learner matched to each pair, or the category given to each entry, in the order of the course. An empty string if it was left out | By the number of the pair or of the entry |
| `order` | An array with the texts of the steps, in the order that the learner gave them. An empty string in a place that was left empty | By the number of the step |
| `self-assessed` | What the learner wrote, if anything | None |
| `question-set` | An object with the response to each question, by its identifier. Unanswered questions are left out | By the identifier of the question |
| `generated` | That of the type of exercise that was generated | The same |

`parts` is an object. Its names are those of the table, with numbers counted from 1, and each value is one of the
values of `result`. The shape of `response` is a convention between whoever records it and whoever grades it: a program
that reads the file does not check it.

### `introduction`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `item` | identifier | Yes | The item that was shown |
| `day` | day | Yes | The study day |
| `version` | identifier | No | Version of the course |
| `milliseconds` | milliseconds | No | Time taken |
| `knownReset` | order | No | As in an [answer](#answer) |

```json
{ "kind": "introduction", "time": 1800000000000, "device": "d-41c8", "item": "la-farine", "day": 20833, "version": "2027-01-15", "milliseconds": 6100 }
```

### `reading`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `reading` | identifier | Yes | The reading that the learner finished |
| `day` | day | Yes | The study day |
| `version` | identifier | No | Version of the course |
| `milliseconds` | milliseconds | No | Time taken |
| `knownReset` | order | No | The order of the latest [reset](#reset) of any of its items that the device knew |

```json
{ "kind": "reading", "time": 1800000000000, "device": "d-41c8", "reading": "a1.s2", "day": 20833, "version": "2027-01-15", "milliseconds": 94000 }
```

### `activity`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `activity` | identifier | Yes | What it was: the identifier of an activity of the [study plan](course-format.md#study-plan), or a name chosen by the host app |
| `exercise` | identifier | No | The `external` exercise, if it was one |
| `day` | day | Yes | The study day |
| `milliseconds` | milliseconds | No | Time spent |
| `skipped` | boolean | No | The learner did not want to do it. It is not proposed again on that day, and it is not done: it does not count for the times a week. If it was also done on that day, it is done. The default is `false` |

```json
{ "kind": "activity", "time": 1800003600000, "device": "d-9b20", "activity": "letter", "exercise": "bakery-letter-1", "day": 20833, "milliseconds": 1260000, "extra": { "words": 180 } }
```

## Correcting and undoing

Nothing is erased. Each of these events changes what earlier ones are worth.

### `amendment`

The result of an answer is replaced. The original answer stays in the log. If there are several amendments of the same
answer, the last one in the logical order holds. An amendment goes with its answer: a reset covers it only if it covers
the answer.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `item` | identifier | Yes | The item of the answer |
| `answer` | object | Yes | Which answer: its `time`, its `order` if it is not the same, and its `device` if it has one or, if not, a [`checksum`](#answers-without-a-device) |
| `result` | the same as in an [answer](#answer) | Yes | The new result |
| `by` | string | No | `learner`: "my answer is also right". `course`: a new version of the course accepts that response. Any other value is accepted, and changes nothing |
| `parts` | array of identifiers | No | The parts that the learner says are right, at least one, with the names that they have in [Responses](#responses). Only if some were named. It has those of the appeals before this one too |
| `version` | identifier | No | Version of the course with which it was recorded |
| `engine` | identifier | No | Version of the engine that recorded it |

`version` and `engine` do not change what the amendment is worth. They tell which rules it came from, so that a program
with older ones does not [grade again](grading.md#when-the-course-changes) what it amended.

```json
{ "kind": "amendment", "time": 1800000070000, "device": "d-41c8", "item": "le-pain", "answer": { "time": 1800000060000, "device": "d-41c8" }, "result": "correct", "by": "learner" }
```

One of a learner who appealed the first and the third gap of an exercise:

```json
{ "kind": "amendment", "time": 1800500000000, "device": "d-9b20", "item": "past-tense", "answer": { "time": 1800499000000, "device": "d-9b20" }, "result": "correct", "by": "learner", "parts": ["1", "3"], "version": "2027-01-15", "engine": "0.3" }
```

### `void`

What it names is treated as if it had never happened. It has exactly one of these fields. With none or with several, it
is taken as a void from a [newer version](#how-the-format-grows):

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `event` | object | One of the three | A [reference](#references) to one event |
| `range` | object | One of the three | What was recorded on one device during a period. See below |
| `import` | identifier | One of the three | The `id` of an [import](#import), or the [name of a part of one](#import): everything that has it in its `origin`, in every log of the study. Only in the [log of the whole study](#the-log-of-the-whole-study) |

| Field of a range | Type | Required | Meaning |
| --- | --- | --- | --- |
| `device` | identifier | No | The device. Without it, the events that name no device |
| `order` | array of two orders | Yes | The lowest and the highest, both included |
| `time` | array of two times | Yes | The earliest and the latest, both included |

In both arrays, the first number cannot be greater than the second. An event is in the range if its `order` **and** its
`time` are. With both, answers that are recorded again with the right clock do not fall inside. For a baseline, these
are its own `order` and `time`, and not its place. A range only reaches the log that it is in.

A void is recorded after everything that it names. The second example below therefore needs an `order` of its own: the
clock was a year ahead when the events were recorded, and it is right now. If something that sorts after the void
arrives later, a range never reaches it, and one void never undoes another that sorts after it. For a baseline, this too
is decided with its own `order`. In every other case, a void of an event or of an import applies whatever the order of
what it names.

To reverse an undo, the void is voided. If several voids name the same event, all of them have to be. To undo the same
thing once more, a new void names the original event and not the chain of voids.

```json
{ "kind": "void", "time": 1800000090000, "device": "d-41c8", "event": { "kind": "answer", "time": 1800000060000, "device": "d-41c8", "item": "le-pain" } }
```

```json
{ "kind": "void", "time": 1800090000000, "order": 1831536900001, "device": "d-41c8", "range": { "device": "d-41c8", "order": [1831536000000, 1831536900000], "time": [1831536000000, 1831536900000] } }
```

### `withdrawal`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `exercise` | identifier | Yes | The faulty exercise. It is not asked again, and none of its answers counts, whatever their order |
| `reason` | string | No | What is wrong with it |
| `version` | identifier | No | Version of the course in which it was found |

```json
{ "kind": "withdrawal", "time": 1800000200000, "device": "d-41c8", "exercise": "la-farine-1", "reason": "Two of the options are right", "version": "2027-01-15" }
```

### `reset`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `items` | array of identifiers, not empty | Yes | The items that were started over. For a section, all those that it has at that moment, including those of the sections inside it |
| `section` | identifier | No | The section, if a whole one was started over. It is only informative |
| `knownReset` | order | No | The order of the latest reset of any of those items that the device knew. It is left out if it knew none |

What was recorded about those items before the reset stops counting. What sorts after it counts, and so does what names
that reset, or a later one, in `knownReset`. A reset sorts after everything that is known about its items, including
their earlier resets. An item that had been set aside is brought back. The items are listed because they can later move
to another section. One that moves into a section that was reset keeps its history, and one that moves out does not get
back what was reset.

```json
{ "kind": "reset", "time": 1800000300000, "device": "d-41c8", "items": ["le-pain", "la-farine"], "section": "words" }
```

## Deciding how to study

### `exclusion`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `item` | identifier | Yes | The item |
| `excluded` | boolean | Yes | `true` if the learner set it aside, `false` if the learner brought it back. The last one in the logical order holds |
| `knownReset` | order | No | As in an [answer](#answer) |

```json
{ "kind": "exclusion", "time": 1800000400000, "device": "d-41c8", "item": "la-farine", "excluded": true }
```

### `advance`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `item` | identifier | Yes | The item |
| `due` | day | Yes | The day on which it comes back, if it was due later. It never moves a review away. If the item has already been answered that day or later, it comes back the day after its last answer |
| `reason` | string | No | Why, in words that the learner understands |
| `version` | identifier | No | Version of the course |
| `knownReset` | order | No | As in an [answer](#answer) |

```json
{ "kind": "advance", "time": 1800000500000, "device": "d-9b20", "item": "le-pain", "due": 20835, "reason": "Misspelled in an essay", "version": "2027-01-15" }
```

### `setting`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `name` | identifier | Yes | Which setting |
| `value` | any | No | Its new value. Without it, it is as if the setting had never been changed there: that of the containing section holds, then that of the whole course and, if there is none, what the course or the engine proposes |
| `section` | identifier | No | The section to which it applies, with those inside it. Without it, the whole course or the whole study |
| `knownChange` | order | No | The order of the latest change of the same setting that the device knew, in any section of the log. It is left out if it knew none |

Of the changes with the same name and the same section, the last one in the logical order holds. A setting of a section
prevails over one of the section that contains it, and over that of the course. A change sorts after the latest known
change of the same setting in *any* section of the log, so that `knownTargetChange` can say with one number which ones
the device knew. A change of `targetRetention` or of `targetAfterCatchingUp` sorts after the latest known one of both,
because which came later decides whether there is a target to go back to.

| Setting | Where | Value |
| --- | --- | --- |
| `targetRetention` | The log of a course | A decimal, at least 0.5 and below 1. The host app offers from 0.80 to 0.95 |
| `dailyMinutes` | The log of the whole study, without a `section` | A number of minutes from 0 to 1,440, or an array of seven, from Monday to Sunday. With 0, that day is off |
| `limitNewMaterial` | The log of the whole study, without a `section` | `true` or `false`: whether [less new material](learning-model.md#new-material) comes in when much is failed. Without it, `true` |
| `examDate` | The log of a course, without a `section` | A day: that of the exam. Without it, there is none |
| `studied` | The log of a course | `true` or `false`. With `false`, the course or the section can be read and practiced, and is not in the [plan](plan-and-session.md#what-can-be-asked). Without it, `true` |
| `leastPriority` | The log of a course, without a `section` | A number from 1 to 3: the lowest [priority](course-format.md#item) that is studied. Without it, 1 |
| `sectionOrder` | The log of a course, without a `section` | An array of identifiers of sections, in the [order](plan-and-session.md#new-material) in which they are learned. The others go behind, in the order of the course |
| `planChanges` | The log of a course, without a `section` | An object like the `overrides` of a [phase](course-format.md#study-plan): for each activity that changes, its identifier and the fields that take a new value. A course that has nothing that reviews or nothing to learn has [`review` and `learn`](course-format.md#study-plan) anyway. With `perWeek` set to 0 the activity is not done, except in a `review`, where that 0 has no effect. Without it, the plan is that of the course |
| `targetAfterCatchingUp` | The log of a course | A decimal like that of `targetRetention`, or `"default"` if it had no value: the target that this section had before it was [lowered to catch up](plan-and-session.md#returning-after-a-break). It moves no date. It stops holding once a change of `targetRetention` of the same section sorts after it. Without it, there is nothing to go back to |

In any other place, a setting is kept and has no effect.

A name with a dot, such as `myapp.voice`, belongs to a host app. The engine keeps those settings and does not read them.
Any other name is from a [newer version](#how-the-format-grows).

```json
{ "kind": "setting", "time": 1800172800000, "device": "d-41c8", "name": "targetRetention", "value": 0.9, "section": "words", "knownChange": 1799990000000 }
```

## Bringing in a history

A file from another device of the same study is simply merged, and leaves no trace. These events are for what comes from
another study or from another program.

### `import`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | identifier | Yes | A new identifier for each import, even of the same file. No other import of any study has it. The events that it brings have it in their `origin` |
| `name` | string | No | Name of the file |
| `day` | day | Yes | The study day |
| `study` | identifier | No | The study from which it comes, if the file names one |
| `events` | object | No | How many events it brought of each kind that the engine knew |

```json
{ "kind": "import", "time": 1800500000000, "device": "d-41c8", "id": "d-41c8-1800500000000", "name": "backup-2027-01-20.jsonl", "day": 20839, "study": "s-02be11", "events": { "answer": 1240, "introduction": 310 } }
```

Whoever converts a file from another program can put one more identifier in the `origin` of some of its events, before
that of the import. It names a part of what came in, such as the state in which the file has one item, and it is that of
no import. A [`void`](#void) with it as its `import` undoes that part and leaves the rest. This is how a later file can
take the place of what an earlier one said about an item, and not of what it said about the others.

### `baseline`

The starting point of an item whose earlier answers are not in the log.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `item` | identifier | Yes | The item |
| `day` | day | Yes | The day of its last review |
| `version` | identifier | No | Version of the course |
| `through` | order | Yes | The order of the last answer that it already reflects. Answers with that order or a lower one are not counted again, whatever their device |
| `practiceThrough` | order | No | The same for the answers in optional practice that were not `incorrect`, if they are reflected up to a later point. What counts is their original result, and not an amended one |
| `due` | day, or `"never"` | Yes | When it was due. As in an [answer](#answer), `never` holds only if the item also ends there with the present rules |
| `stability` | decimal, above 0 and at most 1,000,000 | With `difficulty` | Its stability in days, with the personal factor not applied. It is left out in a fixed schedule |
| `difficulty` | decimal, from 0 to 1,000,000 | With `stability` | Its difficulty |
| `model` | identifier | No | The memory model of those two numbers |
| `targetRetention` | decimal, at least 0.5 and below 1 | No | The target retention with which it was given its date |
| `personalFactor` | decimal, above 0 and at most 1,000 | No | The personal factor with which it was given its date |
| `step` | number, at least 1 | No | In a fixed schedule, the step on which it is. Without it, it is the last step that is not longer than the days from `day` to `due`, or the first |
| `mastered` | boolean | No | It was [mastered](learning-model.md#mastery-and-exercise-levels). The default is `false` |
| `failing` | boolean | No | Its last failure has not been followed by a `correct` or `easy` answer. The default is `false` |
| `successes` | number | No | How many answers were `correct` or `easy`. The default is 0 |
| `failures` | number | No | How many were `incorrect`. The default is 0. A `partial` answer is in neither |
| `firstSeen` | day | No | The day on which it was seen for the first time |

`time` is when the data was saved by the program from which it comes, and not when it was converted. The same file
converted twice then gives the same events. If the file does not say when it was saved, it is the time of the last
answer in it. What that program stored in its own way goes in `extra`, so that the conversion can be repeated if it
improves. Before importing the file again, the earlier import is undone.

A baseline is where the history of its item starts. Its place in the logical order is that of `through`, and not that of
its own `order`, which only says when the data was saved. A reset that sorts after `through` covers it, and a change of
target retention that sorts after `through` applies to it, even if the data was saved later. What is recorded next about
the item sorts after the higher of `through` and `practiceThrough`. Its `day` counts as a day on which the item was
answered: an answer given here on that day is a [later answer on the same
day](learning-model.md#several-answers-on-the-same-day).

If an item has several baselines, they are sorted by `through`, then by their own `order`, then by `due`, with the
latest date first, and then as in the [logical order](#the-logical-order). The last one holds. If the ones just before
it say the same about the item, the first of that run holds instead: the item was not answered in the other program
between one and the next, and what was answered here in the meantime still counts. Two baselines say the same if they
have the same line in [the fingerprint](#the-fingerprint).

```json
{ "kind": "baseline", "time": 1799900000000, "item": "le-croissant", "day": 20820, "through": 1798886400000, "due": 20842, "stability": 21.504, "difficulty": 5.31, "model": "fsrs-6", "targetRetention": 0.9, "mastered": true, "successes": 6, "failures": 1, "firstSeen": 20760, "extra": { "box": 5 } }
```

### `prior-answer`

It informs only the [personal factor](learning-model.md#personalization). It never moves its item, because the baseline
already reflects it. If the log has an [answer](#answer) that counts, about the same item and with the same `time`, it
is the same one, and the prior answer is not taken into account. A reset covers prior answers as it covers the rest, but
a revised text does not: they say how well the learner recalls, and not what.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `item` | identifier | Yes | The item |
| `exercise` | identifier | No | The exercise |
| `day` | day | Yes | The study day |
| `result` | the same as in an [answer](#answer) | Yes | Its result |
| `milliseconds` | milliseconds | No | Time taken |
| `predictedRecall` | decimal, from 0 to 1 | No | The probability of recall that the model gave just before, without the personal factor. Without it, the answer says nothing about the factor |

```json
{ "kind": "prior-answer", "time": 1798886400000, "item": "le-croissant", "day": 20820, "result": "correct", "predictedRecall": 0.913 }
```

### `summary`

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `from` | day | Yes | First day of the period |
| `to` | day | Yes | Last day, which is included. It cannot be before `from` |
| `daysStudied` | number | No | On how many of those days there was study. If all of them, it is a streak |
| `milliseconds` | milliseconds | No | Time studied |
| `answers` | number | No | How many answers there were |
| `successes` | number | No | How many were `correct` or `easy` |
| `failures` | number | No | How many were `incorrect` |

```json
{ "kind": "summary", "time": 1799900000000, "from": 20700, "to": 20820, "daysStudied": 96, "milliseconds": 86400000, "answers": 7300, "successes": 6200, "failures": 900 }
```

## The fingerprint

The date of an item is chosen when it is answered, and stored with the answer. The `fingerprint` next to it says what
the device knew about the item at that moment. If the history of the item later turns out to be another one, the
fingerprint no longer matches, and the date is [computed again](architecture.md#late-events).

It is the CRC-32 of a text, written like the [checksum](#the-end-line). The text has one line for each earlier event
that changed what is known about the item. The line of the baseline goes first, if there is one, and the others follow
in the [logical order](#the-logical-order). Each line ends in a line feed:

| Event | Line |
| --- | --- |
| `baseline` | `baseline`, `due`, `step`, `stability`, `difficulty`, `successes`, `failures` |
| `introduction` | `introduction`, `order` |
| `answer` | `answer`, `order`, `result` |

The values are separated by one space and written as in the file, without quotation marks. One that is missing and has
no default is written as `-`. The result is that of the last amendment known now, if there is one, even if it is later
than the answer whose fingerprint is computed. No other kind of this version has a line.

These have no line either, because they changed nothing:

- What the program does not understand.
- What was voided, what belongs to a withdrawn exercise, what was recorded with an earlier version of a revised text,
  and what a reset covers.
- The baselines that do not hold, and the answers that the one that holds already reflects, according to its `through`
  and its `practiceThrough`.
- An introduction, if something was already known about the item.
- An answer with `counts` set to `false`, with `repeat`, or whose result is `not-asked`.
- An answer on the same `day` as the last one that changed the memory of the item, or its step in a fixed schedule. If
  there is none, on the same `day` as the baseline.
  This depends on the rule `sameDayRepeat`: with `failures-only`, the default, it has a line only if it is `incorrect`;
  with `count`, always; and with `ignore`, never.

There is one exception. With the rule `optionalPractice` set to `failures-only`, an answer in optional practice that is
not `incorrect` changes neither the memory nor the step of an item about which something was already known. It has a
line all the same, even if it is not the first of the day, because it can change the count of successes.

In the [first example](#a-small-example), the first answer comes after an introduction, so its fingerprint is that of
this text:

```text
introduction 1800000000000
```

If nothing was known, the text is empty and the fingerprint is `00000000`.

This is a longer one, with the default rules. The item has the baseline of the [example above](#baseline). On day 20833
it was answered twice, first right and then wrong. On day 20834 the answer was graded as wrong, but the learner said
that it was also right, and there is an amendment. The next answer has the fingerprint `bdae755a`, which is that of
this text:

```text
baseline 20842 - 21.504 5.31 6 1
answer 1800000060000 correct
answer 1800000120000 incorrect
answer 1800090000000 correct
```

## How the format grows

With two devices, one is always updated first, so an older engine will find events that it does not know. It never
loses or alters them:

| It finds | What it does |
| --- | --- |
| A field that it does not know, in an event that it knows | It keeps the field, returns it with the event and uses the rest |
| A kind of event that it does not know | It keeps the event and returns it as it was. It warns that it needs an update, because its dates may differ from those of the other device. With `"skippable": true`, it does not warn |
| A value that it does not know where the format has a closed list, a setting that it does not know, or a field that it does not know inside the `answer` of an amendment, the `assessment` of an answer, the `range` of a void or an activity of `planChanges` | The same as with a kind that it does not know. The event is not understood, and its fields are kept as they came |
| An answer or a baseline with a `model` that it does not know | It uses the event and computes with its own model. It warns too |
| A header with a higher `format` | It does not open the file and does not modify it. The app needs an update |

An engine recognizes the [fields of every event](#fields-of-every-event) even in a kind that it does not know. It can
therefore merge the event, give it an `origin` and undo the file that brought it. A field called `item` also means the
same in every kind, so that what is recorded later about the item sorts after an event that is not understood.

In exchange, whoever changes the format follows these rules:

1. A field never changes its type or its meaning, its limits never widen, and its name is never used for something else.
   The same goes for the value of a setting. A required field stays required.
2. A new field is added to an existing kind only if an engine that ignores it still computes the same dates. Otherwise,
   a new kind is added.
3. A new kind has `"skippable": true` only if ignoring it changes no dates.
4. `format` goes up only if an older engine could not even keep the events safely.
5. The way to compute the checksum does not change within a `format`. Neither do the lines of the fingerprint for the
   kinds that exist, because a change would move every date at once. A new kind can bring a line of its own.

## Problems in a file

Reading a file never fails. It gives what could be read and a list of problems, each with its line. Messages name the
field at fault and never quote its value, because a history is private.

| Problem | What it means | Line | What is given |
| --- | --- | --- | --- |
| It is not a progress file | No line in it is a correct header, or an event that can be read. It can be another kind of file, or still be compressed | The first | Nothing |
| Newer format | A header has a higher `format` | That header | Nothing. Nobody knows then of which study the file is, and the program says that it has to be updated |
| Damaged header | The header is missing or is not correct, so the study and the course are unknown | Where it should be or, if it was lost together with the end line before it, the next end line | The events, without a header |
| Damaged event | A line is not well-formed JSON, lacks a required field, repeats one or has a value that is not accepted | That one | The other events |
| Cut short | The end line is missing or is not correct | The end line that is not correct or is that of another log, the header of the next log or, if there is neither, the last line of the file | The events that are there |
| Altered | The count or the checksum does not match. Any of the events may be wrong, also those that can be read | The end line | The events that can be read |
| Missing logs | The file has fewer logs than it says. If several are missing together, there is one problem, and it names the first | The header found in place of the missing one or, if there is none, the last line of the file | Those that are there |
