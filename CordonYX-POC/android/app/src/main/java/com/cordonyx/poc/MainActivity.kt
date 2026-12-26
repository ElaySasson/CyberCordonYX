package com.cordonyx.poc

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.security.SecureRandom

/** Start screen for both phones: share (phone A) or watch (phone B). */
class MainActivity : ComponentActivity() {
    private lateinit var serverInput: EditText
    private lateinit var codeInput: EditText
    private lateinit var shareStatus: TextView
    private lateinit var logView: TextView
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private lateinit var controlSwitch: Switch

    // Android's own "share your screen?" dialog.
    private val consentLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val consent = result.data
            if (result.resultCode == Activity.RESULT_OK && consent != null) {
                val code = "%06d".format(java.util.Locale.US, SecureRandom().nextInt(1_000_000))
                startForegroundService(
                    ScreenShareService.startIntent(this, consent, server(), code)
                )
            } else {
                ShareState.log("Owner did not approve the capture")
                toast(R.string.consent_denied)
            }
        }

    // Sharing also works when notifications are refused, so go on in both cases.
    private val notificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { askForConsent() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        serverInput = findViewById(R.id.serverInput)
        codeInput = findViewById(R.id.codeInput)
        shareStatus = findViewById(R.id.shareStatus)
        logView = findViewById(R.id.logView)
        startButton = findViewById(R.id.startButton)
        stopButton = findViewById(R.id.stopButton)
        controlSwitch = findViewById(R.id.controlSwitch)

        serverInput.setText(getPreferences(MODE_PRIVATE).getString("server", ""))
        startButton.setOnClickListener { onStartClicked() }
        controlSwitch.setOnClickListener { onControlSwitched(controlSwitch.isChecked) }
        stopButton.setOnClickListener { stopService(Intent(this, ScreenShareService::class.java)) }
        findViewById<Button>(R.id.watchButton).setOnClickListener { onWatchClicked() }
    }

    override fun onStart() {
        super.onStart()
        ShareState.onChange = ::render
        render()
    }

    override fun onStop() {
        ShareState.onChange = null
        super.onStop()
    }

    private fun render() {
        val code = ShareState.code
        shareStatus.text =
            if (code == null) getString(R.string.not_sharing) else getString(R.string.sharing_code, code)
        startButton.isEnabled = code == null
        stopButton.isEnabled = code != null
        controlSwitch.isEnabled = code != null // can only be allowed during a session
        controlSwitch.isChecked = ShareState.controlAllowed
        logView.text = ShareState.logText()
    }

    private fun onStartClicked() {
        if (!saveServer()) return
        if (!Settings.canDrawOverlays(this)) {
            toast(R.string.need_overlay)
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        val needsNotificationPermission = Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsNotificationPermission) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            askForConsent()
        }
    }

    private fun onControlSwitched(on: Boolean) {
        if (on && RemoteControlService.instance == null) {
            controlSwitch.isChecked = false
            toast(R.string.need_accessibility)
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        ShareState.setControlAllowed(on)
    }

    private fun askForConsent() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            // Whole screen only. With "a single app" the square would be in the wrong place.
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        consentLauncher.launch(intent)
    }

    private fun onWatchClicked() {
        if (!saveServer()) return
        val code = codeInput.text.toString()
        if (code.length != 6) {
            toast(R.string.need_code)
            return
        }
        startActivity(ViewerActivity.intent(this, server(), code))
    }

    private fun server() = serverInput.text.toString().trim()

    private fun saveServer(): Boolean {
        if (server().isEmpty()) {
            toast(R.string.need_server)
            return false
        }
        getPreferences(MODE_PRIVATE).edit().putString("server", server()).apply()
        return true
    }

    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
