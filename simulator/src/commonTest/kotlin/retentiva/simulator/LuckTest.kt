/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuckTest {
    @Test
    fun luckIsAlwaysTheSame() = runCases("luck.json") { case ->
        val number = { name: String -> case.getValue(name).asInt }
        val draw = Draw.valueOf(case["draw"].asText!!)
        assertEquals(case.getValue("expected").asNumber, luck(number("person"), number("item"), number("times"), draw))
    }

    @Test
    fun itemsAreEasierForSome() {
        assertEquals(0.656814576016082, easeOf(0, 0), 1e-14)
        assertEquals(0.6703689134620026, easeOf(0, 1), 1e-14)
        assertEquals(1.3854640961265758, easeOf(3, 7), 1e-14)
        assertEquals(2.286750931661022, easeOf(19, 2451), 1e-14)
        // Its first number is exactly 0, which has no logarithm.
        assertEquals(0.1526954000600501, easeOf(0, 1_220_058_756), 1e-13)
    }

    /** The platform can be off by its last digit, and this one too. */
    @Test
    fun theCosineIsRight() {
        for (n in 0 until 10_000) {
            val turns = n / 10_000.0
            assertTrue(abs(cosineOfTurns(turns) - cos(2 * PI * turns)) < 1e-15, "The cosine of $turns turns")
        }
        assertEquals(listOf(1.0, -1.0), listOf(0.0, 0.5).map(::cosineOfTurns))
    }

    @Test
    fun theSquareRootIsRight() {
        assertEquals(0.0, root(0.0))
        for (n in 1..1000) assertEquals(sqrt(n / 7.0), root(n / 7.0), 1e-13)
    }
}
