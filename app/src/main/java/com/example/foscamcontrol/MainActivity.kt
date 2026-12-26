package com.example.foscamcontrol

import android.content.ContentValues
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PointF
import android.graphics.Rect
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.FaceDetector
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var etIp: EditText
    private lateinit var etPort: EditText
    private lateinit var etUser: EditText
    private lateinit var etPass: EditText
    private lateinit var tvStatus: TextView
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

        // Вмикаємо справжній повноекранний режим у горизонтальній орієнтації
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            WindowCompat.getInsetsController(window, window.decorView)?.apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }

        etIp = findViewById(R.id.etIp)
        etPort = findViewById(R.id.etPort)
        etUser = findViewById(R.id.etUser)
        etPass = findViewById(R.id.etPass)
        tvStatus = findViewById(R.id.tvStatus)
        btnConnect = findViewById(R.id.btnConnect)
        btnAudio = findViewById(R.id.btnAudio)
        btnSnapshot = findViewById(R.id.btnSnapshot)
        btnIrOn = findViewById(R.id.btnIrOn)
        btnIrOff = findViewById(R.id.btnIrOff)
        imageView = findViewById(R.id.ivVideo)
        faceOverlay = findViewById(R.id.faceOverlay)

        // Поворот екрану подвійним натисканням на відео
        imageView.setOnClickListener {
            requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT) {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }

        btnConnect.setOnClickListener {
            if (isStreaming.get()) {
                stopVideoStream()
                stopAudioStream()
                btnConnect.text = "СТАРТ"
                tvStatus.text = "● Відключено"
            } else {
                startVideoStream()
                btnConnect.text = "СТОП"
                tvStatus.text = "● Підключення..."
            }
        }

        btnAudio.setOnClickListener {
            if (isAudioPlaying.get()) {
                stopAudioStream()
                btnAudio.text = "🔇 Звук"
            } else {
                startAudioStream()
                btnAudio.text = "🔊 Звук"
            }
        }

        btnSnapshot.setOnClickListener {
            val bmp = currentBitmap
            if (bmp != null) {
                saveBitmapToGallery(bmp)
            } else {
                Toast.makeText(this, "Немає кадру для збереження", Toast.LENGTH_SHORT).show()
            }
        }

        btnIrOn.setOnClickListener { sendCameraCommand("decoder_control.cgi?command=95") }
        btnIrOff.setOnClickListener { sendCameraCommand("decoder_control.cgi?command=94") }

        setupPtzButton(R.id.btnUp, 0, 1)
        setupPtzButton(R.id.btnDown, 2, 3)
        setupPtzButton(R.id.btnLeft, 4, 5)
        setupPtzButton(R.id.btnRight, 6, 7)

        findViewById<Button>(R.id.btnCenter)?.setOnClickListener {
            sendCameraCommand("decoder_control.cgi?command=25")
        }
    }

    private fun setupPtzButton(buttonId: Int, startCmd: Int, stopCmd: Int) {
        val btn = findViewById<Button>(buttonId) ?: return
        btn.isFocusable = true
        btn.isFocusableInTouchMode = false

        btn.setOnTouchListener { v, event ->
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

        btn.setOnKeyListener { v, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                keyCode == KeyEvent.KEYCODE_ENTER
            ) {
                when (event.action) {
                    KeyEvent.ACTION_DOWN -> {
                        if (event.repeatCount == 0) {
                            sendCameraCommand("decoder_control.cgi?command=$startCmd")
                            v.isPressed = true
                        }
                        true
                    }
                    KeyEvent.ACTION_UP -> {
                        sendCameraCommand("decoder_control.cgi?command=$stopCmd")
                        v.isPressed = false
                        true
                    }
                    else -> false
                }
            } else {
                false
            }
        }
    }

    private fun getBaseUrl(): String {
        val raw = etIp.text.toString().trim().removeSuffix("/")
        val port = etPort.text.toString().trim()
        val withProtocol = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "http://$raw"
        return if (port.isNotEmpty() && !raw.contains(":")) "$withProtocol:$port" else withProtocol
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
            var connectedNotified = false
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
                                    if (!connectedNotified) {
                                        connectedNotified = true
                                        tvStatus.text = "● Онлайн (натисніть на відео для повороту)"
                                    }
                                    imageView.setImageBitmap(bitmap)
                                }
                            }
                        }
                    }
                    prevByte = currByte
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Помилка відео: ${e.message}", Toast.LENGTH_SHORT).show()
                    btnConnect.text = "СТАРТ"
                    tvStatus.text = "● Помилка підключення"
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
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()

                val audioFormat = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()

                audioTrack = AudioTrack.Builder()
                    .setAudioAttributes(audioAttributes)
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(minBufSize.coerceAtLeast(2048))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                audioTrack.play()

                conn = openAuthenticatedConnection("audiostream.cgi")
                val input = BufferedInputStream(conn.inputStream)

                val header = ByteArray(4)
                val adpcmBuf = ByteArray(160)
                val pcmOut = ShortArray(320)

                while (isAudioPlaying.get()) {
                    if (!readExact(input, header, 4)) break
                    val magic = String(header, Charsets.US_ASCII)
                    if (magic == "MO_V") {
                        val lenBytes = ByteArray(19)
                        if (!readExact(input, lenBytes, 19)) break
                        val payloadLen =
                            (lenBytes[11].toInt() and 0xFF) or
                            ((lenBytes[12].toInt() and 0xFF) shl 8) or
                            ((lenBytes[13].toInt() and 0xFF) shl 16) or
                            ((lenBytes[14].toInt() and 0xFF) shl 24)

                        if (payloadLen in 1..4096) {
                            val data = ByteArray(payloadLen)
                            if (!readExact(input, data, payloadLen)) break
                            if (payloadLen >= 168) {
                                val predictor = (data[8].toInt() and 0xFF) or (data[9].toInt() shl 8)
                                val stepIndex = (data[10].toInt() and 0xFF).coerceIn(0, 88)
                                val adpcmLen = (payloadLen - 12).coerceAtMost(160)
                                System.arraycopy(data, 12, adpcmBuf, 0, adpcmLen)
                                decodeImaAdpcm(adpcmBuf, adpcmLen, predictor, stepIndex, pcmOut)
                                audioTrack.write(pcmOut, 0, adpcmLen * 2)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Помилка аудіо: ${e.message}", Toast.LENGTH_SHORT).show()
                    btnAudio.text = "🔇 Звук"
                }
            } finally {
                isAudioPlaying.set(false)
                try {
                    audioTrack?.stop()
                    audioTrack?.release()
                } catch (_: Exception) {
                }
                conn?.disconnect()
            }
        }
    }

    private fun stopAudioStream() {
        isAudioPlaying.set(false)
    }

    private fun readExact(input: InputStream, buffer: ByteArray, length: Int): Boolean {
        var offset = 0
        while (offset < length) {
            val read = input.read(buffer, offset, length - offset)
            if (read == -1) return false
            offset += read
        }
        return true
    }

    private fun decodeImaAdpcm(
        adpcmData: ByteArray,
        length: Int,
        initialPredictor: Int,
        initialIndex: Int,
        pcmOut: ShortArray
    ) {
        var predictor = initialPredictor
        var stepIndex = initialIndex.coerceIn(0, 88)
        var outPos = 0

        for (i in 0 until length) {
            val byteVal = adpcmData[i].toInt() and 0xFF
            for (nibbleShift in intArrayOf(0, 4)) {
                val nibble = (byteVal shr nibbleShift) and 0x0F
                val step = IMA_STEP_TABLE[stepIndex]

                var diff = step shr 3
                if ((nibble and 1) != 0) diff += step shr 2
                if ((nibble and 2) != 0) diff += step shr 1
                if ((nibble and 4) != 0) diff += step

                predictor = if ((nibble and 8) != 0) predictor - diff else predictor + diff
                predictor = predictor.coerceIn(-32768, 32767)

                stepIndex = (stepIndex + IMA_INDEX_TABLE[nibble]).coerceIn(0, 88)
                pcmOut[outPos++] = predictor.toShort()
            }
        }
    }

    private fun detectFacesThrottled(bitmap: Bitmap) {
        val now = System.currentTimeMillis()
        if (now - lastFaceCheckTime < 250 || !isDetectingFaces.compareAndSet(false, true)) return
        lastFaceCheckTime = now

        networkExecutor.execute {
            try {
                val w = if (bitmap.width % 2 == 0) bitmap.width else bitmap.width - 1
                val h = bitmap.height
                if (w <= 0 || h <= 0) return@execute

                val scaled = if (w == bitmap.width) bitmap else Bitmap.createScaledBitmap(bitmap, w, h, false)
                val rgb565 = scaled.copy(Bitmap.Config.RGB_565, false)

                val maxFaces = 5
                val detector = FaceDetector(w, h, maxFaces)
                val foundFaces = arrayOfNulls<FaceDetector.Face>(maxFaces)
                val count = detector.findFaces(rgb565, foundFaces)

                val boxes = ArrayList<Rect>(count)
                val midPoint = PointF()
                for (i in 0 until count) {
                    val f = foundFaces[i] ?: continue
                    f.getMidPoint(midPoint)
                    val eyeDist = f.eyesDistance()
                    val left = (midPoint.x - eyeDist * 1.3f).toInt()
                    val top = (midPoint.y - eyeDist * 1.4f).toInt()
                    val right = (midPoint.x + eyeDist * 1.3f).toInt()
                    val bottom = (midPoint.y + eyeDist * 1.8f).toInt()
                    boxes.add(Rect(left, top, right, bottom))
                }
                faceOverlay.setFaces(boxes, w, h)
            } catch (_: Exception) {
            } finally {
                isDetectingFaces.set(false)
            }
        }
    }

    private fun saveBitmapToGallery(bitmap: Bitmap) {
        val filename = "Foscam_${System.currentTimeMillis()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Foscam")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
            }
            Toast.makeText(this, "Фото збережено в Pictures/Foscam", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Помилка збереження фото", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopVideoStream()
        stopAudioStream()
        networkExecutor.shutdownNow()
    }
}
