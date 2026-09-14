# Placestracker — Projekt-Memory

## Bugs (Verlauf)
- **Globe-Vorschaubilder unsichtbar** (Erlebnisse + Trip-Stops): Root Cause
  Commit 928ad11 — `billboard.color` mit Callback-Property. Fix d7fe6c7:
  billboard.color KOMPLETT entfernt (wie im nachweislich funktionierenden
  66b1d94), Fades über `scale` (Wanduhr + markFadeActive), color nur an
  Points. → Geräte-Test ausstehend.
- **Schmaler Balken Detail/Globus**: paddingTop 24dp (f1e2546) → 8dp → 0dp
  (d7fe6c7). Hero beginnt bündig an der Sheet-Kante.
- **Zurück-Pfeil → Dashboard**: inline-Pfeile + System-Back rufen jetzt
  closeDetail() (4b70c24 + d7fe6c7). Kein innerer BackStack-Pop mehr.
- **1cm-Globus beim Öffnen** (behoben d1285cb): Drag-Limit-Callback verglich
  top mit peekHeight — falsche Größen, Callback komplett entfernt.

## Entscheidungen
- BottomSheet Material 1.11: `top` ist live (offsetTopAndBottom), KEIN
  translationY. KEINE künstlichen Drag-Limit-Callbacks.
- Feed-Sheet: HALF 0.4 Start, Peek 120dp → Globus fast Vollbild erreichbar.
- Detail-Sheet: HALF 0.38 Start, Peek 88dp, hideable=false.
- COLLAPSED = unterste Position (Peek-Streifen); HALF_EXPANDED = Ratio-Start.
- **GERÄTE-BEWEIS Regel**: Billboard.color NICHT modulieren — macht Marker
  auf dem Gerät unsichtbar (auch mit korrektem Color-Objekt). Fade über scale.
