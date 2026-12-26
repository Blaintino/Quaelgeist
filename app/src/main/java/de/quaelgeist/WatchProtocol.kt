package de.quaelgeist

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Protokoll zur Uhr-App `watch/` (Pebble). Reine Funktionen, siehe `WatchProtocolTest`.
 * Schlüssel und Format müssen zu `watch/src/c/main.c` und `watch/package.json` passen.
 */
object WatchProtocol {
    // messageKeys der Uhr-App: ab 10000 in der Reihenfolge der package.json
    const val KEY_CMD = 10000u
    const val KEY_ID = 10001u
    const val KEY_BASE = 10002u
    const val KEY_OPTION = 10003u
    const val KEY_ITEMS = 10004u
    const val KEY_OPTIONS = 10005u

    const val CMD_LIST = 1L
    const val CMD_DONE = 2L
    const val CMD_SNOOZE = 3L

    const val FLAG_OVERDUE = 1
    const val FLAG_REPEATS = 2

    const val MAX_ITEMS = 12
    // 12 Einträge sind höchstens 793 Bytes; die Uhr nimmt 800 (ITEMS_BYTES in main.c)
    private const val MAX_TITLE_BYTES = 40
    private const val MAX_WHEN_BYTES = 15

    /** Eine Verschieben-Auswahl, in derselben Reihenfolge wie auf dem Verschieben-Bildschirm. */
    sealed interface Snooze {
        val label: String

        data class Minutes(val minutes: Int) : Snooze {
            override val label get() = SettingsRules.durationLabel(minutes)
        }

        data class At(val time: LocalTime) : Snooze {
            override val label: String get() = time.format(TIME)
        }

        data object Tomorrow : Snooze {
            override val label get() = "Morgen"
        }

        data object Monday : Snooze {
            override val label get() = "Montag"
        }
    }

    private val TIME = DateTimeFormatter.ofPattern("H:mm")
    private val DAY = DateTimeFormatter.ofPattern("EE", Locale.GERMANY)
    private val DATE = DateTimeFormatter.ofPattern("d.M.")

    fun options(settings: AppSettings): List<Snooze> =
        settings.snoozeMinutes.map { Snooze.Minutes(it) } +
            settings.presets.map { Snooze.At(it) } +
            Snooze.Tomorrow + Snooze.Monday

    /** Offene Erinnerungen ohne die auf einen Ort wartenden, die dringendsten zuerst. */
    fun visible(all: List<Reminder>, now: Long): List<Reminder> =
        all.filter { !it.done && !it.placeArmed }
            .sortedWith(compareBy({ !DueGroups.isOverdue(it, now) }, { it.fireAt }))
            .take(MAX_ITEMS)

    /** „17:00“, „Mo 9:30“ oder „3.2.“; überfällige zeigen ihren Termin, andere die nächste Meldung. */
    fun whenLabel(r: Reminder, now: ZonedDateTime): String {
        val overdue = DueGroups.isOverdue(r, now.toInstant().toEpochMilli())
        val at = Instant.ofEpochMilli(if (overdue) r.baseAt else r.fireAt).atZone(now.zone)
        val days = at.toLocalDate().toEpochDay() - now.toLocalDate().toEpochDay()
        return when {
            days == 0L -> at.format(TIME)
            days in -6L..6L -> at.format(DAY).removeSuffix(".") + " " + at.format(TIME)
            else -> at.format(DATE)
        }
    }

    /**
     * Liste als Bytes: Anzahl, dann je Eintrag id (4), baseAt in Sekunden (4), Flags (1),
     * Titel (Länge + UTF-8), Zeittext (Länge + UTF-8). Zahlen little-endian.
     */
    fun encode(list: List<Reminder>, now: ZonedDateTime): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(list.size)
        val millis = now.toInstant().toEpochMilli()
        for (r in list) {
            out.int32(r.id.toInt())
            out.int32((r.baseAt / 1000).toInt())
            var flags = 0
            if (DueGroups.isOverdue(r, millis)) flags = flags or FLAG_OVERDUE
            if (r.repeatType != RepeatType.NONE) flags = flags or FLAG_REPEATS
            out.write(flags)
            out.text(r.title, MAX_TITLE_BYTES)
            out.text(whenLabel(r, now), MAX_WHEN_BYTES)
        }
        return out.toByteArray()
    }

    /** Kürzt auf [maxBytes] UTF-8-Bytes, ohne ein Zeichen zu zerschneiden. */
    fun truncate(text: String, maxBytes: Int): String {
        val result = StringBuilder()
        var size = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val part = String(Character.toChars(cp))
            size += part.toByteArray().size
            if (size > maxBytes) break
            result.append(part)
            i += Character.charCount(cp)
        }
        return result.toString()
    }

    private fun ByteArrayOutputStream.int32(v: Int) {
        for (shift in 0..24 step 8) write(v ushr shift and 0xFF)
    }

    private fun ByteArrayOutputStream.text(value: String, maxBytes: Int) {
        val bytes = truncate(value, maxBytes).toByteArray()
        write(bytes.size)
        write(bytes)
    }
}
