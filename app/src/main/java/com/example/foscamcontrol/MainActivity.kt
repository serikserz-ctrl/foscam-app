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
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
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

        private val IMA_INDEX_TABLE = intArrayOf(
            -1, -1, -1, -1, 2, 4, 6, 8,
            -1, -1, -1, -1, 2, 4, 6, 8
        )

        private val IMA_STEP_TABLE = intArrayOf(
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17,
            19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
            50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
            130, 143, 157, 173, 190, 209, 230, 253, 279, 307,
            337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
            876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
            2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358,
            5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
            15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
        )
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

    @SuppressLint("ClickableViewAccessibility")
    private fun setupHoldButton(button: Button, startCmd: Int, stopCmd: Int) {
        button.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    sendCameraCommand(startCmd)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    sendCameraCommand(stopCmd)
                    true
                }
                else -> false
            }
        }
    }

    private fun sendCameraCommand(command: Int) {
        val host = etHost.text.toString().trim()
        val user = etUser.text.toString().trim()
        val pass = etPass.text.toString().trim()
        if (host.isEmpty()) return

        thread {
            try {
                val url = URL("http://$host/decoder_control.cgi?command=$command&user=$user&pwd=$pass")
                val conn = url.openConnection() as HttpURLConnection
                conn.connectTimeout = 2000
                conn.readTimeout = 2000
                conn.inputStream.close()
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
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
