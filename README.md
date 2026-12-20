# Doom — X Lists untuk Android TV

Aplikasi Android TV yang membuka X langsung di WebView, dibuat untuk alur menonton dari Lists: buka X → Lists → pilih list → ketuk video → gulir video berikutnya dari algoritma.

Application ID Android: `com.ishar.doom` (versi 1.0.14, versionCode 15). Aplikasi tidak memakai API privat X; login dilakukan langsung di situs X di dalam WebView dan cookie disimpan oleh WebView di perangkat.

## Remote dan pointer

- Aplikasi hanya untuk Android TV/Google TV (Leanback). Saat dibuka, langsung masuk ke `https://x.com/home`.
- Pointer virtual: tekan OK dua kali dalam 2 detik untuk mengaktifkan atau mematikan pointer; tekan OK sekali bekerja setelah 2 detik.
- Video terbuka fullscreen; tombol Back dari pemutar mengembalikan timeline yang dibekukan.

## Pemutar dan status

- Fullscreen permanen sejak aplikasi dibuka (dengan fallback fullscreen khusus pemutar).
- Pemutar native (1.0.12): saat video dibuka di viewer, aplikasi mencoba memutarnya di ExoPlayer (decoder hardware saja, H264 max 1080p, cookie WebView diteruskan); gagal → video tetap jalan di pemutar halaman (fallback pageOnly per video). Back dari pemutar native kembali ke halaman di posisi yang sama.
- Status penonton disimpan lewat URL dan diperbarui dengan heartbeat 12 detik; bfcache aktif. Jika proses renderer mati, aplikasi dibuka lagi di URL + posisi scroll terakhir.
- Tidak ada DNS/proxy khusus di dalam aplikasi; memakai koneksi internet dan DNS normal perangkat.

## Config remote, mode aman, dan update dalam aplikasi (1.0.14)

- Config selector (1.0.14): angka-angka otomasi halaman X (jalur viewer, kedalaman cari snap, ambang visibilitas, batas volume) tinggal di `config/selectors-v1.json` berversi di repo ini; aplikasi mengunduhnya saat start (cache lokal, fallback ke config bawaan bila offline/gagal) dan hanya memakai bila SHA-256 cocok dengan `config/selectors-v1.json.sha256` dan versinya tidak lebih lama. Bila X mengubah DOM, cukup update config di repo — tanpa rilis APK baru.
- Mode aman (1.0.14): bila renderer mati 3x dalam 60 detik, atau aplikasi crash 3x dalam 60 detik, aplikasi masuk mode aman — pemutar native mati, WebView polos tanpa otomasi JS, dengan tombol "Coba lagi" dan "Kembali ke mode normal". Tidak ada loop recreate tanpa henti.
- Update dalam aplikasi (1.0.14): aplikasi cek rilis terbaru repo ini (ryuzar18/Doom) saat start; bila ada versi lebih baru, tawaran "Unduh & pasang" muncul. APK hanya diunduh dari repo ini, SHA-256 diverifikasi terhadap `.sha256` di rilis yang sama, baru lalu diminta instal — tidak ada auto-install.

## Build dan tes

Dengan Android SDK terpasang dan `ANDROID_HOME` menunjuk ke SDK, jalankan dari direktori proyek:

```bash
./gradlew assembleTvDebug testTvDebugUnitTest
```

APK debug dibuat di `app/build/outputs/apk/tv/debug/app-tv-debug.apk`. Tes unit: 67/67 pada 1.0.14 (41 lama + 26 baru: 10 SelectorConfig, 4 SafeMode, 10 AppUpdate, 2 XPageAutomation).

Build rilis memakai flavor tv saja (`assembleTvRelease`): APK hanya berisi `lib/armeabi-v7a`, untuk TV 32-bit. Entri Leanback-nya `TvActivity`, subclass `MainActivity` tanpa logika baru. Workflow juga menerbitkan GitHub Release `v1.0.14` berisi `Doom_v1_0_14.apk` dan `Doom_v1_0_14.apk.sha256` untuk update dalam aplikasi.

## Lisensi

- Repo ini tidak berisi file LICENSE: tidak ada lisensi open-source yang diberikan untuk kode aplikasi ini.
- Tidak ada kode library pihak ketiga yang disertakan di dalam tree repo ini (tidak ada folder `libs`, tidak ada file `.jar`/`.aar` untuk aplikasi — satu-satunya `.jar` adalah `gradle-wrapper.jar`, perkakas build Gradle). Dependensi yang dipakai (AndroidX Compose, WebKit, dan lainnya) dideklarasikan di `app/build.gradle.kts` dan diunduh dari Maven saat build; lisensi masing-masing library tersebut tidak tercantum di repo ini.

## Konten

- Tidak ada file video atau media lain yang dibundel di repo ini; satu-satunya gambar di dalam repo adalah artwork aplikasi sendiri (ikon launcher dan banner TV di `app/src/main/res`).
- Aplikasi memuat X di dalam WebView (langsung ke `https://x.com/home`); konten yang tampil milik X dan para penggunanya. Aplikasi tidak menyalin atau mendistribusikan ulang konten tersebut.
