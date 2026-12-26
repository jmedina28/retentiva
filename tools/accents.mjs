/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/*
 * Writes the table of letters without accents and of what nobody sees, `Accents.kt`. Identifiers taken from questions
 * depend on it, and they are permanent. That is why the table is in the repository and comes from one fixed version of
 * Unicode, instead of asking each device.
 *
 *   node tools/accents.mjs           writes the table
 *   node tools/accents.mjs --check   says whether it is up to date
 *
 * Do not change what a letter becomes: every identifier with that letter would change too, and the progress of those
 * who study it would be lost.
 */
import { readFileSync, writeFileSync } from 'node:fs';

const UNICODE = '17.0';
const TARGET = new URL('../course/src/commonMain/kotlin/retentiva/course/Accents.kt', import.meta.url);

/** Latin, Greek and Cyrillic, and some signs that are the same as a letter: micro, ohm, kelvin and angstrom. */
const RANGES = [
  [0xb5, 0xb5], [0xc0, 0x24f], [0x376, 0x3ff], [0x400, 0x52f], [0x1e00, 0x1fff], [0x2126, 0x2126], [0x212a, 0x212b],
];

/** Cyrillic letters that look accented and are letters of their own. They stay, written in one piece or in two. */
const OF_THEIR_OWN = ['й', 'ї', 'ў'];

/** Unicode does not take these apart, but they are usually typed without the stroke or the dot. */
const OTHERS = { đ: 'd', ħ: 'h', ı: 'i', ł: 'l', ŉ: 'n', ø: 'o', ŧ: 't', ς: 'σ', µ: 'μ' };

if (process.versions.unicode !== UNICODE) {
  throw new Error(`The table comes from Unicode ${UNICODE}, and this Node.js has ${process.versions.unicode}`);
}

const isAccent = (character) => character >= '\u0300' && character <= '\u036f';

/**
 * The letters that Unicode also writes in several pieces, in any script, by what follows the first piece. Two programs
 * can write the same letter in different ways, and nobody sees the difference. Capital letters are written in lowercase
 * first. Korean syllables are taken apart with a sum, and the ideographs that are there only for old programs stay.
 */
const inPieces = new Map();
for (let code = 0xc0; code <= 0xffff; code++) {
  const isLeftOut = code >= 0xac00 && code <= 0xdfff || code >= 0xf900 && code <= 0xfaff;
  const letter = String.fromCharCode(code);
  const isCapital = letter.toLowerCase() !== letter && code < 0x2000;
  if (isLeftOut || isCapital || letter.normalize('NFD') === letter) continue;
  const [base, ...rest] = letter.normalize('NFD').toLowerCase();
  // The accents of a letter can come in any order.
  const marks = rest.every(isAccent) ? rest.sort().join('') : rest.join('');
  inPieces.set(marks, (inPieces.get(marks) ?? '') + letter + base);
}

/** What a lowercase letter becomes. */
function withoutAccents(letter) {
  const base = [...letter.normalize('NFD')].filter((character) => !isAccent(character)).join('').toLowerCase();
  return OTHERS[base] ?? base;
}

/** Tags write some flags, such as those of England and Scotland. Nobody sees them, but they say which flag it is. */
const isTag = (code) => code >= 0xe0020 && code <= 0xe007f;

/** What takes no space: what Unicode says that can be ignored, control characters and the marks of an annotation. */
function isInvisible(code) {
  const character = String.fromCodePoint(code);
  if (isAccent(character) || isTag(code)) return false;
  const isControl = /\p{Cc}/u.test(character) && !/[\t-\r\x1c-\x1f\x85]/.test(character);
  return isControl || /\p{Default_Ignorable_Code_Point}/u.test(character) || (code >= 0xfff9 && code <= 0xfffb);
}

const invisible = [];
for (let code = 0; code <= 0x10ffff; code++) {
  if (code >= 0xd800 && code <= 0xdfff || !isInvisible(code)) continue;
  if (invisible.at(-1)?.[1] === code - 1) invisible.at(-1)[1] = code;
  else invisible.push([code, code]);
}

/** Mathematical signs that can be written as another sign and a stroke, such as the one that is not equal. */
const crossed = [];
for (let code = 0x2190; code <= 0x2bff; code++) {
  const [base, stroke] = String.fromCharCode(code).normalize('NFD');
  if (stroke === '\u0338') crossed.push([base, String.fromCharCode(code)]);
}

const table = new Map();
for (const [first, last] of RANGES) {
  for (let code = first; code <= last; code++) {
    const letter = String.fromCharCode(code);
    // Capital letters are written in lowercase first, except those three signs.
    if (!/\p{L}/u.test(letter) || (letter.toLowerCase() !== letter && first < 0x2000)) continue;
    const base = withoutAccents(letter);
    if (base === letter || OF_THEIR_OWN.includes(letter)) continue;
    if (base.length !== 1) throw new Error(`${letter} becomes ${base.length} letters`);
    table.set(base, [...(table.get(base) ?? []), letter]);
  }
}

/** A letter that any program could replace with another one that looks the same is written with its number. */
const number = (character) => `\\u${character.charCodeAt(0).toString(16).toUpperCase().padStart(4, '0')}`;
const written = (letter) => (letter.normalize('NFC') === letter ? letter : number(letter));
const line = (letters) => `    "${letters.map(written).join('')}",`;

const rows = [...table]
  .sort(([one], [other]) => (one < other ? -1 : 1))
  .map(([base, letters]) => line([base, ...letters]));
const pieces = OF_THEIR_OWN.map((letter) => {
  const [base, accent] = letter.normalize('NFD');
  return `    "${base}${number(accent)}" to '${letter}',`;
});
const isMark = (character) => /\p{M}/u.test(character);
const legible = (character) => (isMark(character) ? number(character) : written(character));
const IN_A_LINE = 24;
const allInPieces = [...inPieces].sort(([one], [other]) => (one < other ? -1 : 1)).flatMap(([marks, letters]) => {
  const lines = [];
  for (let n = 0; n < letters.length; n += IN_A_LINE) lines.push(letters.slice(n, n + IN_A_LINE));
  return lines.map((some) => `    "${[...marks].map(number).join('')}" to "${[...some].map(legible).join('')}",`);
});
const signs = crossed.map(([base, sign]) => `    '${base}' to '${written(sign)}',`);
const hexadecimal = (code) => `0x${code.toString(16).toUpperCase().padStart(4, '0')}`;
const ranges = invisible.map(([first, last]) => `    ${hexadecimal(first)}..${hexadecimal(last)},`);
const text = `/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

/*
 * Written by \`tools/accents.mjs\` from Unicode ${UNICODE}. Do not edit it by hand.
 */

/** Each letter, followed by the ones that are the same letter with an accent. */
internal val LETTERS_WITH_ACCENTS: List<String> = listOf(
${rows.join('\n')}
)

/** Letters that are not accented ones, even though they can be written as a letter and an accent. */
internal val LETTERS_IN_TWO_PIECES: Map<String, Char> = mapOf(
${pieces.join('\n')}
)

/**
 * The letters that can be written in several pieces: what follows the first piece and, one after another, each letter
 * and its first piece.
 */
internal val WRITTEN_IN_PIECES: List<Pair<String, String>> = listOf(
${allInPieces.join('\n')}
)

/** Signs that can be written as another one followed by a long stroke, U+0338, and what the two of them are. */
internal val CROSSED_SIGNS: Map<Char, Char> = mapOf(
${signs.join('\n')}
)

/** The code points that nobody sees. The spaces and the line breaks are not here, because they separate words. */
internal val INVISIBLE: List<IntRange> = listOf(
${ranges.join('\n')}
)
`;

if (process.argv[2] !== '--check') writeFileSync(TARGET, text);
else if (readFileSync(TARGET, 'utf8') !== text) {
  console.error('Accents.kt is not up to date. Run node tools/accents.mjs');
  process.exitCode = 1;
}
