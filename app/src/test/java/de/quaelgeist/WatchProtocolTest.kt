package de.quaelgeist

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class WatchProtocolTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val now = ZonedDateTime.of(2027, 1, 6, 12, 0, 0, 0, zone) // Mittwoch

    private fun reminder(id: Long, at: ZonedDateTime, title: String = "x") =
        at.toInstant().toEpochMilli().let { Reminder(id, title, baseAt = it, fireAt = it) }

    @Test
    fun ueberfaelligeZuerstOhneErledigteUndWartende() {
        val list = listOf(
            reminder(1, now.plusHours(2)),
            reminder(2, now.minusHours(1)),
            reminder(3, now.minusHours(2)).copy(done = true),
            reminder(4, now.minusHours(3)).copy(placeArmed = true, placeId = 1),
        )
        val visible = WatchProtocol.visible(list, now.toInstant().toEpochMilli())
        assertEquals(listOf(2L, 1L), visible.map { it.id })
    }

    @Test
    fun zeittexte() {
        assertEquals("17:00", WatchProtocol.whenLabel(reminder(1, now.withHour(17)), now))
        assertEquals("Fr 9:30", WatchProtocol.whenLabel(reminder(1, now.plusDays(2).withHour(9).withMinute(30)), now))
        assertEquals("3.2.", WatchProtocol.whenLabel(reminder(1, ZonedDateTime.of(2027, 2, 3, 9, 0, 0, 0, zone)), now))
    }

    @Test
    fun formatDerListe() {
        val bytes = WatchProtocol.encode(listOf(reminder(258, now.withHour(17), "Ab")), now)
        assertEquals(1, bytes[0].toInt())
        assertEquals(listOf<Byte>(2, 1, 0, 0), bytes.slice(1..4))
        assertEquals(0, bytes[9].toInt()) // nicht überfällig, keine Serie
        assertEquals(2, bytes[10].toInt())
        assertEquals("Ab", String(bytes, 11, 2))
        assertEquals("17:00", String(bytes, 14, bytes[13].toInt()))
        assertEquals(19, bytes.size)
    }

    @Test
    fun kuerztOhneZeichenZuZerschneiden() {
        assertEquals("Mü", WatchProtocol.truncate("Müll", 3))
        assertEquals("M", WatchProtocol.truncate("Müll", 2))
    }

    @Test
    fun auswahlWieAufDemVerschiebenBildschirm() {
        assertEquals(
            listOf("10 Min", "1 Std", "9:30", "17:00", "Morgen", "Montag"),
            WatchProtocol.options(AppSettings()).map { it.label },
        )
    }
}
