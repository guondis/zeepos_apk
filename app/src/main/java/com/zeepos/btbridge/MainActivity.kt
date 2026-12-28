package com.zeepos.btbridge

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.zeepos.btbridge.databinding.ActivityMainBinding
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val cart = linkedMapOf<String, CartItem>()
    private lateinit var productAdapter: PosProductAdapter
    private lateinit var cartAdapter: CartItemAdapter
    private lateinit var transactionAdapter: TransactionAdapter
    private lateinit var localPreviewAdapter: TransactionAdapter

    private lateinit var transactionStore: TransactionStore
    private lateinit var syncManager: TransactionSyncManager

    private enum class ScreenMode { WEB, POS, LOCAL_DATA }
    private var currentMode = ScreenMode.WEB
    private var currentTxFilter: String = FILTER_ALL

    private val zeeposHookScript: String by lazy {
        try {
            assets.open(HOOK_ASSET_FILE).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            ""
        }
    }

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (!allGranted) {
            Toast.makeText(
                this,
                "Izin Bluetooth dibutuhkan untuk mencetak ke office-01",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        BtBridge.globalListener = ::onBtPrintStatus

        transactionStore = TransactionStore(this)
        syncManager = TransactionSyncManager(transactionStore)

        setupTopBar()
        setupWebView()
        setupPosUi()
        setupLocalDataUi()
        setupBackNavigation()

        requestBluetoothPermissionsIfNeeded()

        val initialUrl = getSavedTunnelUrl()
        binding.webView.loadUrl(initialUrl)
        showWebMode()
    }

    override fun onDestroy() {
        BtBridge.globalListener = null
        binding.webView.apply {
            stopLoading()
            removeJavascriptInterface("AndroidBT")
            removeJavascriptInterface("ZeeposStore")
            destroy()
        }
        transactionStore.close()
        super.onDestroy()
    }

    private fun setupTopBar() {
        binding.btnToggleLocalData.setOnClickListener {
            if (currentMode == ScreenMode.LOCAL_DATA) {
                showWebMode()
            } else {
                showLocalDataMode()
            }
        }
        binding.btnUrlConfig.setOnClickListener {
            showUrlConfigDialog()
        }
        binding.btnTogglePos.setOnClickListener {
            if (currentMode == ScreenMode.POS) {
                showWebMode()
            } else {
                showPosMode()
            }
        }
        binding.btnBannerOpenPos.setOnClickListener {
            showPosMode()
        }
        binding.btnBannerRetry.setOnClickListener {
            binding.webErrorBanner.visibility = View.GONE
            binding.webView.loadUrl(getSavedTunnelUrl())
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        binding.webView.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true

            addJavascriptInterface(BtBridge(), "AndroidBT")
            addJavascriptInterface(
                LocalTxBridge(
                    store = transactionStore,
                    syncManager = syncManager,
                    getBaseUrl = ::getSavedTunnelUrl,
                    onStoreUpdated = ::refreshTransactionsDashboard
                ),
                "ZeeposStore"
            )

            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    binding.webProgressBar.visibility = View.VISIBLE
                    binding.webErrorBanner.visibility = View.GONE
                }

                override fun onPageCommitVisible(view: WebView?, url: String?) {
                    super.onPageCommitVisible(view, url)
                    injectAndroidBtHook(view)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    binding.webProgressBar.visibility = View.GONE
                    view?.settings?.cacheMode = WebSettings.LOAD_DEFAULT
                    injectAndroidBtHook(view)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        binding.webProgressBar.visibility = View.GONE
                        val reason = error?.description?.toString() ?: "Server tunnel tidak terjangkau"
                        binding.tvWebErrorDetail.text =
                            "Gagal memuat tunnel ($reason). Gunakan Menu/POS offline atau ubah URL."
                        binding.webErrorBanner.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    private fun injectAndroidBtHook(view: WebView?) {
        if (view == null) return
        val script = buildString {
            append("(function() {\n")
            append("  window.__IS_ZEEPOS_APK__ = true;\n")
            append("  if (!window.__ZEEPOS_HOOK_INSTALLED__) {\n")
            if (zeeposHookScript.isNotBlank()) {
                append(zeeposHookScript)
                append("\n")
            }
            append("    window.__ZEEPOS_HOOK_INSTALLED__ = true;\n")
            append("  }\n")
            append("  if (typeof window.onAndroidBtReady === 'function') {\n")
            append("    window.onAndroidBtReady();\n")
            append("  }\n")
            append("  window.dispatchEvent(new CustomEvent('androidbt:ready'));\n")
            append("})();")
        }
        view.evaluateJavascript(script, null)
    }

    private fun setupPosUi() {
        binding.etInvoiceNo.setText(DEFAULT_INVOICE_NO)
        binding.etCashier.setText(DEFAULT_CASHIER)

        productAdapter = PosProductAdapter(
            products = PosCatalog.products,
            getQty = { productId -> cart[productId]?.qty ?: 0 },
            onAdd = { product -> addProductToCart(product) },
            onDecrement = { product -> decrementProductFromCart(product) }
        )

        cartAdapter = CartItemAdapter(
            onAdd = { product -> addProductToCart(product) },
            onDecrement = { product -> decrementProductFromCart(product) }
        )

        transactionAdapter = TransactionAdapter { tx ->
            showTransactionDetailDialog(tx)
        }

        localPreviewAdapter = TransactionAdapter { tx ->
            showTransactionDetailDialog(tx)
        }

        binding.rvProducts.apply {
            layoutManager = GridLayoutManager(this@MainActivity, 2)
            adapter = productAdapter
            isNestedScrollingEnabled = false
        }

        binding.rvCartItems.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = cartAdapter
            isNestedScrollingEnabled = false
        }

        binding.rvTransactions.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = transactionAdapter
            isNestedScrollingEnabled = false
        }

        binding.btnClearCart.setOnClickListener {
            cart.clear()
            refreshCartSummary()
            Toast.makeText(this, "Keranjang dikosongkan", Toast.LENGTH_SHORT).show()
        }

        binding.btnPrintBt.setOnClickListener {
            printPosOrder()
        }

        binding.btnSyncRetry.setOnClickListener {
            syncAllPendingTransactions()
        }

        binding.btnOpenLocalDataFromPos.setOnClickListener {
            showLocalDataMode()
        }

        refreshCartSummary()
        refreshTransactionsDashboard()
    }

    private fun setupLocalDataUi() {
        binding.rvLocalPreviewTransactions.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = localPreviewAdapter
        }

        binding.btnLocalSyncAll.setOnClickListener {
            syncAllPendingTransactions()
        }

        binding.btnFilterAll.setOnClickListener { setTransactionFilter(FILTER_ALL) }
        binding.btnFilterPending.setOnClickListener { setTransactionFilter(TransactionStore.STATUS_PENDING) }
        binding.btnFilterSynced.setOnClickListener { setTransactionFilter(TransactionStore.STATUS_SYNCED) }
        binding.btnFilterFailed.setOnClickListener { setTransactionFilter(TransactionStore.STATUS_FAILED) }

        updateFilterButtonStyles()
    }

    private fun setTransactionFilter(filter: String) {
        currentTxFilter = filter
        updateFilterButtonStyles()
        refreshTransactionsDashboard()
    }

    private fun updateFilterButtonStyles() {
        val buttons = listOf(
            binding.btnFilterAll to FILTER_ALL,
            binding.btnFilterPending to TransactionStore.STATUS_PENDING,
            binding.btnFilterSynced to TransactionStore.STATUS_SYNCED,
            binding.btnFilterFailed to TransactionStore.STATUS_FAILED
        )
        val activeBg = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.brand_primary))
        val inactiveBg = ColorStateList.valueOf(Color.parseColor("#E2E8F0"))
        val inactiveText = ContextCompat.getColor(this, R.color.text_primary)

        for ((button, value) in buttons) {
            if (currentTxFilter == value) {
                button.backgroundTintList = activeBg
                button.setTextColor(Color.WHITE)
            } else {
                button.backgroundTintList = inactiveBg
                button.setTextColor(inactiveText)
            }
        }
    }

    private fun addProductToCart(product: PosProduct) {
        val existing = cart[product.id]
        if (existing == null) {
            cart[product.id] = CartItem(product, 1)
        } else {
            existing.qty += 1
        }
        refreshCartSummary()
    }

    private fun decrementProductFromCart(product: PosProduct) {
        val existing = cart[product.id] ?: return
        if (existing.qty <= 1) {
            cart.remove(product.id)
        } else {
            existing.qty -= 1
        }
        refreshCartSummary()
    }

    private fun refreshCartSummary() {
        val itemsList = cart.values.toList()
        val subtotal = itemsList.sumOf { it.subtotal }
        val totalQty = itemsList.sumOf { it.qty }

        productAdapter.notifyDataSetChanged()
        cartAdapter.submitList(itemsList)

        binding.tvEmptyCart.visibility = if (itemsList.isEmpty()) View.VISIBLE else View.GONE
        binding.rvCartItems.visibility = if (itemsList.isEmpty()) View.GONE else View.VISIBLE

        binding.tvCartCount.text = "$totalQty item"
        binding.tvSubtotalValue.text = PosCatalog.formatRupiah(subtotal)
        binding.tvTotalValue.text = PosCatalog.formatRupiah(subtotal)
    }

    private fun printPosOrder() {
        if (cart.isEmpty()) {
            Toast.makeText(this, "Pilih produk terlebih dahulu", Toast.LENGTH_SHORT).show()
            return
        }

        if (!hasBluetoothPermissions()) {
            requestBluetoothPermissionsIfNeeded()
            Toast.makeText(
                this,
                "Berikan izin Bluetooth lalu tekan Cetak kembali",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val invoiceNo = binding.etInvoiceNo.text?.toString()?.trim().orEmpty()
            .ifEmpty { DEFAULT_INVOICE_NO }
        val cashier = binding.etCashier.text?.toString()?.trim().orEmpty()
            .ifEmpty { DEFAULT_CASHIER }

        val itemsArray = JSONArray()
        var total = 0
        for (cartItem in cart.values) {
            val itemObj = JSONObject().apply {
                put("name", cartItem.product.name)
                put("qty", cartItem.qty)
                put("price", cartItem.product.price)
            }
            itemsArray.put(itemObj)
            total += cartItem.subtotal
        }

        val clientTxId = UUID.randomUUID().toString()
        val payloadJson = JSONObject().apply {
            put("client_tx_id", clientTxId)
            put("invoice_no", invoiceNo)
            put("cashier", cashier)
            put("items", itemsArray)
            put("total", total)
        }.toString()

        // 1) Persist transaction locally FIRST (offline-first, never aborted if network fails).
        val savedTx = transactionStore.insertPending(
            payloadJson = payloadJson,
            totalAmount = total,
            clientTxId = clientTxId
        )
        refreshTransactionsDashboard()

        // 2) Continue Bluetooth thermal printing using existing untouched BtBridge RFCOMM logic.
        binding.tvBtStatus.text = "Status: Tersimpan lokal, mencetak ke ${BtBridge.TARGET_DEVICE_NAME}..."
        BtBridge().print(payloadJson)

        // 3) Attempt background sync to server; mark synced on HTTP 200/201.
        syncManager.syncTransactionAsync(savedTx, getSavedTunnelUrl()) { success, msg ->
            refreshTransactionsDashboard()
            if (success) {
                Toast.makeText(this, "Transaksi tersinkron ke server ($msg)", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(
                    this,
                    "Tersimpan offline / menunggu sync ($msg)",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun syncAllPendingTransactions() {
        val pendingCount = transactionStore.countPendingAndFailed()
        if (pendingCount == 0) {
            Toast.makeText(this, "Tidak ada transaksi pending/failed", Toast.LENGTH_SHORT).show()
            return
        }

        binding.btnSyncRetry.isEnabled = false
        binding.btnLocalSyncAll.isEnabled = false
        binding.btnSyncRetry.text = "Menyinkronkan ($pendingCount)..."
        binding.btnLocalSyncAll.text = "Menyinkronkan ($pendingCount)..."
        syncManager.syncAllPendingAsync(getSavedTunnelUrl()) { syncedCount, failedCount ->
            binding.btnSyncRetry.isEnabled = true
            binding.btnLocalSyncAll.isEnabled = true
            binding.btnSyncRetry.text = "Sync Ulang"
            binding.btnLocalSyncAll.text = "Sync Ulang Semua"
            refreshTransactionsDashboard()
            Toast.makeText(
                this,
                "Sync selesai: $syncedCount berhasil, $failedCount gagal",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun refreshTransactionsDashboard() {
        val allTx = transactionStore.getAll()
        val pendingOnly = allTx.filter { it.syncStatus == TransactionStore.STATUS_PENDING }
        val pendingOrFailed = allTx.filter {
            it.syncStatus == TransactionStore.STATUS_PENDING ||
                it.syncStatus == TransactionStore.STATUS_FAILED
        }
        val pendingAmountSum = pendingOnly.sumOf { it.totalAmount }

        transactionAdapter.submitList(allTx)
        binding.tvEmptyTransactions.visibility = if (allTx.isEmpty()) View.VISIBLE else View.GONE
        binding.rvTransactions.visibility = if (allTx.isEmpty()) View.GONE else View.VISIBLE
        binding.tvPendingTxBadge.text =
            if (pendingOrFailed.isNotEmpty()) "${pendingOrFailed.size} menunggu sync"
            else "Semua tersinkron"
        binding.btnSyncRetry.text =
            if (pendingOrFailed.isNotEmpty()) "Sync Ulang (${pendingOrFailed.size})"
            else "Sync Ulang"

        // Dedicated "Data Lokal / Preview Transaksi" page summary & filtered list
        binding.tvLocalPendingCount.text = "${pendingOnly.size} transaksi"
        binding.tvLocalPendingTotal.text = PosCatalog.formatRupiah(pendingAmountSum)
        binding.btnLocalSyncAll.text =
            if (pendingOrFailed.isNotEmpty()) "Sync Ulang Semua (${pendingOrFailed.size})"
            else "Sync Ulang Semua"

        val filtered = when (currentTxFilter) {
            FILTER_ALL -> allTx
            else -> allTx.filter { it.syncStatus == currentTxFilter }
        }
        localPreviewAdapter.submitList(filtered)
        binding.tvLocalListEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        binding.rvLocalPreviewTransactions.visibility =
            if (filtered.isEmpty()) View.GONE else View.VISIBLE

        binding.webView.evaluateJavascript(
            "window.dispatchEvent(new CustomEvent('zeepos:store-updated'));",
            null
        )
    }

    private fun showTransactionDetailDialog(tx: LocalTransaction) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_transaction_detail, null)
        val tvHeader = dialogView.findViewById<TextView>(R.id.tvDetailHeader)
        val tvMeta = dialogView.findViewById<TextView>(R.id.tvDetailMeta)
        val tvItems = dialogView.findViewById<TextView>(R.id.tvDetailItems)
        val tvRawJson = dialogView.findViewById<TextView>(R.id.tvDetailRawJson)
        val btnReprint = dialogView.findViewById<Button>(R.id.btnDetailReprint)
        val btnResync = dialogView.findViewById<Button>(R.id.btnDetailResync)

        val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
        val parsedObj = try {
            JSONObject(tx.payloadJson)
        } catch (_: Exception) {
            null
        }

        val paymentMethod = parsedObj?.let {
            it.optString("payment_method")
                .ifBlank { it.optString("paymentMethod") }
                .ifBlank { it.optString("metode_bayar") }
                .ifBlank { "Tunai / Tidak disebutkan" }
        } ?: "Tidak disebutkan"

        tvHeader.text = tx.invoiceNo
        tvMeta.text = buildString {
            appendLine("client_tx_id: ${tx.clientTxId}")
            appendLine("Waktu: ${dateFormat.format(Date(tx.createdAt))}")
            appendLine("Kasir: ${tx.cashier}")
            appendLine("Metode Bayar: $paymentMethod")
            appendLine("Total: ${PosCatalog.formatRupiah(tx.totalAmount)}")
            append("Status Sync: ${tx.syncStatus.uppercase()} (retry: ${tx.retryCount})")
        }

        val itemsArray = parsedObj?.optJSONArray("items")
        tvItems.text = if (itemsArray != null && itemsArray.length() > 0) {
            buildString {
                for (i in 0 until itemsArray.length()) {
                    val item = itemsArray.optJSONObject(i) ?: continue
                    val name = item.optString("name", "Item")
                    val qty = item.optInt("qty", 1)
                    val price = item.optInt("price", 0)
                    append("• $name ($qty x ${PosCatalog.formatRupiah(price)}) = ${PosCatalog.formatRupiah(qty * price)}")
                    if (i < itemsArray.length() - 1) appendLine()
                }
            }
        } else {
            "Tidak ada rincian item terstruktur dalam payload_json."
        }

        tvRawJson.text = try {
            parsedObj?.toString(2) ?: tx.payloadJson
        } catch (_: Exception) {
            tx.payloadJson
        }

        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .setNegativeButton("Tutup", null)
            .create()

        btnReprint.setOnClickListener {
            if (!hasBluetoothPermissions()) {
                requestBluetoothPermissionsIfNeeded()
                Toast.makeText(
                    this,
                    "Berikan izin Bluetooth lalu tekan Cetak Ulang kembali",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            binding.tvBtStatus.text = "Status: Cetak ulang ke ${BtBridge.TARGET_DEVICE_NAME}..."
            BtBridge().print(tx.payloadJson)
            Toast.makeText(this, "Mengirim cetak ulang ke ${BtBridge.TARGET_DEVICE_NAME}...", Toast.LENGTH_SHORT).show()
        }

        btnResync.setOnClickListener {
            btnResync.isEnabled = false
            btnResync.text = "Sync..."
            syncManager.syncTransactionAsync(tx, getSavedTunnelUrl()) { success, msg ->
                btnResync.isEnabled = true
                btnResync.text = "Sync Ulang"
                refreshTransactionsDashboard()
                Toast.makeText(
                    this,
                    if (success) "Berhasil sync ($msg)" else "Gagal sync ($msg)",
                    Toast.LENGTH_SHORT
                ).show()
                if (success) dialog.dismiss()
            }
        }

        dialog.show()
    }

    private fun onBtPrintStatus(status: String) {
        binding.tvBtStatus.text = "Status: $status"
        val quotedStatus = JSONObject.quote(status)
        binding.webView.evaluateJavascript(
            "if (typeof window.onBtPrintResult === 'function') { window.onBtPrintResult($quotedStatus); }",
            null
        )
    }

    private fun showWebMode() {
        currentMode = ScreenMode.WEB
        binding.webContainer.visibility = View.VISIBLE
        binding.posContainer.visibility = View.GONE
        binding.localDataContainer.visibility = View.GONE
        binding.tvModeBadge.text = "WEB"
        binding.btnTogglePos.text = "Menu/POS"
        binding.btnToggleLocalData.text = "Data"
    }

    private fun showPosMode() {
        currentMode = ScreenMode.POS
        binding.webContainer.visibility = View.GONE
        binding.posContainer.visibility = View.VISIBLE
        binding.localDataContainer.visibility = View.GONE
        binding.tvModeBadge.text = "POS"
        binding.btnTogglePos.text = "Web"
        binding.btnToggleLocalData.text = "Data"
        refreshTransactionsDashboard()
    }

    private fun showLocalDataMode() {
        currentMode = ScreenMode.LOCAL_DATA
        binding.webContainer.visibility = View.GONE
        binding.posContainer.visibility = View.GONE
        binding.localDataContainer.visibility = View.VISIBLE
        binding.tvModeBadge.text = "DATA"
        binding.btnTogglePos.text = "Menu/POS"
        binding.btnToggleLocalData.text = "Web"
        refreshTransactionsDashboard()
    }

    private fun showUrlConfigDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_url_config, null)
        val etUrl = dialogView.findViewById<EditText>(R.id.etTunnelUrl)
        val btnCleanReload = dialogView.findViewById<Button>(R.id.btnCleanReload)
        etUrl.setText(getSavedTunnelUrl())
        etUrl.setSelection(etUrl.text.length)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Pengaturan URL Tunnel")
            .setView(dialogView)
            .setPositiveButton("Simpan & Reload") { _, _ ->
                val rawUrl = etUrl.text?.toString()?.trim().orEmpty()
                val normalized = normalizeUrl(rawUrl)
                if (normalized.isEmpty()) {
                    Toast.makeText(this, "URL tidak boleh kosong", Toast.LENGTH_SHORT).show()
                } else {
                    saveTunnelUrl(normalized)
                    showWebMode()
                    binding.webErrorBanner.visibility = View.GONE
                    binding.webView.loadUrl(normalized)
                    Toast.makeText(this, "URL disimpan & dimuat ulang", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Default") { _, _ ->
                saveTunnelUrl(DEFAULT_TUNNEL_URL)
                showWebMode()
                binding.webErrorBanner.visibility = View.GONE
                binding.webView.loadUrl(DEFAULT_TUNNEL_URL)
                Toast.makeText(this, "Kembali ke URL default", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .create()

        btnCleanReload.setOnClickListener {
            val rawUrl = etUrl.text?.toString()?.trim().orEmpty()
            val normalized = normalizeUrl(rawUrl).ifEmpty { getSavedTunnelUrl() }
            saveTunnelUrl(normalized)
            dialog.dismiss()
            performCleanReload(normalized)
            Toast.makeText(this, "Cache & Service Worker dibersihkan, memuat ulang...", Toast.LENGTH_SHORT).show()
        }

        dialog.show()
    }

    private fun performCleanReload(url: String) {
        showWebMode()
        binding.webErrorBanner.visibility = View.GONE
        binding.webView.clearCache(true)
        binding.webView.evaluateJavascript(
            """
            (function() {
                try {
                    if ('serviceWorker' in navigator) {
                        navigator.serviceWorker.getRegistrations().then(function(regs) {
                            regs.forEach(function(r) { r.unregister(); });
                        });
                    }
                    if ('caches' in window) {
                        caches.keys().then(function(keys) {
                            keys.forEach(function(k) { caches.delete(k); });
                        });
                    }
                } catch (e) {}
            })();
            """.trimIndent()
        ) {
            binding.webView.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            binding.webView.loadUrl(url)
        }
    }

    private fun normalizeUrl(input: String): String {
        if (input.isBlank()) return ""
        return if (input.startsWith("http://", ignoreCase = true) ||
            input.startsWith("https://", ignoreCase = true)
        ) {
            input
        } else {
            "https://$input"
        }
    }

    private fun getSavedTunnelUrl(): String {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_TUNNEL_URL, DEFAULT_TUNNEL_URL) ?: DEFAULT_TUNNEL_URL
    }

    private fun saveTunnelUrl(url: String) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TUNNEL_URL, url)
            .apply()
    }

    private fun hasBluetoothPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestBluetoothPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val missing = arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            ).filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isNotEmpty()) {
                bluetoothPermissionLauncher.launch(missing.toTypedArray())
            }
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    currentMode == ScreenMode.LOCAL_DATA || currentMode == ScreenMode.POS -> showWebMode()
                    binding.webView.canGoBack() -> binding.webView.goBack()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    companion object {
        private const val PREFS_NAME = "zeepos_prefs"
        private const val KEY_TUNNEL_URL = "tunnel_url"
        private const val HOOK_ASSET_FILE = "zeepos-bt-hook.js"
        private const val FILTER_ALL = "all"
        const val DEFAULT_TUNNEL_URL =
            "https://securities-photographic-mere-managers.trycloudflare.com"
        private const val DEFAULT_INVOICE_NO = "INV-20261227-001"
        private const val DEFAULT_CASHIER = "Kasir 1"
    }
}
