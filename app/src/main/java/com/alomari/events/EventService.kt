package com.alomari.events

import android.app.*
import android.content.*
import android.hardware.*
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.*
import android.os.*
import kotlin.math.sqrt

class EventService : Service(), SensorEventListener {
    companion object { var running = false }
    private var peak = 0L
    private var quiet = true
    private var cooldown = 0L
    private var face = 0
    private var pose = -1
    private var near = true
    private var light = 0
    private var started = 0L
    private var lock: PowerManager.WakeLock? = null
    private lateinit var sensors: SensorManager

    private val torch = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, on: Boolean) { Actions.torchOn = on }
    }

    private var full: Boolean? = null
    private var call = ""
    private val system = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_BATTERY_CHANGED) {
                val f = i.getIntExtra("status", 0) == BatteryManager.BATTERY_STATUS_FULL
                if (f && full == false) fire(Trigger.FULL)
                full = f
                return
            }
            if (isInitialStickyBroadcast) return
            fire(when (i.action) {
                Intent.ACTION_POWER_CONNECTED -> Trigger.PLUG
                Intent.ACTION_POWER_DISCONNECTED -> Trigger.UNPLUG
                Intent.ACTION_BATTERY_LOW -> Trigger.LOW
                Intent.ACTION_BATTERY_OKAY -> Trigger.OKAY
                Intent.ACTION_SCREEN_ON -> Trigger.SCREEN_ON
                Intent.ACTION_SCREEN_OFF -> Trigger.SCREEN_OFF
                Intent.ACTION_USER_PRESENT -> Trigger.UNLOCK
                Intent.ACTION_AIRPLANE_MODE_CHANGED ->
                    if (i.getBooleanExtra("state", false)) Trigger.AIR_ON else Trigger.AIR_OFF
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED ->
                    if (getSystemService(PowerManager::class.java).isPowerSaveMode) Trigger.SAVER_ON else Trigger.SAVER_OFF
                "android.bluetooth.adapter.action.STATE_CHANGED" ->
                    when (i.getIntExtra("android.bluetooth.adapter.extra.STATE", 0)) {
                        12 -> Trigger.BT_ON
                        10 -> Trigger.BT_OFF
                        else -> return
                    }
                "android.bluetooth.device.action.ACL_CONNECTED" -> Trigger.BT_IN
                "android.bluetooth.device.action.ACL_DISCONNECTED" -> Trigger.BT_OUT
                "android.intent.action.PHONE_STATE" -> {
                    val state = i.getStringExtra("state") ?: return
                    if (state == call) return
                    call = state
                    when (state) { "RINGING" -> Trigger.CALL_IN; "IDLE" -> Trigger.CALL_END; else -> return }
                }
                AudioManager.RINGER_MODE_CHANGED_ACTION -> when (i.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)) {
                    AudioManager.RINGER_MODE_SILENT -> Trigger.SILENT
                    AudioManager.RINGER_MODE_VIBRATE -> Trigger.VIBE
                    else -> Trigger.NORMAL
                }
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> Trigger.DND
                Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REMOVED -> {
                    if (i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                    if (i.action == Intent.ACTION_PACKAGE_ADDED) Trigger.APP_ADD else Trigger.APP_DEL
                }
                Intent.ACTION_TIME_CHANGED -> Trigger.TIME
                Intent.ACTION_DATE_CHANGED -> Trigger.DATE
                Intent.ACTION_TIMEZONE_CHANGED -> Trigger.ZONE
                else -> return
            })
        }
    }

    private val wifi = object : ConnectivityManager.NetworkCallback() {
        private fun send(t: Trigger) { if (SystemClock.elapsedRealtime() - started > 2000) fire(t) }
        override fun onAvailable(n: Network) = send(Trigger.WIFI_IN)
        override fun onLost(n: Network) = send(Trigger.WIFI_OUT)
    }

    private val headset = object : AudioDeviceCallback() {
        private fun check(d: Array<out AudioDeviceInfo>, t: Trigger) {
            val types = listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET)
            if (SystemClock.elapsedRealtime() - started > 2000 && d.any { it.isSink && it.type in types }) fire(t)
        }
        override fun onAudioDevicesAdded(d: Array<out AudioDeviceInfo>) = check(d, Trigger.HEAD_IN)
        override fun onAudioDevicesRemoved(d: Array<out AudioDeviceInfo>) = check(d, Trigger.HEAD_OUT)
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        started = SystemClock.elapsedRealtime()
        sensors = getSystemService(SensorManager::class.java)
        getSystemService(CameraManager::class.java).registerTorchCallback(torch, null)
        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(headset, null)
        registerReceiver(system, IntentFilter().apply {
            listOf(Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED, Intent.ACTION_BATTERY_LOW,
                Intent.ACTION_BATTERY_OKAY, Intent.ACTION_BATTERY_CHANGED, Intent.ACTION_SCREEN_ON,
                Intent.ACTION_SCREEN_OFF, Intent.ACTION_USER_PRESENT, Intent.ACTION_AIRPLANE_MODE_CHANGED,
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED, "android.bluetooth.adapter.action.STATE_CHANGED",
                "android.bluetooth.device.action.ACL_CONNECTED", "android.bluetooth.device.action.ACL_DISCONNECTED",
                "android.intent.action.PHONE_STATE", AudioManager.RINGER_MODE_CHANGED_ACTION,
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED, Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIMEZONE_CHANGED).forEach { addAction(it) }
        })
        registerReceiver(system, IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
            addAction(Intent.ACTION_PACKAGE_REMOVED); addDataScheme("package")
        })
        getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
            wifi, Handler(Looper.getMainLooper()))
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("run", "مراقبة الأحداث", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, "run").setSmallIcon(R.drawable.logo)
            .setContentTitle("أحداثي تعمل").setContentText("جاري مراقبة أحداث الهاتف").setContentIntent(open).build())
        running = true
        sensors.unregisterListener(this)
        val types = Store.load(this).filter { it.on }.map { it.t.sensor }.filter { it != 0 }.toSet()
        types.forEach { type ->
            sensors.getDefaultSensor(type)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        }
        lock?.let { if (it.isHeld) it.release() }
        lock = null
        if (types.isNotEmpty()) lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "events:sensors").apply { acquire() }
        if (i?.getBooleanExtra("boot", false) == true) fire(Trigger.BOOT)
        return START_STICKY
    }

    override fun onSensorChanged(e: SensorEvent) {
        val v = e.values[0]
        when (e.sensor.type) {
            Sensor.TYPE_PROXIMITY -> {
                val n = v < minOf(e.sensor.maximumRange, 5f)
                if (n != near) fire(if (n) Trigger.NEAR else Trigger.FAR)
                near = n
            }
            Sensor.TYPE_LIGHT -> {
                val s = if (v < 5f) -1 else if (v > 50f) 1 else return
                if (light != 0 && s != light) fire(if (s < 0) Trigger.DARK else Trigger.BRIGHT)
                light = s
            }
            else -> motion(e.values)
        }
    }

    private fun motion(a: FloatArray) {
        val (x, y, z) = a
        val g = sqrt(x * x + y * y + z * z) / 9.81f
        val now = SystemClock.elapsedRealtime()
        if (g < 1.4f) quiet = true
        if (g > 2.3f && quiet && now > cooldown) {
            quiet = false
            if (now - peak in 200..900) { peak = 0; cooldown = now + 1500; fire(Trigger.SHAKE) }
            else if (now - peak > 900) peak = now
        }
        val p = if (y > 8.5f) 1 else if (x > 7f) 2 else if (x < -7f) 3 else if (z > 8.5f || z < -8.5f) 0 else -1
        if (p >= 0 && p != pose) {
            if (pose >= 0) when (p) { 1 -> fire(Trigger.UPRIGHT); 2 -> fire(Trigger.TILT_LEFT); 3 -> fire(Trigger.TILT_RIGHT) }
            pose = p
        }
        val f = if (z < -8.5f) -1 else if (z > 8.5f) 1 else return
        if (face != 0 && f != face) fire(if (f < 0) Trigger.FACE_DOWN else Trigger.FACE_UP)
        face = f
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun fire(t: Trigger) = Store.load(this)
        .filter { it.t == t && it.on && it.allowedNow() }
        .forEach { Store.addLog(this, it, Actions.run(this, it.a)) }

    override fun onDestroy() {
        running = false
        sensors.unregisterListener(this)
        unregisterReceiver(system)
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(wifi)
        getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(headset)
        getSystemService(CameraManager::class.java).unregisterTorchCallback(torch)
        lock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}
