# Continuation: `add-local-folder-provider` (umgesetzt, noch nicht archiviert)

_Stand 2026-11-30, Branch `feat/add-local-folder-provider` (gepusht), basiert auf `main` `07564841`. Löst keine ältere Notiz ab; `add-ralph-loop-tooling` (Simone) ist unabhängig davon offen._

## Prompt für die nächste Session

> **Erst prüfen lassen, dann ausführen.** Lies diese Datei und `openspec/changes/add-local-folder-provider/` (proposal, design, tasks), prüfe den Stand nur lesend (`git status`, `git log --oneline -8`, `openspec list`) und frag mich, womit wir weitermachen – Vorschläge siehe „Offene Punkte“ (empfohlen: 1 → 2 → 3 → 4 → 5). Ich arbeite jetzt am **Linux-Laptop** mit eigenem `kubectl`. Nichts committen oder pushen, bevor ich zustimme; nie auf `main` pushen.

## Was erledigt ist

Neue Musikquelle **„Lokaler Ordner“**: Der Host wählt am TV-Laptop einen Musikordner, Gäste suchen und liken genau diese Songs, abgespielt wird die Datei im Browser am TV. Warteschlange, Likes, Pause, Skip, Fortschritt, Auto-Refill und Blocklist funktionieren wie bei Spotify. Kein Spotify Premium nötig.

- **Dateien werden nie verändert:** nur lesender Zugriff; die Zuordnung „Datei → Song“ steht in der DB (`local_track`). Die Audiodaten verlassen den Laptop nie.
- **Alle Desktop-Browser (Variante C):** Chrome/Edge merken sich den Ordner (`showDirectoryPicker`, IndexedDB). Firefox/Safari wählen ihn nach einem Neuladen erneut (`<input webkitdirectory>`); das ist ohne neuen Scan sofort wieder da.
- **Erkennung:**
  - sofort über Tags und Dateinamen;
  - danach im Hintergrund über einen **AcoustID-Fingerabdruck** für jeden Song (Chromaprint-WASM im Browser, Lookup im Backend, max. 3/s, partyübergreifender Cache `track_recognition_cache`);
  - live geprüft: ein tagloses `track07.mp3` wurde als „Kevin MacLeod – Monkeys Spinning Monkeys“ erkannt.
- **Gäste sehen nur Songs, die erkannt, abspielbar, vorhanden und nicht doppelt sind.** Der Host korrigiert Namen im Setup und während der Party (Host-Menü „Songs bearbeiten“, `/songs`). Korrekturen gelten nur für diese Party.
- **Start:** Der Player öffnet sich im selben Tab wie das Setup und ist ohne Klick bereit. Die Musik startet mit **Play im Dashboard** (Miriams Entscheidung). Ein Knopf am TV erscheint nur, wenn der Browser Ton blockiert oder nach einem Neuladen.
- **Cover:** aus der Datei (≤ 200 px), sonst Cover Art Archive, sonst Platzhalter.
- **iOS:** „Lokaler Ordner“ im Host-Menü ausgegraut („Nur am Computer möglich“); relative Cover-URLs werden aufgelöst. **Nicht kompiliert** (kein Mac in der Superbox).
- **Backend-Refactor:** die anbieterunabhängigen Queue-/Like-/Fortschritt-Abfragen liegen jetzt in `service/QueueQueries` (Spotify und Lokal nutzen sie).

Tests: Backend 265/265, Frontend 478/478, `ng build` ok, `openspec validate --strict` ok. 31/33 Tasks erledigt.

## Offene Punkte

1. **AcoustID-Secret im Cluster** (vom Linux-Laptop). Der Key wurde in der letzten Session nur als Umgebungsvariable benutzt und ist nirgends gespeichert. Er stand aber im Chat, also am besten auf acoustid.org **neu erzeugen** und dann:
   ```bash
   read -s -p "AcoustID-Key: " K; echo
   kubectl create secret generic acoustid-credentials -n student-it220241 --from-literal=api-key="$K"
   unset K
   ```
   `deployment/k8s/02-backend.yaml` liest ihn optional als `ACOUSTID_API_KEY`. Für Tests in der Devbox: `kubectl cp <datei> devbox-1-0:/workspace/musicvoting/ai/scratch/acoustid.key` (`backend.env` lädt ihn, ohne ihn anzuzeigen).
2. **Browser-Test Firefox, Edge, Safari** (Tasks 1.2 und 8.4): Chromium ist automatisch getestet (`ai/scratch/local-folder-spike/e2e2.mjs`, nur im Superbox-Workspace). Am Linux-Laptop mit Firefox: Port-Forward `kubectl port-forward pod/devbox-1-0 4200:4200 8080:8080`, Party mit „Lokaler Ordner“, Ordner wählen, als Gast hinzufügen, Play/Pause/Skip im Dashboard, TV-Seite neu laden („Musikordner erneut wählen“). Fingerprint-Testseite: https://claude.ai/artifact/Uj5qvwvqTEPe8YsRSqPLYD (Ergebnisse landen in deren Datenbank).
3. **iOS kompilieren** auf einem Mac (Xcode, ⌘U). Alternative: GitHub-Workflow auf macOS-Runner (noch nicht gebaut).
4. **PR** `feat/add-local-folder-provider` → `main`. Nach dem Merge deployt der Workflow. `01-postgres.yaml` enthält die neuen Tabellen; die DB im Cluster wird beim Deploy ohnehin neu initialisiert.
5. **Change archivieren** (`/opsx:archive`), sobald 1–3 erledigt sind → neue Spec `openspec/specs/local-library/`, Änderungen in `party`, `host`, `search`.
6. Später, eigener Change: **`add-ai-track-cleanup`** (kleines Modell räumt chaotische Namen auf, die AcoustID nicht kennt).

## Hinweise für die Devbox

- Das Devbox-Image hat noch Java 21 / Node 22. Java 25 / Node 26 liegen in `ai/scratch/toolchain/` und werden in jedem `dbx`-Aufruf mit `. ai/scratch/toolchain/env.sh` geladen. Tests: `ai/scratch/toolchain/btest.sh` und `ftest.sh`. Lokale PostgreSQL 19: `ai/scratch/postgres/pg.sh start`.
- `ng serve` merkt Dateiänderungen auf dem NFS-Workspace nicht; nach Änderungen neu starten. Server per PID beenden, nie `pkill -f` (beendet die eigene `dbx`-Shell).
- Nie `select *` auf `party` (gibt das Spotify-Refresh-Token aus).
