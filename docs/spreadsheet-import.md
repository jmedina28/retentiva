# Spreadsheet import

A list of questions and answers in a spreadsheet can be used as a course. Save it as CSV, with one question per row.
Each row becomes an [item](course-format.md#item) with one exercise.

This is the quickest way to start, and also the one that teaches least: every item has a single exercise, and there are
no readings. A spreadsheet can be [converted](#check-and-convert) into a course file and extended from there.

- [The smallest sheet](#the-smallest-sheet)
- [Columns](#columns)
- [Settings](#settings)
- [Identifiers](#identifiers)
- [Saving the file](#saving-the-file)
- [Check and convert](#check-and-convert)

## The smallest sheet

Two columns are enough. The first one is the question and the second one is the answer:

```csv
What is the capital of France?,Paris
What is the capital of Australia?,Canberra
```

The learner answers aloud or mentally, sees the answer and judges the attempt.

## Columns

With more than two columns, the first row says what each one is. The order does not matter, and neither do capital
letters.

```csv
id,question,answer,other answer,wrong 1,wrong 2,explanation,section,type
australia,What is the capital of Australia?,Canberra,,Sydney,Melbourne,Sydney is larger.,Oceania,
greece,Write the capital of Greece,Athens,,,,,Europe,short-answer
seine,Which river flows through Paris?,The Seine,Seine,,,,Europe > Rivers,short-answer
```

| Column | What it holds |
| --- | --- |
| `question` | The question. Required |
| `answer` | The answer. Required |
| `id` | The identifier of the item. See [Identifiers](#identifiers) |
| `other answer` | Another answer that is also accepted. There can be several columns: `other answer 1`, `other answer 2`. One answer in each cell: `walk / stroll` in one cell is a single answer, and whoever writes `walk` is marked wrong |
| `wrong` | A wrong option. There can be several columns: `wrong 1`, `wrong 2`. With them, the learner chooses among the options |
| `explanation` | Shown with the correction |
| `section` | The section of the item. `Europe > Rivers` is a section inside another one |
| `tags` | Labels, separated by commas |
| `type` | How the question is answered: [`self-assessed`](course-format.md#self-assessed), [`short-answer`](course-format.md#short-answer) or [`choice`](course-format.md#choice). Without it, rows with wrong options are `choice` and the rest are `self-assessed` |
| `retired` | `yes` if the question is no longer asked |
| `extra` and a name | Data that only its author or an app needs, such as `extra page`. It goes in the [`extra`](course-format.md#the-extra-field) field of the item |

- An unknown column is an error, so that a misspelled title is noticed. With only two columns, the titles can be left
  out. If just one of the first two cells is a title, as in a list of words that starts with `question,pregunta`, it is
  an error too: add a row with the titles `question` and `answer` above it.
- The options of a `choice` are shown in random order, so it does not matter that the correct one comes first. If their
  order matters, [convert the sheet](#check-and-convert) and set [`keepOrder`](course-format.md#choice).
- A row with wrong options has a single answer, so it cannot have an `other answer` too.
- In a `self-assessed` row, the other answers are shown together with the first one, as in `The Seine / Seine`.
- The level of a `choice` is `recognize`. The level of the other two types is `recall`.
- A section is identified by its name, which needs a letter, a digit or a symbol. **Renaming a section starts a new
  one,** and the validator does not report it. The items keep their progress, but the settings that a learner had for
  the section start again, and so does what the engine had learned about that learner in it.
- A section can be inside 20 others at most.
- The titles go only once. If they are repeated further down, as when a sheet is pasted below another one, it is an
  error.
- Blank rows are ignored.
- In a sheet, `short-answer` forgives small slips. For abbreviations and names of drugs use wrong options, or
  [convert the sheet](#check-and-convert) and use [`exact`](course-format.md#short-answer).

**Vocabulary.** Put the reading of a word in `explanation`, to show it with the correction, and also in `other answer`
if writing it is right. For a sentence with a gap, write `___` in the question: `[[1]]` only works in a course file. A
sheet cannot keep the two directions of a word apart: [convert it](#check-and-convert) and give both items the same
`group`. From then on, the course is edited in that file and not in the sheet.

## Settings

Rows above the titles can describe the whole sheet. The first cell holds the name of the setting, ending in a colon, and
the second one its value. A sheet with settings needs the row of titles below them:

```csv
name:,Capitals of the world
id:,capitals
language:,en
version:,2027-01-15
license:,CC0-1.0
attribution:,Questions written for this example.
type:,short-answer
id,question,answer
france,What is the capital of France?,Paris
```

| Setting | What it says |
| --- | --- |
| `name`, `id`, `language`, `teaches`, `version`, `license`, `attribution` | The [fields of the course](course-format.md#course) with the same names |
| `section`, `type` | The value for the rows that do not have their own. `type` does not affect the rows with wrong options |
| `tags` | Labels added to every row |

Without `name`, the course takes the name of the file, and a file called only `.csv` has none to give. Without `id`,
its identifier comes from its name. A learner's history belongs to the course with that identifier, so **set `id` before
anyone starts studying.** Renaming the file would otherwise start a new course, and the progress would be lost.

## Identifiers

A learner's progress is tied forever to the identifier of each item. This is what happens to it when the sheet changes:

| Change | With an `id` column | Without it |
| --- | --- | --- |
| The rows are sorted, or one is inserted | Nothing is lost | Nothing is lost |
| An accent, a capital letter or a punctuation mark of the question is fixed | Nothing is lost | Nothing is lost |
| A word or a symbol of the question is fixed | Nothing is lost | **It counts as a new question.** Its progress is lost |
| The answer is fixed | Nothing is lost | Nothing is lost |
| Two rows have the same question, or differ only in accents, capital letters or punctuation | Each one has its own identifier. The validator warns if their answers are different, unless an accent or punctuation tells the questions apart | It is an error |

Without an `id` column, the identifier is taken from the text of the question: `What is the capital of France?` gives
`what-is-the-capital-of-france`. It never comes from the row number, because then sorting the sheet would give each
question the progress of another one. The validator warns about sheets that do not set the identifier of the course, and
about rows without theirs.

What counts as fixing the question, and what counts as changing it:

| It is the same question | It is another question |
| --- | --- |
| `PARIS` and `Paris`, `café` and `cafe`, `nǐ hǎo` and `ni hao`, `ё` and `е` | `й` and `и`, `ї` and `і`, `ў` and `у`, which are different letters |
| `World War I - 1914` and `World War I, 1914` | `5` and `-5`: a dash that touches a number, and no word before it, is a minus sign |
| `1,000`, `1 000` and `1000` | `7 + 8` and `7 × 8`, and any other symbol, such as `%`, `$` or `<` |
| `≠` written as one character or as `=` with a stroke | `≠` and `=` |
| `it's` and `its`, `U.S.` and `US`, `1.º` and `1º`, `*italic*` and `italic` | `e-mail` and `email`: joining or splitting a word changes it |
| A text with invisible characters, such as the hyphens that a word processor hides, and without them | `10, 100` and `10 100`: the second one is read as 10,100 |

Accents can be added, removed or fixed in the Latin, Greek and Cyrillic alphabets, however the program that saved the
sheet writes them. In other scripts, the vowel signs of Arabic and Hebrew count, and so does the way in which a program
stores Japanese voicing marks or Korean syllables.

**Add the column before correcting anything.** `validate --add-ids` saves a copy of the sheet with the column filled in,
and with the `name` and the `id` of the course if they were missing. Everything keeps the identifier that it already
had, so no progress is lost, even though the copy has another file name. Rows added later can leave the cell empty and
be completed in the same way. If something in the sheet is not understood, or a question is repeated, no copy is made,
because it would hide the problem.

**Sort whole rows,** and leave out the row of titles and the settings above it. If only one column is sorted, the sheet
still looks correct on its own. The comparison with the [published version](#check-and-convert) helps, but it does not
notice everything:

| What was sorted on its own | With an `id` column | Without it |
| --- | --- | --- |
| The identifiers | It is an error: every question would get the progress of another one | |
| The questions | It is an error, for the same reason | It is a warning: the progress is kept, but every question has the answer of another one |
| The answers | It is a warning | It is a warning |
| Any other column | It is not noticed | It is not noticed |

Answers that have moved are a warning and not an error because correcting two answers that were in the wrong place
leaves the same trace. Only the answers that a single row had can be followed. In a sheet whose answers are all "yes" or
"no", nothing is noticed.

**Do not delete a row that someone has already studied.** Write `yes` in a column called `retired`. An identifier is
never used again for another question.

## Saving the file

In Excel, choose File, Save As, and the type "CSV UTF-8 (Comma delimited)". Other types also work:

- **Separator.** Commas, semicolons, tabs and vertical bars are recognized. In many countries Excel separates the cells
  with semicolons. The separator is the one that makes the titles readable or, without titles, the one that leaves the
  same number of cells in every row. If two of them do, it is an error, and a row of titles solves it. The separator can
  also be declared in a first line such as `sep=;`.
- **Encoding.** UTF-8, UTF-16 and Windows-1252 are recognized. The validator says so when a sheet was not in UTF-8.
  **Only "CSV UTF-8" and "Unicode Text" keep Japanese, Russian, Greek or Arabic.** Plain "CSV" turns each letter into
  `?`, and that cannot be undone.
- **Cells with commas, quotation marks or line breaks.** Spreadsheet programs write them between quotation marks, and
  they are read back as they were. In a sheet written by hand, do the same: a cell that starts with a quotation mark
  must be quoted whole, with the marks inside it written twice, as in `"""To be"" is a verb?"`. Otherwise it is an
  error. If a loose quotation mark happens to be closed by another one some rows later, the sheet is still valid, and
  those rows become part of one cell. That is why there is a warning about cells that take several lines and contain the
  separator.

Two things happen before the file is saved, and nobody can undo them afterwards:

- Excel turns some texts into dates, such as `1/2`. Format the column as text before typing.
- It does the same to the setting `version`. It must be written like `2027-01-15`, so format that cell as text too.

Formulas are not read, only their results. Colors, images and comments are lost, because CSV does not store them.

## Check and convert

The validator is a command-line program. There is no release yet, so it has to be [built from the
source](../README.md#checking-a-course). It checks a sheet like any other course, and says the row of each problem:

```text
validate capitals.csv --personal
```

`--personal` is for a course that will not be published. Without it, the language, the version, the license and the
attribution are required.

| Command | What it does |
| --- | --- |
| `validate capitals.csv --published old.csv` | Compares the sheet with the version that was published before. It reports the questions that have disappeared and the identifiers that moved to another question, and warns about answers that seem to have moved. Both sheets need the same `id` setting |
| `validate capitals.csv --add-ids new.csv` | Saves a copy with its column of identifiers. The sheet has to be a file, not standard input |
| `validate capitals.csv --write course.json` | Converts the sheet into a course file |

No command overwrites a file that already exists.
