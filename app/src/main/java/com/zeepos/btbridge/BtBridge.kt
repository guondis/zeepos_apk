package com.zeepos.btbridge

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Native Bluetooth RFCOMM bridge exposed to WebView as `window.AndroidBT`
 * and callable directly from the built-in POS UI.
 */
class BtBridge(
    private val context: Context = ZeeposApp.appContext,
    private val onResult: ((String) -> Unit)? = null
) {

    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun print(jsonPayload: String) {
        val trimmedPayload = jsonPayload.trim()
        if (trimmedPayload.isEmpty()) {
            deliverResult("ERROR: Payload JSON kosong")
            return
        }

        executor.execute {
            val status = sendOverBluetooth(trimmedPayload)
            deliverResult(status)
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendOverBluetooth(payload: String): String {
        if (!hasConnectPermission()) {
            return "ERROR: Izin Bluetooth (BLUETOOTH_CONNECT) belum diberikan"
        }

        val bluetoothManager =
            context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter = bluetoothManager?.adapter
            ?: return "ERROR: Perangkat tidak mendukung Bluetooth"

        if (!adapter.isEnabled) {
            return "ERROR: Bluetooth tidak aktif"
        }

        val bondedDevices = try {
            adapter.bondedDevices
        } catch (se: SecurityException) {
            return "ERROR: Akses perangkat Bluetooth ditolak (${se.message})"
        }

        val targetDevice: BluetoothDevice = bondedDevices
            ?.firstOrNull { it.name == TARGET_DEVICE_NAME }
            ?: bondedDevices?.firstOrNull {
                it.name?.equals(TARGET_DEVICE_NAME, ignoreCase = true) == true
            }
            ?: return "ERROR: Perangkat '$TARGET_DEVICE_NAME' belum di-pair"

        cancelDiscoveryIfPermitted(adapter)

        var socket: BluetoothSocket? = null
        var reader: BufferedReader? = null

        return try {
            socket = connectWithFallback(targetDevice)
            val data = (payload + "\n").toByteArray(Charsets.UTF_8)
            val outputStream = socket.outputStream
            outputStream.write(data)
            outputStream.flush()

            reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
            val firstLine = reader.readLine()?.trim()
            if (firstLine.isNullOrEmpty()) {
                "ERROR: Tidak ada balasan dari '$TARGET_DEVICE_NAME'"
            } else {
                firstLine
            }
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            "ERROR: Gagal cetak ke '$TARGET_DEVICE_NAME' ($msg)"
        } finally {
            try {
                reader?.close()
            } catch (_: Exception) {
            }
            try {
                socket?.close()
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    @Throws(IOException::class)
    private fun connectWithFallback(device: BluetoothDevice): BluetoothSocket {
        var primarySocket: BluetoothSocket? = null
        try {
            primarySocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
            primarySocket.connect()
            return primarySocket
        } catch (primaryEx: IOException) {
            try {
                primarySocket?.close()
            } catch (_: Exception) {
            }

            return try {
                val createRfcommMethod = device.javaClass.getMethod(
                    "createRfcommSocket",
                    Int::class.javaPrimitiveType
                )
                val fallbackSocket = createRfcommMethod.invoke(device, FALLBACK_RFCOMM_CHANNEL) as BluetoothSocket
                fallbackSocket.connect()
                fallbackSocket
            } catch (fallbackEx: Exception) {
                throw IOException(
                    "SPP & fallback channel $FALLBACK_RFCOMM_CHANNEL gagal: ${fallbackEx.message ?: primaryEx.message}",
                    fallbackEx
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun cancelDiscoveryIfPermitted(adapter: BluetoothAdapter) {
        val canCancel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_SCAN
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_ADMIN
            ) == PackageManager.PERMISSION_GRANTED
        }

        if (canCancel) {
            try {
                if (adapter.isDiscovering) {
                    adapter.cancelDiscovery()
                }
            } catch (_: SecurityException) {
            }
        }
    }

    private fun hasConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun deliverResult(status: String) {
        mainHandler.post {
            Toast.makeText(
                context.applicationContext,
                "BT Print: $status",
                Toast.LENGTH_SHORT
            ).show()
            onResult?.invoke(status)
            globalListener?.invoke(status)
        }
    }

    companion object {
        const val TARGET_DEVICE_NAME = "office-01"
        private const val FALLBACK_RFCOMM_CHANNEL = 2
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val executor = Executors.newSingleThreadExecutor()

        @Volatile
        var globalListener: ((String) -> Unit)? = null
    }
}
