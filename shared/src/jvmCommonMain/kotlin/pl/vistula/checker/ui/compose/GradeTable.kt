package pl.vistula.checker.ui.compose

import pl.vistula.checker.core.GradeBrowser
import pl.vistula.checker.core.Record
import pl.vistula.checker.core.Snapshot
import java.util.Locale

/** Keep every assessment and attempt visible, including forms outside the three common columns. */
object GradeTable {
    fun key(row: Record, snapshot: Snapshot?): String {
        val type = GradeBrowser.canonicalClassType(row, snapshot)
        return when (type.trim().lowercase(Locale.ROOT)) {
            "wykład", "wyklad", "lecture" -> "lecture"
            "ćwiczenia", "cwiczenia", "exercises", "tutorial" -> "exercises"
            "laboratorium", "laboratory", "lab" -> "lab"
            else -> type
        }
    }

    fun columns(rows: List<Record>, snapshot: Snapshot?): List<String> {
        val present = rows.map { key(it, snapshot) }.distinct()
        return listOf("lecture", "exercises", "lab").filter { it in present } +
            present.filter { it !in listOf("lecture", "exercises", "lab") }
    }

    fun label(key: String, language: String): String = when (key.trim().lowercase(Locale.ROOT)) {
        "lecture" -> toolText(language, "Wyk.", "Lec.", "Лек.")
        "exercises" -> toolText(language, "Ćw.", "Ex.", "Пр.")
        "lab" -> toolText(language, "Lab.", "Lab.", "Лаб.")
        "projekt", "project" -> toolText(language, "Proj.", "Proj.", "Пр.")
        "konwersatorium", "conversatorium" -> toolText(language, "Konw.", "Disc.", "Конв.")
        "seminarium", "seminar" -> toolText(language, "Sem.", "Sem.", "Сем.")
        "lektorat", "language course" -> toolText(language, "Lekt.", "Lang.", "Мова")
        "ocena z protokołu przedmiotu" -> toolText(language, "Końc.", "Final", "Підс.")
        "ocena z protokołu zajęć" -> toolText(language, "Zaj.", "Class", "Зан.")
        "typ zajęć niepodany" -> toolText(language, "Inne", "Other", "Інші")
        else -> key
    }

    fun values(rows: List<Record>, column: String, snapshot: Snapshot?): String =
        rows.filter { key(it, snapshot) == column }
            .map { GradeBrowser.symbol(it) }
            .filter { it.isNotBlank() }
            .joinToString(" / ").ifEmpty { "—" }

    fun fullLabel(key: String, language: String): String = when (key.trim().lowercase(Locale.ROOT)) {
        "lecture" -> toolText(language, "Wykład", "Lecture", "Лекція")
        "exercises" -> toolText(language, "Ćwiczenia", "Exercises", "Практичні")
        "lab" -> toolText(language, "Laboratorium", "Laboratory", "Лабораторна")
        "projekt", "project" -> toolText(language, "Projekt", "Project", "Проєкт")
        "konwersatorium", "conversatorium" -> toolText(language, "Konwersatorium", "Conversatorium", "Конверсаторіум")
        "seminarium", "seminar" -> toolText(language, "Seminarium", "Seminar", "Семінар")
        "lektorat", "language course" -> toolText(language, "Lektorat", "Language course", "Мовний курс")
        "ocena z protokołu przedmiotu" -> toolText(language, "Ocena końcowa", "Final grade", "Підсумкова оцінка")
        "ocena z protokołu zajęć" -> toolText(language, "Ocena z zajęć", "Class grade", "Оцінка за заняття")
        "typ zajęć niepodany" -> toolText(language, "Pozostałe", "Other", "Інші")
        else -> key
    }
}
