/**
 * zeepos-bt-hook.js
 *
 * Helper untuk frontend ZEEPOS di tunnel agar otomatis menggunakan
 * native Android RFCOMM bridge (`window.AndroidBT.print(...)`) saat dibuka
 * di aplikasi ZEEPOS BT, dan fallback ke Web Bluetooth saat dibuka di browser biasa.
 */
(function (global) {
  "use strict";

  if (global.__ZEEPOS_HOOK_INSTALLED__) {
    if (global.ZeeposBtBridge && typeof global.ZeeposBtBridge.syncWebBluetoothBanners === "function") {
      global.ZeeposBtBridge.syncWebBluetoothBanners();
    }
    return;
  }
  global.__ZEEPOS_HOOK_INSTALLED__ = true;

  const ZEEPOS_MENU_PRODUCTS = [
    { id: "nasgor", name: "Nasi Goreng Spesial", price: 25000, category: "Makanan" },
    { id: "mieayam", name: "Mie Ayam Bakso", price: 20000, category: "Makanan" },
    { id: "geprek", name: "Ayam Geprek Sambal Matah", price: 24000, category: "Makanan" },
    { id: "rotibakar", name: "Roti Bakar Coklat Keju", price: 18000, category: "Snack" },
    { id: "kopisusu", name: "Es Kopi Susu Gula Aren", price: 16000, category: "Minuman" },
    { id: "esteh", name: "Es Teh Manis", price: 6000, category: "Minuman" }
  ];

  // Nordic UART Service & common BLE serial UUIDs for Web Bluetooth fallback
  const WEB_BT_OPTIONAL_SERVICES = [
    "6e400001-b5a3-f393-e0a9-e50e24dcca9e",
    "0000ffe0-0000-1000-8000-00805f9b34fb"
  ];
  const WEB_BT_WRITE_CHARACTERISTICS = [
    "6e400002-b5a3-f393-e0a9-e50e24dcca9e",
    "0000ffe1-0000-1000-8000-00805f9b34fb"
  ];

  const readyListeners = [];

  function hasAndroidBridge() {
    return Boolean(global.AndroidBT && typeof global.AndroidBT.print === "function");
  }

  function isZeeposApk() {
    return Boolean(global.__IS_ZEEPOS_APK__ || hasAndroidBridge());
  }

  function isBluetoothSupported() {
    return hasAndroidBridge() || Boolean(global.navigator && global.navigator.bluetooth);
  }

  function getConnectionStatus() {
    if (hasAndroidBridge()) {
      return {
        supported: true,
        connected: true,
        mode: "android-rfcomm",
        target: "office-01",
        label: "Siap cetak via AndroidBT (office-01)"
      };
    }
    if (global.navigator && global.navigator.bluetooth) {
      return {
        supported: true,
        connected: false,
        mode: "web-bluetooth",
        target: "BLE",
        label: "Web Bluetooth tersedia"
      };
    }
    return {
      supported: false,
      connected: false,
      mode: "none",
      target: null,
      label: "Browser tidak mendukung Web Bluetooth"
    };
  }

  /**
   * Sembunyikan banner peringatan Web Bluetooth bawaan halaman web jika
   * berjalan di dalam ZEEPOS BT APK (window.AndroidBT tersedia).
   */
  function syncWebBluetoothBanners() {
    if (!hasAndroidBridge() || !global.document) return false;

    const bannerSelectors = [
      "[data-bt-unsupported-banner]",
      "[data-bt-queue-banner]",
      ".bt-unsupported-banner",
      ".web-bluetooth-warning"
    ];

    bannerSelectors.forEach(function (selector) {
      const nodes = global.document.querySelectorAll(selector);
      nodes.forEach(function (el) {
        el.style.display = "none";
      });
    });

    // Fallback text-based hiding for static or SPA-rendered banners in ZEEPOS frontend
    const candidates = global.document.querySelectorAll("div, p, span, section, aside");
    candidates.forEach(function (el) {
      if (el.id === "root" || el.id === "app" || el.tagName === "MAIN") return;
      if (el.children.length > 6) return;
      const text = (el.textContent || "").trim();
      if (!text || text.length > 220) return;

      const isUnsupportedBanner =
        text.indexOf("Bluetooth tidak didukung") !== -1 ||
        text.indexOf("Browser tidak mendukung Web Bluetooth") !== -1;
      const isQueueDisconnectedBanner =
        text.indexOf("Antrean BT") !== -1 &&
        (text.indexOf("belum terhubung") !== -1 || text.indexOf("tidak didukung") !== -1);

      if (isUnsupportedBanner || isQueueDisconnectedBanner) {
        const alertContainer = el.closest(
          '[role="alert"], .alert, .banner, [data-bt-unsupported-banner], [data-bt-queue-banner]'
        );
        const target =
          alertContainer &&
          alertContainer.id !== "root" &&
          alertContainer.id !== "app" &&
          alertContainer.tagName !== "MAIN"
            ? alertContainer
            : el;
        target.style.display = "none";
      }
    });

    return true;
  }

  let bannerObserverStarted = false;
  function startBannerObserver() {
    if (bannerObserverStarted || !hasAndroidBridge() || !global.document || !global.MutationObserver) {
      return;
    }
    const rootTarget = global.document.body || global.document.documentElement;
    if (!rootTarget) return;

    bannerObserverStarted = true;
    let scheduled = false;
    const observer = new global.MutationObserver(function () {
      if (scheduled) return;
      scheduled = true;
      const scheduleFn = global.requestAnimationFrame || function (fn) { return setTimeout(fn, 16); };
      scheduleFn(function () {
        scheduled = false;
        syncWebBluetoothBanners();
      });
    });
    observer.observe(rootTarget, { childList: true, subtree: true });
  }

  function onReady(callback) {
    if (typeof callback !== "function") return;
    if (hasAndroidBridge()) {
      callback(getConnectionStatus());
    }
    readyListeners.push(callback);
  }

  function notifyReady() {
    syncWebBluetoothBanners();
    startBannerObserver();
    const status = getConnectionStatus();
    readyListeners.forEach(function (cb) {
      try {
        cb(status);
      } catch (err) {
        console.error("Error in ZeeposBtBridge onReady callback:", err);
      }
    });
  }

  const prevOnAndroidBtReady = global.onAndroidBtReady;
  global.onAndroidBtReady = function () {
    if (typeof prevOnAndroidBtReady === "function") {
      try {
        prevOnAndroidBtReady();
      } catch (err) {
        console.error("Error in previous onAndroidBtReady:", err);
      }
    }
    notifyReady();
  };

  if (global.document) {
    if (global.document.readyState === "loading") {
      global.document.addEventListener("DOMContentLoaded", function () {
        syncWebBluetoothBanners();
        startBannerObserver();
      });
    } else {
      syncWebBluetoothBanners();
      startBannerObserver();
    }
  }
  global.addEventListener("androidbt:ready", notifyReady);

  function normalizePayload(payload) {
    const items = Array.isArray(payload && payload.items)
      ? payload.items.map(function (item) {
          return {
            name: String(item.name || "Item"),
            qty: Number(item.qty || 1),
            price: Number(item.price || 0)
          };
        })
      : [];

    const computedTotal = items.reduce(function (sum, item) {
      return sum + item.qty * item.price;
    }, 0);

    return {
      invoice_no: String((payload && payload.invoice_no) || "INV-20261227-001"),
      cashier: String((payload && payload.cashier) || "Kasir 1"),
      items: items,
      total: typeof (payload && payload.total) === "number" ? payload.total : computedTotal
    };
  }

  /**
   * Kirim payload cetak struk.
   * 1) Prioritas utama: jika `window.AndroidBT.print` tersedia, pakai Native Bluetooth RFCOMM
   *    dan JANGAN blokir walau `navigator.bluetooth` tidak ada.
   * 2) Jika `window.AndroidBT` tidak tersedia, fallback ke Web Bluetooth API.
   */
  function printViaBridgeOrWebBT(rawPayload, timeoutMs) {
    const payload = normalizePayload(rawPayload);
    const jsonString = JSON.stringify(payload);

    if (hasAndroidBridge()) {
      return new Promise(function (resolve, reject) {
        const previousHandler = global.onBtPrintResult;
        const limit = typeof timeoutMs === "number" ? timeoutMs : 20000;
        let settled = false;

        const timer = setTimeout(function () {
          if (settled) return;
          settled = true;
          global.onBtPrintResult = previousHandler;
          reject(new Error("ERR: Timeout menunggu balasan dari AndroidBT"));
        }, limit);

        global.onBtPrintResult = function (status) {
          if (typeof previousHandler === "function") {
            try {
              previousHandler(status);
            } catch (err) {
              console.error("Error in previous onBtPrintResult handler:", err);
            }
          }

          if (settled) return;
          settled = true;
          clearTimeout(timer);
          global.onBtPrintResult = previousHandler;

          const text = String(status || "").trim();
          if (text.toUpperCase().startsWith("OK")) {
            resolve(text);
          } else {
            reject(new Error(text || "ERR: Gagal mencetak via AndroidBT"));
          }
        };

        try {
          global.AndroidBT.print(jsonString);
        } catch (err) {
          settled = true;
          clearTimeout(timer);
          global.onBtPrintResult = previousHandler;
          reject(err);
        }
      });
    }

    return printViaWebBluetooth(jsonString);
  }

  async function printViaWebBluetooth(jsonString) {
    if (!global.navigator || !global.navigator.bluetooth) {
      throw new Error(
        "ERR: window.AndroidBT tidak tersedia dan browser tidak mendukung Web Bluetooth"
      );
    }

    const device = await global.navigator.bluetooth.requestDevice({
      filters: [{ namePrefix: "office" }],
      optionalServices: WEB_BT_OPTIONAL_SERVICES
    });

    const server = await device.gatt.connect();
    let writeChar = null;

    for (let i = 0; i < WEB_BT_OPTIONAL_SERVICES.length && !writeChar; i++) {
      try {
        const service = await server.getPrimaryService(WEB_BT_OPTIONAL_SERVICES[i]);
        for (let j = 0; j < WEB_BT_WRITE_CHARACTERISTICS.length && !writeChar; j++) {
          try {
            writeChar = await service.getCharacteristic(WEB_BT_WRITE_CHARACTERISTICS[j]);
          } catch (_) {
            // Try next characteristic UUID
          }
        }
      } catch (_) {
        // Try next service UUID
      }
    }

    if (!writeChar) {
      throw new Error("ERR: Characteristic write Web Bluetooth tidak ditemukan pada perangkat");
    }

    const encoder = new TextEncoder();
    const bytes = encoder.encode(jsonString.trim() + "\n");
    const chunkSize = 20;
    for (let offset = 0; offset < bytes.length; offset += chunkSize) {
      const chunk = bytes.slice(offset, offset + chunkSize);
      await writeChar.writeValue(chunk);
    }
    return "OK (Web Bluetooth)";
  }

  /**
   * Helper keranjang sederhana untuk halaman web ZEEPOS
   */
  function createCartHelper() {
    const cart = new Map();

    function add(productOrId) {
      const product =
        typeof productOrId === "string"
          ? ZEEPOS_MENU_PRODUCTS.find(function (p) {
              return p.id === productOrId;
            })
          : productOrId;
      if (!product) return getItems();

      const existing = cart.get(product.id);
      if (existing) {
        existing.qty += 1;
      } else {
        cart.set(product.id, {
          id: product.id,
          name: product.name,
          price: product.price,
          qty: 1
        });
      }
      return getItems();
    }

    function decrement(productId) {
      const existing = cart.get(productId);
      if (!existing) return getItems();
      if (existing.qty <= 1) {
        cart.delete(productId);
      } else {
        existing.qty -= 1;
      }
      return getItems();
    }

    function clear() {
      cart.clear();
    }

    function getItems() {
      return Array.from(cart.values());
    }

    function getTotal() {
      return getItems().reduce(function (sum, item) {
        return sum + item.qty * item.price;
      }, 0);
    }

    function buildPayload(invoiceNo, cashier) {
      const items = getItems().map(function (item) {
        return {
          name: item.name,
          qty: item.qty,
          price: item.price
        };
      });
      return {
        invoice_no: invoiceNo || "INV-20261227-001",
        cashier: cashier || "Kasir 1",
        items: items,
        total: getTotal()
      };
    }

    function print(invoiceNo, cashier) {
      const payload = buildPayload(invoiceNo, cashier);
      return printViaBridgeOrWebBT(payload);
    }

    return {
      products: ZEEPOS_MENU_PRODUCTS,
      add: add,
      decrement: decrement,
      clear: clear,
      getItems: getItems,
      getTotal: getTotal,
      buildPayload: buildPayload,
      print: print
    };
  }

  global.ZeeposBtBridge = {
    products: ZEEPOS_MENU_PRODUCTS,
    hasAndroidBridge: hasAndroidBridge,
    isZeeposApk: isZeeposApk,
    isBluetoothSupported: isBluetoothSupported,
    getConnectionStatus: getConnectionStatus,
    syncWebBluetoothBanners: syncWebBluetoothBanners,
    onReady: onReady,
    print: printViaBridgeOrWebBT,
    createCartHelper: createCartHelper
  };
})(window);
