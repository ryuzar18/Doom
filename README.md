# Doom — X Lists untuk Android TV

Aplikasi Android TV yang membuka X langsung di WebView, dibuat untuk alur menonton dari Lists: buka X → Lists → pilih list → ketuk video → gulir video berikutnya dari algoritma.

Application ID Android: `com.ishar.doom` (versi 1.0.10, versionCode 11). Aplikasi tidak memakai API privat X; login dilakukan langsung di situs X di dalam WebView dan cookie disimpan oleh WebView di perangkat.

## Remote dan pointer

- Aplikasi hanya untuk Android TV/Google TV (Leanback). Saat dibuka, langsung masuk ke `https://x.com/home`.
- Pointer virtual: tekan OK dua kali dalam 2 detik untuk mengaktifkan atau mematikan pointer; tekan OK sekali bekerja setelah 2 detik.
- Video terbuka fullscreen; tombol Back dari pemutar mengembalikan timeline yang dibekukan.

## Pemutar dan status

- Fullscreen permanen sejak aplikasi dibuka (dengan fallback fullscreen khusus pemutar).
- Status penonton disimpan lewat URL dan diperbarui dengan heartbeat 12 detik; bfcache aktif.
- Tidak ada DNS/proxy khusus di dalam aplikasi; memakai koneksi internet dan DNS normal perangkat.

## Build dan tes

Dengan Android SDK terpasang dan `ANDROID_HOME` menunjuk ke SDK, jalankan dari direktori proyek:

```bash
./gradlew assembleDebug testDebugUnitTest
```

APK debug dibuat di `app/build/outputs/apk/debug/app-debug.apk`. Tes unit: 28/28 pada 1.0.10.

## Lisensi

- Repo ini tidak berisi file LICENSE: tidak ada lisensi open-source yang diberikan untuk kode aplikasi ini.
- Tidak ada kode library pihak ketiga yang disertakan di dalam tree repo ini (tidak ada folder `libs`, tidak ada file `.jar`/`.aar` untuk aplikasi — satu-satunya `.jar` adalah `gradle-wrapper.jar`, perkakas build Gradle). Dependensi yang dipakai (AndroidX Compose, WebKit, dan lainnya) dideklarasikan di `app/build.gradle.kts` dan diunduh dari Maven saat build; lisensi masing-masing library tersebut tidak tercantum di repo ini.

## Konten

- Tidak ada file video atau media lain yang dibundel di repo ini; satu-satunya gambar di dalam repo adalah artwork aplikasi sendiri (ikon launcher dan banner TV di `app/src/main/res`).
- Aplikasi memuat X di dalam WebView (langsung ke `https://x.com/home`); konten yang tampil milik X dan para penggunanya. Aplikasi tidak menyalin atau mendistribusikan ulang konten tersebut.
