# MZ Signal — MZ TECHNOLOGY

Aplikasi Android untuk menganalisis sinyal SIM dan Wi-Fi: membaca nama Wi-Fi (SSID), provider SIM,
dBm/RSRP/RSRQ/SINR, lalu mengukur ping, jitter, download dan upload yang dikunci ke jaringan yang dipilih.

## Build lewat GitHub (tanpa komputer)
1. Upload folder ini ke repository GitHub.
2. Buka tab **Actions** → **Build MZ Signal APK** → tunggu selesai (±5 menit).
3. Download artefak **MZ-Signal-APK**, ekstrak, lalu pasang `MZ-Signal.apk` di HP.

## Build di Android Studio
Buka folder ini → Build → Build APK(s). APK ada di `app/build/outputs/apk/`.

## Izin yang diminta
- Lokasi: syarat Android untuk membaca nama Wi-Fi, dBm dan info menara.
- Telepon: membaca nama provider SIM dan jenis jaringan (4G/5G).

Tes kecepatan memakai server Cloudflare (speed.cloudflare.com).
