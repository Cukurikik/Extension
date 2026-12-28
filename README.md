# Cukurikik Extension (Aniyomi)

Repository ekstensi berbasis **Kotlin + Gradle multi-module** khusus untuk **Aniyomi** (ekstensi anime/video — **bukan** Mihon manga). Setiap sumber berada pada modul terpisah, berbagi pustaka inti di `:lib`, dan dikompilasi menjadi APK otomatis melalui **GitHub Actions**.

## Daftar Ekstensi

| Module | Nama | Bahasa | Base URL Default | Versi & Fitur Produksi |
|---|---|---|---|---|
| `:src:id:rebahinlk21` | **Rebahin LK21** | `id` | `https://rebahinlk21.lol` | `v14.4`: WP REST filter + sort filter + mirror kustom + rate limit/retry/Cloudflare + diagnostik host |
| `:src:id:muvipro` | **Muvipro Film** | `id` | `https://filmlayarkaca21.xyz` | `v14.4`: AJAX tab `idmuvi-core` + 5 preset mirror + mirror kustom + filter genre/urutan |
| `:src:id:kebioskop` | **BioskopKeren** | `id` | `https://bioskopkeren.top` | `v14.4`: Multi-server `data-embed` + filter genre/urutan + mirror kustom + diagnostik host |
| `:src:id:drakor` | **Drakor ID** | `id` | `https://drakorid.to` | `v14.4`: Endpoint live `/trending.html` & `/list/$page` + filter + episode fallback + mirror kustom |
| `:src:id:nontonanimeid` | **NontonAnimeID** | `id` | `https://nontonanime.id` | `v14.4`: Endpoint live `/trending` & `/` + decode `/stream/v2/` + filter + mirror kustom |
| `:src:en:yomi` | **Yomi** | `en` | `https://yomi.to` | `v14.4`: Backend JSON API live `api.tenrai.org/v1` + episode `/watch/<malId>/<ep>` |
| `:src:en:nineanime` | **9anime** | `en` | `https://9anime.ke` | `v14.4`: Endpoint live `/statuses/ongoing/` & `/page/$page` + decode `/stream/embed/` |
| `:src:en:aniwatch` | **AniWatch** | `en` | `https://aniwatchtv.ws` | `v14.4`: Selektor live `div.flw-item` + paginasi + filter browse + mirror kustom + diagnostik host |

> **Catatan:** Seluruh ekstensi kini dilengkapi `network.client` (dengan dukungan Cloudflare bawaan), `rateLimit(3 req/detik)`, timeout, retry otomatis (`429/502/503/504`), deteksi tantangan Cloudflare (pesan error mengarahkan ke WebView), dan **Custom Base URL (Mirror)** di pengaturan ekstensi Aniyomi. Pada branch `main`, CI **mewajibkan** secret keystore rilis dan memvalidasi otomatis manifest, APK, serta `index.json` sebelum publish.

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

Hasil APK berada di `src/<lang>/<module>/build/outputs/apk/release/aniyomi-<lang>.<module>-v14.<version>-release.apk`.

## Pemecahan Masalah Pemasangan di Perangkat

1. **Error konflik tanda tangan / `App not installed`:** Hapus pemasangan ekstensi versi lama terlebih dahulu (terutama yang pernah ditandatangani dengan keystore debug berbeda atau package lama seperti `id.yomi`, `id.aniwatch`, `id.nineanime`, `id.drakorid`), lalu pasang ulang APK rilis terbaru dari branch `repo`.
2. **Versi ekstensi Aniyomi:** Seluruh APK memakai format `versionName = 14.<extVersionCode>` agar cocok dengan `extensions-lib:14` dan seluruh APK ditandatangani dengan skema v1, v2, dan v3 plus ikon peluncur (`@mipmap/ic_launcher` & `@mipmap/ic_launcher_round`).
3. **Diblokir Google Play Protect / sumber tidak dikenal:** Pastikan izin pemasangan dari aplikasi Aniyomi/File Manager aktif, dan pada perangkat Android 14+ periksa peringatan Play Protect bila muncul.

## URL Manifest Repository Aniyomi

```text
https://raw.githubusercontent.com/Cukurikik/Extension/repo/index.min.json
```

Skrip CI menghasilkan `repo.json` (metadata + fingerprint SHA-256 sertifikat penandatangan yang dibaca Aniyomi saat menambahkan repository), `icon/<pkg>.png`, serta `index.json`/`index.min.json` dengan `id` numerik Long standar Aniyomi (`MD5("${name.lowercase()}/$lang/$versionId")`, 8 byte big-endian di-mask `Long.MAX_VALUE`) dan `baseUrl` langsung dari setiap modul.

## Menambah Ekstensi Baru

1. Buat folder `src/<lang>/<id>/` dengan `build.gradle`, `AndroidManifest.xml`, dan file sumber Kotlin yang mewarisi `BaseHttpAnimeSource` atau `BaseParsedAnimeSource`.
2. Pastikan `pkgNameSuffix` sama dengan `<lang>.<id>` dan konstanta `baseUrl` atau `DEFAULT_BASE_URL` tertulis jelas agar terbaca generator `index.json`.
3. Daftarkan modul di `settings.gradle.kts` (`include(":src:<lang>:<id>")`).
4. Commit dan push ke `main`.