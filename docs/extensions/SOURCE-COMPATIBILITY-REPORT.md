# Source Compatibility Report (`Extension`)

**Audit Date:** 2026-12-29  
**Repository:** `Cukurikik/Extension` (`main` @ `b1c75af`)

## Cross-Repository Overlap
Two target websites currently have separate implementations in both ecosystems:
- `drakorid.to`: `hutatsu-extensions/providers/drakor.js` (QuickJS) and `Extension/:src:id:drakor` (Aniyomi Kotlin APK).
- `rebahinlk21.lol`: `hutatsu-extensions/providers/rebahinlk21.js` (QuickJS) and `Extension/:src:id:rebahinlk21` (Aniyomi Kotlin APK).

These are kept separate by design because Hutatsu-native JS providers do not require APK installation, while `Extension` serves Aniyomi-compatible APK clients.

## Module Classification
- **Published Aniyomi APKs (`src/`):** 8 modules (`rebahinlk21`, `muvipro`, `kebioskop`, `drakor`, `nontonanimeid`, `yomi`, `nineanime`, `aniwatch`).
- **Secondary PoC APKs (`extensions/`):** 4 modules (`xcomic`, `nontonanimeid-my`, `kitanonton`, `donghuanation`) — built by `assembleRelease`, reported in CI notice, not indexed in Aniyomi `index.json`.
- **Shared Libraries:** `:core`, `:lib`, `:media-runtime`, `:extension-api`.
