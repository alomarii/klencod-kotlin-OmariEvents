package com.alomari.events

import android.content.*
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.*
import android.view.KeyEvent
import java.text.SimpleDateFormat
import java.util.*

enum class Trigger(val title: String, val group: String, val sensor: Int = 0,
    val feature: String? = null, val perm: String? = null) {
    SHAKE("📳 هز الهاتف مرتين بسرعة", "الحركة", sensor = Sensor.TYPE_ACCELEROMETER),
    FACE_DOWN("🔃 قلب الهاتف على وجهه", "الحركة", sensor = Sensor.TYPE_ACCELEROMETER),
    FACE_UP("🔄 إعادة الهاتف على ظهره", "الحركة", sensor = Sensor.TYPE_ACCELEROMETER),
    UPRIGHT("⬆️ رفع الهاتف بشكل عمودي", "الحركة", sensor = Sensor.TYPE_ACCELEROMETER),
    TILT_LEFT("↩️ إمالة لليسار", "الحركة", sensor = Sensor.TYPE_ACCELEROMETER),
    TILT_RIGHT("↪️ إمالة لليمين", "الحركة", sensor = Sensor.TYPE_ACCELEROMETER),
    NEAR("✋ تغطية حساس القرب", "الحساسات", sensor = Sensor.TYPE_PROXIMITY),
    FAR("👋 إبعاد اليد عن حساس القرب", "الحساسات", sensor = Sensor.TYPE_PROXIMITY),
    DARK("🌑 المكان أصبح مظلماً", "الحساسات", sensor = Sensor.TYPE_LIGHT),
    BRIGHT("☀️ المكان أصبح مضيئاً", "الحساسات", sensor = Sensor.TYPE_LIGHT),
    PLUG("🔌 توصيل الشاحن", "الطاقة"),
    UNPLUG("🔋 فصل الشاحن", "الطاقة"),
    LOW("🪫 البطارية منخفضة", "الطاقة"),
    OKAY("✅ البطارية تعافت", "الطاقة"),
    FULL("💯 اكتمال الشحن", "الطاقة"),
    SAVER_ON("🌿 تفعيل توفير الطاقة", "الطاقة"),
    SAVER_OFF("⚡ إيقاف توفير الطاقة", "الطاقة"),
    SCREEN_ON("📱 تشغيل الشاشة", "الشاشة"),
    SCREEN_OFF("⬛ إطفاء الشاشة", "الشاشة"),
    UNLOCK("🔓 فتح قفل الهاتف", "الشاشة"),
    HEAD_IN("🎧 توصيل سماعة", "الاتصال"),
    HEAD_OUT("🔇 فصل السماعة", "الاتصال"),
    AIR_ON("✈️ تفعيل وضع الطيران", "الاتصال"),
    AIR_OFF("📶 إيقاف وضع الطيران", "الاتصال"),
    WIFI_IN("🛜 الاتصال بالواي فاي", "الاتصال", feature = "android.hardware.wifi"),
    WIFI_OUT("🚫 انقطاع الواي فاي", "الاتصال", feature = "android.hardware.wifi"),
    BT_ON("🔵 تشغيل البلوتوث", "الاتصال", feature = "android.hardware.bluetooth"),
    BT_OFF("⚪ إيقاف البلوتوث", "الاتصال", feature = "android.hardware.bluetooth"),
    BT_IN("🔗 اتصال جهاز بلوتوث", "الاتصال", feature = "android.hardware.bluetooth", perm = "android.permission.BLUETOOTH_CONNECT"),
    BT_OUT("⛓️ انفصال جهاز بلوتوث", "الاتصال", feature = "android.hardware.bluetooth", perm = "android.permission.BLUETOOTH_CONNECT"),
    CALL_IN("📞 مكالمة واردة", "المكالمات", feature = "android.hardware.telephony", perm = "android.permission.READ_PHONE_STATE"),
    CALL_END("📴 انتهاء المكالمة", "المكالمات", feature = "android.hardware.telephony", perm = "android.permission.READ_PHONE_STATE"),
    SILENT("🔕 الوضع الصامت", "الصوت"),
    VIBE("📳 وضع الاهتزاز", "الصوت"),
    NORMAL("🔔 الوضع العادي", "الصوت"),
    DND("⛔ تغيير وضع عدم الإزعاج", "الصوت"),
    BOOT("🚀 تشغيل الهاتف", "النظام"),
    APP_ADD("📦 تثبيت تطبيق", "النظام"),
    APP_DEL("🗑 حذف تطبيق", "النظام"),
    TIME("⏰ تغيير الوقت", "النظام"),
    DATE("📅 تغير التاريخ", "النظام"),
    ZONE("🌍 تغيير المنطقة الزمنية", "النظام");

    fun supported(c: Context) =
        (sensor == 0 || c.getSystemService(SensorManager::class.java).getDefaultSensor(sensor) != null) &&
        (feature == null || c.packageManager.hasSystemFeature(feature))
}

enum class Act(val title: String) {
    TORCH("🔦 تشغيل/إطفاء الكشاف"),
    VIBRATE("📳 اهتزاز"),
    SOUND("🔔 نغمة تنبيه"),
    MEDIA("⏯️ تشغيل/إيقاف الوسائط"),
    NEXT("⏭️ المقطع التالي"),
    VOL_UP("🔊 رفع الصوت"),
    VOL_DOWN("🔉 خفض الصوت");

    fun supported(c: Context) = this != TORCH ||
        c.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
}

data class Rule(val t: Trigger, val a: Act, val on: Boolean = true, val night: Boolean = false) {
    fun allowedNow() = !night || Calendar.getInstance().get(Calendar.HOUR_OF_DAY).let { it >= 18 || it < 6 }
}

object Store {
    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("rules", Context.MODE_PRIVATE)
    fun load(c: Context): List<Rule> = prefs(c).getString("r", "")!!.split(";").mapNotNull {
        runCatching {
            val p = it.split(",")
            Rule(Trigger.valueOf(p[0]), Act.valueOf(p[1]), p.getOrNull(2) != "false", p.getOrNull(3) == "true")
        }.getOrNull()
    }
    fun save(c: Context, r: List<Rule>) =
        prefs(c).edit().putString("r", r.joinToString(";") { "${it.t},${it.a},${it.on},${it.night}" }).apply()
    fun log(c: Context) = prefs(c).getString("log", "")!!.split("\n").filter { it.isNotEmpty() }
    fun addLog(c: Context, r: Rule, ok: Boolean) {
        val time = SimpleDateFormat("MM/dd HH:mm:ss", Locale.US).format(Date())
        val line = "${if (ok) "✅" else "❌"} $time\n${r.t.title} ← ${r.a.title}".replace("\n", " | ")
        prefs(c).edit().putString("log", (listOf(line) + log(c)).take(100).joinToString("\n")).apply()
    }
}

object Actions {
    var torchOn = false

    fun run(c: Context, a: Act) = runCatching {
        val audio = c.getSystemService(AudioManager::class.java)
        fun key(code: Int) = listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach {
            audio.dispatchMediaKeyEvent(KeyEvent(it, code))
        }
        fun volume(dir: Int) = audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
        when (a) {
            Act.TORCH -> {
                val cam = c.getSystemService(CameraManager::class.java)
                val id = cam.cameraIdList.first {
                    cam.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }
                cam.setTorchMode(id, !torchOn)
                torchOn = !torchOn
            }
            Act.VIBRATE -> @Suppress("DEPRECATION") c.getSystemService(Vibrator::class.java)
                .vibrate(VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE))
            Act.SOUND -> RingtoneManager.getRingtone(c,
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)).play()
            Act.MEDIA -> key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            Act.NEXT -> key(KeyEvent.KEYCODE_MEDIA_NEXT)
            Act.VOL_UP -> volume(AudioManager.ADJUST_RAISE)
            Act.VOL_DOWN -> volume(AudioManager.ADJUST_LOWER)
        }
    }.isSuccess
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED && Store.prefs(c).getBoolean("enabled", false))
            c.startForegroundService(Intent(c, EventService::class.java).putExtra("boot", true))
    }
}
