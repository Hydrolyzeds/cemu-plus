package info.cemu.cemu.extras

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import info.cemu.cemu.nativeinterface.NativeEmulation
import info.cemu.cemu.nativeinterface.NativeInput
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object WirelessPadHost {
    private const val TAG = "WirelessPadHost"
    private const val MAX_QUEUED_FRAMES = 20

    private class Frame(val flags: Int, val data: ByteArray)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mutableStreaming = MutableStateFlow(false)
    val isStreaming = mutableStreaming.asStateFlow()

    @Volatile
    var isEmulationReady = false

    @Volatile
    private var server: ServerSocket? = null

    @Volatile
    private var client: Socket? = null

    @Synchronized
    fun start() {
        if (server != null) return
        val socket = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(PadProtocol.PORT))
            }
        }.getOrElse {
            Log.e(TAG, "Can't open port ${PadProtocol.PORT}", it)
            return
        }
        server = socket
        thread(name = "PadServer", isDaemon = true) {
            while (!socket.isClosed) {
                val accepted = runCatching { socket.accept() }.getOrNull() ?: continue
                runCatching { serve(accepted) }.onFailure { Log.w(TAG, "Client disconnected", it) }
                runCatching { accepted.close() }
                client = null
            }
        }
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        runCatching { client?.close() }
        server = null
    }

    private fun serve(socket: Socket) {
        client = socket
        socket.tcpNoDelay = true
        socket.soTimeout = 10000
        val input = DataInputStream(socket.getInputStream().buffered())
        if (input.readInt() != PadProtocol.MAGIC) return

        val heldButtons = mutableSetOf<Int>()
        val heldAxes = mutableSetOf<Int>()
        var streamer: Streamer? = null
        var isMotionOn = false
        try {
            while (!socket.isClosed) {
                if (streamer == null && isEmulationReady) {
                    streamer = Streamer(socket).also { it.start() }
                }
                when (input.readByte().toInt()) {
                    PadProtocol.TOUCH -> {
                        val action = input.readByte().toInt()
                        val x = (input.readFloat() * PadProtocol.WIDTH).toInt().coerceIn(0, PadProtocol.WIDTH - 1)
                        val y = (input.readFloat() * PadProtocol.HEIGHT).toInt().coerceIn(0, PadProtocol.HEIGHT - 1)
                        if (streamer != null) {
                            when (action) {
                                PadProtocol.TOUCH_DOWN -> NativeInput.onTouchDown(x, y, false)
                                PadProtocol.TOUCH_MOVE -> NativeInput.onTouchMove(x, y, false)
                                else -> NativeInput.onTouchUp(x, y, false)
                            }
                        }
                    }

                    PadProtocol.BUTTON -> {
                        val id = input.readInt()
                        val pressed = input.readBoolean()
                        if (streamer != null) {
                            if (pressed) heldButtons.add(id) else heldButtons.remove(id)
                            NativeInput.onOverlayButton(0, id, pressed)
                        }
                    }

                    PadProtocol.AXIS -> {
                        val id = input.readInt()
                        val value = input.readFloat()
                        if (streamer != null) {
                            heldAxes.add(id)
                            NativeInput.onOverlayAxis(0, id, value.coerceIn(0f, 1f))
                        }
                    }

                    PadProtocol.MOTION -> {
                        val timestamp = input.readLong()
                        val values = FloatArray(6) { input.readFloat() }
                        if (streamer != null) {
                            if (!isMotionOn) {
                                NativeInput.setDeviceMotionEnabled(true)
                                isMotionOn = true
                            }
                            NativeInput.onDeviceMotion(
                                timestamp, values[0], values[1], values[2], values[3], values[4], values[5]
                            )
                        }
                    }

                    PadProtocol.MOTION_STOP -> if (isMotionOn) {
                        NativeInput.setDeviceMotionEnabled(false)
                        isMotionOn = false
                    }
                }
            }
        } finally {
            if (streamer != null) {
                heldButtons.forEach { NativeInput.onOverlayButton(0, it, false) }
                heldAxes.forEach { NativeInput.onOverlayAxis(0, it, 0f) }
                if (isMotionOn) NativeInput.setDeviceMotionEnabled(false)
                runCatching { socket.close() }
                streamer.stop()
            }
        }
    }

    private fun runOnMainAndWait(action: () -> Unit) {
        val done = CountDownLatch(1)
        mainHandler.post {
            runCatching(action).onFailure { Log.e(TAG, "Surface change failed", it) }
            done.countDown()
        }
        done.await(5, TimeUnit.SECONDS)
    }

    private class Streamer(private val socket: Socket) {
        private val frames = LinkedBlockingQueue<Frame>()
        private var codec: MediaCodec? = null
        private var surface: Surface? = null
        private var threads = emptyList<Thread>()

        @Volatile
        private var isRunning = true

        fun start() {
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val format = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC, PadProtocol.WIDTH, PadProtocol.HEIGHT
            ).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
            }
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val inputSurface = encoder.createInputSurface()
            encoder.start()
            codec = encoder
            surface = inputSurface
            threads = listOf(
                thread(name = "PadEncoder") { drain(encoder) },
                thread(name = "PadSender") { send() },
            )

            mutableStreaming.value = true
            Thread.sleep(500)
            runOnMainAndWait {
                NativeEmulation.setSurfaceSize(PadProtocol.WIDTH, PadProtocol.HEIGHT, false)
                NativeEmulation.setSurface(inputSurface, false)
                NativeEmulation.initializeSurface(false)
            }
        }

        private fun drain(encoder: MediaCodec) {
            val info = MediaCodec.BufferInfo()
            var waitingForKeyFrame = false
            while (isRunning) {
                val index = encoder.dequeueOutputBuffer(info, 10_000)
                if (index < 0) continue
                val buffer = encoder.getOutputBuffer(index)
                if (buffer != null && info.size > 0) {
                    val data = ByteArray(info.size)
                    buffer.position(info.offset)
                    buffer.get(data)
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    val isKeyFrame = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    if (frames.size >= MAX_QUEUED_FRAMES) {
                        frames.removeIf { it.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 }
                        waitingForKeyFrame = true
                    }
                    if (isKeyFrame) waitingForKeyFrame = false
                    if (isConfig || !waitingForKeyFrame) frames.add(Frame(info.flags, data))
                }
                encoder.releaseOutputBuffer(index, false)
            }
        }

        private fun send() {
            runCatching {
                val output = DataOutputStream(socket.getOutputStream().buffered())
                while (isRunning) {
                    val frame = frames.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    output.writeInt(frame.flags)
                    output.writeInt(frame.data.size)
                    output.write(frame.data)
                    output.flush()
                }
            }.onFailure {
                runCatching { socket.close() }
            }
        }

        fun stop() {
            runOnMainAndWait { NativeEmulation.clearPadSurface() }
            isRunning = false
            threads.forEach { it.join(1000) }
            runCatching { codec?.stop() }
            codec?.release()
            surface?.release()
            mutableStreaming.value = false
        }
    }
}
