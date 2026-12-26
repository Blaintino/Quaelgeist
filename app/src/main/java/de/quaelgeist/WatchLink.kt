package de.quaelgeist

import android.content.Context
import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.client.DefaultPebbleSender
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import java.util.UUID

/** UUID der Uhr-App (`watch/package.json`). */
private val WATCHAPP: UUID = UUID.fromString("6b0f3c2e-7a51-4d8e-9c3a-2f41d5b8e7a9")

/**
 * Spiegelt die offenen Erinnerungen auf die Pebble. Die Verbindung läuft über die Pebble-App
 * per gebundenem Dienst, ohne Internet.
 */
object WatchLink {
    private val scope = MainScope()
    private var sender: DefaultPebbleSender? = null

    /** Ist die Uhr-App gerade offen? Nur dann werden Änderungen nachgeschickt. */
    var watchOpen = false

    fun onChanged(ctx: Context) {
        if (watchOpen) push(ctx)
    }

    fun push(ctx: Context) {
        val app = ctx.applicationContext
        val s = sender ?: DefaultPebbleSender(app).also { sender = it }
        scope.launch {
            val now = ZonedDateTime.now()
            val list = WatchProtocol.visible(ReminderStore(app).all(), now.toInstant().toEpochMilli())
            val labels = WatchProtocol.options(Settings.get(app)).joinToString("\n") { it.label }
            runCatching {
                s.sendDataToPebble(
                    WATCHAPP,
                    mapOf(
                        WatchProtocol.KEY_ITEMS to
                            PebbleDictionaryItem.Bytes(WatchProtocol.encode(list, now)),
                        WatchProtocol.KEY_OPTIONS to PebbleDictionaryItem.Text(labels),
                    ),
                )
            }
        }
    }
}

/** Wird von der Pebble-App gebunden, solange die Uhr-App offen ist. */
class WatchService : BasePebbleListenerService() {

    override fun onAppOpened(watchappUUID: UUID, watch: WatchIdentifier) {
        if (watchappUUID != WATCHAPP) return
        WatchLink.watchOpen = true
        WatchLink.push(this)
    }

    override fun onAppClosed(watchappUUID: UUID, watch: WatchIdentifier) {
        if (watchappUUID == WATCHAPP) WatchLink.watchOpen = false
    }

    override suspend fun onMessageReceived(
        watchappUUID: UUID,
        data: PebbleDictionary,
        watch: WatchIdentifier,
    ): ReceiveResult {
        if (watchappUUID != WATCHAPP) return ReceiveResult.Nack
        WatchLink.watchOpen = true
        val cmd = data.number(WatchProtocol.KEY_CMD) ?: return ReceiveResult.Nack
        if (cmd != WatchProtocol.CMD_LIST) {
            val id = data.number(WatchProtocol.KEY_ID) ?: return ReceiveResult.Nack
            val baseSeconds = data.number(WatchProtocol.KEY_BASE) ?: return ReceiveResult.Nack
            // Die Uhr kennt den Termin nur auf Sekunden: den echten Wert dazu suchen. Passt er
            // nicht mehr (Serie weitergelaufen), passiert nichts, nur die Liste wird erneuert.
            val r = ReminderStore(this).get(id)
            if (r != null && !r.done && r.baseAt / 1000 == baseSeconds) {
                if (cmd == WatchProtocol.CMD_DONE) {
                    Actions.markDone(this, id, r.baseAt)
                } else if (cmd == WatchProtocol.CMD_SNOOZE) {
                    val option = data.number(WatchProtocol.KEY_OPTION) ?: return ReceiveResult.Nack
                    snooze(r, WatchProtocol.options(Settings.get(this)).getOrNull(option.toInt()))
                }
            }
        }
        WatchLink.push(this)
        return ReceiveResult.Ack
    }

    private fun snooze(r: Reminder, choice: WatchProtocol.Snooze?) {
        when (choice) {
            is WatchProtocol.Snooze.Minutes -> Actions.snooze(this, r.id, choice.minutes, r.baseAt)
            is WatchProtocol.Snooze.At -> Actions.snoozeUntil(
                this,
                r.id,
                QuickTimes.atTime(ZonedDateTime.now(), choice.time).toInstant().toEpochMilli(),
                r.baseAt,
            )
            WatchProtocol.Snooze.Tomorrow -> Actions.snoozeTomorrow(this, r.id, r.baseAt)
            WatchProtocol.Snooze.Monday -> Actions.snoozeNextMonday(this, r.id, r.baseAt)
            null -> Unit
        }
    }

    private fun PebbleDictionary.number(key: UInt): Long? = when (val item = this[key]) {
        is PebbleDictionaryItem.UInt32 -> item.value.toLong()
        is PebbleDictionaryItem.Int32 -> item.value.toLong()
        else -> null
    }
}
