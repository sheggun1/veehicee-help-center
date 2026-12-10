package com.veehicee.remoteassist

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.view.Gravity

class MainActivity : Activity() {
    private val captureRequest = 4102
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 48, 32, 48)
        }
        val title = TextView(this).apply {
            text = "VEEHICEE REMOTE ASSIST"
            textSize = 22f
            gravity = Gravity.CENTER
        }
        val explanation = TextView(this).apply {
            text = "Your screen is private until you approve sharing. Starting screen capture displays Android's own permission prompt. You can stop sharing from the persistent notification."
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 24)
        }
        status = TextView(this).apply { text = "Not sharing"; gravity = Gravity.CENTER }
        val start = Button(this).apply {
            text = "Start screen sharing"
            setOnClickListener {
                val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(manager.createScreenCaptureIntent(), captureRequest)
            }
        }
        val stop = Button(this).apply {
            text = "Stop sharing"
            setOnClickListener {
                startService(Intent(this@MainActivity, ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_STOP))
                status.text = "Sharing stopped"
            }
        }
        layout.addView(title); layout.addView(explanation); layout.addView(start); layout.addView(stop); layout.addView(status)
        setContentView(layout)
    }

    @Deprecated("Android callback used for MediaProjection user consent")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == captureRequest && resultCode == RESULT_OK && data != null) {
            val service = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
            }
            startForegroundService(service)
            status.text = "Screen capture permission granted. Stream transport is not connected yet."
        } else if (requestCode == captureRequest) status.text = "Screen sharing was not approved."
    }
}
