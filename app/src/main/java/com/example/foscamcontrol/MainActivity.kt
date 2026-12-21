package com.example.foscamviewer // <-- Замініть на ваш package, якщо відрізняється

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var etIp: EditText
    private lateinit var etPort: EditText
    private lateinit var etUser: EditText
    private lateinit var etPass: EditText
    private lateinit var btnConnect: Button
    private lateinit var btnAudio: Button
    private lateinit var btnSnapshot: Button
    private lateinit var btnIrOn: Button
    private lateinit var btnIrOff: Button
    private lateinit var tvStatus: TextView
    private lateinit var ivVideo: ImageView
    private lateinit var faceOverlay: FaceOverlayView

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var videoJob: Job? = null
    private var audioJob: Job? = null
    private var audioTrack: AudioTrack? = null

    @Volatile
    private var isVideoPlaying = false

    @Volatile
    private var isAudioPlaying = false

    @Volatile
    private var isAnalyzingFace = false

    private var currentBitmap: Bitmap? = null
    private var lastFaceCheckTime = 0L

    private val faceDetector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .enableTracking()
            .build()
        FaceDetection.getClient(options)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        loadSavedSettings()
        setupListeners()
    }

    private fun initViews() {
        etIp = findViewById(R.id.etIp)
        etPort = findViewById(R.id.etPort)
        etUser = findViewById(R.id.etUser)
        etPass = findViewById(R.id.etPass)
        btnConnect = findViewById(R.id.btnConnect)
        btnAudio = findViewById(R.id.btnAudio)
        btnSnapshot = findViewById(R.id.btnSnapshot)
        btnIrOn = findViewById(R.id.btnIrOn)
        btnIrOff = findViewById(R.id.btnIrOff)
        tvStatus = findViewById(R.id.tvStatus)
        ivVideo = findViewById(R.id.ivVideo)
        faceOverlay = findViewById(R.id.faceOverlay)
    }

    private fun loadSavedSettings() {
        val prefs = getSharedPreferences("foscam_cfg", Context.MODE_PRIVATE)
        etIp.setText(prefs.getString("ip", "192.168.1.100"))
        etPort.setText(prefs.getString("port", "80"))
        etUser.setText(prefs.getString("user", "admin"))
        etPass.setText(prefs.getString("pass", ""))
    }

    private fun saveSettings() {
        getSharedPreferences("foscam_cfg", Context.MODE_PRIVATE).edit()
            .putString("ip", etIp.text.toString().trim())
            .putString("port", etPort.text.toString().trim())
            .putString("user", etUser.text.toString().trim())
            .putString("pass", etPass.text.toString())
            .apply()
    }

    private fun getBaseUrl(): String {
        val ip = etIp.text.toString().trim()
        val port = etPort.text.toString().trim().ifEmpty { "80" }
        return "http://$ip:$port"
    }

    private fun getAuthParams(): String {
        val user = etUser.text.toString().trim()
        val pass = etPass.text.toString()
        return "user=$user&pwd=$pass"
    }

    private fun setupListeners() {
        btnConnect.setOnClickListener {
            if (isVideoPlaying) {
                stopVideoStream()
                stopAudioStream()
                btnConnect.text = "Підключити"
                tvStatus.text = "Відключено"
            } else {
                saveSettings()
                startVideoStream()
                btnConnect.text = "Зупинити"
            }
        }

        btnAudio.setOnClickListener {
            if (isAudioPlaying) {
                stopAudioStream()
                btnAudio.text = "Звук: ВИМК"
            } else {
                startAudioStream()
                btnAudio.text = "Звук: УВІМК"
            }
        }

        btnSnapshot.setOnClickListener {
            currentBitmap?.let { saveBitmapToGallery(it) }
                ?: Toast.makeText(this, "Немає активного кадру", Toast.LENGTH_SHORT).show()
        }

        btnIrOn.setOnClickListener { sendPtzCommand(95) }
        btnIrOff.setOnClickListener { sendPtzCommand(94) }

        setupPtzButton(R.id.btnUp, 0, 1)
        setupPtzButton(R.id.btnDown, 2, 3)
        setupPtzButton(R.id.btnLeft, 4, 5)
        setupPtzButton(R.id.btnRight, 6, 7)
        findViewById<Button>(R.id.btnCenter).setOnClickListener { sendPtzCommand(25) }
    }

    private fun setupPtzButton(buttonId: Int, startCmd: Int, stopCmd: Int) {
        findViewById<Button>(buttonId).setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    sendPtzCommand(startCmd)
                    v.isPressed = true
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    sendPtzCommand(stopCmd)
                    v.isPressed = false
                    true
                }
                else -> false
            }
        }
    }

    private fun sendPtzCommand(command: Int) {
        val urlStr = "${getBaseUrl()}/decoder_control.cgi?command=$command&${getAuthParams()}"
        scope.launch(Dispatchers.IO) {
            try {
                val conn = URL(urlStr).openConnection() as HttpURLConnection
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                conn.responseCode
                conn.disconnect()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // --- ВІДЕОПОТІК MJPEG ---
    private fun startVideoStream() {
        if (isVideoPlaying) return
        isVideoPlaying = true
        tvStatus.text = "Підключення до відео..."

        val streamUrl = "${getBaseUrl()}/videostream.cgi?${getAuthParams()}"

        videoJob = scope.launch(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                conn = URL(streamUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                val inputStream = conn.inputStream

                withContext(Dispatchers.Main) {
                    tvStatus.text = "Онлайн"
                }

                val frameBuffer = ByteArrayOutputStream()
                val readBuf = ByteArray(4096)
                var prevByte = -1
                var inJpeg = false

                while (isActive && isVideoPlaying) {
                    val bytesRead = inputStream.read(readBuf)
                    if (bytesRead <= 0) break

                    for (i in 0 until bytesRead) {
                        val currByte = readBuf[i].toInt() and 0xFF

                        if (!inJpeg) {
                            if (prevByte == 0xFF && currByte == 0xD8) {
                                inJpeg = true
                                frameBuffer.reset()
                                frameBuffer.write(0xFF)
                                frameBuffer.write(0xD8)
                            }
                        } else {
                            frameBuffer.write(currByte)
                            if (prevByte == 0xFF && currByte == 0xD9) {
                                inJpeg = false
                                val jpegBytes = frameBuffer.toByteArray()
                                val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                                if (bitmap != null) {
                                    currentBitmap = bitmap
                                    withContext(Dispatchers.Main) {
                                        ivVideo.setImageBitmap(bitmap)
                                    }
                                    detectFacesThrottled(bitmap)
                                }
                            }
                        }
                        prevByte = currByte
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    tvStatus.text = "Помилка відео: ${e.localizedMessage}"
                    btnConnect.text = "Підключити"
                }
            } finally {
                isVideoPlaying = false
                conn?.disconnect()
            }
        }
    }

    private fun stopVideoStream() {
        isVideoPlaying = false
        videoJob?.cancel()
        faceOverlay.clear()
    }

    // --- РОЗПІЗНАВАННЯ ОБЛИЧ (ML KIT) ---
    private fun detectFacesThrottled(bitmap: Bitmap) {
        val now = System.currentTimeMillis()
        if (isAnalyzingFace || now - lastFaceCheckTime < 300) return
        lastFaceCheckTime = now
        isAnalyzingFace = true

        val image = InputImage.fromBitmap(bitmap, 0)
        faceDetector.process(image)
            .addOnSuccessListener { faces ->
                faceOverlay.updateFaces(faces, bitmap.width, bitmap.height)
