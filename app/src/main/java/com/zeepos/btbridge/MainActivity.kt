package com.zeepos.btbridge

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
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

    private enum class ScreenMode { POS, LOCAL_DATA, WEB }
    private var currentMode = ScreenMode.POS
    private var currentTxFilter: String = FILTER_ALL
    private var selectedPaymentMethod: String = PAYMENT_CASH
    private var webViewLoadedOnce = false
    private var pendingTxtExportContent: String = ""

    private val createTxtFileLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(pendingTxtExportContent.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            Toast.makeText(this, "File .TXT berhasil disimpan", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Gagal menyimpan file: ${e.message ?: "error"}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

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
        updateBtConnectionBadge()
        // Default start screen is Native POS (do NOT auto-load WebView on startup).
        showPosMode()
    }

    override fun onResume() {
        super.onResume()
        updateBtConnectionBadge()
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
                showPosMode()
            } else {
                showLocalDataMode()
            }
        }
        binding.btnOpenDashboard.setOnClickListener {
            openExternalDashboard()
        }
        binding.btnUrlConfig.setOnClickListener {
            showUrlConfigDialog()
        }
        binding.btnBackToPosFromData.setOnClickListener {
            showPosMode()
        }
        binding.btnBannerOpenPos.setOnClickListener {
            showPosMode()
        }
        binding.btnBannerRetry.setOnClickListener {
            binding.webErrorBanner.visibility = View.GONE
            binding.webView.loadUrl(getSavedTunnelUrl())
        }
    }

    private fun openExternalDashboard() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(EXTERNAL_DASHBOARD_URL))
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(
                this,
                "Tidak ada browser untuk membuka $EXTERNAL_DASHBOARD_URL",
                Toast.LENGTH_LONG
            ).show()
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
        binding.etInvoiceNo.setText(peekNextInvoiceNo())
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

        binding.btnPayCash.setOnClickListener { setPaymentMethod(PAYMENT_CASH) }
        binding.btnPayQris.setOnClickListener { setPaymentMethod(PAYMENT_QRIS) }
        binding.btnPayTransfer.setOnClickListener { setPaymentMethod(PAYMENT_TRANSFER) }
        updatePaymentMethodStyles()

        refreshCartSummary()
        refreshTransactionsDashboard()
    }

    private fun setPaymentMethod(method: String) {
        selectedPaymentMethod = method
        updatePaymentMethodStyles()
    }

    private fun updatePaymentMethodStyles() {
        val buttons = listOf(
            binding.btnPayCash to PAYMENT_CASH,
            binding.btnPayQris to PAYMENT_QRIS,
            binding.btnPayTransfer to PAYMENT_TRANSFER
        )
        val activeText = ContextCompat.getColor(this, R.color.brand_primary)
        val inactiveText = ContextCompat.getColor(this, R.color.text_secondary)

        for ((button, value) in buttons) {
            if (selectedPaymentMethod == value) {
                button.setBackgroundResource(R.drawable.bg_badge)
                button.setTextColor(activeText)
            } else {
                button.setBackgroundResource(R.drawable.bg_input)
                button.setTextColor(inactiveText)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateBtConnectionBadge() {
        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        val paired = if (adapter != null && adapter.isEnabled && hasBluetoothPermissions()) {
            try {
                adapter.bondedDevices?.any {
                    it.name?.equals(BtBridge.TARGET_DEVICE_NAME, ignoreCase = true) == true
                } == true
            } catch (_: SecurityException) {
                false
            }
        } else {
            false
        }

        if (paired) {
            binding.tvBtConnectionBadge.text = "Connected"
            binding.tvBtConnectionBadge.setTextColor(ContextCompat.getColor(this, R.color.status_ok_text))
            binding.tvBtConnectionBadge.setBackgroundColor(ContextCompat.getColor(this, R.color.status_ok_bg))
            binding.tvBtConnectionHint.text = "RFCOMM Channel 2 • ${BtBridge.TARGET_DEVICE_NAME} siap"
        } else {
            binding.tvBtConnectionBadge.text = "Disconnected"
            binding.tvBtConnectionBadge.setTextColor(ContextCompat.getColor(this, R.color.status_warn_text))
            binding.tvBtConnectionBadge.setBackgroundColor(ContextCompat.getColor(this, R.color.status_warn_bg))
            binding.tvBtConnectionHint.text =
                if (adapter?.isEnabled == true) "Pair '${BtBridge.TARGET_DEVICE_NAME}' di pengaturan BT"
                else "Aktifkan Bluetooth untuk cetak RFCOMM"
        }
    }

    private fun setupLocalDataUi() {
        binding.rvLocalPreviewTransactions.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = localPreviewAdapter
        }

        binding.btnLocalSyncAll.setOnClickListener {
            syncAllPendingTransactions()
        }

        binding.btnLocalExportTxt.setOnClickListener {
            exportFilteredTransactionsToTxt()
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
        val activeText = ContextCompat.getColor(this, R.color.on_brand_primary)
        val inactiveBg = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.surface_card))
        val inactiveText = ContextCompat.getColor(this, R.color.text_secondary)

        for ((button, value) in buttons) {
            if (currentTxFilter == value) {
                button.backgroundTintList = activeBg
                button.setTextColor(activeText)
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
            .ifEmpty { consumeNextInvoiceNo() }
        if (invoiceNo == peekNextInvoiceNo()) {
            consumeNextInvoiceNo()
        }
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
            put("payment_method", selectedPaymentMethod)
            put("items", itemsArray)
            put("total", total)
        }.toString()

        // 1) Persist transaction locally FIRST (offline-first, never aborted if network fails).
        val savedTx = transactionStore.insertPending(
            payloadJson = payloadJson,
            totalAmount = total,
            clientTxId = clientTxId
        )
        // Advance invoice number immediately so the next transaction is always unique.
        binding.etInvoiceNo.setText(peekNextInvoiceNo())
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
        binding.btnSyncRetry.text = "Mengirim ($pendingCount)..."
        binding.btnLocalSyncAll.text = "Mengirim ($pendingCount)..."
        syncManager.syncAllPendingAsync(getSavedTunnelUrl()) { syncedCount, failedCount ->
            binding.btnSyncRetry.isEnabled = true
            binding.btnLocalSyncAll.isEnabled = true
            binding.btnSyncRetry.text = "Sync Ulang"
            binding.btnLocalSyncAll.text = "Kirim Ulang"
            refreshTransactionsDashboard()
            Toast.makeText(
                this,
                "Selesai: $syncedCount terkirim, $failedCount belum terkirim",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun refreshTransactionsDashboard() {
        val allTx = transactionStore.getAll()
        val allTotalAmount = allTx.sumOf { it.totalAmount }
        val pendingOrFailed = allTx.filter {
            it.syncStatus == TransactionStore.STATUS_PENDING ||
                it.syncStatus == TransactionStore.STATUS_FAILED
        }
        val pendingAmountSum = pendingOrFailed.sumOf { it.totalAmount }

        transactionAdapter.submitList(allTx)
        binding.tvEmptyTransactions.visibility = if (allTx.isEmpty()) View.VISIBLE else View.GONE
        binding.rvTransactions.visibility = if (allTx.isEmpty()) View.GONE else View.VISIBLE
        binding.tvPendingTxBadge.text =
            if (pendingOrFailed.isNotEmpty()) "${pendingOrFailed.size} menunggu kirim"
            else "Semua terkirim"
        binding.btnSyncRetry.text =
            if (pendingOrFailed.isNotEmpty()) "Sync Ulang (${pendingOrFailed.size})"
            else "Sync Ulang"

        // Friendly "Riwayat Penjualan" dashboard summary & filtered list
        binding.tvLocalAllTotal.text = PosCatalog.formatRupiah(allTotalAmount)
        binding.tvLocalAllCount.text = "${allTx.size} transaksi"
        binding.tvLocalPendingTotal.text = PosCatalog.formatRupiah(pendingAmountSum)
        binding.tvLocalPendingCount.text = "${pendingOrFailed.size} transaksi"
        binding.btnLocalSyncAll.text =
            if (pendingOrFailed.isNotEmpty()) "Kirim Ulang (${pendingOrFailed.size})"
            else "Kirim Ulang"

        val filtered = getFilteredTransactions(allTx)
        localPreviewAdapter.submitList(filtered)
        binding.tvLocalListEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        binding.rvLocalPreviewTransactions.visibility =
            if (filtered.isEmpty()) View.GONE else View.VISIBLE

        binding.webView.evaluateJavascript(
            "window.dispatchEvent(new CustomEvent('zeepos:store-updated'));",
            null
        )
    }

    private fun getFilteredTransactions(allTx: List<LocalTransaction>): List<LocalTransaction> {
        return when (currentTxFilter) {
            FILTER_ALL -> allTx
            else -> allTx.filter { it.syncStatus == currentTxFilter }
        }
    }

    private fun statusLabel(status: String): String {
        return when (status) {
            TransactionStore.STATUS_SYNCED -> "Terkirim ke Server"
            TransactionStore.STATUS_FAILED -> "Perlu Kirim Ulang"
            else -> "Menunggu Kirim"
        }
    }

    private fun filterLabel(filter: String): String {
        return when (filter) {
            TransactionStore.STATUS_PENDING -> "Menunggu"
            TransactionStore.STATUS_SYNCED -> "Terkirim"
            TransactionStore.STATUS_FAILED -> "Gagal"
            else -> "Semua"
        }
    }

    private fun exportFilteredTransactionsToTxt() {
        val list = getFilteredTransactions(transactionStore.getAll())
        if (list.isEmpty()) {
            Toast.makeText(this, "Tidak ada transaksi untuk diunduh", Toast.LENGTH_SHORT).show()
            return
        }

        val now = Date()
        val headerFmt = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale("in", "ID"))
        val fileFmt = SimpleDateFormat("yyyyMMdd-HHmm", Locale.getDefault())
        val txFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        val totalSum = list.sumOf { it.totalAmount }

        pendingTxtExportContent = buildString {
            appendLine("========================================")
            appendLine("        LAPORAN PENJUALAN ZEEPOS        ")
            appendLine("========================================")
            appendLine("Dibuat  : ${headerFmt.format(now)}")
            appendLine("Filter  : ${filterLabel(currentTxFilter)}")
            appendLine("Jumlah  : ${list.size} transaksi")
            appendLine("Total   : ${PosCatalog.formatRupiah(totalSum)}")
            appendLine("----------------------------------------")
            appendLine()

            list.forEachIndexed { idx, tx ->
                val parsed = try {
                    JSONObject(tx.payloadJson)
                } catch (_: Exception) {
                    null
                }
                val payment = parsed?.let {
                    it.optString("payment_method")
                        .ifBlank { it.optString("paymentMethod") }
                        .ifBlank { it.optString("metode_bayar") }
                        .ifBlank { "Tunai" }
                } ?: "Tunai"

                appendLine("${idx + 1}. ${tx.invoiceNo}  [${statusLabel(tx.syncStatus)}]")
                appendLine("   Waktu   : ${txFmt.format(Date(tx.createdAt))}")
                appendLine("   Kasir   : ${tx.cashier} | Bayar: $payment")
                appendLine("   Ref     : ${tx.clientTxId.take(8).uppercase(Locale.getDefault())}")

                val items = parsed?.optJSONArray("items")
                if (items != null && items.length() > 0) {
                    appendLine("   Pesanan :")
                    for (i in 0 until items.length()) {
                        val item = items.optJSONObject(i) ?: continue
                        val name = item.optString("name", "Item")
                        val qty = item.optInt("qty", 1)
                        val price = item.optInt("price", 0)
                        appendLine("     - $name (${qty}x ${PosCatalog.formatRupiah(price)}) = ${PosCatalog.formatRupiah(qty * price)}")
                    }
                }
                appendLine("   Total   : ${PosCatalog.formatRupiah(tx.totalAmount)}")
                appendLine("----------------------------------------")
            }
            appendLine("Total Keseluruhan: ${PosCatalog.formatRupiah(totalSum)}")
            appendLine("========================================")
        }

        val fileName = "laporan-penjualan-${fileFmt.format(now)}.txt"
        createTxtFileLauncher.launch(fileName)
    }

    private fun exportSingleTransactionToTxt(tx: LocalTransaction) {
        val dateFormat = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale("in", "ID"))
        val parsed = try {
            JSONObject(tx.payloadJson)
        } catch (_: Exception) {
            null
        }
        val payment = parsed?.let {
            it.optString("payment_method")
                .ifBlank { it.optString("paymentMethod") }
                .ifBlank { it.optString("metode_bayar") }
                .ifBlank { "Tunai" }
        } ?: "Tunai"

        pendingTxtExportContent = buildString {
            appendLine("========================================")
            appendLine("             STRUK ZEEPOS BT            ")
            appendLine("========================================")
            appendLine("No. Nota : ${tx.invoiceNo}")
            appendLine("Tanggal  : ${dateFormat.format(Date(tx.createdAt))}")
            appendLine("Kasir    : ${tx.cashier}")
            appendLine("Bayar    : $payment")
            appendLine("Status   : ${statusLabel(tx.syncStatus)}")
            appendLine("No. Ref  : ${tx.clientTxId.take(8).uppercase(Locale.getDefault())}")
            appendLine("----------------------------------------")

            val items = parsed?.optJSONArray("items")
            if (items != null && items.length() > 0) {
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val name = item.optString("name", "Item")
                    val qty = item.optInt("qty", 1)
                    val price = item.optInt("price", 0)
                    appendLine("$name")
                    appendLine("  ${qty}x ${PosCatalog.formatRupiah(price)} = ${PosCatalog.formatRupiah(qty * price)}")
                }
            } else {
                appendLine("(Tidak ada rincian item)")
            }
            appendLine("----------------------------------------")
            appendLine("TOTAL    : ${PosCatalog.formatRupiah(tx.totalAmount)}")
            appendLine("========================================")
            appendLine("Terima kasih!")
        }

        val safeInvoice = tx.invoiceNo.replace(Regex("[^A-Za-z0-9_-]"), "-")
        createTxtFileLauncher.launch("struk-$safeInvoice.txt")
    }

    private fun showTransactionDetailDialog(tx: LocalTransaction) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_transaction_detail, null)
        val tvHeader = dialogView.findViewById<TextView>(R.id.tvDetailHeader)
        val tvStatusBadge = dialogView.findViewById<TextView>(R.id.tvDetailStatusBadge)
        val tvMeta = dialogView.findViewById<TextView>(R.id.tvDetailMeta)
        val tvItems = dialogView.findViewById<TextView>(R.id.tvDetailItems)
        val tvTotal = dialogView.findViewById<TextView>(R.id.tvDetailTotal)
        val tvToggleRaw = dialogView.findViewById<TextView>(R.id.btnToggleRawJson)
        val tvRawJson = dialogView.findViewById<TextView>(R.id.tvDetailRawJson)
        val btnReprint = dialogView.findViewById<Button>(R.id.btnDetailReprint)
        val btnResync = dialogView.findViewById<Button>(R.id.btnDetailResync)
        val btnDownloadTxt = dialogView.findViewById<Button>(R.id.btnDetailDownloadTxt)

        val dateFormat = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale("in", "ID"))
        val parsedObj = try {
            JSONObject(tx.payloadJson)
        } catch (_: Exception) {
            null
        }

        val paymentMethod = parsedObj?.let {
            it.optString("payment_method")
                .ifBlank { it.optString("paymentMethod") }
                .ifBlank { it.optString("metode_bayar") }
                .ifBlank { "Tunai" }
        } ?: "Tunai"

        tvHeader.text = tx.invoiceNo
        tvStatusBadge.text = statusLabel(tx.syncStatus)
        when (tx.syncStatus) {
            TransactionStore.STATUS_SYNCED -> {
                tvStatusBadge.setTextColor(Color.parseColor("#38BDF8"))
                tvStatusBadge.setBackgroundColor(Color.parseColor("#13303E"))
            }
            TransactionStore.STATUS_FAILED -> {
                tvStatusBadge.setTextColor(Color.parseColor("#F87171"))
                tvStatusBadge.setBackgroundColor(Color.parseColor("#311A22"))
            }
            else -> {
                tvStatusBadge.setTextColor(Color.parseColor("#FBBF24"))
                tvStatusBadge.setBackgroundColor(Color.parseColor("#2D2618"))
            }
        }

        tvMeta.text = buildString {
            appendLine("Tanggal      : ${dateFormat.format(Date(tx.createdAt))}")
            appendLine("Kasir        : ${tx.cashier}")
            appendLine("Metode Bayar : $paymentMethod")
            append("No. Referensi: #${tx.clientTxId.take(8).uppercase(Locale.getDefault())}")
        }

        val itemsArray = parsedObj?.optJSONArray("items")
        tvItems.text = if (itemsArray != null && itemsArray.length() > 0) {
            buildString {
                for (i in 0 until itemsArray.length()) {
                    val item = itemsArray.optJSONObject(i) ?: continue
                    val name = item.optString("name", "Item")
                    val qty = item.optInt("qty", 1)
                    val price = item.optInt("price", 0)
                    append("• $name  —  $qty × ${PosCatalog.formatRupiah(price)} = ${PosCatalog.formatRupiah(qty * price)}")
                    if (i < itemsArray.length() - 1) appendLine()
                }
            }
        } else {
            "Tidak ada rincian menu pada transaksi ini."
        }

        tvTotal.text = PosCatalog.formatRupiah(tx.totalAmount)

        tvRawJson.text = try {
            parsedObj?.toString(2) ?: tx.payloadJson
        } catch (_: Exception) {
            tx.payloadJson
        }
        tvToggleRaw.setOnClickListener {
            val isVisible = tvRawJson.visibility == View.VISIBLE
            tvRawJson.visibility = if (isVisible) View.GONE else View.VISIBLE
            tvToggleRaw.text = if (isVisible) "Lihat data teknis ▾" else "Sembunyikan data teknis ▴"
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
            btnResync.text = "Mengirim..."
            syncManager.syncTransactionAsync(tx, getSavedTunnelUrl()) { success, msg ->
                btnResync.isEnabled = true
                btnResync.text = "Kirim Ulang"
                refreshTransactionsDashboard()
                Toast.makeText(
                    this,
                    if (success) "Transaksi terkirim ($msg)" else "Belum terkirim ($msg)",
                    Toast.LENGTH_SHORT
                ).show()
                if (success) dialog.dismiss()
            }
        }

        btnDownloadTxt.setOnClickListener {
            exportSingleTransactionToTxt(tx)
        }

        dialog.show()
    }

    private fun onBtPrintStatus(status: String) {
        val isOk = status.trim().startsWith("OK", ignoreCase = true)
        binding.tvBtStatus.text = "Status cetak: $status"
        binding.tvBtStatus.setTextColor(
            ContextCompat.getColor(this, if (isOk) R.color.status_ok_text else R.color.status_err_text)
        )
        if (isOk) {
            binding.tvBtConnectionBadge.text = "Connected"
            binding.tvBtConnectionBadge.setTextColor(ContextCompat.getColor(this, R.color.status_ok_text))
            binding.tvBtConnectionBadge.setBackgroundColor(ContextCompat.getColor(this, R.color.status_ok_bg))
        }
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
        binding.btnToggleLocalData.text = "Riwayat"
        if (!webViewLoadedOnce) {
            webViewLoadedOnce = true
            binding.webView.loadUrl(getSavedTunnelUrl())
        }
    }

    private fun showPosMode() {
        currentMode = ScreenMode.POS
        binding.webContainer.visibility = View.GONE
        binding.posContainer.visibility = View.VISIBLE
        binding.localDataContainer.visibility = View.GONE
        binding.tvModeBadge.text = "POS"
        binding.btnToggleLocalData.text = "Riwayat"
        updateBtConnectionBadge()
        refreshTransactionsDashboard()
    }

    private fun showLocalDataMode() {
        currentMode = ScreenMode.LOCAL_DATA
        binding.webContainer.visibility = View.GONE
        binding.posContainer.visibility = View.GONE
        binding.localDataContainer.visibility = View.VISIBLE
        binding.tvModeBadge.text = "DATA"
        binding.btnToggleLocalData.text = "POS"
        refreshTransactionsDashboard()
    }

    private fun showUrlConfigDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_url_config, null)
        val etUrl = dialogView.findViewById<EditText>(R.id.etTunnelUrl)
        val btnOpenWebView = dialogView.findViewById<Button>(R.id.btnOpenWebViewFallback)
        val btnCleanReload = dialogView.findViewById<Button>(R.id.btnCleanReload)
        etUrl.setText(getSavedTunnelUrl())
        etUrl.setSelection(etUrl.text.length)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Pengaturan Server & Opsi Web")
            .setView(dialogView)
            .setPositiveButton("Simpan URL") { _, _ ->
                val rawUrl = etUrl.text?.toString()?.trim().orEmpty()
                val normalized = normalizeUrl(rawUrl)
                if (normalized.isEmpty()) {
                    Toast.makeText(this, "URL tidak boleh kosong", Toast.LENGTH_SHORT).show()
                } else {
                    saveTunnelUrl(normalized)
                    Toast.makeText(this, "URL server disimpan", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Default") { _, _ ->
                saveTunnelUrl(DEFAULT_TUNNEL_URL)
                Toast.makeText(this, "URL kembali ke default", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .create()

        btnOpenWebView.setOnClickListener {
            val rawUrl = etUrl.text?.toString()?.trim().orEmpty()
            val normalized = normalizeUrl(rawUrl).ifEmpty { getSavedTunnelUrl() }
            saveTunnelUrl(normalized)
            dialog.dismiss()
            webViewLoadedOnce = true
            showWebMode()
            binding.webErrorBanner.visibility = View.GONE
            binding.webView.loadUrl(normalized)
        }

        btnCleanReload.setOnClickListener {
            val rawUrl = etUrl.text?.toString()?.trim().orEmpty()
            val normalized = normalizeUrl(rawUrl).ifEmpty { getSavedTunnelUrl() }
            saveTunnelUrl(normalized)
            dialog.dismiss()
            webViewLoadedOnce = true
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

    private fun todayDateKey(): String {
        return SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date())
    }

    private fun peekNextInvoiceNo(): String {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = todayDateKey()
        val savedDate = prefs.getString(KEY_INVOICE_DATE, "")
        val baseSeq = if (savedDate == today) prefs.getInt(KEY_INVOICE_SEQ, 0) + 1 else 1
        val existingInvoices = transactionStore.getAll().map { it.invoiceNo }.toSet()

        var seq = baseSeq
        var candidate = formatInvoiceNo(today, seq)
        while (candidate in existingInvoices) {
            seq += 1
            candidate = formatInvoiceNo(today, seq)
        }
        return candidate
    }

    private fun consumeNextInvoiceNo(): String {
        val today = todayDateKey()
        val next = peekNextInvoiceNo()
        val seq = next.substringAfterLast('-').toIntOrNull() ?: 1
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_INVOICE_DATE, today)
            .putInt(KEY_INVOICE_SEQ, seq)
            .apply()
        return next
    }

    private fun formatInvoiceNo(dateKey: String, seq: Int): String {
        return String.format(Locale.US, "INV-%s-%03d", dateKey, seq)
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
                    currentMode == ScreenMode.LOCAL_DATA || currentMode == ScreenMode.WEB -> showPosMode()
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
        private const val KEY_INVOICE_DATE = "invoice_date"
        private const val KEY_INVOICE_SEQ = "invoice_seq"
        private const val HOOK_ASSET_FILE = "zeepos-bt-hook.js"
        private const val FILTER_ALL = "all"
        private const val PAYMENT_CASH = "Tunai"
        private const val PAYMENT_QRIS = "QRIS"
        private const val PAYMENT_TRANSFER = "Transfer"
        const val EXTERNAL_DASHBOARD_URL = "http://103.245.39.75:8021/dashboard"
        const val DEFAULT_TUNNEL_URL = "http://103.245.39.75:8021"
        private const val DEFAULT_CASHIER = "Kasir 1"
    }
}
