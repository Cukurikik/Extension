# AIDL / IPC Architecture Audit (`Extension`)

**Audit Date:** 2026-12-29  
**Repository:** `Cukurikik/Extension` (`chore/audit-reports-and-ci-notice`)  
**Host Reference:** `Cukurikik/Hutatsu` (`main` @ `2277dec`)

## 1. Decision: Preserve Model A (Headless Extension)
`Cukurikik/Hutatsu` contains **zero references** to `IHutatsuExtensionService`, `HutatsuExtensionService`, `extension-api`, or `android:process` across all `.kt`, `.xml`, and `.gradle*` files.

Therefore, the `extension-api` AIDL/Binder secondary APK mechanism and the 4 modules under `extensions/` (`xcomic`, `nontonanimeid-my`, `kitanonton`, `donghuanation`) are **unintegrated experimental PoCs**. They must **not** be treated as production-ready or mandatory for existing extensions.

## 2. Confirmed Findings

| ID | File & Line | Severity | Summary |
|---|---|---|---|
| `AIDL-001` | `Cukurikik/Hutatsu` (repo-wide) | **High** | Host does not discover, bind, or execute `com.hutatsu.extension.BIND_SERVICE` / `IHutatsuExtensionService`. |
| `AIDL-002` | `extension-api/.../HutatsuExtensionService.kt:56-61` | **High** | `isCallerAllowed()` checks `pkg == "com.hutatsu.app" \|\| pkg.startsWith("com.hutatsu.app.") \|\| pkg == packageName` without APK signing certificate verification. Any app matching that package prefix can invoke exported services (`android:exported="true"`). |
| `AIDL-003` | `extension-api/.../HutatsuExtensionService.kt:103,106` | **Medium** | `inFlight[requestId] = job` runs after `scope.launch { ... }` starts; a fast-completing coroutine can call `inFlight.remove(requestId)` before insertion, leaking the `Job` reference. Reusing `requestId` also overwrites without cancelling the previous job. |
| `AIDL-004` | `extensions/manga/xcomic/src/main/AndroidManifest.xml:25-32` | **Informational** | Declares `android:process=":ext"`, which isolates crashes/memory but is **not** a security sandbox because the process shares the APK's UID and permissions. |
