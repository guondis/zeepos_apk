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

3. **Integrasi & Injection Otomatis Frontend Web ZEEPOS (`zeepos-bt-hook.js`)**
   - File `app/src/main/assets/zeepos-bt-hook.js` otomatis di-inject secara idempoten (`window.__ZEEPOS_HOOK_INSTALLED__`) oleh `MainActivity.kt` pada `onPageCommitVisible` dan `onPageFinished`, bersama `window.__IS_ZEEPOS_APK__ = true` dan `window.onAndroidBtReady()`.
   - Jika halaman web ZEEPOS sudah menyertakan `<script src="/zeepos-bt-hook.js"></script>`, guard `window.__ZEEPOS_HOOK_INSTALLED__` mencegah eksekusi ganda.
   - Jika browser/WebView menahan halaman lama karena **Service Worker** atau **cache HTTP agresif**, buka tombol **URL** -> **Reload Bersih (Hapus Cache & Service Worker)** untuk menghapus cache WebView, unregister Service Worker, dan memuat ulang halaman tanpa cache.
   - Pastikan logic cek dukungan Bluetooth & tombol cetak di frontend ZEEPOS diubah agar **memprioritaskan `window.AndroidBT`** dan **tidak memblokir cetak saat `navigator.bluetooth` kosong**:

   ```js
   // 1) Cek dukungan Bluetooth (jangan hanya cek navigator.bluetooth)
   const hasAndroidBT = Boolean(window.AndroidBT && typeof window.AndroidBT.print === "function");
   const isApk = Boolean(window.__IS_ZEEPOS_APK__ || hasAndroidBT);
   const isBtSupported = isApk || Boolean(navigator.bluetooth);

   // Sembunyikan banner "Bluetooth tidak didukung" / "Antrean BT: Bluetooth belum terhubung" saat isApk === true
   function refreshBtBanner() {
     const bannerUnsupported = document.getElementById("bt-unsupported-banner");
     const bannerQueue = document.getElementById("bt-queue-banner");
     if (window.__IS_ZEEPOS_APK__ || window.AndroidBT) {
       if (bannerUnsupported) bannerUnsupported.style.display = "none";
       if (bannerQueue) bannerQueue.textContent = "Bluetooth APK siap (office-01)";
     }
   }
   window.onAndroidBtReady = refreshBtBanner;
   document.addEventListener("DOMContentLoaded", refreshBtBanner);

   // 2) Fungsi cetak: prioritas AndroidBT sebelum Web Bluetooth
   async function printReceipt(payload) {
     if (window.ZeeposBtBridge) {
       return await window.ZeeposBtBridge.print(payload);
     }
     if (window.AndroidBT && typeof window.AndroidBT.print === "function") {
       return new Promise((resolve, reject) => {
         window.onBtPrintResult = (status) => {
           String(status).startsWith("OK") ? resolve(status) : reject(new Error(status));
         };
         window.AndroidBT.print(JSON.stringify(payload));
       });
     }
     // Fallback ke Web Bluetooth jika dibuka di browser desktop
   }
   ```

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
