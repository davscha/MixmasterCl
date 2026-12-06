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
| T03 | Controlling Your Tempo | ⏳ |
| T04 | Editing Your Mix on the Timeline | ⏳ |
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

## Technik

- Dekodierung mit `MediaExtractor`/`MediaCodec` nach 16-Bit-PCM (44,1 kHz) im App-Speicher
- BPM-Erkennung: Onset-Hüllkurve (zwei Bänder) + Autokorrelation, Beat-Phase per Raster-Abgleich
- Mix-Engine: Resampling auf das Master-Tempo (Tonhöhe ändert sich wie beim Plattenspieler),
  Ausgabe über `AudioTrack`
- Build über GitHub Actions bei jedem Push auf `main`; die APK liegt im neuesten Release.
