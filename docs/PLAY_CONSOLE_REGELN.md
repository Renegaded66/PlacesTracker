# Play Console: Regeln fuer dieses Projekt

Kurzfassung der Regeln aus `/root/PLAY_CONSOLE_POLICY.md`. Verbindlich.

1. **Nichts in der Play Console tun, ohne dass Devon es ausdruecklich anweist.**
   Kein Release, kein Upload, kein Edit-Commit, keine Aenderung an Tracks,
   Listings, Screenshots, Test-Tracks, Keys oder Bewertungen. Lesende Abfragen
   sind erlaubt.
2. **Nach der Anweisung erneut bestaetigen.** Vor der ersten schreibenden
   Aenderung: App, versionCode, Track, Release-Name und Texte nennen und auf
   ein ausdrueckliches "ja" warten.
3. **Keine AAB/Release-APK auf Verdacht bauen.** Nur wenn ein Upload verlangt
   wurde (Speicherplatz). Tests laufen ueber Unit-Tests/Debug-Builds.
4. **Upload-Keys** liegen in `/root/android-app-keys`; nie in Chats, nie ins Repo.
5. Service-Account: `/root/.secrets/play-publisher.json`,
   Skripte: `~/.hermes/scripts/play_api.py`, `play_release.py` (`--package` Pflicht).
