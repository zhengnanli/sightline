package sightline

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.IBinder
import android.os.ParcelUuid
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.context
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import sightline.camera.fill
import sightline.nikon.Fix
import sightline.nikon.SmartHandshake
import sightline.nikon.locationMessage

private val needed = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

/** What stays after the app ends. */
private object Memory {
    private val store by lazy { FileKit.context.getSharedPreferences("location", Context.MODE_PRIVATE) }
    var on: Boolean
        get() = store.getBoolean("on", false)
        set(value) = store.edit().putBoolean("on", value).apply()

    /** The name of the camera, once it knows this phone. */
    var camera: String?
        get() = store.getString("camera", null)
        set(value) = store.edit().putString("camera", value).apply()

    /** For a start by the system, without the app. */
    var language: String?
        get() = store.getString("language", null)
        set(value) = store.edit().putString("language", value).apply()

    /** The first byte must be 1. */
    val identity: ByteArray
        get() = (store.getString("identity", null) ?: (byteArrayOf(1) + Random.nextBytes(7)).toHexString().also { store.edit().putString("identity", it).apply() }).hexToByteArray()
}

private val state by lazy { MutableStateFlow(CameraLocation(Memory.on, Memory.camera) { "" }) }

@Composable
actual fun rememberCameraLocation(): CameraLocationControl? {
    val context = LocalContext.current
    val now by state.collectAsState()
    val allowed = { needed.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (allowed()) LocationService.start(context) else state.value = CameraLocation(false, Memory.camera) { tr("Allow location and nearby devices in the settings of the phone") }
    }
    return CameraLocationControl(
        now,
        turn = { on ->
            if (!on) LocationService.stop(context)
            else if (allowed()) LocationService.start(context)
            else ask.launch(needed + Manifest.permission.ACCESS_COARSE_LOCATION + Manifest.permission.POST_NOTIFICATIONS)
        },
        pair = { LocationService.start(context, pair = true) },
    )
}

/** Starts the service again after the app or the phone was off. [link] tells when the app itself uses the camera. */
fun resumeLocation(context: Context, link: StateFlow<Link>) {
    LocationService.link = link
    if (Memory.on && needed.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) LocationService.start(context)
}

/**
 * The phone as the GPS of a Nikon camera, also while the app is closed: it waits for the camera, which calls over Bluetooth when it
 * is on, and then sends the place every few seconds. The camera does not call while it is connected over Wi-Fi.
 */
@SuppressLint("MissingPermission") // it starts only with the permissions
class LocationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private val bluetooth by lazy { getSystemService(BluetoothManager::class.java).adapter }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(1, notification(state.value.what().ifEmpty { tr("Ready") }), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: Exception) { // the system started it again by itself, and then it may not have the location
            println("Sightline: no location service: $e")
            stopSelf()
            return START_NOT_STICKY
        }
        Memory.on = true
        if (intent != null) Memory.language = language.code
        val pair = intent?.getBooleanExtra("pair", false) == true
        if (pair || job == null) {
            job?.cancel()
            job = scope.launch {
                if (intent == null) speak(Memory.language)
                if (pair) pair()
                link.map { it is Link.Off }.distinctUntilChanged().collectLatest { free ->
                    if (free) while (true) serve() else say("Waits while the app uses the camera")
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        state.value = CameraLocation(false, Memory.camera) { "" }
    }

    private fun say(text: String, vararg values: String) {
        val what = { tr(text, *values) }
        if (state.value.what() == what() && state.value.on) return
        println("Sightline: location: ${fill(text, *values)}")
        state.value = CameraLocation(true, Memory.camera, what)
        getSystemService(NotificationManager::class.java).notify(1, notification(what()))
    }

    private fun notification(text: String): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("location", tr("Location for the camera"), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "location").setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(tr("Location for the camera")).setContentText(text).setContentIntent(open).setOngoing(true).build()
    }

    /** Waits for the camera, and serves it until it goes away. */
    private suspend fun serve() {
        val name = Memory.camera ?: run {
            say("No camera is paired yet")
            awaitCancellation()
        }
        if (!bluetooth.isEnabled) {
            say("Bluetooth is off")
            return delay(10.seconds)
        }
        try {
            say("Waits for the %1", name)
            val number = Memory.identity.copyOf(4)
            val calls = advertisements(ScanFilter.Builder().setManufacturerData(NIKON, byteArrayOf()).build(), ScanSettings.SCAN_MODE_BALANCED)
            val camera = calls.first { call ->
                val called = call.scanRecord?.getManufacturerSpecificData(NIKON)
                val us = called != null && called.size >= 4 && called.copyOf(4).contentEquals(number)
                if (!us && plain(call.scanRecord?.deviceName) == name) say("The %1 waits for another phone. Choose this one there under Paired devices", name)
                us
            }
            CameraTalk(this, camera.device).use { talk ->
                talk.shakeHands()
                say("Connected to the %1, no place yet", name)
                fixes().collect { fix ->
                    talk.write(PLACE, locationMessage(fix))
                    say("Sends the place to the %1", name)
                }
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive() // a step that took too long is no reason to end
            println("Sightline: location: $e")
        }
        delay(3.seconds)
    }

    /** The first time: a handshake, and then the usual pairing of the phone, where the user compares a number. */
    private suspend fun pair() = try {
        say("Looks for a camera that wants to pair")
        val call = withTimeout(1.minutes) {
            advertisements(ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE)).build(), ScanSettings.SCAN_MODE_LOW_LATENCY)
                .first { it.scanRecord?.getManufacturerSpecificData(NIKON) == null }
        }
        val name = plain(call.scanRecord?.deviceName ?: call.device.name) ?: tr("camera")
        say("Found the %1", name)
        CameraTalk(this, call.device).use { talk ->
            talk.shakeHands()
            talk.write(NAME, "Sightline".encodeToByteArray())
            delay(1.seconds)
        }
        say("Compare the number on both screens")
        withTimeout(2.minutes) { bond(name) }
        Memory.camera = name
        say("Paired with the %1", name)
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        println("Sightline: location: pairing: $e")
        say("No camera was paired. Start the pairing on the camera, and try again")
        delay(if (Memory.camera == null) Duration.INFINITE else 8.seconds)
    }

    /** The Z f fills its name up with bytes that are no letters. */
    private fun plain(name: String?) = name?.takeWhile { it in ' '..'~' }?.trim()?.ifEmpty { null }

    private fun advertisements(filter: ScanFilter, mode: Int): Flow<ScanResult> = callbackFlow {
        val listener = object : ScanCallback() {
            override fun onScanResult(type: Int, result: ScanResult) { trySend(result) }
            override fun onScanFailed(error: Int) { close(Exception("The scan failed: $error")) }
        }
        val scanner = bluetooth.bluetoothLeScanner ?: throw Exception("Bluetooth is off")
        scanner.startScan(listOf(filter), ScanSettings.Builder().setScanMode(mode).build(), listener)
        awaitClose { runCatching { scanner.stopScan(listener) } }
    }

    /** The camera has a second address for the usual Bluetooth, and shows it only now. */
    private suspend fun bond(name: String) {
        if (bluetooth.bondedDevices.any { plain(it.name) == name }) return
        var asked = false
        broadcasts(BluetoothDevice.ACTION_FOUND, BluetoothDevice.ACTION_BOND_STATE_CHANGED, BluetoothAdapter.ACTION_DISCOVERY_FINISHED) {
            check(bluetooth.startDiscovery()) { "The phone does not search" }
        }.first { event ->
            if (event.action == BluetoothAdapter.ACTION_DISCOVERY_FINISHED && !asked) bluetooth.startDiscovery() // a search takes 12 s
            val device = event.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            if (device == null || plain(event.getStringExtra(BluetoothDevice.EXTRA_NAME) ?: device.name) != name) return@first false
            if (event.action == BluetoothDevice.ACTION_FOUND && device.type != BluetoothDevice.DEVICE_TYPE_LE && !asked) {
                asked = true
                bluetooth.cancelDiscovery()
                device.createBond()
            } else check(!asked || device.bondState != BluetoothDevice.BOND_NONE) { "The number was not confirmed" }
            device.bondState == BluetoothDevice.BOND_BONDED
        }
    }

    private fun broadcasts(vararg actions: String, begin: () -> Unit): Flow<Intent> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { trySend(intent) }
        }
        registerReceiver(receiver, IntentFilter().apply { actions.forEach(::addAction) }, RECEIVER_EXPORTED)
        begin()
        awaitClose {
            bluetooth.cancelDiscovery()
            unregisterReceiver(receiver)
        }
    }

    /** The last place first, if it is not old, and then a new one every few seconds. */
    private fun fixes(): Flow<Fix> = callbackFlow<Pair<Location, Int>> {
        val manager = getSystemService(LocationManager::class.java)
        var used = 0
        val satellites = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) { used = (0 until status.satelliteCount).count(status::usedInFix) }
        }
        val listener = LocationListener { trySend(it to used) }
        manager.registerGnssStatusCallback(mainExecutor, satellites)
        manager.getLastKnownLocation(LocationManager.FUSED_PROVIDER)?.takeIf { System.currentTimeMillis() - it.time < 120_000 }?.let { trySend(it to 0) }
        manager.requestLocationUpdates(LocationManager.FUSED_PROVIDER, LocationRequest.Builder(8_000).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).build(), mainExecutor, listener)
        awaitClose {
            manager.removeUpdates(listener)
            manager.unregisterGnssStatusCallback(satellites)
        }
    }.map { (place, used) ->
        val time = Instant.ofEpochMilli(place.time).atOffset(ZoneOffset.UTC)
        val altitude = if (place.hasMslAltitude()) place.mslAltitudeMeters else if (place.hasAltitude()) place.altitude else 0.0
        val utc = listOf(time.year, time.monthValue, time.dayOfMonth, time.hour, time.minute, time.second)
        Fix(place.latitude, place.longitude, altitude, used, utc)
    }

    companion object {
        var link: StateFlow<Link> = MutableStateFlow(Link.Off)
        val on get() = Memory.on

        fun start(context: Context, pair: Boolean = false) {
            context.startForegroundService(Intent(context, LocationService::class.java).putExtra("pair", pair))
        }

        fun stop(context: Context) {
            Memory.on = false
            context.stopService(Intent(context, LocationService::class.java))
            state.value = CameraLocation(false, Memory.camera) { "" }
        }

        const val NIKON = 0x0399
        private fun uuid(short: String) = UUID.fromString("0000$short-3dd4-4255-8d62-6dc7b9bd5561")
        val SERVICE = uuid("de00")
        val HANDS = uuid("2000")
        val NAME = uuid("2002")
        val PLACE = uuid("2007")
        val DONE = uuid("2008")
    }
}

/** One connection. All steps wait for the answer of the camera, and fail when the camera goes away. */
@SuppressLint("MissingPermission")
private class CameraTalk(context: Context, device: BluetoothDevice) : BluetoothGattCallback(), AutoCloseable {
    private val steps = Channel<Int>(Channel.UNLIMITED)
    private val messages = mapOf(LocationService.HANDS to Channel<ByteArray>(Channel.UNLIMITED), LocationService.DONE to Channel(Channel.UNLIMITED))
    private val gatt = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE)

    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, state: Int) {
        if (state == BluetoothProfile.STATE_CONNECTED) steps.trySend(status) else {
            val gone = Exception("The camera went away ($status)")
            steps.close(gone)
            messages.values.forEach { it.close(gone) }
        }
    }

    override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) { steps.trySend(status) }
    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) { steps.trySend(status) }
    override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) { steps.trySend(status) }
    override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) { steps.trySend(status) }
    override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        messages[characteristic.uuid]?.trySend(value)
    }

    private suspend fun step(what: String, begin: () -> Boolean) = withTimeout(15.seconds) {
        while (steps.tryReceive().isSuccess) Unit // a word of the camera that nobody asked for, such as a new size
        check(begin()) { "$what did not start" }
        val status = steps.receive()
        check(status == BluetoothGatt.GATT_SUCCESS) { "$what was answered $status" }
    }

    private fun find(uuid: UUID) = gatt.getService(LocationService.SERVICE)?.getCharacteristic(uuid) ?: throw Exception("The camera has no $uuid")

    private suspend fun listen(uuid: UUID, how: ByteArray) {
        val characteristic = find(uuid)
        gatt.setCharacteristicNotification(characteristic, true)
        step("Listening") { gatt.writeDescriptor(characteristic.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")), how) == BluetoothGatt.GATT_SUCCESS }
    }

    suspend fun write(uuid: UUID, bytes: ByteArray) =
        step("Writing") { gatt.writeCharacteristic(find(uuid), bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothGatt.GATT_SUCCESS }

    suspend fun shakeHands() {
        check(withTimeout(20.seconds) { steps.receive() } == BluetoothGatt.GATT_SUCCESS) { "No connection" }
        step("The size") { gatt.requestMtu(185) } // the place needs 44 bytes, and without this there are 20
        step("The services") { gatt.discoverServices() }
        listen(LocationService.DONE, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        listen(LocationService.HANDS, BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)
        val hands = SmartHandshake(Memory.identity, Random.nextBytes(8)) { message ->
            Cipher.getInstance("Blowfish/CBC/NoPadding").run {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(SmartHandshake.KEY, "Blowfish"), IvParameterSpec(SmartHandshake.START))
                doFinal(message)
            }
        }
        val theirs = messages.getValue(LocationService.HANDS)
        write(LocationService.HANDS, hands.first)
        write(LocationService.HANDS, checkNotNull(hands.answer(withTimeout(10.seconds) { theirs.receive() })) { "The camera gave a wrong proof" })
        check(withTimeout(10.seconds) { theirs.receive() }[0].toInt() == 4) { "The camera did not accept the phone" }
        withTimeoutOrNull(3.seconds) { messages.getValue(LocationService.DONE).receive() } // some cameras say this only after the name
    }

    override fun close() {
        gatt.disconnect()
        gatt.close()
    }
}
