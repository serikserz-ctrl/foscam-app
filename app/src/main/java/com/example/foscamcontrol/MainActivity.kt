package com.example.foscamcontrol

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.AttributeSet
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var etIp: EditText
    private lateinit var etUser: EditText
    private lateinit var etPass: EditText
    private lateinit var btnConnect: Button
    private lateinit var btnAudio: Button
    private lateinit var btnSnapshot: Button
    private lateinit var btnIrOn: Button
    private lateinit var btnIrOff: Button
    private lateinit var imageView: ImageView
    private lateinit var faceOverlay: FaceOverlayView

    private val isStreaming = AtomicBoolean(false)
    private val isAudioPlaying = AtomicBoolean(false)
    private val isDetectingFaces = AtomicBoolean(false)

    private var currentBitmap: Bitmap? = null
    private var lastFaceCheckTime = 0L

    private val networkExecutor = Executors.newCachedThreadPool()

    private val faceDetector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .build()
        FaceDetection.getClient(options)
    }

    companion object {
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etIp = findViewById(R.id.etIp)
        etUser = findViewById(R.id.etUser)
        etPass = findViewById(R.id.etPass)
        btnConnect = findViewById(R.id.btnConnect)
        btnAudio = findViewById(R.id.btnAudio)
        btnSnapshot = findViewById(R.id.btnSnapshot)
        btnIrOn = findViewById(R.id.btnIrOn)
        btnIrOff = findViewById(R.id.btnIrOff)
        imageView = findViewById(R.id.imageView)
        faceOverlay = findViewById(R.id.faceOverlay)

        btnConnect.setOnClickListener {
            if (isStreaming.get()) {
                stopVideoStream()
                stopAudioStream()
                btnConnect.text = "Connect"
            } else {
                startVideoStream()
                btnConnect.text = "Disconnect"
            }
        }

        btnAudio.setOnClickListener {
            if (isAudioPlaying.get()) {
                stopAudioStream()
                btnAudio.text = "Audio Off"
            } else {
                startAudioStream()
                btnAudio.text = "Audio On"
            }
        }

        btnSnapshot.setOnClickListener {
            val bmp = currentBitmap
            if (bmp != null) {
                saveBitmapToGallery(bmp)
            } else {
                Toast.makeText(this, "No video frame available", Toast.LENGTH_SHORT).show()
            }
        }

        btnIrOn.setOnClickListener { sendCameraCommand("decoder_control.cgi?command=95") }
        btnIrOff.setOnClickListener { sendCameraCommand("decoder_control.cgi?command=94") }

        setupPtzButton(R.id.btnUp, 0, 1)
        setupPtzButton(R.id.btnDown, 2, 3)
        setupPtzButton(R.id.btnLeft, 4, 5)
        setupPtzButton(R.id.btnRight, 6, 7)
    }

    private fun setupPtzButton(buttonId: Int, startCmd: Int, stopCmd: Int) {
        findViewById<Button>(buttonId).setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    sendCameraCommand("decoder_control.cgi?command=$startCmd")
                    v.isPressed = true
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    sendCameraCommand("decoder_control.cgi?command=$stopCmd")
                    v.isPressed = false
                    true
                }
                else -> false
            }
        }
    }

    private fun getBaseUrl(): String {
        val raw = etIp.text.toString().trim().removeSuffix("/")
        return if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "http://$raw"
    }

    private fun openAuthenticatedConnection(endpoint: String): HttpURLConnection {
        val baseUrl = getBaseUrl()
        val user = etUser.text.toString().trim()
        val pass = etPass.text.toString().trim()
        val separator = if (endpoint.contains("?")) "&" else "?"
        val fullUrl = "$baseUrl/$endpoint${separator}user=$user&pwd=$pass"

        val conn = URL(fullUrl).openConnection() as HttpURLConnection
        val auth = Base64.encodeToString("$user:$pass".toByteArray(), Base64.NO_WRAP)
        conn.setRequestProperty("Authorization", "Basic $auth")
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        return conn
    }

    private fun sendCameraCommand(endpoint: String) {
        networkExecutor.execute {
            try {
                val conn = openAuthenticatedConnection(endpoint)
                conn.responseCode
                conn.disconnect()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun startVideoStream() {
        isStreaming.set(true)
        networkExecutor.execute {
            var conn: HttpURLConnection? = null
            try {
                conn = openAuthenticatedConnection("videostream.cgi")
                val inputStream = BufferedInputStream(conn.inputStream)
                val frameBuffer = ByteArrayOutputStream()
                var prevByte = 0
                var insideJpeg = false

                while (isStreaming.get()) {
                    val currByte = inputStream.read()
                    if (currByte == -1) break

                    if (!insideJpeg) {
                        if (prevByte == 0xFF && currByte == 0xD8) {
                            insideJpeg = true
                            frameBuffer.reset()
                            frameBuffer.write(0xFF)
                            frameBuffer.write(0xD8)
                        }
                    } else {
                        frameBuffer.write(currByte)
                        if (prevByte == 0xFF && currByte == 0xD9) {
                            insideJpeg = false
                            val jpegBytes = frameBuffer.toByteArray()
                            val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                            if (bitmap != null) {
                                currentBitmap = bitmap
                                detectFacesThrottled(bitmap)
                                runOnUiThread {
                                    imageView.setImageBitmap(bitmap)
                                }
                            }
                        }
                    }
                    prevByte = currByte
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Video error: ${e.message}", Toast.LENGTH_SHORT).show()
                    btnConnect.text = "Connect"
                }
            } finally {
                isStreaming.set(false)
                conn?.disconnect()
            }
        }
    }

    private fun stopVideoStream() {
        isStreaming.set(false)
        faceOverlay.setFaces(emptyList(), 1, 1)
    }

    private fun startAudioStream() {
        isAudioPlaying.set(true)
        networkExecutor.execute {
            var conn: HttpURLConnection? = null
            var audioTrack: AudioTrack? = null
            try {
                val sampleRate = 8000
                val minBufSize = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )

                audioTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
