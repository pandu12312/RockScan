package com.example.rockscan

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.*
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

class MainActivity : AppCompatActivity(), SensorEventListener {
    private lateinit var hud: HudView
    private lateinit var sm: SensorManager
    private val exec = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        val preview = PreviewView(this)
        hud = HudView(this)
        root.addView(preview, ViewGroup.LayoutParams(-1, -1))
        root.addView(hud, ViewGroup.LayoutParams(-1, -1))
        setContentView(root)
        sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager

        val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) startCamera(preview)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED) startCamera(preview)
        else ask.launch(Manifest.permission.CAMERA)
    }

    private fun startCamera(pv: PreviewView) {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val prev = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
            val ana = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            ana.setAnalyzer(exec) { img ->
                val buf = img.planes[0].buffer
                val n = buf.remaining()
                var diff = 0L; var c = 0; var i = 0
                while (i < n - 1) {
                    diff += abs((buf.get(i).toInt() and 0xFF) - (buf.get(i + 1).toInt() and 0xFF))
                    c++; i += 7
                }
                val tex = if (c > 0) diff.toFloat() / c else 0f
                hud.grip = hud.grip * 0.9f + (tex / 20f * 100f).coerceIn(5f, 99f) * 0.1f
                img.close()
            }
            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, prev, ana)
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onResume() {
        super.onResume()
        sm.registerListener(this, sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), SensorManager.SENSOR_DELAY_UI)
    }

    override fun onPause() { super.onPause(); sm.unregisterListener(this) }

    override fun onSensorChanged(e: SensorEvent) {
        val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
        if (g == 0f) return
        val ang = Math.toDegrees(acos((e.values[2] / g).toDouble().coerceIn(-1.0, 1.0))).toFloat()
        hud.angle = hud.angle * 0.85f + ang * 0.15f
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}

class HudView(ctx: Context) : View(ctx) {
    @Volatile var grip = 50f
    @Volatile var angle = 0f

    private val fill = Paint().apply { color = Color.argb(200, 0, 0, 0) }
    private val stroke = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 4f }
    private val text = Paint().apply {
        typeface = Typeface.MONOSPACE; isFakeBoldText = true; textSize = 38f; isAntiAlias = true
    }

    private fun box(c: Canvas, x: Float, y: Float, lines: List<String>, col: Int) {
        text.color = col; stroke.color = col
        val w = lines.maxOf { text.measureText(it) } + 40f
        val h = lines.size * 46f + 24f
        c.drawRect(x, y, x + w, y + h, fill); c.drawRect(x, y, x + w, y + h, stroke)
        lines.forEachIndexed { i, s -> c.drawText(s, x + 20f, y + 56f + i * 46f, text) }
    }

    private fun foot(c: Canvas, cx: Float, cy: Float, label: String, col: Int) {
        stroke.color = col
        c.drawRoundRect(cx - 55f, cy - 95f, cx + 55f, cy + 95f, 30f, 30f, Paint(stroke).apply {
            style = Paint.Style.FILL; color = Color.argb(70, Color.red(col), Color.green(col), Color.blue(col)) })
        c.drawRoundRect(cx - 55f, cy - 95f, cx + 55f, cy + 95f, 30f, 30f, stroke)
        text.color = col; text.textSize = 56f
        c.drawText(label, cx - 16f, cy + 18f, text); text.textSize = 38f
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val g = grip.toInt(); val a = angle
        val slopePct = (a / 60f * 100f).coerceIn(0f, 99f).toInt()
        val danger = g < 40 || slopePct > 70
        val col = if (danger) Color.rgb(255, 60, 60) else Color.rgb(0, 220, 255)

        box(c, w * 0.08f, h * 0.22f, listOf("R1 GRIP", "CHECK  $g%"), col)
        box(c, w * 0.20f, h * 0.30f, listOf("R2 SLOPE", "CHECK  $slopePct%"), col)

        val left = (System.currentTimeMillis() / 1200) % 2 == 0L
        foot(c, w * 0.30f, h * 0.72f, "L", Color.rgb(60, 255, 120).takeIf { left } ?: Color.argb(120, 60, 255, 120))
        foot(c, w * 0.65f, h * 0.60f, "R", Color.rgb(60, 255, 120).takeIf { !left } ?: Color.argb(120, 60, 255, 120))

        if (danger) box(c, w * 0.30f, h * 0.12f, listOf("L2 PERFECT", "EDGE  RISK"), Color.rgb(255, 60, 60))

        box(c, w * 0.52f, h * 0.84f, listOf("DROP SIM", "${(a * 3.5f).toInt()} METER"), Color.rgb(0, 220, 255))
        postInvalidateOnAnimation()
    }
}
