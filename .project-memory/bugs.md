# Placestracker — Projekt-Memory

## Bugs (Verlauf)
- **Globe-Crash `Invalid array length` + Bilder unsichtbar + kein Mitwandern**
  (Rollback b30d316): Alle drei Symptome entstanden durch die Commits vom
  14.09. (928ad11 ff.) — Callback-Properties (scale/color) an Billboards/
  Clustern crashen auf dem Gerät in `updateFrustums`/`createPotentiallyVisibleSet`
  (Negative/NaN-Frustums bei modulierten Geometrien), und Billboard-color-
  Modulation verhinderte das Zeichnen der Fotos. FIX: **HTML komplett auf
  66b1d94 zurückgerollt** (statische Properties, kein billboard.color,
  keine Callback-Scales) — das ist der Stand, der vorher Wochen lang lief.
  Gewünschte Größen (64px Single, 44px Cluster) minimal wieder aufgesetzt.
- **Dynamisches Mitwandern** (wiederhergestellt b30d316): WebView-Höhe an
  Sheet-Kante in onSlide/onStateChanged + initial + Detail-Öffnen + close.
  KEINE künstlichen JS-resize-Events mehr (nur invalidate).
- **Back-Pfeil → Dashboard**: closeDetail() deterministisch (2b139c0):
  1. Visibility sofort, 2. POP_BACK_STACK_INCLUSIVE + commitNow,
  3. Sheet-Reset HALF. Funktioniert laut Nutzer-Test.
- **Schmaler Balken**: paddingTop 0dp (d7fe6c7) + cardElevation=0 inline
  (2b139c0).

## Entscheidungen / GERÄTE-BEWEIS-Regeln
1. **NIE Billboard.color/scale mit Callback-Properties modulieren** — crasht
   Cesium auf dem Gerät (Invalid array length) und macht Fotos unsichtbar.
   Statische Properties + einfache Skalierung wie in 66b1d94.
2. **KEINE künstlichen JS-resize-Events** (window.dispatchEvent resize) — nur
   WebView invalidate nach Sheet-Settle.
3. WebView-Höhe folgt der Sheet-Kante (das ist das gewünschte Mitwandern);
   das Resize selbst ist okay, solange die HTML keine Callback-Geometrien nutzt.
4. BottomSheet Material 1.11: `top` ist live (offsetTopAndBottom). KEINE
   künstlichen Drag-Limit-Callbacks (d1285cb — Ursache des 1cm-Globus).
5. Sheet-Starts: Feed HALF 0.4 / Peek 120dp; Detail HALF (dynamisch:
   (80dp-Chrome+400dp-Hero)/ScreenH, coerce 0.5..0.9) / Peek 88dp;
   hideable=false; COLLAPSED = unterste Position, HALF = Ratio-Start.
6. **Markergrößen (stabil, Geräte-Regel!)**: Billboard = feste Pixelgröße —
   bei Nah-Kamera (Trip-Zoom ~175 km) 6-8x größere Bildfläche als im
   Dashboard-Überblick (14.000 km) → „Stops werden nach fertigem Zoom riesig"
   (empirisch belegt: Properties ändern sich NICHT, nur die Kameradistanz).
   Seit a78e39a: stabilizeMarkerSizes() an camera.moveEnd setzt STATISCH
   scaleByDistance (kein CallbackProperty): >2.000 km → 1.0 (128px),
   <150 km → 0.35 (kompakt), dazwischen Übergang. Fotos 128px, Diary-Icon
   GLEICH groß (MARKER_BILLBOARD), Cluster 30px mit geklemmtem Badge.
   createRoundImage(size) = sichtbarer Kreisdurchmesser, Canvas = size+24,
   Billboard = Canvas 1:1. Trip-Detail-Stops: Platzhalter-Punkt 40px bis
   Foto-Billboard lädt.
7. **Schwarzer Balken Detail-Sheet-Kante**: Fragment-Root opak (colorSurface statt
   windowBackground/transparent) + WebView-Höhe +2px Überlappung — die 2px sind
   unter dem Sheet unsichtbar, schließen aber die asynchrone onSlide-Lücke.
8. **Back-Hierarchie inline**: TripStop = handleBack() (Stack-Pop → Trip-Detail,
   sonst closeDetail). Entry/TripDetail = closeDetail() (Dashboard).
   **Drag-Handle-Falle**: BottomSheetDragHandleView als letztes Kind (oberste
   Z-Ordnung) mit match_parent schluckt Toolbar-Taps (Pfeil) als Drag → Handle
   64dp schmal + mittig setzen, nie über die Toolbar breit ziehen.
