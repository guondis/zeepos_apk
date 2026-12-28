package com.zeepos.btbridge

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class LocalTransaction(
    val clientTxId: String,
    val payloadJson: String,
    val totalAmount: Int,
    val syncStatus: String,
    val retryCount: Int,
    val createdAt: Long
) {
    fun toJsonObject(): JSONObject {
        val obj = JSONObject()
        obj.put("client_tx_id", clientTxId)
        obj.put("payload_json", payloadJson)
        obj.put("total_amount", totalAmount)
        obj.put("sync_status", syncStatus)
        obj.put("retry_count", retryCount)
        obj.put("created_at", createdAt)
        try {
            obj.put("payload", JSONObject(payloadJson))
        } catch (_: Exception) {
            obj.put("payload", JSONObject())
        }
        return obj
    }

    val invoiceNo: String
        get() = try {
            JSONObject(payloadJson).optString("invoice_no", clientTxId.take(8))
        } catch (_: Exception) {
            clientTxId.take(8)
        }

    val cashier: String
        get() = try {
            JSONObject(payloadJson).optString("cashier", "-")
        } catch (_: Exception) {
            "-"
        }
}

/**
 * Persistent native Android SQLite storage for offline-first transactions.
 */
class TransactionStore(
    context: Context = ZeeposApp.appContext
) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_TRANSACTIONS (
                $COL_CLIENT_TX_ID TEXT PRIMARY KEY,
                $COL_PAYLOAD_JSON TEXT NOT NULL,
                $COL_TOTAL_AMOUNT INTEGER NOT NULL,
                $COL_SYNC_STATUS TEXT NOT NULL DEFAULT '$STATUS_PENDING',
                $COL_RETRY_COUNT INTEGER NOT NULL DEFAULT 0,
                $COL_CREATED_AT INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Keep existing transactions intact across upgrades.
    }

    @Synchronized
    fun insertPending(
        payloadJson: String,
        totalAmount: Int,
        clientTxId: String = UUID.randomUUID().toString(),
        createdAt: Long = System.currentTimeMillis()
    ): LocalTransaction {
        val db = writableDatabase
        val values = ContentValues().apply {
            put(COL_CLIENT_TX_ID, clientTxId)
            put(COL_PAYLOAD_JSON, payloadJson)
            put(COL_TOTAL_AMOUNT, totalAmount)
            put(COL_SYNC_STATUS, STATUS_PENDING)
            put(COL_RETRY_COUNT, 0)
            put(COL_CREATED_AT, createdAt)
        }
        // CONFLICT_IGNORE prevents duplicate client_tx_id entries.
        db.insertWithOnConflict(TABLE_TRANSACTIONS, null, values, SQLiteDatabase.CONFLICT_IGNORE)
        return getById(clientTxId) ?: LocalTransaction(
            clientTxId = clientTxId,
            payloadJson = payloadJson,
            totalAmount = totalAmount,
            syncStatus = STATUS_PENDING,
            retryCount = 0,
            createdAt = createdAt
        )
    }

    @Synchronized
    fun getById(clientTxId: String): LocalTransaction? {
        val db = readableDatabase
        db.query(
            TABLE_TRANSACTIONS,
            null,
            "$COL_CLIENT_TX_ID = ?",
            arrayOf(clientTxId),
            null,
            null,
            null,
            "1"
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toLocalTransaction() else null
        }
    }

    @Synchronized
    fun getAll(): List<LocalTransaction> {
        val result = mutableListOf<LocalTransaction>()
        val db = readableDatabase
        db.query(
            TABLE_TRANSACTIONS,
            null,
            null,
            null,
            null,
            null,
            "$COL_CREATED_AT DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.toLocalTransaction())
            }
        }
        return result
    }

    @Synchronized
    fun getPendingAndFailed(): List<LocalTransaction> {
        val result = mutableListOf<LocalTransaction>()
        val db = readableDatabase
        db.query(
            TABLE_TRANSACTIONS,
            null,
            "$COL_SYNC_STATUS IN (?, ?)",
            arrayOf(STATUS_PENDING, STATUS_FAILED),
            null,
            null,
            "$COL_CREATED_AT ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.toLocalTransaction())
            }
        }
        return result
    }

    @Synchronized
    fun countPendingAndFailed(): Int {
        val db = readableDatabase
        db.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_TRANSACTIONS WHERE $COL_SYNC_STATUS IN (?, ?)",
            arrayOf(STATUS_PENDING, STATUS_FAILED)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    @Synchronized
    fun markSynced(clientTxId: String) {
        val values = ContentValues().apply {
            put(COL_SYNC_STATUS, STATUS_SYNCED)
        }
        writableDatabase.update(
            TABLE_TRANSACTIONS,
            values,
            "$COL_CLIENT_TX_ID = ?",
            arrayOf(clientTxId)
        )
    }

    @Synchronized
    fun markFailed(clientTxId: String) {
        writableDatabase.execSQL(
            """
            UPDATE $TABLE_TRANSACTIONS
            SET $COL_SYNC_STATUS = ?, $COL_RETRY_COUNT = $COL_RETRY_COUNT + 1
            WHERE $COL_CLIENT_TX_ID = ?
            """.trimIndent(),
            arrayOf(STATUS_FAILED, clientTxId)
        )
    }

    fun getAllAsJsonArray(): JSONArray {
        val arr = JSONArray()
        for (tx in getAll()) {
            arr.put(tx.toJsonObject())
        }
        return arr
    }

    fun getPendingAndFailedAsJsonArray(): JSONArray {
        val arr = JSONArray()
        for (tx in getPendingAndFailed()) {
            arr.put(tx.toJsonObject())
        }
        return arr
    }

    private fun android.database.Cursor.toLocalTransaction(): LocalTransaction {
        return LocalTransaction(
            clientTxId = getString(getColumnIndexOrThrow(COL_CLIENT_TX_ID)),
            payloadJson = getString(getColumnIndexOrThrow(COL_PAYLOAD_JSON)),
            totalAmount = getInt(getColumnIndexOrThrow(COL_TOTAL_AMOUNT)),
            syncStatus = getString(getColumnIndexOrThrow(COL_SYNC_STATUS)),
            retryCount = getInt(getColumnIndexOrThrow(COL_RETRY_COUNT)),
            createdAt = getLong(getColumnIndexOrThrow(COL_CREATED_AT))
        )
    }

    companion object {
        const val DB_NAME = "zeepos_offline.db"
        const val DB_VERSION = 1
        const val TABLE_TRANSACTIONS = "transactions"

        const val COL_CLIENT_TX_ID = "client_tx_id"
        const val COL_PAYLOAD_JSON = "payload_json"
        const val COL_TOTAL_AMOUNT = "total_amount"
        const val COL_SYNC_STATUS = "sync_status"
        const val COL_RETRY_COUNT = "retry_count"
        const val COL_CREATED_AT = "created_at"

        const val STATUS_PENDING = "pending"
        const val STATUS_SYNCED = "synced"
        const val STATUS_FAILED = "failed"
    }
}
