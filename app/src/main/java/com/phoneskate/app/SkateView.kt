package com.phoneskate.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class SkateView(private val ctx: Context) : View(ctx), SensorEventListener {

    private enum class Screen { MENU, PLAY, INDEX, SETTINGS, HELP }
    private enum class Phase { IDLE, LAUNCH, FLIGHT, SETTLE, COOLDOWN }

    // ---- sensors / persistence
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accel: Sensor? = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyro: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    @Suppress("DEPRECATION")
    private val vib = ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    private val prefs = ctx.getSharedPreferences("phoneskate", Context.MODE_PRIVATE)

    // ---- game state
    private var screen = Screen.MENU
    private var phase = Phase.IDLE
    private var score = 0
    private var combo = 0
    private var lastTrick = ""
    private var repeatCount = 0
    private var shownText = ""
    private var shownOk = true
    private var shownAt = 0L

    // ---- motion state
    private var angX = 0f; private var angY = 0f; private var angZ = 0f
    private var lastGyroT = 0L
    private var gyroMag = 0f
    private var phaseT = 0L
    private var sx = 0f; private var sy = 0f; private var sz = 0f; private var sn = 0
    private val DEG = 57.29578f
    private val NS = 1_000_000_000f

    // ---- drawing
    private val tan = Color.rgb(189, 154, 104)
    private val panelC = Color.rgb(205, 205, 205)
    private val dark = Color.rgb(68, 68, 68)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
    private val buttons = ArrayList<Pair<RectF, () -> Unit>>()

    fun start() {
        if (accel != null) sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_FASTEST)
        if (gyro != null) sm.registerListener(this, gyro, SensorManager.SENSOR_DELAY_FASTEST)
    }
    fun stop() { sm.unregisterListener(this) }

    fun onBack(): Boolean {
        if (screen != Screen.MENU) { screen = Screen.MENU; resetRun(); invalidate(); return true }
        return false
    }

    private fun resetRun() {
        score = 0; combo = 0; lastTrick = ""; repeatCount = 0
        phase = Phase.IDLE; shownText = ""
    }

    // ================= SENSORS =================
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        if (screen != Screen.PLAY) return
        val t = e.timestamp
        if (e.sensor.type == Sensor.TYPE_GYROSCOPE) onGyro(e, t) else onAccel(e, t)
    }

    private fun onGyro(e: SensorEvent, t: Long) {
        val dt = if (lastGyroT == 0L) 0f else (t - lastGyroT) / NS
        lastGyroT = t
        val gx = e.values[0]; val gy = e.values[1]; val gz = e.values[2]
        gyroMag = sqrt(gx * gx + gy * gy + gz * gz)
        if (dt <= 0f || dt > 0.05f) return
        if (phase == Phase.LAUNCH || phase == Phase.FLIGHT) {
            angX += gx * dt * DEG; angY += gy * dt * DEG; angZ += gz * dt * DEG
        }
        if (phase == Phase.FLIGHT) {
            val air = (t - phaseT) / NS
            // caught: rotation stops after a minimum time in the air
            if (air > 0.2f && gyroMag < 1.5f) land(t)
            else if (air > 3.5f) { phase = Phase.IDLE }
        }
    }

    private fun onAccel(e: SensorEvent, t: Long) {
        val ax = e.values[0]; val ay = e.values[1]; val az = e.values[2]
        val mag = sqrt(ax * ax + ay * ay + az * az)
        when (phase) {
            Phase.IDLE -> if (mag > 14f) { phase = Phase.LAUNCH; phaseT = t; angX = 0f; angY = 0f; angZ = 0f }
            Phase.LAUNCH -> {
                val dt = (t - phaseT) / NS
                if (mag < 5f) { phase = Phase.FLIGHT; phaseT = t }   // free fall after the throw
                else if (dt > 0.25f) phase = Phase.IDLE
            }
            Phase.FLIGHT -> {
                val air = (t - phaseT) / NS
                if (air > 0.15f && mag > 30f) land(t)                // hard catch
            }
            Phase.SETTLE -> {
                val dt = (t - phaseT) / NS
                if (dt > 0.12f) { sx += ax; sy += ay; sz += az; sn++ }
                if (dt > 0.40f) finishLanding(t)
            }
            Phase.COOLDOWN -> if ((t - phaseT) / NS > 0.6f) phase = Phase.IDLE
        }
    }

    private fun land(t: Long) {
        phase = Phase.SETTLE; phaseT = t
        sx = 0f; sy = 0f; sz = 0f; sn = 0
    }

    private fun finishLanding(t: Long) {
        phase = Phase.COOLDOWN; phaseT = t
        val n = sqrt(sx * sx + sy * sy + sz * sz)
        val flat = sn > 0 && n > 0f && abs(sz) / n > 0.75f
        val goofy = prefs.getBoolean("goofy", false)
        val lefty = prefs.getBoolean("lefty", false)
        val trick = TrickClassifier.classify(angX, angY, angZ, goofy, lefty)

        if (trick == null || !flat) {
            combo = 0; repeatCount = 0; lastTrick = ""
            show("FAIL", false)
            prefs.edit().putInt("fails", prefs.getInt("fails", 0) + 1).apply()
            buzz(longArrayOf(0, 80, 60, 80))
            return
        }
        repeatCount = if (trick.name == lastTrick) repeatCount + 1 else 0
        lastTrick = trick.name
        combo++
        val mult = min(5, 1 + combo / 3)
        val pts = (trick.base * mult / (1 + repeatCount)).coerceAtLeast(1)
        score += pts
        show(trick.name, true)
        buzz(longArrayOf(0, 40))

        val found = prefs.getStringSet("found", emptySet())!!.toMutableSet()
        found.add(trick.name)
        prefs.edit()
            .putStringSet("found", found)
            .putInt("landed", prefs.getInt("landed", 0) + 1)
            .putInt("best", maxOf(prefs.getInt("best", 0), score))
            .apply()
    }

    private fun show(text: String, ok: Boolean) {
        shownText = text; shownOk = ok; shownAt = System.currentTimeMillis()
    }

    private fun buzz(pattern: LongArray) {
        try {
            if (pattern.size == 2) vib.vibrate(VibrationEffect.createOneShot(pattern[1], VibrationEffect.DEFAULT_AMPLITUDE))
            else vib.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (_: Exception) {}
    }

    // ================= DRAWING =================
    override fun onDraw(c: Canvas) {
        buttons.clear()
        c.drawColor(tan)
        when (screen) {
            Screen.MENU -> drawMenu(c)
            Screen.PLAY -> drawPlay(c)
            Screen.INDEX -> drawIndex(c)
            Screen.SETTINGS -> drawSettings(c)
            Screen.HELP -> drawHelp(c)
        }
        if (screen == Screen.PLAY) postInvalidateOnAnimation()
    }

    private fun board(c: Canvas, cx: Float, cy: Float, bw: Float, bh: Float, rot: Float = 0f) {
        c.save(); c.rotate(rot, cx, cy)
        p.style = Paint.Style.FILL; p.color = Color.rgb(25, 25, 25)
        c.drawRoundRect(RectF(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2), bw / 2, bw / 2, p)
        c.restore()
    }

    private fun roundBtn(c: Canvas, cx: Float, cy: Float, r: Float, label: String, action: () -> Unit) {
        p.style = Paint.Style.FILL; p.color = Color.rgb(150, 150, 150); c.drawCircle(cx, cy, r, p)
        p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER; p.textSize = r * 1.1f
        c.drawText(label, cx, cy + r * 0.38f, p)
        buttons.add(RectF(cx - r, cy - r, cx + r, cy + r) to action)
    }

    private fun btn(c: Canvas, r: RectF, label: String, size: Float, sub: String? = null, action: (() -> Unit)? = null) {
        p.style = Paint.Style.FILL; p.color = if (action == null) Color.rgb(90, 90, 90) else dark
        c.drawRoundRect(r, 18f, 18f, p)
        p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER; p.textSize = size
        val y = if (sub == null) r.centerY() + size * 0.35f else r.centerY() + size * 0.1f
        c.drawText(label, r.centerX(), y, p)
        if (sub != null) { p.textSize = size * 0.4f; p.color = Color.LTGRAY; c.drawText(sub, r.centerX(), r.bottom - size * 0.25f, p) }
        if (action != null) buttons.add(r to action)
    }

    private fun drawMenu(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        board(c, w / 2, h * 0.33f, w * 0.17f, h * 0.30f)
        roundBtn(c, w * 0.12f, h * 0.06f, w * 0.06f, "?") { screen = Screen.HELP; invalidate() }
        roundBtn(c, w * 0.88f, h * 0.06f, w * 0.06f, "\u2699") { screen = Screen.SETTINGS; invalidate() }
        p.style = Paint.Style.FILL; p.color = panelC
        c.drawRoundRect(RectF(w * 0.06f, h * 0.64f, w * 0.94f, h * 0.97f), 50f, 50f, p)
        btn(c, RectF(w * 0.11f, h * 0.67f, w * 0.89f, h * 0.77f), "PLAY", w * 0.12f) { resetRun(); screen = Screen.PLAY; invalidate() }
        btn(c, RectF(w * 0.11f, h * 0.79f, w * 0.49f, h * 0.88f), "QUESTS", w * 0.06f, "COMING SOON")
        btn(c, RectF(w * 0.51f, h * 0.79f, w * 0.89f, h * 0.88f), "INDEX", w * 0.06f) { screen = Screen.INDEX; invalidate() }
    }

    private fun drawPlay(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val mult = min(5, 1 + combo / 3)
        roundBtn(c, w * 0.09f, h * 0.045f, w * 0.045f, "<") { onBack() }
        // score + multiplier
        p.style = Paint.Style.FILL; p.color = dark; p.textAlign = Paint.Align.RIGHT
        p.textSize = w * 0.07f; c.drawText(score.toString(), w * 0.95f, h * 0.05f, p)
        p.textSize = w * 0.06f; c.drawText("x$mult", w * 0.95f, h * 0.09f, p)
        // combo bar
        val seg = w * 0.085f
        for (i in 0 until 8) {
            p.color = if (i < min(combo, 8)) Color.rgb(90, 60, 20) else Color.rgb(215, 185, 140)
            val x = w * 0.08f + i * (seg + 6f)
            c.drawRect(x, h * 0.075f, x + seg, h * 0.092f, p)
        }
        // trick text
        val age = System.currentTimeMillis() - shownAt
        if (shownText.isNotEmpty() && age < 1800) {
            bigRotated(c, shownText, w / 2, h * 0.45f, h * 0.62f, w * 0.34f, shownOk)
        } else {
            p.color = dark; p.textAlign = Paint.Align.CENTER; p.textSize = w * 0.07f
            val msg = when {
                gyro == null -> "NO GYROSCOPE"
                phase == Phase.FLIGHT -> "..."
                else -> "THROW IT!"
            }
            c.drawText(msg, w / 2, h * 0.45f, p)
        }
        val rot = if (phase == Phase.FLIGHT || phase == Phase.LAUNCH) -angZ else 0f
        board(c, w / 2, h * 0.88f, w * 0.12f, h * 0.17f, rot)
    }

    private fun bigRotated(c: Canvas, text: String, cx: Float, cy: Float, maxLen: Float, maxThick: Float, ok: Boolean) {
        p.textAlign = Paint.Align.CENTER; p.textSize = 100f
        val len = p.measureText(text)
        p.textSize = min(100f * maxLen / len, maxThick)
        c.save(); c.rotate(-90f, cx, cy)
        p.style = Paint.Style.STROKE; p.strokeWidth = p.textSize * 0.16f; p.color = Color.BLACK
        c.drawText(text, cx, cy + p.textSize * 0.35f, p)
        p.style = Paint.Style.FILL; p.color = if (ok) Color.rgb(200, 200, 200) else Color.rgb(220, 70, 60)
        c.drawText(text, cx, cy + p.textSize * 0.35f, p)
        c.restore()
        p.strokeWidth = 0f
    }

    private fun page(c: Canvas, title: String) {
        val w = width.toFloat(); val h = height.toFloat()
        roundBtn(c, w * 0.09f, h * 0.045f, w * 0.045f, "<") { onBack() }
        p.style = Paint.Style.FILL; p.color = dark; p.textAlign = Paint.Align.CENTER
        p.textSize = w * 0.08f; c.drawText(title, w / 2, h * 0.055f, p)
    }

    private fun lines(c: Canvas, items: List<String>, top: Float, step: Float, size: Float) {
        p.style = Paint.Style.FILL; p.color = dark; p.textAlign = Paint.Align.LEFT; p.textSize = size
        var y = top
        for (s in items) { c.drawText(s, width * 0.07f, y, p); y += step }
    }

    private fun drawIndex(c: Canvas) {
        val h = height.toFloat(); val w = width.toFloat()
        page(c, "INDEX")
        val found = prefs.getStringSet("found", emptySet())!!
        val items = ArrayList<String>()
        items.add("LANDED ${prefs.getInt("landed", 0)}   FAILS ${prefs.getInt("fails", 0)}")
        items.add("BEST SCORE ${prefs.getInt("best", 0)}")
        items.add("")
        for (t in TrickClassifier.ALL) items.add(if (t in found) "* $t" else "? ???")
        lines(c, items, h * 0.13f, h * 0.037f, w * 0.05f)
    }

    private fun drawSettings(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        page(c, "SETTINGS")
        val goofy = prefs.getBoolean("goofy", false)
        val lefty = prefs.getBoolean("lefty", false)
        btn(c, RectF(w * 0.1f, h * 0.2f, w * 0.9f, h * 0.29f), if (goofy) "STANCE: GOOFY" else "STANCE: REGULAR", w * 0.06f) {
            prefs.edit().putBoolean("goofy", !goofy).apply(); invalidate()
        }
        btn(c, RectF(w * 0.1f, h * 0.32f, w * 0.9f, h * 0.41f), if (lefty) "HAND: LEFT" else "HAND: RIGHT", w * 0.06f) {
            prefs.edit().putBoolean("lefty", !lefty).apply(); invalidate()
        }
        btn(c, RectF(w * 0.1f, h * 0.44f, w * 0.9f, h * 0.53f), "RESET STATS", w * 0.06f) {
            prefs.edit().clear().apply(); invalidate()
        }
    }

    private fun drawHelp(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        page(c, "HOW TO PLAY")
        lines(c, listOf(
            "1. Hold the phone like a deck,",
            "   screen up, long edge forward.",
            "2. Toss it up and let it spin.",
            "3. Catch it FLAT.",
            "",
            "Spin along the long edge = flips",
            "Spin flat on the screen = shuvits",
            "Spin across the short edge =",
            "   impossible / dolphin",
            "More spins = Double, Triple...",
            "",
            "Land tricks in a row for combos.",
            "A FAIL resets the combo.",
            "Repeating a trick scores less.",
            "",
            "TIP: practice over a bed or sofa,",
            "and use a case. Phone at your risk!"
        ), h * 0.13f, h * 0.034f, w * 0.042f)
    }

    // ================= TOUCH =================
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) return true
        if (e.action == MotionEvent.ACTION_UP) {
            for ((r, a) in buttons) if (r.contains(e.x, e.y)) { a(); break }
        }
        return true
    }
}
