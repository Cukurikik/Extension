# Cukurikik Extension (Mihon / Aniyomi Style)

Repository ekstensi berbasis **Kotlin + Gradle multi-module** bergaya **Aniyomi / Mihon**. Setiap sumber berada di satu module sendiri dan dikompilasi menjadi file **APK** terpisah secara otomatis di cloud menggunakan **GitHub Actions** — sehingga tidak perlu membebani laptop/HP lokal.

## Daftar Ekstensi

| Module | Nama | Bahasa | Base URL | Keterangan |
|---|---|---|---|---|
| `:src:id:rebahinlk21` | **Rebahin LK21** | `id` | `https://rebahinlk21.lol` | Menggunakan WordPress REST API (`/wp-json/wp/v2/posts`) + ekstraksi iframe |
| `:src:id:muvipro` | **Muvipro Film** | `id` | `https://filmlayarkaca21.xyz` | Family `idmuvi-core` (`schema.org/Movie`), mirror termasuk `indoxxidlix.global`, `lk21layarkaca21film.live`, `idlix.casa`, `klikxxi.stream` |
| `:src:id:kebioskop` | **BioskopKeren** | `id` | `https://bioskopkeren.top` | Kartu `article.bk-kartu` + ekstraksi `data-embed` dan `iframe` |
| `:src:id:drakor` | **Drakor ID** | `id` | `https://drakorid.to` | Kartu `article.movie-list-card`, episode tombol `data-episode` (`?ep=N`) + `iframe` |
| `:src:en:yomi` | **Yomi** | `en` | `https://yomi.to` | Anime berbasis ID AniList, link `/anime/<slug>-<id>` & search `/search?q=` |
| `:src:id:nontonanimeid` | **NontonAnimeID** | `id` | `https://nontonanime.id` | Link `/anime/`, tag genre `.anime-genre-tag` |
| `:src:en:nineanime` | **9anime** | `en` | `https://9anime.ke` | Kartu `a.card-link` + `.card-title`, search `/search?keyword=` |
| `:src:en:aniwatch` | **AniWatch** | `en` | `https://aniwatchtv.ws` | Kartu `div.flw-item, div.item`, search `/search?keyword=` |

> **Catatan Probe:** `miruro.cx`, `anivault.tv/home`, `animeindo.cloud`, `anime-space.org/home/`, dan `gogoanime.id/home` mengembalikan **HTTP 403 (Cloudflare challenge `Just a moment...`)** sehingga belum bisa dibuat module tanpa dukungan anti-bot di aplikasi.

## Struktur Repository

```text
Extension/
├── .github/workflows/
│   └── build_push.yml        # Build APK otomatis via GitHub Actions
├── src/id/
│   ├── rebahinlk21/          # Module Rebahin LK21
│   │   ├── build.gradle
│   │   ├── AndroidManifest.xml
│   │   └── src/eu/kanade/tachiyomi/animeextension/id/rebahinlk21/RebahinLK21.kt
│   └── muvipro/              # Module Muvipro Film
│       ├── build.gradle
│       ├── AndroidManifest.xml
│       └── src/eu/kanade/tachiyomi/animeextension/id/muvipro/Muvipro.kt
├── build.gradle.kts          # Root Gradle config
├── common.gradle             # Konfigurasi bersama APK ekstensi
├── gradle.properties
└── settings.gradle.kts       # Daftar module yang di-build
```

## Cara Build APK

### Otomatis via GitHub Actions (Direkomendasikan)
Setiap kali ada `git push` ke branch `main`:
1. GitHub Actions membangun semua APK, membuat `index.json` / `index.min.json`, lalu mempublikasikannya otomatis ke branch **`repo`**.
2. URL manifest repository untuk ditambahkan di aplikasi Aniyomi/Mihon fork:
   ```text
   https://raw.githubusercontent.com/Cukurikik/Extension/repo/index.min.json
   ```
3. Hasil APK juga bisa diunduh manual dari tab **Actions** → **Build & Publish Extension APKs** → **Artifacts** (`extension-apks`).

### Lokal (Jika ingin build di komputer)
Pastikan sudah terpasang **JDK 17**, **Android SDK (API 34)**, dan **Gradle 8.7+**:
```bash
gradle assembleRelease
```
File APK akan tersedia di `src/id/<nama>/build/outputs/apk/release/`.

## Menambah Ekstensi Baru

1. Buat folder baru `src/id/<id>/` dengan `build.gradle`, `AndroidManifest.xml`, dan file Kotlin sumbernya.
2. Daftarkan module baru di `settings.gradle.kts`:
   ```kotlin
   include(":src:id:<id>")
   ```
3. Commit dan push ke `main` — GitHub Actions akan otomatis membangun APK-nya.