# ZeeposBtBridge (`ZEEPOS BT`)

Aplikasi Android WebView + Native Bluetooth RFCOMM Bridge (`com.zeepos.btbridge`) dengan UI POS makanan bawaan (offline fallback) dan workflow GitHub Actions siap build APK tanpa perlu Android Studio lokal.

## Fitur Utama

1. **WebView + Native Bluetooth Bridge (`window.AndroidBT`)**
   - Memuat URL tunnel default: `https://securities-photographic-mere-managers.trycloudflare.com`
   - Tombol pojok kanan atas:
     - **URL**: Mengubah & menyimpan URL tunnel di `SharedPreferences` lalu reload.
     - **Menu/POS**: Beralih ke layar POS bawaan (offline-friendly) jika server tunnel mati atau untuk tes cepat.
   - Expose `@JavascriptInterface` `window.AndroidBT.print(jsonPayload)`.
   - Koneksi RFCOMM background thread ke perangkat paired bernama `office-01` via UUID SPP `00001101-0000-1000-8000-00805F9B34FB` (fallback reflection `createRfcommSocket(2)`).
   - Mengirim `jsonPayload.trim() + "\n"` (UTF-8), membaca baris balasan pertama (`OK` / error), menampilkan `Toast`, lalu memanggil `window.onBtPrintResult(status)` di WebView.
   - Menangani izin Android 12+ (`BLUETOOTH_CONNECT`, `BLUETOOTH_SCAN`) dan izin lama (`BLUETOOTH`, `BLUETOOTH_ADMIN`, `INTERNET`).

2. **POS Bawaan (Daftar Produk Makanan & Minuman)**
   - Nasi Goreng Spesial — Rp 25.000
   - Mie Ayam Bakso — Rp 20.000
   - Ayam Geprek Sambal Matah — Rp 24.000
   - Roti Bakar Coklat Keju — Rp 18.000
   - Es Kopi Susu Gula Aren — Rp 16.000
   - Es Teh Manis — Rp 6.000
   - Hitung subtotal & total otomatis, input Nomor Nota (`INV-20261227-001`) & Nama Kasir, dan tombol **Cetak ke Pi (BT)** yang memanggil `BtBridge().print(...)` secara langsung dengan format JSON:
     ```json
     {"invoice_no":"INV-20261227-001","cashier":"Kasir 1","items":[{"name":"Nasi Goreng Spesial","qty":1,"price":25000}],"total":25000}
     ```

3. **Integrasi Frontend Web (`zeepos-bt-hook.js`)**
   - Sisipkan `<script src="/zeepos-bt-hook.js"></script>` di frontend web ZEEPOS.
   - Gunakan `window.ZeeposBtBridge.print(payload)` — otomatis memakai `window.AndroidBT.print(JSON.stringify(payload))` saat berjalan di APK, dan fallback ke Web Bluetooth saat dibuka di browser biasa.

## Build APK via GitHub Actions

1. Push seluruh isi proyek ini ke repository GitHub (branch `main` atau `master`).
2. Workflow [`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml) akan otomatis berjalan dengan JDK 17 (`temurin`) dan menjalankan `./gradlew assembleDebug --stacktrace`.
3. Setelah workflow selesai, buka tab **Actions** -> pilih run terbaru -> unduh artifact **`zeepos-bt-debug-apk`** (`app-debug.apk`).

## Validasi Gradle Wrapper

Gradle Wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.properties`, dan `gradle/wrapper/gradle-wrapper.jar` v8.7.0) sudah disertakan lengkap di repositori ini. Pastikan `gradlew` tetap memiliki line ending LF (sudah dikunci di `.gitattributes`, dan workflow juga menjalankan `chmod +x gradlew`).

## Persiapan di Android Sebelum Cetak

1. Aktifkan Bluetooth di HP Android.
2. Pair perangkat Raspberry Pi / printer Bluetooth bernama **`office-01`** melalui Settings -> Bluetooth.
3. Buka **ZEEPOS BT** dan izinkan akses **Nearby devices / Bluetooth** saat diminta.
