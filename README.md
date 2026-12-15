# JoeCam

Aplikasi kamera Android (Kotlin + Jetpack Compose + CameraX) yang terinspirasi dari SmoothCam.
Ini versi pertama (v0.1): fokusnya zoom yang halus dan video yang stabil.

## Fitur v0.1

- Rekam video (720p / 1080p / 4K jika didukung HP) dan ambil foto
- **Zoom halus**: pil geser, tombol preset (0.6x, 1x, 2x, 5x, 10x), dan cubit layar
  - Gerakan zoom memakai pegas, jadi mulai dan berhentinya lembut, bukan loncat
  - Tiga kecepatan: Halus / Sedang / Cepat (tombol "Zoom: ...")
  - Geser dipetakan eksponensial, jadi jarak geser terasa merata di semua rentang zoom
- **Stabilisasi video** bawaan HP (OIS/EIS) lewat CameraX, otomatis nonaktif kalau HP tidak mendukung
- Ketuk layar untuk fokus, senter, garis grid
- Video disimpan ke `Movies/JoeCam`, foto ke `Pictures/JoeCam`

## Cara build

### A. Android Studio (laptop)

1. Install Android Studio (versi terbaru).
2. `File > Open`, pilih folder `JoeCam` ini, tunggu Gradle sync selesai.
3. Colok HP (aktifkan Developer options + USB debugging) lalu tekan Run.
4. Untuk file APK: `Build > Build APK(s)`. Hasilnya di `app/build/outputs/apk/debug/`.

### B. GitHub Actions (tanpa laptop)

1. Buat repo GitHub, unggah seluruh isi folder ini.
2. Buka tab **Actions > Build APK > Run workflow**.
3. Setelah selesai, unduh artifact `JoeCam-debug-apk`, ekstrak, lalu pasang APK-nya di HP.

## Struktur kode

| File | Isi |
|---|---|
| `MainActivity.kt` | Titik masuk aplikasi |
| `CameraScreen.kt` | Seluruh UI dan logika kamera (preview, rekam, foto, zoom, stabilisasi) |

## Rencana pengembangan

1. Kontrol manual (ISO, shutter, white balance, kunci fokus/exposure) lewat Camera2 interop
2. Editor kurva zoom
3. Stabilisasi giroskop dan Horizon Lock (baca sensor rotasi, putar/crop tiap frame lewat OpenGL)
4. Bokeh sinematik (segmentasi subjek + blur di shader)
5. Mode Slo-Mo dan Time-lapse

## Catatan

- Minimal Android 10 (API 29).
- Kode ini belum diuji di perangkat. Kalau ada error saat build atau di HP, kirim pesan error-nya supaya bisa diperbaiki.
