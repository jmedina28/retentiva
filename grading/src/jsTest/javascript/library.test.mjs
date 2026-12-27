/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/*
 * Grading in the built library, used as a JavaScript program would. The rest of the tests are written in Kotlin and do
 * not see what is exported.
 */
import assert from 'node:assert/strict';
import { test } from 'node:test';

const { CourseGrader, CourseSource, StudyCalendar, StudyHistory } = await import(process.env.LIBRARY);

const DAY = 86_400_000;
const at = (day, device = 'x') => ({ time: day * DAY, device });
const exercise = (id, fields) => ({ id, item: 'x', level: 'recall', prompt: '?', ...fields });
const word = (id, ...answers) => exercise(id, { type: 'short-answer', answers });
const courseWith = (exercises, more = {}) => CourseSource.fromFile(JSON.stringify({
  format: 1, id: 'c', name: 'C', version: '2027-01-01', items: [{ id: 'x' }],
  readings: [{ id: 'r', title: 'R', passages: [] }], exercises, ...more,
}));

test('an answer is graded, and what has to be recorded is ready', () => {
  const course = courseWith([word('w', 'la bibliothèque'), exercise('g', {
    type: 'gap-fill', text: '[[1]] [[2]]', gaps: [['Congress'], ['seven']],
  })]);
  const grader = CourseGrader.of(course);
  grader.prepare();
  const graded = grader.grade('w', { response: 'la bibliotheque', hints: 1, doubtful: true });
  assert.equal(graded.result, 'partial');
  assert.equal(graded.limit, null);
  assert.equal(graded.verdict.reason, 'ACCENTS');
  assert.equal(graded.verdict.description, 'an accent is wrong');
  assert.equal(graded.verdict.solution, 'la bibliothèque');
  assert.equal(graded.verdict.confusable, null);
  assert.equal(graded.verdict.explanation, null);
  assert.deepEqual(graded.verdict.partNames, []);
  assert.equal(graded.verdict.part('1'), null);
  assert.deepEqual(graded.answer, {
    kind: 'answer', item: 'x', exercise: 'w', result: 'partial', response: 'la bibliotheque', doubtful: true, hints: 1,
  });
  const [same, changed] = graded.verdict.differences();
  assert.deepEqual([same.kind, same.letters], ['SAME', []]);
  assert.deepEqual(
    [changed.kind, changed.written.text, changed.written.from, changed.written.to, changed.expected.text],
    ['ACCENTS', 'bibliotheque', 3, 15, 'bibliothèque'],
  );
  const accents = changed.letters.filter(({ kind }) => kind !== 'SAME');
  assert.deepEqual(accents.map(({ kind, written, expected }) => [kind, written, expected]), [['ACCENT', 'e', 'è']]);

  const gaps = grader.grade('g', { response: ['Congress', ''], lookedAtText: true });
  assert.deepEqual(gaps.answer.parts, { 1: 'correct', 2: 'incorrect' });
  assert.equal(gaps.answer.lookedAtText, true);
  assert.deepEqual(gaps.verdict.partNames, ['1', '2']);
  assert.equal(gaps.verdict.part('2').reason, 'BLANK');
  assert.deepEqual(gaps.verdict.solution, ['Congress', 'seven']);
  const blank = grader.grade('g', { blank: true });
  assert.deepEqual([blank.result, blank.answer.blank, 'response' in blank.answer], ['incorrect', true, false]);
});

test('what does not fit is an error that says what', () => {
  const grader = CourseGrader.of(courseWith([word('w', 'a'), exercise('s', { type: 'self-assessed', answer: 'a' })]));
  assert.throws(() => grader.grade('none', { response: 'a' }), /no exercise "none"/);
  assert.throws(() => grader.grade('w', {}), /There is no response/);
  assert.throws(() => grader.grade('w', null), /The attempt must be an object/);
  assert.throws(() => grader.grade('w', 'a'), /The attempt must be an object/);
  assert.throws(() => grader.grade('w', { response: ['a'] }), /must be a text/);
  assert.throws(() => grader.grade('w', { response: () => 1 }), /cannot be written as JSON/);
  assert.throws(() => grader.grade('s', { assessment: {} }), /whether the learner knew it/);
  assert.throws(() => grader.grade('s', { assessment: { knewIt: true, effort: 'much' } }), /none, normal or hard/);
  assert.throws(() => CourseGrader.of(CourseSource.fromFile('{}')), /cannot be read/);
  assert.throws(() => CourseGrader.of(courseWith([word('w', 'a')]), { decimalSign: 'comma' }), /a comma or a period/);
  const { calendar } = open(courseWith([word('w', 'a')]));
  assert.throws(() => grader.appeal(calendar, 3), /must be a string/);
  assert.throws(() => grader.appeal('{}'), /must be a StudyCalendar/);
  assert.throws(() => grader.appeal(calendar, '{}'), /not an event/);
});

test('a mistake in what an app gives is not recorded as something else', () => {
  const grader = CourseGrader.of(courseWith([
    word('w', 'a'), exercise('c', { type: 'choice', options: ['a', 'b', 'c'], correctOptions: [0, 1] }),
    exercise('s', { type: 'self-assessed', answer: 'a' }),
    exercise('q', {
      type: 'question-set', reading: 'r', passMark: 1,
      questions: [{ id: 'a', type: 'short-answer', prompt: '?', answers: ['a'] }],
    }),
  ]));
  for (const response of [new Set(['a', 'b']), new Map([['a', 'b']]), Promise.resolve('a'), [new Set(['a']), 'b']]) {
    for (const id of ['w', 'c', 'q']) assert.throws(() => grader.grade(id, { response }), /plain objects, and it has/);
  }
  assert.throws(() => grader.grade('w', { response: 'a', hint: 1 }), /has a field "hint", and it can only have resp/);
  assert.throws(() => grader.grade('w', { response: 'a', blank: 'false' }), /"blank" must be true or false/);
  assert.throws(() => grader.grade('w', { response: 'a', doubtful: 0 }), /"doubtful" must be true or false/);
  assert.throws(() => grader.grade('w', { response: 'a', lookedAtText: 'yes' }), /"lookedAtText" must be true/);
  for (const hints of ['1', NaN, 0.5, 1e300]) {
    assert.throws(() => grader.grade('w', { response: 'a', hints }), /"hints" must be a whole number/);
  }
  assert.throws(() => grader.grade('s', { assessment: { knewIt: true, efort: 'hard' } }), /has a field "efort"/);
  assert.throws(() => grader.grade('s', { assessment: true }), /The assessment must be an object/);
  const knewIt = { response: {}, questions: { a: { knewIt: true } } };
  assert.throws(() => grader.grade('q', knewIt), /question "a" has a field/);
  assert.throws(() => grader.grade('q', { response: {}, questions: [] }), /"questions" must be an object/);
  assert.throws(() => grader.regrade(StudyHistory.of('s')), /must be a StudyCalendar/);
  assert.throws(() => CourseGrader.of('{}'), /must be a CourseSource/);
  assert.throws(() => CourseGrader.of(courseWith([word('w', 'a')]), { language: {} }), /has a field "language"/);
  assert.throws(() => CourseGrader.of(courseWith([word('w', 'a')]), { languages: ['fr'] }), /must be an object, such/);
  // What is not defined is what is not there.
  const nothing = { response: 'a', blank: undefined, hints: null, doubtful: undefined, assessment: null };
  assert.equal(grader.grade('w', nothing).result, 'correct');
});

test('the learner judges, and a generator makes', () => {
  const grader = CourseGrader.of(courseWith([
    exercise('s', { type: 'self-assessed', answer: 'a' }),
    exercise('m', { type: 'generated', generator: 'sum', parameters: null }),
    exercise('q', {
      type: 'question-set', reading: 'r', passMark: 2,
      questions: [
        { id: 'a', type: 'self-assessed', prompt: '?', answer: 'a' },
        { id: 'b', type: 'generated', prompt: '?', generator: 'sum', parameters: {} },
      ],
    }),
  ]));
  assert.equal(grader.grade('s', { assessment: { knewIt: true, effort: 'none' } }).result, 'easy');
  assert.equal(grader.grade('s', { assessment: { knewIt: true }, response: 'a' }).result, 'correct');
  assert.equal(grader.grade('s', { blank: true }).result, 'incorrect');
  const four = { type: 'short-answer', answerKind: 'number', answers: ['4'] };
  assert.equal(grader.grade('m', { response: '4,0', generated: four }).result, 'correct');
  const incomplete = { type: 'short-answer' };
  assert.throws(() => grader.grade('m', { response: '4', generated: incomplete }), /"answers" is required/);
  assert.throws(() => grader.grade('m', { response: '4', generated: 'four' }), /must be an object/);
  // A whole exercise will do.
  const whole = { ...exercise('other', four), item: 'another', retired: true };
  assert.equal(grader.grade('m', { response: '4', generated: whole }).result, 'correct');
  const set = grader.grade('q', {
    response: { b: '4' }, questions: { a: { assessment: { knewIt: true } }, b: { generated: four } },
  });
  assert.deepEqual([set.result, set.answer.parts], ['correct', { a: 'correct', b: 'correct' }]);
});

test('an app plugs in its languages', () => {
  const asked = [];
  const french = {
    decimalSign: ',',
    areEquivalent: (written, accepted, about) => {
      asked.push([written, accepted, about.exercise, about.answerKind, about.answers, about.gap]);
      return written === 'auto' && accepted === 'voiture';
    },
    isAnotherWord: ({ kinds, written, expected, writtenText, expectedText }) =>
      kinds.includes('TYPO')
        && [written, expected, writtenText, expectedText].join() === 'poison,poisson,le poison,le poisson',
    gradeText: (written, { answers }) => (written === answers[0]
      ? { result: 'correct' }
      : { result: 'partial', parts: ['correct', 'partial'], explanation: 'Look at the end', solution: answers[1] }),
  };
  const course = courseWith([
    word('w', 'voiture', 'le poisson'), { ...word('d', 'Il pleut', 'Il pleuvait'), answerKind: 'dictation' },
    { ...word('n', '1500'), answerKind: 'number' }, exercise('e', { type: 'external', kind: 'essay' }),
  ], { rules: { grader: 'fr' } });
  const grader = CourseGrader.of(course, { languages: { fr: french } });
  assert.deepEqual(grader.missingLanguages, []);
  assert.equal(grader.grade('w', { response: 'auto' }).verdict.reason, 'EQUIVALENT');
  assert.deepEqual(asked[0], ['auto', 'voiture', 'w', 'word', ['voiture', 'le poisson'], null]);
  assert.equal(grader.grade('w', { response: 'le poison' }).verdict.reason, 'ANOTHER_WORD');
  assert.equal(grader.grade('w', { response: 'le poissson' }).verdict.reason, 'TYPO');
  assert.equal(grader.grade('n', { response: '1.500' }).result, 'correct');
  const dictation = grader.grade('d', { response: 'Il pleu' });
  assert.deepEqual(dictation.answer.parts, { 1: 'correct', 2: 'partial' });
  assert.deepEqual([dictation.verdict.explanation, dictation.verdict.solution], ['Look at the end', 'Il pleuvait']);
  assert.deepEqual(['w', 'd', 'e'].map((id) => grader.canGrade(id)), [true, true, false]);

  const without = CourseGrader.of(course, { decimalSign: '.' });
  assert.deepEqual(without.missingLanguages, ['fr']);
  assert.equal(without.canGrade('d'), false);
  assert.throws(() => without.grade('d', { response: 'Il pleut' }), /No language plug-in/);
  assert.equal(without.grade('n', { response: '1.500' }).result, 'incorrect');
  // Everything in a plug-in can be left out, and an app can say nothing at all.
  const empty = CourseGrader.of(course, { languages: { fr: {} } });
  assert.equal(empty.grade('w', { response: 'le poison' }).verdict.reason, 'TYPO');
  assert.equal(empty.canGrade('d'), false);
  assert.equal(CourseGrader.of(course).grade('w', { response: 'voiture' }).result, 'correct');
  const wrong = CourseGrader.of(course, { languages: { fr: { gradeText: () => ({ result: 'good' }) } } });
  assert.throws(() => wrong.grade('d', { response: 'a' }), /no result "good"/);
  for (const [given, message] of [
    [undefined, /"fr" gives .* must be an object with a result/],
    [Promise.resolve({ result: 'correct' }), /object Prom/],
    [{ result: 'easy' }, /Only the learner knows/], [{ result: 'partial', parts: { 1: 'correct' } }, /not a list/],
    [{ result: 'partial', explanation: {} }, /"explanation" that is not a text/],
    [{ result: 'partial', solution: 3 }, /"solution" that is not a text/],
  ]) {
    const plugged = CourseGrader.of(course, { languages: { fr: { gradeText: () => given } } });
    assert.throws(() => plugged.grade('d', { response: 'a' }), message);
  }
  assert.throws(() => CourseGrader.of(course, { languages: { fr: { decimalSign: ';' } } }), /a comma or a period/);
  assert.throws(() => CourseGrader.of(course, { languages: { fr: undefined } }), /"fr" must be an object/);
  // It can be of a class, with what it needs in itself.
  class French {
    #others = new Set(['poison']);

    isAnotherWord({ written }) { return this.#others.has(written); }
  }
  const ofAClass = CourseGrader.of(course, { languages: { fr: new French() } });
  assert.equal(ofAClass.grade('w', { response: 'le poison' }).verdict.reason, 'ANOTHER_WORD');
});

function open(course) {
  const history = StudyHistory.of('s');
  const study = {
    history,
    calendar: StudyCalendar.of(history, 'c', course),
    grader: CourseGrader.of(course),
    record(fact, moment) {
      const line = study.calendar.eventFor(fact, moment);
      study.calendar.update(history.add('c', [line]));
      return line;
    },
  };
  return study;
}

test('the learner appeals, and the history is graded again', () => {
  const study = open(courseWith([word('w', 'voiture'), exercise('g', {
    type: 'gap-fill', text: '[[1]] [[2]]', gaps: [['un'], ['deux']],
  }), exercise('m', { type: 'generated', generator: 'sum', parameters: 1 })]));
  const answer = (id, attempt, day, more = {}) =>
    study.record({ ...study.grader.grade(id, attempt).answer, day, milliseconds: 1200.4, ...more }, at(day));
  const first = answer('w', { response: 'auto' }, 20_000);
  assert.equal(study.calendar.state('x').isFailing, true);
  const amendment = study.grader.appeal(study.calendar, first);
  assert.deepEqual(amendment, {
    kind: 'amendment', item: 'x', answer: { time: 20_000 * DAY, device: 'x' }, result: 'correct', by: 'learner',
  });
  study.record(amendment, at(20_000));
  assert.equal(study.calendar.state('x').isFailing, false);
  assert.equal(study.grader.grade('w', { response: 'auto' }).canAppeal, true);
  assert.equal(study.grader.appeal(study.calendar, answer('w', { response: 'voiture' }, 20_001)), null);
  const gaps = answer('g', { response: ['one', 'two'] }, 20_002);
  assert.equal(study.grader.appeal(study.calendar, gaps, ['1']), null);
  assert.equal(study.grader.appeal(study.calendar, gaps, ['1', '2']).result, 'correct');
  assert.equal(study.grader.appeal(study.calendar, gaps, [1, 2]).result, 'correct');
  const named = study.grader.appeal(study.calendar, gaps, [2, 1]);
  assert.deepEqual(named.parts, ['1', '2']);
  named.parts.pop();
  assert.deepEqual(study.grader.appeal(study.calendar, gaps, ['1', '2']).parts, ['1', '2']);
  const saved = JSON.parse(study.calendar.eventFor({ ...named, parts: ['2'] }, at(20_002)));
  assert.deepEqual([saved.parts, saved.version, saved.engine], [['2'], '2027-01-01', '0.3']);
  assert.throws(() => study.grader.appeal(study.calendar, gaps, ['3']), /"g" has no part "3"/);
  assert.throws(() => study.grader.appeal(study.calendar, gaps, '1'), /must be a list/);

  const [appeal] = study.grader.appeals(study.history, 'c');
  assert.deepEqual(
    [appeal.exercise, appeal.item, appeal.response, appeal.times, appeal.parts, appeal.version, appeal.isAcceptedNow],
    ['w', 'x', 'auto', 1, [], '2027-01-01', false],
  );
  assert.equal(typeof appeal.lastTime, 'number');

  answer('w', { response: 'char' }, 20_003);
  const four = { type: 'short-answer', answers: ['four'] };
  answer('m', { response: 'cuatro', generated: four }, 20_004, { inputs: { a: 2 } });
  const newer = courseWith([word('w', 'voiture', 'char'), exercise('m', {
    type: 'generated', generator: 'sum', parameters: 1,
  })], { version: '2027-02-01' });
  study.calendar = StudyCalendar.of(study.history, 'c', newer);
  study.grader = CourseGrader.of(newer);
  const seen = [];
  const { amendments, notGraded } = study.grader.regrade(study.calendar, (id, inputs) => {
    seen.push([id, inputs]);
    return { type: 'short-answer', answers: ['four', 'cuatro'] };
  });
  // The gaps are not in the course any more.
  assert.equal(notGraded, 1);
  assert.deepEqual(seen, [['m', { a: 2 }]]);
  assert.deepEqual(amendments.map(({ result, by }) => [result, by]), [['correct', 'course'], ['correct', 'course']]);
  for (const one of amendments) study.record(one, at(20_005));
  assert.equal(study.grader.regrade(study.calendar, () => null).amendments.length, 0);
  assert.equal(study.grader.regrade(study.calendar).notGraded, 1);
});

test('what has to be recorded is a copy of what was given', () => {
  const grader = CourseGrader.of(courseWith([
    exercise('g', { type: 'gap-fill', text: '[[1]] [[2]]', gaps: [['un'], ['deux']] }),
    exercise('q', {
      type: 'question-set', reading: 'r', passMark: 1,
      questions: [{ id: 'a', type: 'gap-fill', prompt: '?', text: '[[1]]', gaps: [['un']] }],
    }),
  ]));
  const gaps = ['un', 'two'];
  const graded = grader.grade('g', { response: gaps });
  gaps.fill('');
  assert.deepEqual(graded.answer.response, ['un', 'two']);
  const questions = { a: ['un'] };
  const set = grader.grade('q', { response: questions });
  questions.a[0] = '';
  delete questions.a;
  assert.deepEqual(set.answer.response, { a: ['un'] });
});

test('what the learner said goes in the answer if the result does not say it', () => {
  const course = courseWith([exercise('s', { type: 'self-assessed', answer: 'x' })]);
  const grader = CourseGrader.of(course);
  const said = (knewIt, effort, hints) => grader.grade('s', { assessment: { knewIt, effort }, hints }).answer;
  assert.deepEqual(said(true, 'none', 1).assessment, { knewIt: true, effort: 'none' });
  assert.deepEqual(said(true, 'normal', 1).assessment, { knewIt: true });
  assert.equal('assessment' in said(true, 'hard', 1), false);
  const study = open(course);
  const line = study.calendar.eventFor({ ...said(true, 'none', 1), day: 20_000 }, at(20_000));
  assert.deepEqual(JSON.parse(line).assessment, { knewIt: true, effort: 'none' });
});

test('an app knows which word was pointed at', () => {
  const grader = CourseGrader.of(courseWith([word('w', 'a'), exercise('e', {
    type: 'spot-error', text: 'been nine Years a Citizen', wrongWord: 'nine Years', correctWord: 'seven Years',
  })]));
  assert.deepEqual([0, 4, 7, 9, 13, 16, 99].map((n) => grader.wordAt('e', n)), [
    'been', null, 'nine Years', 'nine Years', 'nine Years', null, null,
  ].map((one, n) => (n === 5 ? 'a' : one)));
  assert.throws(() => grader.wordAt('w', 0), /does not have a wrong word/);
});
