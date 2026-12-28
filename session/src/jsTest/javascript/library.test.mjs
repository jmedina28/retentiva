/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/*
 * The plan of a day and its session in the built library, used as a JavaScript program would. The rest of the tests are
 * written in Kotlin and do not see what is exported.
 */
import assert from 'node:assert/strict';
import { test } from 'node:test';

const { CourseGrader, CourseSource, StudyCalendar, StudyDesk, StudyHistory } = await import(process.env.LIBRARY);

const DAY = 86_400_000;
const at = (day, seconds = 0) => ({ time: day * DAY + seconds * 1000, day, device: 'x' });
const word = (id, more = {}) => ({
  id: `${id}-1`, item: id, type: 'short-answer', level: 'recall', prompt: '?', answers: [id], ...more,
});
const courseWith = (names, more = {}) => CourseSource.fromFile(JSON.stringify({
  format: 1, id: 'c', name: 'C', sections: [{ id: 's', name: 'S' }],
  items: names.map((id) => ({ id, section: 's', introduction: { text: id } })), exercises: names.map((id) => word(id)),
  ...more,
}));

/** An app: what it has saved, and its desk. */
function open(source, saved = [], options = undefined) {
  const history = StudyHistory.of('study');
  history.add('c', saved);
  const calendar = StudyCalendar.of(history, 'c', source);
  const app = {
    saved, history, desk: StudyDesk.of([{ calendar, grader: CourseGrader.of(source) }], options),
    take(reply) {
      for (const { course, lines } of reply.events) {
        assert.equal(course, 'c');
        saved.push(...lines);
      }
      return app.desk.take(reply);
    },
  };
  return app;
}

test('a day is planned and studied, and the app can close in the middle', () => {
  const source = courseWith(['uno', 'dos']);
  let app = open(source);
  const plan = app.desk.plan(20_000);
  assert.deepEqual([plan.day, plan.isEmpty, plan.millisecondsStudied], [20_000, false, 0]);
  const entries = plan.entries.map(({ kind, part, items, reading, isShown }) => [kind, part, items, reading, isShown]);
  assert.deepEqual(entries, [
    ['unit', 'NEW', ['uno'], null, false], ['unit', 'NEW', ['dos'], null, false],
  ]);
  assert.deepEqual([plan.waiting.reviews, plan.waiting.whyReviews, plan.waiting.whyNew], [0, null, null]);
  let session = app.desk.start(plan, at(20_000));
  const seen = [];
  for (let n = 1; session.step !== null; n++) {
    const { step } = session;
    seen.push(`${step.kind} ${step.item.id}${step.isRepeat ? ' again' : ''}`);
    const isWrong = step.kind === 'question' && seen.length === 3;
    const response = isWrong ? 'tres' : step.item.id;
    const reply = step.kind === 'question'
      ? session.answer({ response }, 4_000.4, at(20_000, 10 * n)) : session.shown(3_000, at(20_000, 10 * n));
    if (step.kind === 'question') {
      assert.equal(reply.grading.result, isWrong ? 'incorrect' : 'correct');
      assert.deepEqual([reply.isToBeWrittenAgain, reply.canReadAgain], [isWrong, isWrong]);
      assert.equal(step.exercise.prompt, '?');
    }
    session = app.take(reply);
    // The app closes, and opens again from what it had saved.
    const text = session.write();
    app = open(source, app.saved);
    const again = app.desk.open(text, at(20_000, 10 * n + 1));
    // Once it is over there is nothing to go on with.
    assert.equal(again === null, session.step === null);
    if (again !== null) session = app.take(again);
  }
  assert.deepEqual(seen, ['introduce uno', 'introduce dos', 'question uno', 'question dos', 'question uno again']);
  assert.deepEqual([session.summary.asked, session.summary.right, session.summary.failed], [2, 1, [['c', 'uno']]]);
  assert.equal(app.saved.length, 5);
  assert.equal(JSON.parse(app.saved[2]).milliseconds, 4_000);
  assert.equal(app.desk.open('nothing', at(20_000)), null);
});

test('the learner tries first, goes on and practices', () => {
  const app = open(courseWith(['uno', 'dos', 'tres']));
  let session = app.desk.start(app.desk.plan(20_000, 1), at(20_000));
  assert.equal(session.step.canTryFirst, true);
  session = app.take(session.tryFirst());
  assert.deepEqual([session.step.kind, session.step.isTry], ['question', true]);
  session = app.take(session.answer({ response: 'no' }, 9_000, at(20_000, 90)));
  assert.equal(JSON.parse(app.saved[0]).counts, false);
  assert.equal(session.step.kind, 'introduce');
  session = app.take(session.shown(90_000, at(20_000, 190)));
  assert.deepEqual([session.step, session.isTimeOver], [null, true]);
  session = app.take(session.goOn());
  assert.equal(session.step.item.id, 'uno');

  assert.deepEqual(app.desk.itemsWithin('c', 's'), ['uno', 'dos', 'tres']);
  const practice = app.desk.practice('c', app.desk.itemsWithin('c', null), 2, at(20_001), false);
  app.take(practice.answer({ response: practice.step.item.id }, 1_000, at(20_001, 5)));
  const last = JSON.parse(app.saved.at(-1));
  assert.deepEqual([last.session, last.counts], ['optional-practice', false]);
});

test('an exam is graded at the end', () => {
  const app = open(courseWith(['uno', 'dos', 'tres'], {
    mockExams: [{
      id: 'e', name: 'E', from: [{ section: 's', count: 3 }],
      marks: { correct: 1, wrong: -0.5, blank: 0 }, passMark: 1,
    }],
  }));
  let exam = app.desk.exam('c', 'e', at(20_000));
  assert.deepEqual([exam.questions.length, exam.isOver, exam.mark, exam.millisecondsLeft], [3, false, null, null]);
  exam = exam.answer(0, { response: exam.questions[0].item.id }, 1_000, at(20_000, 1)).session;
  exam = exam.answer(1, { response: 'no' }, 1_000, at(20_000, 2)).session;
  assert.deepEqual([exam.isAnswered, exam.responseTo(1)], [[true, true, false], 'no']);
  exam = app.desk.openExam(exam.write());
  // Each answer has the day on which it was given, and what was left blank, that of the end.
  const reply = exam.spend(2, 4_000).finish(at(20_001, 3));
  const answers = reply.events.flatMap(({ lines }) => lines.map((line) => JSON.parse(line)));
  assert.deepEqual(answers.map(({ day }) => day), [20_000, 20_000, 20_001]);
  assert.deepEqual(answers.map(({ milliseconds }) => milliseconds), [1_000, 1_000, 4_000]);
  assert.deepEqual(reply.gradings.map(({ result }) => result), ['correct', 'incorrect', 'incorrect']);
  for (const { course, lines } of reply.events) app.desk.add(course, lines);
  const { marks, most, passMark, isPassed, right, wrong, blank } = reply.session.mark;
  assert.deepEqual([marks, most, passMark, isPassed, right, wrong, blank], [0.5, 3, 1, false, 1, 1, 1]);
  assert.equal(app.history.lines('c').length, 3);
});

test('an app gives its numbers and its activities', () => {
  const app = open(courseWith(['uno']), [], {
    numbers: { minutes: 3 },
    activities: (course, day, activities) => [
      ...activities, { id: `talk-${course}-${day}`, action: 'external', minutes: 2, fixed: true },
    ],
  });
  const plan = app.desk.plan(20_000);
  assert.equal(plan.millisecondsOfTheDay, 180_000);
  assert.deepEqual(
    plan.entries.map(({ kind, activity }) => [kind, activity]), [['activity', 'talk-c-20000'], ['unit', null]],
  );
  assert.throws(() => open(courseWith(['uno']), [], { numbers: { minute: 3 } }), /There is no number "minute"/);
  assert.throws(() => app.desk.plan(20_000, -1), /from 0 to 1440/);
  assert.throws(() => app.desk.start(plan, { time: 1, device: 'x' }), /study day/);
});
