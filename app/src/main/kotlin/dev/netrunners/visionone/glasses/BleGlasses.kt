package dev.netrunners.visionone.glasses

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import dev.netrunners.visionone.SettingsStore
import dev.netrunners.visionone.broadcasts
import dev.netrunners.visionone.protocol.Assembler
import dev.netrunners.visionone.protocol.Framer
import dev.netrunners.visionone.protocol.GlassesMessage
import dev.netrunners.visionone.protocol.PhoneMessage
import dev.netrunners.visionone.protocol.Protocol
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** Talks to the glasses over Bluetooth LE. Needs the BLUETOOTH_SCAN and BLUETOOTH_CONNECT permissions before [start]. */
@SuppressLint("MissingPermission")
class BleGlasses(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
) : Glasses {
    override val state = MutableStateFlow<LinkState>(LinkState.Off)

    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java).adapter
    private val outbox = Outbox()
    private val waiting = Channel<Unit>(Channel.CONFLATED)
    private val programs = Channel<ByteArray>(Channel.CONFLATED)
    private val inbox = SoundInbox()
    private var job: Job? = null

    override val events = MutableSharedFlow<GlassesMessage>(extraBufferCapacity = 16)
    override fun sound() = inbox.sound()

    override fun start() {
        if (job?.isActive == true || adapter == null) return
        job = scope.launch {
            var failures = 0
            while (true) {
                try {
                    waitForBluetooth()
                    val device = knownDevice() ?: search()
                    session(device)
                    failures = 0
                } catch (e: IOException) {
                    Log.w(TAG, "Link lost: ${e.message}")
                    failures++
                    if (e is PairingLost) state.value = LinkState.PairAgain
                }
                delay((2 shl failures.coerceAtMost(4)).seconds)
            }
        }
    }

    override fun stop() {
        job?.cancel()
        job = null
        state.value = LinkState.Off
    }

    override suspend fun forget() {
        stop()
        settings.update { it.copy(address = null) }
    }

    override fun send(message: PhoneMessage) {
        if (state.value !is LinkState.Connected) return
        outbox.put(message)
        waiting.trySend(Unit)
    }

    override fun update(program: ByteArray) {
        if (state.value is LinkState.Connected) programs.trySend(program)
    }

    private fun connected(change: LinkState.Connected.() -> LinkState) = state.update { if (it is LinkState.Connected) it.change() else it }

    private suspend fun waitForBluetooth() {
        if (adapter!!.isEnabled) return
        state.value = LinkState.BluetoothOff
        context.broadcasts(IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
            .onStart { emit(Intent()) }
            .first { adapter.isEnabled }
    }

    /** The saved glasses, as long as the phone is still paired with them. */
    private suspend fun knownDevice(): BluetoothDevice? {
        val address = settings.current().address ?: return null
        return adapter!!.bondedDevices.firstOrNull { it.address == address }
    }

    private suspend fun search(): BluetoothDevice {
        state.value = LinkState.Searching
        val scanner = adapter!!.bluetoothLeScanner ?: throw IOException("Bluetooth is turning off")
        return callbackFlow {
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    trySend(result.device)
                }

                override fun onScanFailed(errorCode: Int) {
                    close(IOException("Scan failed: $errorCode"))
                }
            }
            val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(Protocol.SERVICE)).build()
            scanner.startScan(listOf(filter), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
            awaitClose { if (adapter.isEnabled) scanner.stopScan(callback) }
        }.first()
    }

    private suspend fun session(device: BluetoothDevice) = coroutineScope {
        val known = device.bondState == BluetoothDevice.BOND_BONDED
        state.value = LinkState.Connecting
        val gatt = Connection(device)
        try {
            // For known glasses Android waits in the background until they are in range.
            gatt.connect(background = known)
            if (!known) {
                state.value = LinkState.Pairing
                pair(device)
                settings.update { it.copy(address = device.address) }
                state.value = LinkState.Connecting
            }
            val mtu = gatt.requestMtu(Protocol.PREFERRED_MTU)
            gatt.discover()
            gatt.subscribe()

            outbox.clear()
            programs.tryReceive()
            val confirmations = Channel<GlassesMessage.UpdateStatus>(Channel.UNLIMITED)
            val framer = Framer()
            suspend fun write(message: PhoneMessage) = framer.split(message.encode(), mtu - 3).forEach { gatt.write(it) }

            val reader = launch {
                val assembler = Assembler()
                for (frame in gatt.frames) {
                    when (val message = assembler.feed(frame)?.let(GlassesMessage::decode)) {
                        is GlassesMessage.Info -> state.value = LinkState.Connected(message)
                        is GlassesMessage.Status -> connected { copy(status = message) }
                        is GlassesMessage.Worn -> connected { copy(worn = message.on) }
                        is GlassesMessage.Look -> connected { copy(look = message) }
                        GlassesMessage.Wake -> {
                            inbox.open()
                            events.tryEmit(message)
                        }
                        is GlassesMessage.Gesture, is GlassesMessage.Steps -> events.tryEmit(message)
                        is GlassesMessage.UpdateStatus -> confirmations.send(message)
                        null -> Unit
                    }
                }
            }
            suspend fun give(program: ByteArray) {
                val upload = Upload(program, mtu - 3)
                state.value = LinkState.Updating(0)
                gatt.hurry()
                write(PhoneMessage.Update(program.size))
                // Their first answer says that they have room for it.
                var ready = false
                var silent = 0
                while (true) {
                    if (ready) while (true) gatt.write(upload.next() ?: break, Protocol.UPDATE, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
                    val answer = withTimeoutOrNull(3.seconds) { confirmations.receive() }
                    if (answer == null) {
                        if (++silent > 5) throw IOException("The glasses stopped answering")
                        upload.startAgain()
                        continue
                    }
                    silent = 0
                    when (answer.state) {
                        GlassesMessage.UpdateStatus.State.Receiving -> ready = true
                        GlassesMessage.UpdateStatus.State.Failed -> throw IOException("The glasses refused the program")
                        GlassesMessage.UpdateStatus.State.Done -> throw IOException("The glasses start again with the new program")
                    }
                    upload.confirm(answer.offset)
                    state.value = LinkState.Updating(upload.percent)
                }
            }
            val writer = launch {
                try {
                    write(PhoneMessage.Hello)
                } catch (e: AccessDenied) {
                    throw if (known) PairingLost() else e
                }
                while (true) {
                    select {
                        waiting.onReceive { while (true) write(outbox.take() ?: break) }
                        programs.onReceive { give(it) }
                    }
                }
            }
            gatt.awaitLoss()
            reader.cancel()
            writer.cancel()
        } finally {
            gatt.close()
        }
    }

    private suspend fun pair(device: BluetoothDevice) {
        val changes = context.broadcasts(IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)).onStart {
            if (!device.createBond()) throw IOException("Pairing did not start")
        }
        limit(2.minutes, "Pairing") {
            changes.first {
                when (device.bondState) {
                    BluetoothDevice.BOND_BONDED -> true
                    BluetoothDevice.BOND_NONE -> throw IOException("Pairing was refused")
                    else -> false
                }
            }
        }
    }

    /** One GATT connection as suspending calls. Android allows a single operation at a time, and so do the callers here. */
    private inner class Connection(private val device: BluetoothDevice) : BluetoothGattCallback() {
        val frames = Channel<ByteArray>(Channel.UNLIMITED)
        private val connected = CompletableDeferred<Unit>()
        private val lost = CompletableDeferred<IOException>()
        private val results = Channel<Result>(Channel.UNLIMITED)
        private lateinit var gatt: BluetoothGatt

        suspend fun connect(background: Boolean) {
            gatt = device.connectGatt(context, background, this, BluetoothDevice.TRANSPORT_LE)
                ?: throw IOException("Bluetooth is off")
            limit(if (background) Duration.INFINITE else 20.seconds, "Connecting") {
                select {
                    connected.onAwait {}
                    lost.onAwait { throw it }
                }
            }
        }

        suspend fun requestMtu(mtu: Int): Int =
            runCatching { operation(Operation.Mtu) { gatt.requestMtu(mtu) } }.getOrNull()?.value ?: Protocol.DEFAULT_MTU

        suspend fun discover() {
            operation(Operation.Services) { gatt.discoverServices() }
        }

        suspend fun subscribe() {
            subscribe(characteristic(Protocol.TX))
            // Not in the first programs of the glasses.
            gatt.getService(Protocol.SERVICE).getCharacteristic(Protocol.SOUND)?.let { subscribe(it) }
        }

        private suspend fun subscribe(source: BluetoothGattCharacteristic) {
            gatt.setCharacteristicNotification(source, true)
            val config = source.getDescriptor(CLIENT_CONFIG) ?: throw IOException("Notifications are missing")
            val on = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            operation(Operation.Descriptor) {
                if (Build.VERSION.SDK_INT >= 33) {
                    gatt.writeDescriptor(config, on) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    config.setValue(on) && gatt.writeDescriptor(config)
                }
            }
        }

        suspend fun write(frame: ByteArray, to: UUID = Protocol.RX, type: Int = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) {
            val target = characteristic(to)
            operation(Operation.Write) {
                if (Build.VERSION.SDK_INT >= 33) {
                    gatt.writeCharacteristic(target, frame, type) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    target.setValue(frame) && gatt.apply { target.writeType = type }.writeCharacteristic(target)
                }
            }
        }

        /** Shorter waits between packets, until the connection ends. */
        fun hurry() = gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)

        suspend fun awaitLoss(): Nothing = throw lost.await()

        fun close() {
            if (!::gatt.isInitialized) return
            gatt.disconnect()
            gatt.close()
        }

        private fun characteristic(id: UUID) =
            gatt.getService(Protocol.SERVICE)?.getCharacteristic(id) ?: throw IOException("Not Vision One glasses")

        private suspend fun operation(kind: Operation, start: () -> Boolean): Result {
            if (!start()) throw IOException("$kind did not start")
            val result = limit(30.seconds, kind.name) {
                select {
                    results.onReceive { it }
                    lost.onAwait { throw it }
                }
            }
            if (result.status in ACCESS_ERRORS) throw AccessDenied()
            if (result.kind != kind || result.status != BluetoothGatt.GATT_SUCCESS) throw IOException("$kind failed: ${result.status}")
            return result
        }

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                lost.complete(if (status in ACCESS_ERRORS) AccessDenied() else IOException("Disconnected: $status"))
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) = finish(Operation.Mtu, status, mtu)
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = finish(Operation.Services, status)
        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
            finish(Operation.Descriptor, status)

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) =
            finish(Operation.Write, status)

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (characteristic.uuid == Protocol.SOUND) inbox.put(value) else frames.trySendBlocking(value)
        }

        @Deprecated("Called before Android 13")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            onCharacteristicChanged(gatt, characteristic, characteristic.value.copyOf())
        }

        private fun finish(kind: Operation, status: Int, value: Int = 0) {
            results.trySendBlocking(Result(kind, status, value))
        }
    }

    private enum class Operation { Mtu, Services, Descriptor, Write }
    private class Result(val kind: Operation, val status: Int, val value: Int)
    private open class AccessDenied : IOException("The glasses refused the connection")
    private class PairingLost : AccessDenied()

    private companion object {
        const val TAG = "BleGlasses"
        val CLIENT_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        /** Insufficient authentication, authorization or encryption, and a missing key. */
        val ACCESS_ERRORS = setOf(5, 6, 8, 15, 137)

        suspend fun <T> limit(time: Duration, what: String, block: suspend () -> T): T = try {
            withTimeout(time) { block() }
        } catch (_: TimeoutCancellationException) {
            throw IOException("$what timed out")
        }
    }
}
