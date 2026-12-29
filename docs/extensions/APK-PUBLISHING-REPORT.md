# APK Publishing Report (`Extension`)

**Audit Date:** 2026-12-29  
**Repository:** `Cukurikik/Extension` (`main` @ `b1c75af` + `build_push.yml` notice step)

## 1. Published Artifacts (`src/` — Aniyomi-Compatible)
- `.github/workflows/build_push.yml` collects release APKs from `src/*/*/build/outputs/apk/release/*.apk` and indexes `src/*/*/build.gradle`.
- Output published to the `repo` branch:
  - `repo-out/apk/*.apk` (8 Aniyomi APK modules)
  - `repo-out/icon/*.png`
  - `repo-out/index.json` & `repo-out/index.min.json`
  - `repo-out/repo.json` (with consistent SHA-256 signing fingerprint)
- Preserved from previous `repo` branch when present: `mirrors.json`, `health-report.json`.

## 2. Non-Published Secondary Modules (`extensions/`)
- The 4 modules under `extensions/` (`:extensions:manga:xcomic`, `:extensions:anime:nontonanimeid-my`, `:extensions:movie:kitanonton`, `:extensions:anime:donghuanation`) are built by `assembleRelease` but **excluded from the Aniyomi `src/` index**.
- Added an explicit CI notice step (`Report secondary extensions/ APK modules`) in `build_push.yml` so these APKs are logged rather than silently ignored.
- `:extension-api` is an AIDL contract library and does not produce an APK.

## 3. Signing & Verification
- Release signing secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) are enforced on `main` pushes.
- Pull requests fall back to debug signing for build verification.
- `zipalign` and `apksigner verify --verbose` (v1/v2/v3) run in CI when Android `build-tools` is available.
