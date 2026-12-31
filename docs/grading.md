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
  Looking at a text that was not in view counts as one hint, and reading one that the exercise shows does not.
- **Learners can mark an answer as doubtful,** and a right answer then becomes `partial`. When the engine grades, it
  does not ask about doubt, because judging one's own knowledge can change what is remembered.
- **What was left blank is `incorrect`,** whatever else there is. If its parts are stored, as those of a `question-set`,
  each one is `incorrect` too.
- **The other conditions only lower a result.** What was `incorrect` or `not-asked` on its own stays as it was. They
  are of the whole answer: each part is stored with what it was worth without them.
- **Speed does not affect the result.** Time is used only to plan the day. Whether speed by itself shows how well
  something is known has not been tested.

## Written answers

The `answerKind` of a `short-answer` exercise says how strictly to read the response. The default is `word`.

| `answerKind` | Not a mistake | `partial` | `incorrect` |
| --- | --- | --- | --- |
| `word` | Case, spacing and punctuation | A wrong accent or hyphen, or a typing error | Anything else, including another real word |
| `sentence` | The same, and equivalent forms | Whatever the language plug-in decides | Grammar mistakes |
| `dictation` | The same | A few wrong words. Each word is graded | Many wrong words |
| `number` | Another [way of writing the same number](#numbers), with its unit or without it. In letters, also a wrong accent or hyphen | Never | Any other number |
| `exact` | Case and spacing | Never | Anything else |

The language plug-in sets the limit between a few wrong words and many in a dictation. A `sentence` and a `dictation`
are graded by the plug-in alone, so what the table says is not a mistake there is up to it: the engine forgives nothing,
not even case, spacing or punctuation.

A gap that the learner types, in a `gap-fill` exercise, follows the rules of `word`. A gap that the learner fills by
choosing from `distractors` or `gapOptions` must match an accepted answer exactly: what is chosen has no typing errors.
Anything that is not among the words offered was typed, unless it is one of them with another capital letter or an extra
space, which phones add by themselves. `nearMisses` lists responses that are graded `partial`, and it
applies to every gap of the exercise.

If the accent is what the exercise teaches, the author sets `"trains": "accents"`, and a wrong accent is `incorrect`. So
is leaving out the letter that has it: `bibliothque`. Writing `œ` or `ß` with two letters is still `partial`, as in
`Füsse` for `Füße`, because no accent is wrong. Without `trains`, a wrong accent is `partial`, and not `correct` with a
warning, because the accent is part of the word.

`word` does not look at everything. Where it is not enough:

- **If a sign is what is asked for, use `exact`.** It tells a blood type `A-` from `A`, an ion `Cl-` from `Cl`, `n!`
  from `n`, `f'(x)` from `f(x)`, and an interval `[0, 1)` from `(0, 1]`. Punctuation counts too.
- **No kind looks at capital letters,** and `exact` takes `CO` for `Co`. If they change the answer, as in `mW` and `MW`,
  use a `choice`. In a `sentence`, a language plug-in can look at them.

### What is the same text

The same text can be stored in several ways, depending on the keyboard and the system. None of this is a mistake in any
exercise, `exact` included, but a `sentence` and a `dictation` reach the [plug-in](#languages-as-plug-ins) as written:

- an accent stored apart from its letter, and the cedilla that old keyboards put under the Romanian `ș` and `ț`;
- wide letters, invisible characters and the digits of other scripts, with their signs;
- hyphens and apostrophes of any shape, quotation marks, straight or curly, and the two signs of a degree, `°` and `º`;
- a capital letter that is written with two, as in `STRASSE`;
- spaces in a script that does not need them, such as those of Chinese, Japanese or Thai.

Letters are compared one by one with tables that the engine carries, so every device gives the same result.

**What is an accent.** The marks of Latin, Greek and Cyrillic letters, and the vowels of Hebrew and Arabic. A mark that
makes another letter is not: that of `й`, or those of Japanese, Thai or Hindi. What else can be written in two ways in a
language, such as the `ی` and the `ي` of Persian and Arabic, the author lists or a [plug-in](#languages-as-plug-ins)
knows.

A word ends at a space or at a punctuation mark. A hyphen or an apostrophe joins two words. If the accepted answer has
nothing but punctuation, punctuation is compared.

Except in `exact`, what a keyboard lacks can be typed in another way, and an abbreviation can lack its periods, its
spaces or both:

| Accepted | The same | Not the same |
| --- | --- | --- |
| `E = mc²` | `E = mc^2` | `E = mc2` |
| `25 m²` | `25 m2` | `25 m` |
| `x ≥ 5` | `x >= 5` | `x > 5` |
| `a ≠ b` | `a != b` | `a = b` |
| `Ca²⁺` | `Ca2+` | `Ca2` |
| `2½` | `2 1/2` | `21/2` |
| `2 × 3` | `2 x 3` | `2 3` |
| `XIXᵉ siècle` | `XIXe siècle` | `XXe siècle` |
| `10:30 a. m.` | `10:30 am` | `10:30 pm` |
| `J. K. Rowling` | `J K Rowling` | `K. Rowling` |
| `52 av. J.-C.` | `52 av. JC` | `52 ap. J.-C.` |
| `9.8`, a number in `m s⁻²` | `9.8 m s-2` | `9.8 m s2` |
| `C♯` | `C#` | `C` |
| `F = m·a` | `F = m a` | `F = ma` |
| `XX век` | `ХХ век` | `XIX век` |
| `¹⁴C` | `14C` | `C14` |

In a formula, a `·` with a number, a letter on its own or a bracket on one side, and one of those, a word or a root sign
on the other, is the sign `×`, also without spaces. Between such things, unless both are numbers, `·`, `×`, `*`, a `.`
and a space are all the product, so `2·π·r` is `2 π r` and `m.ΔT` is `m·ΔT`, and a course that tells the dot product
from the cross product needs `exact`. Between two words, as in `col·legi` or `ΔH·ΔS`, the `·` is not a sign.

What is answered can also have an `x` with a space on each side for that sign. In an accepted answer such an `x` is the
letter, so an author writes `·` or `×`. A course that tells `2H` from `²H` needs `exact` too, because a mass number can
be typed as `14C` is.

**Signs** such as `+` or `%` are not punctuation: `C++` is not `C`. If the accepted answer has the sign of an operation,
such as `=`, `×` or a `+` between two things, it is a formula, and so is a power without words of four letters or more.
Then a hyphen is a minus sign, unless it is next to one of those words. If it has the real minus sign, `−`, every hyphen
is one. The brackets with an operation inside count too, and so does the prime of a derivative. A bracket with a hyphen
between a single small letter and a digit or another single letter, as in `2(x - 1)`, also makes a formula, unless
hyphens without spaces join them to a word, as in `(a-t-il)`. So does a negative base with its exponent, as in `(-2)²`.
In a formula, `²` cannot be written as `2`:

| Accepted | The same | Not the same |
| --- | --- | --- |
| `y = -cos(x)` | `y = - cos x` | `y = cos x` |
| `y = 2(x + 1)` | `y=2(x+1)` | `y = 2x + 1` |
| `f'(x) = 2x` | `f’(x) = 2x` | `f(x) = 2x` |
| `(-2)²` | `(-2)^2` | `-2²` |

Anywhere else, what a hyphen says depends on what is next to it, because keyboards write all of them with the same key:

| Where the hyphen is | What it is | Without it |
| --- | --- | --- |
| Next to a sign or a bracket, before a number, or between two single letters or two numbers | A minus sign or a range | `f(x)` for `f(-x)` is `incorrect` |
| Between two words, or a word and a number, without a space on some side | It joins them | `covid 19` for `covid-19` is `partial` |
| At one end of a word of one or two letters, or after a capital letter | Nobody knows: a charge, an ending or a minus sign | `Cl` for `Cl-` is `partial` |
| Anywhere else, such as between two words with a space on each side, or before what somebody says | A dash, which is punctuation | `Paris, Lyon` for `Paris - Lyon` is `correct` |

Without any other sign, `sin x - cos x` has a dash. Write it with the real minus sign, or as part of a formula. That of
`-sin x` is a minus sign.

### Order of checks

A word is compared from the closest match to the most distant. The first check that applies decides.

| Order | The response is | Example | Result |
| --- | --- | --- | --- |
| 1 | An accepted answer | `Bibliothèque` for `bibliothèque` | `correct` |
| 2 | Another correct answer, listed in `validButNotAsked` | `automobile` for `voiture` | `not-asked` |
| 3 | One that the author says comes close, in the `nearMisses` of a gap | `voitures` for `voiture` | `partial` |
| 4 | One that the author says is easily confused, in `confusables` | `ou` for `où` | `incorrect` |
| 5 | An equivalent form, according to the language plug-in | `color` for `colour` | `correct` |
| 6 | Different only in its accents | `bibliotheque` for `bibliothèque` | `partial`, or `incorrect` with `"trains": "accents"` |
| 7 | Different only in a hyphen or an apostrophe | `grand mère` for `grand-mère` | `partial` |
| 8 | Different only in a [typing error](#typing-errors) | `bibliothèqe` for `bibliothèque` | `partial` |
| 9 | Another correct answer, with one of these slips | `automoble` for `voiture` | `not-asked` |
| 10 | Anything else | `poison` for `poisson` | `incorrect` |

What the author lists goes before what the plug-in says, because the author knows what the exercise is for: one that
teaches how a word is spelled in one country can list the spelling of another as `validButNotAsked`. A value of
`confusables` is `incorrect` even if it looks like a slip.

A response with several slips has the last of their reasons: `la bas` for `là-bas` is `partial`, because of the hyphen.
One accepted answer is enough: if a response is one slip away from two of them, the slightest slip decides. With
`"trains": "accents"`, a wrong accent is the reason whatever else there is.
The plug-in is also asked about the forms that are equivalent to those in `validButNotAsked`, which are `not-asked` too.

In checks 6 to 9, a slip that makes [another word](#other-words) is not a slip. The last example is one letter away from
the answer, but *poison* is another French word.

### Typing errors

People make typing errors even when they copy a text, so a typing error does not show that the answer is unknown. No
known study says how many letters to forgive. This is a design choice, and it looks at each word on its own:

- **One change in each word:** a letter that is missing, that is not needed or that is another one, or two letters that
  changed places.
- **Only in words of five letters or more,** both what was written and what was expected. In a shorter one, changing a
  letter usually gives another word: `casa` and `cosa`, or `three` and `tree`.
- **The first letter has to be right.** Many languages say no there: `legal` and `ilegal`.
- **The last letter has to be right.** Many languages say there who, how many or when: `gata`, `gato` and `gatas`. A
  mistake in an ending is almost never a slip of the finger.
- **An accent counts as a change,** so a word has a typing error or a wrong accent, not both.
- **Never a digit, a Roman numeral, or a word too many or too few.** `XVII` is not `XVIII`, and `XVIIe` is not
  `XVIIIe`.
- **Never in scripts in which one character is often a word,** such as Chinese, Japanese, Thai or Korean.
- **Two words of the same kind can be one letter apart,** such as the months `junio` and `julio`, and the engine cannot
  know it. The author puts the other one in [`confusables`](course-format.md#short-answer), or the course uses both.

Some typing errors are rejected because of this. A learner who does not agree can [say so](#learner-appeals). The other
way round, accepting another word, teaches a mistake and nobody notices it.

### Other words

The engine carries no dictionary. Two things tell it that what looks like a slip is another word:

- **The course.** A word that appears in its readings, their examples, its introductions or the right answers of any
  exercise is a word, and not another one with a typing error. In a course that uses `poison`, it is not `poisson`.
  Accents and hyphens are too often left out of a text to trust it, so with them only one thing counts: that some
  exercise asks for exactly what was written. If one asks for `a` and another for `à`, they are two words.
- **The language plug-in,** if there is one. It is asked about accents, hyphens and typing errors.

An accepted answer that is only a slip of the one before it, such as the same word without its accent, does not make a
word of it. A word that a passage had before a [change](course-format.md#changes) is still a word.

### Numbers

A digit is never forgiven, because one wrong digit is a different fact. The same number can be written in several ways,
in any kind of answer except `exact`:

- with zeros in front: `07` is `7`;
- with zeros at the end of the decimals, but only with `"answerKind": "number"` or next to `%`, `°` or the sign of a
  currency: `5,00 €` is `5 €`. In a `word`, section 5.10 is not section 5.1, nor is `2,50 euros` the same as
  `2,5 euros`. A quantity with its unit, such as `2,50 euros` or `1,80 m`, goes better with `number` and its `unit`;
- with a space, a comma, a period or an apostrophe between the thousands: `12 000`, `1,234,567`;
- with a comma or a period before the decimals, if it cannot be anything else: `3,14` is `3.14`;
- in a date, with a slash, a hyphen or a period: `12/05/1978` is `12-5-1978`. The order of the day and the month is that
  of the answer.

In some languages `1.000` is a thousand, and in others it is one. When a number can be read in two ways, the first of
these that says something decides:

1. how the accepted answers of the exercise are written;
2. the language plug-in;
3. the app, if it says it when it opens the course;
4. the `language` of the course, if it writes them in the same way everywhere: `1,000` is a thousand in `en`. It says
   nothing in `es`, because it depends on the country. Nor if the course has `teaches` and the two languages do not have
   the same usual sign, or one of them has none, because the answers can be in that one;
5. how the texts of the course are written. Only a number that cannot be anything else says it, such as `1.234,5`,
   `1,234,567` or `12,5 %`. In `Article 9.3` or `at 10.30`, the period is not that of a number with decimals.

If none of them does, the response is `incorrect`, unless it is written like the answer. The engine never accepts a
number that could be another one. Nor does it calculate: `1/2` is not `0.5`, `1e3` is not `1000`, and `seven` is `7`
only if the author lists both.

With `"answerKind": "number"`, the `unit` of the exercise can be written, before or after the number, or left out. Its
capital letters, its accents and its periods do not count, and `m2` is `m²`. Any other unit is wrong, also in singular:
if the unit is `years` and the answer is 1, list `1 year` too. If the author lists `confusables`, feedback can say what
the wrong value stands for.

## Languages as plug-ins

The engine contains no vocabulary and no grammar. A **language plug-in**, supplied by the host app, implements the
[`Language`](architecture.md#extension-points) interface. Each of these can be left out:

- the forms that are equivalent, such as *colour* and *color*;
- whether what looks like a slip is another word, such as *its* for *it's*, *a* for *à* or *poison* for *poisson*;
- the sign that goes before the decimals;
- full grading of a sentence or a dictation. It receives the text and returns the result, its parts and an explanation.

In a word, a plug-in cannot make right what the author lists as wrong, or wrong what the author accepts. Nor can it say
that something was easy, because only the learner knows it.

The `grader` [rule](course-format.md#rules) names the plug-in for a course or a section. Without one, the engine handles
case, spacing, accents, hyphens, numbers and typing errors. Sentences and dictations are graded entirely by the plug-in.
A `sentence` or `dictation` exercise to which no `grader` applies is therefore an [error](course-format.md#errors) in
the course. A plug-in can also leave them out. Then those exercises cannot be used, and the app has to ask before
showing one.

## Exercises with several parts

A gap-fill exercise with four gaps, or a matching exercise with five pairs, gives one result: `correct` only if every
part is right. If no part is wrong but at least one is `partial`, the result is `partial`. The engine also stores which
parts were right.

What a learner chooses from is shown in an [order drawn by chance](plan-and-session.md#shuffling): the options of a
`choice`, the words of a gap, the right sides or the entries of a `match` and the steps of an `order`. Only `keepOrder`
leaves the options as they are in the course. The result does not depend on the order in which they were shown, because
the response is [what the learner saw and not its position](progress-format.md#responses).

Two parts that nobody can tell apart can change places. In a `match`, two pairs with the same text on the left accept
what goes with either of them. In an `order`, two steps with the same text are the same step.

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

Only the questions that are `correct` or `easy` count towards these numbers. If they reach `passMark` only with the help
of those that are `partial`, the result is `partial`. If a question is `not-asked` and the result depends on it, the
whole set is `not-asked`, and the learner tries again.

The hints and the doubt are of the whole answer: two hints in two questions make the set `incorrect`, however many are
right.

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

## What grading says

Besides the result, grading gives what an app needs in order to explain it. It is data, not a sentence for the learner:

- **The reason,** from the list below.
- **What lowered the result,** if something did: `BLANK`, `HINT`, `HINTS` if there was more than one, `LOOKED_AT_TEXT`
  or `DOUBT`.
- **The solution,** with the shape of the response. Of several accepted answers, it is the one that looks most like what
  was written. It is `null` if the answer is not a text, as in an exercise that only has `answerMedia`.
- **Each part** of an exercise with several: gaps, pairs, steps or questions, with its own result, reason and solution.
  Of a dictation, only the result of each word.
- **The differences** between what was written and the solution, word by word. The kind of each one is `SAME`,
  `ACCENTS`, `HYPHEN`, `TYPO`, `CHANGED`, `MISSING` or `EXTRA`. A word that is not the same has them letter by letter
  too: `SAME`, `ACCENT`, `CHANGED`, `MISSING` or `EXTRA`. In an exercise with parts, they are in each part.

| Reason | Meaning |
| --- | --- |
| `ACCEPTED` | It is an accepted answer, or all its parts are |
| `EQUIVALENT` | The language plug-in says that it is another way of writing an accepted answer |
| `NOT_ASKED` | It is right, but something else was asked for |
| `NEAR_MISS` | The course says that it comes close |
| `ACCENTS` | An accent is wrong |
| `HYPHEN` | A hyphen or an apostrophe is wrong |
| `TYPO` | A word has a typing error |
| `ANOTHER_WORD` | It looks like an accepted answer, but it is another word |
| `CONFUSABLE` | The course says that it is easily confused with the answer, and grading says which one of the list it is |
| `DIFFERENT` | It is not an accepted answer |
| `PARTS` | Some of its parts are not right. Each one has its own reason |
| `BLANK` | It was left blank |
| `LANGUAGE` | The language plug-in graded it, and can have an explanation |
| `LEARNER` | The learner judged it |

What the course says about an exercise, such as its `explanation`, its `answerMedia`, its citations or why an option is
wrong, is in the course.

A response that does not have the [shape of its exercise](progress-format.md#responses) is a mistake of the app, and
never one of the learner: it is an error, and there is no result.

## Learner appeals

Automatic grading also fails in the other direction: the same program rejected 26% of the correct answers. A learner
who disagrees can say **"my answer is also right"**. The result changes at once, and the engine records an `amendment`
event. The original answer is not erased, and the amendment stays in the history, so the course can later be checked
against it. The engine lists what was appealed, the most frequent first, for whoever writes the course.

- **The new result is what it would have been if the response were right,** with its hints and its doubt. With one hint
  it is `partial`.
- **Only what was written can be appealed.** Choosing the wrong option leaves nothing to discuss. If a question is
  wrong, it is [withdrawn](#retired-and-faulty-questions).
- **A dictation cannot be appealed,** because what is heard is what has to be written.
- **A gap from another version of the course cannot be appealed.** It may have offered words then, and nobody knows
  whether the word was typed or chosen.
- **In an exercise with several parts,** the learner appeals all those that were written, or only some of them. Each of
  the others is worth the better of what it was and what [grading it again](#when-the-course-changes) gives now. If the
  whole would be worth the same, there is nothing to record.
- **One appeal adds to another.** The parts that the learner named before, in an amendment that was not undone, go with
  the new ones. Those that the exercise no longer has are left out.

An amendment recomputes only the item it affects.

## When the course changes

If a new version of the course accepts a response that it used to reject, earlier answers with that response become
valid, each through its own amendment. This is one reason why the engine stores the response and not only the result.

The app asks for it when it opens a new version of the course or of the engine. Every answer that was not right is
graded again, with the hints and the doubt that it had:

- **Results only get better.** What is no longer accepted counts from then on, and not for what was already answered.
  From `incorrect`, a result can become `not-asked`, which counts for nothing, `partial` or `correct`. What was
  `not-asked` only changes to `correct`.
- **In a `question-set`, each question is worth the better of what it was and what it is worth now,** and the set is
  scored with that. So a question that is accepted now is not cancelled by another that no longer is. A question is
  compared as a whole, also if it has several parts. An `order`, a `match` or a `gap-fill` that is not in a set is
  graded only as the course is now: the best of each step of an `order` could make right an order that never was.
- **What the learner decided stays:** what was appealed, and a correction of the course that was undone on its own. One
  that was undone with everything else of some hour or of a file is made again.
- **The best result that was recorded is the one that holds.** If a device that did not know it recorded a worse one
  later, the best one is recorded again. If two devices made the same correction, each on its own, it is there twice,
  and both have to be undone.
- **What does not count is left alone:** exercises that were withdrawn, earlier versions of a revised text, items that
  were started over and repetitions within a session.
- **Doing it again gives nothing new,** also on another device. An answer that was graded or amended with a newer
  version of the course, or of the engine, is left for a device that has it. The best result that was already recorded
  holds all the same.

Some answers cannot be graded again, and stay as they were. In doubt, nothing is changed: a mistake that stays brings a
review too soon, and a wrong correction stores for good that the learner knew it.

- **Those that chose an option that is not there any more,** and those that only the learner can judge.
- **Those of a `match` from another version of the course.** They have what goes with each pair by its position, and the
  pairs can have moved.
- **Those of a `gap-fill` with several gaps from another version,** for the same reason, unless a single gap gets
  better, none gets worse and there are as many as before. In a `question-set` what each gap was worth is not stored, so
  they always stay as they were.
- **Those of a `true-false` or a `spot-error` from another version,** because what they say depends on a text that may
  have changed.
- **In a gap from another version that offers no words now, a word that would be worth more than before,** unless it
  looks the same as an answer or a near miss of the author, capital letters and punctuation included. It could have been
  chosen among words that are not offered any more, and what is chosen is not forgiven anything.
- **What looks like a slip, if the course asks for a language plug-in and the app has not given it.** The plug-in could
  say that it is another word.

If the author puts the pairs, the entries or the gaps of a published exercise in another order, the validator
[warns](course-format.md#warnings) about it.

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
| Accents and typing errors are `partial` | Design choice |
| How many letters are forgiven, and where | Design choice. No known study gives a number |
| A course says what is another word | Design choice |
| Looking at the text counts as a hint | Design choice |
| Incomplete answers are `incorrect` | Design choice |
| Self-assessment in two questions | Design choice |
| An answer marked as doubtful is `partial` | Weak. Doubtful answers are forgotten more often, but no known study shows that reviewing them sooner helps |
| One hint gives at most `partial`, and more than one gives `incorrect` | Mixed evidence on hints. The results are a design choice |
