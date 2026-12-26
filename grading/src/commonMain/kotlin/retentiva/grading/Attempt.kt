/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonElement
import retentiva.course.Task

/** What the learner did with an exercise, and in which conditions. */
data class Attempt(
    /** What the learner answered, with the shape that `docs/progress-format.md` gives for each type of exercise. */
    val response: JsonElement? = null,
    val isBlank: Boolean = false,
    /** How many hints were given, asked for or not. */
    val hints: Int = 0,
    /** The learner marked it as doubtful. */
    val isDoubtful: Boolean = false,
    /** The learner looked at a text that was not in view. */
    val lookedAtText: Boolean = false,
    /** What the learner said, in a `self-assessed` exercise. */
    val assessment: SelfAssessment? = null,
    /** What the generator made, in a `generated` exercise. */
    val generated: Task? = null,
    /** The same two things for the questions of a set, by their identifier. */
    val questions: Map<String, Supplied> = emptyMap(),
)

/** What is needed to grade a question of a set, and is neither in the course nor in the response. */
data class Supplied(val assessment: SelfAssessment? = null, val generated: Task? = null)

/** What the learner says after seeing the answer. If the learner did not know it, the effort is not asked. */
data class SelfAssessment(val knewIt: Boolean, val effort: Effort = Effort.NORMAL)

/** How hard it was to recall. */
enum class Effort { NONE, NORMAL, HARD }
