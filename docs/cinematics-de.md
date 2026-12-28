# Cinematics auf dem Bauserver

Du brauchst eine geladene BuildSystem-Welt und `grounds.scene.edit`. Für Speichern und Export brauchst du außerdem `grounds.scene.save`. Falls `/cine` fehlt, prüfe mit dem Serverteam, ob der [Build mit Cinematic-Unterstützung](../README.md#cinematic-authoring-on-paper) installiert ist.

## Deine erste Kamerafahrt

1. Stelle dich an den Start, schau in die gewünschte Richtung und öffne `/cine`.
2. Wähle Slot 1 und klicke rechts. Gehe zum nächsten Standort und klicke erneut rechts. Jeder Punkt übernimmt deine Augenposition und ein Blickziel fünf Blöcke vor dir.
3. Klicke links auf den ersten Würfel. Öffne mit Slot 5 die Einstellungen. Wähle zum Beispiel vier Blöcke pro Sekunde, eine Sekunde Halt und eine sanfte Bewegung. Die Fahrt beginnt nach dem Halt.
4. Mit `/cine play` siehst du einen Marker auf der Strecke. Mit Slot 8 oder `/cine camera` siehst du die Fahrt durch die Kamera.
5. Speichere mit `/cine save intro`. Mit `/cine exit` kehrst du zum Bauen zurück. Lade die Strecke später in derselben Welt mit `/cine load intro`.

**Speichere vor dem Verlassen, Weltwechsel oder Disconnect.** Der offene Entwurf geht dabei verloren. Falls jemand die Datei inzwischen geändert hat, speichere deine Fassung unter einem anderen Namen, bevor du die gemeinsame Datei neu lädst.

## Werkzeuge und Vorschau

| Eingabe       | Beim Bearbeiten                               |
| ------------- | --------------------------------------------- |
| F oder Slot 9 | Menü öffnen                                   |
| Slot 1 oder 2 | Punkt hinzufügen oder auswählen               |
| Slot 3        | Kameraposition verschieben                    |
| Slot 4        | Blickziel verschieben                         |
| Slot 5        | Geschwindigkeit, Halt und Bewegung einstellen |
| Slot 6 oder 7 | Vorherigen oder nächsten Punkt auswählen      |
| Slot 8        | Kamera mit Ereignissen abspielen              |
| `/cine undo`  | Letzte Änderung rückgängig machen             |

Mit Slot 3 oder 4 klickst du links auf eine Achse, bewegst den Blick und bestätigst mit einem weiteren Linksklick. Rechtsklick während der Bewegung bricht ab. Außerhalb der Bewegung setzt Rechtsklick die Kamera oder das Blickziel an deine Augenposition.

| Eingabe                 | Während der Kamerafahrt                                        |
| ----------------------- | -------------------------------------------------------------- |
| Leertaste               | Pause oder weiter                                              |
| A                       | Zum Anfang des Abschnitts, an einem Punkt zum vorherigen Punkt |
| D                       | Zum nächsten Punkt                                             |
| `/cine jump 3`          | An Punkt 3 anhalten, auch direkt aus dem Entwurf               |
| Shift oder `/cine stop` | Vorschau beenden                                               |

Die Tasten gelten für die Standardbelegung. Bei einem Sprung bleiben übersprungene Geräusche aus. An einem Schnitt zählt das neue Bild als ein Haltepunkt.

## Schwenk, Blickziel und Effekte

- **Schwenk** – Schaue in die Startrichtung und nutze `/cine pan 0`. Drehe dich und nutze `/cine pan end`. Für einen Schwenk im Stand gib dem ersten Punkt einen Halt und setze die zweite Blickrichtung zum Ende des Halts, etwa mit `/cine pan 2`. Die Zeiten skalieren mit der Gesamtdauer. `/cine pan clear` aktiviert wieder die Blickziele der Strecke.
- **Verfolgung** – Visiere einen sichtbaren Spieler oder ein Tier innerhalb von 48 Blöcken an und nutze `/cine track`. Das Ziel gilt nur für diese Vorschau. Verschwindet es, übernimmt der gespeicherte Schwenk oder das Blickziel.
- **Timeline** – Öffne `/cine timeline`. Links bearbeitest du Untertitel, Geräusch und Filter. Rechts stellst du die Bewegung zum nächsten Punkt ein. Beim harten Schnitt bleibt das Bild bis zur nächsten Ankunft stehen.
- **Effekte** – Über **Übernehmen + Effekte** oder `/cine effects 2` stellst du den Übergang, seine Dauer und Stärke sowie Vignette und Leuchten ein. **Beibehalten** übernimmt den bisherigen Wert, **0 %** schaltet die jeweilige Ebene aus. Blende Kinobalken später mit derselben Stärke wieder aus. Plane nach einer Schwarzblende eine Aufblende ein, wenn die Szene weitergeht.

## Entwurf und Export

`/cine save intro` schreibt den bearbeitbaren Entwurf nach `<Welt>/cinematics/intro.json`. `/cine export intro` erstellt aus deinem aktuellen Stand zwei weitere Dateien.

- `paths/intro.json` enthält die Bewegung, Blickziele, Zeiten und Schnitte.
- `sequences/intro.json` verweist auf den Pfad und enthält Schwenk und Ereignisse.

Prüfe das Ergebnis mit `/cine sequence intro`. Ein Export überschreibt keine vorhandenen Dateien. Für eine neue Fassung kannst du etwa `intro_2` verwenden. Namen dürfen 1–48 Zeichen aus `a–z`, `0–9`, `_` und `-` enthalten.

Für die Minestom-Demo kopierst du beide Dateien in die gleichnamigen Unterordner von `examples/cinematics/` im Bibliotheksprojekt. Starte dort `/sequence intro` oder mit aktiviertem Pack `/sequence intro pack`. Die Koordinaten bleiben absolut. In der Minestom-Demo startet `/cine play` direkt die Kamerafahrt.

## Wenn etwas fehlt

- **Keine Filter oder Balken** – Akzeptiere das passende Resourcepack beim Verbinden. Prüfe mit dem Serverteam die Pack-URL und den SHA-1-Wert. Die Kamera, Untertitel und Geräusche funktionieren auch ohne Pack.
- **Die Fahrt bricht ab** – Stelle dich näher an die Strecke. Die Kamera muss für deinen Client sichtbar bleiben und die benötigten Chunks müssen geladen sein.
- **Die Sequenz lässt sich nicht laden** – Prüfe die Welt, den Namen und alle referenzierten Pfade. Ein Entwurf allein reicht für `/cine sequence` nicht aus.
