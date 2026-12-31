/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/*
 * Breaks a project on purpose, one fault at a time, and says which ones no test notices.
 *
 * Compiling one copy per fault would take half an hour. Instead, a single copy is compiled with every fault inside,
 * each one switched off, and the tests run once per fault with that one switched on. Several processes share the
 * faults. It uses Gradle offline.
 *
 * A fault is what is broken, in which file, the code that is replaced and its replacement. The code appears only once,
 * and is an expression or a whole `if`.
 */
import { spawnSync } from 'node:child_process';
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { availableParallelism, tmpdir } from 'node:os';
import { join } from 'node:path';

/** How many processes for each module. */
const PARTS = Math.max(1, Math.floor(availableParallelism() / 4));

const sourcesOf = ({ name, folder = name },
  platform = 'common') => `${folder}/src/${platform}Main/kotlin/retentiva/${name}`;
const testsOf = ({ name, folder = name }) => `${folder}/src/jvmTest/kotlin/retentiva/${name}`;

/** Where a file is. Nearly all of them are common to every platform. */
const pathOf = (root, module, file) => ['common', 'jvm'].map((platform) => `${sourcesOf(module, platform)}/${file}.kt`)
  .find((path) => existsSync(join(root, path)));

/** Finds a piece of code in a file, even if there it is split over several lines, or its texts are. */
const pattern = (code) => {
  const pieces = code.split(/\s+/).map((piece) => piece
    .replace(/[\\^$*+?.()|[\]{}/]/g, '\\$&')
    .replaceAll('\\(', '\\(\\s*')
    .replaceAll('\\)', ',?\\s*\\)')
    .replaceAll('\\.', '\\s*\\.'));
  return new RegExp(pieces.join('\\s+(?:"\\s+\\+\\s+")?'), 'g');
};

/** The code with a switch: with the fault on, its replacement. */
function withSwitch(code, replacement, n) {
  const isOn = `if (fault == ${n})`;
  // If the code is a call on what comes before it, that needs a name in order to choose.
  if (/^\s*\./.test(code)) return `.let { before -> ${isOn} before${replacement} else before${code} }`;
  // If it is only a condition, the replacement says what it becomes.
  const [, condition] = /^if \((\w+)\)$/.exec(code) ?? [];
  if (condition) return `if ((${isOn} ${/^if \((\w+)\)$/.exec(replacement)[1]} else ${condition}))`;
  const isStatement = /^(if|for) .*\)\s+[^"]/s.test(code) && !code.includes(' else ');
  return isStatement ? `${isOn} { ${replacement} } else { ${code} }` : `(${isOn} ${replacement} else ${code})`;
}

/** The source files of a module, with every fault inside and switched off. */
function broken(root, module) {
  const { faults } = module;
  const files = {};
  const original = (file) => readFileSync(join(root, pathOf(root, module, file)), 'utf8');
  // The longest ones go first. If the code of a fault is inside that of another one, it is also replaced in the copy
  // that the outer one keeps.
  const inOrder = faults.map((fault, n) => [...fault, n + 1]).sort((one, other) => other[2].length - one[2].length);
  const lost = inOrder
    .map(([name, file, code]) => [name, file, [...original(file).matchAll(pattern(code))].length])
    .filter(([, , times]) => times !== 1);
  if (lost.length > 0) {
    throw new Error(lost.map(([name, file, n]) => `"${name}": its code appears ${n} times in ${file}.kt`).join('\n'));
  }
  for (const [, file, code, replacement, n] of inOrder) {
    files[file] = (files[file] ?? original(file))
      .replaceAll(pattern(code), (found) => withSwitch(found, replacement, n));
  }
  // One inside another can be hidden by the switch of the one that it contains. Write it whole.
  const hidden = inOrder.filter(([, file, , , n]) => !files[file].includes(`if (fault == ${n})`));
  if (hidden.length > 0) throw new Error(`These were not put in: ${hidden.map(([name]) => name).join(', ')}`);
  return files;
}

/** Runs every test once per fault, and once without any. Each part has its own faults. */
const runner = ({ name, tests, faults }, part) => `package retentiva.${name}

import java.lang.reflect.InvocationTargetException
import kotlin.test.Test
import kotlin.test.assertEquals

class Mutation${part}Test {
    @Test
    fun everyFaultMakesSomeTestFail() {
        assertEquals(null, testThatFails(0), "Something fails without any fault")
        val unnoticed = (${part + 1}..${faults.length} step ${PARTS}).filter { testThatFails(it) == null }
        java.io.File(System.getProperty("unnoticed") + "-${part}").writeText(unnoticed.joinToString("\\n"))
    }

    private fun testThatFails(number: Int): String? {
        fault = number
        for (tests in listOf(${tests.map((test) => `${test}::class.java`).join(', ')})) {
            for (test in tests.declaredMethods.filter { it.isAnnotationPresent(org.junit.Test::class.java) }) {
                try {
                    test.invoke(tests.getDeclaredConstructor().newInstance())
                } catch (_: InvocationTargetException) {
                    return test.name
                }
            }
        }
        return null
    }
}
`;

const unnoticedOf = (folder, { name }) => join(folder, `unnoticed-${name}.txt`);

function prepareModule(root, folder, module) {
  const { name } = module;
  const sources = join(folder, sourcesOf(module));
  for (const [file, text] of Object.entries(broken(root, module))) {
    writeFileSync(join(folder, pathOf(root, module, file)), text);
  }
  // Which one is switched on. With 0, none.
  writeFileSync(join(sources, 'Fault.kt'), `package retentiva.${name}\n\ninternal var fault = 0\n`);
  mkdirSync(join(folder, testsOf(module)), { recursive: true });
  for (let part = 0; part < PARTS; part++) {
    writeFileSync(join(folder, testsOf(module), `Mutation${part}Test.kt`), runner(module, part));
  }
  const script = join(folder, module.folder ?? name, 'build.gradle.kts');
  writeFileSync(script, `${readFileSync(script, 'utf8')}
tasks.withType<Test>().configureEach {
    maxParallelForks = ${PARTS}
    // With fewer random studies a fault is noticed too, and all of them would take much longer.
    systemProperty("studies", "300")
    systemProperty("unnoticed", ${JSON.stringify(unnoticedOf(folder, module).replaceAll('\\', '/'))})
}
`);
}

/** Reads the faults that nobody noticed in a module, and lists them. */
function report(folder, module) {
  const { name, faults } = module;
  const numbers = Array.from({ length: PARTS }, (_, part) => `${unnoticedOf(folder, module)}-${part}`)
    .flatMap((file) => readFileSync(file, 'utf8').split('\n').filter(Boolean).map(Number))
    .sort((one, other) => one - other);
  const list = numbers.map((n) => `  ${faults[n - 1][0]}`).join('\n');
  const outcome = numbers.length === 0 ? 'Some test fails with each one' : `No test fails with these:\n${list}`;
  console.log(`${name}: ${faults.length} faults. ${outcome}`);
  return numbers.length;
}

const taskOf = ({ name, folder = name }) => (folder === '.' ? ':jvmTest' : `:${folder}:jvmTest`);

/**
 * `needed` is what has to be copied from `root` for the project to work. Each of the `modules` has its `name`, its
 * `faults`, the classes that are its `tests` and, if it is not its name, its `folder`. `only` is the name of a module,
 * or a text that the name of the fault has to include. `change` can do something else to the copy.
 */
export function runFaults({ root, needed, modules, only = '', change = () => {} }) {
  const isModule = modules.some(({ name }) => name === only);
  const isChosen = (module, fault) => (isModule ? module === only : fault.includes(only));
  const chosen = modules
    .map((one) => ({ ...one, faults: one.faults.filter(([fault]) => isChosen(one.name, fault)) }))
    .filter(({ faults }) => faults.length > 0);
  const folder = mkdtempSync(join(tmpdir(), 'mutate-'));
  try {
    for (const one of needed) cpSync(join(root, one), join(folder, one), { recursive: true });
    change(folder);
    for (const module of chosen) prepareModule(root, folder, module);
    const gradle = join(folder, process.platform === 'win32' ? 'gradlew.bat' : 'gradlew');
    const tasks = chosen.map((module) => `${taskOf(module)} --tests "*.Mutation*Test"`).join(' ');
    const run = spawnSync(`"${gradle}" --offline --quiet ${tasks}`, { cwd: folder, shell: true, encoding: 'utf8' });
    if (run.status !== 0) throw new Error(`The copy did not work:\n${(run.stdout + run.stderr).slice(0, 3000)}`);
    const unnoticed = chosen.map((module) => report(folder, module));
    process.exitCode = unnoticed.some((count) => count > 0) ? 1 : 0;
  } finally {
    rmSync(folder, { recursive: true, force: true, maxRetries: 5, retryDelay: 500 });
  }
}
