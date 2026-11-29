package com.ateef.dunkflow

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var overlayBtn: Button
    private lateinit var accBtn: Button
    private lateinit var startBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding(52, 52, 52, 52)
        }

        val title = TextView(this).apply {
            text = "DUNK FLOW AUTO SOLVER"
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }

        val guide = TextView(this).apply {
            text = "1. Overlay aur Accessibility (DunkFlowBot) dono ON karo.\n" +
                   "2. START dabao aur Dunk Flow game kholo.\n" +
                   "3. 'DRAW 1x' se ek shot auto-draw hoga, ya '🤖 AUTO: ON' dabane par har hoop aur bomb-avoidance route apne aap draw hota rahega!"
            textSize = 13.5f
            setTextColor(Color.parseColor("#C9D1D9"))
            setPadding(0, 32, 0, 40)
            setLineSpacing(8f, 1.1f)
        }

        overlayBtn = Button(this).apply { textSize = 14f; setTypeface(null, Typeface.BOLD); setPadding(36, 26, 36, 26) }
        accBtn = Button(this).apply { textSize = 14f; setTypeface(null, Typeface.BOLD); setPadding(36, 26, 36, 26) }
        startBtn = Button(this).apply {
            text = "START DUNK FLOW BOT"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setBackgroundColor(Color.parseColor("#00C853"))
            setTextColor(Color.BLACK)
            setPadding(36, 30, 36, 30)
        }
        val stopBtn = Button(this).apply {
            text = "STOP OVERLAY"
            textSize = 13f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#B91C1C"))
            setPadding(36, 22, 36, 22)
            setOnClickListener {
                stopService(Intent(this@MainActivity, DunkOverlayService::class.java))
                Toast.makeText(this@MainActivity, "Overlay Stopped", Toast.LENGTH_SHORT).show()
            }
        }

        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 24 }

        root.addView(title)
        root.addView(guide)
        root.addView(overlayBtn, lp)
        root.addView(accBtn, lp)
        root.addView(startBtn, lp)
        root.addView(stopBtn, lp)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun canDraw(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)

    private fun refreshUi() {
        if (canDraw()) {
            overlayBtn.text = "✓ OVERLAY PERMISSION READY"
            overlayBtn.setBackgroundColor(Color.parseColor("#1E293B"))
            overlayBtn.setTextColor(Color.parseColor("#4ADE80"))
        } else {
            overlayBtn.text = "1. GRANT OVERLAY PERMISSION"
            overlayBtn.setBackgroundColor(Color.parseColor("#D97706"))
            overlayBtn.setTextColor(Color.WHITE)
        }
        overlayBtn.setOnClickListener {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }

        if (HoldAccessibilityService.instance != null) {
            accBtn.text = "✓ DUNK FLOW SERVICE READY"
            accBtn.setBackgroundColor(Color.parseColor("#1E293B"))
            accBtn.setTextColor(Color.parseColor("#4ADE80"))
        } else {
            accBtn.text = "2. ENABLE DUNK FLOW SERVICE"
            accBtn.setBackgroundColor(Color.parseColor("#2563EB"))
            accBtn.setTextColor(Color.WHITE)
        }
        accBtn.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        startBtn.setOnClickListener {
            if (!canDraw()) {
                Toast.makeText(this, "Pehle Overlay Permission ON karo", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val svc = Intent(this, DunkOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc) else startService(svc)
            moveTaskToBack(true)
        }
    }
}
