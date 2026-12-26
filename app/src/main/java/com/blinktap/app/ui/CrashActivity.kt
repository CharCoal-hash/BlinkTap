package com.blinktap.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.blinktap.app.R

/**
 * Fallback diagnostic screen shown if BlinkTap encounters an unexpected crash,
 * letting the user copy the exact error details without needing adb logcat.
 */
class CrashActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val trace = intent.getStringExtra(EXTRA_STACK_TRACE)
            ?: getSharedPreferences("blinktap_crash", MODE_PRIVATE)
                .getString("last_crash", "No stack trace captured.")
            ?: "No stack trace captured."

        val report = buildString {
            appendLine("BlinkTap Crash Report")
            appendLine("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine()
            append(trace)
        }

        val pad = (18 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@CrashActivity, R.color.bg_root))
            setPadding(pad, pad * 2, pad, pad)
        }

        val title = TextView(this).apply {
            text = "BlinkTap hit an error"
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@CrashActivity, R.color.accent_red))
        }
        root.addView(title)

        val subtitle = TextView(this).apply {
            text = "Tap Copy Error below and share it so this can be fixed right away."
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@CrashActivity, R.color.text_secondary))
            setPadding(0, pad / 3, 0, pad)
        }
        root.addView(subtitle)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@CrashActivity, R.color.bg_surface))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val traceView = TextView(this).apply {
            text = report
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(ContextCompat.getColor(this@CrashActivity, R.color.text_primary))
            setPadding(pad / 2, pad / 2, pad / 2, pad / 2)
            setTextIsSelectable(true)
        }
        scroll.addView(traceView)
        root.addView(scroll)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, pad, 0, 0)
        }

        val copyBtn = Button(this).apply {
            text = "Copy Error"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("BlinkTap Crash Report", report))
                Toast.makeText(this@CrashActivity, "Error report copied", Toast.LENGTH_SHORT).show()
            }
        }
        val restartBtn = Button(this).apply {
            text = "Restart"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                val intent = Intent(this@CrashActivity, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
                startActivity(intent)
                finish()
            }
        }
        btnRow.addView(copyBtn)
        btnRow.addView(restartBtn)
        root.addView(btnRow)

        setContentView(root)
    }

    companion object {
        const val EXTRA_STACK_TRACE = "extra_stack_trace"
    }
}
