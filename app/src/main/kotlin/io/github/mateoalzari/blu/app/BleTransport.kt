package io.github.mateoalzari.blu.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.mateoalzari.blu.protocol.BleProtocol
import io.github.mateoalzari.blu.protocol.ConnectionId
import java.util.UUID

sealed interface LinkState {
    data object Stopped : LinkState
    data object BluetoothOff : LinkState
    data class Failed(val reason: String) : LinkState
    data object Searching : LinkState
    data object Connecting : LinkState
    data class Connected(val mtu: Int) : LinkState
}

/**
 * Transporte BLE: por ahora, un solo vecino a la vez. Mueve bytes; no sabe qué significan.
 *
 * Todo el estado se toca solo en el hilo principal: los callbacks de Bluetooth, que llegan en
 * otros hilos, pasan primero por [handler]. Hay que tener los permisos antes de llamar a [start].
 */
@SuppressLint("MissingPermission")
class BleTransport(
    private val context: Context,
    private val ownId: ConnectionId,
    private val listener: Listener,
) {
    interface Listener {
        fun onState(state: LinkState)
        fun onReceived(bytes: ByteArray)

        /** El envío entero se entregó al Bluetooth de este teléfono. No confirma que haya llegado. */
        fun onSent(sendId: Long)
        fun onSendFailed(sendId: Long)
    }

    private sealed interface Link {
        val mtu: Int

        class AsCentral(
            val gatt: BluetoothGatt,
            val data: BluetoothGattCharacteristic,
            override val mtu: Int,
        ) : Link

        class AsPeripheral(val device: BluetoothDevice, override val mtu: Int) : Link
    }

    private val handler = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? = manager?.adapter

    private var started = false
    private var link: Link? = null

    private var server: BluetoothGattServer? = null
    private var serverCallback: ServerCallback? = null
    private var serverData: BluetoothGattCharacteristic? = null
    private val serverMtus = mutableMapOf<String, Int>()

    private var gatt: BluetoothGatt? = null
    private var gattMtu = BleProtocol.DEFAULT_MTU
    private var discoveringServices = false

    private var scanner: BluetoothLeScanner? = null
    private var lastScanStart: Long? = null
    private var advertiser: BluetoothLeAdvertiser? = null

    /** Un paquete que sale en una o más escrituras. */
    private class Outgoing(val id: Long, val writes: List<ByteArray>) {
        var next = 0
    }

    private val outbox = ArrayDeque<Outgoing>()
    private var sending = false

    // --- Encendido y apagado ---

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> if (server == null) bringUp()
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    tearDown()
                    listener.onState(LinkState.BluetoothOff)
                }
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        // El aviso lo manda la app de Bluetooth del sistema, por eso va como EXPORTED.
        ContextCompat.registerReceiver(
            context,
            bluetoothReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        bringUp()
    }

    fun stop() {
        if (!started) return
        started = false
        context.unregisterReceiver(bluetoothReceiver)
        tearDown()
        listener.onState(LinkState.Stopped)
    }

    private fun bringUp() {
        val adapter = adapter
        if (adapter == null) {
            listener.onState(LinkState.Failed("Este teléfono no tiene Bluetooth"))
            return
        }
        if (!adapter.isEnabled) {
            listener.onState(LinkState.BluetoothOff)
            return
        }
        val callback = ServerCallback()
        serverCallback = callback
        val opened = manager?.openGattServer(context, callback)
        server = opened
        val data = BluetoothGattCharacteristic(
            DATA_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        data.addDescriptor(
            BluetoothGattDescriptor(
                CCCD_UUID,
                BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
            ),
        )
        serverData = data
        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(data)
        // La búsqueda empieza recién en onServiceAdded, cuando ya nos pueden escribir.
        if (opened == null || !opened.addService(service)) {
            tearDown()
            listener.onState(LinkState.Failed("No se pudo abrir el servicio Bluetooth"))
        }
    }

    private fun tearDown() {
        handler.removeCallbacksAndMessages(null)
        stopScan()
        stopAdvertising()
        closeGatt()
        (link as? Link.AsPeripheral)?.let { server?.cancelConnection(it.device) }
        clearLink()
        serverCallback = null
        server?.close()
        server = null
        serverData = null
        serverMtus.clear()
    }

    // --- Descubrimiento ---

    private fun startDiscovery() {
        listener.onState(LinkState.Searching)
        startAdvertising()
        // Android bloquea en silencio a la app que inicia más de 5 búsquedas en 30 segundos.
        val wait = lastScanStart
            ?.let { it + MIN_SCAN_INTERVAL_MS - SystemClock.elapsedRealtime() }
            ?.coerceAtLeast(0) ?: 0
        handler.removeCallbacks(startScanTask)
        handler.postDelayed(startScanTask, wait)
    }

    private val startScanTask = Runnable { startScan() }

    private fun startScan() {
        if (link != null || gatt != null || scanner != null) return
        val leScanner = adapter?.bluetoothLeScanner ?: return
        scanner = leScanner
        lastScanStart = SystemClock.elapsedRealtime()
        val filter = ScanFilter.Builder().setServiceUuid(SERVICE_PARCEL_UUID).build()
        // En Android la búsqueda siempre es activa, o sea que pide la scan response.
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        leScanner.startScan(listOf(filter), settings, scanCallback)
    }

    private fun stopScan() {
        handler.removeCallbacks(startScanTask)
        if (adapter?.isEnabled == true) scanner?.stopScan(scanCallback)
        scanner = null
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post {
                if (scanner == null || link != null || gatt != null) return@post
                // Sin ID todavía no llegó la scan response: se espera el resultado siguiente.
                val peerId = result.scanRecord
                    ?.getServiceData(SERVICE_PARCEL_UUID)
                    ?.let(ConnectionId::fromBytes)
                    ?: return@post
                if (ownId.initiatesConnectionTo(peerId)) connect(result.device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post {
                if (scanner == null) return@post
                Log.w(TAG, "Falló la búsqueda: $errorCode")
                scanner = null
                listener.onState(LinkState.Failed("Falló la búsqueda de teléfonos ($errorCode)"))
            }
        }
    }

    private fun startAdvertising() {
        if (advertiser != null) return
        val leAdvertiser = adapter?.bluetoothLeAdvertiser
        if (leAdvertiser == null) {
            Log.w(TAG, "Este teléfono no puede anunciarse por BLE")
            listener.onState(LinkState.Failed("Este teléfono no puede anunciarse por Bluetooth"))
            return
        }
        advertiser = leAdvertiser
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .build()
        // 31 bytes por paquete: el UUID va en el anuncio y el ID, en la scan response.
        val advertisement = AdvertiseData.Builder()
            .addServiceUuid(SERVICE_PARCEL_UUID)
            .build()
        val scanResponse = AdvertiseData.Builder()
            .addServiceData(SERVICE_PARCEL_UUID, ownId.toBytes())
            .build()
        leAdvertiser.startAdvertising(settings, advertisement, scanResponse, advertiseCallback)
    }

    private fun stopAdvertising() {
        if (adapter?.isEnabled == true) advertiser?.stopAdvertising(advertiseCallback)
        advertiser = null
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartFailure(errorCode: Int) {
            handler.post {
                if (advertiser == null || errorCode == ADVERTISE_FAILED_ALREADY_STARTED) return@post
                Log.w(TAG, "Falló el anuncio: $errorCode")
                advertiser = null
                listener.onState(LinkState.Failed("No se pudo anunciar este teléfono ($errorCode)"))
            }
        }
    }

    // --- Conexión como central (este teléfono tiene el ID más bajo) ---

    private fun connect(device: BluetoothDevice) {
        stopScan()
        stopAdvertising()
        gattMtu = BleProtocol.DEFAULT_MTU
        discoveringServices = false
        listener.onState(LinkState.Connecting)
        gatt = device.connectGatt(context, false, clientCallback, BluetoothDevice.TRANSPORT_LE)
        if (gatt == null) {
            startDiscovery()
        } else {
            handler.postDelayed(connectTimeout, CONNECT_TIMEOUT_MS)
        }
    }

    private val connectTimeout = Runnable { dropCentral("se agotó el tiempo") }

    private fun dropCentral(reason: String) {
        Log.i(TAG, "Conexión como central terminada: $reason")
        closeGatt()
        clearLink()
        startDiscovery()
    }

    private fun closeGatt() {
        handler.removeCallbacks(connectTimeout)
        gatt?.disconnect()
        gatt?.close()
        gatt = null
    }

    private val clientCallback = object : BluetoothGattCallback() {
        private fun onMain(source: BluetoothGatt, block: () -> Unit) {
            handler.post { if (gatt === source) block() }
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) =
            onMain(g) {
                if (status != BluetoothGatt.GATT_SUCCESS ||
                    newState == BluetoothProfile.STATE_DISCONNECTED
                ) {
                    dropCentral("estado $newState, código $status")
                } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                    // El MTU va primero: así los dos lados conocen el límite antes de escribir.
                    if (!g.requestMtu(BleProtocol.REQUESTED_MTU)) discoverServices(g)
                }
            }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) = onMain(g) {
            if (status == BluetoothGatt.GATT_SUCCESS) gattMtu = mtu
            if (link == null) discoverServices(g)
        }

        private fun discoverServices(g: BluetoothGatt) {
            if (discoveringServices) return
            discoveringServices = true
            if (!g.discoverServices()) dropCentral("no se pudieron pedir los servicios")
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = onMain(g) {
            val data = g.getService(SERVICE_UUID)?.getCharacteristic(DATA_UUID)
            val cccd = data?.getDescriptor(CCCD_UUID)
            if (cccd == null ||
                !g.setCharacteristicNotification(data, true) ||
                !g.enableNotifications(cccd)
            ) {
                dropCentral("el otro teléfono no ofrece el servicio de Blu (código $status)")
            }
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) = onMain(g) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                handler.removeCallbacks(connectTimeout)
                linkReady(Link.AsCentral(g, descriptor.characteristic, gattMtu))
            } else {
                dropCentral("no se pudieron activar los avisos (código $status)")
            }
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) = onMain(g) { sendFinished(status == BluetoothGatt.GATT_SUCCESS) }

        // Android 13 o superior
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) = onMain(g) { listener.onReceived(value) }

        // Android 12 o anterior: el valor se copia acá, antes de cambiar de hilo.
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            val value = characteristic.value?.copyOf() ?: return
            onMain(g) { listener.onReceived(value) }
        }
    }

    // --- Conexión como periférico (este teléfono tiene el ID más alto) ---

    private inner class ServerCallback : BluetoothGattServerCallback() {
        private fun onMain(block: () -> Unit) {
            handler.post { if (serverCallback === this) block() }
        }

        override fun onServiceAdded(status: Int, service: BluetoothGattService) = onMain {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                startDiscovery()
            } else {
                tearDown()
                listener.onState(LinkState.Failed("No se pudo abrir el servicio Bluetooth ($status)"))
            }
        }

        // También avisa de las conexiones que inició este teléfono como central. Por eso un vecino
        // cuenta como conectado recién cuando activa los avisos, no acá.
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) =
            onMain {
                if (newState != BluetoothProfile.STATE_DISCONNECTED) return@onMain
                serverMtus.remove(device.address)
                if (isPeer(device)) {
                    Log.i(TAG, "Conexión como periférico terminada: código $status")
                    clearLink()
                    startDiscovery()
                }
            }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) = onMain {
            serverMtus[device.address] = mtu
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            descriptor: BluetoothGattDescriptor,
        ) = onMain {
            val value =
                if (isPeer(device)) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray,
        ) = onMain {
            val subscribes = value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            // Por ahora hay un solo vecino: si ya hay uno, o se está conectando, se rechaza.
            val busy = gatt != null || (link != null && !isPeer(device))
            val accepted = !preparedWrite && !(subscribes && busy)
            if (responseNeeded) {
                val status =
                    if (accepted) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE
                server?.sendResponse(device, requestId, status, 0, null)
            }
            if (!accepted) {
                server?.cancelConnection(device)
            } else if (subscribes && link == null) {
                val mtu = serverMtus[device.address] ?: BleProtocol.DEFAULT_MTU
                linkReady(Link.AsPeripheral(device, mtu))
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray,
        ) = onMain {
            // Blu escribe siempre sin respuesta y sin partir la escritura; lo demás no es de Blu.
            if (responseNeeded) {
                server?.sendResponse(
                    device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, 0, null,
                )
            } else if (!preparedWrite && isPeer(device)) {
                listener.onReceived(value)
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) = onMain {
            if (isPeer(device)) sendFinished(status == BluetoothGatt.GATT_SUCCESS)
        }

        private fun isPeer(device: BluetoothDevice) =
            (link as? Link.AsPeripheral)?.device?.address == device.address
    }

    // --- Vecino conectado ---

    private fun linkReady(newLink: Link) {
        stopScan()
        stopAdvertising()
        link = newLink
        listener.onState(LinkState.Connected(newLink.mtu))
    }

    private fun clearLink() {
        link = null
        sending = false
        val pending = outbox.toList()
        outbox.clear()
        pending.forEach { listener.onSendFailed(it.id) }
    }

    /**
     * Manda [writes] en orden. Si una falla, se abandona el resto y el envío [id] cuenta como
     * fallido. Los envíos van de a uno: Android rechaza una escritura si la anterior no terminó.
     */
    fun send(id: Long, writes: List<ByteArray>) {
        require(writes.isNotEmpty())
        if (link == null) {
            listener.onSendFailed(id)
            return
        }
        outbox.addLast(Outgoing(id, writes))
        sendNext()
    }

    private fun sendNext() {
        while (!sending) {
            val current = outbox.firstOrNull() ?: return
            val bytes = current.writes[current.next]
            sending = when (val link = link) {
                is Link.AsCentral -> link.gatt.writeNoResponse(link.data, bytes)
                is Link.AsPeripheral -> notify(link.device, bytes)
                null -> false
            }
            if (!sending) {
                outbox.removeFirst()
                listener.onSendFailed(current.id)
            }
        }
    }

    private fun sendFinished(success: Boolean) {
        if (!sending) return
        sending = false
        val current = outbox.first()
        current.next++
        if (!success) {
            outbox.removeFirst()
            listener.onSendFailed(current.id)
        } else if (current.next == current.writes.size) {
            outbox.removeFirst()
            listener.onSent(current.id)
        }
        sendNext()
    }

    // --- Diferencias entre versiones de Android ---

    @Suppress("DEPRECATION")
    private fun notify(device: BluetoothDevice, bytes: ByteArray): Boolean {
        val server = server ?: return false
        val data = serverData ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            server.notifyCharacteristicChanged(device, data, false, bytes) ==
                BluetoothStatusCodes.SUCCESS
        } else {
            data.value = bytes
            server.notifyCharacteristicChanged(device, data, false)
        }
    }

    @Suppress("DEPRECATION")
    private fun BluetoothGatt.writeNoResponse(
        data: BluetoothGattCharacteristic,
        bytes: ByteArray,
    ): Boolean {
        val type = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            writeCharacteristic(data, bytes, type) == BluetoothStatusCodes.SUCCESS
        } else {
            data.writeType = type
            data.value = bytes
            writeCharacteristic(data)
        }
    }

    @Suppress("DEPRECATION")
    private fun BluetoothGatt.enableNotifications(cccd: BluetoothGattDescriptor): Boolean {
        val enable = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            writeDescriptor(cccd, enable) == BluetoothStatusCodes.SUCCESS
        } else {
            cccd.value = enable
            writeDescriptor(cccd)
        }
    }

    private companion object {
        const val TAG = "BluBle"
        const val CONNECT_TIMEOUT_MS = 15_000L
        const val MIN_SCAN_INTERVAL_MS = 7_000L

        val SERVICE_UUID: UUID = UUID.fromString(BleProtocol.SERVICE_UUID)
        val SERVICE_PARCEL_UUID = ParcelUuid(SERVICE_UUID)
        val DATA_UUID: UUID = UUID.fromString(BleProtocol.DATA_CHARACTERISTIC_UUID)

        /** Descriptor estándar de BLE con el que el central activa los avisos (notify). */
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
