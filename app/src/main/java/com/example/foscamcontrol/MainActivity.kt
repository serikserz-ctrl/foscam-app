package com.example.foscamcontrol

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.MotionEvent
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var etHost: EditText
    private lateinit var etUser: EditText
    private lateinit var etPass: EditText
    private lateinit var webView: WebView
    private lateinit var faceOverlay: FaceOverlayView
    private lateinit var btnRecord: Button

    private lateinit var swFaceDetect: SwitchCompat
    private lateinit var swAutoPhoto: SwitchCompat
    private lateinit var swAlarmSound: SwitchCompat
    private lateinit var swAutoRecord: SwitchCompat
    private lateinit var swCameraAudio: SwitchCompat
    private lateinit var swIrLed: SwitchCompat

    @Volatile private var isRecording = false
    @Volatile private var isAudioPlaying = false
    @Volatile private var isFaceDetectEnabled = false
    @Volatile private var isAutoPhotoEnabled = false
    @Volatile private var isAlarmSoundEnabled = false
    @Volatile private var isAutoRecordEnabled = false

    private var lastTriggerTimeMs = 0L

    companion object {
        const val CMD_UP = 0
        const val CMD_UP_STOP = 1
        const val CMD_DOWN = 2
        const val CMD_DOWN_STOP = 3
        const val CMD_LEFT = 4
        const val CMD_LEFT_STOP = 5
        const val CMD_RIGHT = 6
        const val CMD_RIGHT_STOP = 7
        const val CMD_IR_OFF = 94
        const val CMD_IR_ON = 95
    }

    @SuppressLint("ClickableViewAccessibility", "SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etHost = findViewById(R.id.etHost)
        etUser = findViewById(R.id.etUser)
        etPass = findViewById(R.id.etPass)
        webView = findViewById(R.id.webViewStream)
        faceOverlay = findViewById(R.id.faceOverlay)
        btnRecord = findViewById(R.id.btnRecord)

        webView.settings.loadWithOverviewMode = true
        webView.settings.useWideViewPort = true

        findViewById<Button>(R.id.btnScan).setOnClickListener { discoverCamera() }
        findViewById<Button>(R.id.btnConnect).setOnClickListener { startVideoStream() }
        findViewById<Button>(R.id.btnSnapshot).setOnClickListener { takeSnapshot() }
        findViewById<Button>(R.id.btnGallery).setOnClickListener { openSavedMedia() }

        btnRecord.setOnClickListener {
            if (!isRecording) startMp4Recording() else stopMp4Recording()
        }

        setupHoldButton(findViewById(R.id.btnUp), CMD_UP, CMD_UP_STOP)
        setupHoldButton(findViewById(R.id.btnDown), CMD_DOWN, CMD_DOWN_STOP)
        setupHoldButton(findViewById(R.id.btnLeft), CMD_LEFT, CMD_LEFT_STOP)
        setupHoldButton(findViewById(R.id.btnRight), CMD_RIGHT, CMD_RIGHT_STOP)
        findViewById<Button>(R.id.btnStop).setOnClickListener { sendCameraCommand(CMD_UP_STOP) }

        setupFeatureSwitches()
        loadSavedCredentials()
    }

    private fun loadSavedCredentials() {
        val prefs = getSharedPreferences("foscam_prefs", Context.MODE_PRIVATE)
        val savedHost = prefs.getString("cam_host", "")
        val savedUser = prefs.getString("cam_user", "admin")
        val savedPass = prefs.getString("cam_pass", "")

        if (!savedHost.isNullOrEmpty()) {
            etHost.setText(savedHost)
            etUser.setText(savedUser)
            etPass.setText(savedPass)
            startVideoStream()
        }
    }

    private fun saveCredentials() {
        val prefs = getSharedPreferences("foscam_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cam_host", etHost.text.toString().trim())
            .putString("cam_user", etUser.text.toString().trim())
            .putString("cam_pass", etPass.text.toString().trim())
            .apply()
    }

    private fun setupFeatureSwitches() {
        val prefs = getSharedPreferences("foscam_prefs", Context.MODE_PRIVATE)

        swFaceDetect = findViewById(R.id.swFaceDetect)
        swAutoPhoto = findViewById(R.id.swAutoPhoto)
        swAlarmSound = findViewById(R.id.swAlarmSound)
        swAutoRecord = findViewById(R.id.swAutoRecord)
        swCameraAudio = findViewById(R.id.swCameraAudio)
        swIrLed = findViewById(R.id.swIrLed)

        isAutoPhotoEnabled = prefs.getBoolean("auto_photo", false)
        isAlarmSoundEnabled = prefs.getBoolean("alarm_sound", false)
        isAutoRecordEnabled = prefs.getBoolean("auto_record", false)

        swAutoPhoto.isChecked = isAutoPhotoEnabled
        swAlarmSound.isChecked = isAlarmSoundEnabled
        swAutoRecord.isChecked = isAutoRecordEnabled

        swFaceDetect.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                if (!isFaceDetectEnabled) startFaceDetection()
            } else {
                isFaceDetectEnabled = false
                faceOverlay.updateFaces(emptyList(), 640, 480)
            }
        }

        swAutoPhoto.setOnCheckedChangeListener { _, isChecked ->
            isAutoPhotoEnabled = isChecked
            prefs.edit().putBoolean("auto_photo", isChecked).apply()
            if (isChecked && !swFaceDetect.isChecked) swFaceDetect.isChecked = true
        }

        swAlarmSound.setOnCheckedChangeListener { _, isChecked ->
            isAlarmSoundEnabled = isChecked
            prefs.edit().putBoolean("alarm_sound", isChecked).apply()
            if (isChecked && !swFaceDetect.isChecked) swFaceDetect.isChecked = true
        }

        swAutoRecord.setOnCheckedChangeListener { _, isChecked ->
            isAutoRecordEnabled = isChecked
            prefs.edit().putBoolean("auto_record", isChecked).apply()
            if (isChecked && !swFaceDetect.isChecked) swFaceDetect.isChecked = true
        }

        swCameraAudio.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                if (!isAudioPlaying) startAdpcmAudioStream()
            } else {
                stopAudioStream()
            }
        }

        swIrLed.setOnCheckedChangeListener { _, isChecked ->
            sendCameraCommand(if (isChecked) CMD_IR_ON else CMD_IR_OFF)
        }
    }

    private fun discoverCamera() {
        Toast.makeText(this, "Пошук камери...", Toast.LENGTH_SHORT).show()
        thread {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket()
                socket.broadcast = true
                socket.soTimeout = 3000

                val header = byteArrayOf(
                    0x4D, 0x4F, 0x5F, 0x49,
                    0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                    0x04, 0x00, 0x00, 0x00, 0x04, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x01
                )
                socket.send(DatagramPacket(header, header.size, InetAddress.getByName("255.255.255.255"), 10000))

                val buf = ByteArray(512)
                val reply = DatagramPacket(buf, buf.size)
                socket.receive(reply)

                if (reply.length >= 54) {
                    val ip = "${buf[36].toInt() and 0xFF}.${buf[37].toInt() and 0xFF}." +
                             "${buf[38].toInt() and 0xFF}.${buf[39].toInt() and 0xFF}"
                    val port = ((buf[52].toInt() and 0xFF) shl 8) or (buf[53].toInt() and 0xFF)
                    runOnUiThread {
                        etHost.setText("$ip:$port")
                        saveCredentials()
                        Toast.makeText(this, "Знайдено: $ip:$port", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Камеру не знайдено", Toast.LENGTH_SHORT).show()
                }
            } finally {
                socket?.close()
            }
        }
    }

    private fun startVideoStream() {
        val host = etHost.text.toString().trim()
        val user = etUser.text.toString().trim()
        val pass = etPass.text.toString().trim()
        if (host.isEmpty()) return

        saveCredentials()

        val streamUrl = "http://$host/videostream.cgi?user=$user&pwd=$pass"
        val html = "<html><body style='margin:0;padding:0;background:#000;display:flex;justify-content:center;align-items:center;height:100%;'>" +
                   "<img src='$streamUrl' style='width:100%;height:auto;' />" +
                   "</body></html>"
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }

    private fun takeSnapshot() {
        val host = etHost.text.toString().trim()
