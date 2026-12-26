# Quälgeist – Hinweise für Claude Code

Android-App (Kotlin, Jetpack Compose, minSdk 26, targetSdk 37) für hartnäckige Erinnerungen
im Stil der iOS-App „Due". Eine Erinnerung meldet sich im einstellbaren Abstand immer wieder,
bis sie abgehakt oder verschoben wird. Siehe `README.md` für Funktionen und Dateiübersicht.

## Status und Werkzeuge

Kompiliert, Lint ohne echte Befunde, Unit-Tests für `Recurrence.kt` in
`app/src/test/java/de/quaelgeist/RecurrenceTest.kt` (Zeitzone fest `Europe/Berlin`, damit
Sommer-/Winterzeit-Fälle reproduzierbar sind). Auf einem echten Gerät noch nicht getestet –
Cloud-Sessions haben weder Emulator noch Handy.

- Toolchain wie `android-vorlage` (Monorepo `Claude_Code_Projekte`): Gradle 9.8, AGP 9.4 mit
  eingebautem Kotlin (kein `org.jetbrains.kotlin.android`-Plugin, nur
  `org.jetbrains.kotlin.plugin.compose`), Versionen in `gradle/libs.versions.toml`, JDK 21.
- Befehle: `./gradlew testDebugUnitTest lintDebug assembleDebug`.
- `.github/workflows/build-apk.yml`: Tests + Lint, signierte Release-APK aus den Secrets
  `ANDROID_KEYSTORE_BASE64` usw.; nur auf `main` mit Secrets ein GitHub Release
  `quaelgeist-v<run_number>` (Obtainium filtert auf `^quaelgeist-v`). Ohne Secrets Debug-APK mit
  Warnung. Nie auf Debug-Signatur „umstellen", sonst schlagen Updates am Handy fehl.
- Release-Signatur nur über Umgebungsvariablen (`ANDROID_KEYSTORE_PATH` usw.), nie einen
  Keystore einchecken oder in einer Cloud-Session erzeugen.
- `versionCode` kommt aus `VERSION_CODE` (= `github.run_number` im CI).
- Debug-Build: App-ID `de.quaelgeist.debug`, Name über den Manifest-Platzhalter `appLabel`.
- Beta (Wunsch des Nutzers: neue Funktionen erst neben der funktionierenden App testen,
  später als Update über Quälgeist): Entwicklung auf dem Branch `next`, `main` bleibt stabil
  und Rückweg. `QUAELGEIST_BETA=true` (im CI nur auf `next`) → App-ID `de.quaelgeist.beta`,
  Name „Quälgeist Beta“, Symbol `ic_launcher_beta` (Platzhalter `appIcon`), Release
  `quaelgeist-beta-v<run_number>` (Obtainium `^quaelgeist-beta-v`), gleicher Keystore.
  Feature-PRs zielen auf `next`. Weil `next` später als Update über `de.quaelgeist` mit
  dessen echten Daten läuft, neue `Reminder`-Felder immer mit Vorgabe und `opt…` im
  `ReminderStore` lesen. `taskAffinity` im Manifest über `${applicationId}`, sonst teilen sich
  Beta und stabile App Aufgaben.

## Verhalten, das erhalten bleiben muss

- Zuverlässigkeit hat Vorrang vor neuen Funktionen (Wunsch des Nutzers: bei einer anderen
  Erinnerungs-App kamen Meldungen und Vibration unzuverlässig und nie aufs Huawei Band 11).
  Deshalb nicht zurückbauen ohne Rücksprache:
  - `Scheduler` nutzt `setAlarmClock` (Wecker-Alarm), Fallback nur ohne Exakt-Berechtigung.
  - Kanal `nag_alert` ohne Kanal-Vibration (neue ID, weil Kanaleinstellungen nach dem Anlegen
    fest sind; die alten Kanäle `nag` und `nag_alarm` werden gelöscht), Kategorie `ALARM`
    (durch „Nicht stören“), `VISIBILITY_PUBLIC`.
  - Kein Vollbild-Intent und `NagActivity` nicht über dem Sperrbildschirm (Wunsch des
    Nutzers: Angst vor versehentlichem Abhaken/Verschieben ohne Entsperren).
  - Meldung nicht `ongoing` und vor jedem Nag `cancel` + `notify`: Huawei Health und
    ähnliche Begleit-Apps spiegeln laufende oder nur aktualisierte Meldungen oft nicht.
  - `Notifier.buzz`: die einzige Vibration pro Meldung (Kanal vibriert nicht, sonst doppelt),
    Muster dreimal lang (`BUZZ_PATTERN`), mit `USAGE_ALARM` (läuft auch lautlos und aus dem
    Hintergrund). Ein einzelner 1-s-Impuls war zu schwach: Der Nutzer hat ihn beim Benutzen
    des Handys übersehen (per `adb shell dumpsys vibrator_manager` belegt, 2026-10-12).
  - Gleichzeitig fällige Erinnerungen: jede bekommt eine eigene Meldung (eigene ID, einzeln
    bedienbar), aber nur die erste innerhalb von 15 s klingelt und vibriert
    (`Notifier.claimAlert`), die übrigen werden mit `setSilent` gepostet.
  - `ReminderStore` schreibt mit `commit()`, nicht `apply()` (Receiver-Prozess kann sofort
    sterben).
  - `MainActivity` ruft bei jedem Start `Scheduler.rescheduleAll` auf; das überspringt
    überfällige Erinnerungen ohne erlaubte Wiederholung (`Reminder.canNag`), sonst klingeln
    sie bei jedem Öffnen.
  - `Reliability.kt`: Prüfliste mit Systemeinstellungs-Links und Test-Erinnerung; neue
    Voraussetzungen dort ergänzen.
- Benachrichtigung hat nur *Erledigt* und *Verschieben…* (mit Link zusätzlich *Link öffnen*); Verschieben öffnet `NagActivity`
  (Wunsch des Nutzers). Standard-Nag-Intervall 10 Minuten. *Erledigt* mit
  `setAuthenticationRequired(true)`: auf dem Sperrbildschirm erst nach dem Entsperren.
- `NagActivity` (Wunsch des Nutzers, aufgeräumt 2026-10-27): ✕ oben links schließt; Verschieben
  um 10 Min / 1 Std, `QuickTimes.PRESETS` 9:30 / 17:00 (heute oder morgen, kleine Zeile
  „Heute“/„Morgen“), Morgen / Montag mit kleiner Zeile „gleiche Uhrzeit“
  (`QuickTimes.nextMonday`, Uhrzeit aus `baseAt`, heute Montag → in einer Woche), alles reines
  Snooze über `Actions.snoozeUntil`. Für alles Genauere „Im Editor bearbeiten“: startet
  `MainActivity` mit `EXTRA_EDIT_ID` (`editRequest`). Kein „Uhrzeit…“/„Anderer Tag…“ mehr.
  `SnoozeButton` ist auch der Zeitknopf der Schnelleingabe. Bei Serien steht im *Erledigt*-Knopf
  klein „wiederholt …“ (`ruleLabel`, ohne Wochenend-Zusatz; Wunsch des Nutzers, Variante C).
- `NagActivity` mit mehreren offenen Erinnerungen (Wunsch des Nutzers, Probephase – eine der
  beiden Varianten fällt evtl. wieder weg, daher getrennt schaltbar): `AUTO_ADVANCE` (nach
  Erledigt/Verschieben die nächste offene zeigen statt schließen, Hinweis „Danach noch n
  offen“) und `SHOW_OTHERS` (Liste `OtherOpen` unten, Tippen wechselt). Offen =
  `OpenReminders.others` (= `DueGroups.isOverdue`, ohne die aktuelle und ohne auf den Ort
  wartende Orts-Erinnerungen, älteste zuerst).
  Beim Wechsel gleitet die neue Erinnerung kurz von rechts herein (`AnimatedContent`, 250 ms;
  nur die angezeigte schließt den Bildschirm, `active`).
  Direkt in die Mitteilungszentrale springen geht nicht (keine öffentliche API).
- Übersicht (Tabs Wiederkehrend und Einmalig) in Abschnitte nach `fireAt` geteilt
  (`DueGroups.kt`, Tests `DueGroupsTest`): Überfällig / Heute / Morgen / Diese Woche (bis
  Sonntag) / Ab nächster Woche, leere entfallen (Wunsch des Nutzers). Überfällig =
  `fireAt <= jetzt || nagCount > 0` (nervt gerade; Snooze setzt `nagCount` zurück), dieselbe
  Regel färbt die Karte rot.
- Tippen auf eine Karte (`App.open`): überfällige (`DueGroups.isOverdue`, nicht auf den Ort
  wartend; auch ausgelöste Orts-Karten) öffnen `NagActivity` (Wunsch des Nutzers), alle
  anderen den Editor.
- Karten in der Übersicht zeigen nur `fireAt` (nächste Meldung) ohne Beschriftung, kein
  „Fällig:“ mehr (Wunsch des Nutzers). Benachrichtigung und `NagActivity` zeigen weiter den
  Termin (`baseAt`).
- Editor (`EditDialog`) ist ein `Dialog` mit Kopfzeile ✕ / Überschrift / *Speichern*, damit die
  Tastatur Speichern nicht verdeckt; Eingabetaste im Titelfeld speichert. Schnellwahl-Chips
  `QuickTimes.PRESETS` (9:30, 17:00) vor Datum/Uhrzeit. Gestaltung (Wunsch des Nutzers, in
  allen Editoren gleich): Bedienelemente zentriert, Unterüberschriften (`SectionLabel`) und
  Eingabefelder links, Hinweise (`Hint`) zentriert; Abschnitt „Erinnern“ (nicht „Nagging“)
  nur mit dem Intervall – „Max. Wiederholungen“ gibt es im Editor nicht mehr, ein alter
  `maxNags` bleibt beim Speichern erhalten; Link-Feld ganz am Ende. Karten-Schnellaktionen
  (`CardActions`) auch auf ausgelösten Orts-Karten.
- Uhrzeit-Regel (Wunsch des Nutzers): Wird im Editor Datum oder Uhrzeit gewählt (auch per
  Chip) und liegt der Zeitpunkt nicht in der Zukunft, gilt der nächste Tag zu dieser Uhrzeit (`QuickTimes.onDayOrNext`). Unangetastete
  Termine beim Bearbeiten werden nicht verschoben.
- Links (`Links.kt`, Tests `LinksTest`): optionales Feld `Reminder.link`, nur http(s)
  (Wunsch des Nutzers). Beim Speichern (Editor und Schnelleingabe) wandert ein Link aus dem
  Titel ins leere Linkfeld; besteht der Titel nur aus dem Link, bleibt er Titel. Mit Link
  hat die Meldung einen dritten Knopf „Link öffnen“ (`OpenLinkActivity`, eine Activity, weil
  Receiver ab Android 12 keine Activity starten dürfen): öffnet per `ACTION_VIEW` und hakt
  danach über `Actions.markDone` ab (bei Serien: dieser Termin), mit
  `setAuthenticationRequired(true)` wie *Erledigt*.
- Orts-Erinnerungen (Tab „Orte“, `TAB_PLACES`; Wunsch des Nutzers: Erinnerungen an
  Ereignisse ohne festen Zeitpunkt, z. B. beim Heimkommen). Nur einmalig (wiederkehrend
  bewusst zurückgestellt). `Reminder.placeId != 0`, `placeTrigger` ARRIVE/LEAVE, `placeArmed` =
  wartet (dann kein Zeit-Alarm: `Scheduler.schedule` meldet ab, `AlarmReceiver.fire` ignoriert),
  `windowStartMin`/`windowEndMin` (-1 = immer), `checkIntervalMin` (Vorgabe 15, min. 2).
  Auslösen: `Actions.firePlace` setzt `baseAt`/`fireAt` = jetzt, dann `AlarmReceiver.fire`
  (normale Nag-Kette). „Beim nächsten Ankommen/Verlassen“ in `NagActivity` →
  `Actions.rearmPlace`.
  - Orte (`Place.kt`, `PlaceStore`): Name, Koordinaten, Radius (150 m), mehrere SSIDs. Anlegen
    ohne Internet (kein `INTERNET`-Recht!): aktueller Standort, Koordinaten/Plus Code einfügen
    (`PlaceInput`, `PlusCode` – eigene OLC-Umsetzung, kurze Codes über den letzten Standort),
    Teilen über den Alias `.SharePlace` (`ACTION_SEND`, `MainActivity.sharedPlaceText`).
    Google-Maps-Kurzlinks sind ohne Netz nicht auflösbar (bewusst, Wunsch des Nutzers).
  - Erkennung `GeoWatch` nach Vorbild der FH-Stempelkarte (Repo `Blaintino/FH-Stempelkarte`,
    dort zuverlässig): `addProximityAlert` je Ort, `requestLocationUpdates` (PendingIntent),
    `registerNetworkCallback` (WLAN), Prüf-Alarm `setExactAndAllowWhileIdle`. Alles nur für
    Orte mit wartender Erinnerung im Zeitfenster (`replan`, auch aus
    `Scheduler.rescheduleAll`). Regeln in `GeoLogic` (Tests `GeoLogicTest`): nur echte Wechsel
    lösen aus, nie aus UNKNOWN; Ort neu/nicht mehr überwacht oder geändert → UNKNOWN. WLAN des
    Orts = immer „da“; „weg“ erst bei Abstand − Genauigkeit > Radius + 50 m; „da“ nur bei
    Genauigkeit ≤ 250 m. Geofence-„verlassen“ löst nur eine neue Messung aus. Zuletzt bekannter
    Standort: die neueste Messung, nicht die genaueste. Alles ins `GeoLog` (Orte verwalten).
    `replan` meldet nur neu an, wenn sich die Anmeldung ändert (`PlaceStore.registration`:
    Orte/Radius/WLANs/Intervall/Anbieter) oder Android sie verworfen hat (PendingIntent per
    `FLAG_NO_CREATE` weg, z. B. nach Neustart/„Stopp erzwingen“) – jede Anmeldung liefert sofort
    Standort und WLAN-Stand und füllte sonst bei jedem App-Start das Protokoll (vom Nutzer
    bemerkt). Ein geplanter Prüf-Alarm (`PlaceStore.tickAt`) bleibt stehen statt bei jedem
    Aufruf nach hinten zu rutschen.
  - Prüfliste: Standort genau / „Immer erlauben“ / Standortdienst nur, wenn es offene
    Orts-Erinnerungen gibt (`Check.permission` fragt Rechte direkt an).
- `AlarmReceiver`: plant zuerst die nächste Wiederholung (`nagCount`, `fireAt`), zeigt dann die
  Meldung.
  Nach der letzten erlaubten Meldung rücken Serien zum nächsten Termin vor, einmalige bleiben
  überfällig.
- `Actions`: Aktionen aus alten Benachrichtigungen werden ignoriert, wenn `baseAt` nicht mehr
  zum aktuellen Termin passt (sonst würde ein Abhaken einen späteren Termin überspringen).
- Snooze setzt nur `fireAt` und `nagCount` zurück, `baseAt` bleibt.
- `Recurrence.next` rechnet ab dem Kalenderdatum von `baseAt`, nimmt Uhrzeit, Tag im Monat
  und „n-ter Wochentag" aber immer aus `anchorAt` (erster Termin der Serie). Damit rutscht
  „am 31." nach einem kurzen Monat nicht dauerhaft auf den 30., „5. Donnerstag = letzter"
  nicht auf „4. Donnerstag" und 02:30 nach der Zeitumstellung nicht auf 03:30. Beim
  Bearbeiten bleibt `anchorAt` erhalten, solange Termin und Wiederholungsart gleich bleiben.
  Alte Daten ohne `anchorAt` übernehmen `baseAt`.
- Wöchentlich mit Wochentagsauswahl: beim Speichern verschiebt `Recurrence.alignStart` den
  Starttermin auf den ersten ausgewählten Tag, falls der gewählte Starttag selbst nicht
  dabei ist.
- „Werktags (Mo–Fr)“ ist kein eigener `RepeatType`, sondern eine Voreinstellung im Editor:
  `WEEKLY`, `repeatEvery = 1`, `weekdayMask = Recurrence.WORKDAYS`. Feiertage werden nicht
  berücksichtigt (kein Netzwerk, keine Feiertagsliste).
- Wochenend-Modus (`Reminder.weekendMode`, `weekendTimeMin`, Vorgabe 7:00): nur für
  `DAILY` und `WEEKLY` (`Recurrence.weekendApplies`). `SKIP` überspringt Sa/So in
  `Recurrence.next` (Rhythmus „alle N Tage“ läuft weiter), `OTHER_TIME` nimmt am Wochenende
  die eigene Uhrzeit (`Recurrence.timeOn`); die normale Uhrzeit bleibt in `anchorAt`.
  `alignStart` rückt einen Start am Wochenende auf Montag bzw. die Wochenend-Uhrzeit. Im
  Editor: „Aussetzen“ nur bei täglich (wöchentlich: Sa/So abwählen), Abschnitt nur, wenn die
  Regel Sa/So trifft; am Wochenende zeigt der Editor die normale Uhrzeit (`editorStart`).
  Verschieben auf Morgen/Montag nimmt `Recurrence.timeOn` des Zieltags. Nags unverändert.
- Einstellungen (`Settings.kt`, Tests `SettingsTest`; Wunsch des Nutzers: Werte ändern ohne neue
  Version). Zahnrad → `SettingsScreen`, oben Eintrag „Zuverlässigkeit“ (Prüfliste; roter
  Hinweis auf der Hauptseite führt weiter direkt dorthin). `AppSettings` als JSON in
  SharedPreferences `settings` (`commit()`), Vorgaben = frühere feste Werte. Einstellbar: feste
  Uhrzeiten (2–4, `SettingsRules.normalizePresets`; überall statt `QuickTimes.PRESETS`, je zwei
  pro Reihe), zwei Verschieben-Dauern (Verschieben-Bildschirm, Schnelleingabe, Karten
  `CardActions`), Vorgaben für neue Erinnerungen (Erinnern-Intervall, Wochenend-Uhrzeit,
  Orte: Radius, Prüfintervall, Zeitfenster), `autoAdvance`/`showOthers` (vorher Konstanten in
  `NagActivity`), Start-Tab. Gelten nur für neu angelegte Erinnerungen. Bewusst nicht
  einstellbar: alles, was die Zuverlässigkeit trägt (Alarmart, Vibration, Kanal, Meldung).
  In Compose über `rememberSettings()` (lädt bei `Settings.version` neu).
- Löschen einer Erinnerung (Papierkorb auf allen Karten: Übersicht, Orte, Archiv) nur nach
  Rückfrage (`DeleteButton` in `Ui.kt`, Wunsch des Nutzers).
- `BootReceiver` plant nach Neustart, App-Update und Zeitänderung alle Alarme neu.
- Tabs in `App()`: `TAB_RECURRING` (offen, `repeatType != NONE`), `TAB_ONCE` (offen,
  einmalig), `TAB_ARCHIVE` (`done`). Start-Tab beim Öffnen aus den Einstellungen (Vorgabe `TAB_ONCE`, Wunsch des Nutzers); dazu `TAB_PLACES`. `save()` wechselt in den Tab der gespeicherten
  Erinnerung; + im Tab „Wiederkehrend“ startet den Editor mit `prefillType = DAILY`.
- Archiv: erledigt = `done` (nur einmalige; Serien rücken beim Abhaken vor). `doneAt` wird in
  `Actions.markDone` gesetzt, alte Einträge haben 0 und werden im Archiv nach `baseAt`
  sortiert. „Wieder öffnen“ ist kein eigener Datenpfad, sondern der Editor mit einer Kopie
  (`done = false`, neuer Termin als `baseAt`/`fireAt`/`anchorAt`).
- Schnelleingabe (`QuickAdd.kt`): Widget mit klassischen `RemoteViews` (bewusst kein Glance,
  keine neue Abhängigkeit), Klick öffnet `QuickAddActivity` (durchsichtiges Theme
  `Theme.Quaelgeist.Translucent`, nur ein Dialog, aufgebaut wie die Editoren mit ✕ oben).
  Zeitknöpfe wie im Verschieben-Bildschirm (10 Min, 1 Std, 9:30, 17:00) speichern sofort mit
  Standardwerten; „Im Editor öffnen“ startet `MainActivity` mit `EXTRA_NEW_TITLE`
  (`singleTop`, `newTitleRequest`), die den Editor vorbefüllt öffnet. Zeitberechnung in
  `QuickTimes` (reine Funktionen, `QuickTimesTest`).
  `QuickAddActivity` ist über die Aktion `de.quaelgeist.action.QUICK_ADD` exportiert (Wunsch des
  Nutzers: Knopf „+ Quälgeist“ im Widget der Kalender-App Chip, Repo `Blaintino/Chip`). Sie darf
  deshalb keine Extras auswerten und nichts ohne Eingabe speichern.
- Schnittstelle zur Listen-App „Denk dran“ (`Interop.kt`, Spezifikation im Repo
  `Blaintino/ddbd`, `docs/spezifikation.md` Abschnitt 12): `CreateReminderReceiver` legt per
  `de.quaelgeist.action.CREATE_REMINDER` eine einmalige Erinnerung ohne Oberfläche an und meldet per
  `REMINDER_STATUS` explizit an `SOURCE_PACKAGE` zurück (`accepted`, `done`, `dismissed`,
  `rejected`). Geschützt durch die Signatur-Berechtigung `de.blaintino.permission.INTERNAL`, die
  jede beteiligte App selbst festlegt. Dabei gilt:
  - `AppContract.kt` (`de.blaintino.contract`) ist in beiden Repos identisch; nur gemeinsam ändern.
  - Idempotent über `EXTERNAL_ID` (gespeichert in `Reminder.origin`); `origin` muss beim Bearbeiten
    erhalten bleiben (Editor, Orts-Editor), sonst geht die Rückmeldung verloren.
  - Ändern: dieselbe id mit größerer `REVISION` passt eine offene Erinnerung an
    (`Interop.applyUpdate`, reine Funktion); gleicher oder kleinerer Stand ändert nichts, damit ein
    erneuter Zustellversuch kein Verschieben überschreibt. `CANCEL_REMINDER` entfernt eine offene
    Erinnerung ohne Rückmeldung (`Interop.cancel`, nur vom selben `SOURCE_PACKAGE`).
  - Jedes Extra wird in `Interop.validate` geprüft (reine Funktion, `InteropTest`); `OPEN_URI` nur
    `ddbd://`, „Liste öffnen“ hakt nicht ab.
  - `Actions.markDone` meldet `done`, `Actions.delete` bei offenen `dismissed`.
  - Senden mit `FLAG_INCLUDE_STOPPED_PACKAGES`, sonst erreicht die Rückmeldung eine gestoppte App nicht.

## Uhr-App für die Pebble (`watch/`)

Watchapp in C (Pebble SDK, nur `gabbro` = Pebble Round 2), seit 2026-12-26 in Arbeit, noch nie
auf einer echten Uhr gelaufen (die Uhr ist bestellt). Bauen: `cd watch && pebble build`.

- Zeigt offene Erinnerungen (ohne die auf einen Ort wartenden, höchstens 12) und bietet
  *Erledigt* und dieselben Verschieben-Auswahlen wie `NagActivity`. Langer Druck = Erledigt.
  Aktionsbildschirm (Wunsch des Nutzers): Drehmenü mit dem Quälgeist in der Mitte und den Zielen
  im Ring; der grüne Auswahlkreis sitzt fest rechts an der mittleren Taste. Drehen mit Hoch/Runter
  oder kreisender Fingerbewegung; gewählt wird mit der mittleren Taste oder durch Tippen auf den
  Auswahlkreis. Anfangs steht er leer, damit nichts versehentlich passiert. Listentitel bis zwei
  Zeilen.
  Liste per Touch (Wunsch des Nutzers): senkrecht ziehen blättert, Tippen auf die Mitte öffnet;
  eigene Auswertung statt `app_touch_navigation_enable`, damit Tippen nie bestätigt.
  `watch/mockup/index.html` bildet die Oberfläche nach (bei Änderungen mitziehen).
  Alle Aktionen laufen über `Actions`, die Uhr speichert nur die letzte Liste.
- Verbindung: PebbleKit Android 2 (`io.rebble.pebblekit2:client`), `WatchService` wird von der
  Pebble-App gebunden – weiter kein `INTERNET`-Recht. Bewusst eine neue Abhängigkeit.
- Protokoll in `WatchProtocol.kt` (Tests `WatchProtocolTest`) und `watch/src/c/main.c`; nur
  gemeinsam ändern. messageKeys zählen ab 10000 in der Reihenfolge der `watch/package.json`.
- `companionApp` nennt zuerst `de.quaelgeist.beta` (Pebble nimmt die erste installierte). Sobald
  die Funktion in der stabilen App ist, `de.quaelgeist` nach vorn setzen.
- *Erledigt* auf der Uhr braucht kein entsperrtes Handy (anders als in der Meldung).

## Rahmenbedingungen

- Hieß früher „NagMe“ (umbenannt, damit es nicht nach der Play-Store-App „Nag Reminder“
  klingt). App-Name mit Umlaut „Quälgeist“, alles Technische ohne: Repo `Quaelgeist`,
  Paket/App-ID `de.quaelgeist`, Release-Tags `quaelgeist-v…`, APK `Quaelgeist-….apk`.
- Öffentliches Repo, Lizenz GPL-3.0 (`LICENSE`).

- Nur lokal: keine Google-Dienste, kein Netzwerk, keine Tracker, keine Konten. Standort und
  WLAN-Name werden nur lokal ausgewertet (Orts-Erinnerungen), es gibt kein `INTERNET`-Recht.
- Keine zusätzlichen Abhängigkeiten ohne guten Grund. Aktuell nur Compose, Core-KTX,
  Activity-Compose und Coroutines.
- Oberfläche und Texte sind deutsch.
- Die App ist für den privaten Gebrauch gedacht (`USE_EXACT_ALARM` ist deshalb gesetzt).
- Der Nutzer trägt ein Huawei Band 11 (kein Wear OS): Meldungen kommen dort nur über Huawei
  Health an, ohne Schaltflächen. Für die bestellte Pebble Round 2 gibt es die Uhr-App `watch/`.

## Mögliche nächste Schritte (nur auf Nachfrage)

- Eigenes App-Icon statt `ic_popup_reminder`.
- Backup/Export der Erinnerungen als JSON.
- Medikamente: erschwertes Abhaken (lange drücken/Rückfrage/QR-Code), Einnahme-Verlauf,
  Rückgängig nach versehentlichem Abhaken.
- Ruhezeiten (nachts pausieren), zwei Dringlichkeitsstufen.
