/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

/** A row of a spreadsheet, with the number that it has there. */
internal class Row(val number: Int, val cells: List<String>) {
    val isBlank get() = cells.all { it.isBlank() }
}

/** A cell in quotation marks that takes several lines and has the separator inside, and the row where it opens. */
internal class LongCell(val row: Int, val lines: Int)

/** The rows of a sheet. With a [fault] nothing after it could be read, and the last row is the one that has it. */
internal class Table(val rows: List<Row>, val longCells: List<LongCell>, val fault: String?)

/**
 * Reads a CSV file as spreadsheet programs write it. A quoted cell can contain the separator, line breaks and quotation
 * marks, which are doubled. A quotation mark in the middle of a cell has no special meaning.
 *
 * A cell that starts with a quotation mark must be quoted whole. Otherwise that mark would swallow every row until the
 * next one, and nobody would notice that they are missing. Spaces outside the quotation marks do not count.
 *
 * If the next one happens to close the cell, the sheet is well written and still wrong. That is why long cells are
 * recorded.
 */
internal fun readTable(text: String, separator: Char): Table {
    val rows = mutableListOf<Row>()
    val longCells = mutableListOf<LongCell>()
    var cells = mutableListOf<String>()
    val cell = StringBuilder()
    var isQuoted = false
    var n = 0
    fun endCell() {
        cells += cell.toString()
        cell.clear()
    }
    fun endRow() {
        endCell()
        rows += Row(rows.size + 1, cells)
        cells = mutableListOf()
    }
    fun stopAt(fault: String): Table {
        endRow()
        return Table(rows, longCells, fault)
    }
    fun closeQuote() {
        isQuoted = false
        val lines = cell.lines().size
        if (lines > 1 && separator in cell) longCells += LongCell(rows.size + 1, lines)
    }
    while (n < text.length) {
        val character = text[n]
        val next = text.getOrNull(n + 1)
        when {
            isQuoted -> when {
                character != '"' -> cell.append(character)
                next == '"' -> { cell.append('"'); n++ }
                else -> {
                    while (text.getOrNull(n + 1) == ' ' && separator != ' ') n++
                    val end = text.getOrNull(n + 1)
                    if (end != null && end != separator && end != '\n' && end != '\r') return stopAt(TEXT_AFTER_QUOTE)
                    closeQuote()
                }
            }
            character == '"' && cell.all { it == ' ' } -> { isQuoted = true; cell.clear() }
            character == separator -> endCell()
            character == '\n' || character == '\r' -> { if (character == '\r' && next == '\n') n++; endRow() }
            else -> cell.append(character)
        }
        n++
    }
    if (isQuoted) return stopAt(UNCLOSED_QUOTE)
    if (cell.isNotEmpty() || cells.isNotEmpty()) endRow()
    return Table(rows, longCells, fault = null)
}

private const val UNCLOSED_QUOTE =
    "A quotation mark opens in this row and is never closed, so nothing after it can be read"
private const val TEXT_AFTER_QUOTE =
    "A cell in this row starts with a quotation mark but has more text after the closing one. Put the whole " +
        "cell in quotation marks and double the ones inside it"

internal fun writeRow(cells: List<String>, separator: Char): String = cells.joinToString(separator.toString()) { cell ->
    if (cell.none { it == separator || it == '"' || it == '\n' || it == '\r' }) cell
    else "\"" + cell.replace("\"", "\"\"") + "\""
}
