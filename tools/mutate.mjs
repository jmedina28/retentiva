/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/*
 * Do the tests notice when the code is wrong? This program breaks it on purpose, one fault at a time, in a separate
 * copy, and runs the tests. If none of them fails, a test is missing.
 *
 *   node tools/mutate.mjs [the name of a module, or a text that the name of the fault has to include]
 *
 * It covers the course, the history, the calendar, grading, the plan, the session and the forecast. The `validate`
 * program and what is exported to JavaScript have their own tests, and no faults here.
 *
 * Compiling one copy per fault would take half an hour. Instead, a single copy is compiled with every fault inside,
 * each one switched off, and the tests run once per fault with that one switched on. Several processes share the
 * faults. It uses Gradle offline.
 */
import { spawnSync } from 'node:child_process';
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { availableParallelism, tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { FORECAST_FAULTS } from './forecast-faults.mjs';
import { GRADING_FAULTS } from './grading-faults.mjs';
import { MEMORY_FAULTS } from './memory-faults.mjs';
import { PLAN_FAULTS } from './plan-faults.mjs';
import { PROGRESS_FAULTS } from './progress-faults.mjs';
import { SESSION_FAULTS } from './session-faults.mjs';
import { SIMULATOR_FAULTS } from './simulator-faults.mjs';
import { TEXT_FAULTS } from './text-faults.mjs';

const ROOT = fileURLToPath(new URL('../', import.meta.url));
const ONLY = process.argv[2] ?? '';
/** How many processes for each module. */
const PARTS = Math.max(1, Math.floor(availableParallelism() / 4));

/**
 * What is broken, in which file, the code that is replaced and its replacement. The code appears only once, and is an
 * expression or a whole `if`.
 */
const COURSE_FAULTS = [
  // The shape of each field
  ['an amount can be too small', 'ShapeChecker', 'number < least', 'false'],
  ['an amount can be too large', 'ShapeChecker', 'number > most', 'false'],
  ['any date is accepted', 'ShapeChecker', '!isDate(text, yearIsEnough)', 'false'],
  ['month 13 is accepted', 'ShapeChecker', 'month in 1..12', 'true'],
  ['every month has 31 days', 'ShapeChecker', 'day in 1..daysOfTheMonth', 'day in 1..31'],
  ['February always has 29 days', 'ShapeChecker', 'if (isLeap) 29 else 28', '29'],
  ['every fourth year is a leap year', 'ShapeChecker', '(year % 100 != 0 || year % 400 == 0)', 'true'],
  ['a year is enough for any date', 'ShapeChecker', 'parts.size < 3 && !yearIsEnough', 'false'],
  ['a year is enough for no date', 'ShapeChecker', 'parts.size < 3 && !yearIsEnough', 'parts.size < 3'],
  ['a very low target retention is accepted', 'ShapeChecker', 'number < LEAST_PROBABLE', 'false'],
  ['a target retention of 85 is accepted', 'ShapeChecker', 'number >= 1', 'false'],
  ['a step of no days is accepted', 'ShapeChecker', 'steps.first() > 0', 'true'],
  ['two equal steps are accepted', 'ShapeChecker', 'one < next', 'one <= next'],
  ['a schedule without steps is accepted', 'ShapeChecker', 'steps.isNotEmpty()', 'true'],
  ['any schedule is accepted', 'ShapeChecker', '!grows', 'false'],
  ['a text can be a number', 'ShapeChecker', 'isNot(value, TEXT)', 'Unit'],
  [
    'true can go between quotation marks', 'ShapeChecker',
    '!isString && (content == "true" || content == "false")',
    '(content == "true" || content == "false")',
  ],
  ['a number can go between quotation marks', 'ShapeChecker', 'isNot(value, "a number")', 'Unit'],
  ['a closed list accepts anything', 'ShapeChecker', 'value.asText !in accepted', 'false'],
  ['a list can be something else', 'ShapeChecker', 'isNot(value, "a list, in brackets")', 'Unit'],
  ['a list that cannot be empty is', 'ShapeChecker', 'value.isEmpty() && demands.any { it is NotEmpty }', 'false'],
  ['the lists inside a list can be empty', 'ShapeChecker', 'demands.filterIsInstance<NotEmpty>()', 'emptyList()'],
  ['a list of texts contains a number', 'ShapeChecker', 'it.asText == null', 'false'],
  ['a list of positions contains a text', 'ShapeChecker', 'it.asWhole == null', 'false'],
  ['the overrides can be a list', 'ShapeChecker', 'isNot(value, "an object, in braces")', 'Unit'],
  [
    'the overrides are not checked', 'ShapeChecker',
    'for ((name, one) in value) inside(name) { objectValue(one, element) }',
    'Unit',
  ],
  [
    'an object can be something else', 'ShapeChecker',
    'isNot(value, if (orPlainText) "text, or an object in braces" else "an object, in braces")',
    'Unit',
  ],
  [
    'data that only an app understands is checked', 'ShapeChecker',
    'shape.serialName.removeSuffix("?") == JsonElement.serializer().descriptor.serialName',
    'false',
  ],
  [
    'a required field can be missing', 'ShapeChecker',
    'fail(ProblemKind.MISSING_FIELD, "\\"$name\\" is required, and it is missing")',
    'Unit',
  ],
  ['a field can be left over', 'ShapeChecker', 'value.keys.filter { it !in known }', 'emptyList<String>()'],
  ['an identifier can be empty', 'ShapeChecker', 'value.asText?.isBlank() == true', 'false'],
  [
    'an option written as a text can be empty', 'ShapeChecker',
    'check(value, shape.getElementDescriptor(n), shape.getElementAnnotations(n))',
    'Unit',
  ],
  ['a field of the set is said not to exist', 'ShapeChecker', 'field in inTheSet', 'false'],
  ['extra data is suggested where it is not accepted', 'ShapeChecker', 'EXTRA in known', 'true'],
  ['a similar field is not suggested', 'ShapeChecker', 'similar != null', 'false'],
  [
    'two swapped letters are two typos', 'ShapeChecker',
    'i > 1 && j > 1 && one[i - 1] == other[j - 2] && one[i - 2] == other[j - 1]',
    'false',
  ],
  [
    'a set contains another set', 'ShapeChecker',
    'types.elementNames.filter { it !in byType.except }',
    'types.elementNames.toList()',
  ],
  [
    'with an unknown type nothing else is checked', 'ShapeChecker',
    'unknownType(value[TYPE], accepted)',
    '{ unknownType(value[TYPE], accepted); return }',
  ],
  ['a set of texts takes nothing as new', 'ByText', '(text !in this)', 'false'],
  ['keys of several texts can be mistaken for one another', 'ByText', '"${it.length}:$it"', 'it'],
  ['a place loses what was marked inside it', 'JsonParser', 'get(step) ?: Bookmark()', 'Bookmark()'],
  ['what a phase changes is lost', 'Constraints', 'written.entries', 'written.entries.drop(written.size)'],
  [
    'an unknown type is not reported', 'ShapeChecker',
    'fail(ProblemKind.UNKNOWN_TYPE, found + "Must be ${choiceOf(accepted)}")',
    'Unit',
  ],
  [
    'a position can have decimals', 'ShapeChecker',
    'it % 1.0 == 0.0 && it.absoluteValue <= Int.MAX_VALUE',
    'it.absoluteValue <= Int.MAX_VALUE',
  ],
  ['a whole number can be too large', 'ShapeChecker', 'it.absoluteValue <= Int.MAX_VALUE', 'true'],
  // Reading
  ['a missing main file is not reported', 'CourseReader', 'report(ProblemKind.FILE, Place(mainFile), message)', 'Unit'],
  ['a newer format is read as if nothing happened', 'CourseReader', 'format > FORMAT', 'false'],
  ['an older format is read as if nothing happened', 'CourseReader', 'format < FORMAT', 'false'],
  [
    'the items can be missing', 'CourseReader',
    'isWhole && !shape.isElementOptional(shape.getElementIndex(list))',
    'false',
  ],
  [
    'there can be no exercises', 'CourseReader',
    'list == EXERCISES && good.getValue(list).isEmpty() && list !in broken',
    'false',
  ],
  ['a field of the course can be missing', 'CourseReader', '!shape.isElementOptional(n)', 'false'],
  [
    'unknown fields of the course are not reported', 'CourseReader',
    'checker.reportUnknownFields(value, shape, emptyList(), "A course")',
    'Unit',
  ],
  [
    'unknown fields of the study plan are not reported', 'CourseReader',
    'checker.reportUnknownFields(value, plan, listOf(STUDY_PLAN), "The study plan")',
    'Unit',
  ],
  ['a repeated field is not reported', 'CourseReader', 'parser.repeatedFields', 'emptyList<Pair<String, Int>>()'],
  [
    'a malformed file is not reported', 'CourseReader',
    'report(ProblemKind.MALFORMED, Place(file, line = e.line), e.says)',
    'Unit',
  ],
  ['a misspelled folder is skipped', 'CourseReader', 'report(ProblemKind.FILE, Place(file), message)', 'Unit'],
  ['what is not JSON is read', 'CourseReader', '!isJson(file)', 'false'],
  ['a JSON file among the images is read', 'CourseReader', 'file.startsWith("$MEDIA_FOLDER/")', 'false'],
  [
    'the extension of a file must be in lowercase', 'CourseReader',
    'path.endsWith(JSON_EXTENSION, ignoreCase = true)',
    'path.endsWith(JSON_EXTENSION)',
  ],
  ['a spreadsheet is written back as a course', 'CourseReader', '!isSpreadsheet', 'true'],
  ['a course built by a program has lines', 'CourseReader', 'it.copy(line = null)', 'it'],
  ['files are read in alphabetical order', 'CourseReader', `a[i] in '0'..'9' && b[j] in '0'..'9'`, 'false'],
  [
    'a course can be a list', 'CourseReader',
    'report(ProblemKind.WRONG_VALUE, Place(mainFile), "A course must be an object, so it starts with a brace")',
    'Unit',
  ],
  [
    'the items can be something other than a list', 'CourseReader',
    'report(ProblemKind.WRONG_VALUE, Place(file, path), "Must be a list of $list, in brackets")',
    'Unit',
  ],
  ['what is written does not go back to its file', 'CourseReader', 'stretch.file == mainFile', 'true'],
  ['texts are always written as objects', 'Constraints', 'whole.size == 1 && !isObject(value)', 'false'],
  ['an object that only has a text goes back as a text', 'Constraints', '!isObject(value)', 'true'],
  ['each platform writes numbers in its own way', 'Constraints', 'plain(value)', 'value.toString()'],
  ['half a character is accepted', 'JsonParser', 'if (isAlone)', 'if (false)'],
  [
    'half a character that comes from a program is accepted', 'JsonParser',
    'pieces != null || hasHalves',
    'pieces != null',
  ],
  ['nesting has no limit', 'JsonParser', 'depth > DEEPEST', 'false'],
  ['an object can have any number of fields', 'JsonParser', 'fields.size == MOST_FIELDS', 'false'],
  [
    'a comma too many is accepted in a list', 'JsonParser',
    `if (character() == ']') fail("Remove the comma before this bracket")`,
    'Unit',
  ],
  [
    'a comma too many is accepted in an object', 'JsonParser',
    `if (character() == '}') fail("Remove the comma before this brace")`,
    'Unit',
  ],
  [
    'what comes after the course is accepted', 'JsonParser',
    'fail("The course ends before this point, and this text is outside it. Is there an extra brace or bracket?")',
    'Unit',
  ],
  [
    'a number can start with zero', 'JsonParser',
    'fail("A number cannot start with 0. If it is a code, put it in quotation marks")',
    'Unit',
  ],
  ['lines are counted wrongly', 'JsonParser', `text[linesCountedUpTo++] == '\\n'`, `text[linesCountedUpTo++] == '\\r'`],
  // Consistency
  ['a published course need not say whose it is', 'Validator', 'value.isNullOrBlank() && !alreadyReported', 'false'],
  [
    'spaces are enough to say whose it is', 'Validator',
    'value.isNullOrBlank() && !alreadyReported',
    'value.isNullOrEmpty() && !alreadyReported',
  ],
  [
    'a blank grader corrects sentences', 'Validator',
    'graders[item.section].isNullOrBlank()',
    'graders[item.section].isNullOrEmpty()',
  ],
  [
    'a target retention is not rounded before it is checked', 'ShapeChecker',
    'floor(it * MILLION + 0.5) / MILLION',
    'it',
  ],
  [
    'a passage that changed can have a blank identifier', 'ShapeChecker',
    'whole.getElementAnnotations(n)',
    'whole.getElementAnnotations(n).filterNot { it is NotBlank && whole.serialName.endsWith("EarlierText") }',
  ],
  [
    'a reading left without passages can have changes to any', 'PublishedComparison',
    'if (new == null) return',
    'if (new.isNullOrEmpty()) return',
  ],
  ['what is wrong is also reported as missing', 'Validator', '!alreadyReported', 'true'],
  ['a personal course must say as much', 'Validator', 'forPublication && result.isIdentified', 'result.isIdentified'],
  [
    'a file that was not read seems to lack its license', 'Validator',
    'forPublication && result.isIdentified',
    'forPublication',
  ],
  ['the contents of a file that was not read seem not to exist', 'Validator', '!result.isWhole', 'false'],
  [
    'an item seems to have no exercises when a file was not read', 'Validator',
    '!isSomeItemUnknown && result.isWhole',
    '!isSomeItemUnknown',
  ],
  [
    'a grader seems to be missing when the main file was not read', 'Validator',
    'result.isIdentified && result.findings.none { it.place.path.firstOrNull() in listOf("rules", "sections") }',
    'result.findings.none { it.place.path.firstOrNull() in listOf("rules", "sections") }',
  ],
  ['an image needs no description', 'Validator', 'one.description.isNullOrBlank()', 'false'],
  ['a recording needs a description', 'Validator', 'isImage(one.file)', 'true'],
  ['an image can be missing', 'Validator', 'result.mediaFiles?.contains(one.file) == false', 'false'],
  ['it does not say that the folder is not part of the name', 'Validator', 'inside in mediaFiles', 'false'],
  ['the images of readings are not checked', 'Validator', 'checkMedia(reading.media, place)', 'Unit'],
  [
    'the images of introductions are not checked', 'Validator',
    'checkMedia(item.introduction?.media, place + "introduction")',
    'Unit',
  ],
  ['the images of exercises are not checked', 'Validator', 'checkMedia(exercise.media, place)', 'Unit'],
  ['the images of questions are not checked', 'Validator', 'checkMedia(question.media, own)', 'Unit'],
  ['exercises can be repeated', 'Validator', 'ById("exercises", course.exercises) { it.id }.reportRepeated()', 'Unit'],
  ['changes can be repeated', 'Validator', 'ById("changes", changes) { it.id }.reportRepeated()', 'Unit'],
  [
    'mock exams can be repeated', 'Validator',
    'ById("mockExams", course.mockExams.orEmpty()) { it.id }.reportRepeated()',
    'Unit',
  ],
  ['sections can be repeated', 'Validator', 'sections.reportRepeated()', 'Unit'],
  ['readings can be repeated', 'Validator', 'readings.reportRepeated()', 'Unit'],
  ['items can be repeated', 'Validator', 'items.reportRepeated()', 'Unit'],
  [
    'a repeated element that is also broken is not seen', 'Validator',
    'wellFormed + broken.map { it.text("id") to it.place }',
    'wellFormed',
  ],
  ['what is broken is also reported as missing', 'Validator', 'id in brokenIds', 'false'],
  [
    'what has no known identifier is also reported as missing', 'Validator',
    'broken.any { it.text("id") == null }',
    'false',
  ],
  [
    'the section of a mock exam need not exist', 'Validator',
    'mustExist(sections, part.section, result.place("mockExams", n) + listOf("from", m, "section"))',
    'Unit',
  ],
  ['the parent of a section need not exist', 'Validator', 'mustExist(sections, section.parent, place)', 'Unit'],
  ['a section can be contained in itself', 'Validator', 'section.id in tree.insideThemselves', 'false'],
  ['a section inside one that is contained in itself is too', 'Validator', 'path.dropWhile { it != next.id }', 'path'],
  [
    'the section of a reading need not exist', 'Validator',
    'mustExist(sections, reading.section, place + "section")',
    'Unit',
  ],
  ['passages can be repeated', 'Validator', '!own.add(passage.id)', '!own.add(passage.id) && false'],
  ['a notice can name any passage', 'Validator', 'id !in own', 'false'],
  [
    'the section of an item need not exist', 'Validator',
    'mustExist(sections, item.section, place + "section")',
    'Unit',
  ],
  [
    'the other sections of an item need not exist', 'Validator',
    'mustAllExist(sections, item.alsoIn, place + "alsoIn")',
    'Unit',
  ],
  [
    'the reading of an item need not exist', 'Validator',
    'mustExist(readings, item.reading, place + "reading")',
    'Unit',
  ],
  [
    'the items that replace another need not exist', 'Validator',
    'mustAllExist(items, item.replacedBy, place + "replacedBy")',
    'Unit',
  ],
  ['a retired item must meet the same demands', 'Validator', 'if (item.retired == true) return@forEachIndexed', 'Unit'],
  ['an item can name any passage', 'Validator', 'passages?.containsKey(id) != true', 'false'],
  ['an item can name a passage and no reading', 'Validator', 'item.reading == null', 'false'],
  [
    'an item needs no exercises', 'Validator',
    'item.id !in asked && !isSomeItemUnknown && result.isWhole',
    'false',
  ],
  ['a retired exercise counts as one in use', 'Validator', 'it.retired != true', 'true'],
  [
    'an item whose exercise is broken seems to have none', 'Validator',
    'result.broken["exercises"].orEmpty().map { it.text("item") }',
    'emptyList<String?>()',
  ],
  ['the item of an exercise need not exist', 'Validator', 'mustExist(items, exercise.item, place + "item")', 'Unit'],
  [
    'the reading of an exercise need not exist', 'Validator',
    'mustExist(readings, ownReading, place + "reading")',
    'Unit',
  ],
  [
    'an exercise can go after any passage', 'Validator',
    'readings[reading]?.byPassage?.containsKey(passage) != true',
    'false',
  ],
  ['a retired exercise cannot go after a passage that was removed', 'Validator', 'exercise.retired != true', 'true'],
  ['a set goes after the passages of its item', 'Validator', 'ownReading ?: item?.reading', 'item?.reading'],
  [
    'the questions of a set are not checked', 'Validator',
    'checkQuestion(question.task, question.citations, item, own)',
    'Unit',
  ],
  ['a sentence needs no grader', 'Validator', 'task.answerKind == AnswerKind.SENTENCE', 'false'],
  ['a dictation needs no grader', 'Validator', 'task.answerKind == AnswerKind.DICTATION', 'false'],
  [
    'a grader seems to be missing when the rules are broken', 'Validator',
    'isGradedByLanguage(task) && areRulesKnown',
    'isGradedByLanguage(task)',
  ],
  [
    'an exercise can lack the citation that is required', 'Validator',
    'report(ProblemKind.NO_CITATION, place, "It has no citation, and the rules require one")',
    'Unit',
  ],
  [
    'the citation of a set is asked of the set', 'Validator',
    'mustHaveCitation(question.citations, place + listOf("questions", m))',
    'mustHaveCitation(exercise.citations, place)',
  ],
  [
    'a citation is asked of an exercise whose item is not known', 'Validator',
    'item == null || !areRulesKnown',
    '!areRulesKnown',
  ],
  [
    'an exercise whose item is not known seems to go after nothing', 'Validator',
    'item != null || ownReading != null',
    'true',
  ],
  [
    'the rules of a section do not reach those inside it', 'Validator',
    'if (found == null) next = byId[next.parent]',
    'next = null',
  ],
  ['the rules of a section are forgotten after the first time', 'Validator', 'known[it.id]?.value', 'null'],
  ['the rules of a section do not count', 'Validator', 'byId[section]', 'null'],
  [
    'something can point to a citation that is not there', 'Validator',
    'position !in citations.orEmpty().indices',
    'false',
  ],
  [
    'the citations of options are not checked', 'Validator',
    '"options" to options.map { it.citation }',
    '"options" to emptyList<Int?>()',
  ],
  [
    'the citations of confusable values are not checked', 'Validator',
    '"confusables" to confusables.orEmpty().map { it.citation }',
    '"confusables" to emptyList<Int?>()',
  ],
  [
    'the citations of pairs are not checked', 'Validator',
    '"pairs" to pairs.orEmpty().map { it.citation }',
    '"pairs" to emptyList<Int?>()',
  ],
  [
    'the citations of entries are not checked', 'Validator',
    '"entries" to entries.orEmpty().map { it.citation }',
    '"entries" to emptyList<Int?>()',
  ],
  [
    'the citations of steps are not checked', 'Validator',
    '"steps" to steps.map { it.citation }',
    '"steps" to emptyList<Int?>()',
  ],
  [
    'a reading that does not exist can be cited', 'Validator',
    'report(ProblemKind.NO_SUCH_PASSAGE, place + "reading", "There is no reading \\"${citation.reading}\\"")',
    'Unit',
  ],
  [
    'a passage that does not exist can be cited', 'Validator',
    'report(ProblemKind.NO_SUCH_PASSAGE, place + "passage", "The reading \\"${citation.reading}\\" has no ' +
      'passage \\"${citation.passage}\\"")',
    'Unit',
  ],
  [
    'a broken reading is also reported as missing when cited', 'Validator',
    'reading == null && readings.mayExist(citation.reading)',
    'false',
  ],
  ['a citation need not be in its passage', 'Validator', 'citation.text !in text', 'false'],
  ['it does not say that only a capital letter is different', 'Validator', 'if (hasTheWords)', 'if (false)'],
  ['any word can be a keyword', 'Validator', 'keyword !in citation.text', 'false'],
  ['a keyword can be empty', 'Validator', 'keyword.isBlank()', 'false'],
  ['an empty citation is enough', 'Validator', 'citation.text.isBlank()', 'false'],
  [
    'a citation is misquoted if a change is not understood', 'Validator',
    'isOfAnEarlierVersion && !areChangesKnown',
    'false',
  ],
  [
    'two readings with the same identifier are looked into', 'Validator',
    'all.filter { idOf(it) !in repeatedIds }',
    'all',
  ],
  [
    'with two equal sections the rules are known', 'Validator',
    'course.sections.orEmpty().map { it.id }.repeated().isEmpty()',
    'true',
  ],
  ['a citation is asked for when the rules are broken', 'Validator', 'item == null || !areRulesKnown', 'item == null'],
  ['the wrong words can be empty', 'Validator', 'task.wrongWords.isBlank()', 'false'],
  ['the changed word can be empty', 'Validator', 'task.wrongWord.isBlank()', 'false'],
  ['old citations are looked up in the current text', 'Validator', 'earlierText(citation, reading)', 'null'],
  [
    'old citations are looked up in the first change of the list', 'Validator',
    'compareBy<Change>({ it.version }, { it.since })', 'compareBy<Change>({ 0 })',
  ],
  [
    'with the same version, the first change of the list is the older', 'Validator',
    'compareBy<Change>({ it.version }, { it.since })', 'compareBy<Change>({ it.version })',
  ],
  [
    'of two changes that nothing tells apart, only one is read', 'Validator',
    'citation.text in it.text', 'false',
  ],
  ['old citations are looked up in earlier changes too', 'Validator', 'it.until > version', 'true'],
  ['a change without a version is not mentioned', 'Validator', 'hasUndatedChange(citation)', 'false'],
  ['a choice need not say which option is correct', 'Validator', 'correct.isEmpty()', 'false'],
  ['the correct option can be missing', 'Validator', 'position !in task.options.indices', 'false'],
  ['a correct option can be there twice', 'Validator', 'correct.repeated().isNotEmpty()', 'false'],
  [
    'a choice can have correct and correctOptions', 'Validator',
    'task.correct != null && task.correctOptions != null',
    'false',
  ],
  ['there can be a single option', 'Validator', 'task.options.size == 1', 'false'],
  [
    'two options can be the same', 'Validator',
    'task.options.map { WrittenText(it.text).look }.repeated()',
    'emptyList<Int>()',
  ],
  [
    'nothing has to be wrong in a false statement', 'Validator',
    'task.wrongWords != null && task.wrongWords == task.correctWords',
    'false',
  ],
  ['the changed word can be the original one', 'Validator', 'task.wrongWord == task.correctWord', 'false'],
  ['the wrong words need not be in the statement', 'Validator', 'task.wrongWords !in task.statement', 'false'],
  [
    'a true statement can have wrong words', 'Validator',
    'task.isTrue && (task.wrongWords != null || task.correctWords != null)',
    'false',
  ],
  [
    'the correct words of a true statement are not seen', 'Validator',
    '(task.wrongWords != null || task.correctWords != null)',
    '(task.wrongWords != null)',
  ],
  ['a short answer needs no answers', 'Validator', 'task.answers.isEmpty()', 'false'],
  ['an answer can be empty', 'Validator', 'task.answers.any(::isNothing)', 'false'],
  ['a gap can accept an empty answer', 'Validator', 'accepted.any(::isNothing)', 'false'],
  [
    'there can be options for gaps that do not exist', 'Validator',
    'task.gapOptions.orEmpty().size > task.gaps.size',
    'false',
  ],
  [
    'a match can have both forms', 'Validator',
    'task.pairs != null && (task.categories != null || task.entries != null)',
    'false',
  ],
  [
    'the changed word can be a part of another', 'Validator',
    'placesOf(task.wrongWord, task.text).take(2).count()',
    '1',
  ],
  [
    'the changed word can be twice in the text', 'Validator',
    'placesOf(task.wrongWord, task.text).take(2).count()',
    'placesOf(task.wrongWord, task.text).take(1).count()',
  ],
  ['an exercise can have any number of parts', 'Validator', 'count > MOST_PARTS', 'false'],
  ['a thousand parts are too many', 'Validator', 'count > MOST_PARTS', 'count >= MOST_PARTS'],
  ['the right of a pair can be empty', 'Validator', 'isNothing(pair.right)', 'false'],
  ['two categories can have the same name', 'Validator', 'task.categories.repeated()', 'emptyList<Int>()'],
  ['a category can have no name', 'Validator', 'isNothing(category)', 'false'],
  ['parts that moved are not mentioned', 'PublishedComparison', 'displaced.isEmpty()', 'true'],
  [
    'a retired exercise can have moved parts', 'PublishedComparison',
    'one.retired != true && partsOf(one.task).isNotEmpty()',
    'partsOf(one.task).isNotEmpty()',
  ],
  [
    'a new part in its place has moved', 'PublishedComparison',
    'part != now.getOrNull(n) && part in still',
    'part != now.getOrNull(n)',
  ],
  ['parts that stay have moved', 'PublishedComparison', 'part != now.getOrNull(n) && part in still', 'part in still'],
  [
    'only whole exercises have parts', 'PublishedComparison',
    'task.questions.associateByText({ it.id }) { partsOf(it.task)[""].orEmpty() }.filterValues { it.isNotEmpty() }',
    'emptyMap<String, List<String>>()',
  ],
  ['the capital letter of a part matters', 'PublishedComparison', 'plain(it.left)', 'it.left'],
  ['the parts of another course have moved', 'PublishedComparison', 'published.id != now.id', 'false'],
  ['the changed word can be missing', 'Validator', 'task.wrongWord !in task.text', 'false'],
  ['a match needs no pairs', 'Validator', 'task.pairs.isEmpty()', 'false'],
  [
    'a match needs nothing', 'Validator',
    'wrong("pairs", "It needs \\"pairs\\", or \\"categories\\" with their \\"entries\\"")',
    'Unit',
  ],
  ['an entry can go in any category', 'Validator', 'entry.category !in task.categories.indices', 'false'],
  ['a single step can be put in order', 'Validator', 'task.steps.size == 1', 'false'],
  ['self-assessed needs no answer', 'Validator', 'task.answer.isNullOrBlank() && citations.isNullOrEmpty()', 'false'],
  [
    'an empty answer is never enough', 'Validator',
    'task.answer.isNullOrBlank() && citations.isNullOrEmpty()',
    'task.answer?.isBlank() ?: citations.isNullOrEmpty()',
  ],
  ['the pass mark can be any number', 'Validator', 'task.passMark !in 1..count', 'false'],
  ['the near pass mark can be greater', 'Validator', '(task.nearPassMark ?: 0) > task.passMark', 'false'],
  [
    'the questions of a set can be repeated', 'Validator',
    'report(ProblemKind.REPEATED_ID, place + listOf("questions", n, "id"), "Two questions of this set have ' +
      'the same identifier")',
    'Unit',
  ],
  ['a gap can lack its mark', 'Validator', '"${n + 1}" !in marked', 'false'],
  ['a mark can lack its gap', 'Validator', 'mark - 1 !in task.gaps.indices', 'false'],
  [
    'the options of a gap need not include its answer', 'Validator',
    'accepted.none { it in options.getOrNull(n).orEmpty() }',
    'false',
  ],
  [
    'the reading of a change need not exist', 'Validator',
    'mustExist(readings, change.reading, place + "reading")',
    'Unit',
  ],
  ['a change can belong to a version that is not out', 'Validator', 'change.since > course.version', 'false'],
  ['a revision does not need the version of the course', 'Validator',
    'isWithoutVersion && change.kind == ChangeKind.REVISION', 'false'],
  ['a correction needs the version of the course too', 'Validator',
    'isWithoutVersion && change.kind == ChangeKind.REVISION', 'isWithoutVersion'],
  ['a version that is wrong is also missing', 'Validator',
    'isWithoutVersion && change.kind == ChangeKind.REVISION', 'change.kind == ChangeKind.REVISION'],
  [
    'the sections of an activity need not exist', 'Validator',
    'mustAllExist(sections, activity.from, result.place("activities", n) + "from")',
    'Unit',
  ],
  ['activities can be repeated', 'Validator', 'activities.reportRepeated()', 'Unit'],
  ['any activity can be overridden', 'Validator', 'mustExist(activities, id, own)', 'Unit'],
  [
    'the sections of an override need not exist', 'Validator',
    'mustAllExist(sections, override.from, own + "from")',
    'Unit',
  ],
  ['the reviews can be left out of the plan', 'Validator', 'activity.action == Action.REVIEW', 'false'],
  ['the reviews can be left out in a phase', 'Validator', 'isChanged && action == Action.REVIEW', 'false'],
  ['a phase repeats what was already wrong', 'Validator', 'isChanged && action == Action.REVIEW',
    'action == Action.REVIEW'],
  ['a phase cannot change what there is anyway', 'Validator', 'if (usual == null) mustExist(activities, id, own)',
    'mustExist(activities, id, own)'],
  ['a phase can leave out the reviews that there are anyway', 'Validator', '(usual ?: activities[id])?.action',
    'activities[id]?.action'],
  ['there is always something called learn', 'Course', 'it.action == one.action || it.id == one.id', 'it.id == one.id'],
  ['the name of the usual activities cannot be used', 'Course', 'it.action == one.action || it.id == one.id',
    'it.action == one.action'],
  ['a phase does not know what the activity was', 'Validator', 'override.action ?: (usual ?: activities[id])?.action',
    'override.action'],
  ['a phase does not know how many times there were', 'Validator', 'override.perWeek ?: activities[id]?.perWeek',
    'override.perWeek'],
  // Compared with what was published
  ['something that is not known to be a course is compared', 'PublishedComparison', '!result.isIdentified', 'false'],
  ['another course is compared', 'PublishedComparison', 'now.id != before.id', 'false'],
  ['anything can disappear', 'PublishedComparison', 'id !in present', 'false'],
  ['any row can disappear', 'PublishedComparison', 'it !in present', 'false'],
  [
    'what is broken seems to be gone', 'PublishedComparison',
    'result.broken[list].orEmpty().map { it.text("id") }',
    'emptyList<String?>()',
  ],
  ['what has no known identifier seems to be gone', 'PublishedComparison', '.takeIf { null !in it }', ''],
  [
    'an activity can disappear', 'PublishedComparison',
    'mustRemain("activities", before.studyPlan?.activities, now.studyPlan?.activities, whyDone) { it.id }',
    'Unit',
  ],
  [
    'a question can disappear', 'PublishedComparison',
    'questions[exercise.id].orEmpty().filter { it !in kept }',
    'emptyList<String>()',
  ],
  ['an exercise can ask about another item', 'PublishedComparison', 'old.item != exercise.item', 'false'],
  [
    'an identifier can be used for another question', 'PublishedComparison',
    'published.isAnotherQuestion(exercise)',
    'false',
  ],
  ['two questions can exchange their identifiers', 'PublishedComparison', 'published.formerIdOf(exercise)', 'null'],
  [
    'an exchange is not noticed if the prompt is the same', 'PublishedComparison',
    'everything.leftByAnother(now.key, exercise.item)',
    'null',
  ],
  ['a prompt without words is enough', 'PublishedComparison', 'now.prompt.isEmpty()', 'false'],
  [
    'an exchange is not noticed if the answers were changed too', 'PublishedComparison',
    'questions.leftByAnother(now.question, exercise.item)',
    'null',
  ],
  [
    'a prompt that several exercises share is enough', 'PublishedComparison',
    'questions.hasOneOwner(now.question)',
    'true',
  ],
  ['two exercises cannot ask the same', 'PublishedComparison', 'asksNow[id]?.let(what) == what(old)', 'false'],
  ['two exercises of an item cannot change places', 'PublishedComparison', 'itemOf(it) != item', 'true'],
  [
    'the first exercise that left is the only one that counts', 'PublishedComparison',
    'others.size < 2 && others.none { itemOf(it) == itemOf(id) }',
    'others.isEmpty()',
  ],
  [
    'a course that is not a sheet is treated as one', 'PublishedComparison',
    '!hasRows || now.prompt == before.prompt',
    'now.prompt == before.prompt',
  ],
  [
    'a question that has not changed can have moved', 'PublishedComparison',
    '!hasRows || now.prompt == before.prompt',
    '!hasRows',
  ],
  [
    'a question that moved without the rest of its row is not noticed', 'PublishedComparison',
    'prompts.hasOneOwner(now.prompt) || prompts.isTaken(before.prompt)',
    'false',
  ],
  [
    'a question that several rows had is not followed', 'PublishedComparison',
    'prompts.isTaken(before.prompt)',
    'false',
  ],
  ['any question that several rows had is followed', 'PublishedComparison', 'prompts.isTaken(before.prompt)', 'true'],
  ['any two texts are alike', 'PublishedComparison', 'editDistance(one, other) <= typos', 'true'],
  [
    'a typo in a long word makes another question', 'PublishedComparison',
    'areAlike(before, after, leastTypos = 0)',
    'false',
  ],
  [
    'a typo in each of two short words makes another question', 'PublishedComparison',
    'areAlike(before, after, leastTypos = 1)',
    'false',
  ],
  [
    'one short word that is alike is enough', 'PublishedComparison',
    'areAlike(before, after, leastTypos = 0)',
    'areAlike(before, after, leastTypos = 1)',
  ],
  ['words of two letters are alike', 'PublishedComparison', 'shortest >= SHORTEST_WITH_TYPOS', 'true'],
  ['a row is told to take the identifier of another', 'PublishedComparison', 'it.item !in publishedIds', 'true'],
  ['answers that moved are not mentioned', 'PublishedComparison', 'moved.isEmpty()', 'true'],
  [
    'an answer that moves with its question has moved', 'PublishedComparison',
    'exercise.retired != true && before[exercise.id]?.let { plain(it.prompt) } == plain(exercise.prompt)',
    'true',
  ],
  [
    'an answer that several rows had can have moved', 'PublishedComparison',
    'ownerOf[answer]?.singleOrNull()',
    'old.entries.firstOrNull { it.value == answer }?.key',
  ],
  ['an answer that another row still has has moved', 'PublishedComparison', 'new[owner] != answer', 'true'],
  [
    'the first answer is not followed on its own', 'PublishedComparison',
    'listOf(::wholeAnswer, ::firstAnswer)',
    'listOf(::wholeAnswer)',
  ],
  [
    'only the first answer is followed', 'PublishedComparison',
    'listOf(::wholeAnswer, ::firstAnswer)',
    'listOf(::firstAnswer)',
  ],
  [
    'the first answer is not told apart from the others', 'PublishedComparison',
    '.substringBefore(BETWEEN_ANSWERS)',
    '',
  ],
  [
    'another image does not make another question', 'PublishedComparison',
    'exercise.media.orEmpty().map { it.file }',
    'emptyList()',
  ],
  [
    'another column does not make another question', 'PublishedComparison',
    'if (hasRows) course.items.associateByText { it.id } else emptyMap()',
    'emptyMap<String, Item>()',
  ],
  ['a question with another identifier is not found', 'PublishedComparison', 'idNow != null', 'false'],
  [
    'it tells to add the identifiers that are already there', 'PublishedComparison',
    'result.earlyWarnings.any { it.kind == WarningKind.NO_IDENTIFIER }',
    'true',
  ],
  [
    'it does not tell to add the identifiers', 'PublishedComparison',
    'result.earlyWarnings.any { it.kind == WarningKind.NO_IDENTIFIER }',
    'false',
  ],
  ['a retired exercise cannot change', 'PublishedComparison', 'exercise.retired == true', 'false'],
  [
    'another question is enough to be another exercise', 'PublishedComparison',
    'listOf(questions, answers)',
    'listOf(questions)',
  ],
  [
    'another answer is enough to be another exercise', 'PublishedComparison',
    'listOf(questions, answers)',
    'listOf(answers)',
  ],
  ['a change can be about nothing', 'PublishedComparison', 'passage.id !in old && passage.id !in new', 'false'],
  [
    'a change can be about a text that is the same', 'PublishedComparison',
    'old[passage.id] == new[passage.id]',
    'false',
  ],
  [
    'a change that is not understood seems to be missing', 'PublishedComparison',
    '!result.isWhole || !result.broken["changes"].isNullOrEmpty()',
    'false',
  ],
  ['a sheet must keep the sections that it had', 'PublishedComparison', 'if (hasListsOfItsOwn)', 'if (true)'],
  ['a text can change without saying so', 'PublishedComparison', 'reading.passages[index].text == old.text', 'true'],
  [
    'recording the change is not enough', 'PublishedComparison',
    'keyOf(reading.id, old.id, old.text) in recorded',
    'false',
  ],
  [
    'a change can be recorded for another reading', 'PublishedComparison',
    'keyOf(reading.id, old.id, old.text) in recorded',
    'recorded.any { it.endsWith(keyOf(old.id, old.text)) }',
  ],
  [
    'a change can record another text', 'PublishedComparison',
    'keyOf(reading.id, old.id, old.text) in recorded',
    'recorded.any { it.startsWith(keyOf(reading.id, old.id)) }',
  ],
  ['an old change can record a new one', 'PublishedComparison', 'change.since > published.version', 'true'],
  ['a published change can be edited', 'PublishedComparison', 'old != change', 'false'],
  ['a new change can belong to an old version', 'PublishedComparison', '!isLater(change, before)', 'false'],
  [
    'a quotation that changed on its own is not mentioned', 'PublishedComparison',
    'isTheRestTheSame && citations != published',
    'false',
  ],
  [
    'an item that does not come from a revised passage is not mentioned', 'PublishedComparison',
    '!comesFromIt',
    'false',
  ],
  [
    'a quotation that is the answer is read again', 'PublishedComparison',
    'task is Task.SelfAssessed && task.answer == null',
    'false',
  ],
  [
    'an item with an empty list of passages comes from none', 'PublishedComparison',
    'item.comesFromTheWholeReading', 'item.passages == null',
  ],
  ['a correction is taken for a revision', 'PublishedComparison', 'it.kind == ChangeKind.REVISION', 'true'],
  ['the version can go back', 'PublishedComparison', 'new < old', 'false'],
  ['the version can be removed', 'PublishedComparison', 'isBroken("version")', 'true'],
  ['a version that is not understood seems to be removed', 'PublishedComparison', 'isBroken("version")', 'false'],
  ['something can change and not the version', 'PublishedComparison', 'now != before', 'false'],
  // Warnings
  ['items with one exercise are not mentioned', 'Warnings', 'byItem.getValue(it.value.id).size == 1', 'false'],
  ['retired exercises count', 'Warnings', 'exercise.retired != true', 'true'],
  ['retired items count', 'Warnings', 'items[exercise.item]?.retired != true', 'true'],
  ['what is generated counts as one', 'Warnings', 'it.value.task is Task.Generated', 'false'],
  [
    'a lesson with a fixed schedule is treated as an item', 'Warnings',
    'schedules[item.section] is Schedule.Steps',
    'false',
  ],
  ['different answers are not mentioned', 'Warnings', 'answers[n].none { it in other }', 'false'],
  ['they are pointed at even if they are almost all', 'Warnings', 'count * 2 > outOf', 'false'],
  ['what may be a mistake is not pointed at', 'Warnings', '!kind.isAccident && count * 2 > outOf', 'count * 2 > outOf'],
  ['a group does not keep items apart', 'Warnings', 'group != null && group == items[other.item]?.group', 'false'],
  [
    'a single word is recognized', 'Warnings',
    'it.size >= WORDS_TO_RECOGNIZE_IT && it.sumOf(String::length) >= LETTERS_TO_RECOGNIZE_IT',
    'true',
  ],
  [
    'several correct options are not looked at', 'Warnings',
    'correctOptions ?: listOfNotNull(correct)',
    'listOfNotNull(correct)',
  ],
  ['an answer that is visible elsewhere is not mentioned', 'Warnings', 'padded(answer) in text', 'false'],
  [
    'the end of a word is taken for a whole one', 'Warnings',
    'words.joinToString(" ", " ", " ")',
    'words.joinToString(" ")',
  ],
  ['a longer correct option is not mentioned', 'Warnings', 'isTelling(it.correct, it.others.max())', 'false'],
  ['a shorter correct option is not mentioned', 'Warnings', 'isTelling(it.others.min(), it.correct)', 'false'],
  ['questions with two options count', 'Warnings', 'task.options.size < 3', 'false'],
  [
    'a few questions are enough to say that the longest is correct', 'Warnings',
    'multipleChoice.size < QUESTIONS_TO_TELL',
    'false',
  ],
  [
    'chance is enough to say that the longest is correct', 'Warnings',
    'longest.size < byChance * TIMES_MORE_THAN_CHANCE',
    'false',
  ],
  ['four gaps are too many', 'Warnings', 'gaps > MOST_GAPS', 'gaps >= MOST_GAPS'],
  [
    'an item that waits to be mastered is not mentioned', 'Warnings',
    'byItem.getValue(it.value.id).all { one -> one.value.availableFrom != null }',
    'false',
  ],
  ['a mock exam can ask for more questions than there are', 'Validator', 'part.count > available', 'false'],
  ['a pass mark can be more than can be obtained', 'Validator', 'passMark > most', 'false'],
  ['a first option that is never correct is not mentioned', 'Warnings', 'byChance >= TOO_UNLIKELY', 'true'],
  [
    'an answer that is more than a number is not mentioned', 'Warnings',
    'rest.any { it.kind == PieceKind.WORD || isSignOfUnit(it) }',
    'false',
  ],
  [
    'options that only differ in a space are not mentioned', 'Warnings',
    'looks.map(::joinedToNumbers).repeated().isNotEmpty()',
    'false',
  ],
  ['a mistake that adds marks is not mentioned', 'Warnings', '(exam.marks?.wrong ?: 0.0) > 0', 'false'],
  ['an item without the section of its reading is not mentioned', 'Warnings', 'it.value.section == null', 'false'],
  ['a retired item has to have the section of its reading', 'Warnings',
    'item.retired != true && item.reading?.let { it in inSections } == true',
    'item.reading?.let { it in inSections } == true'],
  ['every item has to have a section', 'Warnings',
    'item.retired != true && item.reading?.let { it in inSections } == true', 'item.retired != true'],
  ['an activity called as another one is not mentioned', 'Warnings',
    'usualActions[id]?.let { it != action } == true', 'false'],
  ['a phase that changes what an activity does is not looked at', 'Warnings',
    'change.action?.let { Triple(id, it, result.place("phases", n) + listOf("overrides", id)) }', 'null'],
  [
    'something external has no limit in a mock exam', 'Validator',
    '1L',
    '(if (it is Task.External) NO_LIMIT else 1L)',
  ],
  ['two answers in one are not mentioned', 'Warnings', 'task.answers.any(::looksLikeTwo)', 'false'],
  [
    'the same question with different answers is not mentioned', 'Warnings',
    'one.answers.none { it in shared }',
    'false',
  ],
  [
    'the same question with different answers ignores accents', 'Warnings',
    'WrittenText(small).look',
    'plain(exercise.prompt)',
  ],
  [
    'a number that can be read in two ways is not mentioned', 'Warnings',
    'accepted.any { hasNumberInDoubt(it, how, unit) }',
    'false',
  ],
  ['a plug-in cannot say how to read a number', 'Warnings', '!hasPlugIn', 'true'],
  [
    'what is only exact is read as words', 'Warnings',
    'task.answerKind == null || task.answerKind == AnswerKind.WORD', 'true',
  ],
  ['gaps that are chosen are typed', 'Warnings', 'task.gapOptions.isNullOrEmpty()', 'true'],
  ['gaps with wrong words are typed', 'Warnings', 'task.distractors.isNullOrEmpty()', 'true'],
  [
    'the answers do not say how a number is read', 'Warnings',
    'writings.decimalSignIn(answers, areQuantities = how == ReadAs.NUMBERS) != null', 'false',
  ],
  [
    'a number that is listed in another way is still in doubt', 'Warnings',
    'others.none { other -> ".,".any { other.isSameAs(written, ReadAs.NUMBERS, unitText) { it } } }', 'true',
  ],
  [
    'the texts do not clear any doubt', 'Warnings',
    'it == null || number.hasDecimalsAfter(it) && number.endsInZero', 'true',
  ],
  [
    'a thousand that only the texts make one is not mentioned', 'Warnings',
    'number.hasDecimalsAfter(it) && number.endsInZero', 'false',
  ],
  ['decimals that do not end in zero are in doubt', 'Warnings', 'number.endsInZero', 'true'],
  ['a thousand against the texts is in doubt', 'Warnings', 'number.hasDecimalsAfter(usual)', 'true'],
  [
    'a course that does not write as its language is not mentioned', 'Warnings',
    'writings.signOfTexts.let { it != null && it != usual }', 'false',
  ],
  // Spreadsheets
  ['letters lost in many rows are not an error', 'Spreadsheet', 'isSavedWithoutLetters && row.hasLostLetters', 'false'],
  [
    'a row of question marks is taken for lost letters', 'Spreadsheet',
    'rows.count { it.hasLostLetters } >= ROWS_THAT_TELL',
    'true',
  ],
  ['an error of the spreadsheet program is not mentioned', 'Spreadsheet', 'cells.any(::isErrorOfTheProgram)', 'false'],
  [
    'a repeated question only asks for an identifier', 'Spreadsheet',
    '"Row $earlier has the same question, or one that differs only in accents, capital letters or punctuation. '
      + 'Say in the question what tells them apart, as in \\"bank (of a river)\\". If they ask for the same thing, '
      + 'remove one. If the difference is only an accent, give each one its own identifier, in a column called '
      + '\\"id\\""',
    '"Row $earlier has the same question. Give each one its own identifier, in a column called \\"id\\""',
  ],
  [
    'a lost identifier is taken for one', 'Spreadsheet',
    'row.identifier?.takeUnless(::isOnlyQuestionMarks)',
    'row.identifier',
  ],
  [
    'identifiers come from the row', 'Spreadsheet',
    'one(Column.QUESTION)?.let(::identifierFrom)?.ifEmpty { null }',
    'number.toString()',
  ],
  ['two rows can be the same question', 'Spreadsheet', 'earlier != row.number', 'false'],
  ['misspelled titles become a question', 'Spreadsheet', 'isUntitled && first.hasMisspelledTitles', 'false'],
  ['an extra column needs no name', 'Spreadsheet', '"" in extras', 'false'],
  ['two extra columns can have the same name', 'Spreadsheet', 'extras.toTextSet().size < extras.size', 'false'],
  ['a question can give an empty identifier', 'Spreadsheet', 'id.isEmpty()', 'false'],
  ['a name can give an empty identifier', 'Spreadsheet', 'findings.isEmpty() && courseId.isEmpty()', 'false'],
  ['a course can have no name', 'Spreadsheet', 'findings.isEmpty() && courseName.isBlank()', 'false'],
  [
    'a dash stays in the name of an extra column', 'Spreadsheet',
    ".trimStart(' ', ':', '.', '-', '_')",
    ".trimStart(' ', ':', '.')",
  ],
  [
    'the copy with identifiers is another course', 'Spreadsheet',
    'listOf("name" to courseName, "id" to courseId)',
    'emptyList<Pair<String, String>>()',
  ],
  ['missing identifiers are not mentioned', 'Spreadsheet', 'places.isEmpty()', 'true'],
  [
    'there can be cells without a column', 'Spreadsheet',
    'row.cells.drop(titles.size).any { it.isNotBlank() }',
    'false',
  ],
  ['a section needs no letters', 'Spreadsheet', '!canBeSection(written)', 'false'],
  [
    'a section can be as deep as one wants', 'Spreadsheet',
    'names.size in 1..DEEPEST_SECTION + 1',
    'names.isNotEmpty()',
  ],
  [
    'a section can be inside nineteen others at most', 'Spreadsheet',
    'names.size in 1..DEEPEST_SECTION + 1',
    'names.size in 1..DEEPEST_SECTION',
  ],
  ['a sheet that only has titles is correct', 'Spreadsheet', 'if (rows.isEmpty()) reportNoQuestions()', 'Unit'],
  ['titles below the first row are a question', 'Spreadsheet', 'rows.drop(1).find { it.hasBothTitles }', 'null'],
  ['the titles can be there twice', 'Spreadsheet', 'row.hasTitlesAgain', 'false'],
  ['a question about titles cannot have an identifier', 'Spreadsheet', 'it.isBlank() || columnFor(it) != null', 'true'],
  [
    'titles with an empty cell are a question', 'Spreadsheet',
    'it.isBlank() || columnFor(it) != null',
    'columnFor(it) != null',
  ],
  [
    'any title can have a number', 'Spreadsheet',
    'it.repeats && withoutNumber in it.titles',
    'withoutNumber in it.titles',
  ],
  ['no title can have a number', 'Spreadsheet', 'it.repeats && withoutNumber in it.titles', 'false'],
  ['a question with a number looks like a misspelled title', 'Spreadsheet', '!endsInNumber(said)', 'true'],
  [
    'a carriage return does not end a line', 'Spreadsheet',
    `character == '\\n' || character == '\\r'`,
    `character == '\\n'`,
  ],
  [
    'a heading is said to be a single column', 'Spreadsheet',
    'width == 1 && rows.any { row -> row.cells.drop(1).any { it.isNotBlank() } }',
    'false',
  ],
  [
    'a badly quoted cell hides the right separator', 'Spreadsheet',
    'candidates.filter { it.isPossible }',
    'emptyList()',
  ],
  [
    'what is inside the quotation marks can be the separator', 'Spreadsheet',
    'character == separator && !isQuoted',
    'character == separator',
  ],
  ['cells with several lines are not mentioned', 'Spreadsheet', 'longCells.isEmpty()', 'true'],
  [
    'titles that end in a colon are settings', 'Spreadsheet',
    'hasBothTitles || isTitleRow && settingName !in SETTINGS',
    'false',
  ],
  ['settings do not help to find the separator', 'Spreadsheet', 'table.rows.count { it.cells.size > 1 }', '0'],
  ['the fields of an exercise are not called like the columns', 'Spreadsheet', 'COLUMN_OF_FIELD[it] ?: it', 'it'],
  [
    'the section of every row needs no letters', 'Spreadsheet',
    'setting == "section" && !canBeSection(values.single())',
    'false',
  ],
  ['one title of two is taken for a row of titles', 'Spreadsheet', 'isHalfTitled && first.isTitleRow', 'false'],
  [
    'the copy with identifiers does not say its separator', 'Spreadsheet',
    'if (isSeparatorDeclared) "$SEPARATOR_LINE$separator\\r\\n" else ""',
    '""',
  ],
  [
    'the question can be missing', 'Spreadsheet',
    'report(ProblemKind.ROW, row.number, "The question is missing")',
    'Unit',
  ],
  ['an unknown column is skipped', 'Spreadsheet', 'column == null && !isLeftover', 'false'],
  ['a leftover column is reported', 'Spreadsheet', '!isLeftover', 'true'],
  ['an unknown setting is skipped', 'Spreadsheet', 'setting !in SETTINGS', 'false'],
  ['a setting can have two values', 'Spreadsheet', 'values.size > 1', 'false'],
  ['the version of a sheet can be anything', 'Spreadsheet', '!isDate(values.single(), yearIsEnough = false)', 'false'],
  [
    'the separator is the first one that appears', 'Spreadsheet',
    'rows.all { it.cells.size == rows.first().cells.size }',
    'true',
  ],
  ['the titles do not help to find the separator', 'Spreadsheet', 'it.cells.size > 1 && it.isTitleRow', 'false'],
  ['a sheet with problems gets identifiers', 'Spreadsheet', 'read().findings.isNotEmpty()', 'false'],
  ['a setting can be there twice', 'Spreadsheet', 'setting in settings', 'false'],
  [
    'a wrong type for every row is reported in every row', 'Spreadsheet',
    'setting == "type" && typeOf(values.single()) !in TYPES',
    'false',
  ],
  ['a question that ends in a colon is a setting', 'Spreadsheet', 'if (areSettings)', 'if (true)'],
  ['two separators can fit equally well', 'Spreadsheet', 'regular.isNotEmpty() && possible.size > 1', 'false'],
  [
    'empty cells count as columns', 'Spreadsheet',
    'first.cells.indexOfLast { it.isNotBlank() } + 1',
    'first.cells.size',
  ],
  ['a row with a problem seems to be gone', 'Spreadsheet', 'items.size == before', 'false'],
  ['a repeated identifier is said to be a repeated question', 'Spreadsheet', 'isGiven || id in givenIds', 'isGiven'],
  ['a sheet without an identifier is not mentioned', 'Spreadsheet', '"id" in settings', 'true'],
  ['й is и', 'Words', 'LETTERS_IN_TWO_PIECES["$letter$accent"]', 'null'],
  ['apostrophes split a word', 'Words', 'character in NOT_WRITTEN', 'false'],
  ['the periods of an abbreviation split it', 'Words', 'isInsideAbbreviation(text, n)', 'false'],
  ['a period before a number is not written', 'Words', '!after.isDigit', 'true'],
  ['a comma splits a number', 'Words', 'isInsideNumber(text, n)', 'false'],
  ['decimals are thousands', 'Words', 'groups.drop(1).all { it.length == 3 }', 'true'],
  ['a number that starts with zero has thousands', 'Words', `groups.first().first() != '0'`, 'true'],
  ['a number of four digits has thousands after it', 'Words', 'groups.first().length in 1..3', 'true'],
  ['signs do not count', 'Words', 'add(character.toString())', 'Unit'],
  ['a minus sign is a hyphen', 'Words', 'isMinus(text, n)', 'false'],
  ['a hyphen is a minus sign', 'Words', 'isBoundary(before) && before !in DASHES', 'before !in DASHES'],
  ['the second of two dashes is a minus sign', 'Words', 'before !in DASHES', 'true'],
  ['a dash after a parenthesis is a minus sign', 'Words', 'before !in CLOSING', 'true'],
  ['bold type is a multiplication', 'Words', 'isTimes(text, n)', 'true'],
  [
    'an asterisk that touches one side is a multiplication', 'Words',
    'left.isWhitespace() && right.isWhitespace()',
    'true',
  ],
  ['an asterisk after a punctuation mark is a multiplication', 'Words', '!isBoundary(left) || left in ")]"', 'true'],
  [
    'an asterisk before a punctuation mark is a multiplication', 'Words',
    '!isBoundary(right) || right in "([" || right in DASHES',
    'true',
  ],
  ['wide letters are other letters', 'Words', 'character in WIDE', 'false'],
  ['invisible characters count', 'Words', 'isInvisible(character, low)', 'false'],
  ['half of the invisible characters count', 'Words', 'it.isLowSurrogate()', 'false'],
  [
    'a sign with a stroke is the same without it', 'Words',
    'if (character == LONG_STROKE) CROSSED_SIGNS[result.lastOrNull()] else null',
    'null',
  ],
  ['an identifier can end in half a character', 'Words', 'start.last().isHighSurrogate()', 'false'],
  ['accents change the identifier', 'Words', 'WITHOUT_ACCENT[letter] ?: letter', 'letter'],
  ['a letter that becomes two in lowercase keeps its accent', 'Words', 'letter !in LOOSE_ACCENTS', 'true'],
  ['capital letters change the identifier', 'Words', 'character.toLowercase()', 'character.toString()'],
  ['two long questions that start the same are one', 'Words', 'checksum(whole)', '"0"'],
  ['a sentence in Chinese is a single word', 'Words', 'word.any(::isWithoutSpaces)', 'false'],
  ['doubled quotation marks are not undone', 'Table', `next == '"'`, 'false'],
  [
    'a quotation mark that is not closed is not reported', 'Table',
    'if (isQuoted) return stopAt(UNCLOSED_QUOTE)',
    'Unit',
  ],
  [
    'text after a closing quotation mark is accepted', 'Table',
    `end != null && end != separator && end != '\\n' && end != '\\r'`,
    'false',
  ],
  ['a space before a quotation mark counts', 'Table', `cell.all { it == ' ' }`, 'cell.isEmpty()'],
  ['a space after a quotation mark counts', 'Table', `text.getOrNull(n + 1) == ' ' && separator != ' '`, 'false'],
  ['every cell with several lines is suspicious', 'Table', 'lines > 1 && separator in cell', 'lines > 1'],
  ['every cell with the separator is suspicious', 'Table', 'lines > 1 && separator in cell', 'separator in cell'],
  // What an exercise says of an answer
  [
    'what is not asked for can be asked for', 'Validator',
    'wrong(listOf("validButNotAsked", n), "It is also one of the \\"answers\\", so it is what is asked for")',
    'Unit',
  ],
  ['what is easily confused can be right', 'Validator', 'other.value in right', 'false'],
  [
    'what is easily confused can be another right answer', 'Validator',
    'right.add(task.validButNotAsked.orEmpty())',
    'Unit',
  ],
  [
    'what comes close can be right', 'Validator',
    'wrong(listOf("nearMisses", n), "It is almost right in every gap, and one of them accepts it as right")',
    'Unit',
  ],
  ['a wrong word can be right', 'Validator', 'WrittenText(other).look in exactly', 'false'],
  ['what is not asked for can be empty', 'Validator', 'wrong(listOf("validButNotAsked", n), EMPTY)', 'Unit'],
  ['what is easily confused can be empty', 'Validator', 'wrong(listOf("confusables", n, "value"), EMPTY)', 'Unit'],
  ['what comes close can be empty', 'Validator', 'wrong(listOf("nearMisses", n), EMPTY)', 'Unit'],
  ['the language does not decide in a sentence', 'Validator', 'if (isGradedByLanguage(task)) return', 'Unit'],
  ['numbers are compared as words', 'Validator', 'AnswerKind.NUMBER', 'AnswerKind.WORD'],
  ['exact answers are compared as words', 'Validator', 'ReadAs.EXACTLY', 'ReadAs.WORDS'],
  [
    'the answers do not say how decimals are written', 'Validator',
    'writings.decimalSignIn(answers, areQuantities = how == ReadAs.NUMBERS)',
    'null',
  ],
  ['Windows-1252 is read as if it were Latin-1', 'TextDecoder', 'FROM_80_TO_9F[code - 0x80]', 'code.toChar()'],
  ['what is not a text is read as one', 'TextDecoder', 'code in UNDEFINED', 'false'],

  // What is compared
  [
    'a bracket does not make a formula', 'WrittenText', 'startsWithFunction() || hasBracketOfFormula()',
    'startsWithFunction()',
  ],
  ['a word with hyphens has subtractions', 'WrittenText', 'isInWord[before] || isInWord[after]', 'false'],
  ['a unit needs its own signs', 'WrittenText', 'typedInUnit(it)', 'it'],
  ['a typed unit has no more pieces', 'WrittenText', '3 * unit.numbers.size + 4', 'unit.numbers.size + 4'],
  [
    'a sharp and a flat are only themselves', 'PieceReader', 'TYPED.getValue(character)',
    'if (character == \'♯\' || character == \'♭\') character.toString() else TYPED.getValue(character)',
  ],
  ['the product of two letters is not a space', 'PieceReader', 'way.areProductsSpaces && isProduct(text, n)', 'false'],
  [
    'a product leaves no brackets', 'PieceReader',
    'way.areProductsSpaces && pieces.lastIndex > start + 1', 'false',
  ],
  ['an x after a sign is one too', 'PieceReader', 'before != lastProduct', 'true'],
  ['an x that the author wrote is the sign too', 'WrittenText', 'true.takeUnless { isAccepted }', 'true'],
  ['a period is no way of typing a product', 'PieceReader', '"×*\\u00B7."', '"×*\\u00B7"'],
  ['a dot in a formula is no sign', 'PieceReader', 'isFormula && isBetweenFactors(text, n)', 'false'],
  ['a word after a sign is no factor', 'PieceReader', 'isLetter(text, after)', 'false'],
  ['a word before a sign is no factor', 'PieceReader', 'isLetter(text, before)', 'false'],
  ['a root is no factor', 'PieceReader', 'it != null && it in "√∛∜"', 'false'],
  [
    'a number is no factor of a product', 'PieceReader',
    'text.getOrNull(before).isDigit && text.getOrNull(after).isDigit',
    'text.getOrNull(before).isDigit || text.getOrNull(after).isDigit',
  ],
  ['both readings of a product are compared', 'WrittenText', '"*$it"', 'it'],
  ['Cyrillic letters are not Roman', 'Characters', 'ROMAN_NUMERAL.matches(latin)', 'false'],
  ['any Cyrillic word is Roman', 'Characters', 'ROMAN_NUMERAL.matches(latin)', 'true'],
  ['a single Cyrillic letter is Roman', 'Characters', 'word.length < 2', 'false'],
  ['a mass number stays raised', 'PieceReader', '!isJoined', 'false'],
  ['every raised number is a mass number', 'PieceReader', '!isJoined', 'true'],
  ['a mass number after ^ stays raised', 'PieceReader',
    'original.getOrNull(n + 1).isDigit && isMassNumber(n + 1, end, n - 1)', 'false'],
  [
    'a negative base does not need its brackets', 'PieceReader',
    'last == start + 1 && isExponent(characters.getOrNull(n + 1))', 'false',
  ],
  ['the charge of a long ion is a dash', 'PieceReader', 'isAfterCapital(n)', 'false'],
  ['what is taught writes its numbers as the explanations', 'WrittenNumber', 'usualDecimalSign(taught) == sign',
    'true'],
];

/** The modules, with their faults and the classes that test them. */
const EVERY_MODULE = [
  {
    name: 'course',
    faults: [...COURSE_FAULTS, ...TEXT_FAULTS],
    tests: ['ValidatorTest', 'CourseReaderTest', 'SpreadsheetTest', 'WrittenTextTest', 'PartsTest'],
  },
  {
    name: 'progress',
    faults: PROGRESS_FAULTS,
    tests: [
      'EventLineTest', 'ProgressFileTest', 'BackupsTest', 'SafeFileTest', 'RandomEventsTest', 'DocumentationTest',
      'HistorySnapshotTest', 'HistoryTest', 'HostileFileTest',
    ],
  },
  {
    name: 'memory',
    faults: MEMORY_FAULTS,
    tests: [
      'CalendarCasesTest', 'SyllabusTest', 'MemoryModelTest', 'ReviewCalendarTest', 'RehearsalTest',
      'RandomStudiesTest',
    ],
  },
  {
    name: 'grading',
    faults: GRADING_FAULTS,
    tests: ['GradingCasesTest', 'LanguageTest', 'AppealTest', 'RegradingTest', 'CourseWordsTest', 'RandomAnswersTest'],
  },
  {
    name: 'plan',
    faults: PLAN_FAULTS,
    tests: ['PaceCasesTest', 'RandomPaceTest', 'PlanCasesTest', 'PlannerTest', 'TargetOfferTest', 'RehearsalTest'],
  },
  {
    name: 'session',
    faults: SESSION_FAULTS,
    tests: [
      'DailySessionTest', 'ReopenTest', 'ExamTest', 'ExamDaysTest', 'ShufflingTest', 'RandomDevicesTest',
      'RandomSessionsTest',
    ],
  },
  {
    name: 'forecast',
    faults: FORECAST_FAULTS,
    tests: ['CalibrationTest', 'KeepsFailingTest', 'RandomHistoriesTest', 'ForecastTest'],
  },
  {
    name: 'simulator',
    faults: SIMULATOR_FAULTS,
    tests: ['LuckTest', 'TrueMemoryTest', 'ComparisonTest', 'EnginePlanTest', 'StudyTest', 'ProgramTest'],
  },
];
const isModule = EVERY_MODULE.some(({ name }) => name === ONLY);
const isChosen = (module, fault) => (isModule ? module === ONLY : fault.includes(ONLY));
const MODULES = EVERY_MODULE
  .map((one) => ({ ...one, faults: one.faults.filter(([fault]) => isChosen(one.name, fault)) }))
  .filter(({ faults }) => faults.length > 0);

const sourcesOf = (module, platform = 'common') => `${module}/src/${platform}Main/kotlin/retentiva/${module}`;
/** Where a file is. Nearly all of them are common to every platform. */
const pathOf = (module, file) => ['common', 'jvm'].map((platform) => `${sourcesOf(module, platform)}/${file}.kt`)
  .find((path) => existsSync(join(ROOT, path)));
const testsOf = (module) => `${module}/src/jvmTest/kotlin/retentiva/${module}`;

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
function broken({ name: module, faults }) {
  const files = {};
  const original = (file) => readFileSync(join(ROOT, pathOf(module, file)), 'utf8');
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

/** Leaves in `folder` a copy of the project with the faults inside. */
function prepare(folder) {
  const needed = [
    'settings.gradle.kts', 'build.gradle.kts', 'gradle.properties', 'gradlew', 'gradlew.bat', 'gradle', 'examples',
    'docs', 'README.md', 'validator/build.gradle.kts', 'textmap/build.gradle.kts', 'textmap/src',
    'course/build.gradle.kts', 'course/src',
    'progress/build.gradle.kts', 'progress/src', 'memory/build.gradle.kts', 'memory/src', 'grading/build.gradle.kts',
    'grading/src', 'plan/build.gradle.kts', 'plan/src', 'session/build.gradle.kts', 'session/src',
    'forecast/build.gradle.kts', 'forecast/src', 'simulator/build.gradle.kts', 'simulator/src',
    'library/build.gradle.kts',
  ];
  for (const one of needed) {
    cpSync(join(ROOT, one), join(folder, one), { recursive: true });
  }
  for (const module of MODULES) prepareModule(folder, module);
}

const unnoticedOf = (folder, { name }) => join(folder, `unnoticed-${name}.txt`);

function prepareModule(folder, module) {
  const { name } = module;
  const sources = join(folder, sourcesOf(name));
  for (const [file, text] of Object.entries(broken(module))) writeFileSync(join(folder, pathOf(name, file)), text);
  // Which one is switched on. With 0, none.
  writeFileSync(join(sources, 'Fault.kt'), `package retentiva.${name}\n\ninternal var fault = 0\n`);
  mkdirSync(join(folder, testsOf(name)), { recursive: true });
  for (let part = 0; part < PARTS; part++) {
    writeFileSync(join(folder, testsOf(name), `Mutation${part}Test.kt`), runner(module, part));
  }
  const script = join(folder, name, 'build.gradle.kts');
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

const folder = mkdtempSync(join(tmpdir(), 'mutate-'));
try {
  prepare(folder);
  const gradle = join(folder, process.platform === 'win32' ? 'gradlew.bat' : 'gradlew');
  const tasks = MODULES.map(({ name }) => `:${name}:jvmTest --tests "*.Mutation*Test"`).join(' ');
  const run = spawnSync(`"${gradle}" --offline --quiet ${tasks}`, { cwd: folder, shell: true, encoding: 'utf8' });
  if (run.status !== 0) throw new Error(`The copy did not work:\n${(run.stdout + run.stderr).slice(0, 3000)}`);
  const unnoticed = MODULES.map((module) => report(folder, module));
  process.exitCode = unnoticed.some((count) => count > 0) ? 1 : 0;
} finally {
  rmSync(folder, { recursive: true, force: true, maxRetries: 5, retryDelay: 500 });
}
