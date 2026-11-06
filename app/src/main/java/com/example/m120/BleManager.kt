package com.example.m120

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

@SuppressLint("MissingPermission")
class BleManager(private val context: Context) {
    companion object {
        val SERVICE: UUID = UUID.fromString("0000ffb0-0000-1000-8000-00805f9b34fb")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    val state = MutableStateFlow("Отключено")
    val measurements = MutableSharedFlow<Double>(extraBufferCapacity = 16)

    private var gatt: BluetoothGatt? = null
    private var lastDevice: BluetoothDevice? = null
    private var userWantsConnection = false
    private val handler = Handler(Looper.getMainLooper())
    private val notifyQueue = ArrayDeque<BluetoothGattCharacteristic>()
    private val adapter
        get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    private val scanCb = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) {
            val name = result.device.name ?: return
            Log.d("M120", "Найдено устройство: $name")
            if (name.contains("M120", true) || name.contains("M130", true) ||
                name.contains("Mileseey", true)
            ) {
                adapter.bluetoothLeScanner?.stopScan(this)
                state.value = "Подключение к $name…"
                connect(result.device)
            }
        }
    }

    fun startScan() {
        userWantsConnection = true
        val known = lastDevice
        if (known != null) {
            state.value = "Переподключение…"
            connect(known)
        } else {
            state.value = "Поиск M120…"
            adapter.bluetoothLeScanner?.startScan(scanCb)
        }
    }

    private fun scheduleReconnect() {
        if (!userWantsConnection) return
        state.value = "Потеряна связь, переподключение через 3 с…"
        handler.postDelayed({ if (userWantsConnection) startScan() }, 3000)
    }

    private fun connect(device: BluetoothDevice) {
        lastDevice = device
        gatt = device.connectGatt(context, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    state.value = "Подключено"
                    g.discoverServices()
                } else {
                    g.close()
                    scheduleReconnect()
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val service = g.getService(SERVICE)
                if (service == null) {
                    state.value = "Сервис не найден"
                    return
                }
                notifyQueue.clear()
                service.characteristics.forEach { ch ->
                    val canNotify = ch.properties and
                            (BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                                    BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                    if (canNotify) notifyQueue.add(ch)
                }
                enableNext(g)
            }

            override fun onDescriptorWrite(
                g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int
            ) {
                enableNext(g)
            }

            override fun onCharacteristicChanged(
                g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray
            ) {
                handle(ch.uuid, value)
            }

            @Deprecated("для Android 12 и ниже")
            override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION") val v = ch.value ?: return
                handle(ch.uuid, v)
            }
        })
    }

    private fun enableNext(g: BluetoothGatt) {
        val ch = notifyQueue.removeFirstOrNull() ?: run {
            state.value = "Готово, делайте замер"
            return
        }
        g.setCharacteristicNotification(ch, true)
        val d = ch.getDescriptor(CCCD) ?: return enableNext(g)
        val useIndicate =
            ch.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 &&
                    ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0
        @Suppress("DEPRECATION")
        d.value = if (useIndicate) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        @Suppress("DEPRECATION")
        g.writeDescriptor(d)
    }

    private fun handle(uuid: UUID, value: ByteArray) {
        Log.d("M120", "Данные от $uuid: " + value.joinToString(" ") { "%02X".format(it) })
        MeasurementParser.parse(value)?.let { measurements.tryEmit(it) }
    }

    fun disconnect() {
        userWantsConnection = false
        handler.removeCallbacksAndMessages(null)
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        state.value = "Отключено"
    }
}