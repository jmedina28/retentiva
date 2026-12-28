/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/*
 * A learner's history and calendar in the built library, used as a JavaScript program would. The rest of the tests are
 * written in Kotlin and do not see what is exported.
 */
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';

const library = await import(process.env.LIBRARY);
const { CourseSource, PlainFsrs6, ProgressSource, StudyCalendar, StudyHistory, referenceTo } = library;
const {
  backupsToKeep, countMissing, needsWholeHistory, openSnapshot, readSavedLines, studyDay, writeSnapshot,
} = library;

const DAY = 86_400_000;
const exercise = (item) => ({
  id: `${item}-1`, item, type: 'self-assessed', level: 'recall', prompt: `${item}?`, answer: item,
});
const courseWith = (rules, items = ['a', 'b']) => CourseSource.fromFile(JSON.stringify({
  format: 1, id: 'c', name: 'C', rules, items: items.map((id) => ({ id })), exercises: items.map(exercise),
}));
const course = courseWith({ balanceWorkload: false });
const at = (day, device = 'x') => ({ time: day * DAY, device });
const answer = (item, day, result = 'correct') => ({ kind: 'answer', item, exercise: `${item}-1`, day, result });

/** Records facts as an app does, and gives their lines. */
function open(...facts) {
  const history = StudyHistory.of('s');
  const calendar = StudyCalendar.of(history, 'c', course);
  const record = (fact, moment = at(fact.day)) => {
    const line = calendar.eventFor(fact, moment);
    calendar.update(history.add('c', [line]));
    return line;
  };
  return { history, calendar, record, lines: facts.map((fact) => record(fact)) };
}

test('an answer gets its date, and the calendar knows it', () => {
  const { calendar, history, lines: [line] } = open(answer('a', 100));
  const { due, engine, model, targetRetention, personalFactor, fingerprint, knownTargetChange } = JSON.parse(line);
  assert.deepEqual([due, model, targetRetention, personalFactor], [104, 'fsrs-6', 0.85, 1]);
  assert.deepEqual([typeof engine, fingerprint, knownTargetChange], ['string', '00000000', 0]);
  const state = calendar.state('a');
  assert.deepEqual([state.item, state.due, state.level, state.isAnswered], ['a', 104, 'complete', true]);
  assert.deepEqual([state.isMastered, state.isFailing, state.successes, state.step], [false, false, 1, null]);
  assert.ok(Math.abs(state.stability - 2.3065) < 1e-9 && state.difficulty > 1);
  assert.equal(calendar.state('b'), null);
  assert.equal(calendar.states().length, 1);
  assert.equal(calendar.recallOn(100, 'a'), 1);
  assert.deepEqual(history.courses, ['c']);
  assert.deepEqual(history.lines('c'), [line]);
});

test('what is given and what is missing are not confused', () => {
  const { record } = open();
  const copied = { ...answer('a', 100), due: 1, personalFactor: 2, knownReset: 7 };
  const saved = JSON.parse(record(copied));
  assert.deepEqual([saved.due, saved.personalFactor, 'knownReset' in saved], [104, 1, false]);
  const { deviceType, time, order } = JSON.parse(record(answer('b', 100), { ...at(100), deviceType: 'phone' }));
  assert.deepEqual([deviceType, time, order], ['phone', 100 * DAY, 100 * DAY + 1]);
  assert.throws(() => record({ kind: 'speech' }, at(1)), /does not know the kind speech/);
  assert.throws(() => record({ kind: 'answer' }, at(1)), /The fact is not an event/);
  assert.throws(() => record(answer('a', 100), { time: NaN, device: 'x' }), /The time must be a number/);
});

test('an event is undone with its line, even if this version does not know it', () => {
  const { history, record, lines } = open(answer('a', 100));
  const unknown = '{"kind":"speech","time":5,"device":"x","speed":1.50}';
  history.add('c', [unknown]);
  assert.equal(history.needsUpdate, true);
  assert.match(record({ kind: 'void', event: unknown }, at(101)), /"speed":1.50/);
  const byLine = record({ kind: 'void', event: lines[0] }, at(102));
  assert.deepEqual(JSON.parse(byLine).event, referenceTo(lines[0]));
});

test('extra data of the app is kept', () => {
  const { record } = open();
  assert.deepEqual(JSON.parse(record({ ...answer('a', 100), extra: { screen: 3 } })).extra, { screen: 3 });
});

test('something is undone, and its history says why', () => {
  const { calendar, record, lines } = open(answer('a', 100), answer('a', 104, 'incorrect'));
  assert.equal(calendar.state('a').due, 105);
  record({ kind: 'void', event: referenceTo(lines[1]) }, at(105));
  assert.equal(calendar.state('a').due, 104);
  record({ kind: 'reset', items: ['a'] }, at(106));
  const [event] = calendar.historyOf('a');
  assert.deepEqual([event.line, event.effect, event.fingerprint], [lines[0], 'STARTED_OVER', '00000000']);
  assert.equal(typeof event.description, 'string');
  assert.equal(calendar.state('a'), null);
});

test('two devices exchange a file', () => {
  const [one, other] = [open(answer('a', 100)), open(answer('b', 100))];
  const file = ProgressSource.fromFile(other.history.write('y', 5));
  assert.ok(file.isWhole && file.problems().length === 0);
  const [, log] = file.logs();
  assert.deepEqual([log.study, log.course, log.device, log.time, log.events.length], ['s', 'c', 'y', 5, 1]);
  const contents = one.history.contentsOf(file);
  const { events, newEvents, items, firstDay, lastDay } = contents.logs[1];
  assert.deepEqual([contents.isOfThisStudy, events, newEvents], [true, { answer: 1 }, 1]);
  assert.deepEqual([items, firstDay, lastDay], [1, 100, 100]);
  const change = one.history.addFile(file);
  assert.deepEqual([change.added, one.calendar.update(change)], [1, 1]);
  assert.equal(one.history.addFile(file).added, 0);
});

test('a file of another study is brought in, and undone', () => {
  const { history, calendar } = open(answer('a', 100));
  const another = StudyHistory.of('t');
  another.add('c', open(answer('b', 90)).lines);
  const file = ProgressSource.fromFile(another.write());
  assert.equal(history.contentsOf(file).isOfThisStudy, false);
  assert.throws(() => history.addFile(file), /another study/);
  for (const { course: log, lines } of history.importOf(file, 'old.jsonl', 101, at(101))) {
    calendar.update(history.add(log, lines));
  }
  assert.equal(calendar.state('b').lastDay, 90);
  const { id } = JSON.parse(history.lines(null)[0]);
  assert.equal(calendar.update(history.add(null, [history.undoImport(id, at(102))])), 1);
  assert.equal(calendar.state('b'), null);
});

test('a file that this version cannot read is not taken as another study', () => {
  const { history } = open(answer('a', 100));
  const newer = ProgressSource.fromFile(history.write().replaceAll('"format":1', '"format":2'));
  const { isOfThisStudy, needsUpdate, isWhole } = history.contentsOf(newer);
  assert.deepEqual([isOfThisStudy ?? null, needsUpdate, isWhole], [null, true, false]);
  assert.throws(() => history.missingFrom(newer), /Update the program/);
  assert.throws(() => history.importOf(newer, 'new.jsonl', 101, at(101)), /Update the program/);
});

test('what would be saved in vain is an error', () => {
  const { history, calendar, record, lines } = open(answer('a', 100));
  const minutes = history.eventFor({ kind: 'setting', name: 'dailyMinutes', value: 30 }, at(100));
  history.add(null, [minutes]);
  assert.throws(() => calendar.eventFor({ kind: 'void', event: minutes }, at(100)), /is not in this log/);
  assert.throws(() => history.eventFor({ kind: 'void', event: lines[0] }, at(100)), /is not in this log/);
  const amendment = { kind: 'amendment', answer: referenceTo(lines[0]), result: 'easy' };
  assert.throws(() => record({ ...amendment, item: 'b' }, at(100)), /of another item/);
  assert.throws(() => history.undoImport('nope', at(100)), /no import/);
  assert.throws(() => record(answer('a', 97), at(100)), /not the study day of that time/);
  // Two that are prepared together are still two.
  const [one, other] = [1, 2].map((n) => calendar.eventFor({ ...answer('b', 100), exercise: `b-${n}` }, at(100)));
  assert.notDeepEqual(referenceTo(one), referenceTo(other));
});

test('settings of the whole study', () => {
  const { history, calendar } = open();
  const line = history.eventFor({ kind: 'setting', name: 'dailyMinutes', value: [30, 0, 30, 0, 30, 0, 0] }, at(1));
  assert.equal(history.add(null, [line]).added, 1);
  assert.equal(calendar.targetRetentionOf(null), 0.85);
  assert.equal(history.needsUpdate, false);
  history.add('c', ['{"kind":"speech","time":5}']);
  assert.deepEqual([history.needsUpdate, calendar.needsUpdate], [true, true]);
});

test('an app can say how busy each day is, and have its own items and its own model', () => {
  const history = StudyHistory.of('s');
  const balanced = StudyCalendar.of(history, 'c', courseWith({ schedule: [10] }));
  const { due } = JSON.parse(balanced.eventFor(answer('a', 100), at(100), (day) => (day === 111 ? 0 : 5)));
  assert.equal(due, 111);
  // A table of the busy days does not have the free ones.
  const busy = { 110: 3, 111: 2 };
  const dueWith = (workload) => JSON.parse(balanced.eventFor(answer('a', 100), at(100), workload)).due;
  assert.deepEqual([(day) => busy[day], (day) => busy[day] ?? null].map(dueWith), [109, 109]);
  for (const wrong of ['3', NaN, {}]) assert.throws(() => dueWith(() => wrong), /workload of a day must be a number/);

  const findItem = (item) => (item === 'mine' ? { section: null, isRetired: false } : undefined);
  const calendar = StudyCalendar.of(StudyHistory.of('s'), 'c', course, { findItem });
  assert.equal(JSON.parse(calendar.eventFor(answer('mine', 100), at(100))).due, 104);
  assert.throws(() => calendar.eventFor(answer('theirs', 100), at(100)), /This course has no item "theirs"/);
  // The sections are those of the course, also with items of the app.
  const target = { kind: 'setting', name: 'targetRetention', value: 0.9, section: 'x' };
  assert.throws(() => calendar.eventFor(target, at(100)), /This course has no section "x"/);

  const fsrs = new PlainFsrs6();
  const model = { name: 'weekly', interval: () => 7 };
  const same = ['first', 'next', 'recall', 'recallAfter', 'timesUntil'];
  for (const name of same) model[name] = (...all) => fsrs[name](...all);
  const own = StudyCalendar.of(StudyHistory.of('s'), 'c', course, { model });
  const saved = JSON.parse(own.eventFor(answer('a', 100), at(100)));
  assert.deepEqual([saved.due, saved.model], [107, 'weekly']);
});

test('a study opens from a snapshot', () => {
  const { history, calendar, record } = open(answer('a', 100), answer('b', 100));
  const text = writeSnapshot([calendar], 'two');
  const later = record(answer('a', 104));
  const courses = [{ name: 'c', course }];
  const saved = openSnapshot(text, 's', courses);
  assert.deepEqual([saved.mark, saved.history.isWhole, history.isWhole], ['two', false, true]);
  const [quick] = saved.calendars;
  assert.equal(quick.course, 'c');
  assert.equal(quick.update(saved.history.add('c', [later])), 1);
  assert.deepEqual(quick.state('a').due, calendar.state('a').due);
  assert.throws(() => saved.history.write(), needsWholeHistory);
  assert.equal(needsWholeHistory(new Error('another')), false);
  assert.equal(openSnapshot(text.slice(1), 's', courses), null);
  assert.equal(openSnapshot(text, 's', [{ name: 'c', course: courseWith({ schedule: [3] }) }]), null);
});

test('a log is written on its own, whole or a month of it', () => {
  const midnight = Date.UTC(2027, 1, 1);
  const moment = (time) => ({ time, device: 'x' });
  const { history, record } = open();
  const lines = [-30_000, 30_000].map((from, n) => {
    const time = midnight + from;
    return record(answer(['a', 'b'][n], Math.floor(time / DAY)), moment(time));
  });
  history.add('d', open(answer('a', 100)).lines);
  const minutes = { kind: 'setting', name: 'dailyMinutes', value: 30 };
  history.add(null, [history.eventFor(minutes, moment(midnight))]);
  const months = [null, 'c', 'd', 'e'].map((log) => history.months(log));
  assert.deepEqual(months, [['2027-02'], ['2027-01', '2027-02'], ['1970-04'], []]);

  const other = StudyHistory.of('s');
  for (const log of [null, ...history.courses]) {
    for (const month of history.months(log)) other.addFile(ProgressSource.fromFile(history.writeLog(log, month)));
  }
  assert.equal(other.write(), history.write());
  const file = ProgressSource.fromFile(history.writeLog('c', '2027-01', 'y', 5));
  const [log, ...more] = file.logs();
  assert.deepEqual([file.isWhole, log.isWhole, more.length], [true, true, 0]);
  assert.deepEqual([log.study, log.course, log.device, log.time, log.events], ['s', 'c', 'y', 5, [lines[0]]]);
  assert.deepEqual(ProgressSource.fromFile(history.writeLog('c')).logs()[0].events, lines);

  for (const wrong of [() => history.months(), () => history.writeLog()]) {
    assert.throws(wrong, /The course must be a string, or null for the whole study/);
  }
  assert.throws(() => history.writeLog('e'), /nothing to write/);
  assert.throws(() => history.writeLog('c', '2027-03'), /nothing to write/);
  assert.throws(() => history.writeLog('c', '2027-1'), /nothing to write.*such as 2027-01/);
  assert.deepEqual(history.courses, ['c', 'd']);
  const snapshot = writeSnapshot([open(answer('a', 100)).calendar], '');
  const { history: quick } = openSnapshot(snapshot, 's', [{ name: 'c', course }]);
  assert.throws(() => quick.months('c'), needsWholeHistory);
  assert.throws(() => quick.writeLog('c'), needsWholeHistory);
});

test('backups and the clock', () => {
  const { history } = open(answer('a', 100));
  const old = ProgressSource.fromFile(history.write());
  assert.equal(countMissing(old, ProgressSource.fromFile(StudyHistory.of('s').write())), 1);
  assert.equal(countMissing(old, old), 0);
  assert.equal(countMissing(ProgressSource.fromFile('nothing'), old), null);
  const backups = Array.from({ length: 30 }, (_, n) => ({ name: `${n}.gz`, time: n * DAY, day: n }));
  const kept = backupsToKeep(backups, 29);
  assert.deepEqual(kept.slice(-7), ['23.gz', '24.gz', '25.gz', '26.gz', '27.gz', '28.gz', '29.gz']);
  assert.ok(kept.length < 13);
  assert.deepEqual([history.isBackupOverdue(null, 106 * DAY), history.isBackupOverdue(null, 107 * DAY)], [false, true]);
  assert.equal(history.isBackupOverdue(100 * DAY, 107 * DAY), false);
  assert.equal(history.clockProblem(100 * DAY), null);
  assert.equal(history.clockProblem(99 * DAY), 'BEFORE_THE_LAST_EVENT');
  assert.equal(history.clockProblem(200 * DAY), 'LONG_AFTER_THE_LAST_EVENT');

  // What is not a number would be taken as another time.
  const says = { message: 'The time must be a number' };
  for (const wrong of [{ time: 100 * DAY }, new Date(100 * DAY), '100', NaN, undefined]) {
    assert.throws(() => history.clockProblem(wrong), says);
    assert.throws(() => history.isBackupOverdue(null, wrong), says);
    assert.throws(() => studyDay(wrong), says);
    assert.throws(() => backupsToKeep([{ name: 'a.gz', time: wrong, day: 1 }], 29), says);
    // The last backup and the time of a file can be left out.
    if (wrong === undefined) continue;
    assert.throws(() => history.isBackupOverdue(wrong, 107 * DAY), says);
    assert.throws(() => history.write('y', wrong), says);
    assert.throws(() => history.writeLog('c', undefined, 'y', wrong), says);
  }
  assert.equal(history.isBackupOverdue(undefined, 107 * DAY), true);
  assert.equal(studyDay(100 * DAY + DAY / 2), 100);
  const timeIn = (text) => ProgressSource.fromFile(text).logs().at(-1).time;
  for (const write of [(...rest) => history.write(...rest), (...rest) => history.writeLog('c', undefined, ...rest)]) {
    assert.deepEqual([timeIn(write()), timeIn(write('y', null)), timeIn(write('y', 5))], [null, null, 5]);
  }
});

test('what is not text is an error, and not something that is lost in silence', () => {
  assert.throws(() => ProgressSource.fromFile(), /The file must be a string/);
  assert.throws(() => StudyHistory.of(), /The study must be a string/);
  assert.throws(() => StudyHistory.of('s').add('c', [{ kind: 'answer' }]), /Line 1 must be a string/);
  assert.throws(() => StudyHistory.of('s').add('c', ['{}']), /Line 1 is not an event/);
  const wrong = CourseSource.fromFile('{}');
  const says = /The course cannot be read. Its validate\(\) says why/;
  assert.throws(() => StudyCalendar.of(StudyHistory.of('s'), 'c', wrong), says);
});

test('a slip in a fact is an error that says where it is', () => {
  const { record } = open(answer('a', 100));
  const fails = (fact, says, moment = at(100)) => assert.throws(() => record(fact, moment), says);
  fails({ ...answer('a', 100), result: 'wrong' }, /"result" has something .* of the kind answer/);
  fails({ ...answer('a', 100), miliseconds: 5 }, /There is no field "miliseconds" in an event of the kind answer/);
  fails({ kind: 'void', import: 'i', range: { order: [1, 2], time: [1, 2] } }, /such a combination of fields/);
  fails({ kind: 'setting', name: 'targetretention', value: 0.9 }, /of the kind setting/);
  fails({ kind: 'setting', name: 'dailyMinutes', value: 20 }, /goes in the log of the whole study/);
  fails(answer('a', 100), /must say its device/, { time: 5 });
  fails(undefined, /must be an object/, at(1));
  assert.throws(() => StudyHistory.of('s').eventFor(answer('a', 1), at(1)), /goes in the log of a course/);
});

test('a setting with `undefined` is not one that is left out', () => {
  const { history, calendar, record } = open();
  const target = { kind: 'setting', name: 'targetRetention', value: 0.9 };
  record(target, at(100));
  const unset = '"value" is undefined. To go back to the default, leave it out';
  assert.throws(() => record({ ...target, value: undefined }, at(100)), { message: unset });
  const whole = '"section" is undefined. For the whole course, leave it out';
  assert.throws(() => record({ ...target, section: undefined }, at(100)), { message: whole });
  const minutes = { kind: 'setting', name: 'dailyMinutes', value: undefined };
  assert.throws(() => history.eventFor(minutes, at(100)), { message: unset });
  assert.equal(calendar.targetRetentionOf(null), 0.9);
  // Left out, it goes back to the default. In what is not a setting, `undefined` is as good as nothing.
  record({ kind: 'setting', name: 'targetRetention' }, at(100));
  assert.equal(calendar.targetRetentionOf(null), 0.85);
  record({ ...answer('a', 100), milliseconds: undefined }, at(100));
});

test('a day that is not a whole number is an error, and not a day without reviews', () => {
  const { calendar } = open(answer('a', 100));
  const says = { message: 'The day must be a whole number, such as the one that studyDay gives' };
  for (const wrong of [() => 104, '104', 104.5, NaN, Infinity, null, undefined]) {
    assert.throws(() => calendar.dueOn(wrong), says);
    assert.throws(() => calendar.recallOn(wrong, 'a'), says);
  }
  assert.equal(calendar.dueOn(104).length, 1);
  assert.equal(calendar.recallOn(100, 'a'), 1);
  assert.deepEqual(calendar.dueOn(-1), []);
});

test('what is easy to write another way is understood', () => {
  const { calendar, record, lines } = open(answer('a', 100, 'incorrect'));
  record({ kind: 'amendment', item: 'a', answer: referenceTo(lines[0]), result: 'correct' }, at(101));
  assert.equal(calendar.state('a').failures, 0);
  record({ kind: 'setting', name: 'targetRetention', value: 0.8 + 0.07 }, at(101));
  assert.equal(calendar.targetRetentionOf(null), 0.87);
  const facts = { sessionStart: 1_800_000_000_123.4, milliseconds: 5200.6, response: 'pain 🥐'.slice(0, 6) };
  const line = JSON.parse(record({ ...answer('b', 101), ...facts }, { time: 101 * DAY + 0.3, device: 'x' }));
  assert.deepEqual([line.sessionStart, line.milliseconds, line.time], [1_800_000_000_123, 5201, 101 * DAY]);
  assert.equal(line.response, 'pain \ufffd');
  const strange = 'A\\ud83e, "\\\\" and 🥐';
  assert.equal(JSON.parse(record({ ...answer('b', 102), response: strange })).response, strange);
});

test('a number on its own is not rounded in what can hold anything', () => {
  const { history, record } = open(answer('a', 100));
  const tiny = 0.0000001;
  const line = JSON.parse(record({ ...answer('b', 101), response: tiny, inputs: tiny, extra: tiny }, at(101)));
  assert.deepEqual([line.response, line.inputs, line.extra], [tiny, tiny, tiny]);
  const written = (name, value) => JSON.parse(history.eventFor({ kind: 'setting', name, value }, at(101))).value;
  assert.equal(written('app.weight', tiny), tiny);
  // Those of the engine are still rounded, whole numbers too.
  assert.equal(written('dailyMinutes', 0.1 * 3 * 100), 30);
});

test('what is due, what is in a section, and the version of the course', () => {
  const source = CourseSource.fromFile(JSON.stringify({
    format: 1, id: 'c', name: 'C', version: '2027-01-15', rules: { schedule: [2], balanceWorkload: false },
    sections: [{ id: 's', name: 'S' }, { id: 't', name: 'T', parent: 's' }],
    items: [{ id: 'a', section: 't' }, { id: 'b', retired: true }], exercises: ['a', 'b'].map(exercise),
  }));
  const history = StudyHistory.of('s');
  const calendar = StudyCalendar.of(history, 'c', source);
  const lines = ['a', 'b'].map((item) => calendar.eventFor(answer(item, 100), at(100)));
  calendar.update(history.add('c', lines));
  assert.equal(JSON.parse(lines[0]).version, '2027-01-15');
  assert.deepEqual(calendar.dueOn(101).length, 0);
  assert.deepEqual(calendar.dueOn(102).map(({ item }) => item), ['a']);
  assert.deepEqual([calendar.state('b').isRetired, calendar.recallOn(101, 'a')], [true, null]);
  assert.deepEqual([calendar.itemsIn('s'), calendar.itemsIn(null)], [['a'], ['a', 'b']]);
});

test('lines that were saved are read, and a file says what is missing', () => {
  const { history, lines } = open(answer('a', 100), answer('b', 100));
  const { lines: read, damagedLines } = readSavedLines(`\n${lines[0]}\n{"kind":"ans\n${lines[1]}\n`);
  assert.deepEqual([read, damagedLines], [lines, [3]]);
  const other = StudyHistory.of('s');
  other.add('c', [lines[0]]);
  const [{ course: log, lines: missing }] = other.missingFrom(ProgressSource.fromFile(history.write()));
  assert.deepEqual([log, missing], ['c', [lines[1]]]);
  assert.equal(other.lines('c').length, 1);
});

test('the study day is that of the place', () => {
  const evening = new Date(2027, 0, 15, 23, 30).getTime();
  const day = studyDay(evening);
  assert.equal(day, Date.UTC(2027, 0, 15) / DAY);
  assert.deepEqual([studyDay(evening + 3_600_000), studyDay(evening + 3_600_000, 4)], [day + 1, day]);
});

/**
 * Runs a program in a folder that has the course of the documents, and gives what it says. Another one can be run there
 * later.
 */
function run(program, check) {
  const folder = mkdtempSync(join(tmpdir(), 'documents-'));
  try {
    const course = readFileSync(`${process.env.ROOT}/examples/us-constitution/course.json`);
    writeFileSync(join(folder, 'course.json'), course);
    check((another = program) => {
      writeFileSync(join(folder, 'example.mjs'), another.replace('./retentiva.mjs', process.env.LIBRARY));
      const options = { cwd: folder, encoding: 'utf8' };
      const { status, stdout, stderr } = spawnSync(process.execPath, ['example.mjs'], options);
      assert.deepEqual([status, stderr], [0, '']);
      return stdout;
    }, folder);
  } finally {
    rmSync(folder, { recursive: true });
  }
}
const examplesOf = (document) => readFileSync(`${process.env.ROOT}/${document}`, 'utf8')
  .split('```js\n').slice(1).map((part) => part.split('```')[0]);

test('the example of the README works', () => run(examplesOf('README.md')[1], (start, folder) => {
  assert.match(start(), /^correct: it is what was asked for\. The answer is 25\n/);
  // The second time it had already been answered that day.
  assert.match(start(), /It comes back in 4 days/);
  assert.equal(readSavedLines(readFileSync(join(folder, 'history.jsonl'), 'utf8')).lines.length, 2);
}));

test('the examples of how to use the library work, one after another', () => {
  run(examplesOf('docs/using-the-library.md').join('\n'), (start, folder) => {
    const [
      graded, less, least, same, state, due, history, appealed, again, plugIns, examDate, changed, study, contents,
      backup, snapshot, ...session
    ] = start().split('\n');
    assert.equal(graded, 'incorrect DIFFERENT 25');
    assert.deepEqual([less, least, same], ['EXTRA at undefined', 'EXTRA least undefined', 'SAME 25 25']);
    assert.equal(appealed, 'a1.s2.age-1 at least 25 1');
    assert.equal(again, '{ better: 0, notGraded: 0 }');
    assert.equal(plugIns, '[]');
    assert.equal(study, 'true');
    assert.equal(state, 'true recognize 1 false true');
    assert.match(due, /a1\.s2\.age/);
    assert.match(history, /answer CHANGED/);
    assert.equal(examDate, 'June 15, 2027');
    assert.equal(changed, '0 dates have changed');
    assert.match(contents, /^false \[/);
    assert.match(backup, /^0 \[ 'backup.jsonl' \]/);
    assert.deepEqual(readdirSync(folder).filter((name) => name.startsWith('backup')), ['backup.jsonl']);
    assert.equal(snapshot, 'false 0');
    // The plan and its session. How far it goes depends on the minutes of the day on which this runs.
    const [planned, waiting] = [session.findIndex((line) => !line.startsWith('NEW ')), '0 null'];
    assert.equal(session[planned], waiting);
    assert.equal(session[0], 'NEW unit a1.s1.houses a1.s1.vesting a1.s1.text');
    // There is nothing to offer after a break.
    assert.deepEqual(session.slice(planned + 1, planned + 3), ['null 0', 'read a1.s1']);
    assert.ok(session.includes('a1.s1.vesting-1 incorrect'));
    assert.ok(session.some((line) => /^\d+ \d+ (true|false)$/.test(line)));
    // Nothing is left to do, and then what was undone is asked again.
    const done = session.indexOf('true 0');
    assert.ok(done > 0);
    assert.equal(session[done + 1], 'true');
    // After closing the app, a practice and the two exams: nothing is recorded twice when one is opened again.
    assert.deepEqual(session.slice(-12, -2), [
      'null', 'question',
      'undefined', '25 0 587800', 'at-end 1 of 4 1 3 4', 'null',
      'correct', '25 5 587800', 'immediate 1 of 4 1 3 8', 'null',
    ]);
    const file = join(folder, 'history', `${Buffer.from('us-exams').toString('hex')}.jsonl`);
    const answers = readSavedLines(readFileSync(file, 'utf8')).lines.map((line) => JSON.parse(line));
    assert.equal(answers.length, 8);
    assert.equal(new Set(answers.map(({ exam, exercise }) => `${exam} ${exercise}`)).size, 8);
    assert.match(session.at(-2), /^(PlainRange \{ low: \d+, middle: \d+, high: \d+ \}|null) \d+ to \d+ reviews 2$/);
  });
});

test('an app that shares its history does not lose what its own files have', () => {
  const blocks = examplesOf('docs/using-the-library.md');
  const [opening] = blocks;
  const [recording] = blocks.find((block) => block.includes('function save')).split('const line =');
  const grading = blocks.find((block) => block.includes('const graded ='));
  const merging = blocks.find((block) => block.includes('function merge'));
  const sharing = blocks.find((block) => block.includes('function share'));
  const record = (item, time) => `save(name, [calendar.eventFor({ ...answer, item: '${item}', exercise: '${item}-1',
    day: ${Math.floor(time / DAY)} }, { time: ${time}, device: 'd-41c8' })]);\n`;
  const january = Date.UTC(2020, 0, 15);
  run('', (step, folder) => {
    const share = (...facts) => step([opening, grading, recording, merging, ...facts, sharing].join(''));
    const own = join(folder, 'shared', 'd-41c8');
    const textOf = (file) => readFileSync(join(own, file), 'utf8');
    const files = () => Object.fromEntries(readdirSync(own).map((file) => [file, textOf(file)]));
    const changedSince = (old) => Object.entries(files()).filter(([file, text]) => old[file] !== text)
      .map(([file]) => file);
    const course = Buffer.from('us-constitution-congress').toString('hex');
    const [first, second] = [`${course}-2020-01.jsonl`, `${course}-2020-02.jsonl`];
    const saved = join(folder, 'history', `${course}.jsonl`);
    const eventsOf = (text) => ProgressSource.fromFile(text).logs()[0].events.map((line) => JSON.parse(line).item);

    share(record('a1.s1.text', january), record('a1.s1.text', Date.UTC(2020, 1, 15)));
    const written = files();
    assert.deepEqual(Object.keys(written).sort(), [first, second]);
    share();
    assert.deepEqual(changedSince(written), []);
    share(record('a1.s1.vesting', january + 1));
    assert.deepEqual(changedSince(written), [first]);

    // The app loses an answer that its file has, and then there is another one that the file lacks.
    const before = readFileSync(saved);
    share(record('a1.s1.houses', january + 2));
    writeFileSync(saved, before);
    share(record('a1.s1.text', january + 3));
    const all = ['a1.s1.text', 'a1.s1.vesting', 'a1.s1.houses', 'a1.s1.text'];
    assert.deepEqual(eventsOf(files()[first]), all);
    assert.equal(readSavedLines(readFileSync(saved, 'utf8')).lines.length, 5);

    const cut = files()[first].slice(0, -40);
    writeFileSync(join(own, first), cut);
    share();
    const beside = files();
    assert.equal(beside[first], cut);
    assert.deepEqual(eventsOf(beside[first.replace('.jsonl', '-2.jsonl')]), all);
    share();
    assert.deepEqual(changedSince(beside), []);
  });
});

/** An app is closed and opened again every day, and what it shows then has to be what it showed. */
test('an app that follows the guide opens what it had, whole and from a snapshot', () => {
  const blocks = examplesOf('docs/using-the-library.md');
  const [opening] = blocks;
  // Without what it records.
  const [recording] = blocks.find((block) => block.includes('function save')).split('const line =');
  const grading = blocks.find((block) => block.includes('const graded ='));
  const quick = blocks.find((block) => block.includes('function openQuick'));
  const merging = blocks.find((block) => block.includes('function merge'));
  const show = `console.log('NOW', JSON.stringify([history.isWhole, calendar.targetRetentionOf(null),
    calendar.states().map(({ item, due, stability }) => [item, due, stability]).sort()]));\n`;
  const right = (item) => `save(name, [calendar.eventFor({
    ...answer, item: '${item}', exercise: '${item}-1', result: 'easy' }, now())]);\n`;
  // Without the session either, which answers much more.
  const alone = blocks.slice(0, blocks.findIndex((block) => block.includes('StudyDesk.of(')));
  const start = [...alone, right('a1.s1.text'), 'writeQuick();', right('a1.s1.vesting'), show].join('\n');
  run(start, (step, folder) => {
    const shown = (text) => JSON.parse(text.split('NOW ')[1]);
    const [isWhole, target, states] = shown(step());
    assert.deepEqual([isWhole, target, states.map(([item]) => item)], [true, 0.9, ['a1.s1.text', 'a1.s1.vesting']]);

    assert.deepEqual(shown(step(opening + show)), [true, target, states]);
    const openQuick = `${opening}${quick}({ history, calendar } = openQuick());\n`;
    assert.deepEqual(shown(step(openQuick + show)), [false, target, states]);

    // A file with two courses is brought in and, another day, taken out. The snapshot is then of little use.
    const bring = `
      const two = StudyHistory.of('s-two');
      // The hour that the guide undoes makes what comes later sort after it, and so does starting over.
      const theirs = { ...answer, time: Date.now() + 7_200_000, device: 'd-old', item: 'a1.s1.houses' };
      for (const log of [name, 'Another/Course']) two.add(log, [JSON.stringify(theirs)]);
      const all = history.importOf(ProgressSource.fromFile(two.write()), 'two.jsonl', today(), now());
      for (const { course: log, lines } of all) save(log, lines);
      console.log('ID', JSON.parse(all[0].lines[0]).id, history.courses);\n`;
    const brought = step(opening + grading + recording + bring + show);
    assert.match(brought, /'us-constitution-congress', 'Another\/Course'|'Another\/Course', 'us-constitution/);
    assert.equal(shown(brought)[2].length, 3);
    assert.deepEqual(shown(step(openQuick + show)), shown(brought));
    const [, id] = brought.match(/ID (\S+)/);
    const undo = `save(null, [history.undoImport('${id}', now())]);\n`;
    assert.deepEqual(shown(step(opening + grading + recording + undo + show))[2], states);
    for (const way of [opening, openQuick]) assert.deepEqual(shown(step(way + show)), [true, target, states]);

    // What arrives cut is left for later, and what has arrived before changes nothing.
    const cut = `for (const text of [history.write().slice(0, -40), history.write()]) {
      console.log(merge(ProgressSource.fromFile(text)));
    }`;
    assert.match(step(opening + grading + recording + merging + cut), /null\n0\n/);

    // In the shared folder there is a file that is still arriving, one of another study and one that is right.
    const [sharing] = blocks.find((block) => block.includes('function share')).split('\nshare();');
    const arrive = `
      const fileOf = (study, item) => {
        const theirs = StudyHistory.of(study);
        const moment = { time: Date.now(), device: 'd-9b20' };
        theirs.add(name, [calendar.eventFor({ ...answer, item, exercise: item + '-1' }, moment)]);
        return theirs.write('d-9b20', Date.now());
      };
      mkdirSync('shared/d-9b20', { recursive: true });
      writeFileSync('shared/d-9b20/cut.jsonl', fileOf(study, 'a1.s2.age').slice(0, -40));
      writeFileSync('shared/d-9b20/other.jsonl', fileOf('s-02be11', 'a1.s2.age'));
      writeFileSync('shared/d-9b20/right.jsonl', fileOf(study, 'a1.s1.houses'));
      console.log('LEFT', JSON.stringify(share().map(({ file, why }) => [file.slice(7), why]).sort()));\n`;
    rmSync(join(folder, 'shared'), { recursive: true });
    const sharedOut = step(opening + grading + recording + merging + sharing + arrive + show);
    assert.deepEqual(JSON.parse(sharedOut.match(/LEFT (.*)/)[1]), [
      ['cut.jsonl', 'not whole'], ['other.jsonl', 'another study'],
    ]);
    const known = shown(sharedOut);
    assert.deepEqual(known[2].map(([item]) => item), ['a1.s1.houses', 'a1.s1.text', 'a1.s1.vesting']);
    const ofCourse = Buffer.from('us-constitution-congress').toString('hex');
    assert.ok(readdirSync(join(folder, 'shared', 'd-41c8')).some((file) => file.startsWith(ofCourse)));

    // Another window saves something that this one has not read, so this one writes no snapshot.
    const behind = `({ history, calendar } = openQuick());
      writeQuick();
      const before = readFileSync('snapshot.txt', 'utf8');
      save(name, [calendar.eventFor(answer, now())]);
      appendFileSync(pathOf(name), '\\n' + calendar.eventFor(answer, now()) + '\\n');
      writeQuick();
      console.log('KEPT', readFileSync('snapshot.txt', 'utf8') === before);\n`;
    rmSync(join(folder, 'snapshot.txt'));
    assert.match(step(opening + grading + recording + quick + behind), /KEPT true/);

    // Everything is lost but a backup in which the header of a course is damaged.
    const [restoring] = blocks.find((block) => block.includes('function restore')).split('\nrestore(');
    const damage = `.replace('"course":"' + name + '"', '"course":"' + name)`;
    const spoil = `writeFileSync('damaged.jsonl', history.write()${damage});
      writeFileSync('alone.jsonl', history.writeLog(name)${damage});\n`;
    const whole = shown(step(opening + spoil + show));
    rmSync(join(folder, 'history'), { recursive: true });
    const restore = `for (const path of ['damaged.jsonl', 'alone.jsonl']) {
      restore(ProgressSource.fromFile(readFileSync(path, 'utf8')), (count) => (console.log('ASKED', count), name));
    }\n`;
    const restored = step(opening + grading + recording + restoring + restore + show);
    assert.match(restored, /ASKED [1-9]\d*\nASKED [1-9]/);
    assert.deepEqual(shown(restored), whole);
    assert.deepEqual(shown(step(opening + show)), whole);
  });
});
