package com.alomari.events

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*

const val PHONE = "730215825"

class MainActivity : Activity() {
    private lateinit var list: LinearLayout
    private lateinit var toggle: Button

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun box(vararg c: String) = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        c.map { Color.parseColor(it) }.toIntArray()).apply { cornerRadius = dp(18).toFloat() }
    private fun text(s: String, size: Float, color: Int = Color.WHITE) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        setPadding(dp(8), dp(6), dp(8), dp(6))
    }
    private fun button(s: String, a: String, b: String, run: () -> Unit) = Button(this).apply {
        text = s; textSize = 17f; setTextColor(Color.WHITE); background = box(a, b)
        setOnClickListener { run() }
    }
    private fun wide() = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(6), 0, dp(6)) }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(24), dp(18), dp(24))
        }
        val logo = ImageView(this).apply { setImageResource(R.drawable.logo) }
        root.addView(logo, LinearLayout.LayoutParams(dp(110), dp(110)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        ObjectAnimator.ofPropertyValuesHolder(logo,
            PropertyValuesHolder.ofFloat("scaleX", 1f, 1.12f),
            PropertyValuesHolder.ofFloat("scaleY", 1f, 1.12f),
            PropertyValuesHolder.ofFloat("rotation", -8f, 8f)).apply {
            duration = 900; repeatCount = -1; repeatMode = ObjectAnimator.REVERSE; start()
        }
        root.addView(text("أحداثي", 30f))
        toggle = button("", "#00B894", "#0984E3") {
            if (EventService.running) { stopService(Intent(this, EventService::class.java)); EventService.running = false; enabled(false) }
            else start()
            refresh()
        }
        root.addView(toggle, wide())
        root.addView(button("➕ إضافة حدث جديد", "#6C4DF6", "#E84393") { pickTrigger() }, wide())
        root.addView(button("📜 سجل الأحداث المنفذة", "#E17055", "#FDAA3D") { showLog() }, wide())
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        root.addView(text("برمجة وتصميم: محمد العمري\n📞 $PHONE", 15f, Color.parseColor("#FFD54A")))
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.parseColor("#121029")); addView(root) })
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        if (Store.prefs(this).getBoolean("enabled", false)) start()
        refresh()
    }

    private fun enabled(v: Boolean) = Store.prefs(this).edit().putBoolean("enabled", v).apply()

    private fun start() {
        enabled(true)
        startForegroundService(Intent(this, EventService::class.java))
        EventService.running = true
    }

    private fun choose(title: String, items: List<String>, done: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setItems(items.toTypedArray()) { _, i -> done(i) }.show()
    }

    private fun pickTrigger() {
        val groups = Trigger.values().filter { it.supported(this) }.groupBy { it.group }
        val names = groups.keys.toList()
        choose("اختر التصنيف", names.map { "$it (${groups.getValue(it).size})" }) { g ->
            val ts = groups.getValue(names[g])
            choose(names[g], ts.map { it.title }) { i ->
                val acts = Act.values().filter { it.supported(this) }
                choose("اختر الوظيفة", acts.map { it.title }) { j ->
                    update((Store.load(this) + Rule(ts[i], acts[j])).distinct())
                    val p = ts[i].perm
                    if (p != null && (Build.VERSION.SDK_INT >= 31 || !p.endsWith("BLUETOOTH_CONNECT")))
                        requestPermissions(arrayOf(p), 2)
                }
            }
        }
    }

    private fun showLog() {
        val log = Store.log(this)
        AlertDialog.Builder(this).setTitle("السجل")
            .setMessage(if (log.isEmpty()) "السجل فارغ" else log.joinToString("\n\n"))
            .setPositiveButton("إغلاق", null)
            .setNegativeButton("مسح السجل") { _, _ -> Store.prefs(this).edit().remove("log").apply() }
            .show()
    }

    private fun menu(r: Rule) = choose(r.t.title, listOf("▶ تجربة الوظيفة", "✏️ تغيير الوظيفة",
        if (r.night) "🕒 العمل في كل الأوقات" else "🌙 العمل ليلاً فقط (6م - 6ص)", "🗑 حذف")) { i ->
        fun replace(n: Rule) = update(Store.load(this).map { if (it == r) n else it }.distinct())
        when (i) {
            0 -> Actions.run(this, r.a)
            1 -> {
                val acts = Act.values().filter { it.supported(this) }
                choose("اختر الوظيفة", acts.map { it.title }) { replace(r.copy(a = acts[it])) }
            }
            2 -> replace(r.copy(night = !r.night))
            else -> update(Store.load(this) - r)
        }
    }

    private fun update(r: List<Rule>) {
        Store.save(this, r)
        if (EventService.running) start()
        refresh()
    }

    private fun refresh() {
        toggle.text = if (EventService.running) "⏹ إيقاف المراقبة" else "▶ تشغيل المراقبة"
        list.removeAllViews()
        val rules = Store.load(this)
        if (rules.isEmpty()) list.addView(text("لا توجد أحداث بعد، أضف أول حدث", 15f, Color.GRAY))
        var n = 0
        rules.groupBy { it.t.group }.forEach { (group, items) ->
            list.addView(text("— $group —", 18f, Color.parseColor("#A29BFE")))
            items.forEach { r ->
                val card = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = box("#2D2755", "#3B2F6B"); setPadding(dp(14), dp(14), dp(14), dp(14))
                    addView(text("${r.t.title}\n⬅ ${r.a.title}${if (r.night) " 🌙" else ""}", 16f),
                        LinearLayout.LayoutParams(0, -2, 1f))
                    addView(Switch(this@MainActivity).apply {
                        isChecked = r.on
                        setOnCheckedChangeListener { _, on ->
                            post { update(Store.load(this@MainActivity).map { if (it == r) r.copy(on = on) else it }) }
                        }
                    })
                    setOnClickListener { menu(r) }
                    alpha = 0f; translationY = dp(40).toFloat()
                    animate().alpha(1f).translationY(0f).setStartDelay(50L * n++).setDuration(350).start()
                }
                list.addView(card, wide())
            }
        }
        if (rules.isNotEmpty()) list.addView(text("اضغط على الحدث للتجربة أو التعديل أو الحذف", 13f, Color.GRAY))
    }
}