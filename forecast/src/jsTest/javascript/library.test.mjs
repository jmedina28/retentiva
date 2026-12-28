/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import assert from 'node:assert/strict';
import { test } from 'node:test';

const {
  CourseGrader, CourseSource, StudyCalendar, StudyDesk, StudyForecast, StudyHistory, calibrationOf, keepsFailing,
} = await import(process.env.LIBRARY);

const DAY = 86_400_000;

/** A desk with a course of some items and nothing done. */
function open(count) {
  const items = Array.from({ length: count }, (_, n) => ({ id: `i${n}` }));
  const exercises = items.map(({ id }) => ({
    id: `${id}-1`, item: id, type: 'true-false', level: 'recall', prompt: '?', statement: 'x', isTrue: true,
  }));
  const course = CourseSource.fromFile(JSON.stringify({ format: 1, id: 'c', name: 'C', items, exercises }));
  const calendar = StudyCalendar.of(StudyHistory.of('s'), 'c', course);
  return { calendar, desk: StudyDesk.of([{ calendar, grader: CourseGrader.of(course) }]) };
}

test('a forecast is done in pieces and says a range', () => {
  const { desk, calendar } = open(100);
  const exam = { kind: 'setting', name: 'examDate', value: 20_040 };
  desk.add('c', [calendar.eventFor(exam, { time: 20_000 * DAY, device: 'd' })]);
  const forecast = StudyForecast.of(desk, 20_000, { rehearsals: 5, days: 100 });
  let pieces = 1;
  while (!forecast.advance(10)) {
    assert.ok(!forecast.isDone && forecast.progress < 1);
    pieces++;
  }
  assert.ok(pieces > 5 && forecast.isDone && forecast.progress === 1);
  const all = forecast.result();
  assert.deepEqual([all.day, all.shareOfDays, all.courses.length], [20_000, null, 1]);
  const [course] = all.courses;
  assert.deepEqual([course.course, course.exam, course.items], ['c', 20_040, 100]);
  for (const range of [all.finished, all.caughtUp, all.reviews, course.finished, course.recalled, course.seen]) {
    assert.ok(range.low <= range.middle && range.middle <= range.high);
  }
  assert.ok(all.finished.low > 20_000 && course.recalled.high <= course.seen.high);
  // The same comes out all at once, and nothing has been recorded.
  assert.deepEqual(StudyForecast.of(desk, 20_000, { rehearsals: 5, days: 100 }).finish(), all);
  assert.equal(calendar.states().length, 0);
});

test('a forecast can try other minutes, another target or fewer days', () => {
  const { desk } = open(100);
  const lastDay = (options) =>
    StudyForecast.of(desk, 20_000, { rehearsals: 5, days: 300, ...options }).finish().finished;
  const usual = lastDay({}).middle;
  assert.ok(lastDay({ minutes: Array(7).fill(60) }).middle < usual);
  assert.ok(lastDay({ shareOfDays: 0.4 }).middle > usual);
  assert.equal(lastDay({ minutes: Array(7).fill(0) }), null);
  assert.throws(() => lastDay({ minutes: [10] }), /seven numbers/);
  assert.throws(() => lastDay({ target: 2 }), /target goes from 0.5/);
  assert.throws(() => StudyForecast.of(desk, 1.5), /whole number/);
});

test('the predictions are compared with what happened, and what resists is listed', () => {
  const { desk, calendar } = open(20);
  assert.deepEqual([calibrationOf([calendar]).answers, calibrationOf([calendar]).bands], [0, []]);
  // The first item is failed whenever it comes back, and the others are right.
  for (let day = 20_000; day < 20_120; day++) {
    for (let n = 0; n < 20; n++) {
      const state = calendar.state(`i${n}`);
      if (state !== null && state.due > day) continue;
      const result = n === 0 ? 'incorrect' : 'correct';
      const answer = { kind: 'answer', item: `i${n}`, exercise: `i${n}-1`, day, result };
      desk.add('c', [calendar.eventFor(answer, { time: day * DAY + n * 20_000, device: 'd' })]);
    }
  }
  const { answers, expected, recalled, bands, withoutFactor, ownRate } = calibrationOf([calendar]);
  assert.ok(answers > 100 && expected > recalled && recalled > 0 && expected < 1);
  assert.equal(bands.reduce((sum, band) => sum + band.answers, 0), answers);
  assert.deepEqual(Object.keys(bands[0]).length, 5);
  assert.ok(['TOO_FEW', 'NOT_WORSE', 'CLEARLY_WORSE'].includes(ownRate.outcome) && withoutFactor.answers <= answers);
  const [first, ...others] = keepsFailing(calendar);
  assert.deepEqual([first.item, first.answers, others.length], ['i0', first.failures, 0]);
  assert.ok(first.expected < first.failures && first.chance < 0.05);
});
