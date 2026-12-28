# Learning model

This document describes how Retentiva decides when each item comes back, what a learner studies today and how a session
runs. This document specifies the engine's behavior. It does not state what is implemented; see the status note in the
[README](../README.md). The plan of a day and the session are described rule by rule, with all their numbers, in [The
plan and the session](plan-and-session.md). How an answer gets its result is described in [Grading](grading.md), the
fields that set these rules in [Course format](course-format.md), and the storage and merging of histories in
[Architecture](architecture.md).

An **item** is the smallest thing that is learned and reviewed. The other parts of a course, such as sections and
passages, are defined in [Course format](course-format.md#overview). The **host app** is the app that embeds the engine.
A **study day** is the learner's local day, which ends at an hour that the host app sets.

No known study has tested these rules together. The [table of rules](#rules-and-their-support) says what each one rests
on, and [Evidence](evidence.md) gives the sources and their limits.

## Memory model

The engine uses FSRS-6, the memory model of the open-source project
[Open Spaced Repetition](https://github.com/open-spaced-repetition). For each item, the model keeps two numbers:

- **Stability:** the days it takes for the probability of recall to fall to 90%.
- **Difficulty:** how much the item resists gaining stability.

Stability and the days since the last counted answer give the probability of recall today. Each counted answer updates
both numbers according to its [result](grading.md#result-values).

An item whose [introduction](course-format.md#introduction) is shown before its first question starts from having been
seen and not recalled, as if it had been failed a moment before. If there is no introduction, or the item comes from a
reading, the first answer sets both numbers.

The days are study days. An answer on an earlier day than the last one, because the clock was behind, counts as if no
day had gone by. Once the clock is right again, the days are counted from the latest day that had been reached, and not
from the wrong one. What a clock that was ahead leaves behind is in [Limits](architecture.md#limits).

The engine treats the model as a formula that predicts, not as a law of memory. Research does not agree on the exact
shape of forgetting, and no known study shows that people learn more with FSRS-6 than with a fixed schedule. The model
therefore sits behind an interface. Because the engine stores what happened, a different model can recompute what is
known of every item from the same history. The dates that already have an answer stay until the next one.

## Personalization

Every learner starts with the model's default parameters. Once there is enough history, the engine estimates one number
per section, the **personal factor**: how long memories last for this learner, in this section, compared with the
model's average. The factor multiplies stability.

- It is separate for each section, because one person can retain vocabulary well and legal rules badly.
- It looks at the 200 most recent answers in the section, usable or not. A failure that is repeated within a session
  takes one of those places each time. The later answers of a day do not, even if they are failures, unless
  `sameDayRepeat` is `count`. The factor applies once at least 50 of them are usable.
- It stays between 0.5 and 3, with two decimals, which limits the effect of a run of unusual days. It is the value
  that best explains the answers, starting from the assumption that most people are near 1.

An answer is usable when it is not [optional practice](#session-flow), comes on a later day than the one before and was
given without help. Optional practice is not a fair sample, because the learner chose the item, and help hides what the
learner would have recalled alone.

The factor cannot separate the learner's memory from the difficulty of the exercises. In a section with many `apply`
exercises, which are harder, memories may look shorter than they are, by an unknown amount.

## Target retention

The **target retention** is the probability of recall at which an item is due. The default is 0.85. A course can propose
any value from 0.5 up to, but not including, 1, for the whole course or for a section. The learner has the last word. A
learner who changes the target chooses between 0.80 and 0.95. The host app can show what each option costs in minutes,
using the [forecast](#forecasting-and-calibration).

A higher target means more reviews and less room for new material. A lower one covers more material and leaves more of
it half known. No known study compares 80, 85 and 90% over several months, so the default is a design choice. When a
failure costs much more time than a success, for example because the learner rereads a passage, a higher target may pay
off.

Changing the target works differently in each direction:

- **Raising it keeps the dates already assigned.** The new target applies from the next answer to each item. Moving
  every date at once would pile up reviews on a single day.
- **Lowering it applies to every item at once,** because it only removes reviews. If the interval of an item changes,
  its date is computed again without [balancing](#workload-balancing), so one that had been put off a few days can also
  come slightly earlier.

The same holds when a new version of the course proposes a different target, with one exception. If a version lowers it
and a later one raises it again, the dates that had only been put off by the lower target come back to where they were,
because the history does not say what the versions in between proposed.

With `onTargetIncrease`, a course can make increases move the dates too. In a [fixed schedule](#fixed-schedules) the
target plays no part. Neither direction moves an item that comes from another program and that was failing there, or was
going to come back the next day.

## Due dates

### How a date is decided

The date is decided when the learner answers, in this order:

1. The model gives the day on which the probability of recall reaches the target, with the personal factor applied. In a
   [fixed schedule](#fixed-schedules), the current step gives it.
2. An `incorrect` answer brings the item back the next day, even if the model would wait longer. With
   `retryPartialNextDay`, so does a `partial` one.
3. `maxIntervalDays` caps the interval that the model gives. It does not apply to a fixed schedule.
4. Workload balancing may then move the date slightly.
5. If the course sets [`struggling`](#items-that-keep-failing), the interval of an item that fails often is
   limited to the days set there.
6. Nothing comes back on a day on which it was already answered. The earliest date is the day after the last answer that
   counted, whatever brought the review forward. An item that was only shown is still due on that same day.

The date is stored with the answer, next to a fingerprint of what was known about the item at that moment. A later
change in the personal factor does not move it. Four things do:

- The target is lowered, or it is raised in a course that sets `onTargetIncrease` to `reschedule`.
- The host app brings the review forward, for example because an essay showed that the learner misuses a word.
- The item's history turns out to be different: an answer arrives from another device, a result is amended, something is
  undone, a faulty question is withdrawn or a passage is revised. The fingerprint no longer matches, or the result is
  not the one that was recorded, and the engine computes the date again, without balancing, so that every device reaches
  the same result. No other item moves.
- The item had finished a [fixed schedule](#fixed-schedules), and with the present rules it would not have: the last
  step now repeats, there are more steps, or the item is in an adaptive section. Its date is computed with those rules
  from its last answer.

### Workload balancing

Among the days that serve almost as well as the ideal one, the engine picks the one with the least review work for the
minutes the learner has that day. It uses a day off only when there is no other choice.

A day serves almost as well as the ideal one if the item would be recalled almost the same on it: the
[probability of recall](#memory-model), with the personal factor applied, differs by at most 1.5 percentage points. The
longer an item lasts, the more days there are. With the default target of 85%:

| Ideal interval | Days that serve almost as well |
| --- | --- |
| Up to 5 days | Only that one |
| 7 or 10 days | One day before or after |
| 14 days | Two days before or after |
| 20 days | Three days before or after |
| 30 days | From four days before to five after |
| 60 days | From nine days before to eleven after |

There are four limits:

- **What has to come back the next day does,** after a failure or because of `retryPartialNextDay`.
- **No interval is longer than `maxIntervalDays`.** If the model asks for more than that, the item comes back at that
  limit or up to a tenth of it sooner. Such an item would be recalled almost the same on any earlier day, and that is no
  reason to ask it more often.
- **No interval is shorter than half of the ideal one.** This only matters with a very high target.
- **In a [fixed schedule](#fixed-schedules) no model says how well an item is recalled.** A step can move by up to a
  tenth of its length, in whole days: none up to 9 days, one with 10 and four with 45.

By default the engine counts the reviews of the course on each day, without those of items that were set aside or
retired, and compares them with the minutes of that day. A host app with several courses can say how busy each day is
with all of them.

The purpose is to make reviews fit, not to improve memory. The benefit is expected mainly for learners who study almost
every day. With `balanceWorkload` set to `false`, every item comes back on its ideal day.

### Fixed schedules

For material that does not need a memory model, a section can use a list of steps in days. With
`"schedule": [2, 10, 45]`, an item that is always answered correctly returns after 2 days, then after about 10 and then
after about 45. The longer steps are approximate because [workload balancing](#workload-balancing) can move them by up
to a tenth. With `balanceWorkload` set to `false`, they are exact.

| Result | Effect |
| --- | --- |
| `correct` or `easy` | The item moves to the next step |
| `partial` | It repeats its current step or, with `retryPartialNextDay`, returns the next day |
| `incorrect` | It returns the next day. Once answered correctly, it continues from the second step |

A schedule only ends if what has just been waited for was its last step. An item that came back the next day because of
its result, and is then answered correctly on the last step, or on the only one, waits for the days of that step.

After the last step, `afterLastStep` decides whether the item keeps repeating it or stops coming back. An item that
[keeps failing](#items-that-keep-failing) does not stop until it no longer does.

### Several answers on the same day

Only the first answer of the study day changes an item's memory state. An answer given minutes after seeing the
solution says little about what the learner will remember next week. Later answers are stored, and if one of them is
`incorrect`, the item returns the next day with its memory state unchanged. This is a prudent choice, not a proven one.

`sameDayRepeat` can also make every answer count, or make later answers have no effect at all.

## Mastery and exercise levels

Each exercise has a level, and the state of the item decides which level to ask. Levels and mastery both depend on the
item's **memory span**: the whole days until its probability of recall falls to 90%, with the personal factor applied.
It ignores the target retention on purpose: with the actual interval, lowering the target would make the learner appear
to know more. It ignores `maxIntervalDays` and the workload too.

| Level | Asked when |
| --- | --- |
| `recognize` | The item is new |
| `complete` | The memory span is 10 days or less |
| `recall` | It is between 11 and 40 days |
| `apply` | It is over 40 days, and occasionally earlier |

A failure lowers the level by one. If the item has no exercise at its level, the engine uses the nearest. Among those
that fit, it picks the one that has gone longest without being asked, and it does not ask the same one twice in a row if
there is another that fits almost as well. Some `apply` exercises come early, because practicing only facts does not
prepare learners for them. [Which exercise](plan-and-session.md#which-exercise) has the exact rules.

An item is **mastered** when its memory span reaches 16 days through a `correct` answer. An `easy` answer counts as
`correct` here. A `partial` answer never grants mastery, and an item stays mastered until it is failed. In a section
with a fixed schedule, the length of the current step takes the place of the memory span, and an item that no longer has
to come back is mastered.

## Daily session budget

The learner chooses how many minutes to study, and can set a different number for each day of the week. All active
courses share those minutes, which the engine fills in a fixed order. What was already studied today, on any device, is
taken away from them. The plan depends only on the courses, the history and the day, so two devices with the same
history make the same one. [How the day is filled](plan-and-session.md#how-the-day-is-filled) has every rule.

```mermaid
flowchart TD
    A["Today's minutes"] --> B["Reserve time for fixed activities"]
    B --> C["Reviews due today:<br/>by priority, best remembered first"]
    C --> D{"Do they all fit?"}
    D -->|no| E["The rest waits until tomorrow.<br/>No new material today"]
    D -->|yes| F{"Is recall meeting<br/>the target?"}
    F -->|yes| G["As much new material as fits"]
    F -->|no| H["Less new material, but some"]
    G --> I{"Any minutes left?"}
    H --> I
    I -->|yes| J["Items that are remembered worst"]
    I -->|no| K["Plan complete"]
    J --> K
```

- **Fixed activities come first.** These are the activities that the [study plan](course-format.md#study-plan) marks as
  `fixed`. Otherwise a backlog of reviews would push out an essay or a listening exercise indefinitely. The other
  activities go after the reviews, if none of these waits, and before new material.
- **Time estimates belong to the learner.** They start from [assumed values](plan-and-session.md#how-long-things-take),
  which are design choices, and move toward measured ones, with successes and failures measured separately, because a
  failure takes longer. A few measures move them little, and a phone that was left on the table hardly does.
- **Reviews go from best to worst remembered,** within each [priority](course-format.md#item), so that a sudden drop in
  available time costs the least recall. This is a design choice. The published evidence is indirect and points both
  ways. The reviews of all the courses go in a single list.
- **Leftover minutes go to what is remembered worst.** The learner can stop before that part, because everything due is
  already done.
- **What does not fit is reported:** how much is left, why, and in how many days it will be cleared. That number comes
  from rehearsing those days, not from a simple division.

## New material

New items enter only when every review due today fits. If the learner is failing more than the target allows, only part
of the new material that would fit is introduced: less and less as recall falls below the target, until only the first
thing of the day is left when it is 20 points below. Each new item brings more reviews, so adding many while the learner
is failing makes the queue grow. The learner can turn this limit off.

When no review is pending, something new always enters, even if it does not fit. Without that guarantee, the limit could
permanently block a learner who keeps failing.

A long reading may never fit next to the reviews. It waits three days, and then [room is
made](plan-and-session.md#room-for-something-long) for it.

With several courses, new material comes in turns: each time, from the course that has had the least in the last seven
days.

## Returning after a break

Overdue reviews are spread over the following days within the usual minutes, and nothing new enters until they are
cleared. The engine also offers to lower the target retention to 0.80 until the learner catches up, and says [what would
change](plan-and-session.md#returning-after-a-break). Lowering it removes reviews at once. When nothing is overdue, it
offers to go back to the target of before, on any device. That moves no dates, so the backlog does not come back.

## Items that keep failing

The engine lists the items that resist: those that this learner fails more than the rest, by more than luck explains. A
plain count of failures would mislead: at a target of 0.85, an ordinary item reviewed twenty times has about one chance
in three of four or more failures. Comparing each item with what the engine expected is not enough either: if the engine
is wrong with this learner in general, it points at items that have nothing special.

The list is therefore made twice. The first time, with what the engine expected. Then the engine counts how many times
more than expected the learner fails what is not in that list: its failures and 10 more, divided by the expected ones
and 10 more, and 1 at least. All the items of that first list are left out, also those that would not be shown: what
really resists would raise that number, and so hide itself and others. The second time, the probability of failing each
answer is multiplied by it, 1 at most, and that is the list that is given.

An item is listed if it was failed at least twice and failing it that often is unlikely, taking into account how many
items are looked at (Benjamini–Hochberg at 0.05). Retired, set aside and mastered items are not listed. The 10, the two
failures and the 0.05 are design choices. Such items often need something other than repetition: a better question, a
split into smaller items or a memory aid.

The optional `struggling` rule, off by default, does not use that list. It applies a simpler test: the item has at least
the number of failures that the course sets, and at least one failure for every two correct answers. An item that meets
it returns within the number of days that the course sets, even after a correct answer.

## Session flow

1. **Introduce.** The learner reads the new passage or, if there is no reading, sees the item's introduction, unless
   `introduceFirst` is `false`. Learners can ask to [try first](plan-and-session.md#trying-before-reading). Those
   failures do not count, because there is nothing to forget yet. The same goes for failing in a practice or in an exam
   something that was never shown.
2. **Ask.** At least five other things come between showing an item and asking about it for the first time, unless the
   exercise sets [`afterPassage`](course-format.md#exercise). Options, words and steps are shown in an order drawn by
   chance, which changes from one time to the next, unless the exercise sets `keepOrder`.
3. **Grade.** Feedback is immediate: the correct answer, the quotation that supports it if the exercise has one, and why
   the other options were wrong. After a failed written answer, the solution is hidden and the learner writes it from
   memory, because copying it teaches less than putting it into one's own words.
4. **Repeat failures.** A failed item returns after about twenty other questions, in a different exercise if there is
   one. If fewer questions remain, others are inserted, and if there is nothing to insert or no time for it, the item is
   repeated anyway. One correct answer is enough, because the item comes back on another day. After three failures it is
   left for the next day. From the first failure, the learner can reread the passage.

Two items of the same `group`, or of the same reading if they have no group, are not asked in a row while that can be
avoided, so that one does not give away the other. When the stored answers show that a learner [confuses two
items](plan-and-session.md#items-that-are-confused), the engine presents them together for comparison.

**Time decides when the session ends.** Only the time spent studying counts, and none while the app is closed. When it
is over, the question on the screen is finished, no other one starts and the learner sees what is left. What was failed
comes back the next day anyway. The learner can choose to go on.

**It can be left at any moment.** The session is saved after each step and goes on at the same question. If what was
saved is lost, the engine makes another plan, and no answer is lost with it. See [Stopping and going
on](plan-and-session.md#stopping-and-going-on).

| Session | Effect on memory |
| --- | --- |
| Daily session | Counts |
| [Mock exam](plan-and-session.md#mock-exams) | Counts like any other answer, and a blank is `incorrect`. Feedback comes at the end, unless the exam sets `feedback` to `immediate` |
| [Optional practice](plan-and-session.md#practice) | Counts in full, successes and failures, or not at all if the learner says so before starting |

Counting only failures in optional practice would bring reviews forward for no good reason, so it is not the default.

## Forecasting and calibration

The forecast rehearses the coming days with the same planner that runs each day and a simulated learner who forgets as
the model predicts. Chance decides which items are forgotten, because treating all of them alike would make the
estimates too optimistic. What is not known for sure, such as how long memories last for this learner, changes from one
rehearsal to the next. It answers three questions:

- When will the material be finished, with these minutes? It is finished on the day on which nothing new is left.
- How much will be remembered on the day of the exam?
- What would change with more time, less time or another target?

The result is a range, not an exact figure. A host app that shows it should keep the range and let the learner hide it.
It helps to decide how much to study, but there is no proof that seeing predictions improves results.

The engine also checks itself. It compares the recall it predicted with the recall it observed, and can report, for
example, "Of the items expected at 85%, you recalled 83%". It then compares its predictions with two simple baselines:
the model without personalization, and the learner's own success rate so far. Losing clearly to either means that
something is wrong. Losing narrowly does not: one person's answers can show that the engine predicts badly, but are too
few to reveal small differences.

Only usable answers are compared, as defined in [Personalization](#personalization): nothing of a fixed schedule, and
nothing that a baseline of the history already reflects. A partial answer counts as recalled. All the courses are
compared together, also by bands of predicted recall, with limits at 0.5, 0.6, 0.7, 0.8, 0.85, 0.9 and 0.95.

The engine and each rival are compared by their logarithmic loss, with each probability held between 0.001 and 0.999.
The model without personalization is compared only in the answers where it says something else. The learner's own rate
is that of earlier days, with one success and one failure more, once there are 20 answers. A rival is clearly better
when there are at least 200 answers and the engine loses by more than 0.005 per answer and by more than 4 standard
errors. These numbers are design choices.

Both this and the list of items that resist need the whole history: a snapshot is not enough.

## Rules and their support

A rule rests on published research or is a *design choice*. For published research, the table gives the strength of the
support, from strong to weak, as defined in [Evidence](evidence.md#how-to-read-this-review). *Design choice* means that
no study settles the question.

| Rule | Default | Support |
| --- | --- | --- |
| Reviews fall on different days | Always | Strong |
| Memory model | FSRS-6 | Mixed on the shape of forgetting. No known trial of its effect on learning |
| Schedule adapts to recall (`schedule`) | `adaptive` | Moderate for adapting, weak for waiting until a threshold |
| Personal factor (`personalize`) | On. 0.5 to 3, from 50 usable answers | Moderate for personalizing. This method is a design choice |
| Target retention (`targetRetention`) | 0.85 | Design choice |
| Raising the target (`onTargetIncrease`) | `keep-dates` | Design choice |
| Workload balancing (`balanceWorkload`) | On | Design choice |
| Longest interval (`maxIntervalDays`) | 100 years | Design choice |
| Failure returns the next day | Always | Design choice |
| Partial answer returns the next day (`retryPartialNextDay`) | Off | Design choice |
| Later answers on the same day (`sameDayRepeat`) | `failures-only` | Design choice |
| Optional practice (`optionalPractice`) | `count` | Design choice |
| Items that keep failing return sooner (`struggling`) | Off | Design choice |
| Mastery | Memory span of 16 days | Design choice |
| Level follows the memory span | See the table above | Mixed. The thresholds are a design choice |
| Time cost of successes and failures | Measured per learner | Moderate |
| Order of reviews | Best remembered first | Design choice |
| Limit on new material when failing (`limitNewMaterial`) | On. The rest of the numbers are in [The plan and the session](plan-and-session.md#numbers) | Weak. Design choice |
| Room for a long reading | After 3 days without new material | Design choice |
| Turns between courses | The one with least new material in 7 days | Design choice |
| Items listed as resisting | Failed at least twice, and unlikely at 0.05 for this learner | Design choice |
| Something simpler predicts clearly better than the engine | 200 answers, 0.005 per answer and 4 standard errors | Design choice |
| Leftover minutes | Items remembered worst | Design choice |
| Lower target after a break | Offered | Design choice |
| Repeat failures in the session | About 20 questions later, until correct once, and three times at most | Moderate. The exact numbers are a design choice |
| Other things between showing an item and asking about it | At least 5 | Weak. The exact number is a design choice |
| Failing what was never shown does not count | Always | Design choice |
| Different exercises for one item | When available | Moderate |
| Options in an order drawn by chance | Always, unless `keepOrder` | Design choice |
| Confused items are shown together | After the second time in 90 days | Design choice |
| Read before being asked | On, through the reading or the introduction (`introduceFirst`) | Mixed |
| Show the correct answer | Immediately | Strong for showing it, unclear for when |
| Explain why | Always | Moderate |

## Deliberate omissions

| The engine does not | Reason |
| --- | --- |
| Search for the best target retention for each learner | The search tends toward low targets, where the exact shape of forgetting matters most |
| Fit all 21 parameters of the model to each learner | At the default target, it can fill the day of a learner who forgets quickly and leave little room for new material |
| Reserve a share of the minutes for new material | More material is seen, but more of it stays half known |
| Keep items of the same group on different days | They are usually learned on the same day and rarely have room to move apart |
| Use the exam date to choose reviews | The best gap depends on how far away the test is, but that was measured with a single review. No known study compares long schedules with and without the date |

The first three are design choices. The exam date does affect the forecast and the phases of the [study
plan](course-format.md#study-plan).
