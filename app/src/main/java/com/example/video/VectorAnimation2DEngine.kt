package com.example.video

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

object VectorAnimation2DEngine {

    fun drawAnimated2DSceneBackground(
        canvas: Canvas,
        width: Int,
        height: Int,
        scene: VideoSceneSpec,
        sceneProgress: Float,
        timeSec: Float,
        accentColor: Int
    ) {
        val isPortrait = height > width
        val minDim = minOf(width, height).toFloat()

        // 1. Vibrant multi-stop animated stage gradient
        val topColor = shiftBrightness(accentColor, 0.16f)
        val midColor = Color.parseColor("#0D152B")
        val bottomColor = Color.parseColor("#070B14")
        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat() * 0.4f, height.toFloat(),
                intArrayOf(topColor, midColor, bottomColor),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // 2. Parallax ambient stars & floating orbs
        val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 18) {
            val seedX = ((i * 197 + scene.sceneNumber * 53) % 100) / 100f
            val seedY = ((i * 313 + scene.sceneNumber * 71) % 72) / 100f
            val driftX = (seedX + timeSec * (0.015f + (i % 3) * 0.008f)) % 1.0f
            val px = driftX * width
            val py = (seedY + 0.03f * sin(timeSec * 1.4f + i)) * height
            val radius = minDim * (0.004f + (i % 4) * 0.0028f)
            particlePaint.color = if (i % 3 == 0) accentColor else Color.WHITE
            particlePaint.alpha = (45 + 75 * abs(sin(timeSec * 1.8f + i * 0.7f))).toInt().coerceIn(20, 140)
            canvas.drawCircle(px, py, radius, particlePaint)
        }

        // 3. Soft sweeping horizon waves
        drawWaveRibbon(
            canvas = canvas,
            width = width,
            height = height,
            baseY = height * (if (isPortrait) 0.58f else 0.66f),
            amplitude = minDim * 0.035f,
            phase = timeSec * 1.6f,
            color = accentColor,
            alpha = 34
        )
        drawWaveRibbon(
            canvas = canvas,
            width = width,
            height = height,
            baseY = height * (if (isPortrait) 0.62f else 0.71f),
            amplitude = minDim * 0.025f,
            phase = -timeSec * 1.2f + 1.4f,
            color = Color.WHITE,
            alpha = 18
        )

        // 4. Focal 2D Vector Animation Stage (with elastic entry bounce)
        val stageCenterX = if (isPortrait) width * 0.5f else width * 0.74f
        val stageCenterY = if (isPortrait) height * 0.36f else height * 0.43f
        val stageRadius = minDim * (if (isPortrait) 0.24f else 0.27f)

        val enterT = (sceneProgress / 0.16f).coerceIn(0f, 1f)
        val entryScale = easeOutBack(enterT)

        // Outer spotlight halo
        canvas.drawCircle(
            stageCenterX,
            stageCenterY,
            stageRadius * 1.28f * entryScale,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor
                alpha = 36
            }
        )
        canvas.drawCircle(
            stageCenterX,
            stageCenterY,
            stageRadius * 0.96f * entryScale,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = minDim * 0.006f
                color = accentColor
                alpha = 110
            }
        )

        canvas.save()
        canvas.translate(stageCenterX, stageCenterY)
        canvas.scale(entryScale, entryScale)

        when (scene.animationTheme.lowercase()) {
            "rocket" -> drawRocketTheme(canvas, stageRadius, timeSec, accentColor)
            "coding" -> drawCodingTheme(canvas, stageRadius, timeSec, accentColor)
            "creator" -> drawCreatorTheme(canvas, stageRadius, timeSec, accentColor)
            "learning" -> drawLearningTheme(canvas, stageRadius, timeSec, accentColor)
            "money" -> drawMoneyTheme(canvas, stageRadius, timeSec, accentColor)
            "network" -> drawNetworkTheme(canvas, stageRadius, timeSec, accentColor)
            "idea" -> drawIdeaTheme(canvas, stageRadius, timeSec, accentColor)
            else -> drawAiRobotTheme(canvas, stageRadius, timeSec, accentColor)
        }

        canvas.restore()
    }

    private fun drawAiRobotTheme(canvas: Canvas, r: Float, t: Float, accent: Int) {
        val hoverY = sin(t * 2.8f) * r * 0.07f
        canvas.save()
        canvas.translate(0f, hoverY)

        // Antenna
        val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = r * 0.045f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(0f, -r * 0.56f, 0f, -r * 0.78f, stemPaint)
        val orbPulse = 0.85f + 0.3f * sin(t * 6f)
        canvas.drawCircle(
            0f, -r * 0.82f, r * 0.09f * orbPulse,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        )

        // Robot head shell
        val headRect = RectF(-r * 0.56f, -r * 0.56f, r * 0.56f, r * 0.28f)
        canvas.drawRoundRect(headRect, r * 0.22f, r * 0.22f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E8F0")
        })
        // Visor screen
        val visorRect = RectF(-r * 0.42f, -r * 0.38f, r * 0.42f, r * 0.10f)
        canvas.drawRoundRect(visorRect, r * 0.14f, r * 0.14f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
        })

        // Blinking Eyes
        val blinkPhase = t % 3.2f
        val eyeHeightFactor = if (blinkPhase > 3.05f) 0.12f else 1.0f
        val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        val eyeRadiusX = r * 0.095f
        val eyeRadiusY = r * 0.095f * eyeHeightFactor
        canvas.drawOval(RectF(-r * 0.22f - eyeRadiusX, -r * 0.18f - eyeRadiusY, -r * 0.22f + eyeRadiusX, -r * 0.18f + eyeRadiusY), eyePaint)
        canvas.drawOval(RectF(r * 0.22f - eyeRadiusX, -r * 0.18f - eyeRadiusY, r * 0.22f + eyeRadiusX, -r * 0.18f + eyeRadiusY), eyePaint)

        // Animated speaking mouth bars
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        for (b in -2..2) {
            val h = r * (0.03f + 0.045f * abs(sin(t * 9f + b * 0.9f)))
            val bx = b * r * 0.08f
            canvas.drawRoundRect(
                RectF(bx - r * 0.022f, r * 0.0f - h, bx + r * 0.022f, r * 0.0f + h),
                4f, 4f, barPaint
            )
        }

        // Body & waving arms
        val bodyRect = RectF(-r * 0.42f, r * 0.34f, r * 0.42f, r * 0.80f)
        canvas.drawRoundRect(bodyRect, r * 0.18f, r * 0.18f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
        })
        // Chest AI core
        canvas.drawCircle(0f, r * 0.56f, r * 0.11f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            alpha = (180 + 75 * sin(t * 4f)).toInt().coerceIn(120, 255)
        })

        // Waving right arm
        canvas.save()
        canvas.translate(r * 0.45f, r * 0.42f)
        canvas.rotate(-28f + 22f * sin(t * 4.5f))
        canvas.drawRoundRect(
            RectF(0f, -r * 0.07f, r * 0.36f, r * 0.07f),
            r * 0.07f, r * 0.07f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CBD5E1") }
        )
        canvas.restore()

        // Left arm
        canvas.save()
        canvas.translate(-r * 0.45f, r * 0.42f)
        canvas.rotate(18f - 10f * sin(t * 2.5f))
        canvas.drawRoundRect(
            RectF(-r * 0.34f, -r * 0.07f, 0f, r * 0.07f),
            r * 0.07f, r * 0.07f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CBD5E1") }
        )
        canvas.restore()

        canvas.restore()
    }

    private fun drawRocketTheme(canvas: Canvas, r: Float, t: Float, accent: Int) {
        val bobY = sin(t * 4.5f) * r * 0.05f
        canvas.save()
        canvas.translate(0f, bobY)
        canvas.rotate(-14f)

        // Exhaust flame
        val flameLen = r * (0.42f + 0.18f * abs(sin(t * 16f)))
        val flamePath = Path().apply {
            moveTo(-r * 0.16f, r * 0.42f)
            lineTo(0f, r * 0.42f + flameLen)
            lineTo(r * 0.16f, r * 0.42f)
            close()
        }
        canvas.drawPath(flamePath, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B") })

        val innerFlame = Path().apply {
            moveTo(-r * 0.09f, r * 0.42f)
            lineTo(0f, r * 0.42f + flameLen * 0.65f)
            lineTo(r * 0.09f, r * 0.42f)
            close()
        }
        canvas.drawPath(innerFlame, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FEF08A") })

        // Side fins
        val finPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        val leftFin = Path().apply {
            moveTo(-r * 0.22f, r * 0.18f)
            lineTo(-r * 0.46f, r * 0.46f)
            lineTo(-r * 0.20f, r * 0.42f)
            close()
        }
        val rightFin = Path().apply {
            moveTo(r * 0.22f, r * 0.18f)
            lineTo(r * 0.46f, r * 0.46f)
            lineTo(r * 0.20f, r * 0.42f)
            close()
        }
        canvas.drawPath(leftFin, finPaint)
        canvas.drawPath(rightFin, finPaint)

        // Rocket body
        canvas.drawRoundRect(
            RectF(-r * 0.24f, -r * 0.68f, r * 0.24f, r * 0.44f),
            r * 0.24f, r * 0.45f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        )
        // Window
        canvas.drawCircle(0f, -r * 0.18f, r * 0.13f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
        canvas.drawCircle(0f, -r * 0.18f, r * 0.085f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F172A") })

        canvas.restore()

        // Exhaust puff rings moving downward
        for (p in 0..3) {
            val cy = r * 0.58f + ((t * r * 0.9f + p * r * 0.22f) % (r * 0.55f))
            val radius = r * (0.09f + p * 0.035f)
            canvas.drawCircle(
                (p - 1.5f) * r * 0.11f,
                cy,
                radius,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    alpha = 65
                }
            )
        }
    }

    private fun drawCodingTheme(canvas: Canvas, r: Float, t: Float, accent: Int) {
        // Floating laptop / code editor frame
        val cardRect = RectF(-r * 0.78f, -r * 0.54f, r * 0.78f, r * 0.48f)
        canvas.drawRoundRect(cardRect, r * 0.12f, r * 0.12f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
        })
        canvas.drawRoundRect(cardRect, r * 0.12f, r * 0.12f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = r * 0.03f
            color = accent
        })

        // Traffic lights
        canvas.drawCircle(-r * 0.60f, -r * 0.39f, r * 0.04f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EF4444") })
        canvas.drawCircle(-r * 0.47f, -r * 0.39f, r * 0.04f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B") })
        canvas.drawCircle(-r * 0.34f, -r * 0.39f, r * 0.04f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#10B981") })

        // Typing code bars animating across lines
        val barColors = intArrayOf(accent, Color.parseColor("#34D399"), Color.parseColor("#F472B6"), Color.WHITE, accent)
        for (row in 0 until 5) {
            val linePhase = ((t * 1.4f - row * 0.22f) % 1.6f).coerceIn(0f, 1f)
            val fullW = r * (0.65f + (row % 3) * 0.24f)
            val indent = if (row % 2 == 1) r * 0.14f else 0f
            val y = -r * 0.20f + row * r * 0.13f
            val w = (fullW * linePhase).coerceAtLeast(r * 0.06f)
            canvas.drawRoundRect(
                RectF(-r * 0.62f + indent, y, -r * 0.62f + indent + w, y + r * 0.055f),
                6f, 6f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = barColors[row % barColors.size] }
            )
        }
    }

    private fun drawCreatorTheme(canvas: Canvas, r: Float, t: Float, accent: Int) {
        // Animated clapperboard + play studio icon + audio waveforms
        val tilt = sin(t * 2.4f) * 5f
        canvas.save()
        canvas.rotate(tilt)

        val frame = RectF(-r * 0.72f, -r * 0.48f, r * 0.72f, r * 0.44f)
        canvas.drawRoundRect(frame, r * 0.14f, r * 0.14f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
        })
        canvas.drawRoundRect(frame, r * 0.14f, r * 0.14f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = r * 0.035f
            color = accent
        })

        // Play triangle
        val pulse = 0.92f + 0.12f * sin(t * 5f)
        canvas.drawCircle(0f, -r * 0.02f, r * 0.24f * pulse, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
        val tri = Path().apply {
            moveTo(-r * 0.07f, -r * 0.13f)
            lineTo(r * 0.14f, -r * 0.02f)
            lineTo(-r * 0.07f, r * 0.09f)
            close()
        }
        canvas.drawPath(tri, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })

        // Pulsing sound equalizer bars underneath
        for (i in -4..4) {
            val h = r * (0.04f + 0.09f * abs(sin(t * 8f + i * 0.65f)))
            val bx = i * r * 0.11f
            canvas.drawRoundRect(
                RectF(bx - r * 0.025f, r * 0.62f - h, bx + r * 0.025f, r * 0.62f + h),
                6f, 6f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            )
        }
        canvas.restore()
    }

    private fun drawLearningTheme(canvas: Canvas, r: Float, t: Float, accent: Int) {
        val bob = sin(t * 2.5f) * r * 0.05f
        canvas.save()
        canvas.translate(0f, bob)

        // Open book halves
        val pagePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val leftPage = RectF(-r * 0.72f, -r * 0.22f, -r * 0.04f, r * 0.36f)
        val rightPage = RectF(r * 0.04f, -r * 0.22f, r * 0.72f, r * 0.36f)
        canvas.drawRoundRect(leftPage, r * 0.08f, r * 0.08f, pagePaint)
        canvas.drawRoundRect(rightPage, r * 0.08f, r * 0.08f, pagePaint)
        canvas.drawRect(-r * 0.04f, -r * 0.18f, r * 0.04f, r * 0.36f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })

        // Rising floating spark stars above open book
        val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        for (k in 0..3) {
            val lift = ((t * 0.55f + k * 0.25f) % 1.0f)
            val sx = (k - 1.5f) * r * 0.28f + sin(t * 3f + k) * r * 0.05f
            val sy = -r * 0.26f - lift * r * 0.52f
            starPaint.alpha = ((1f - lift) * 255).toInt().coerceIn(30, 255)
            canvas.drawCircle(sx, sy, r * 0.065f, starPaint)
        }
        canvas.restore()
    }

    private fun drawMoneyTheme(canvas: Canvas, r: Float, t: Float, accent: Int) {
        // Animated rising growth bars + glowing arrow
        val heights = floatArrayOf(0.32f, 0.50f, 0.68f, 0.90f)
        for (i in heights.indices) {
            val anim = (0.75f + 0.25f * sin(t * 3.2f - i * 0.7f)) * heights[i]
            val bw = r * 0.22f
            val bx = -r * 0.62f + i * r * 0.34f
            val topY = r * 0.52f - r * anim * 1.15f
            canvas.drawRoundRect(
                RectF(bx, topY, bx + bw, r * 0.52f),
                r * 0.05f, r * 0.05f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (i == 3) Color.parseColor("#10B981") else accent
                }
            )
        }

        // Golden floating coin orb
        val coinY = -r * 0.52f + sin(t * 3.8f) * r * 0.07f
        canvas.drawCircle(r * 0.45f, coinY, r * 0.18f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F59E0B")
        })
        canvas.drawCircle(r * 0.45f, coinY, r * 0.12f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = r * 0.025f
            color = Color.parseColor("#FEF08A")
        })
    }

    private fun drawNetworkTheme(canvas: Canvas, r: Float, t: Float, accent: Int) {
        val nodeCount = 6
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            alpha = 150
            strokeWidth = r * 0.028f
        }
        val nodes = Array(nodeCount) { idx ->
            val angle = t * 0.75f + idx * (2.0 * PI / nodeCount)
            val rad = r * (0.58f + 0.08f * sin(t * 2f + idx))
            Pair((cos(angle) * rad).toFloat(), (sin(angle) * rad).toFloat())
        }
        nodes.forEach { (nx, ny) ->
            canvas.drawLine(0f, 0f, nx, ny, linePaint)
        }
        for (i in nodes.indices) {
            val next = nodes[(i + 1) % nodes.size]
            canvas.drawLine(nodes[i].first, nodes[i].second, next.first, next.second, linePaint)
        }

        // Center hub + orbiting nodes
        canvas.drawCircle(0f, 0f, r * 0.22f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
        canvas.drawCircle(0f, 0f, r * 0.11f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })

        nodes.forEachIndexed { idx, (nx, ny) ->
            canvas.drawCircle(
                nx, ny, r * 0.10f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (idx % 2 == 0) Color.WHITE else Color.parseColor("#38BDF8")
                }
            )
        }
    }

    private fun drawIdeaTheme(canvas: Canvas, r: Float, t: Float, accent: Int) {
        val glowPulse = 0.9f + 0.18f * sin(t * 4.5f)
        // Radiating light rays
        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FACC15")
            strokeWidth = r * 0.045f
            strokeCap = Paint.Cap.ROUND
            alpha = 200
        }
        for (i in 0 until 8) {
            val a = (i * PI / 4.0) + t * 0.45f
            val r1 = r * 0.48f
            val r2 = r * 0.68f * glowPulse
            canvas.drawLine(
                (cos(a) * r1).toFloat(), (sin(a) * r1).toFloat() - r * 0.12f,
                (cos(a) * r2).toFloat(), (sin(a) * r2).toFloat() - r * 0.12f,
                rayPaint
            )
        }

        // Bulb glass
        canvas.drawCircle(0f, -r * 0.12f, r * 0.34f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FDE047")
        })
        // Bulb base
        canvas.drawRoundRect(
            RectF(-r * 0.15f, r * 0.18f, r * 0.15f, r * 0.42f),
            r * 0.06f, r * 0.06f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        )
    }

    private fun drawWaveRibbon(
        canvas: Canvas,
        width: Int,
        height: Int,
        baseY: Float,
        amplitude: Float,
        phase: Float,
        color: Int,
        alpha: Int
    ) {
        val path = Path().apply {
            moveTo(0f, height.toFloat())
            lineTo(0f, baseY)
            val steps = 16
            for (i in 0..steps) {
                val x = (width.toFloat() / steps) * i
                val y = baseY + sin((i.toFloat() / steps) * 2.0 * PI + phase).toFloat() * amplitude
                lineTo(x, y)
            }
            lineTo(width.toFloat(), height.toFloat())
            close()
        }
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            this.alpha = alpha
        })
    }

    private fun easeOutBack(x: Float): Float {
        val c1 = 1.70158f
        val c3 = c1 + 1f
        val t = x - 1f
        return 1f + c3 * t * t * t + c1 * t * t
    }

    private fun shiftBrightness(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(8, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(12, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(22, 255)
        return Color.rgb(r, g, b)
    }
}
