/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlinx.serialization.json.JsonObject
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WrittenTextTest {
    /** Numbers go in `<>` and signs in `{}`. A hyphen or an apostrophe before a piece joins it to the last one. */
    private fun describe(pieces: List<Piece>, text: (Piece) -> String = { composedText(it) }) =
        pieces.joinToString(" ") { piece ->
            val joint = when (piece.joint) { Joint.SPACE -> ""; Joint.HYPHEN -> "-"; Joint.APOSTROPHE -> "'" }
            joint + when (piece.kind) {
                PieceKind.WORD -> text(piece)
                PieceKind.NUMBER -> "<${piece.text}>"
                PieceKind.SYMBOL -> "{${piece.text}}"
            }
        }

    private fun composedText(piece: Piece) = piece.letters.joinToString("", transform = ::composed)

    @Test
    fun aTextIsReadInPieces() = runCases("texts.json") { case ->
        val text = WrittenText(case["text"].asText!!)
        for ((name, how) in listOf("words" to ReadAs.WORDS, "numbers" to ReadAs.NUMBERS, "exactly" to ReadAs.EXACTLY)) {
            case[name].asText?.let { assertEquals(it, describe(text.piecesAs(how)), name) }
        }
        case["plain"].asText?.let { assertEquals(it, describe(text.words) { piece -> piece.plain }, "plain") }
        assertEquals(text.piecesAs(ReadAs.EXACTLY).isEmpty(), text.isBlank)
        // Each piece says where it is.
        for (piece in text.words) if (piece.kind != PieceKind.SYMBOL && piece.text != "") {
            val place = text.text.substring(piece.from, piece.to)
            // The 2 of `Ca²⁺` is raised, and without the sign that follows it is another thing.
            if (place == "²") continue
            val own = WrittenText(place).words.map { it.text }
            assertTrue(piece.text in own, "$own has to have ${piece.text}")
        }
    }

    private fun assertSame(
        isSame: Boolean, one: String, other: String, how: ReadAs, unit: String? = null, sign: Char? = null,
    ) =
        assertEquals(
            isSame, WrittenText(one).isSameAs(WrittenText(other), how, unit?.let(::WrittenText)) { sign },
            "$one and $other, with $unit and $sign",
        )

    @Test
    fun aNumberCanBeWrittenInSeveralWays() {
        val same = listOf(
            "1000" to "1 000", "1000" to "01000", "1.234,5" to "1234.5", "0,5" to ".5",
            "1.000.000" to "1,000,000", "12,34,567" to "1234567", "1.000" to "1.000", "1 234,567" to "1234.567",
            "0,125" to "0.125",
        )
        val different = listOf(
            "1000" to "1.000", "1.000" to "1,000", "1" to "1.000", "1,5" to "15", "100" to "1000", "0,125" to "125",
            "1234,567" to "1234567", "1.000.00" to "100000", "1.2.3,4" to "123,4",
        )
        for (how in listOf(ReadAs.WORDS, ReadAs.NUMBERS)) {
            for ((one, other) in same) assertSame(true, one, other, how)
            for ((one, other) in different) assertSame(false, one, other, how)
        }
        // The zeros at the end of the decimals say nothing in a quantity. In the number of a section, they do.
        for ((one, other) in listOf("1000" to "1000,0", "1.234,5" to "1234.50", "5.1" to "5.10", "0" to "00,0")) {
            assertSame(true, one, other, ReadAs.NUMBERS)
            assertSame(false, one, other, ReadAs.WORDS)
            for (sign in listOf("%", "€")) assertSame(true, "$one $sign", "$other $sign", ReadAs.WORDS)
        }
        // If the sign is known, there is no doubt.
        assertSame(true, "1000", "1.000", ReadAs.NUMBERS, sign = ',')
        assertSame(false, "1", "1.000", ReadAs.NUMBERS, sign = ',')
        assertSame(true, "1", "1.000", ReadAs.NUMBERS, sign = '.')
        assertSame(false, "1000", "1.000", ReadAs.NUMBERS, sign = '.')
        assertSame(true, "1,5", "1.5", ReadAs.NUMBERS, sign = '.')
        assertSame(false, "1000", "1 000", ReadAs.EXACTLY)
    }

    @Test
    fun whatNobodySeesDoesNotMatter() {
        // Half of a character is saved as another one.
        assertSame(true, "caf\uFFFD", "caf" + charArrayOf(Char(listOf(0xD83D).first())).concatToString(), ReadAs.WORDS)
        // An accent needs a letter, but a stroke over a sign makes another sign.
        assertSame(true, "a+\u0301b", "a+b", ReadAs.WORDS)
        assertSame(false, "a=\u0338b", "a=b", ReadAs.WORDS)
    }

    @Test
    fun whatNobodyWouldCallAMistake() {
        // What is written goes first, and then what is accepted.
        val same = listOf(
            "14,15 y 16." to "14, 15 y 16", "STRASSE" to "Straße", "MESSE" to "Messe", "€5" to "5 €",
            "€5 €10" to "5 € 10 €",
        )
        for ((one, other) in same) assertSame(true, one, other, ReadAs.WORDS)
        val different = listOf(
            "strasse" to "Straße", "STRASSE and strasse" to "Straße and Straße", "5 3 €" to "5 € 3",
            "14 y 16." to "14, 15 y 16",
        )
        for ((one, other) in different) assertSame(false, one, other, ReadAs.WORDS)
        assertEquals(listOf(1, 2, 0), listOf("b²", "bc", "5").map { WrittenText(it).words.single().size })
    }

    /** What is accepted, other ways of writing it and what is something else. */
    @Test
    fun theSameTextAndAnotherOne() = runCases("same-texts.json") { case ->
        val how = ReadAs.entries.first { it.name.lowercase() == (case["how"].asText ?: "words") }
        val unit = case["unit"].asText?.let(::WrittenText)
        val accepted = case.texts("accepted")!!.map(::WrittenText)
        fun textsThatAre(isSame: Boolean, name: String) = case.texts(name)!!.filter { text ->
            accepted.any { WrittenText(text).isSameAs(it, how, unit) { null } } == isSame
        }
        assertEquals(emptyList(), textsThatAre(false, "same"), "They have to be the same")
        assertEquals(emptyList(), textsThatAre(true, "different"), "They have to be different")
        // Each accepted text is the same as itself.
        assertTrue(accepted.all { it.isSameAs(WrittenText(it.text), how, unit) { null } })
    }

    @Test
    fun aHyphenInAFormula() {
        fun read(text: String) = WrittenText(text).let { describe(it.waysOf(it).first()) }
        assertEquals("x {=} <1> {-} y", read("x = 1-y"))
        assertEquals("ab -cd {=} <0>", read("ab - cd = 0"))
        assertEquals("ab {-} cd {=} <0>", read("ab − cd = 0"))
        assertEquals("former {=} ex -president", read("former = ex-president"))
        assertEquals("paris lyon {=} <2> h", read("Paris - Lyon = 2 h"))
        assertEquals("x² {-} <1000>", read("x² - 1000"))
        assertEquals("mno <4> {-}", read("MnO₄⁻"))
        // These are not formulas.
        assertEquals("c {+} {+} web", read("C++ - web"))
        assertEquals("{+} <34> web", read("(+34) - web"))
        assertEquals("<50> m² -<3> salas", read("50 m² - 3 salas"))
        assertEquals("plan b <3> salas", read("Plan B - 3 salas"))
        assertEquals("recta x -<3>", read("recta x - 3"))
    }

    /** The validator compares very many texts by what they have in common, and grading, two by two. */
    @Test
    fun theTwoWaysOfComparingSayTheSame() {
        val some = listOf(
            "a", "b", "J.", "K.", "jk", "EE.", "UU.", "x", "-", "-", "−", " - ", " ", " ", ",", ", ", ".", "(", ")",
            "=", "+", "14", "15", "1.000", "5.10", "€", "%", "'", "²", "^2", "Straße", "STRASSE", "ss", "学", "生",
            "de", "grand", "?", "!", "Ca", "SO₄", "²⁻", "\"", "+ ", ", -",
        )
        var same = 0
        for (seed in 1..20_000) with(Random(seed)) {
            val parts = List(nextInt(1, 6)) { some.random(this) }
            val other = parts.toMutableList().also { if (nextInt(4) > 0) it[nextInt(it.size)] = some.random(this) }
            val (one, two) = WrittenText(parts.joinToString("")) to WrittenText(other.joinToString(""))
            for (how in ReadAs.entries) {
                val isSame = one.isSameAs(two, how) { null }
                val areInCommon = two.keysIfAccepted(how, null) { null }.any { (mode, keys) ->
                    one.keysIfWritten(mode, how, null) { null }.any { it in keys }
                }
                assertEquals(isSame, areInCommon, "$parts and $other, $how")
                if (isSame) same++
            }
        }
        assertTrue(same > 10_000, "Only $same were the same")
    }

    @Test
    fun ifThereIsOnlyPunctuationItCounts() {
        assertSame(true, " ? ", "?", ReadAs.WORDS)
        assertSame(false, "?", "!", ReadAs.WORDS)
        assertSame(false, "?", "", ReadAs.WORDS)
    }

    @Test
    fun theUnitIsNotTheNumber() {
        for (text in listOf("30 m²", "30m2", "m² 30", "30")) assertSame(true, text, "30", ReadAs.NUMBERS, "m²")
        for (text in listOf("30 m", "30 m² 5", "2", "m²", "30 km²")) assertSame(false, text, "30", ReadAs.NUMBERS, "m²")
        assertSame(true, "5 anos", "5", ReadAs.NUMBERS, "años")
        assertSame(true, "90 km / h", "90", ReadAs.NUMBERS, "km/h")
        assertSame(false, "30 m²", "30", ReadAs.NUMBERS)
        assertSame(true, "30", "30", ReadAs.NUMBERS, " ")
        assertSame(true, "+30", "30", ReadAs.NUMBERS)
        for (unit in listOf("p.m.", "pm", "p. m.")) {
            for (text in listOf("5 pm", "5 p.m.", "5 p. m.")) assertSame(true, text, "5", ReadAs.NUMBERS, unit)
        }
        assertSame(true, "20 ºC", "20", ReadAs.NUMBERS, "°C")
        assertSame(true, "20 ℃", "20", ReadAs.NUMBERS, "°C")
        assertSame(true, "30 m^2", "30", ReadAs.NUMBERS, "m²")
    }

    @Test
    fun aTextThatIsFarLongerIsNotLookedAt() {
        val short = WrittenText("a")
        assertTrue(WrittenText("a".repeat(809)).isFarLongerThan(short))
        assertFalse(WrittenText("a".repeat(808)).isFarLongerThan(short))
        assertFalse(WrittenText("a" + " ".repeat(5000)).isSameAs(short, ReadAs.WORDS) { null })
        assertFalse(short.isSameAs(WrittenText("a" + " ".repeat(5000)), ReadAs.WORDS) { null })
    }

    @Test
    fun theCourseSaysHowItWritesItsNumbers() {
        fun likely(vararg texts: String) = decimalSignIn(texts.asSequence(), areQuantities = true)
        assertEquals(',', likely("It is 3,5 metres."))
        assertEquals('.', likely("It is 3.5 metres."))
        assertEquals(null, likely("It is 3,500 metres, of 1970."))
        assertEquals(null, likely("It is 3,5 or 3.5 metres."))
        assertEquals(',', likely("3.1", "1.234.567"))
        // In a text, a single separator can be that of a section, a time, a version or a list.
        fun signOf(vararg texts: String) = decimalSignIn(texts.asSequence())
        for (text in listOf("Article 9.3", "at 10.30", "Python 3.11", "sections 3,5 and 7")) {
            assertEquals(null, signOf(text), text)
        }
        for (text in listOf("12,5 %", "12,5%", "3,50 €", "€3,50", "12,5\u00a0%")) assertEquals(',', signOf(text), text)
        assertEquals('.', signOf("Section 9,3 says that \$3.50"))
        assertEquals(',', signOf("See 3.1 and 3.2.", "They are 1.234.567."))
        assertEquals(',', signOf("See 3.1.", "It is 1.234,5."))
        assertEquals(',', signOf("See 3.1.", "It is 1 234,5."))
        assertEquals('.', signOf("See 3,1.", "It is 1,234,567."))
        assertEquals(null, signOf("It is 1.234,5 or 1,234.5, or 3.5."))
        assertEquals(null, signOf())
        assertEquals(null, signOf("On 12.05.1978, from 1,2,3."))
    }

    /** Where a course can say it. */
    @Test
    fun everyTextOfTheCourseIsLookedAt() {
        fun signOf(exercise: String, reading: String = "", language: String = "es") = CourseWritings(
            readCourse("""{
                "format": 1, "language": "$language", "id": "c", "name": "C", "items": [{ "id": "x" }],
                "readings": [{ "id": "r", "title": "R", "passages": [{ "id": "1", "text": "$reading" }] }],
                "exercises": [{ "id": "x", "item": "x", "level": "recall", $exercise }]
            }""").course!!,
        ).ownDecimalSign
        val asked = """"type": "true-false", "statement": "s", "isTrue": true"""
        assertEquals(null, signOf(""""prompt": "?", $asked"""))
        assertEquals(',', signOf(""""prompt": "?", $asked""", "1,5 %"))
        assertEquals(',', signOf(""""prompt": "1,5 %?", $asked"""))
        assertEquals(',', signOf(""""prompt": "?", "context": "1,5 %", $asked"""))
        assertEquals(',', signOf(""""prompt": "?", "explanation": "1,5 %", $asked"""))
        assertEquals(',', signOf(""""prompt": "?", "type": "true-false", "statement": "1,5 %", "isTrue": true"""))
        assertEquals(',', signOf(""""prompt": "?", "type": "gap-fill", "text": "[[1]]", "gaps": [["1,5 %"]]"""))
        assertEquals(',', signOf(""""prompt": "?", "type": "gap-fill", "text": "[[1]] 1,5 %", "gaps": [["a"]]"""))
        assertEquals(',', signOf(""""prompt": "?", "type": "short-answer", "answers": ["1,5 %"]"""))
        val question = """"questions": [{ "id": "q", "prompt": "1,5 %?", $asked }]"""
        assertEquals(',', signOf(""""prompt": "?", "type": "question-set", "reading": "r", "passMark": 1, $question"""))
        // And if no text says it, its language.
        assertEquals('.', signOf(""""prompt": "?", $asked""", language = "en"))
        assertEquals(',', signOf(""""prompt": "?", $asked""", "1,5 %", "en"))
    }

    @Test
    fun howALanguageWritesItsNumbers() {
        val signs = mapOf(
            '.' to listOf("en", "EN", "en-GB", "en_US", "zh-Hans", "ja"),
            ',' to listOf("fr", "de", "de-AT", "pt-BR", "ru"),
            null to listOf("es", "es-MX", "ar", "de-CH", "it-CH", "en-ZA", "xx", "", "french"),
        )
        for ((sign, languages) in signs) for (one in languages) assertEquals(sign, usualDecimalSign(one), one)
    }

    @Test
    fun lettersWithAnAccent() {
        fun hasOne(text: String) = hasAccent(WrittenText(text).words.single().letters.single())
        assertEquals(listOf("é", "ø", "ñ"), listOf("e", "é", "ø", "ñ", "œ", "ß", "æ", "й").filter(::hasOne))
    }
}
