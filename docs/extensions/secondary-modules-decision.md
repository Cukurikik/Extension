# Decision: Status of Secondary `:extensions:*` Modules

**Date:** 2026-12-29  
**Modules covered:**
- `:extensions:manga:xcomic`
- `:extensions:anime:nontonanimeid-my`
- `:extensions:movie:kitanonton`
- `:extensions:anime:donghuanation`

## Decision
**Keep as non-published experimental PoC** (excluded from the primary Aniyomi `src/` APK publication index).

## Rationale
1. **No host integration yet:** `Cukurikik/Hutatsu` (`main` @ `2277dec`) has no references to `IHutatsuExtensionService`, `HutatsuExtensionService`, `extension-api`, or `android:process`. Model A (Headless Extension) remains the default.
2. **Contract separation:** Publishing `:extensions:*` into the same `index.json` as Aniyomi `src/` APKs would confuse clients expecting Aniyomi-compatible extension manifests.
3. **Security prerequisite:** `AIDL-002` in `HutatsuExtensionService.isCallerAllowed()` has now been hardened to require signing certificate verification (`SIGNATURE_MATCH` or `allowedCallerCertSha256`), and `AIDL-003` (`inFlight` race condition) was resolved in PR #2.

## Revisit Criteria
Publish these modules into a **separate** secondary index (e.g., `secondary-index.json`) only when:
- `Cukurikik/Hutatsu` implements the `IHutatsuExtensionService` client binding with explicit host signing certificate pinning.
- End-to-end integration tests verify cross-process AIDL calls, cancellation, and error propagation.
