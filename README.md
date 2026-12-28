# Cukurikik Extension (Aniyomi)

Repository ekstensi berbasis **Kotlin + Gradle multi-module** khusus untuk **Aniyomi** (ekstensi anime/video — **bukan** Mihon manga). Setiap sumber berada pada modul terpisah, berbagi pustaka inti di `:lib`, dan dikompilasi menjadi APK otomatis melalui **GitHub Actions**.

## Daftar Ekstensi

| Module | Nama | Bahasa | Base URL | Status Extractor Video |
|---|---|---|---|---|
| `:src:id:rebahinlk21` | **Rebahin LK21** | `id` | `https://rebahinlk21.lol` | **Prioritas utama (end-to-end)**: WP REST filter + sort filter + `StreamExtractorPipeline` + unit test |
| `:src:id:muvipro` | **Muvipro Film** | `id` | `https://filmlayarkaca21.xyz` | Pipeline `:lib` + preferensi mirror (`indoxxidlix.global`, `lk21layarkaca21film.live`, `idlix.casa`, `klikxxi.stream`) |
| `:src:id:kebioskop` | **BioskopKeren** | `id` | `https://bioskopkeren.top` | Pipeline `:lib` (menunggu validasi host embed live per situs) |
| `:src:id:drakor` | **Drakor ID** | `id` | `https://drakorid.to` | Pipeline `:lib` (menunggu validasi host embed live per situs) |
| `:src:en:yomi` | **Yomi** | `en` | `https://yomi.to` | Pipeline `:lib` + selektor kartu ketat + paginasi |
| `:src:id:nontonanimeid` | **NontonAnimeID** | `id` | `https://nontonanime.id` | Pipeline `:lib` + selektor kartu ketat + paginasi |
| `:src:en:nineanime` | **9anime** | `en` | `https://9anime.ke` | Pipeline `:lib` + paginasi |
| `:src:en:aniwatch` | **AniWatch** | `en` | `https://aniwatchtv.ws` | Pipeline `:lib` + paginasi |

> **Catatan:** Beberapa situs target dapat mengaktifkan tantangan Cloudflare atau mengganti domain/host embed sewaktu-waktu. Seluruh ekstensi kini memakai `network.cloudflareClient` dan header peramban realistis melalui `:lib`.

## Struktur Repository

```text
Extension/
├── .github/workflows/
│   └── build_push.yml        # Build APK, jalankan unit test, & buat index.json / index.min.json
├── lib/                      # Modul bersama: base source, Cloudflare client, parser WP, & extractor video
│   └── src/
│       ├── main/kotlin/...   # BaseAnimeSource, ExtensionUtils, WpPostsParser, JsUnpacker, Extractors
│       └── test/kotlin/...   # Unit test JVM (ID Aniyomi, parser WP, pipeline extractor + MockWebServer)
├── src/
│   ├── en/
│   │   ├── aniwatch/         # Module AniWatch
│   │   ├── nineanime/        # Module 9anime
│   │   └── yomi/             # Module Yomi
│   └── id/
│       ├── drakor/           # Module Drakor ID
│       ├── kebioskop/        # Module BioskopKeren
│       ├── muvipro/          # Module Muvipro Film (dengan preferensi mirror)
│       ├── nontonanimeid/    # Module NontonAnimeID
│       └── rebahinlk21/      # Module Rebahin LK21 (prioritas utama)
├── build.gradle.kts          # Root Gradle config
├── common.gradle             # Konfigurasi bersama APK ekstensi (applicationId & signing)
├── gradle.properties
├── gradlew                   # Gradle wrapper untuk build lokal yang reproducible
├── LICENSE                   # Lisensi MIT
└── settings.gradle.kts       # Daftar seluruh module
```

## Konfigurasi Keystore Rilis (GitHub Secrets)

Agar pembaruan APK tidak terkena error *signature mismatch* di Aniyomi, buat satu keystore rilis permanen lalu simpan ke **GitHub Repository Settings → Secrets and variables → Actions**:

```bash
keytool -genkeypair -v -keystore release.jks -alias extension -keyalg RSA -keysize 2048 -validity 10000
base64 -w 0 release.jks   # Salin hasilnya ke secret KEYSTORE_BASE64
```

Secret yang dibaca oleh workflow:
- `KEYSTORE_BASE64`: isi file `release.jks` dalam format base64
- `KEYSTORE_PASSWORD`: password keystore
- `KEY_ALIAS`: alias kunci (mis. `extension`)
- `KEY_PASSWORD`: password kunci

Jika secret belum diset (misalnya pada PR dari fork atau build lokal), build otomatis memakai keystore debug lokal sebagai fallback dan menampilkan peringatan di log CI.

## Build & Pengujian Lokal

Gunakan Gradle wrapper yang sudah tersedia:

```bash
./gradlew :lib:testDebugUnitTest assembleRelease
```

Hasil APK berada di `src/<lang>/<module>/build/outputs/apk/release/aniyomi-<lang>.<module>-v1.4.<version>-release.apk`.

## URL Manifest Repository Aniyomi

```text
https://raw.githubusercontent.com/Cukurikik/Extension/repo/index.min.json
```

Skrip CI menghasilkan `id` numerik Long standar Aniyomi (`MD5("${name.lowercase()}/$lang/$versionId")`, 8 byte big-endian di-mask `Long.MAX_VALUE`) dan mengisi `baseUrl` langsung dari setiap modul.

## Menambah Ekstensi Baru

1. Buat folder `src/<lang>/<id>/` dengan `build.gradle`, `AndroidManifest.xml`, dan file sumber Kotlin yang mewarisi `BaseHttpAnimeSource` atau `BaseParsedAnimeSource`.
2. Pastikan `pkgNameSuffix` sama dengan `<lang>.<id>` dan konstanta `baseUrl` atau `DEFAULT_BASE_URL` tertulis jelas agar terbaca generator `index.json`.
3. Daftarkan modul di `settings.gradle.kts` (`include(":src:<lang>:<id>")`).
4. Commit dan push ke `main`.