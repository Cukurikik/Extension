# Gradle Build & Publishing Report (`Extension`)

**Audit Date:** 2026-12-29  
**Commit:** `main` @ `b1c75af`

## 1. Workflow Audited
- File: `.github/workflows/build_push.yml`
- Test & build command:
  ```bash
  ./gradlew :core:test :lib:testDebugUnitTest :media-runtime:testDebugUnitTest assembleRelease --stacktrace
  ```
- Release keystore: enforced on `main` pushes (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`); falls back to debug signing on PRs.

## 2. Publishing Gap (`src/` vs `extensions/`)
- **Collected & published (8 Aniyomi APK modules under `src/`):**
  - Line 67: `find src -path "*/build/outputs/apk/release/*.apk" -exec cp {} repo-out/apk/ \;`
  - Line 165: `build_files = sorted(glob.glob("src/*/*/build.gradle"))`
- **Built but NOT collected, validated, indexed, or published (4 secondary APK modules under `extensions/`):**
  - `:extensions:manga:xcomic` (`build.gradle.kts`)
  - `:extensions:anime:nontonanimeid-my` (`build.gradle.kts`)
  - `:extensions:movie:kitanonton` (`build.gradle.kts`)
  - `:extensions:anime:donghuanation` (`build.gradle.kts`)
- **Library module:** `:extension-api` (AIDL contract library, not an APK).

## 3. Recommended Pipeline Fix
1. Keep the existing Aniyomi `src/` publishing pipeline (`repo-out/index.json`, `index.min.json`, `repo.json`) untouched so existing Aniyomi clients are not broken.
2. Add a separate collection/validation step (or dedicated release artifact/index) for `:extensions:*` secondary APK modules if they are intended for release, or explicitly document them as PoC/non-published modules.

## 4. Local Build Environment Limitation
- Running `./gradlew :core:test :lib:testDebugUnitTest :media-runtime:testDebugUnitTest --no-daemon` in this VM downloaded Gradle `9.3.1` and then failed with `HTTP 429 Too Many Requests` from `repo.maven.apache.org` while resolving `org.jetbrains.kotlin:kotlin-gradle-plugin:1.9.24`.
- Re-run in GitHub Actions CI or an environment with a cached Gradle home / unthrottled Maven mirror.
