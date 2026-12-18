# Scrolling — TikTok untuk Android TV

Aplikasi Android TV yang membuka situs TikTok publik langsung di feed **For You** melalui WebView. Aplikasi tidak mengekstrak feed, memakai API privat, membuat JavaScript bridge, atau mengubah volume sistem.

Application ID Android saat ini adalah `com.cue.scrolling`. Karena berbeda dari paket sebelumnya `com.cue.xtv`, Android memasang build ini sebagai aplikasi terpisah; cookie dan sesi login WebView lama tidak dipindahkan otomatis.

## Remote dan fokus

- Aplikasi hanya ditujukan untuk Android TV/Google TV dan memerlukan launcher Leanback. Saat dibuka, langsung masuk ke `https://www.tiktok.com/` tanpa menu layanan atau pilihan mode.
- Saat pointer virtual mati, tombol arah tetap diteruskan ke situs; tahan kiri untuk menyukai video dan tahan kanan untuk membuka komentar. Tahan OK/Select untuk mengaktifkan atau mematikan pointer; tekan singkat OK/Select saat pointer aktif untuk mengeklik. Saat pointer aktif, tombol arah tetap menggerakkannya.
- Pointer bergerak **20 dp** per tombol kiri/kanan dan tetap **36 dp** per tombol atas/bawah. Tombol Menu membuka panel untuk pointer, Putar/Jeda, Normalizer, dan Kembali.
- Jika fokus Android pada konten WebView/pemutar hilang, aplikasi mencoba memulihkannya saat menerima input remote. Kecocokan nyata saat berpindah video dan masuk/keluar fullscreen tetap perlu diuji di TV.
- Back menutup pemutar fullscreen terlebih dahulu, lalu mengikuti riwayat WebView; bila tidak ada riwayat, aplikasi ditutup.

## Web dan audio

Login tetap dilakukan langsung di situs. Cookie disimpan oleh WebView Android di perangkat; cookie pihak ketiga diizinkan untuk kompatibilitas login. Tautan dan redirect HTTP/HTTPS tetap di WebView, sementara skema aplikasi lain diblokir. Video feed aktif di-unmute saat halaman atau video feed berganti. Hanya satu video aktif yang dibuat bersuara; video lain (pra-muat) tetap dibisukan agar audio tidak ganda. Aplikasi tidak mengubah volume TV maupun volume sistem. Normalizer dinamika (kompresor + penguat + limiter via Web Audio) aktif secara bawaan untuk menyamakan keras-pelan antarvideo; ini bukan pengukuran LUFS. Normalizer dapat dimatikan dari panel Menu (tombol "Normalizer"); video yang sudah dirutekan oleh grafik audio situs dibiarkan apa adanya.

WebView menggunakan koneksi internet dan DNS normal perangkat. VPN, Private DNS, jaringan terputus, atau kebijakan situs dapat memengaruhi akses dan pemutaran.

Caption tetap disembunyikan. Pada struktur homepage TikTok publik yang dikenali, sidebar kiri beserta placeholder-nya disembunyikan dan feed memakai ruang flex yang tersedia. Struktur yang tidak cocok tidak dipaksa berubah. Seek bar khusus feed disembunyikan terpisah dari toolbar; pause, speed, subtitle, volume, like, komentar, dan navigasi tidak disembunyikan. Video tidak diperbesar atau dipotong secara paksa.

## Build dan tes

Dengan Android SDK terpasang dan `ANDROID_HOME` menunjuk ke SDK, jalankan dari direktori proyek:

```bash
./gradlew assembleDebug testDebugUnitTest assembleDebugAndroidTest lintDebug
```

Tes DOM offline memakai JavaScript aplikasi sesungguhnya dan fixture tes WebView, dengan Chromium/Chrome lokal tanpa dependensi Python tambahan:

```bash
python3 scripts/test_tiktok_layout.py
```

APK debug dibuat di `app/build/outputs/apk/debug/app-debug.apk`. Tes Compose instrumentasi perlu dijalankan pada perangkat atau emulator Android; tes unit dapat dijalankan tanpa TV fisik.
