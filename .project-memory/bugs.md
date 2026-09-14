# Placestracker — Projekt-Memory

## Bugs (Verlauf)
- **Globe-Stretch + Cesium-Crash `Invalid array length`** (behoben 2b139c0):
  Root Cause war das WebView-Höhen-Resizing bei JEDER Sheet-Bewegung
  (lp.height = sheetTop + künstliche JS-resize-Events). Aspect-Ratio-Änderung
  = verzerrter Globus; ungerade Viewport-Höhen = Frustum-Bug in
  createPotentiallyVisibleSet (Cesium issue #319, numFrustums negativ).
  Fix: WebView fullscreen (match_parent), opake Sheets verdecken nur.
  KEINE resize-Events, KEINE Höhen-Syncs mehr. Rule: Globus-Höhe NIE ans
  Sheet koppeln.
- **Globe-Vorschaubilder unsichtbar** (Erlebnisse + Trip-Stops): Root Cause
  Commit 928ad11 — `billboard.color` mit Callback-Property. Fix d7fe6c7:
  billboard.color KOMPLETT entfernt (wie im nachweislich funktionierenden
  66b1d94), Fades über `scale` (Wanduhr + markFadeActive), color nur an
  Points. → Geräte-Test ausstehend (fix4/fix5).
- **Back-Pfeil → Dashboard**: closeDetail() deterministisch (2b139c0):
  1. Visibility sofort, 2. POP_BACK_STACK_INCLUSIVE + remove commitNow,
  3. Sheet-Reset HALF. Vorher while-SubPops + commit() mit laufenden
  Fragment-Animationen → "macht nur Änderungen rückgängig".
- **Schmaler Balken Detail/Globus**: paddingTop 24dp → 8dp → 0dp (d7fe6c7);
  zusätzlich Trip-Detail: cardElevation=0 inline (2b139c0, CardView-Schatten
  an der Kante). → Geräte-Test ausstehend.
- **1cm-Globus beim Öffnen** (behoben d1285cb): Drag-Limit-Callback verglich
  top mit peekHeight — falsche Größen, Callback komplett entfernt.

## Entscheidungen
- BottomSheet Material 1.11: `top` ist live (offsetTopAndBottom), KEIN
  translationY. KEINE künstlichen Drag-Limit-Callbacks.
- Feed-Sheet: HALF 0.4 Start, Peek 120dp → Globus fast Vollbild erreichbar.
- Detail-Sheet: HALF 0.38 Start, Peek 88dp, hideable=false.
- COLLAPSED = unterste Position (Peek-Streifen); HALF_EXPANDED = Ratio-Start.
- **GERÄTE-BEWEIS Regel 1**: Billboard.color NICHT modulieren — macht Marker
  auf dem Gerät unsichtbar (auch mit korrektem Color-Objekt). Fade über scale.
- **GERÄTE-BEWEIS Regel 2**: WebView-Höhe NIE an Sheet-Kante koppeln —
  verzerrt den Globus und crasht Cesium (RangeError).
