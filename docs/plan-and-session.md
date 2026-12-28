# The plan and the session

This document says exactly what a learner is given to do on a day, and how it is done question by question. [Learning
model](learning-model.md) gives the reasons behind each rule and what supports it. This one has what is needed to write
another program that makes the same plans. It specifies the engine's behavior and does not state what is implemented;
see the status note in the [README](../README.md).

- [Words](#words)
- [What the plan depends on](#what-the-plan-depends-on)
- [The time of today](#the-time-of-today)
- [How long things take](#how-long-things-take)
- [What can be asked](#what-can-be-asked)
- [Which exercise](#which-exercise)
- [The activities of the study plan](#the-activities-of-the-study-plan)
- [How the day is filled](#how-the-day-is-filled)
- [Reviews](#reviews)
- [New material](#new-material)
- [Room for something long](#room-for-something-long)
- [Leftover minutes](#leftover-minutes)
- [What waits](#what-waits)
- [Returning after a break](#returning-after-a-break)
- [Kinds of session](#kinds-of-session)
- [The daily session](#the-daily-session)
- [Trying before reading](#trying-before-reading)
- [Items that are confused](#items-that-are-confused)
- [Practice](#practice)
- [Mock exams](#mock-exams)
- [Shuffling](#shuffling)
- [Stopping and going on](#stopping-and-going-on)
- [The forecast](#the-forecast)
- [Numbers](#numbers)

## Words

- **Today** is the study day that the app gives.
- An item is **known** if it has an answer that counts, or a [baseline](progress-format.md#baseline). If not, it is
  **new**, even if it was shown.
- A **review** is a question about a known item.
- **Showing** an item is giving its reading to read or, if it has none, its introduction.
- An event is taken into account only if it was not undone. What concerns an item or a reading is taken into account
  only if, besides, no reset covers it, its text was not [revised](course-format.md#changes) later and its exercise was
  not withdrawn. The time that it took counts all the same.
- The result of an answer is that of its last amendment, if it has any.
- An item is in its `section`, which gives it its rules, its settings and its place in the order. Where this document
  chooses the items of some sections, those that have one of them in `alsoIn` are chosen too: in the `from` of an
  activity, in the parts of a mock exam and in a practice. An item is chosen once, even if it is in several.
- Times are whole milliseconds. What is computed in seconds is multiplied by 1000 and rounded, with halves going up.
- A probability of recall is always rounded to six decimals, for comparing it and for working out how long a review
  takes.
- An item is **seen** for the first time on the day that its introduction is shown or it is asked, whichever comes
  first. An answer that does not count does not make it seen, and neither does giving its reading, until it is asked. A
  reading from which no item in use comes is seen on the day that it is read.
- **In use** means not retired.
- There was **study** on a day if an answer, an introduction, a reading or an activity of that day was recorded, in any
  course. An activity that was only [skipped](progress-format.md#activity) is not study.
- An item or a reading was **shown lately** if it was shown today, or on the last day before today on which there was
  study, and no more than seven days ago. Who does not study every day would otherwise have to read the same thing again
  and again.
- When two things are equal in everything that puts them in order, the identifier of their course decides, and then
  their own, as [texts](progress-format.md#conventions).

## What the plan depends on

The plan comes from the courses, their histories, today and the settings of the learner. Nothing in it is left to
chance, and the order in which the app gives the courses does not matter. Two devices with the same history make the
same plan.

An app can pass two more things, and then they have to be the same on every device: the [numbers](#numbers) of the
planner, and a function that changes the [activities](#the-activities-of-the-study-plan) of a day.

## The time of today

The minutes of a day are those of the setting [`dailyMinutes`](progress-format.md#setting) for that day of the week, or
20 if the learner never chose any. What is left is those minutes without what was already studied today, on any device
and in every course. It is never less than zero. An app can say instead how many minutes there are from now on: then
those are left, and the minutes of today are those and what was already studied.

What was already studied today is the sum of the answers, introductions, readings and activities recorded with that
study day, of any kind of session, in the logs of the courses and in that of the whole study:

| Event | How long it counts |
| --- | --- |
| `activity` | Its `milliseconds`. Without them, nothing |
| `reading`, `introduction` | Its `milliseconds`, up to three times what was expected for it. Without them, what was expected |
| `answer` | The same, and also the time that reading its correction is expected to take. In a mock exam, without that |

The limit is there because a phone that was left on the table says nothing about studying. It is never less than one
minute. What was expected comes from the [time estimates](learning-model.md#daily-session-budget). Something that the
course does not have counts its `milliseconds`, up to one minute.

**With no time left, the plan is empty,** and everything waits. A day off, with 0 minutes, is a day like that.

## How long things take

The estimates belong to the learner. They start from some times that are assumed, and move toward those that are
measured in the whole history, in every course.

**What is assumed,** in seconds:

| What | Seconds |
| --- | --- |
| To answer a `true-false` | 8 |
| A `choice`, with one correct option or with several | 12 or 18 |
| A `short-answer`, or one that is a sentence or a dictation | 15 or 40 |
| A `spot-error` | 15 |
| A `self-assessed` | 10 |
| A `gap-fill` | 8, and 7 more for each gap |
| A `match` or an `order` | 5, and 6 more for each pair, entry or step |
| A `generated` | 20 |
| A `question-set` | What its questions take together |
| Any of them, if it is not recalled | 1.25 times as long |
| To read the correction, if it was recalled or if it was not | 3 or 20 |
| To read a text | Its words at 180 a minute, and at least 5 |
| To be introduced to an item | 5, and what it takes to read the `text` of its introduction |

The text of a reading is that of its passages, and nothing else. A word is what goes between two spaces, if it has any
letter or digit. In the scripts that do not put spaces between words, each character counts as half a word. They are
Chinese, Japanese, Thai, Lao, Burmese and Khmer. A `choice` with a single index in `correctOptions` has one correct
option.

**What is measured.** Each measure is what something took, divided by what was assumed for that very thing. There are
separate ones for reading, for introductions, for reading the correction of what was recalled and of what was not, and
for answering each type of exercise if it is recalled and if it is not. Whether it was recalled comes from the result
that was recorded, whatever was amended later. Something with no time, or with 0, measures nothing. Nor does what was
left blank in a mock exam.

The time of reading a correction goes from an answer to the start of the next one, and can be 0. It is measured if both
answers are of the same device, the same kind of session and the same `sessionStart`, there is no other answer, reading,
introduction or activity with its own time in between on that device, the first one is not `not-asked`, the second one
has its time, and the session is not a mock exam. If it is more than a minute, the learner was doing something else, and
it is not measured.

What is assumed is multiplied by the average of the last 200 measures and 20 more that are 1. None of them counts for
more than three times the median of all of them, those 20 included, or than 3 if that is more. If there are two in the
middle, the median is the lower one. All the types of exercise together, recalled or not, have an average like that too.
Each type starts from it: its 20 more are that number instead of 1, and so is the least from which three times is
counted.

**What comes out again.** On the day that an item is failed, it is assumed to come out 1.3 times more. That is averaged
in the same way, without a limit, with what happened on the last 200 days that began with a failure of an item: how many
of its answers of that day have `repeat`. Only daily sessions count, because the others repeat nothing, and `not-asked`
is not an answer here.

With all this:

- **A review** takes what it takes if it is recalled, multiplied by the probability of recall today, and what it takes
  if it is not, multiplied by the rest. The second one has what it takes to repeat it: as many times as it usually comes
  out again, each one as if it were recalled.
- **The first question about something new** is the same, with a probability of 0.75.
- **A unit of new material** takes what it takes to show it, if it has to be shown, and the first question about each of
  its items.

A review, a first question, a reading and an introduction are each rounded to milliseconds, and then added up.

## What can be asked

An exercise can be **used** if all of this holds:

- Neither it nor its item is retired, and it was not [withdrawn](progress-format.md#withdrawal).
- The engine can grade it. It cannot if it is `external`, or a `sentence` or a `dictation` without the language plug-in
  that grades them.
- With `availableFrom`, its item is [mastered](learning-model.md#mastery-and-exercise-levels).

An item is **in the plan** if it has an exercise that can be used, the learner has not set it aside, its section is
[being studied](progress-format.md#setting) and its priority is not below the one that the learner chose. The same goes
for a new item and for a known one. Those that are not in the plan keep their dates, and come back to it if that
changes.

## Which exercise

The level of an item is the one in [the table](learning-model.md#mastery-and-exercise-levels), one less after a failure.
There is one exception, so that some exercises that apply what is known come early: at the level `recall`, an item that
is not failing and has 4, 8, 12 or any other multiple of 4 right answers is at `apply`, if it has an exercise of that
level that can be used. For that, a right answer is `correct` or `easy`.

Among the exercises of the item that can be used:

1. In a session, those that were already asked in it are left out, if there is any other.
2. The one of the last answer to the item is left out, if there is another one at most one level away from that of the
   item.
3. The nearest to the level of the item is chosen, whether above or below.
4. Of several, the one that has gone longest without being asked. One that was never asked goes before any other. What
   counts is the last answer to it in the logical order, of any kind: also `not-asked`, or with `counts` set to `false`.
   The same goes for the last answer to the item.
5. Of several that were never asked, the first one in the course.

**The first question of a new item** can be another one. When its reading is given to read, an exercise with
[`afterPassage`](course-format.md#exercise) goes before those rules, if it asks about that reading. If there are
several, it is the first one in the course, although it was already tried before reading.

## The activities of the study plan

The [study plan](course-format.md#study-plan) of a course has activities. Those of today are found in this order:

1. The ones that the course has, in its order. If none of them reviews, there is one more called `review` that does it,
   and if none learns, another one called `learn`, both every day and in the whole course, unless the course uses that
   [name](course-format.md#study-plan) for something else.
2. If the learner has set the date of the exam, the changes of the **phase** in force. It is the last one that has
   started, which is the one with fewest `weeksBefore` among those with `today ≥ exam − 7 × weeksBefore`. If two have
   the same, the last in the list. Only one phase holds at a time: its `overrides` change the activities of the course,
   and not those of the phase before. After the day of the exam there is none.
3. The changes of the learner.
4. If the app gives a function, it receives the course, the day and the list up to here, and returns the list that is
   used.

**When it is the turn of an activity.** At most once a day, and not on a day on which it was skipped. Without `perWeek`,
every day. With it, the times are spread over the study days of the week, which starts on Monday. If today is the *i*-th
of the *n* days of this week that have minutes, counting today even if it has none, it is its turn if it has been done
fewer than `i × perWeek / n` times this week, rounded up. So one that was missed comes the next day. It has been done as
many times as there are [`activity`](progress-format.md#activity) events with its identifier. One that was done today
does not come back today. With `perWeek` set to 0, it is never its turn. In a `review` that comes from the learner, that
0 has no effect.

**What each action means:**

| `action` | What it does |
| --- | --- |
| `review` | Everything that is due is reviewed in any case, whether or not there is an activity that says so. This one only matters if it is `fixed`: then reviews of its sections, up to its `count` and its `minutes`, go before the others |
| `learn` | If the plan of the course has any, on any day, new material only comes from the sections of those whose turn is today, up to the `count` of items and the `minutes` of each one. Without any, it comes from the whole course. If it is the turn of none, what is new only goes in through a `practice`, whatever the rules below say |
| `practice` | Asks `count` items of its sections, due or not, or those that fit in its `minutes`. With neither, 10 |
| `external` | Something that the engine does not grade. It takes its `minutes`, or those of its exercise, or 15. With `from`, the plan also names an `external` exercise of those sections: the one that has gone longest without being done, and the first in the course if several were never done |

`from` includes the sections inside those that it names. Without it, the whole course. In a `learn` activity, a reading
goes in with all its new items if it, or any of those items, is in those sections.

**What was already done today counts.** The `count` and the `minutes` of an activity are those of the whole day. What
was done before making the plan, in its sections and in any session, is taken off, and so is what goes before in the
plan, whatever put it there: for a `learn`, what was answered for the first time today, and all the time of today that
went to that, to its readings and to what was shown or tried and has yet to be asked; for a `review`, the other items
with an answer of today that counts; for a `practice`, all of them, and the time of asking and of showing them, but not
that of a reading. A reading is learned whole, so if a `learn` activity has it, everything new that comes from it
counts, wherever it is. So an activity that was left halfway goes on from there, and making the plan again in the middle
of the day gives what was left of it. **What was begun is finished on the same day,** if it fits, whatever the `count`
and the `minutes` of its activity and the [limit when failing](#new-material) say: the rest of a reading of which
something was done today, or goes before in the plan, and the question about what was introduced today. A `practice`
that is not fixed goes after the reviews, so it makes sure that at least its `count` of items are asked in its sections:
on a day whose reviews there are already as many, it adds nothing.

**How far a `learn` activity goes.** It takes units in the order of [new material](#new-material), while it has fewer
things than its `count` and the next one fits in what is left of its `minutes`. A reading without items counts as one
thing. If nothing of it was learned today, the first one goes in even if it has more items than that or takes longer.
After one that does not go in, that activity has no more today. If there are several, each unit belongs to the first one
that has it, of those whose turn is today, and only counts for that one, also once it has been learned. So the one with
fewer sections goes before: after one for the whole course, it would never have anything. Those that are `fixed` are
apart, and what they put in counts for the others.

An `external` activity is not done while none of the sections of its `from` is being studied, nor any of those inside
them. Without `from`, while nothing of the course is, and what is in no section only counts if there is something there.
An `external` exercise is not proposed if it is retired or withdrawn, or if its item is retired, was set aside, is not
being studied or matters less than what the learner chose.

**What `practice` asks.** First what is due, in the order of the [reviews](#reviews). Then what is new and has no
reading, or has one that was ever read, in the order in which it would be [learned](#new-material). It is shown first if
it has an introduction to be shown. Then the rest, starting with what is remembered worst, except what is in a fixed
schedule: answering it early would move it to its next step. An item with an answer of today that counts is not asked
again. **What is not wanted is not asked for the first time either:** what only belongs to `learn` activities with
`perWeek` set to 0 and, if all of them have it, anything new.

## How the day is filled

The time that is left is given out in this order. Each thing takes the time that it is
[expected to take](learning-model.md#daily-session-budget).

1. **Fixed activities,** course by course and in the order of each plan. Those that are `external` go in if they fit in
   what is left. If not, they wait for a later day of the same week that has enough minutes. If such days are fewer than
   the times that the activity has yet to be done in the week, which is one if it has no `perWeek`, they go in and the
   day is longer. So if several of every day do not fit together, the first one has its place each day and the others
   wait for the last day of the week: if they went in too, there would never be time to review. To have them all, give
   each one its `perWeek`, or fewer minutes. Of the others, as much as fits, and at least one question or one new thing,
   although another one has taken all the time. A `learn` that says neither `count` nor `minutes` puts in one unit. If
   something new of its sections was already learned today, it only puts in the rest of that reading, if there is any.
2. **[Reviews](#reviews).**
3. **The other activities,** if no review waits: `practice`, as much as fits, and `external`, if it fits. One that does
   not fit waits for another day.
4. **[New material](#new-material),** if no review waits.
5. **[Leftover minutes](#leftover-minutes),** if no review waits.

If what is fixed takes more than there is, nothing else fits on that day. An item is only once in the plan of a day.

## Reviews

What is due is every known item in the plan whose date is today or earlier. The reviews of all the courses go in one
list: by priority, from 3 to 1, and within each priority from the best remembered to the worst. In a [fixed
schedule](learning-model.md#fixed-schedules), where no model says how well something is remembered, it is taken as if
its memory span were the days of its step.

The list is gone through once. Each review that fits in what is left goes in, and each one that does not waits.

**Long reviews.** One is long if its exercise, when it is recalled, takes with its correction more than a quarter of the
minutes of today and more than two minutes, or if the review is expected to take more than today has for reviews: its
minutes, without the `external` activities that were already done or are fixed. A set of questions about a text can be
like that. Often only one fits in a day, and some might never fit after the others, so three things change:

- **The one that has waited longest goes first.** The places that the long reviews have in the list are given out among
  them by their dates, the earliest first, whatever their priority. If two have the same date, they stay as they were.
- **The first one only needs the time that it takes if it is recalled.** If no other long one is in the plan yet, it
  goes in if that fits in what is left, although the whole of what is expected is more.
- **One that does not fit can go before all the other reviews,** although the day may then be longer. It is the first of
  the long ones, if there is any time left for reviews, no other long one is in the plan, and none was answered today or
  in the three days before: an exercise that is long today or that, recalled, takes more than today has for reviews.

In any other case it waits, and a long review that waits does not keep new material out.

## New material

New material comes in **units**. A unit is:

- **A reading with its new items:** those in the plan that come from it. If no item in use comes from it, it is only
  read, once. If those that come from it are known, were set aside or are not being studied, it is not read alone,
  unless it was **left halfway**: it was never finished, and one of its items was answered for the first time in a daily
  session, before reading or in the middle of it. Then it is read from the beginning.
- **An item without a reading,** with its introduction.

**The order.** Sections go in the order that the learner chose, and those that are not in that list go behind, in the
order of the course: each section followed by those inside it. What is in no section goes right before those that are
not in that list, and so after the ones that the learner put in order. A section that is named takes with it those
inside it that are not named. In each section, first its readings and then its items without a reading, in the order of
the course. Everything is gone through twice: first the units of priority 2 and 3, and at the end those of priority 1.
The priority of a reading is its own or, without it or with 0, the highest of its items that have an exercise in use
that is not `external`, new or not, and also if the learner does not study them, and 2 if it has none. A reading of
priority 0 that has no items in use is never in the plan.

**What was shown and not asked goes first.** If a reading or an introduction was shown lately, it is not shown again:
its items are asked directly. If not, it is shown again.

A reading counts as read if it has an event that says so, unless a reset of any of its items covers it, or one of its
passages was [revised](course-format.md#changes) in a later version of the course.

**Turns.** Each unit comes from the course that has had the least new material: the one with fewest things seen for the
first time from six days ago until today, together with those that go before in the plan, whatever put them there. What
was introduced on one of those days, and is asked today, counts once. A reading without items counts as one. If two have
had as much, it is the turn of the one that has gone longest without anything new. If the next unit of a course does not
go in, that course has no more today, and the others go on.

**When it goes in.** A unit goes in if it fits in what is left. All of them together can exceed it by a twentieth of the
minutes of today. In a course in which the learner is failing, there is less room.

**The limit when failing.** It looks at the last 50 reviews of the course, of items that are in the plan: the first
answer of the day to an item that was already known and was due, according to the date stored with what decided it.
Optional practice is left out, and so is what is in a fixed schedule, where there is no target. The **shortfall** is how
far the share of those that were not `incorrect` is below the average of the target retentions stored with them. Of the
time that new material could have today, the course can use all of it if there is no shortfall and none if it is 0.2 or
more, and in between in proportion: half with 0.1. Only [what was begun today](#the-activities-of-the-study-plan) can
exceed that part. The time that new material could have is what is left after the reviews and the activities, together
with what new material has already used today in every course: the readings, and what concerns the items that were seen
for the first time today. What this course has already used counts as used. With fewer than 10 of those reviews, or if
the learner has turned the limit off, there is no limit.

**At least one unit.** The limit never leaves a course without its first unit of the day, if it fits in what is left. A
new item that an activity asks is a unit too.

**If there is nothing to review today,** because nothing is due and nothing that was due has been reviewed, something
new always goes in: the next unit of the first course that has one, in the order of the turns, even if it does not fit.
If it does not, it goes where [something long](#room-for-something-long) does.

## Room for something long

A long reading may never fit after the reviews. When no review waits, and the next unit of a course does not fit, room
is made for it if nothing new has gone in today, neither of that course nor of any whose turn is before, and one of
these holds:

- It only has to be asked, because it was shown lately.
- Nothing new of that course has gone in for 3 days, and the unit fits in all the minutes of today, or no day of the
  week has enough minutes for it. It is 3 days if the last time was on day 10 and today is 13.
- Nothing new of that course has gone in for 7 days.
- Nothing new of that course has ever gone in.

The last time is the last day on which something of it was shown or asked for the first time, or a reading was finished.

It is then put before the reviews, and the day is longer if it takes more than what is left. The reviews that no longer
fit wait until the next day, long or not, and nothing else that is new goes in. There is at most one like this each day:
that of the first course, in the order of the turns.

## Leftover minutes

They go to what is remembered worst: known items in the plan that are not due and were not answered today, from the
lowest probability of recall to the highest. Each one that fits goes in. Those of a fixed schedule are left out, because
answering one early would move it to its next step.

## What waits

The plan says what does not go in, and why:

- **How many reviews wait,** and how long they would take.
- **Why:** there is no time left today, they do not fit, or room was made for something long.
- **Whether there is new material, and why it does not go in:** there is no time left, some review waits, the learner is
  failing more than the target allows, the next unit is long and waits, or it is not the turn of any activity that has
  it, or that activity admits no more today. If anything new went in, there is nothing to say. Nor is there if no
  `learn` activity ever has what is left. If several courses have something that does not go in, for different reasons,
  it is that of the first one, in the order of the [turns](#new-material), but that it is not its turn is only said if
  there is no other reason. What only belongs to activities with `perWeek` set to 0 is always waiting for its turn.

In how many days it will be cleared comes from a [forecast](learning-model.md#forecasting-and-calibration).

## Returning after a break

What is overdue is spread by the rules above: each day takes what fits in its minutes, and nothing new goes in until no
review waits.

**Lowering the target.** The engine offers a [target retention](learning-model.md#target-retention) of 0.80 if the
reviews that wait would take more time than all the minutes of today, and some section asks for more than that. On a day
off, everything waits and that says nothing: they are compared with the minutes of the next day that has any. It says
how many reviews are due and how many would be with it, and a forecast says in how many days nothing would wait. Nothing
changes until the learner accepts. Then the app records the settings that the engine gives, one by one and in their
order:

- For each section that changes, first its `targetRetention` and then
  [`targetAfterCatchingUp`](progress-format.md#setting) with the value that its `targetRetention` had before, or
  `"default"`. If the app closes in between, only the offer to go back is lost.
- They are the fewest with which every section asks for 0.80 or, if it already asked for less, for the same as before.
  The whole course goes first, then its sections, and those that they contain take the value of the one that contains
  them. A section that asked for less and would take the 0.80 of the one that contains it gets a setting with its own
  value, and those settings go before the others.

**Going back.** Once no review waits, the engine offers to go back to the targets of before. It gives, for the whole
course and then for each section with a mark that holds, a `targetRetention` with that value, or without any if it was
`"default"`. A mark holds if it has a value and no change of `targetRetention` of the same section sorts after it. So it
stops holding once the target goes back, or once the learner chooses another one on any device. Raising the target moves
no dates. Where it would, because `onTargetIncrease` is `reschedule` in the course or in any of its sections, going back
is not offered: all those reviews would be overdue again.

## Kinds of session

A session gives one thing at a time to do: read, look at an introduction, answer, compare two items or do an activity.
It opens no files and does not look at the clock. The app tells it the time, the study day and what the learner has
done, and it gives back the events to save, how the answer was graded and what comes next. Nothing changes until the
app has saved them.

| Kind | What it asks | `session` of its answers |
| --- | --- | --- |
| The daily session | The plan of the day | `daily` |
| [Practice](#practice) | What the learner chooses | `optional-practice` |
| [Mock exam](#mock-exams) | What an exam of the course says | `mock-exam` |

`sessionStart` is the time at which it began, in all of them.

**Failing what was never shown does not count.** An answer to a new item that has a reading or an introduction to be
shown, and has not been shown lately, is stored with `counts` set to `false` if it is `incorrect`. There is nothing to
forget yet, and if it counted, the item would come back without having been taught. A right answer counts. This is so in
every kind of session. In the middle of a reading, right after its passage, the item has been shown.

**If the answer is `not-asked`,** it is stored and the same question stays on the screen, except in a mock exam.

## The daily session

**The order.** First the fixed activities and, if [room was made](#room-for-something-long) for a unit, that unit. Then
the reviews, in the order of the plan, the other activities, the new material and what fills the leftover minutes. Four
rules change it:

1. **What is new is shown early enough.** A unit is shown as soon as five questions or fewer of those that go before it
   are left, without counting repetitions, or as soon as none of them can be asked yet. If an `external` activity goes
   before it, it is done first.
2. **Between showing an item and asking about it there are at least five other things:** questions, introductions,
   readings or activities. A reading in several pieces is one. It shows all the items that come from it, also those that
   were already known, so their reviews and their repetitions wait too. An exercise with `afterPassage` is the
   exception: it comes in the middle of the reading, right after that passage. Nothing is asked before it is shown.
3. **What was failed comes back after 20 other questions,** in another exercise if there is one. A `question-set` counts
   as one. When its turn comes, it goes before anything else.
4. **Two related questions do not go one after the other,** although something is shown or done between them. Two items
   of a course are related if they have the same `group` or, if neither has one, the same reading. A question whose
   answer was undone does not count as the one before.

Each time, the session gives the first thing that the rules allow. If rule 4 is the only one that does not allow any
question, it is not applied.

**What goes in between.** If everything else is waiting because of rules 2 and 3, the questions of the leftover minutes
come. After them, others follow from the same list, 60 at most: what is remembered worst among what is not in the plan.
The first one that rule 4 allows is asked or, if it allows none, the first one, but only if there is time for it and for
all the questions that wait. A repetition takes what it takes if it is recalled, and a new item its first question, with
the exercises that correspond to them at that moment. If there is no time, or there are none, one of those that wait is
asked anyway: among those that rule 4 allows, if there are any, the one that has the least left to wait. If two have the
same left, the one of the plan goes before the repetition.

Once nothing waits, what is left of the leftover minutes is asked without looking at whether it fits.

**Repetitions.** One right answer is enough, and a `partial` one is right. After three failures, counting the first one,
the item is left until the next day. Their answers have `repeat`. The repetition of a leftover question is a repetition
like any other, and is no longer one of those that fill the time. A review that was failed comes back the next day in
any case. From the first failure, the app can offer to read again the reading or the introduction of the item.

**After a failed answer that was written,** the session says that it is worth writing it again from memory, with the
solution hidden. That is up to the app, and nothing is recorded.

**Time decides.** The session has the time that was left when the plan was made or, if it is more, the time that the
plan takes. What counts is the same as in [the time of today](#the-time-of-today): what the app says that each thing
took, with its limit, and what reading each correction is expected to take. It does not run while the app is closed.
When it is over, what is on the screen is finished and nothing else starts. A reading is finished with the questions
that come in the middle of it, but [trying](#trying-before-reading) stops, and is taken up again if the learner goes on.
The session then says what is left. What was failed and has not been repeated comes back the next day anyway. The
learner can go on without a limit, until there is nothing left of the plan or to repeat. What goes in between is then
only what is left of the leftover minutes, whether or not it fits.

**When an activity is done.** An `external` one is done when the app says so, and its `activity` event has the time that
it took. The learner can skip it. It is then recorded with [`skipped`](progress-format.md#activity): it is not proposed
again on that day and its minutes are for the rest, but it is not done, so it does not count for `perWeek` and comes
back on another day. If it is done on that same day, on another device for example, it is done. Any other one is done
when nothing of it is left, not counting repetitions, although the last of it was answered on another device or set
aside. The session then gives an `activity` event with its identifier and without `milliseconds`, because the answers
already have them. For a `learn` activity that is not fixed, only if it has `perWeek`. If the session ends before, the
activity is not done.

## Trying before reading

When something is about to be shown, the learner can ask to try first. The new items of that unit are then asked one
after the other, and after that the unit is shown:

- **A failure** is stored with `counts` set to `false`. The item is asked again after being shown, or in the middle of
  the reading, like any other.
- **A right answer** counts, and the item is not asked again. If it was an introduction, it is not shown. A reading is,
  so that what was not asked is read too.

## Items that are confused

A learner has given one item for another if a wrong answer to one is an accepted answer of an exercise of the other, in
the same course: what was written in a `short-answer` or in a gap, or the option that was chosen in a `choice`. Texts
are compared as in [Grading](grading.md#what-is-the-same-text). If several items have that answer, it is the first one
in the course.

Two items are confused if that has happened at least twice between them, in either direction, in the last 90 days. The
next time that it happens, that one included, the session shows both together after the correction, for comparing them.
It does so once in a session for each pair, and nothing is recorded.

## Practice

The learner chooses the items, for example those of a section, and how many questions. Before starting, the learner also
says whether it counts. If not, every answer has `counts` set to `false`.

- Each item is asked once, in an [order drawn by chance](#shuffling), with the exercise that [corresponds to
  it](#which-exercise). If there are fewer items than questions, they are gone through again, in the same order and with
  exercises that have not been asked in the session, until none is left.
- What cannot be asked is left out: an item that is retired, or without an exercise that can be used. It does not matter
  whether its section is being studied, or whether it was set aside.
- Two related questions are kept apart as in a mock exam.
- Nothing is shown first, nothing is repeated and there is no time limit.

## Mock exams

**The questions.** Each part of `from` takes its `count` from its section and those inside it. The exercises that can be
used are put in an order drawn by chance and are gone through several times. The first time, one of each item is taken,
the second time another one, and so on. A `question-set` counts as many questions as it has, and one that would exceed
the `count` is passed over. No exercise is asked twice in an exam, nor in two of its parts, except a `generated` one: it
can come out again in the same part, because it makes another question each time, but only once there is no other one
left of its item, and each time after the exercises that had not come out. What the learner has to judge is left out,
whatever the `feedback`, because at the end there would be nothing to compare with: `self-assessed` exercises, and sets
that have such a question. If what a `generated` one makes is for the learner to judge, what they say is kept until the
end. As in a practice, it does not matter whether an item was set aside or its section is not being studied. If there
are not enough, the exam has fewer questions, and says so. The parts go in the order of the course, and each one in the
order in which it was drawn, with one change, so that related questions are kept apart: each time, the first one that is
not related to the one before goes next, if there is any. If more than half of those that are left are related to one
another, it is the first of them, unless it is related to the one before. Each part is put in order on its own.

**With `feedback` set to `at-end`,** the learner can go back and change any answer until the end. Then everything is
graded at once, and the events are given together, in the order of the exam. What was not answered is stored with
`blank`, which is `incorrect` and [counts like any other answer](learning-model.md#session-flow). The exam can be left
halfway and finished another day, so each answer has the day, the time and the place in the [logical
order](architecture.md#logical-order) of when it was given for the last time, and is decided with what was known then.
If the item was reviewed meanwhile, that review comes later, as if the answer had come from another device. What was
left blank has the day of the end. A `question-set` that was left half done is not blank: what was answered counts, and
the rest is left out of the response. If the time of the exam ends, that is the end. **With `immediate`,** each answer
is graded and stored at once, and cannot be changed.

**The mark.** A `correct`, `easy` or `partial` answer gives `marks.correct`, any other one `marks.wrong`, also
`not-asked`, and a blank one `marks.blank`. Without `marks`, they are 1, 0 and 0. A question is blank if it was not
answered or if its answer is stored with `blank`. In a set, one that is not right is also blank if its response is
missing or has nothing written in it, or in any of its parts. Each question of a set counts on its own, and if it has
`marks`, a `correct`, `easy` or `partial` answer gives those, and any other one what the exam says. The sum has six
decimals at most, and the exam is passed if it reaches `passMark`.

The time is what the app says, without a limit for each thing. That of looking at a question without answering it is
added to its `milliseconds`, unless it already has its result. How long a blank one took is not
[measured](#how-long-things-take): perhaps it was only looked at, and left for the end.

**An exam that was left is opened with what the history has.** An answer that is there cannot be given again, not even
if it was undone afterwards, and it counts for the mark all the same. What a new version of the course no longer has, or
no longer lets be graded, leaves the exam, and an answer that no longer fits its exercise is as if it had not been
given. What had not been graded yet is graded as the course is now. If one of those answers is now worth something else,
it keeps its day, its place and the version with which it was asked, and its date is decided again with what was known
before it. If it is now wrong, it counts unless it had yet to be shown when it was answered. An exam that was finished
is not opened. If every question has its result but it was not finished, it is, to finish it. The mark is not recorded:
it is that of the exam that has just been finished.

## Shuffling

What is drawn by chance comes from the time at which the session began, so the same session always gives the same. Each
thing gets a number, and they are sorted by it, from the lowest to the highest. The number comes from this text, whose
parts are separated by a line feed:

| What is shuffled | Text |
| --- | --- |
| The items of a practice | `sessionStart`, `items`, the item |
| The exercises of a part of an exam | `sessionStart`, `exam`, the exercise |
| What an exercise shows | `sessionStart`, the exercise, the question of the set or nothing, how many times the exercise was already shown in the session, the kind of thing, its text and its position in the course among those with the same text, from 0 |

The number is computed with whole numbers of 32 bits without sign, in which what does not fit is lost. It starts from
2166136261. For each UTF-16 code unit of the text, first with its low byte and then with its high byte, the number is
combined with the byte by an exclusive or and multiplied by 16777619. Then, being `h` the number: `h ^= h >> 16`,
`h *= 2246822507`, `h ^= h >> 13`, `h *= 3266489909`, `h ^= h >> 16`.

What an exercise shows in an order drawn by chance, and its kind of thing:

| Exercise | What is shuffled | Kind |
| --- | --- | --- |
| `choice`, without `keepOrder` | The options | `option` |
| `gap-fill` with `distractors` | The accepted answers that are listed first in each gap, together with the distractors, each text once | `word` |
| `gap-fill` with `gapOptions` | The options of each gap, on their own | `gap` and the number of the gap: `gap1` |
| `match` with `pairs` | The right sides, each text once | `right` |
| `match` with `entries` | The entries. The categories keep their order | `entry` |
| `order` | The steps. If they came out in the right order, the first one goes to the end | `step` |

The order is drawn again in each session, so now and then it is the same. In the same one it is kept if the app is
closed, and it is drawn again if the exercise is asked again.

## Stopping and going on

**The session is saved after each step,** as a text that the app keeps apart. It is not part of the history and does not
go in backups. It has a version, and one that cannot be read, or that belongs to another version, is thrown away:
another plan is made and no answer is lost.

**The history prevails over what was saved.** The answer is saved first and the session after it. If the app closes in
between, the answer is in the history when the session is opened, and the session goes on as if it had just been given.
Nothing is asked twice.

What was undone or amended since then is taken in too, each time that the session is opened from its text, and not
before. An item of which no answer is left goes back to the plan and is asked at once, before everything else that is
left, also what was on the screen, and its next answer has no `repeat`. Only a reading that has been begun goes on
before it. If it has to be shown again, that is what comes at once. If there are several, they come in the order in
which they were asked. If only that of a repetition is left, it is as if there were none. There is a repetition if the
last answer that is left is a failure, and there are fewer than three. It comes at once too if the answer after that one
was undone. In a practice, what was undone is asked again, with the same exercise. The time that was spent stays spent,
and an activity that was already done is not given again.

**What changes on the way:**

- **An item that already has an answer of today that counts,** from another session or another device, leaves the
  session, unless it is waiting to be repeated here.
- **What the learner sets aside, what is withdrawn and what a new version of the course no longer has** leaves it too.
  If all the items for which a reading was going to be given are set aside or withdrawn, it is not given, unless it had
  already been begun. What stops being studied because of a setting stays until the next plan. If the exercise on the
  screen is one of those, another one of the item is asked in its place.
- **If the day changes,** the daily session ends after what is on the screen, which is recorded on the new day. The rest
  is planned again, and a session of the day before cannot be opened. Practice and exams go on.
- **If nothing is left to do or to save,** the session is not opened either. One that stopped because the time was over
  is: it can go on.

**Every session ends,** if its questions are answered with something other than `not-asked`. Each item is asked three
times at most, without counting the time that it was [tried](#trying-before-reading), and what is put in between comes
from a list that runs out.

## The forecast

The forecast rehearses the days to come with this same plan and with the same dates that are given to the answers. It
records nothing. It can look at what would change with other minutes, with another target retention or studying on more
days or fewer.

**Who studies in it** forgets as the memory model predicts, with the personal factor, and with luck: an item that would
be recalled with a probability of 0.85 is failed 15 of each 100 times. Items are not all alike: each one lasts for this
learner more or less than the model believes, and nobody knows which. In a third of them it is more than one and a half
times as long, or less than two thirds. Without that, what is said falls short. The first question about something new
is right as often as it has been until now for this learner in this course, together with 20 more answers that say 0.75.
One of each ten right answers is `partial`.

**What is not known for sure** is a little different in each rehearsal. The personal factor comes from a few answers, so
the memory of this learner is drawn around it, the farther the fewer they are, and the factor is corrected every 50
answers of the rehearsal, as it will be for real. So is the share of days that are studied, because a few weeks do not
say it exactly. Without this, the range is too narrow.

**On which days.** Those that have minutes, and among them as many as have been studied in the last four weeks. A day
has been studied if something was recorded on it. The latest break of a week or more is left out, as if those days had
not gone by, also while it lasts: it says little about what comes next. If there was another one before, that one
counts. It takes two weeks since the first day of study to know it, without the days of a break that has not ended, and
at least seven days with minutes, two of them with study: with minutes on a single day of the week, nobody knows. Before
that, all the days are counted, and the forecast says that nobody knows. Today is always counted.

**What it says.** All of it is rehearsed 20 times, each time with another luck, and what is said is a range, with the
value in the middle. What happens is inside eight of each ten times. Of 20 rehearsals, in order, it goes from the second
one to the last but one.

- **When the material will be finished:** the study day on which nothing new is left, in each course and in all of them.
  If nothing is left today, it is today. What counts is what some activity can still ask or give to read, a `practice`
  too, now, in a phase that will hold before the exam or after it. So what only stops during a phase is still left, and
  what the learner has stopped, with `perWeek` set to 0, is not.
- **In how many days no review will wait.**
- **How much will be remembered on the day of the exam,** before studying anything on it: how many of the items that are
  studied would be recalled, and how many would have been seen.
- **How many reviews there will be** in the next 30 days.

If two of those 20 do not get somewhere in five years, or in the days that the app says, the forecast says that it is
not reached.

## Numbers

They are together, with these values, and an app can give others to the planner. Those of [how long things
take](#how-long-things-take) are in that section. All of them are design choices unless [the table of
rules](learning-model.md#rules-and-their-support) says otherwise. They are not in the course.

| Number | Value |
| --- | --- |
| Minutes of a day, if the learner never chose them | 20 |
| Shortfall with which the limit leaves only the first unit | 0.2 |
| Reviews that the limit looks at, and the fewest with which it applies | 50 and 10 |
| Part of the minutes of today by which a unit can exceed what is left | 1/20 |
| Days without new material before making room for a long unit, and if another day of the week has more minutes | 3 and 7 |
| Part of the minutes of today from which a review is long, and the minutes that it has to take | 1/4 and 2 |
| Days without answering anything long before a long review that does not fit goes first | 3 |
| Days that are looked at to give turns to the courses | 7 |
| Questions that can go in between, besides those of the leftover minutes | 60 |
| Probability with which the first question about something new is expected to be right | 0.75 |
| Questions of a `practice` that does not say how many | 10 |
| Minutes of an `external` activity that does not say how many | 15 |
| Right answers between two early exercises of the level `apply` | 4 |
| Other things between showing an item and asking about it | 5 |
| Other questions before a repetition | 20 |
| Times that an item is asked in a session | 3 |
| Times what was expected that something can count | 3, and at least one minute |
| Times that two items are given for each other before they are shown together, and in how many days | 2 and 90 |
| Days for which what was shown can be asked without showing it again, if there was no study in between | 7 |
| Target retention that is offered after a break | 0.80 |
