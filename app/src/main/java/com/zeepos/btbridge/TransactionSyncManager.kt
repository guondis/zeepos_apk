package com.zeepos.btbridge

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Sends pending/failed local SQLite transactions to the ZEEPOS backend server in the background.
 */
class TransactionSyncManager(
    private val store: TransactionStore
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun syncTransactionAsync(
        tx: LocalTransaction,
        baseUrl: String,
        onDone: ((success: Boolean, message: String) -> Unit)? = null
    ) {
        executor.execute {
            val (success, msg) = postTransactionBlocking(tx, baseUrl)
            mainHandler.post {
                onDone?.invoke(success, msg)
            }
        }
    }

    fun syncAllPendingAsync(
        baseUrl: String,
        onComplete: ((syncedCount: Int, failedCount: Int) -> Unit)? = null
    ) {
        executor.execute {
            val pending = store.getPendingAndFailed()
            var syncedCount = 0
            var failedCount = 0
            for (tx in pending) {
                val (success, _) = postTransactionBlocking(tx, baseUrl)
                if (success) {
                    syncedCount += 1
                } else {
                    failedCount += 1
                }
            }
            mainHandler.post {
                onComplete?.invoke(syncedCount, failedCount)
            }
        }
    }

    private fun postTransactionBlocking(tx: LocalTransaction, baseUrl: String): Pair<Boolean, String> {
        val trimmedBase = baseUrl.trim().trimEnd('/')
        if (trimmedBase.isEmpty()) {
            store.markFailed(tx.clientTxId)
            return false to "URL server kosong"
        }

        val endpoint = "$trimmedBase$SYNC_PATH"
        var connection: HttpURLConnection? = null
        return try {
            val bodyObj = try {
                JSONObject(tx.payloadJson)
            } catch (_: Exception) {
                JSONObject().put("raw_payload", tx.payloadJson)
            }
            bodyObj.put("client_tx_id", tx.clientTxId)
            bodyObj.put("total_amount", tx.totalAmount)
            val bodyBytes = bodyObj.toString().toByteArray(Charsets.UTF_8)

            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = 8000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("X-Client-Tx-Id", tx.clientTxId)
            }

            connection.outputStream.use { out ->
                out.write(bodyBytes)
                out.flush()
            }

            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_CREATED) {
                store.markSynced(tx.clientTxId)
                true to "HTTP $code"
            } else {
                store.markFailed(tx.clientTxId)
                false to "HTTP $code"
            }
        } catch (e: Exception) {
            store.markFailed(tx.clientTxId)
            false to (e.message ?: e.javaClass.simpleName)
        } finally {
            try {
                connection?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        const val SYNC_PATH = "/api/transactions"
        private val executor = Executors.newSingleThreadExecutor()
    }
}
