# Tasks: Fingerprint only unknown songs, with an expiring cache

## 1. Backend
- [x] 1.1 Skip the lookup for named songs and after a host correction (D1), with tests
- [x] 1.2 Let cache entries expire and add the matcher version: entity, service, `setup.sql`, k8s ConfigMap (D2), with tests
- [x] 1.3 Choose the recording by names, duration and sources (D3), with the "Hello" case as test
- [x] 1.4 Rank albums and check covers (D4), with the "Super Trouper" case as test
- [x] 1.5 Find named duplicates by artist, title and duration (D5), with tests

## 2. Frontend
- [x] 2.1 Show "Die Erkennung läuft weiter, …" only while lookups are pending, with tests

## 3. Docs and verification
- [x] 3.1 Update `database-schema.md`, `anleitung.md` and the frontend README
- [x] 3.2 Backend and frontend tests green, `openspec validate fingerprint-only-unknown-songs --strict`
- [x] 3.3 Live check with the real folder: "Musik.mp3" is Adele – Hello
