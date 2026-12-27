package com.hudzaifah.livekaraokemic

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private val requestCode = 71
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(28, 48, 28, 28)
        }
        root.addView(TextView(this).apply { text = "LIVE KARAOKE MIC"; textSize = 25f })
        root.addView(TextView(this).apply {
            text = "Phone microphone → Bluetooth speaker"
            textSize = 15f
            setPadding(0, 12, 0, 28)
        })
        status = TextView(this).apply {
            text = "Ready. Connect your Bluetooth speaker first."
            textSize = 16f
            setPadding(0, 12, 0, 24)
        }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "START MICROPHONE"
            setOnClickListener { requestAndStart() }
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(Button(this).apply {
            text = "STOP"
            setOnClickListener {
                stopService(Intent(this@MainActivity, MicService::class.java))
                status.text = "Microphone stopped."
            }
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(this).apply {
            text = "MIC GAIN"
            setPadding(0, 28, 0, 4)
        })
        val gainLabel = TextView(this).apply { text = "100%" }
        root.addView(gainLabel)
        root.addView(SeekBar(this).apply {
            max = 150
            progress = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                    gainLabel.text = "$value%"
                    if (fromUser) sendGain(value)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        })
        root.addView(TextView(this).apply {
            text = "After starting, the microphone runs in the foreground service. Audio delay depends mainly on your Bluetooth speaker."
            textSize = 13f
            setPadding(0, 28, 0, 0)
        })
        setContentView(root)
    }
    private fun requestAndStart() {
        val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 31) permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), requestCode) else startMic()
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == this.requestCode && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) startMic()
        else status.text = "Microphone permission is required."
    }
    private fun startMic() {
        val intent = Intent(this, MicService::class.java).setAction(MicService.ACTION_START)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        status.text = "Microphone starting. Check that your Bluetooth speaker is selected for media audio."
    }
    private fun sendGain(value: Int) {
        val intent = Intent(this, MicService::class.java).setAction(MicService.ACTION_GAIN).putExtra(MicService.EXTRA_GAIN, value)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
    }
}
