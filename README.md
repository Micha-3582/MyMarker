# MyMarker

Bilder und Screenshots auf dem Android-Handy schnell beschriften: Pfeile, Rahmen, Text, Nummern, Maße, Verpixeln und mehr. Kostenlos, Open Source, ohne Werbung, ohne Konto und ohne Internetberechtigung.

MyMarker ist der Android-Ableger des Windows-Screenshot-Programms [Knipser](https://github.com/Micha-3582/Knipser). Die Bilder nimmt das Handy selbst auf, MyMarker übernimmt das Bearbeiten.

## Herunterladen

**[Neueste Version (APK) herunterladen](https://github.com/Micha-3582/MyMarker/releases/latest)**

1. Die Datei `MyMarker-….apk` auf dem Handy herunterladen.
2. Antippen. Android fragt beim ersten Mal, ob der Browser Apps installieren darf. Das erlauben.
3. Installieren.

Ab Android 7.

## Funktionen

- **Werkzeuge:** Pfeil (fünf Spitzen, auch Doppelpfeil), Linie, Rahmen und weitere Formen, Stift, Marker, Text, Nummern, Bemaßung, Verpixeln, Weichzeichnen, Zuschneiden, Füllen, Farbpipette mit Lupe
- **Text:** neun Schriftarten, fett, kursiv, Schlagschatten mit Live-Vorschau
- **Nachträglich ändern:** Elemente verschieben, in der Größe ändern, drehen (frei oder einrastend), Reihenfolge ändern, Rückgängig und Wiederholen
- **Bild:** drehen, spiegeln, Größe, Rand, Helligkeit und Kontrast, Farbton, Farbbalance, Invertieren, Graustufen, Schärfen, Rahmen, Schatten, Wasserzeichen
- **Speichern:** JPG, PNG oder WebP nach `Bilder/MyMarker`, auf Wunsch automatisch beim Verlassen und direkt in die Zwischenablage
- **Teilen:** Bilder lassen sich aus anderen Apps an MyMarker schicken
- Mit Finger und Eingabestift bedienbar

## Selbst bauen

Benötigt JDK 17 und das Android SDK (compileSdk 36).

```
./gradlew assembleDebug
```

Ein eigener Release-Schlüssel wird aus `../_Schluessel/knipser-android-keystore.properties` gelesen (außerhalb des Repos). Fehlt die Datei, wird mit dem Debug-Schlüssel signiert.

## Lizenz

[GPL-3.0](LICENSE). Erstellt von Michael Arthen.
