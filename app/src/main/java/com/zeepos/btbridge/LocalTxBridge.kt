package com.zeepos.btbridge

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.util.UUID

/**
 * JavascriptInterface exposed to WebView as `window.ZeeposStore`
 * for offline-first SQLite transaction persistence & retry sync.
 */
class LocalTxBridge(
    private val store: TransactionStore,
    private val syncManager: TransactionSyncManager,
    private val getBaseUrl: () -> String,
    private val onStoreUpdated: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun saveTransaction(payloadJson: String): String {
        val parsed = try {
            JSONObject(payloadJson)
        } catch (_: Exception) {
            JSONObject()
        }

        val clientTxId = parsed.optString("client_tx_id").trim()
            .ifEmpty { UUID.randomUUID().toString() }
        parsed.put("client_tx_id", clientTxId)

        val totalAmount = when {
            parsed.has("total_amount") -> parsed.optDouble("total_amount", 0.0).toInt()
            parsed.has("total") -> parsed.optDouble("total", 0.0).toInt()
            else -> 0
        }

        val normalizedJson = parsed.toString()
        val saved = store.insertPending(
            payloadJson = normalizedJson,
            totalAmount = totalAmount,
            clientTxId = clientTxId
        )

        notifyUpdated()

        syncManager.syncTransactionAsync(saved, getBaseUrl()) { _, _ ->
            notifyUpdated()
        }

        return saved.clientTxId
    }

    @JavascriptInterface
    fun getTransactionsJson(): String {
        return store.getAllAsJsonArray().toString()
    }

    @JavascriptInterface
    fun getPendingTransactionsJson(): String {
        return store.getPendingAndFailedAsJsonArray().toString()
    }

    @JavascriptInterface
    fun getPendingCount(): Int {
        return store.countPendingAndFailed()
    }

    @JavascriptInterface
    fun markSynced(clientTxId: String) {
        if (clientTxId.isNotBlank()) {
            store.markSynced(clientTxId)
            notifyUpdated()
        }
    }

    @JavascriptInterface
    fun markFailed(clientTxId: String) {
        if (clientTxId.isNotBlank()) {
            store.markFailed(clientTxId)
            notifyUpdated()
        }
    }

    @JavascriptInterface
    fun syncPending() {
        syncManager.syncAllPendingAsync(getBaseUrl()) { _, _ ->
            notifyUpdated()
        }
    }

    private fun notifyUpdated() {
        mainHandler.post {
            onStoreUpdated()
        }
    }
}
