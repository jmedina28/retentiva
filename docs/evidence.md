# Evidence behind the rules

A study engine is full of small decisions: when an item comes back, what is asked, how an answer is graded. This
document reviews the research behind them. For each topic it states how strong the support is, what the studies found,
where they stop, and what the engine does. The rules themselves are described in full, each with its support, in
[Learning model](learning-model.md) and [Grading](grading.md). Where it says what the engine does, this document
specifies the engine's behavior. It does not state what is implemented; see the status note in the
[README](../README.md).

- [How to read this review](#how-to-read-this-review)
- [Summary](#summary)
- [When each item comes back](#when-each-item-comes-back)
- [What to study today](#what-to-study-today)
- [How questions are asked](#how-questions-are-asked)
- [How answers are graded](#how-answers-are-graded)
- [Guidance for host apps](#guidance-for-host-apps)
- [Open questions](#open-questions)
- [Method and limits](#method-and-limits)

## How to read this review

| Support | Meaning |
| --- | --- |
| **Strong** | Meta-analyses and experiments agree, including studies with students in real courses |
| **Moderate** | Good experiments with clear limits: few, short or confined to the laboratory |
| **Mixed** | Results point in both directions, or hold only under certain conditions |
| **Weak** | Suggestive results only, or studies of something similar |
| **Against** | The available evidence advises against the practice |
| **Design choice** | No study settles the question. The rule is a decision and is labeled as one |

The support for a rule is published research, graded with the first five labels, or a design choice. Some rules rest on
both.

Effect sizes are the ones reported by each study. For *g* and *d*, 0.2 is conventionally a small difference, 0.5 a
medium one and 0.8 a large one. Effect sizes given without a symbol read on the same scale. When the text says that no
study does something, it means that none was found.

An *item* is a single thing to remember, and an *exercise* is one way of asking for it. A *review* is a question about
an item that the learner has already studied, and an *interval* is the time between two reviews. The *host app* is the
app that embeds the engine.

> [!IMPORTANT]
> Almost everything here was measured over days or weeks, often with word lists and university students. There is almost
> nothing on studying long texts for an exam over several months, and no study has tested these rules together. Anything
> said about those cases is an inference.

## Summary

| Rule | Support | What the engine does |
| --- | --- | --- |
| [Reviewing on different days](#reviewing-on-different-days) | Strong | Never treats an item as learned after a single day |
| [Expanding intervals](#expanding-intervals) | Mixed | Lengthens intervals, because more is remembered along the way, not because the final memory is stronger |
| [Reviewing when forgetting is near](#reviewing-when-forgetting-is-near) | Moderate for adapting, weak for the threshold | Brings an item back when its estimated recall falls to the target |
| [A schedule for each learner](#a-schedule-for-each-learner) | Moderate | Adjusts the schedule to the learner gradually |
| [Target retention](#target-retention) | Design choice | Starts at 85%, unless the course proposes another value. The learner can change it, and the host app can show what each option costs in minutes. Raising it does not move reviews that already have a date |
| [The forgetting curve](#the-forgetting-curve) | Mixed | Treats the curve as a predictive formula that can be replaced, not as a law |
| [Counting the first answer of the day](#counting-the-first-answer-of-the-day) | Design choice | Counts the first answer and stores the others |
| [Balancing the workload](#balancing-the-workload) | Design choice | Moves reviews by a few days so that each day fits |
| [Taking the exam date into account](#taking-the-exam-date-into-account) | Moderate for the idea | Leaves the intervals alone. When time is left over, offers the items most likely to be forgotten |
| [Short, frequent sessions](#short-frequent-sessions) | Moderate | Encourages them without penalizing missed days |
| [Counting the cost of a failure](#counting-the-cost-of-a-failure) | Moderate | Includes it in the time budget. Speed does not change the grade |
| [Ordering overdue reviews](#ordering-overdue-reviews) | Design choice | Starts with what is best remembered, within each priority |
| [Slowing down new material](#slowing-down-new-material) | Weak; design choice | Admits less when the learner fails more than the target allows. Something new always enters when nothing is pending |
| [Returning after a break](#returning-after-a-break) | Design choice | Spreads the backlog out, with no new material meanwhile |
| [Mixing topics](#mixing-topics) | Mixed | Mixes them, and also allows studying by topic |
| [Separating similar items](#separating-similar-items) | Mixed | Keeps one question from answering another. Spacing out new words from the same field is left to the course author |
| [Testing instead of rereading](#testing-instead-of-rereading) | Strong | Always asks, rather than only showing the text again |
| [Reading first](#reading-first) | Mixed | Reads first. Asking on the same day is a matter of convenience |
| [Repeating a failure until one correct answer](#repeating-a-failure-until-one-correct-answer) | Moderate | Repeats it, with about twenty questions in between |
| [Asking for the same item in several ways](#asking-for-the-same-item-in-several-ways) | Moderate | Varies the exercise |
| [One item, one answer](#one-item-one-answer) | Moderate | Makes it the main rule for writing a course |
| [From recognizing to applying](#from-recognizing-to-applying) | Mixed | Uses levels as an aid, with some application questions from early on |
| [Multiple-choice questions](#multiple-choice-questions) | Moderate | Uses them, with credible options and always showing the correct one afterward |
| [Producing the answer](#producing-the-answer) | Moderate, but small | Asks for it mainly in definitions and enumerations |
| [Both directions in a language](#both-directions-in-a-language) | Moderate | Asks in both, each with its own memory state |
| [From facts to cases](#from-facts-to-cases) | Mixed | Asks about cases separately |
| [Reciting](#reciting) | Weak | Optional, for text that must be known verbatim |
| [Testing before reading](#testing-before-reading) | Mixed | Off unless requested |
| [Showing the correct answer](#showing-the-correct-answer) | Strong | Always, from the first failure |
| [Explaining why](#explaining-why) | Moderate | Explains, briefly |
| [Automatic grading](#automatic-grading) | Moderate | Grades automatically whenever possible, and lets the learner contest the result |
| [Answers given with doubt](#answers-given-with-doubt) | Weak | Lets the learner mark them, and asks only in self-assessed exercises. Bringing them back sooner is a hypothesis |
| [All or nothing](#all-or-nothing) | Design choice | Counts an incomplete answer as `incorrect`, not `partial`, and stores which parts were right |
| [Forgiving typos](#forgiving-typos) | Design choice | Forgives one letter in a word of five or more letters, unless it is the first or the last, or it makes another word that the course or the language plug-in knows |
| [Copying the answer after a failure](#copying-the-answer-after-a-failure) | Against | Does not ask for it. The answer is covered and written again |
| [Help with struggling items](#help-with-struggling-items) | Mixed | Offers it after the attempt, never before |

The remaining topics belong to the host app. They are recommendations, not engine rules.

| Topic | Support | Recommendation |
| --- | --- | --- |
| [Streaks, points and badges](#streaks-points-and-badges) | Mixed | Leave them off by default. Report the days studied in the last month |
| [Reminders](#reminders) | Mixed | Send at most one a day, and only if the learner has not studied |
| [Showing a forecast](#showing-a-forecast) | Mixed | Show it with a margin, and let the learner hide it |

## When each item comes back

The engine estimates the probability that a learner recalls an item on a given day. It uses FSRS-6, a memory model from
the open-source project [Open Spaced Repetition](https://github.com/open-spaced-repetition). None of the experiments
reviewed here uses FSRS-6, so they support the rules around the model, not the model itself.

### Reviewing on different days

**Strong.** This is the best-established finding in the whole list. In the classic meta-analysis, learners recalled
47.3% after spaced reviews and 36.7% after massed ones, that is, back to back. In classrooms the advantage holds, but it
is smaller and very uneven: *d* = 0.54 overall, and *g* = 0.24 in mathematics courses. In medical education, a 2026
meta-analysis of 13 studies reports 0.78 over standard ways of studying. Among 26,258 physicians, asking again over
several months led to 58% correct answers, against 43%.

*Limits.* Of the 271 comparisons in the classic meta-analysis, 240 test memory after less than a day and only one after
more than a month. The evidence at the scale of weeks comes from classrooms, and there no delay exceeds 42 days. The
study with physicians compares repeating with not repeating, not with massed repetition.

*Sources.* [Cepeda et al., 2006](https://doi.org/10.1037/0033-2909.132.3.354) ·
[Mawson and Kang, 2025](https://doi.org/10.3390/bs15060771) ·
[Murray et al., 2025](https://doi.org/10.1007/s10648-025-10035-1) ·
[Maye and Hurley, 2026](https://doi.org/10.1111/tct.70353) ·
[Price et al., 2025](https://doi.org/10.1097/ACM.0000000000005856)

### Expanding intervals

**Mixed.** With the same number of reviews, expanding the intervals leaves no more memory at the end than keeping them
equal: *g* = 0.03, which is no difference. What has been observed is better recall along the way. The claim that
expansion also saves reviews comes from models and simulations, not from tests of memory.

*Limits.* Most studies use word lists with few reviews of each word. One with texts found no difference either, and
expanding seems to help more when there are more reviews. When the reviews fall on different days, one study favors
expanding.

*Sources.* [Latimier et al., 2021](https://doi.org/10.1007/s10648-020-09572-8) ·
[Kim and Webb, 2022](https://doi.org/10.1111/lang.12479) ·
[Kang et al., 2014](https://doi.org/10.3758/s13423-014-0636-z) ·
[Karpicke and Bauernschmidt, 2011](https://doi.org/10.1037/a0023436) ·
[Gerbier et al., 2014](https://doi.org/10.1080/09658211.2014.944916) ·
[Su et al., 2023](https://doi.org/10.1109/TKDE.2023.3251721) ·
[Karpicke and Roediger, 2010](https://doi.org/10.3758/MC.38.1.116)

### Reviewing when forgetting is near

**Moderate for adapting, weak for the threshold.** Bringing each item back according to how well it is remembered,
rather than on fixed dates, wins in several experiments. Waiting until the probability of recall drops to a given figure
is a separate claim. The only experiment that compares thresholds with people consists of a single 22-minute session. In
data from a language app, reviewing the worst-remembered items more often did better than waiting for a threshold,
although learners were not randomly assigned.

*Limits.* None of these studies uses FSRS in any version. They do not show that scheduling with it makes people learn
more.

*Sources.* [Mettler et al., 2016](https://doi.org/10.1037/xge0000170) ·
[Lindsey et al., 2014](https://doi.org/10.1177/0956797613504302) ·
[Eglington and Pavlik, 2020](https://doi.org/10.1038/s41539-020-00074-4) ·
[Tabibian et al., 2019](https://doi.org/10.1073/pnas.1815156116)

### A schedule for each learner

**Moderate.** In a Spanish course, personalized review beat a uniform schedule by 10% in relative terms one month after
the course (*d* = 0.88). The following semester the advantage was much smaller (*d* = 0.18). In an app for the driving
theory test, with thousands of users, choosing questions with a model reduced forgetting compared with choosing them at
random or by difficulty.

Personalization does not always win. In one algebra study, topics reviewed on an adaptive schedule could not be told
apart from topics that were not reviewed. It is published only as a one-page abstract, without figures. With law
students there is a single small trial, of 47 people in groups of 28 and 19. It compares two algorithms that both react
to the answers, and the more elaborate one, SM-2, beat the simpler Leitner system in the final exam and not in the
assignments. It says nothing about adaptive against fixed schedules.

A single parameter per learner already improves prediction, a result obtained with a different memory model. Whether
that parameter alone also improves recall has been examined only in simulation.

Two further decisions are design choices. The engine personalizes the schedule because an unadjusted one would not suit
learners who forget differently from what the model assumes. It pairs personalization with a moderate [target
retention](#target-retention), because a high one could fill the day of a learner with poor memory with reviews and
leave little room for new material.

*Limits.* No trial uses FSRS-6 and ends in an exam. With an equal number of reviews, the study with physicians found no
differences between ways of spacing them: reviewing matters more than fine-tuning the day.

*Sources.* [Lindsey et al., 2014](https://doi.org/10.1177/0956797613504302) ·
[Mozer and Lindsey, 2016](https://doi.org/10.4324/9781315413570-8) ·
[Upadhyay et al., 2021](https://doi.org/10.1038/s41539-021-00105-8) ·
[Cao and Carvalho, 2025](https://escholarship.org/uc/item/4kc1n6k1) ·
[Colbran et al., 2018](https://doi.org/10.14742/apubs.2018.1923) ·
[Eglington and Pavlik, 2023](https://doi.org/10.1007/s40593-022-00296-0) ·
[Van der Velde et al., 2024](https://doi.org/10.1007/s11257-024-09401-5) ·
[Price et al., 2025](https://doi.org/10.1097/ACM.0000000000005856)

### Target retention

**Design choice.** Target retention is the probability of recall at which an item comes back. No study has compared
targets of 80, 85 and 90% with people over several months. The engine starts at 85%. A lower target frees time for new
material, and a very high one is expensive in reviews. Once the whole course has been covered and there is time to
spare, the choice is expected to matter little.

*Limits.* There are only weak grounds for preferring 85% to 90%. When a failure costs much more time than a success, for
instance because the learner rereads a long passage, a higher target may pay off. A target of 85% also leaves more items
partly known than a higher one would, and somewhat less may be remembered some weeks after an exam.

**Changing the target midway.** Raising the target does not move reviews that already have a date. Moving them all at
once would pile up reviews on a single day. Lowering it applies to every item immediately, because that only removes
reviews. This too is a design choice.

The often-cited "85% rule" is unrelated. It was derived for another kind of learning and does not concern memory. That
the figure is the same is a coincidence.

*Sources.* [Eglington and Pavlik, 2020](https://doi.org/10.1038/s41539-020-00074-4) ·
[Khajah et al., 2014](https://doi.org/10.1111/tops.12077) ·
[Wilson et al., 2019](https://doi.org/10.1038/s41467-019-12552-4)

### The forgetting curve

**Mixed.** There is no agreement on the exact shape of forgetting. A simple exponential usually fits group data poorly,
but averaging over many people changes the shape of the curve. In one study with individual data the exponential fitted
each person best, although the analysis that accounts for the flexibility of each curve preferred a power function
(Averell and Heathcote, 2011). An earlier study with individual data found the opposite: a power function described each
person much better (Wixted and Ebbesen, 1997). The FSRS-6 curve is not among those compared in these papers. The engine
therefore treats it as a predictive formula that can be replaced. Near 90% recall the shape hardly matters, because all
the candidates give almost the same interval. It matters more as the target falls.

*Limits.* Predicting recall well is not the same as deciding well when to review. A memory model should also be compared
with simple baselines that ignore the interval altogether. In the public
[srs-benchmark](https://github.com/open-spaced-repetition/srs-benchmark), run on the review logs of about 10,000 people
without same-day reviews, a moving average that ignores the interval has a lower prediction error (a log loss of 0.337)
than FSRS-6 with parameters fitted to each person (0.346).

*Sources.* [Wixted and Ebbesen, 1997](https://doi.org/10.3758/BF03211316) ·
[Averell and Heathcote, 2011](https://doi.org/10.1016/j.jmp.2010.08.009) ·
[Murre and Chessa, 2011](https://doi.org/10.3758/s13423-011-0076-y) ·
[Radvansky et al., 2024](https://doi.org/10.3758/s13423-024-02514-3) ·
[Kornell and Bjork, 2025](https://doi.org/10.3390/bs15070924)

### Counting the first answer of the day

**Design choice.** A correct answer given right after seeing the material says little about how much will be remembered.
Leaving such answers out of the memory estimate is prudent but untested, and they may still carry some information. The
engine stores every answer, so the rule can be checked against a learner's history.

Sleeping between two reviews helped a great deal in one small study. The others disagree on whether the advantage lasts.

*Sources.* [Vaughn et al., 2016](https://doi.org/10.3758/s13421-016-0606-y) ·
[Mazza et al., 2016](https://doi.org/10.1177/0956797616659930) ·
[Cousins et al., 2021](https://doi.org/10.1093/sleep/zsaa210) ·
[Bell et al., 2014](https://doi.org/10.1080/09658211.2013.778294)

### Balancing the workload

**Design choice.** Moving a review by a few days costs very little recall, because the curve is almost flat around the
best moment. The purpose is to make each day manageable, not to improve memory. The benefit is expected mainly for
people who study almost every day.

*Sources.* [Cepeda et al., 2008](https://doi.org/10.1111/j.1467-9280.2008.02209.x)

### Taking the exam date into account

**Moderate for the idea.** The best gap between two reviews depends on how far away the test is. For a test in a week,
it is between 20 and 40% of that time. For a test in a year, between 5 and 10%.

*Limits.* Those figures were measured with a single review. In classrooms the results differ: one study with
sixth-graders agrees, and one with primary pupils found no difference between gaps of one and eight days. No study has
compared a schedule of many reviews that knows the exam date with one that does not. The engine does something simpler:
when time is left over, it offers the items most likely to be forgotten. That is a design choice.

**A review on the day before** has been tested in a science class. Students answered correctly 86% of what had been
asked once on the day before the exam, 77% of what had been asked at the end of the lesson and 64% of what had not been
asked. Part of the gain may come from having seen the question already, because the exam used the same ones. The engine
does not schedule such a review by itself.

*Sources.* [Cepeda et al., 2008](https://doi.org/10.1111/j.1467-9280.2008.02209.x) ·
[Küpper-Tetzel et al., 2014](https://doi.org/10.1007/s11251-013-9285-2) ·
[Rogers and Cheung, 2021](https://doi.org/10.1017/S0272263120000236) ·
[McDaniel et al., 2011](https://doi.org/10.1037/a0021782)

## What to study today

### Short, frequent sessions

**Moderate.** Spreading the same time over several days beats concentrating it in one. With French vocabulary, three
days of ten minutes led to 35% better recall four days later than a single half hour.

*Limits.* No study shows that the learner must come **every** day, and how long a session should last is unknown.

*Sources.* [Bloom and Shuell, 1981](https://doi.org/10.1080/00220671.1981.10885317) ·
[Mawson and Kang, 2025](https://doi.org/10.3390/bs15060771)

### Counting the cost of a failure

**Moderate.** Failing takes more seconds than answering correctly, and taking that into account changes which practice
is most efficient. Whether speed helps to decide how well something is known has not been tested separately: a scheduler
that used speed and accuracy together beat fixed schedules. The engine measures time to plan the day, not to grade.

*Sources.* [Eglington and Pavlik, 2020](https://doi.org/10.1038/s41539-020-00074-4) ·
[Mettler et al., 2016](https://doi.org/10.1037/xge0000170)

### Ordering overdue reviews

**Design choice.** No experiment tests the order in which to clear a backlog, and the indirect evidence conflicts. In
favor of starting with what is still remembered: it takes less time. Against: in the driving theory app and in the
language app, giving more weight to what was remembered worst worked well.

The engine starts with what is best remembered, so that a sudden drop in the available time costs as little recall as
possible. After an absence of only a few days, starting with the worst-remembered items may do better.

*Sources.* [Kornell and Metcalfe, 2006](https://doi.org/10.1037/0278-7393.32.3.609) ·
[Upadhyay et al., 2021](https://doi.org/10.1038/s41539-021-00105-8) ·
[Tabibian et al., 2019](https://doi.org/10.1073/pnas.1815156116) ·
[Reddy et al., 2016](https://doi.org/10.1145/2939672.2939850)

### Slowing down new material

**Weak; design choice.** When more material enters than can be reviewed, the queue grows. A model predicts it and a
fifteen-minute experiment with 331 people observed it. No study tests a limit on new material or suggests a threshold,
and in the driving theory app the method that won always gave new material first.

The engine admits less new material when the learner fails more than the target allows. The aim is to have fewer days on
which the work does not fit. The limit is not expected to help much if the available time suddenly shrinks. It is on by
default, and a learner who wants to go faster can turn it off. Something new always enters when nothing is pending, so
that the limit cannot stall a learner indefinitely.

*Sources.* [Reddy et al., 2016](https://doi.org/10.1145/2939672.2939850) ·
[Upadhyay et al., 2021](https://doi.org/10.1038/s41539-021-00105-8)

### Returning after a break

**Design choice.** No trial has studied this with reviews. The indirect evidence is reassuring: overshooting the ideal
day worsens recall only gradually, and missing one occasion does not ruin a habit. In a large experiment with gym
members, one of the measures that worked best was a small payment for coming back.

*Sources.* [Cepeda et al., 2008](https://doi.org/10.1111/j.1467-9280.2008.02209.x) ·
[Lally et al., 2010](https://doi.org/10.1002/ejsp.674) ·
[Milkman et al., 2021](https://doi.org/10.1038/s41586-021-04128-4)

### Mixing topics

**Mixed.** Mixing helps learners tell similar things apart and choose the method for a problem (*g* = 0.42 overall). In
real classes, one month later, it won in science, 63% against 54%, and in mathematics, 61% against 38%. With texts the
effect is unclear, and with words it reverses (*g* = −0.39). Alternating study items from two unrelated subjects neither
helped nor hurt.

*Limits.* Almost all of this work measures learning categories or solving problems, not remembering isolated facts.

*Sources.* [Brunmair and Richter, 2019](https://doi.org/10.1037/bul0000209) ·
[Sana and Yan, 2022](https://doi.org/10.1177/09567976211057507) ·
[Rohrer et al., 2020](https://doi.org/10.1037/edu0000367) ·
[Hausman and Kornell, 2014](https://doi.org/10.1016/j.jarmac.2014.03.003)

### Separating similar items

**Mixed.** Learning new words from the same field together, such as colors or fruits, takes more attempts (*d* = 0.73),
but it is not clear that they are remembered worse afterward. It is prudent not to introduce them on the same day, and
the course author is the one who can separate them. For two questions about the same passage there is no evidence: the
engine separates them only so that one does not give away the answer to the other. When a learner confuses two things
already studied, comparing them side by side may help. That is an inference from the studies on
[mixing](#mixing-topics).

*Limits.* The full text of a 2026 meta-analysis (Li et al.) was not accessible.

*Sources.* [Nakata and Suzuki, 2019](https://doi.org/10.1017/s0272263118000219) ·
[Li et al., 2026](https://doi.org/10.1016/j.system.2026.104141) ·
[Oliva and Storm, 2023](https://doi.org/10.1007/s00426-022-01729-0)

## How questions are asked

### Testing instead of rereading

**Strong.** Learners who test themselves remember more after a few days than those who reread for the same time:
*g* = 0.50 in the laboratory and 0.33 in classrooms. The advantage grows if the answer is shown (0.73) and if the final
test comes a day later or more (0.69). After five minutes rereading wins, which is why it is deceptive.

*Limits.* The gain is mostly in what was asked. If the answer is not shown and half of the attempts fail, there is no
advantage. In mathematics the effect is unclear (*g* = 0.18, with an interval that includes zero), and some authors
argue that it disappears with very complex material. In law there is little: one course in which quizzes with
corrections raised grades, without random assignment, and one laboratory study which warns that practicing only some of
the questions can harm the related ones.

*Sources.* [Rowland, 2014](https://doi.org/10.1037/a0037559) ·
[Roediger and Karpicke, 2006](https://doi.org/10.1111/j.1467-9280.2006.01693.x) ·
[Yang et al., 2021](https://doi.org/10.1037/bul0000309) ·
[Gereau and Mulligan, 2026](https://doi.org/10.1037/xlm0001634) ·
[Murray et al., 2025](https://doi.org/10.1007/s10648-025-10035-1) ·
[Van Gog and Sweller, 2015](https://doi.org/10.1007/s10648-015-9310-x) ·
[Sargent and Curcio, 2012](https://readingroom.law.gsu.edu/faculty_pub/500) ·
[Buckley and Neumann, 2018](https://doi.org/10.23880/pprij-16000147)

### Reading first

**Mixed.** Reading and then testing beats rereading (*d* = 0.74 after a week). When to ask the first question is
unresolved. In two physiology courses, waiting five days was better than waiting one in the final exam, but not a week
later. With texts, asking immediately led to better recall after a week in one experiment and made no difference in
another. In a related case, the gap between the first attempts, coming back on several days erased almost all of the
difference. The engine asks on the same day because that guarantees that the first question arrives, not because it is
known to be best.

**Within the day,** leaving something in between helps. With words and their definitions, putting five other questions
before the first one, instead of asking at once, raised recall two days later from 44 to 52%. It was measured in a
laboratory, with words and once. The engine leaves at least five other things in between, and that number is a design
choice.

*Sources.* [Latimier et al., 2019](https://doi.org/10.1038/s41539-019-0053-1) ·
[Cadaret and Yates, 2018](https://doi.org/10.1152/advan.00104.2017) ·
[Karpicke and Roediger, 2007](https://doi.org/10.1037/0278-7393.33.4.704) ·
[Karpicke and Roediger, 2010](https://doi.org/10.3758/MC.38.1.116) ·
[Rawson et al., 2018](https://doi.org/10.1037/xap0000146)

### Repeating a failure until one correct answer

**Moderate.** Answering correctly several times on the first day helps at first, but the advantage fades as the learner
comes back on other days: what matters most is the number of days on which an item is practiced. One correct answer is
enough, provided that the learner does come back. The repetition should not be immediate. Recall improves with other
questions in between, and more of them is better. With words in a foreign language, leaving 19 in between instead of
three raised recall one week later from 20 to 48%, at the cost of more attempts: 103 instead of 87.

*Limits.* The result with 19 was measured when the words were learned and when they were reviewed a week later, with 116
university students. In other work the advantage shrinks as the learner reviews on further days
([Rawson et al., 2018](https://doi.org/10.1037/xap0000146)). Authors disagree about stopping at one correct answer: some
advise three on the first day.

**Rereading after a failure** has good support when it follows every attempt: 78 to 84% after a week, against 45 to 55%
without rereading. The engine offers the passage from the first failure.

*Sources.* [Rawson and Dunlosky, 2011](https://doi.org/10.1037/a0023956) ·
[Vaughn et al., 2016](https://doi.org/10.3758/s13421-016-0606-y) ·
[Higham et al., 2022](https://doi.org/10.1037/edu0000693) ·
[Walsh et al., 2023](https://doi.org/10.3758/s13421-022-01361-8) ·
[Pyc and Rawson, 2009](https://doi.org/10.1016/j.jml.2009.01.004) ·
[Nakata et al., 2023](https://doi.org/10.1111/lang.12553) ·
[Karpicke and Roediger, 2010](https://doi.org/10.3758/MC.38.1.116)

### Asking for the same item in several ways

**Moderate.** Varying the question prepares learners better for a new one. They tend to believe the opposite, because
variation feels harder.

*Limits.* The tests come immediately or within two days. According to other authors, a 2010 study (Butler) found no
difference; its full text was not accessible. No study says how many variants are needed.

*Sources.* [Butler et al., 2017](https://doi.org/10.1037/xap0000142) ·
[Butowska-Buczyńska et al., 2024](https://doi.org/10.1073/pnas.2413511121) ·
[Butler, 2010](https://doi.org/10.1037/a0019902)

### One item, one answer

**Moderate.** Learners learn mainly what they are asked. In facts with three terms or more, asking for one term
strengthens the others no more than rereading them does (*d* = 0.06, with an interval that includes zero). Pairs of
words are an exception: [asking in one direction helps the other](#both-directions-in-a-language). The most important
rule for writing a course follows from this: **if two questions call for different answers, they are two items.**

*Sources.* [Pan et al., 2016](https://doi.org/10.1037/edu0000074) ·
[Pan and Rickard, 2018](https://doi.org/10.1037/bul0000151)

### From recognizing to applying

**Mixed.** Adapting difficulty to each learner has several trials in its favor and one with no advantage: in a
university course it did no better than fixed questions, and rereading beat both, although that lead faded as the delay
grew. A fixed ladder, the same for everyone, does not: in one study it did not even beat notetaking. Practicing only
facts did not prepare learners for application questions, while mixed practice did. The order itself was not tested.
Tying the rise in level to how long an item is remembered is untested.

The engine has four levels: `recognize`, `complete`, `recall` and `apply`. It moves up as the item is remembered for
longer, moves down after a failure and includes some application questions from early on.

*Sources.* [Heitmann et al., 2018](https://doi.org/10.3389/fpsyg.2018.02596) ·
[Heitmann et al., 2021](https://doi.org/10.1037/h0101865) ·
[Heitmann et al., 2022](https://doi.org/10.1016/j.learninstruc.2021.101526) ·
[Obergassel et al., 2025](https://doi.org/10.1016/j.learninstruc.2024.102028) ·
[Greving et al., 2020](https://doi.org/10.1111/jcal.12445) · [Agarwal, 2019](https://doi.org/10.1037/edu0000282)

### Multiple-choice questions

**Moderate.** In classrooms, formats that ask learners to recognize the answer teach as much as formats that ask them to
recall it (0.52 for both). It matters to show the correct option afterward and to make the wrong ones credible. There
are two risks. A wrong option may be remembered as true, which showing the correct one reduces. And the right option may
later be chosen in similar questions where it no longer applies. For that reason, when the options are drawn from
related facts, those facts must be asked as well.

*Sources.* [Yang et al., 2021](https://doi.org/10.1037/bul0000309) ·
[Roediger and Marsh, 2005](https://doi.org/10.1037/0278-7393.31.5.1155) ·
[Butler and Roediger, 2008](https://doi.org/10.3758/MC.36.3.604) ·
[Little et al., 2012](https://doi.org/10.1177/0956797612443370) ·
[Alamri and Higham, 2022](https://doi.org/10.1037/xlm0001138)

### Producing the answer

**Moderate, but small.** Giving the answer beats only thinking it by a small margin (*g* = 0.17). Thinking it also works
if the correct answer is shown afterward (0.59). If it is not shown, no overall benefit was found (0.04), although the
interval is wide. With definitions, the advantage of giving the answer seems larger. Writing takes more time.

*Sources.* [Yu et al., 2025](https://doi.org/10.1007/s10648-025-10024-4) ·
[Tauber et al., 2018](https://doi.org/10.1016/j.jarmac.2016.10.004) ·
[Rivers et al., 2025](https://doi.org/10.1007/s10648-025-10040-4)

### Both directions in a language

**Moderate.** Asking in one direction helps the other, but each mainly improves its own test: production is learned by
producing. After a day, practicing both helped in the harder direction. No difference was seen in the easier one, where
scores were already near the maximum. Giving each direction its own memory state is an inference from these results, not
something they test.

*Sources.* [Pan and Rickard, 2018](https://doi.org/10.1037/bul0000151) ·
[Soderstrom, 2026](https://doi.org/10.3390/bs16091705) ·
[Steinel et al., 2007](https://doi.org/10.1017/S0272263107070271)

### From facts to cases

**Mixed.** Practicing with questions helps in another format if the answer is the same (*d* = 0.58). It helps less with
applying or inferring (0.32). These averages may be too high: there are signs of publication bias and, once the authors
correct for it, no transfer is left when the answer is a different one and the practice was not elaborated. Evidence on
what was not asked conflicts: a gain in the classroom studies taken together (*g* = 0.32), and none that is reliable in
the main meta-analysis of transfer or in a recent course. Cases are learned with cases: in medicine, rehearsing with
simulated patients prepared students better for such patients than written tests did.

*Sources.* [Pan and Rickard, 2018](https://doi.org/10.1037/bul0000151) ·
[Yang et al., 2021](https://doi.org/10.1037/bul0000309) ·
[Glaser and Richter, 2023](https://doi.org/10.1177/00986283231218943) ·
[Van Eersel et al., 2016](https://doi.org/10.3389/fpsyg.2016.01977) ·
[Larsen et al., 2013](https://doi.org/10.1007/s10459-012-9379-7)

### Reciting

**Weak.** No experiment asks for exactly this. In 1917, reading a little and reciting the rest beat reading alone. In
2014, with adults, the result was not replicated. In its favor, recalling whole paragraphs helped more with new
questions than filling in gaps, although there the ideas counted and not the exact words. The engine offers recitation
for text that must be known verbatim, and it does not replace questions.

*Sources.* Gates (1917), *Recitation as a factor in memorizing*, Archives of Psychology 40 ·
[McDermott and Naaz, 2014](https://doi.org/10.1016/j.jarmac.2014.06.006) ·
[Hinze and Wiley, 2011](https://doi.org/10.1080/09658211.2011.560121)

### Testing before reading

**Mixed.** It helps learners remember exactly what was asked (*g* = 0.54) and hardly anything else (*g* = 0.04). In
classrooms it helps less than testing afterward (0.19 against 0.54), and the effect fades in about two weeks. In five
experiments with texts the order was reversed: testing before reading did better. It is off by default. When a learner
requests it, those failures do not count toward the memory estimate, because there is nothing to forget yet.

*Sources.* [St. Hilaire et al., 2024](https://doi.org/10.3758/s13423-023-02353-8) ·
[Pan and Sana, 2021](https://doi.org/10.1037/xap0000345) · [Yang et al., 2021](https://doi.org/10.1037/bul0000309) ·
[Pan et al., 2026](https://doi.org/10.1037/mac0000302)

## How answers are graded

### Showing the correct answer

**Strong.** Showing it after a failure multiplied recall one week later by almost six. **When** to show it is less
clear. In real classes, doing so immediately usually wins. In the laboratory, waiting usually wins, but among university
students that advantage disappears once the delays are equated. Across 38 university classes it made no difference. The
engine shows the answer immediately for simplicity. In a mock exam it can come at the end.

*Sources.* [Pashler et al., 2005](https://doi.org/10.1037/0278-7393.31.1.3) ·
[Kulik and Kulik, 1988](https://doi.org/10.3102/00346543058001079) ·
[Metcalfe et al., 2009](https://doi.org/10.3758/mc.37.8.1077) ·
[Butler et al., 2007](https://doi.org/10.1037/1076-898X.13.4.273) ·
[Fyfe et al., 2021](https://doi.org/10.1177/25152459211027575)

### Explaining why

**Moderate.** An explanation achieves more than the answer alone (0.49 against 0.32), and saying only "right" or "wrong"
is almost useless (0.05). In one study the advantage appeared in new questions and not when the same one was repeated. A
later meta-analysis finds it in simple recall as well. Showing the literal sentence from the source has not been tested:
the engine does it so that anyone can verify the answer.

*Sources.* [Van der Kleij et al., 2015](https://doi.org/10.3102/0034654314564881) ·
[Mertens et al., 2022](https://doi.org/10.1037/edu0000764) · [Butler et al., 2013](https://doi.org/10.1037/a0031026) ·
[Ryan et al., 2020](https://doi.org/10.1007/s40037-020-00606-z)

### Automatic grading

**Moderate.** Learners who graded themselves accepted 42% of their wrong or incomplete answers as right, against 18% for
a simple program. Treating something as known too early removes reviews. Learners who judged their answers less
accurately recalled less two days later. Whether the loss lasts for weeks has not been measured. The program makes
mistakes too, and rejected 26% of the correct answers. For that reason the learner must be able to contest a grade.

*Sources.* [Grimaldi and Karpicke, 2014](https://doi.org/10.1037/a0033208) ·
[Dunlosky and Rawson, 2012](https://doi.org/10.1016/j.learninstruc.2011.08.003) ·
[León et al., 2023](https://doi.org/10.1007/s10648-023-09819-0)

### Answers given with doubt

**Weak.** Correct answers given with doubt are forgotten more: after a week, 23% remained of those given with very low
confidence and 51% of those given with high confidence. Whether bringing their review forward helps is untested. It is a
hypothesis, and the stored history makes it possible to check whether it improves prediction.

Asking about doubt is not free either. Requesting a judgment about learning changes what is remembered, on average for
the better (*g* = 0.22), although not with unrelated words. Asking how confident the learner is in an answer is a
different request, and in one study it got in the way of learning rules. The learner can therefore mark an answer as
doubtful, but the engine does not ask when it does the grading.

*Sources.* [Pashler et al., 2005](https://doi.org/10.1037/0278-7393.31.1.3) ·
[Butler et al., 2008](https://doi.org/10.1037/0278-7393.34.4.918) ·
[Ingendahl et al., 2025](https://doi.org/10.1037/bul0000487) ·
[Double et al., 2025](https://doi.org/10.1007/s11409-025-09413-5)

### All or nothing

**Design choice.** No study addresses how to count an exercise that is only partly right. There is an arithmetic
drawback. If each of four gaps is known at 90% and they are independent, all four come out right only 66% of the time,
and the engine would conclude that the item is forgotten faster than it is. For this reason the engine stores which
parts were right, and the [validator](course-format.md#validation) warns about exercises with many gaps.

An incomplete answer is not graded `partial`. For the memory model that result means the item was recalled, so the
review would move further away. When the exercise is repeated the whole sentence is shown, because practicing only one
part can cause the rest to be forgotten.

*Sources.* [Pan et al., 2016](https://doi.org/10.1037/edu0000074) ·
[Murayama et al., 2014](https://doi.org/10.1037/a0037505)

### Forgiving typos

**Design choice.** Typing on a phone leaves errors even when copying, so a typo does not mean that the answer is
unknown. No study says how many letters to forgive, so [the number of this specification](grading.md#typing-errors) is
a choice. One study does show the danger: of the wrong answers that a program accepted, 65% contained a false fact. The
engine therefore prefers to reject a slip than to accept another answer. It never forgives a digit, a word that is
missing or the first letter of one, which is where many languages say no. Nor does it forgive what forms another word,
when the course uses that word or a [language plug-in](grading.md#languages-as-plug-ins) recognizes it.

*Sources.* [Palin et al., 2019](https://doi.org/10.1145/3338286.3340120) ·
[Grimaldi and Karpicke, 2014](https://doi.org/10.1037/a0033208)

### Copying the answer after a failure

**Against.** In the experiments of one research group, with rare English words, putting the answer into one's own words
beat both copying it and reading it. Covering the answer and writing it again has more support: a meta-analysis with
schoolchildren, in spelling and mathematics, favors it.

*Sources.* [Khin and Pan, 2026](https://doi.org/10.1080/00220973.2026.2636103) ·
[Joseph et al., 2012](https://doi.org/10.1002/pits.20622)

### Help with struggling items

**Mixed.** A sentence that lets the learner guess the word helps at the time and worsens later recall. A hint after a
failure improved nothing in three classroom experiments. In another study, revealing the letters one by one until the
learner got the word led to better recall the following day than showing the answer. Hints adjusted to the learner work
if almost every attempt would fail without them, and if they are then withdrawn.

An item that fails many times usually needs something else: splitting it, a better question or a mnemonic. A right
answer given with one hint is at most `partial`, and with more than one hint the result is `incorrect`. Both limits are
design choices.

*Sources.* [Van den Broek et al., 2018](https://doi.org/10.1111/lang.12285) ·
[Van den Broek et al., 2019](https://doi.org/10.1037/xap0000212) ·
[Finn and Metcalfe, 2010](https://doi.org/10.3758/MC.38.7.951) ·
[Fiechter and Benjamin, 2019](https://doi.org/10.3758/s13423-019-01617-6) ·
[Vaughn et al., 2022](https://doi.org/10.1002/acp.3929)

## Guidance for host apps

The engine has no user interface. Motivation, reminders and the way a forecast is shown belong to the host app. This
section gives recommendations, not engine rules.

### Streaks, points and badges

**Mixed.** On average, game elements improve learning somewhat (*g* = 0.49), but in one study of programming courses the
boost declined after four weeks and later recovered in part. Streaks cut both ways. Seeing one intact encourages: 92%
continued, against 65% with no record. Seeing one broken discourages: 45%, against 61%. Those tasks lasted minutes. With
60,000 schoolchildren, highlighting streaks and sending personal reminders both raised the use of a platform. Streaks
also improved mathematics scores compared with no message.

The recommendation is to leave streaks, points and badges off by default. It is a design choice made out of respect for
the learner, not something that the evidence requires. To show consistency, "18 of the last 30 days" is better than a
count that returns to zero, because people persist more with goals that allow an occasional miss.

*Sources.* [Sailer and Homner, 2020](https://doi.org/10.1007/s10648-019-09498-w) ·
[Silverman and Barasch, 2023](https://doi.org/10.1093/jcr/ucac029) ·
[Aulagnon et al., 2025](https://doi.org/10.1016/j.econedurev.2025.102721) ·
[Sharif and Shu, 2017](https://doi.org/10.1509/jmr.15.0231) ·
[Rodrigues et al., 2022](https://doi.org/10.1186/s41239-021-00314-6)

### Reminders

**Mixed.** A reminder increases study on the day it arrives. Planning when to study helped children keep going for five
weeks, but in online courses its effect faded after the first few. In another study, however, learners studied less on
days without a reminder than if there had never been one. With more than 9,000 university students, a weekly plan and
messages did not change grades, and in 247 online courses planning did not change how many people finished. A reminder
is a convenience, not an improvement in learning. The recommendation is to send at most one a day, and only if the
learner has not studied. That limit is a design choice.

*Sources.* [Breitwieser et al., 2023](https://doi.org/10.1016/j.compedu.2023.104879) ·
[Nobbe et al., 2024](https://doi.org/10.1038/s41539-024-00253-7) ·
[Oreopoulos et al., 2022](https://doi.org/10.3368/jhr.57.1.0919-10426r1) ·
[Kizilcec et al., 2020](https://doi.org/10.1073/pnas.1921417117)

### Showing a forecast

**Mixed.** People are poor judges of how much they will remember, so an external estimate makes sense. Showing
dashboards and predictions, however, has not been shown to improve grades: in a review of 38 studies, most effects on
achievement are null or small, although participation often rises. One paper favors showing learners the model of what
they know; its full text was not accessible. A forecast is there to help learners decide how much to study. The
recommendation is to show it with a margin and to let the learner hide it.

*Sources.* [Kaliisa et al., 2024](https://doi.org/10.1145/3636555.3636884) ·
[Valle et al., 2021](https://doi.org/10.1007/s11423-021-09998-z) ·
[Kornell and Bjork, 2009](https://doi.org/10.1037/a0017350) ·
[Long and Aleven, 2017](https://doi.org/10.1007/s11257-016-9186-6)

## Open questions

The search found no study that establishes:

- that FSRS, in any version, makes people **learn more** than a fixed schedule;
- which target retention is best over several months;
- in what order overdue reviews should be cleared;
- whether a schedule that knows the exam date beats one that does not;
- how many different exercises an item needs;
- whether counting a partly right exercise as a failure helps or hurts;
- whether any of this changes with texts that must be known verbatim, or with preparation that lasts many months.

**Simulations can be wrong.** There is a precedent: a planner that won by a wide margin with artificial learners tied
with real people ([Nioche et al., 2021](https://doi.org/10.1145/3397481.3450696)). A simulation can rule out a rule. It
cannot prove that a rule works.

The engine stores the history that would be needed to study these questions. That history stays with the learner,
because the engine collects no telemetry.

## Method and limits

The review is organized by rule. It is a narrative review, not a systematic one: it reports no search protocol and no
formal assessment of bias. The most recent sources are from 2026.

Its limits are these:

- **Many papers were read only as abstracts,** because the full text is behind a paywall. The text says so in three
  cases. The others are not marked, and an abstract can omit conditions that change the reading of a figure.
- **This review has not been peer reviewed or checked by a domain expert.** Check the primary source before relying on a
  figure.
- **A few attributions could not be verified** against the papers, among them those to
  [Little et al., 2012](https://doi.org/10.1177/0956797612443370) and
  [Long and Aleven, 2017](https://doi.org/10.1007/s11257-016-9186-6).
- **Benchmarks are not covered.** This review is about how people learn and remember, not about how well a model
  predicts review logs. It cites a single benchmark result, in [The forgetting curve](#the-forgetting-curve), and makes
  no other claim about how accurately FSRS-6 predicts recall.
- **Transfer is assumed, not shown.** Many of the samples are university students, and many of the materials are word
  lists.

If a source does not say what this document claims, please open an issue, as described in
[Contributing](../CONTRIBUTING.md).
