/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/*
 * The built library, used as a JavaScript program would. The rest of the tests are written in Kotlin and do not see
 * what is exported.
 */
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';

// That of this module or, if it is given, one that has more.
const alone = new URL('../../../build/dist/js/productionLibrary/retentiva-course.mjs', import.meta.url);
const library = process.env.LIBRARY ?? alone.href;
const { CourseSource, addIdentifiers } = await import(library);
const read = (path) => readFileSync(`${process.env.ROOT}/${path}`, 'utf8');
const constitution = read('examples/us-constitution/course.json');

const exercise = { id: 'a-1', item: 'a', type: 'self-assessed', level: 'recall', prompt: 'A?', answer: 'a' };
const main = { name: 'course.json', text: JSON.stringify({ format: 1, id: 'x', name: 'X', exercises: [exercise] }) };
const items = (value) => ({ name: 'items/a.json', text: JSON.stringify(value) });
const kinds = (problems) => problems.map(({ kind }) => kind);

test('a course in one file is read, validated and written', () => {
  const course = CourseSource.fromFile(constitution);
  assert.deepEqual(course.validate(true), []);
  assert.equal(course.write(), constitution);
});

test('problems and warnings are plain objects', () => {
  const [problem] = CourseSource.fromFile(constitution.replace('"priority": 1', '"priority": 9')).validate(true);
  const { kind, part, id, field } = problem;
  assert.deepEqual([kind, part, id, field], ['WRONG_VALUE', 'item', 'a1.s1.text', 'priority']);
  assert.ok(Array.isArray(problem.path) && problem.line > 1);
  const [warning] = CourseSource.fromFile(constitution).warnings();
  assert.deepEqual([warning.kind, warning.count, warning.outOf, warning.isWidespread], ['SINGLE_EXERCISE', 5, 5, true]);
  assert.equal(warning.places.length, 5);
  assert.deepEqual([warning.description, typeof warning.reason, typeof warning.support], [
    'items with a single exercise', 'string', 'string',
  ]);
});

test('a folder is a list of files', () => {
  assert.deepEqual(CourseSource.fromFolder([main, items([{ id: 'a' }])]).validate(false), []);
  assert.deepEqual(kinds(CourseSource.fromFolder([main]).validate(false)), ['MISSING_FIELD', 'DOES_NOT_EXIST']);
});

test('a warning says in which file each thing is', () => {
  const other = { ...exercise, id: 'b-1', item: 'b' };
  const two = { ...main, text: JSON.stringify({ format: 1, id: 'x', name: 'X', exercises: [exercise, other] }) };
  const files = [two, items([{ id: 'a' }]), { name: 'items/b.json', text: '[{ "id": "b" }]' }];
  const [{ places }] = CourseSource.fromFolder(files).warnings();
  const said = places.map(({ file, line, part, id }) => [file, line, part, id]);
  assert.deepEqual(said, [['items/a.json', 1, 'item', 'a'], ['items/b.json', 1, 'item', 'b']]);
});

test('images that are missing are reported if the ones that exist are known', () => {
  const withImage = items([{ id: 'a', introduction: { text: 'a', media: [{ file: 'a.png', description: 'A' }] } }]);
  assert.deepEqual(CourseSource.fromFolder([main, withImage]).validate(false), []);
  assert.deepEqual(CourseSource.fromFolder([main, withImage], ['a.png']).validate(false), []);
  assert.deepEqual(kinds(CourseSource.fromFolder([main, withImage], []).validate(false)), ['NO_MEDIA_FILE']);
  const inOneFile = JSON.stringify({ ...JSON.parse(main.text), items: JSON.parse(withImage.text) });
  assert.deepEqual(kinds(CourseSource.fromFile(inOneFile, []).validate(false)), ['NO_MEDIA_FILE']);
});

test('a file that could not be read is reported, and nothing seems to be missing', () => {
  const unreadable = [{ name: 'items/a.json', reason: 'No permission' }];
  const problems = CourseSource.fromFolder([main], null, unreadable).validate(false);
  const said = problems.map(({ kind, file, message }) => [kind, file, message]);
  assert.deepEqual(said, [['FILE', 'items/a.json', 'No permission']]);
});

test('files that would be lost in silence are an error', () => {
  const fails = (says, ...files) => assert.throws(() => CourseSource.fromFolder(...files), says);
  fails(/The name at position 0 of "files" must be a string/, ['course.json'], [main.text]);
  fails(/What goes with "course.json" must be a string/, [{ name: 'course.json' }]);
  fails(/"files" must be an array/, { 'course.json': main.text });
  fails(/"mediaFiles" must be an array of names/, [main], new Set(['a.png']));
  fails(/"mediaFiles" must be an array of names/, [main], 'a.png');
  fails(/The name at position 0 of "mediaFiles" must be a string/, [main], [{ name: 'a.png' }]);
  fails(/"course.json" is twice/, [main, main]);
  assert.throws(() => CourseSource.fromFile(), /The course must be a string/);
});

test('a spreadsheet is read, and can get its identifiers', () => {
  const sheet = 'question,answer\nCapital of France?,Paris\n';
  const course = CourseSource.fromSpreadsheet(sheet, 'capitals.csv');
  assert.deepEqual(course.validate(false), []);
  assert.equal(JSON.parse(course.write()).items[0].id, 'capital-of-france');
  assert.deepEqual(course.warnings().find(({ kind }) => kind === 'NO_IDENTIFIER').places.map(({ line }) => line), [2]);
  const copy = addIdentifiers(sheet, 'capitals.csv');
  assert.match(copy, /Capital of France\?,Paris,capital-of-france/);
  assert.deepEqual(CourseSource.fromSpreadsheet(copy, 'another.csv').compareWith(course), []);
  assert.equal(addIdentifiers('one,1\none,2\n', 'capitals.csv'), null);
});

test('answers that moved to another row are a warning', () => {
  const sheet = (one, other) =>
    CourseSource.fromSpreadsheet(`question,answer\nFrance?,${one}\nItaly?,${other}\n`, 's.csv');
  const [warning] = sheet('Rome', 'Paris').warnings(sheet('Paris', 'Rome'));
  assert.deepEqual([warning.kind, warning.places.map(({ line }) => line)], ['MOVED_ANSWER', [2, 3]]);
});

test('the example of the README works', () => {
  const [, example] = /```js\n(.*?)```/s.exec(read('README.md'));
  const folder = mkdtempSync(join(tmpdir(), 'readme-'));
  try {
    writeFileSync(join(folder, 'course.json'), constitution);
    writeFileSync(join(folder, 'example.mjs'), example.replace('./retentiva.mjs', library));
    const { status, stdout, stderr } = spawnSync(process.execPath, ['example.mjs'], { cwd: folder, encoding: 'utf8' });
    assert.deepEqual([status, stderr], [0, '']);
    assert.match(stdout, /items with a single exercise: 5/);
  } finally {
    rmSync(folder, { recursive: true });
  }
});

test('names chosen to slow the reader down are not accepted', () => {
  // In Kotlin, `Aa` and `BB` have the same hash code, and so do the names made of them.
  const name = (n) => n.toString(2).padStart(11, '0').replaceAll('0', 'Aa').replaceAll('1', 'BB');
  const extra = Object.fromEntries(Array.from({ length: 2048 }, (_, n) => [name(n), 0]));
  assert.deepEqual(kinds(CourseSource.fromFile(JSON.stringify({ extra })).validate(false)), ['MALFORMED']);
});

test('names of files chosen to slow the reader down do not slow it', () => {
  const name = (n) => n.toString(2).padStart(15, '0').replaceAll('0', 'Aa').replaceAll('1', 'BB');
  const names = Array.from({ length: 30_000 }, (_, n) => name(n));
  const media = names.map((one) => `${one}.mp3`);
  const shown = { id: 'a', introduction: { text: 't', media: media.map((file) => ({ file })) } };
  const parts = names.map((one) => ({ name: `items/${one}.json`, text: '[]' }));
  const before = performance.now();
  assert.deepEqual(CourseSource.fromFolder([main, items([shown]), ...parts], media).validate(false), []);
  assert.ok(performance.now() - before < 10_000);
});
