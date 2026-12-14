package info.cemu.cemu.extras

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ToggleButton
import info.cemu.cemu.nativeinterface.NativeInput.VPADButton
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.sqrt

class WirelessPadClientActivity : Activity(), SensorEventListener {
    private val outgoing = LinkedBlockingQueue<(DataOutputStream) -> Unit>()
    private lateinit var status: TextView
    private lateinit var address: String

    @Volatile
    private var isRunning = false

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var isMicOn = false
    private var isMotionOn = false
    private var gyro = FloatArray(3)
    private var accel = FloatArray(3)
    private var hasGyro = false
    private var hasAccel = false
    private var connectionThread: Thread? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        address = intent.getStringExtra(EXTRA_ADDRESS) ?: return finish()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val video = object : SurfaceView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                var width = MeasureSpec.getSize(widthMeasureSpec)
                var height = MeasureSpec.getSize(heightMeasureSpec)
                if (width * 9 > height * 16) width = height * 16 / 9 else height = width * 9 / 16
                setMeasuredDimension(width, height)
            }
        }
        video.setOnTouchListener { view, event ->
            val action = when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> PadProtocol.TOUCH_DOWN
                MotionEvent.ACTION_MOVE -> PadProtocol.TOUCH_MOVE
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> PadProtocol.TOUCH_UP
                else -> return@setOnTouchListener true
            }
            val x = event.x / view.width
            val y = event.y / view.height
            enqueue {
                it.writeByte(PadProtocol.TOUCH)
                it.writeByte(action)
                it.writeFloat(x)
                it.writeFloat(y)
            }
            true
        }
        video.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = startConnection(holder.surface)
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
            override fun surfaceDestroyed(holder: SurfaceHolder) = stopConnection()
        })
        root.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))

        val controls = PadControls(this, ::sendButton) { id, value ->
            enqueue {
                it.writeByte(PadProtocol.AXIS)
                it.writeInt(id)
                it.writeFloat(value)
            }
        }
        controls.visibility = View.GONE
        root.addView(controls, FrameLayout.LayoutParams(-1, -1))

        status = TextView(this).apply { setTextColor(Color.WHITE) }
        root.addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        val bar = LinearLayout(this)
        bar.addView(toggle("Controls") { controls.visibility = if (it) View.VISIBLE else View.GONE })
        bar.addView(toggle("Motion", ::setMotion))
        bar.addView(toggle("Mic", ::setMic))
        root.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        setContentView(root)
        window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
    }

    private fun toggle(label: String, onChange: (Boolean) -> Unit) = ToggleButton(this).apply {
        text = label
        textOn = "$label ✓"
        textOff = label
        alpha = 0.7f
        setOnCheckedChangeListener { _, checked -> onChange(checked) }
    }

    private fun enqueue(message: (DataOutputStream) -> Unit) {
        if (socket != null && outgoing.size < 256) outgoing.add(message)
    }

    private fun sendButton(id: Int, pressed: Boolean) = enqueue {
        it.writeByte(PadProtocol.BUTTON)
        it.writeInt(id)
        it.writeBoolean(pressed)
    }

    private fun showStatus(text: String) = runOnUiThread {
        status.text = text
        status.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun startConnection(surface: Surface) {
        isRunning = true
        connectionThread = thread(name = "PadClient") {
            while (isRunning) {
                showStatus("Connecting to $address…")
                runCatching { connect(surface) }
                socket = null
                outgoing.clear()
                if (isRunning) Thread.sleep(1000)
            }
        }
    }

    private fun stopConnection() {
        isRunning = false
        runCatching { socket?.close() }
        connectionThread?.join(2000)
    }

    private fun connect(surface: Surface) {
        Socket().use { connection ->
            connection.connect(InetSocketAddress(address, PadProtocol.PORT), 3000)
            connection.tcpNoDelay = true
            val output = DataOutputStream(connection.getOutputStream().buffered())
            output.writeInt(PadProtocol.MAGIC)
            output.flush()
            socket = connection
            showStatus("Connected. Start a game on the other device.")

            val sender = thread(name = "PadInput") {
                runCatching {
                    while (!connection.isClosed) {
                        val message = outgoing.poll(500, TimeUnit.MILLISECONDS)
                        if (message != null) message(output) else output.writeByte(PadProtocol.PING)
                        output.flush()
                    }
                }.onFailure { runCatching { connection.close() } }
            }
            try {
                receive(connection, surface)
            } finally {
                runCatching { connection.close() }
                sender.join(1000)
            }
        }
    }

    private fun receive(connection: Socket, surface: Surface) {
        val input = DataInputStream(connection.getInputStream().buffered())
        val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, PadProtocol.WIDTH, PadProtocol.HEIGHT)
        format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        var isDecoding = true
        var renderer: Thread? = null
        try {
            decoder.configure(format, surface, null, 0)
            decoder.start()
            renderer = thread(name = "PadDecoder") {
                val info = MediaCodec.BufferInfo()
                runCatching {
                    while (isDecoding) {
                        val index = decoder.dequeueOutputBuffer(info, 10_000)
                        if (index >= 0) decoder.releaseOutputBuffer(index, true)
                    }
                }
            }
            var isFirstFrame = true
            while (isRunning) {
                val flags = input.readInt()
                val size = input.readInt()
                require(size in 1..2_000_000)
                val data = ByteArray(size)
                input.readFully(data)
                var index = decoder.dequeueInputBuffer(100_000)
                while (index < 0 && isRunning) index = decoder.dequeueInputBuffer(100_000)
                if (index < 0) break
                decoder.getInputBuffer(index)!!.put(data)
                decoder.queueInputBuffer(
                    index, 0, size, System.nanoTime() / 1000, flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                )
                if (isFirstFrame) {
                    isFirstFrame = false
                    showStatus("")
                }
            }
        } finally {
            isDecoding = false
            renderer?.join(1000)
            runCatching { decoder.stop() }
            decoder.release()
        }
    }

    private fun setMotion(enabled: Boolean) {
        val manager = getSystemService(SENSOR_SERVICE) as SensorManager
        isMotionOn = enabled
        if (enabled) {
            listOf(Sensor.TYPE_GYROSCOPE, Sensor.TYPE_ACCELEROMETER)
                .mapNotNull { manager.getDefaultSensor(it) }
                .forEach { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        } else {
            manager.unregisterListener(this)
            enqueue { it.writeByte(PadProtocol.MOTION_STOP) }
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y) = when (display?.rotation) {
            Surface.ROTATION_0 -> event.values[0] to event.values[1]
            Surface.ROTATION_90 -> -event.values[1] to event.values[0]
            Surface.ROTATION_180 -> -event.values[0] to -event.values[1]
            else -> event.values[1] to -event.values[0]
        }
        val values = floatArrayOf(-x, -y, event.values[2])
        if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
            gyro = values
            hasGyro = true
        } else {
            accel = values
            hasAccel = true
        }
        if (!hasGyro || !hasAccel) return
        hasGyro = false
        hasAccel = false
        val timestamp = event.timestamp
        val rotation = gyro
        val gravity = accel
        enqueue { output ->
            output.writeByte(PadProtocol.MOTION)
            output.writeLong(timestamp)
            rotation.forEach { output.writeFloat(it) }
            gravity.forEach { output.writeFloat(it / SensorManager.GRAVITY_EARTH) }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}

    private fun setMic(enabled: Boolean) {
        isMicOn = enabled
        if (!enabled) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        startMic()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (isMicOn && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startMic()
    }

    @SuppressLint("MissingPermission")
    private fun startMic() {
        thread(name = "PadMic") {
            val rate = 16000
            val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val record = AudioRecord(
                MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, 4096)
            )
            var isBlowing = false
            runCatching {
                record.startRecording()
                val samples = ShortArray(512)
                while (isMicOn && !isDestroyed) {
                    val count = record.read(samples, 0, samples.size)
                    if (count <= 0) break
                    var sum = 0.0
                    for (i in 0 until count) sum += samples[i].toDouble() * samples[i]
                    val isLoud = sqrt(sum / count) > 6000
                    if (isLoud != isBlowing) {
                        isBlowing = isLoud
                        sendButton(VPADButton.MIC, isLoud)
                    }
                }
            }
            if (isBlowing) sendButton(VPADButton.MIC, false)
            record.release()
        }
    }

    override fun onDestroy() {
        isMicOn = false
        if (isMotionOn) (getSystemService(SENSOR_SERVICE) as SensorManager).unregisterListener(this)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ADDRESS = "address"
    }
}
