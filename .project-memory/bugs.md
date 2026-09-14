# Placestracker — Projekt-Memory

## Bugs (offen gelöst)
- **Globe-Vorschaubilder unsichtbar** (Erlebnisse + Trip-Stops): Nach Commit 928ad11
  (`billboard.color = fadeInAlpha(...)` — liefert Number statt Cesium.Color) weigerte
  sich Cesium, die Billboards zu zeichnen. Fix-Versuch 7411e59 (fadeInWhiteAlpha)
  reparierte die Property, reichte aber laut Gerätetest nicht. → Nächster Schritt:
  Billboard-Aufbau exakt auf den nachweislich funktionierenden Stand (66b1d94,
  "Das hat mal funktioniert") zurückschrauben: KEIN color/scale-Callback am Billboard.
- **Schmaler Balken Detail-Fragment/Globus**: fragment_entry_detail und
  fragment_trip_detail haben paddingTop (erst 24dp aus f1e2546, dann 8dp von mir) —
  der Streifen zwischen Sheet-Oberkante und Hero zeigt den Fragment-Hintergrund.
  → paddingTop=0, Hero bündig bis zur Sheet-Kante (wie vor f1e2546).
- **Zurück-Pfeil → Dashboard**: inline-Pfeile jetzt auf closeDetail() umgestellt
  (4b70c24); System-Back im FeedFragment ruft aber noch handleBack() → nur Pop.
  → handleBack auf closeDetail-äquivalent prüfen.

## Entscheidungen
- BottomSheet in Material 1.11: `top` ist live (offsetTopAndBottom), KEIN
  translationY. Keine künstlichen Drag-Limit-Callbacks (waren Ursache des
  1cm-Globus-Bugs — Bedingung verglich top mit peekHeight, falsch).
- Feed-Sheet: HALF 0.4 beim Start, Peek 120dp → Globus fast Vollbild erreichbar.
- Detail-Sheet: HALF 0.38 beim Öffnen, Peek 88dp, hideable=false.
- Sheet-Zustände: COLLAPSED = unterste Position (= Peek-Streifen), NICHT Standard.
  HALF_EXPANDED = Ratio-Position (Start).
