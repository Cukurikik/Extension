# Kotlin Module Inventory (`Extension`)

**Audit Date:** 2026-12-29  
**Repository:** `Cukurikik/Extension` (`main` @ `b1c75af`)

## Gradle Modules (`settings.gradle.kts`)

| Module | Type | Published by `build_push.yml`? | Notes |
|---|---|---|---|
| `:core` | Shared library | N/A (tested via `:core:test`) | Core models/utilities |
| `:lib` | Shared Android library | N/A (tested via `:lib:testDebugUnitTest`) | Shared launcher icon & helpers |
| `:media-runtime` | Shared Android library | N/A (tested via `:media-runtime:testDebugUnitTest`) | Media runtime support |
| `:extension-api` | AIDL contract library | **No** | Contract for secondary APK extensions |
| `:src:id:rebahinlk21` | Aniyomi APK extension | **Yes** | Collected by `find src ...` |
| `:src:id:muvipro` | Aniyomi APK extension | **Yes** | Collected by `find src ...` |
| `:src:id:kebioskop` | Aniyomi APK extension | **Yes** | Collected by `find src ...` |
| `:src:id:drakor` | Aniyomi APK extension | **Yes** | Collected by `find src ...` |
| `:src:id:nontonanimeid` | Aniyomi APK extension | **Yes** | Collected by `find src ...` |
| `:src:en:yomi` | Aniyomi APK extension | **Yes** | Collected by `find src ...` |
| `:src:en:nineanime` | Aniyomi APK extension | **Yes** | Collected by `find src ...` |
| `:src:en:aniwatch` | Aniyomi APK extension | **Yes** | Collected by `find src ...` |
| `:extensions:manga:xcomic` | Secondary APK module | **No (SILENTLY OMITTED)** | Built by `assembleRelease`, excluded by `build_push.yml` (`src/` filter) |
| `:extensions:anime:nontonanimeid-my` | Secondary APK module | **No (SILENTLY OMITTED)** | Built by `assembleRelease`, excluded by `build_push.yml` (`src/` filter) |
| `:extensions:movie:kitanonton` | Secondary APK module | **No (SILENTLY OMITTED)** | Built by `assembleRelease`, excluded by `build_push.yml` (`src/` filter) |
| `:extensions:anime:donghuanation` | Secondary APK module | **No (SILENTLY OMITTED)** | Built by `assembleRelease`, excluded by `build_push.yml` (`src/` filter) |

## CI/CD Finding (`build_push.yml`)

- Line 67: `find src -path "*/build/outputs/apk/release/*.apk" -exec cp {} repo-out/apk/ \;`
- Line 165: `build_files = sorted(glob.glob("src/*/*/build.gradle"))`

All 4 modules under `extensions/` use `build.gradle.kts` and live outside `src/`. They are **built** by `assembleRelease` but **never collected, validated, indexed, or published** to the `repo` branch.
