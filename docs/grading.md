# Grading

This document describes how Retentiva turns a learner's response into a result, and what that result means for memory.
This document specifies the engine's behavior. It does not state what is implemented; see the status note in the
[README](../README.md). What follows from a result is described in [Learning model](learning-model.md), and the exercise
fields named here in [Course format](course-format.md). An **item** is the smallest thing that is learned and reviewed,
and the **host app** is the app that embeds the engine.

## Result values

Grading asks two questions in order: did the learner recall it, and if so, how hard was it? The order matters. If
something forgotten is recorded as `partial`, the memory model takes it as recalled and moves the next review further
away instead of bringing the item back the next day.

The last column of the table is the rating that the memory model receives. *Again*, *Hard*, *Good* and *Easy* are the
four ratings of FSRS-6.

| Result | Meaning | FSRS-6 rating |
| --- | --- | --- |
| `correct` | The answer is right | Good |
| `partial` | The learner **recalled it**, but with hesitation, with a single hint or with a slip that is not what the question tests, such as a missing accent | Hard |
| `incorrect` | The learner did not know it, needed more than one hint or left it blank. Half an answer is also `incorrect`, unless the exercise says how much is enough | Again |
| `not-asked` | The answer is correct, but the exercise asks for a different one | None. It is stored, and the learner tries again |
| `easy` | The learner recalled it without effort. Only self-assessment gives this result | Easy |

- **`easy` counts as `correct`** for [mastery](learning-model.md#mastery-and-exercise-levels).
- **Hints lower the result.** With one hint, the result is at most `partial`. With more than one, it is `incorrect`.
- **Learners can mark an answer as doubtful,** and a right answer then becomes `partial`. When the engine grades, it
  does not ask about doubt, because judging one's own knowledge can change what is remembered.
- **Speed does not affect the result.** Time is used only to plan the day. Using speed to infer knowledge has shown no
  clear advantage.

## Written answers

The `answerKind` of a `short-answer` exercise says how strictly to read the response. The default is `word`.

| `answerKind` | Not a mistake | `partial` | `incorrect` |
| --- | --- | --- | --- |
| `word` | Case and spacing | A wrong accent or hyphen, or a typo | Anything else, including another real word |
| `sentence` | The same, and equivalent forms | Whatever the language plug-in decides | Grammar mistakes |
| `dictation` | The same | A few wrong words. Each word is graded | Many wrong words |
| `number` | Another way of writing the same number | Never | Any other number |
| `exact` | Case and spacing | Never | Anything else |

The language plug-in sets the limit between a few wrong words and many in a dictation.

A number is never forgiven, because one wrong digit is a different fact. If the author lists `confusables`, feedback can
say what the wrong value stands for.

A gap that the learner types, in a `gap-fill` exercise, follows the rules of `word`. A gap that the learner fills by
choosing from `distractors` or `gapOptions` must match an accepted answer exactly. `nearMisses` lists responses that are
graded `partial`, and it applies to every gap of the exercise.

If the accent is what the exercise teaches, the author sets `"trains": "accents"`, and a wrong accent is `incorrect`.
Otherwise it is `partial` and not `correct` with a warning, because the accent is part of the word.

### Order of checks

A word is compared from the closest match to the most distant. The first check that applies decides.

| Order | The response is | Example | Result |
| --- | --- | --- | --- |
| 1 | An accepted answer | `Bibliothèque` for `bibliothèque` | `correct` |
| 2 | An equivalent form, according to the language plug-in | `color` for `colour` | `correct` |
| 3 | Another correct answer, listed in `validButNotAsked` | `automobile` when `voiture` is asked for | `not-asked` |
| 4 | Different only in its accents | `bibliotheque` for `bibliothèque` | `partial`, or `incorrect` with `"trains": "accents"` |
| 5 | Different only in a hyphen | `grand mère` for `grand-mère` | `partial` |
| 6 | A typo that does not form another word, number, date or negation | `bibliothèqe` for `bibliothèque` | `partial` |
| 7 | Anything else | `poison` for `poisson` | `incorrect` |

The last example is one letter away from the answer, but *poison* is another French word, so check 6 does not apply. The
engine carries no dictionary, so recognizing other real words depends on the language plug-in.

People make typing errors even when they copy a text, so a typo does not show that the answer is unknown. No known study
says how many letters to forgive, and this specification does not fix a number.

## Languages as plug-ins

The engine contains no vocabulary and no grammar. A **language plug-in**, supplied by the host app, implements the
[`Language`](architecture.md#extension-points) interface. It provides three things:

- the forms that are equivalent, such as *colour* and *color*;
- the words that are easily confused, such as *its* and *it's*;
- optionally, full grading of a sentence or a dictation. It receives the text and returns the result, its parts and an
  explanation.

The `grader` [rule](course-format.md#rules) names the plug-in for a course or a section. Without one, the engine handles
case, spacing, accents, hyphens and typos. Sentences and dictations are graded entirely by the plug-in. A `sentence` or
`dictation` exercise to which no `grader` applies is therefore an [error](course-format.md#errors) in the course.

## Exercises with several parts

A gap-fill exercise with four gaps, or a matching exercise with five pairs, gives one result: `correct` only if every
part is right. If no part is wrong but at least one is `partial`, the result is `partial`. The engine also stores which
parts were right.

Half an answer is `incorrect`, not `partial`, because `partial` would tell the model that the item was recalled. This
has a cost. If each of four gaps is known with a probability of 0.9 and they are independent, all four are right only
66% of the time, and the item looks harder to remember than it is. The validator therefore warns about exercises with
many gaps.

### Question sets

A `question-set` groups several questions about one reading. The learner answers them together, and they count as **one
answer** to the item. The engine also stores which questions were right.

| Field | Meaning |
| --- | --- |
| `passMark` | How many questions must be right for the result to be `correct` |
| `nearPassMark` | Optional. How many questions must be right for the result to be `partial`. With fewer, it is `incorrect` |
| `marks`, in each question | What the question is worth in an exam |

Most courses should leave `nearPassMark` out: getting half of the questions right is not the same as having remembered.

## Self-assessment

In a `self-assessed` exercise the learner answers aloud or in their head, sees the answer and judges the attempt. The
engine asks two separate questions:

1. **Did you know it?** If not, the result is `incorrect` and there is no second question.
2. **Was it hard?** This separates `partial` from `correct` and, when it took no effort, `easy`.

Separate questions keep "hard" from being chosen for something that was not known, which would move the item away
instead of bringing it back.

Learners tend to be generous with themselves. In one [published comparison](evidence.md#automatic-grading), they
accepted 42% of their own wrong or incomplete answers, against 18% for a simple program. The engine therefore grades by
itself whenever the exercise allows it.

## Learner appeals

Automatic grading also fails in the other direction: the same program rejected 26% of the correct answers. A learner
who disagrees can say **"my answer is also right"**. The result changes at once, and the engine records an `amendment`
event. The original answer is not erased, and the amendment stays in the history, so the course can later be checked
against it.

If a new version of the course accepts a response that it used to reject, earlier answers with that response become
valid, each through its own amendment. This is one reason why the engine stores the response and not only the result.

An amendment recomputes only the item it affects.

## Retired and faulty questions

Removing a question from use is not the same as saying that it was wrong.

| Case | How it is recorded | Asked again | Earlier answers |
| --- | --- | --- | --- |
| The question is no longer needed | `"retired": true` in the course | No | Still count |
| The question was faulty | A `withdrawal` [event](architecture.md#event-kinds), with the reason | No | Stop counting |

Answers to a retired question still show what the learner knew. Answers to a faulty one do not, so the item is
recomputed without them. They stay in the log.

A change in the text is a third case. If a passage is revised, answers given with earlier versions stop counting for
the items that depend on it. If the author marks the change as a correction, such as a fixed typo, nothing changes for
the learner.

## Support for these rules

The categories and the sources are in [Evidence](evidence.md#how-to-read-this-review).

| Rule | Support |
| --- | --- |
| The engine grades whenever it can | Moderate |
| Accents and typos are `partial` | Design choice |
| Incomplete answers are `incorrect` | Design choice |
| Self-assessment in two questions | Design choice |
| An answer marked as doubtful is `partial` | Weak. Doubtful answers are forgotten more often, but no known study shows that reviewing them sooner helps |
| One hint gives at most `partial`, and more than one gives `incorrect` | Mixed evidence on hints. The results are a design choice |
