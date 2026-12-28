/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import retentiva.course.Course
import retentiva.course.Rules
import retentiva.course.Schedule
import java.util.Locale
import kotlin.system.exitProcess

/*
 * Compares two ways of studying, with each memory and in several situations, and says which cases count.
 *
 *   ./gradlew :simulator:simulate
 *   ./gradlew :simulator:simulate --args="first=targetRetention:0.9 second=targetRetention:0.85 people=50"
 *
 *   first=, second=   The rules of each way, separated by commas: targetRetention:0.9, personalize:false,
 *                     balanceWorkload:false, schedule:1-2-4-8. What is not said is what the engine does by default.
 *                     Without them, the model at 90% and nothing else, and fixed steps. With engine, each day has the
 *                     plan of the engine, and not only what is due and fits. With introduced, items are like words
 *                     that are introduced on their own, and do not come from a reading: say it in both
 *   memory=           Only one: AS_THE_MODEL, WEAKER, STRONGER, ANOTHER_SHAPE or GOOD_AND_BAD_DAYS
 *   situation=        Only one: long, short, thousand or absent
 *   people=           How many in each case. 20 if nothing is said
 *
 * Any other plan of the day is code: to try one, write it and give it to `Way`, here or in a program of your own.
 */

private class Situation(val days: Int, val items: Int, val habits: Habits)

/** More items than anybody sees. */
private const val ENDLESS = 10_000

private val SITUATIONS = mapOf(
    "long" to Situation(300, ENDLESS, Habits()),
    "short" to Situation(200, 600, Habits(minutes = 10.0)),
    "thousand" to Situation(300, 1000, Habits()),
    "absent" to Situation(300, ENDLESS, Habits(missedDays = 1.0 / 3)),
)

fun main(args: Array<String>) {
    try {
        report(args.toList(), ::println)
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        exitProcess(2)
    }
}

internal fun report(arguments: List<String>, print: (String) -> Unit) {
    val asked = arguments.associate { it.substringBefore('=') to it.substringAfter('=', "") }
    val unknown = asked.keys - setOf("first", "second", "memory", "situation", "people")
    require(unknown.isEmpty()) { "Not understood: ${unknown.joinToString()}" }
    val first = asked["first"]?.let(::wayFrom) ?: ONLY_THE_MODEL
    val second = asked["second"]?.let(::wayFrom) ?: FIXED_STEPS
    val memories = TrueMemory.entries.filter { asked["memory"] in listOf(null, it.name) }
    val situations = SITUATIONS.filterKeys { asked["situation"] in listOf(null, it) }
    require(memories.isNotEmpty() && situations.isNotEmpty()) { "There is no such memory, or no such situation" }
    val people = (asked["people"] ?: "20").toIntOrNull()
    require(people != null && people > 1) { "people= needs a number, from 2 on" }

    print("first:  ${first.name}")
    print("second: ${second.name}")
    print("Averages of $people invented people. A case only counts if a rule that is wrong on purpose loses in it.\n")
    print(line(TITLES))
    val counting = mutableListOf<Boolean>()
    for (memory in memories) for ((name, situation) in situations) {
        val everybody = List(people) { Person(it, memory, situation.habits) }
        val comparison = compare(first, second, everybody, situation.days, situation.items)
        counting += comparison.counts
        val ofFirst = measuresOf(comparison.first) + "" + signed(comparison.mistakeInFirst)
        print(line(listOf(memory.name, name, "first") + ofFirst))
        val verdict = if (comparison.counts) "counts" else "does not count"
        print(
            line(
                listOf("", "", "second") + measuresOf(comparison.second) + signed(comparison.advantage) +
                    signed(comparison.mistakeInSecond) + verdict,
            ),
        )
    }
    print("\n${counting.count { it }} of the ${counting.size} cases count.")
}

private val TITLES = listOf(
    "memory", "situation", "way", "remembered", "in a month", "per minute", "shaky %", "recalled %", "unfit days %",
    "busiest day", "seen", "minutes", "advantage %", "mistaken rule %",
)

private fun line(cells: List<String>) = cells.withIndex().joinToString("  ") { (n, cell) ->
    if (n < 3) cell.padEnd(if (n == 0) 17 else 9) else cell.padStart(TITLES.getOrElse(n) { "" }.length.coerceAtLeast(6))
}.trimEnd()

private fun signed(average: Average) = "%+.1f +-%.1f".format(Locale.ROOT, average.mean, average.error)

private fun measuresOf(outcomes: List<Outcome>): List<String> = with(averagesOf(outcomes)) {
    listOf(
        remembered to 0, afterAMonth to 0, perMinute to 3, shaky to 1, recalled to 1, daysThatDidNotFit to 0,
        busiestDay to 0, seen to 0, minutes to 1,
    ).map { (measure, decimals) -> if (measure == null) "-" else "%.${decimals}f".format(Locale.ROOT, measure) }
}

/** A way of studying, from a text with its rules and, if it says so, `engine` and `introduced`. */
internal fun wayFrom(text: String): Way {
    val parts = text.split(',')
    val rules = rulesFrom(parts.filter { it != ENGINE && it != INTRODUCED }.joinToString(","))
    val plan: (Course) -> DailyPlan = if (ENGINE in parts) ::EnginePlan else ::DueAndFits
    return Way(text, rules, areIntroduced = INTRODUCED in parts, plan = plan)
}

private const val ENGINE = "engine"
private const val INTRODUCED = "introduced"

/** The rules of a course, from a text such as `targetRetention:0.9,personalize:false`. */
internal fun rulesFrom(text: String): Rules = text.split(',').filter { it.isNotEmpty() }.fold(Rules()) { rules, one ->
    val value = one.substringAfter(':', "")
    val isRead = when (one.substringBefore(':')) {
        "targetRetention" ->
            value.toDoubleOrNull()?.takeIf { it >= 0.5 && it < 1 }?.let { rules.copy(targetRetention = it) }
        "personalize" -> value.toBooleanStrictOrNull()?.let { rules.copy(personalize = it) }
        "balanceWorkload" -> value.toBooleanStrictOrNull()?.let { rules.copy(balanceWorkload = it) }
        "schedule" -> stepsFrom(value)?.let { rules.copy(schedule = Schedule.Steps(it)) }
        else -> null
    }
    requireNotNull(isRead) { "Not understood: $one" }
}

private fun stepsFrom(text: String): List<Int>? {
    val steps = text.split('-').map { it.toIntOrNull() ?: return null }
    return steps.takeIf { it.first() > 0 && it.zipWithNext().all { (one, next) -> one < next } }
}
