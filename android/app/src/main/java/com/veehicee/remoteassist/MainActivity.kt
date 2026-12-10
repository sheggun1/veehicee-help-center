package com.veehicee.remoteassist

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val captureRequest = 4102
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var codeInput: EditText
    private lateinit var inputOptIn: CheckBox
    private var sessionId = ""
    private var sessionToken = ""
    private var iceServers = "[]"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 40, 28, 40)
        }
        val title = TextView(this).apply {
            text = "VEEHICEE REMOTE ASSIST"
            textSize = 22f
            gravity = Gravity.CENTER
        }
        val explanation = TextView(this).apply {
            text = "Enter the six-character code from your support person. You will review Android's screen-sharing permission before anything is shared. You can stop at any time."
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, 22, 0, 18)
        }
        codeInput = EditText(this).apply {
            hint = "SUPPORT CODE"
            textSize = 20f
            gravity = Gravity.CENTER
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.AllCaps(), android.text.InputFilter.LengthFilter(6))
        }
        status = TextView(this).apply {
            text = "Not connected"
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 16)
        }
        inputOptIn = CheckBox(this).apply {
            text = "Allow remote taps and swipes for this session (optional)"
            isEnabled = false
            setOnCheckedChangeListener { _, checked ->
                if (checked && !RemoteInputAccessibilityService.isAvailable()) {
                    isChecked = false
                    status.text = "First enable Veehicee Remote Assist in Android Accessibility Settings."
                } else if (sessionId.isNotBlank()) {
                    getSharedPreferences(RemoteInputAccessibilityService.PREFS, MODE_PRIVATE).edit()
                        .putBoolean(RemoteInputAccessibilityService.KEY_ENABLED, checked)
                        .putString(RemoteInputAccessibilityService.KEY_SESSION, if (checked) sessionId else "")
                        .apply()
                }
            }
        }
        val accessibility = Button(this).apply {
            text = "Set up Android Accessibility permission"
            setOnClickListener { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val join = Button(this).apply {
            text = "Join and share my screen"
            setOnClickListener { joinSession() }
        }
        val stop = Button(this).apply {
            text = "Stop sharing"
            setOnClickListener {
                startService(Intent(this@MainActivity, ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_STOP))
                val endingSessionId = sessionId
                val endingToken = sessionToken
                if (endingSessionId.isNotBlank() && endingToken.isNotBlank()) executor.execute {
                    try { apiPost(JSONObject().put("action", "endSession").put("sessionId", endingSessionId).put("sessionToken", endingToken)) } catch (_: Exception) {}
                }
                RemoteInputAccessibilityService.disableForSession(this@MainActivity)
                inputOptIn.isChecked = false; inputOptIn.isEnabled = false
                sessionId = ""; sessionToken = ""; iceServers = "[]"
                status.text = "Sharing stopped"
            }
        }
        layout.addView(title); layout.addView(explanation); layout.addView(codeInput)
        layout.addView(join); layout.addView(accessibility); layout.addView(inputOptIn); layout.addView(stop); layout.addView(status)
        setContentView(layout)
    }

    private fun joinSession() {
        val code = codeInput.text.toString().trim().uppercase()
        if (!Regex("^[A-HJ-NP-Z2-9]{6}$").matches(code)) {
            status.text = "Enter a valid six-character code."
            return
        }
        status.text = "Verifying session…"
        executor.execute {
            try {
                val response = apiPost(JSONObject().put("action", "joinSession").put("code", code).put("label", "Veehicee Android device"))
                sessionId = response.getString("sessionId")
                sessionToken = response.getString("sessionToken")
                iceServers = response.optJSONArray("iceServers")?.toString() ?: "[]"
                RemoteInputAccessibilityService.disableForSession(this@MainActivity)
                runOnUiThread {
                    inputOptIn.isChecked = false
                    inputOptIn.isEnabled = true
                    status.text = "Session verified. Approve Android's screen-sharing prompt to continue."
                    val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    startActivityForResult(manager.createScreenCaptureIntent(), captureRequest)
                }
            } catch (error: Exception) {
                runOnUiThread { status.text = "Could not join: ${error.message ?: "Please try again."}" }
            }
        }
    }

    private fun apiPost(body: JSONObject): JSONObject {
        var target = URL(API_URL)
        val payload = body.toString().toByteArray(Charsets.UTF_8)
        for (attempt in 0..3) {
            val connection = target.openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "text/plain;charset=utf-8")
            try {
                connection.outputStream.use { it.write(payload) }
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location") ?: throw IllegalStateException("API redirect did not include a destination.")
                    target = URL(target, location)
                    continue
                }
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val result = JSONObject(stream.bufferedReader().use { it.readText() })
                if (!result.optBoolean("ok")) throw IllegalStateException(result.optString("error", "API request failed"))
                return result
            } finally { connection.disconnect() }
        }
        throw IllegalStateException("The Apps Script API redirected too many times.")
    }

    @Deprecated("Android callback used for MediaProjection user consent")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == captureRequest && resultCode == RESULT_OK && data != null && sessionId.isNotBlank() && sessionToken.isNotBlank()) {
            val service = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
                putExtra(ScreenCaptureService.EXTRA_SESSION_ID, sessionId)
                putExtra(ScreenCaptureService.EXTRA_SESSION_TOKEN, sessionToken)
                putExtra(ScreenCaptureService.EXTRA_ICE_SERVERS, iceServers)
            }
            startForegroundService(service)
            status.text = "Sharing screen with the support person. Use Stop Sharing to end."
        } else if (requestCode == captureRequest) {
            status.text = "Screen sharing was not approved. Session credentials cleared."
            val endingSessionId = sessionId
            val endingToken = sessionToken
            if (endingSessionId.isNotBlank() && endingToken.isNotBlank()) executor.execute {
                try { apiPost(JSONObject().put("action","endSession").put("sessionId",endingSessionId).put("sessionToken",endingToken)) } catch (_: Exception) {}
            }
            RemoteInputAccessibilityService.disableForSession(this)
            inputOptIn.isChecked = false; inputOptIn.isEnabled = false
            sessionId = ""; sessionToken = ""; iceServers = "[]"
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val API_URL = "https://script.google.com/macros/s/AKfycbw02dwQqGoFiIZeB_2-M9IePZvJdRDvJ9y6fVaz_znmUqvhxCLfgEboA_4xdzzJxzPSxQ/exec"
    }
}
