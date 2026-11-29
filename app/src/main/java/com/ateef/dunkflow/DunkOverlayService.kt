package com.ateef.dunkflow

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class DunkOverlayService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var hudCanvas: SolverCanvasView
    private lateinit var barView: LinearLayout
    private lateinit var autoBtn: Button

    private val uiHandler = Handler(Looper.getMainLooper())
    private var isAutoMode = false
    private var isDrawing = false
    private var bombMargin = 108f

    private var detectedBall: PointF? = null
    private var detectedHoop: PointF? = null
    private var predictedHoop: PointF? = null
    private var detectedBombs: List<PointF> = emptyList()
    private var detectedStar: PointF? = null
    private var plannedRoute: List<PointF> = emptyList()

    private var prevHoopX = -1f
    private var prevHoopY = -1f
    private var prevSampleTime = 0L
    private var stableBallFrames = 0
    private var lastBallX = -1f
    private var lastBallY = -1f

    data class DetectionResult(
        val ball: PointF?,
        val hoop: PointF?,
        val bombs: List<PointF>,
        val star: PointF?
    )

    private val scanRunnable = object : Runnable {
        override fun run() {
            if (!isAutoMode) return
            if (isDrawing) {
                uiHandler.postDelayed(this, 140L)
                return
            }
            val acc = HoldAccessibilityService.instance
            if (acc == null) {
                setAutoMode(false)
                Toast.makeText(this@DunkOverlayService, "Accessibility ON karo", Toast.LENGTH_LONG).show()
                return
            }
            acc.captureScreenBitmap { bmp ->
                if (!isAutoMode) {
                    bmp?.recycle()
                    return@captureScreenBitmap
                }
                if (bmp != null) {
                    val now = System.currentTimeMillis()
                    val res = analyzeFrame(bmp)
                    bmp.recycle()
                    updatePlanAndRender(res, now)

                    val b = res.ball
                    val route = plannedRoute
                    if (b != null && route.size >= 2) {
                        if (abs(b.x - lastBallX) <= 5f && abs(b.y - lastBallY) <= 5f) {
                            stableBallFrames++
                        } else {
                            lastBallX = b.x
                            lastBallY = b.y
                            stableBallFrames = 1
                        }
                        if (stableBallFrames >= 2) {
                            stableBallFrames = 0
                            executeRoute(route, fromAuto = true)
                        }
                    } else {
                        stableBallFrames = 0
                    }
                }
                if (isAutoMode) {
                    uiHandler.postDelayed(this, 120L)
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        hudCanvas = SolverCanvasView(this)
        val canvasParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        wm.addView(hudCanvas, canvasParams)

        barView = buildControlBar()
        val barParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 65
        }
        wm.addView(barView, barParams)
    }

    private fun startAsForeground() {
        val channelId = "dunk_flow_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(channelId, "Dunk Flow Solver", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notif = builder
            .setContentTitle("Dunk Flow Solver Active")
            .setContentText("Bomb-safe & ink-optimized ramp trajectory")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(202, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(202, notif)
        }
    }

    private fun analyzeFrame(bmp: Bitmap): DetectionResult {
        val w = bmp.width
        val h = bmp.height
        val minY = (h * 0.14f).toInt()
        val maxY = (h * 0.86f).toInt()
        val step = 4

        val orangePts = ArrayList<PointF>()
        val greenPts = ArrayList<PointF>()
        val darkPts = ArrayList<PointF>()
        val starPts = ArrayList<PointF>()

        var y = minY
        while (y < maxY) {
            var x = 24
            while (x < w - 24) {
                val p = bmp.getPixel(x, y)
                val r = Color.red(p)
                val g = Color.green(p)
                val b = Color.blue(p)

                if (r > 185 && g in 55..165 && b < 95 && (r - g) > 55 && (g - b) > 15) {
                    orangePts.add(PointF(x.toFloat(), y.toFloat()))
                } else if (g > 175 && r < 140 && b in 100..175) {
                    greenPts.add(PointF(x.toFloat(), y.toFloat()))
                } else if (r < 75 && g < 82 && b < 88) {
                    darkPts.add(PointF(x.toFloat(), y.toFloat()))
                } else if (r > 220 && g > 175 && b in 35..110 && (r - b) > 130) {
                    starPts.add(PointF(x.toFloat(), y.toFloat()))
                }
                x += step
            }
            y += step
        }

        val clusters = clusterPoints(orangePts, distThresh = 34f)
        var ball: PointF? = null
        val hoops = ArrayList<PointF>()

        for (c in clusters) {
            val spanX = c.maxX - c.minX
            val spanY = c.maxY - c.minY
            if (spanX in 24f..76f && spanY in 20f..76f) {
                if (ball == null || c.cy < ball.y) {
                    ball = PointF(c.cx, c.cy)
                }
            } else if (spanX in 105f..280f && spanY in 10f..65f) {
                hoops.add(PointF(c.cx, c.cy))
            }
        }

        if (ball == null && greenPts.isNotEmpty()) {
            val gClusters = clusterPoints(greenPts, distThresh = 38f)
            val topGreen = gClusters.minByOrNull { it.cy }
            if (topGreen != null && (topGreen.maxX - topGreen.minX) in 105f..290f) {
                ball = PointF(topGreen.cx, topGreen.maxY + 12f)
            }
        }

        val targetHoop = if (ball != null) {
            hoops.filter { it.y > ball.y + 55f }.minByOrNull { it.y }
        } else {
            hoops.minByOrNull { it.y }
        }

        val bombClusters = clusterPoints(darkPts, distThresh = 30f)
        val bombs = bombClusters.filter {
            val sx = it.maxX - it.minX
            val sy = it.maxY - it.minY
            sx in 28f..105f && sy in 28f..105f
        }.map { PointF(it.cx, it.cy) }

        val starClusters = clusterPoints(starPts, distThresh = 24f)
        val star = if (ball != null && targetHoop != null) {
            starClusters.map { PointF(it.cx, it.cy) }
                .firstOrNull { it.y in (ball.y + 30f)..(targetHoop.y - 25f) }
        } else null

        return DetectionResult(ball, targetHoop, bombs, star)
    }

    data class Cluster(
        var sumX: Float, var sumY: Float, var count: Int,
        var minX: Float, var maxX: Float, var minY: Float, var maxY: Float
    ) {
        val cx get() = sumX / count
        val cy get() = sumY / count
    }

    private fun clusterPoints(pts: List<PointF>, distThresh: Float): List<Cluster> {
        val out = ArrayList<Cluster>()
        for (p in pts) {
            var matched: Cluster? = null
            for (c in out) {
                if (abs(p.x - c.cx) <= distThresh * 2.2f && abs(p.y - c.cy) <= distThresh) {
                    matched = c
                    break
                }
            }
            if (matched != null) {
                matched.sumX += p.x
                matched.sumY += p.y
                matched.count++
                matched.minX = min(matched.minX, p.x)
                matched.maxX = max(matched.maxX, p.x)
                matched.minY = min(matched.minY, p.y)
                matched.maxY = max(matched.maxY, p.y)
            } else {
                out.add(Cluster(p.x, p.y, 1, p.x, p.x, p.y, p.y))
            }
        }
        return out.filter { it.count >= 4 }
    }

    private fun updatePlanAndRender(res: DetectionResult, nowMs: Long) {
        detectedBall = res.ball
        detectedHoop = res.hoop
        detectedBombs = res.bombs
        detectedStar = res.star

        val h = res.hoop
        if (h != null) {
            var leadX = h.x
            if (prevHoopX > 0f && abs(h.y - prevHoopY) < 12f && (nowMs - prevSampleTime) in 60L..350L) {
                val dt = (nowMs - prevSampleTime) / 1000f
                val vx = (h.x - prevHoopX) / dt
                if (abs(vx) in 35f..650f) {
                    val dm = resources.displayMetrics
                    leadX = (h.x + vx * 0.48f).coerceIn(110f, dm.widthPixels - 110f)
                }
            }
            prevHoopX = h.x
            prevHoopY = h.y
            prevSampleTime = nowMs
            predictedHoop = PointF(leadX, h.y)
        } else {
            predictedHoop = null
        }

        plannedRoute = buildBombSafeRoute(res.ball, predictedHoop, res.bombs, res.star)
        hudCanvas.invalidate()
    }

    private fun buildBombSafeRoute(
        ball: PointF?,
        hoop: PointF?,
        bombs: List<PointF>,
        star: PointF?
    ): List<PointF> {
        if (ball == null || hoop == null) return emptyList()
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels.toFloat()

        val start = PointF(ball.x, ball.y + 34f)
        val end = PointF(hoop.x, hoop.y - 24f)

        val blockingBomb = bombs.firstOrNull { b ->
            b.y in (start.y - 30f)..(end.y + 40f) &&
                pointToSegmentDist(b.x, b.y, start.x, start.y, end.x, end.y) < bombMargin
        }

        if (blockingBomb != null) {
            val leftWayX = (blockingBomb.x - bombMargin - 18f).coerceAtLeast(65f)
            val rightWayX = (blockingBomb.x + bombMargin + 18f).coerceAtMost(screenW - 65f)
            val leftClear = abs(blockingBomb.x - leftWayX)
            val rightClear = abs(rightWayX - blockingBomb.x)
            val safeX = if (rightClear >= leftClear) rightWayX else leftWayX
            val midY = ((start.y + end.y) * 0.5f).coerceIn(start.y + 25f, end.y - 25f)
            return listOf(start, PointF(safeX, midY), end)
        }

        if (star != null) {
            val starSafe = bombs.none { hypot(it.x - star.x, it.y - star.y) < bombMargin }
            val offTrack = abs(star.x - (start.x + end.x) * 0.5f)
            if (starSafe && offTrack < 160f) {
                return listOf(start, PointF(star.x, star.y + 12f), end)
            }
        }

        return listOf(start, end)
    }

    private fun pointToSegmentDist(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x2 - x1
        val dy = y2 - y1
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1f) return hypot(px - x1, py - y1)
        val t = (((px - x1) * dx + (py - y1) * dy) / lenSq).coerceIn(0f, 1f)
        val projX = x1 + t * dx
        val projY = y1 + t * dy
        return hypot(px - projX, py - projY)
    }

    private fun executeRoute(route: List<PointF>, fromAuto: Boolean) {
        val acc = HoldAccessibilityService.instance ?: return
        if (isDrawing || route.size < 2) return
        isDrawing = true
        val ok = acc.drawRampPath(route, durationMs = 250L) {
            val waitAfterDrop = if (fromAuto) 1950L else 500L
            uiHandler.postDelayed({
                isDrawing = false
            }, waitAfterDrop)
        }
        if (!ok) isDrawing = false
    }

    private fun triggerSingleShot() {
        val acc = HoldAccessibilityService.instance
        if (acc == null) {
            Toast.makeText(this, "Pehle Settings > Accessibility > DunkFlowBot ON karo", Toast.LENGTH_LONG).show()
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } catch (_: Exception) {}
            return
        }
        acc.captureScreenBitmap { bmp ->
            if (bmp != null) {
                val res = analyzeFrame(bmp)
                bmp.recycle()
                updatePlanAndRender(res, System.currentTimeMillis())
                if (plannedRoute.size >= 2) {
                    executeRoute(plannedRoute, fromAuto = false)
                } else {
                    Toast.makeText(this, "Ball ya Hoop screen par nahi mila", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun setAutoMode(enable: Boolean) {
        if (enable) {
            if (HoldAccessibilityService.instance == null) {
                Toast.makeText(this, "Pehle Accessibility ON karo", Toast.LENGTH_LONG).show()
                try {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                } catch (_: Exception) {}
                return
            }
            isAutoMode = true
            stableBallFrames = 0
            lastBallX = -1f
            autoBtn.text = "🤖 AUTO: ON"
            autoBtn.setBackgroundColor(Color.parseColor("#00C853"))
            autoBtn.setTextColor(Color.BLACK)
            uiHandler.removeCallbacks(scanRunnable)
            uiHandler.post(scanRunnable)
        } else {
            isAutoMode = false
            uiHandler.removeCallbacks(scanRunnable)
            autoBtn.text = "🤖 AUTO: OFF"
            autoBtn.setBackgroundColor(Color.parseColor("#334155"))
            autoBtn.setTextColor(Color.WHITE)
        }
    }

    private fun buildControlBar(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.argb(225, 15, 23, 42))
            setPadding(12, 8, 12, 8)
        }

        fun makeBtn(label: String, bg: Int, fg: Int = Color.WHITE): Button {
            return Button(this).apply {
                text = label
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setBackgroundColor(bg)
                setTextColor(fg)
                minWidth = 0; minimumWidth = 0
                minHeight = 0; minimumHeight = 0
                setPadding(18, 12, 18, 12)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(5, 0, 5, 0) }
            }
        }

        autoBtn = makeBtn("🤖 AUTO: OFF", Color.parseColor("#334155"))
        autoBtn.setOnClickListener { setAutoMode(!isAutoMode) }

        val drawBtn = makeBtn("✍️ DRAW 1x", Color.parseColor("#0284C7"))
        drawBtn.setOnClickListener { triggerSingleShot() }

        val marginBtn = makeBtn("💣 SAFE ${bombMargin.toInt()}", Color.parseColor("#7C3AED"))
        marginBtn.setOnClickListener {
            bombMargin = when (bombMargin.toInt()) {
                90 -> 108f
                108 -> 130f
                else -> 90f
            }
            marginBtn.text = "💣 SAFE ${bombMargin.toInt()}"
            hudCanvas.invalidate()
        }

        val closeBtn = makeBtn("✕", Color.parseColor("#DC2626"))
        closeBtn.setOnClickListener { stopSelf() }

        row.addView(autoBtn)
        row.addView(drawBtn)
        row.addView(marginBtn)
        row.addView(closeBtn)
        return row
    }

    override fun onDestroy() {
        isAutoMode = false
        uiHandler.removeCallbacks(scanRunnable)
        super.onDestroy()
        listOf(hudCanvas, barView).forEach {
            try { wm.removeView(it) } catch (_: Exception) {}
        }
    }

    inner class SolverCanvasView(ctx: Context) : View(ctx) {
        private val ballPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF9500")
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        private val hoopPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E676")
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        private val bombZonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(55, 255, 59, 48)
            style = Paint.Style.FILL
        }
        private val bombRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF3B30")
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
            pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        }
        private val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2979FF")
            style = Paint.Style.STROKE
            strokeWidth = 8f
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            detectedBall?.let { canvas.drawCircle(it.x, it.y, 26f, ballPaint) }
            predictedHoop?.let { canvas.drawCircle(it.x, it.y, 34f, hoopPaint) }
            for (b in detectedBombs) {
                canvas.drawCircle(b.x, b.y, bombMargin, bombZonePaint)
                canvas.drawCircle(b.x, b.y, bombMargin, bombRingPaint)
            }
            if (plannedRoute.size >= 2) {
                val p = Path().apply {
                    moveTo(plannedRoute[0].x, plannedRoute[0].y)
                    if (plannedRoute.size == 2) {
                        lineTo(plannedRoute[1].x, plannedRoute[1].y)
                    } else {
                        quadTo(plannedRoute[1].x, plannedRoute[1].y, plannedRoute[2].x, plannedRoute[2].y)
                    }
                }
                canvas.drawPath(p, routePaint)
            }
        }
    }
}
