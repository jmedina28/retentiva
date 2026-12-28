/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/** The faults of the `forecast` module, written like those of `mutate.mjs`. */
const LIMITS = [0.0, 0.5, 0.6, 0.7, 0.8, 0.85, 0.9, 0.95, 1.0];
const decimal = (number) => (Number.isInteger(number) ? `${number}.0` : `${number}`);
const limits = (numbers) => `doubleArrayOf(${numbers.map(decimal).join(', ')})`;
const ORDER = '.sortedWith(compareBy<Prediction>({ it.place }, { it.item }, { it.isRecalled }))';
const MOST_UNLIKELY = 'compareBy<Resistance>({ it.chance }, { it.item })';
const WITHIN = 'all.indices.lastOrNull { all[it].chance <= 0.05 * (it + 1) / all.size }';
const RATE = '0.05 * (it + 1) / all.size';
const CLEAR = 'mean > ENOUGH_TO_MATTER && mean > SURE_OF_IT * error';
const LOSS = '-ln(if (isRecalled) probability else 1 - probability)';
const OWN_RATE = '(recalled + 1.0) / (before + 2)';
const FEW = 'differences.size < FEWEST_ANSWERS';
const MATTERS = 'mean > ENOUGH_TO_MATTER';
const SURE = 'mean > SURE_OF_IT * error';
const FAILING = 'minOf(1.0, (1 - it.expected) * times)';
const TIMES = '(failures + 10) / (expected + 10)';
const FIRST = 'resisting(byItem, times = 1.0)';

export const FORECAST_FAULTS = [
  // What was expected and what happened
  ...LIMITS.slice(1).map((limit, n) => [
    `a band does not end at ${limit}`, 'Calibration', limits(LIMITS),
    limits(LIMITS.with(n + 1, limit === 1 ? 1.01 : limit + 0.001)),
  ]),
  ['what falls on a limit goes to the band below', 'Calibration', 'it.expected >= from', 'it.expected > from'],
  ['what falls on a limit is in two bands', 'Calibration', 'it.expected < to', 'it.expected <= to'],
  ['what is certain is in no band', 'Calibration', 'n == limits.lastIndex', 'false'],
  ['a band without answers is there', 'Calibration', 'own.isEmpty()', 'false'],
  ['the sums depend on the order of the courses', 'Calibration', 'calendars.sortedBy { it.course }', 'calendars'],
  ['the courses are added up one after another', 'Calibration', ORDER, ''],
  [
    'the model without the factor is asked also where it says the same', 'Calibration',
    'it.withoutFactor != it.expected', 'true',
  ],
  ['nineteen answers are enough for an own rate', 'Calibration', 'before >= 20', 'before >= 19'],
  ['twenty answers are not enough for an own rate', 'Calibration', 'before >= 20', 'before > 20'],
  [
    'the answers of the same day are before', 'Calibration',
    'byDay[next].day == byDay[first].day', 'next == first',
  ],
  ['earlier is what was recorded before', 'Calibration', 'answers.sortedBy { it.day }', 'answers'],
  [
    'the own rate is that of the answers of the day', 'Calibration',
    OWN_RATE, '1.0 * ofTheDay.count { it.isRecalled } / ofTheDay.size',
  ],
  ['the own rate counts no success more', 'Calibration', OWN_RATE, 'recalled / (before + 2.0)'],
  ['the own rate counts no failure more', 'Calibration', OWN_RATE, '(recalled + 1.0) / (before + 1)'],
  ['the own rate can be all or nothing', 'Calibration', OWN_RATE, 'recalled.toDouble() / before'],
  ['a smaller probability counts as said', 'Calibration', 'said.coerceIn(0.001, 0.999)', 'said.coerceIn(0.002, 0.999)'],
  ['a larger probability counts as said', 'Calibration', 'said.coerceIn(0.001, 0.999)', 'said.coerceIn(0.001, 0.998)'],
  ['what was not recalled loses as what was', 'Calibration', LOSS, '-ln(probability)'],
  [
    'every rival is the model without the factor', 'Calibration',
    'lossOf(said, answer.isRecalled)', 'lossOf(answer.withoutFactor, answer.isRecalled)',
  ],
  ['few answers are enough', 'Calibration', FEW, 'false'],
  ['199 answers are enough', 'Calibration', FEW, 'differences.size < 199'],
  ['200 answers are not enough', 'Calibration', FEW, 'differences.size < 201'],
  ['losing by very little is clear', 'Calibration', MATTERS, 'mean > 0'],
  ['less than what matters is clear', 'Calibration', MATTERS, 'mean > 0.0048'],
  ['what matters has to be more', 'Calibration', MATTERS, 'mean > 0.0052'],
  ['what luck explains is clear', 'Calibration', SURE, 'true'],
  ['one can be less sure', 'Calibration', SURE, 'mean > 3.9 * error'],
  ['one has to be surer', 'Calibration', SURE, 'mean > 4.01 * error'],
  [
    'winning clearly is clearly worse', 'Calibration', CLEAR,
    'kotlin.math.abs(mean) > ENOUGH_TO_MATTER && kotlin.math.abs(mean) > SURE_OF_IT * error',
  ],
  [
    'the error is the deviation', 'Calibration',
    'deviation / pow(differences.size.toDouble(), 0.5)', 'deviation',
  ],
  ['the same loss in every answer is an error', 'Calibration',
    'if (variance > 0) pow(variance, 0.5) else 0.0', 'pow(variance, 0.5)'],
  // What keeps failing
  ['the order is that of the items', 'KeepsFailing', MOST_UNLIKELY, 'compareBy<Resistance>({ it.item })'],
  [
    'the order is that of the failures over what was expected', 'KeepsFailing', MOST_UNLIKELY,
    'compareBy<Resistance>({ it.expected - it.failures }, { it.item })',
  ],
  ['ties are not by the item', 'KeepsFailing', MOST_UNLIKELY, 'compareBy<Resistance>({ it.chance })'],
  ['the list is longer than luck allows', 'KeepsFailing', RATE, '0.06 * (it + 1) / all.size'],
  ['the list is shorter than luck allows', 'KeepsFailing', RATE, '0.04 * (it + 1) / all.size'],
  ['the limit is the same for every place', 'KeepsFailing', RATE, '0.05 / all.size'],
  ['each item is looked at on its own', 'KeepsFailing', RATE, '0.05'],
  [
    'the first item over its limit ends the list', 'KeepsFailing', WITHIN,
    'all.indices.takeWhile { all[it].chance <= 0.05 * (it + 1) / all.size }.lastOrNull()',
  ],
  ['one failure is shown', 'KeepsFailing', 'resistance.failures < 2', 'resistance.failures < 1'],
  ['two failures are not shown', 'KeepsFailing', 'resistance.failures < 2', 'resistance.failures < 3'],
  ['a retired item is shown', 'KeepsFailing', '!state.isRetired', 'true'],
  ['an item that was set aside is shown', 'KeepsFailing', '!state.isExcluded', 'true'],
  ['a mastered item is shown', 'KeepsFailing', '!state.isMastered', 'true'],
  ['the expected failures are the successes', 'KeepsFailing', '1 - it.expected', 'it.expected'],
  [
    'the chance is that of failing more times', 'KeepsFailing',
    'chanceOf(failures, failing)', 'chanceOf(failures + 1, failing)',
  ],
  [
    'the chance is that of failing exactly as many times', 'KeepsFailing',
    'if (n == failures) of[n] else of[n] * (1 - failed)', 'of[n] * (1 - failed)',
  ],
  [
    'every answer has the average probability', 'KeepsFailing',
    FAILING, 'minOf(1.0, answers.sumOf { one -> 1 - one.expected } / answers.size * times)',
  ],
  // How often the learner fails
  [
    'the list is the first one', 'KeepsFailing',
    'resisting(byItem, timesAsOften(byItem, first))', 'first',
  ],
  ['what is not shown is measured too', 'KeepsFailing', FIRST, `${FIRST}.filter { isWorthShowing(it, calendar) }`],
  ['the second list is as the first', 'KeepsFailing', '(1 - it.expected) * times', '1 - it.expected'],
  ['an answer is more than certain to be failed', 'KeepsFailing', FAILING, '(1 - it.expected) * times'],
  ['what is in the first list is measured too', 'KeepsFailing', 'leftOut[item] == null', 'true'],
  ['the measured failures are the successes', 'KeepsFailing', '1 - answer.expected', 'answer.expected'],
  ['a learner can fail less than expected', 'KeepsFailing', `maxOf(1.0, ${TIMES})`, TIMES],
  ['nothing more is counted', 'KeepsFailing', TIMES, 'failures / expected'],
  ['five more of each are counted', 'KeepsFailing', TIMES, '(failures + 5) / (expected + 5)'],
  ['twenty more of each are counted', 'KeepsFailing', TIMES, '(failures + 20) / (expected + 20)'],
  // Rehearsing the days to come: what is tried
  ['the minutes of a week can be fewer than seven', 'Forecast', 'minutes.size == DAYS_OF_A_WEEK', 'true'],
  ['a target can be a certainty', 'Forecast', 'target < 1', 'target <= 1'],
  ['no day can be studied', 'Forecast', 'shareOfDays > 0', 'shareOfDays >= 0'],
  ['the share of days that is tried does nothing', 'Forecast',
    'whatIf.shareOfDays ?: habit?.let { shareIn(number, it) } ?: 1.0', 'habit?.let { shareIn(number, it) } ?: 1.0'],
  ['the days that are missed are not counted', 'Forecast',
    'whatIf.shareOfDays ?: habit?.let { shareIn(number, it) } ?: 1.0',
    'whatIf.shareOfDays ?: 1.0'],
  // The days
  ['the exam that has passed is ahead', 'Forecast', 'it >= day', 'true'],
  ['today can be missed', 'Forecast',
    '(today == day || learner.studies(today))', 'learner.studies(today)'],
  ['a day without minutes is studied', 'Forecast', 'study.minutesOn(today) > 0', 'true'],
  ['the exam is looked at after studying', 'Forecast',
    'exams[study.names[n]] == today', 'exams[study.names[n]] == today - 1'],
  ['the reviews are those of every day', 'Forecast', 'today < day + DAYS_OF_REVIEWS', 'true'],
  ['nobody ever catches up', 'Forecast', 'done.waiting == 0 && caughtUp == null', 'false'],
  ['it stops before the exam', 'Forecast', 'today > lastExam', 'true'],
  ['it stops before thirty days', 'Forecast', 'today >= day + DAYS_OF_REVIEWS', 'true'],
  ['it never stops', 'Forecast', 'today >= day + numbers.days', 'today >= day + 2 * numbers.days'],
  // What is said
  ['one rehearsal that does not get there is enough to say nothing', 'Forecast',
    'range.takeIf { it.high != Int.MAX_VALUE }',
    'range.takeIf { sorted.last() != Int.MAX_VALUE }'],
  ['the range goes from the first to the last', 'Forecast', 'Range(at(0.1), at(0.5), at(0.9))',
    'Range(sorted.first(), at(0.5), sorted.last())'],
  // Who studies
  ['every item lasts what the model believes', 'Forecast',
    'EASES[(drawn(number, course, item, -1) * EASES.size).toInt()]', '1.0'],
  ['every rehearsal has the same luck', 'Forecast', 'drawn(number, course, item, 2 * time) >= chance',
    'drawn(0, course, item, 2 * time) >= chance'],
  ['an item always has the same luck', 'Forecast', '++times[course][item]', '1'],
  // What is not known for sure
  ['how long memories last is known for sure', 'Forecast', 'estimate.deviation * normal(0)', '0.0'],
  ['the factor is never corrected', 'Forecast',
    'memory.setFactor(section, FactorEstimate.within(exp(logarithm + now)))',
    'Unit'],
  ['the factor is right from the first correction', 'Forecast', 'exp(logarithm + now)', 'exp(logarithm)'],
  ['nobody knows better than a few weeks how many days are studied', 'Forecast',
    'deviation * normal(number, -1, 0)', '0.0'],
];
