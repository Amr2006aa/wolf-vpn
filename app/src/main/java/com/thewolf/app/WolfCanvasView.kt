package com.thewolf.app

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class WolfCanvasView(context: Context) : View(context) {

    data class Particle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        val r: Float
    )

    var statusMode: String = "OFF"
    var isConnected: Boolean = false
    var serverLabel: String = "NONE"
    var sessionText: String = "00:00:00"
    var dlSpeedText: String = "↓ 0.0 KB/s"
    var ulSpeedText: String = "↑ 0.0 KB/s"

    private val bgTop = Color.argb(255, 11, 12, 16)
    private val bgBottom = Color.argb(255, 19, 13, 17)
    private val borderDim = Color.argb(255, 48, 53, 66)
    private val bloodBright = Color.argb(255, 235, 38, 54)
    private val greenBright = Color.argb(255, 16, 205, 140)
    private val yellowBright = Color.argb(255, 245, 170, 20)
    private val cyanBright = Color.argb(255, 0, 229, 255)
    private val textSilver = Color.argb(255, 238, 241, 248)
    private val textMuted = Color.argb(255, 138, 147, 166)

    private val particles = mutableListOf<Particle>()
    private var animPhase = 0f
    private var ringAngle = 0f
    private var radarRadius = 0f

    var orbCx = 540f
    var orbCy = 920f
    var orbRadius = 175f

    var gearRect = RectF(40f, 50f, 130f, 140f)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val wolfPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f }
    private val radarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bloodBright
        textSize = 72f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val laserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 5f }
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hudFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 18, 20, 27)
        style = Paint.Style.FILL
    }
    private val hudStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val tinyLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textMuted
        textSize = 24f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val valTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 34f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val timerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 42f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val speedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cyanBright
        textSize = 25f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    init {
        val rnd = Random(42)
        for (i in 0 until 24) {
            particles.add(
                Particle(
                    x = rnd.nextFloat() * 1000f + 40f,
                    y = rnd.nextFloat() * 1600f + 120f,
                    vx = (rnd.nextFloat() - 0.5f) * 3.5f,
                    vy = (rnd.nextFloat() - 0.5f) * 3.5f,
                    r = 4f + rnd.nextFloat() * 4f
                )
            )
        }
    }

    fun stepAnimation(dtSeconds: Float) {
        val mult = when {
            isConnected -> 2.0f
            statusMode == "WAIT" -> 2.6f
            else -> 1.0f
        }
        animPhase += 1.7f * mult * dtSeconds
        ringAngle = (ringAngle + 21f * mult * dtSeconds) % 360f
        if (isConnected) {
            radarRadius += 50f * dtSeconds
        }

        val w = width.coerceAtLeast(1).toFloat()
        val h = height.coerceAtLeast(1).toFloat()
        for (p in particles) {
            p.x += p.vx * mult
            p.y += p.vy * mult
            if (p.x < 20f || p.x > w - 20f) p.vx = -p.vx
            if (p.y < 40f || p.y > h - 40f) p.vy = -p.vy
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        orbCx = w / 2f
        orbCy = h * 0.46f
        orbRadius = (w.coerceAtMost(h) * 0.17f).coerceAtLeast(110f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        bgPaint.shader = LinearGradient(0f, 0f, 0f, h, bgTop, bgBottom, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val nodeAlpha = if (isConnected) 185 else 135
        nodePaint.color = Color.argb(nodeAlpha, 235, 38, 54)
        for (i in particles.indices) {
            val p1 = particles[i]
            canvas.drawCircle(p1.x, p1.y, p1.r, nodePaint)
            for (j in i + 1 until particles.size) {
                val p2 = particles[j]
                val dx = p1.x - p2.x
                val dy = p1.y - p2.y
                val dist = sqrt(dx * dx + dy * dy)
                if (dist < 220f) {
                    val maxA = if (isConnected) 95 else 60
                    val lineA = (maxA * (1f - dist / 220f)).toInt()
                    if (lineA > 4) {
                        linkPaint.color = Color.argb(lineA, 235, 38, 54)
                        linkPaint.strokeWidth = 2.5f
                        canvas.drawLine(p1.x, p1.y, p2.x, p2.y, linkPaint)
                    }
                }
            }
        }

        val pulseWave = (sin(animPhase.toDouble()) + 1.0) / 2.0
        val wolfAlpha = ((if (isConnected) 55 else 34) + pulseWave * 36).toInt()
        val floatY = (sin(animPhase * 0.8) * 10.0).toFloat()
        wolfPaint.color = Color.argb(wolfAlpha, 235, 38, 54)
        val cx = orbCx
        val cy = orbCy + 15f + floatY
        val wolfPath = Path().apply {
            moveTo(cx - 150f, cy - 220f)
            lineTo(cx - 190f, cy - 40f)
            lineTo(cx - 130f, cy + 90f)
            lineTo(cx, cy + 210f)
            lineTo(cx + 130f, cy + 90f)
            lineTo(cx + 190f, cy - 40f)
            lineTo(cx + 150f, cy - 220f)
            lineTo(cx + 70f, cy - 130f)
            lineTo(cx, cy - 110f)
            lineTo(cx - 70f, cy - 130f)
            close()
            moveTo(cx - 150f, cy - 220f); lineTo(cx - 70f, cy - 130f)
            moveTo(cx + 150f, cy - 220f); lineTo(cx + 70f, cy - 130f)
            moveTo(cx - 190f, cy - 40f); lineTo(cx, cy + 80f)
            moveTo(cx + 190f, cy - 40f); lineTo(cx, cy + 80f)
            moveTo(cx, cy - 110f); lineTo(cx, cy + 210f)
        }
        canvas.drawPath(wolfPath, wolfPaint)

        if (isConnected) {
            for (wave in 0 until 2) {
                val r = ((radarRadius + wave * 120f) % 240f) + orbRadius * 0.9f
                val progress = (r - orbRadius * 0.9f) / 240f
                val waveAlpha = (90f * (1f - progress)).toInt()
                if (waveAlpha > 0) {
                    radarPaint.color = Color.argb(waveAlpha, 16, 205, 140)
                    canvas.drawCircle(orbCx, orbCy, r, radarPaint)
                }
            }
        }

        val titleY = h * 0.14f
        canvas.drawText("T H E   W O L F", w / 2f, titleY, titlePaint)

        val trackY = titleY + 28f
        val trackLeft = w * 0.18f
        val trackRight = w * 0.82f
        laserPaint.color = Color.argb(65, 180, 20, 35)
        canvas.drawLine(trackLeft, trackY, trackRight, trackY, laserPaint)

        val normPos = ((sin(animPhase * 1.15) + 1.0) / 2.0).toFloat()
        val beamW = (trackRight - trackLeft) * 0.33f
        val beamX = trackLeft + normPos * ((trackRight - trackLeft) - beamW)
        laserPaint.color = bloodBright
        canvas.drawLine(beamX, trackY, beamX + beamW, trackY, laserPaint)

        orbPaint.style = Paint.Style.STROKE
        orbPaint.strokeWidth = 5f
        orbPaint.color = textMuted
        val gcx = gearRect.centerX()
        val gcy = gearRect.centerY()
        for (i in 0 until 8) {
            val ang = i * PI / 4.0
            canvas.drawLine(
                (gcx + cos(ang) * 20f).toFloat(),
                (gcy + sin(ang) * 20f).toFloat(),
                (gcx + cos(ang) * 30f).toFloat(),
                (gcy + sin(ang) * 30f).toFloat(),
                orbPaint
            )
        }
        canvas.drawCircle(gcx, gcy, 22f, orbPaint)
        canvas.drawCircle(gcx, gcy, 9f, orbPaint)

        val stateColor = when (statusMode) {
            "ON" -> greenBright
            "WAIT", "WARN" -> yellowBright
            else -> bloodBright
        }
        orbPaint.style = Paint.Style.FILL
        orbPaint.color = Color.argb(48, Color.red(stateColor), Color.green(stateColor), Color.blue(stateColor))
        canvas.drawCircle(orbCx, orbCy, orbRadius + 16f, orbPaint)

        orbPaint.color = Color.argb(235, 22, 16, 20)
        canvas.drawCircle(orbCx, orbCy, orbRadius - 24f, orbPaint)

        orbPaint.style = Paint.Style.STROKE
        orbPaint.strokeWidth = 6f
        orbPaint.color = stateColor
        val arcRect = RectF(orbCx - orbRadius, orbCy - orbRadius, orbCx + orbRadius, orbCy + orbRadius)
        for (a in 0 until 3) {
            canvas.drawArc(arcRect, (ringAngle + a * 120f) % 360f, 78f, false, orbPaint)
        }

        orbPaint.strokeWidth = 10f
        orbPaint.strokeCap = Paint.Cap.ROUND
        val pRect = RectF(orbCx - 55f, orbCy - 55f, orbCx + 55f, orbCy + 55f)
        canvas.drawArc(pRect, -55f, 290f, false, orbPaint)
        canvas.drawLine(orbCx, orbCy - 72f, orbCx, orbCy - 5f, orbPaint)

        val hx = 48f
        val hw = w - 96f
        val hh = 220f
        val hy = h - hh - 64f
        val hudRect = RectF(hx, hy, hx + hw, hy + hh)
        canvas.drawRoundRect(hudRect, 24f, 24f, hudFillPaint)

        hudStrokePaint.color = when (statusMode) {
            "ON" -> Color.argb(140, 16, 205, 140)
            "WAIT", "WARN" -> Color.argb(140, 245, 170, 20)
            else -> borderDim
        }
        canvas.drawRoundRect(hudRect, 24f, 24f, hudStrokePaint)

        canvas.drawText("TUNNEL STATUS", hx + 32f, hy + 46f, tinyLabelPaint)
        val statusText = when (statusMode) {
            "ON" -> "PROTECTED"
            "WAIT" -> "VERIFYING..."
            "WARN" -> "NO INTERNET"
            else -> "STANDBY"
        }
        valTextPaint.color = stateColor
        canvas.drawText(statusText, hx + 32f, hy + 90f, valTextPaint)

        canvas.drawText("ACTIVE SERVER", hx + 32f, hy + 142f, tinyLabelPaint)
        valTextPaint.color = textSilver
        canvas.drawText(serverLabel, hx + 32f, hy + 184f, valTextPaint)

        val rightX = hx + hw * 0.58f
        canvas.drawText("SESSION TIME", rightX, hy + 46f, tinyLabelPaint)
        timerPaint.color = if (isConnected) greenBright else textSilver
        canvas.drawText(sessionText, rightX, hy + 94f, timerPaint)

        canvas.drawText("LIVE TRAFFIC", rightX, hy + 142f, tinyLabelPaint)
        canvas.drawText("$dlSpeedText | $ulSpeedText", rightX, hy + 184f, speedPaint)
    }
}
