/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.validator

import retentiva.course.Course
import retentiva.course.ProblemKind
import retentiva.course.addIdentifiers
import retentiva.course.compareWithPublished
import retentiva.course.findWarnings
import retentiva.course.validate
import retentiva.course.writeCourse
import java.io.Console
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.PrintStream
import kotlin.system.exitProcess

private const val HELP = """Checks a course and reports every problem, with its location.

Usage: validate <file or folder> [options]

The course can be a JSON file, a folder with several JSON files, or a spreadsheet saved as CSV.
Use - to read from standard input.

Options:
  --personal            Check a course that will not be published. It needs no license, version or image descriptions
  --published <path>    Compare it with the version that is already published
  --no-warnings         Show only problems, not warnings
  --all                 Show every location for each warning, not just the first five
  --count               Show only how many problems of each kind there are, without quoting the course
  --write <file>        Save the course as JSON. Use - for standard output
  --add-ids <file>      Save a copy of the spreadsheet with an identifier for every question. Use - for standard output
  --help                Show this help

Exits with 0 if the course is correct, 1 if it has problems and 2 if the request could not be completed."""

internal const val CORRECT = 0
internal const val WITH_PROBLEMS = 1
internal const val NOT_READ = 2

fun main(args: Array<String>) {
    val native = System.getProperty("native.encoding")
    val ofOutput = System.getProperty("stdout.encoding")
    val ofErrors = System.getProperty("stderr.encoding")
    val isTerminal = isTerminal(System.console())
    // A console needs its own encoding. A file or another program gets UTF-8, which loses nothing.
    fun readable(stream: PrintStream, encoding: String?) =
        if (goesToConsole(encoding, ofOutput, native, isTerminal)) stream
        else PrintStream(stream, true, Charsets.UTF_8)
    exitProcess(run(args.toList(), System.`in`, readable(System.out, ofOutput), readable(System.err, ofErrors)))
}

/**
 * Whether a stream goes to a console, from what the system says. A console usually has an encoding that is not the
 * native one, as in Windows. Otherwise only Java can tell, and it looks at the input and the output, not at the errors.
 *
 * One case cannot be told apart: a console that uses the native encoding. There, errors that alone are sent to a file
 * are taken to be on the screen and stay in that encoding, and if only the input is redirected, the screen gets UTF-8.
 * Neither matters where the native encoding is UTF-8.
 */
internal fun goesToConsole(encoding: String?, ofOutput: String?, native: String?, isTerminal: Boolean): Boolean = when {
    encoding == null || native == null -> isTerminal
    encoding != native -> true
    // The output is in a console with an encoding of its own, and this stream does not have it: it is redirected.
    ofOutput != null && ofOutput != native -> false
    else -> isTerminal
}

/** Since Java 22 there can be a console without a terminal, and only a method that Java 21 lacks says so. */
private fun isTerminal(console: Console?): Boolean {
    if (console == null) return false
    return try {
        Console::class.java.getMethod("isTerminal").invoke(console) as Boolean
    } catch (_: NoSuchMethodException) {
        true
    }
}

/** What the program does, without leaving it, so that it can be tested. Returns the exit code. */
internal fun run(arguments: List<String>, input: InputStream, output: PrintStream, errors: PrintStream): Int = try {
    if (arguments.isEmpty() || arguments.any { it in listOf("--help", "-h", "/?") }) {
        output.println(HELP)
        if (arguments.isEmpty()) NOT_READ else CORRECT
    } else {
        validate(Request(arguments), input, output, errors)
    }
} catch (e: CannotStart) {
    errors.println(sentence(e.message.orEmpty()))
    NOT_READ
} catch (e: Throwable) {
    // The message of an exception may quote the course, and with `--count` nothing of it can be shown.
    errors.println("This is a bug in the program, not a problem with the course: ${e::class.simpleName}")
    e.stackTrace.take(LINES_OF_A_FAULT).forEach { errors.println("  $it") }
    NOT_READ
}

private const val LINES_OF_A_FAULT = 12

/** What was asked for. */
private class Request(arguments: List<String>) {
    val path: String
    private val options = mutableMapOf<String, String>()

    init {
        val paths = mutableListOf<String>()
        val pending = ArrayDeque(arguments)
        while (pending.isNotEmpty()) {
            when (val argument = pending.removeFirst()) {
                in ALONE -> options[argument] = ""
                in WITH_FILE -> options[argument] =
                    pending.removeFirstOrNull() ?: throw CannotStart("\"$argument\" needs a file name after it")
                else ->
                    if (argument.startsWith("--")) {
                        throw CannotStart("Unknown option \"$argument\". Use --help to see them all")
                    }
                    else paths += argument
            }
        }
        path = paths.singleOrNull() ?: throw CannotStart(
            if (paths.isEmpty()) "Which course? Give the name of a file or a folder"
            else "Only one course can be checked at a time. If its name has spaces, put it between quotation marks",
        )
    }

    operator fun contains(option: String) = option in options
    operator fun get(option: String): String? = options[option]

    private companion object {
        val ALONE = listOf("--personal", "--no-warnings", "--all", "--count")
        val WITH_FILE = listOf("--published", "--write", "--add-ids")
    }
}

private fun validate(request: Request, input: InputStream, output: PrintStream, errors: PrintStream): Int {
    val opened = open(request.path, input)
    val result = opened.result
    val published = request["--published"]?.let { openPublished(it, input) }
    val problems = validate(result, forPublication = "--personal" !in request) +
        published?.let { compareWithPublished(result, it) }.orEmpty()

    // If the course goes to the standard output, what is said about it goes elsewhere.
    val messages = if (DASH in listOf(request["--write"], request["--add-ids"])) errors else output
    val report = Report(messages)
    if (opened.remark != null) messages.println("${opened.remark}.")
    when (problems.size) {
        0 -> messages.println("The course is correct.")
        1 -> messages.println("There is 1 problem.")
        else -> messages.println("There are ${number(problems.size)} problems.")
    }
    if (problems.isNotEmpty()) if ("--count" in request) report.count(problems) else report.problems(problems)
    if (problems.any { it.kind == ProblemKind.NEEDED_TO_PUBLISH }) {
        messages.println("If you are not going to publish this course, use --personal.")
    }
    report.contents(result)
    if ("--no-warnings" !in request && result.course != null) {
        val warnings = findWarnings(result, published)
        report.warnings(warnings, onlyCount = "--count" in request, all = "--all" in request)
    }

    request["--add-ids"]?.let { target ->
        val spreadsheet = opened.spreadsheet ?: throw CannotStart("Only a spreadsheet can get identifiers")
        if (request.path == DASH) {
            throw CannotStart("--add-ids needs the name of the file, because identifiers depend on it")
        }
        val completed = addIdentifiers(spreadsheet, opened.name)
            ?: throw CannotStart("Fix the problems in the spreadsheet before adding identifiers")
        save(target, completed, output)
        if (target != DASH) messages.println("Saved with identifiers in \"$target\". From now on, use that file.")
    }
    request["--write"]?.let { target ->
        val course = result.course
            ?: throw CannotStart("Part of the course could not be understood. Fix its problems before saving it")
        save(target, writeCourse(course), output)
        if (target != DASH) messages.println("Saved in \"$target\".")
    }
    return if (problems.isEmpty()) CORRECT else WITH_PROBLEMS
}

private fun openPublished(path: String, input: InputStream): Course {
    if (path == DASH) throw CannotStart("The published version must be a file or a folder")
    return open(path, input).result.course
        ?: throw CannotStart("The published course, \"$path\", has problems. Check it on its own to see them")
}

/** Never over something that already exists: it could be the very spreadsheet that is being read. */
private fun save(target: String, text: String, output: PrintStream) {
    if (target == DASH) {
        output.print(text)
        output.flush()
        return
    }
    val file = File(target)
    if (file.exists()) throw CannotStart("\"$target\" already exists, and nothing is ever overwritten")
    try {
        file.writeText(text)
    } catch (_: IOException) {
        throw CannotStart("\"$target\" cannot be saved. Does its folder exist?")
    }
}
