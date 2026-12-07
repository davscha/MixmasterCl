# MixMasterCL

Eine Android-App (Kotlin + Jetpack Compose) nach dem Vorbild von **MixMeister Fusion**:
gleiche Oberfläche, aber für Touch gebaut. Die Funktionen entstehen Episode für Episode
entlang der offiziellen Tutorial-Reihe (Playlist „MixMeister Fusion“ von MixingOnBeatForums).

**APK:** https://github.com/davscha/MixmasterCl/releases/latest/download/MixMasterCL.apk

## Episoden

| Episode | Thema | Status |
|---|---|---|
| T01 | Your First Mix | ✅ |
| T02 | Adjusting Volumes and EQ | ✅ |
| T03 | Controlling Your Tempo | ✅ |
| T04 | Editing Your Mix on the Timeline | 🔧 (Verschieben & Kürzen) |
| T05 | Remixing with Loops and Overlays | ⏳ |
| T06 | Playing with Plug-in Effects | ⏳ |
| T07 | Working with Difficult Songs | ⏳ |
| T08 | Performing Live | ⏳ |

## T01 – Your First Mix

- **Bibliothek** (oben links): Songs über **+** hinzufügen; jeder Song wird dekodiert,
  BPM und Beat-Raster werden automatisch erkannt. Suchfeld und Sortieren per Tipp auf den Spaltenkopf.
- **Playlist** (oben rechts): Songs mit **+** oder Doppeltipp aus der Bibliothek übernehmen.
  Langes Drücken: verschieben, BPM korrigieren, entfernen. Doppeltipp spielt ab dieser Stelle.
- **Automatischer Mix**: Alle Songs laufen im Master-Tempo, Beats liegen übereinander,
  jede Transition dauert standardmäßig 32 Beats (Equal-Power-Überblendung).
- **Statusbalken**: CURRENT / REMAINING / TOTAL und Master-BPM (Tippen → automatisch oder fest).
- **Timeline**: Spuren 1/2 im Wechsel, Wellenform, gelbe Lautstärkelinie, Überblendbereiche.
  Wischen = scrollen, zwei Finger = zoomen, Tippen = Position setzen/Song wählen,
  Doppeltipp = ganzen Mix einpassen. Rechts die Pegelanzeige.
- **Datei-Menü**: Mix speichern/öffnen, Mix als WAV exportieren.

## T02 – Adjusting Volumes and EQ

- **Hüllkurven-Umschalter** oben links an der Timeline: **VOL** (Lautstärke), **HI** (Höhen), **MID** (Mitten), **LO** (Bass).
- Song in der Timeline antippen → er ist gewählt (weißer Rahmen), seine Punkte erscheinen.
  - **Tippen** in den gewählten Song: neuer Punkt an dieser Stelle
  - **Punkt ziehen**: verschieben (bleibt zwischen seinen Nachbarn)
  - **Punkt lange halten und loslassen**: löschen
  - Hohle Punkte = automatische Überblendung; sobald du einen ziehst, wird daraus eine eigene Kurve.
- Werkzeugleiste oben rechts: aktuelle Kurve zurücksetzen / alles zurücksetzen.
- **Kanalzüge** links mit vier Drehreglern je Spur (VOL, HI, MID, LO): hoch/runter wischen, Doppeltipp = 0 dB.
  EQ ganz runter = KILL.
- EQ: Low-Shelf 220 Hz, Peak 1,1 kHz, High-Shelf 4,5 kHz.

### Fixes
- Absturz behoben: Beat-Zahlen am rechten Rand des Lineals
- Playlist: Tracks über den Greifer ≡ per Finger verschieben
- Timeline zeichnet nicht mehr über Kanalzüge und Modus-Umschalter
- Drehregler ruhiger (ganzer Weg ≈ 300 dp) und rasten bei 0 dB ein
- Hüllkurve: Linie direkt greifen → Punkt entsteht und hängt am Finger

## T03 – Controlling Your Tempo

- **Songs folgen** (Standard, wie Fusion): Jeder Song läuft in seinem eigenen Tempo – keine verstimmten
  Songs mehr. Nur während der Überblendung gleitet das Tempo vom alten zum neuen Song.
- **Festes Tempo**: der ganze Mix in einem Tempo (fester Wert oder Mittelwert der Playlist).
  Umschalten per Tipp auf das BPM-Feld rechts im grünen Statusbalken.
  Kürzel dort: **F** = Songs folgen, **A** = fest (Mittelwert), **✎** = eigene Kurve.
- **Tempo-Spur** (lila, unter dem Lineal):
  - **Tippen** setzt einen Tempo-Punkt
  - **Punkt ziehen**: Position und BPM ändern (0,1-BPM-Schritte)
  - **Lange halten und loslassen**: Punkt löschen
  - Links zeigt das Feld **TEMPO** das aktuelle BPM; bei eigener Kurve: antippen = zurücksetzen.
- Statusbalken (CURRENT/REMAINING/TOTAL) rechnet mit der echten Tempokurve.
- Playlist: BPM rot = großer Tempo-Sprung (> 8 %) zum vorherigen Song.

## T04 – Editing Your Mix on the Timeline (Teil 1)

- **Song verschieben:** Finger auf den Song, kurz halten (Vibration), dann ziehen.
  Nach links = längere Überblendung, nach rechts = kürzere. Alle folgenden Songs rutschen mit.
  Der erste Song bestimmt den Mix-Anfang und bleibt stehen.
- **Song kürzen:** Gewählter Song hat weiße Griffe an beiden Kanten – Kante ziehen kürzt vorn bzw. hinten.
- Alles rastet auf ganze Beats ein.

## Auto-Mix (Menü „Mix“ → „Auto-Mix …“)

Erstellt einen kompletten Mix ohne Internet und ohne PC:

- **Analyse** jedes Songs beim Import (ältere Songs werden im Hintergrund nachgeholt):
  - **Tonart** per Chroma-Analyse und Tonart-Profilen, angezeigt im Camelot-System (Spalte „Tonart“)
  - **Energie** je Takt (Lautheit, Helligkeit)
  - **Abschnitte**: Stellen, an denen sich Klang und Energie deutlich ändern, eingerastet auf 4/8-Takt-Phrasen.
    In der Timeline als weiße Marken sichtbar.
- **Reihenfolge**: bewertet jedes Song-Paar nach Tempo-Abstand, Tonart (Camelot-Rad) und Energie-Anschluss
  und folgt dem gewählten Energiebogen (Steigernd, Welle, Gleichmäßig oder Reihenfolge behalten).
- **Schnitte**: Song A wird an seiner letzten passenden Abschnittsgrenze verlassen (Outro),
  Song B steigt mit seinem Intro ein. Überblendung Auto (aus dem Aufbau, 16–64 Beats) oder fest.
  Bei Tempo-Sprüngen über 8 % wird kurz (8 Beats) geschnitten.
- **Bass-Swap**: Der neue Song kommt ohne Bass, in der Mitte der Überblendung wird der Bass getauscht.
- Der bisherige Mix wird als „Vor Auto-Mix“ gesichert; das Ergebnis lässt sich mit allen Werkzeugen nachbearbeiten.
- Bibliothek: langes Drücken → „Neu analysieren“.

## Technik

- Dekodierung mit `MediaExtractor`/`MediaCodec` nach 16-Bit-PCM (44,1 kHz) im App-Speicher
- BPM-Erkennung: Onset-Hüllkurve (zwei Bänder) + Autokorrelation, Beat-Phase per Raster-Abgleich
- Mix-Engine: Resampling auf das Master-Tempo (Tonhöhe ändert sich wie beim Plattenspieler),
  Ausgabe über `AudioTrack`
- Build über GitHub Actions bei jedem Push auf `main`; die APK liegt im neuesten Release.
