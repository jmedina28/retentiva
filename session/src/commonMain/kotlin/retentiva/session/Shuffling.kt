/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import retentiva.course.Exercise
import retentiva.course.Task
import retentiva.course.associateByText
import retentiva.textmap.textMap
import retentiva.textmap.textSet

/*
 * What is drawn by chance. It has to be the same on every device and in every version, so nothing of the platform is
 * used. `docs/plan-and-session.md` says how each number is computed.
 */

private const val FIRST = 0x811C9DC5.toInt()
private const val PRIME = 16777619
private const val BYTE = 0xFF

/** The number of 32 bits that corresponds to a text. */
internal fun drawn(text: String): UInt {
    var h = FIRST
    for (character in text) {
        h = (h xor (character.code and BYTE)) * PRIME
        h = (h xor (character.code shr 8)) * PRIME
    }
    h = h xor (h ushr 16)
    h *= 0x85EBCA6B.toInt()
    h = h xor (h ushr 13)
    h *= 0xC2B2AE35.toInt()
    return (h xor (h ushr 16)).toUInt()
}

/** Some things in an order drawn by chance. [name] tells them apart, and [seed] is what goes before it. */
internal fun <T> List<T>.shuffled(seed: String, name: (T) -> String): List<T> =
    map { it to name(it) }.map { (one, own) -> Triple(one, own, drawn("$seed\n$own")) }
        .sortedWith { one, other ->
            if (one.third != other.third) one.third.compareTo(other.third) else one.second.compareTo(other.second)
        }
        .map { it.first }

/**
 * What an exercise shows for the learner to choose or to put in order, as it has to be shown. Only the lists that the
 * exercise has are not empty.
 */
class Shown internal constructor(
    /** The options of a `choice`. */
    val options: List<String> = emptyList(),
    /** The words for the gaps, if they are the same for all of them. */
    val words: List<String> = emptyList(),
    /** Those of each gap, if each one has its own. */
    val gapOptions: List<List<String>> = emptyList(),
    /** What goes with the left sides of a `match`, whose order does not change. */
    val rights: List<String> = emptyList(),
    /** What has to be sorted into the categories. */
    val entries: List<String> = emptyList(),
    /** The steps to put in order. */
    val steps: List<String> = emptyList(),
    /** What each question of a set shows, by its identifier. */
    val questions: Map<String, Shown> = emptyMap(),
)

/** [start] is that of the session, and [times] how many times the exercise was already shown in it. */
internal fun shownOf(exercise: Exercise, start: Long, times: Int): Shown =
    shownOf(exercise.task) { question -> "$start\n${exercise.id}\n$question\n$times" }

private fun shownOf(task: Task, question: String = "", seedOf: (String) -> String): Shown {
    fun shuffled(kind: String, texts: List<String>): List<String> {
        val seen = textMap<Int>()
        val all = texts.map { text -> text to (seen[text] ?: 0).also { seen[text] = it + 1 } }
        return all.shuffled("${seedOf(question)}\n$kind") { (text, n) -> "$text\n$n" }.map { it.first }
    }
    return when (task) {
        is Task.Choice -> task.options.map { it.text }.let { options ->
            Shown(options = if (task.keepOrder == true) options else shuffled("option", options))
        }
        is Task.GapFill -> {
            val own = task.gapOptions
            val distractors = task.distractors
            when {
                own != null -> Shown(gapOptions = own.mapIndexed { n, options -> shuffled("gap${n + 1}", options) })
                distractors != null -> {
                    val words = (task.gaps.mapNotNull { it.firstOrNull() } + distractors).withoutRepeating()
                    Shown(words = shuffled("word", words))
                }
                else -> Shown()
            }
        }
        is Task.Match -> Shown(
            rights = shuffled("right", task.pairs.orEmpty().map { it.right }.withoutRepeating()),
            entries = shuffled("entry", task.entries.orEmpty().map { it.text }),
        )
        is Task.Order -> {
            val steps = task.steps.map { it.text }
            val mixed = shuffled("step", steps)
            Shown(steps = if (mixed == steps) mixed.drop(1) + mixed.take(1) else mixed)
        }
        is Task.QuestionSet -> Shown(
            questions = task.questions.associateByText({ it.id }) { shownOf(it.task, it.id, seedOf) },
        )
        else -> Shown()
    }
}

private fun List<String>.withoutRepeating(): List<String> =
    buildList { textSet(this@withoutRepeating).forEach { text, _ -> add(text) } }
