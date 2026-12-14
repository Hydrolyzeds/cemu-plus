package info.cemu.cemu.extras

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import androidx.annotation.Keep
import java.util.concurrent.LinkedBlockingDeque
import kotlin.concurrent.thread

@Keep
object WiimoteBar {
    private const val VENDOR_ID = 0x057e
    private const val PRODUCT_ID = 0x0306
    private const val SLOTS = 4
    private const val MAX_PAYLOAD = 23
    private const val MAX_QUEUE = 128
    private const val PERMISSION_ACTION = "info.cemu.cemu.USB_PERMISSION"

    enum class State { NOT_FOUND, WAITING_FOR_PERMISSION, OPEN, FAILED }

    private val queues = Array(SLOTS) { LinkedBlockingDeque<ByteArray>() }

    @Volatile
    private var connection: UsbDeviceConnection? = null
    private var interfaces = emptyList<UsbInterface>()
    private var deviceName: String? = null
    private var requestedDevice: String? = null

    private external fun nativeRegister()

    external fun nativeAssignRemotes(): Int

    fun register() = nativeRegister()

    @Synchronized
    fun open(context: Context): State {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val device = manager.deviceList.values.firstOrNull {
            it.vendorId == VENDOR_ID && it.productId == PRODUCT_ID
        }
        if (device == null) {
            close()
            requestedDevice = null
            return State.NOT_FOUND
        }
        if (connection != null && deviceName == device.deviceName) {
            return State.OPEN
        }
        close()
        if (!manager.hasPermission(device)) {
            requestPermission(context, manager, device)
            return State.WAITING_FOR_PERMISSION
        }
        return if (claim(manager, device)) State.OPEN else State.FAILED
    }

    private fun requestPermission(context: Context, manager: UsbManager, device: UsbDevice) {
        if (requestedDevice == device.deviceName) return
        requestedDevice = device.deviceName
        val intent = Intent(PERMISSION_ACTION).setPackage(context.packageName)
        manager.requestPermission(
            device, PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        )
    }

    private fun claim(manager: UsbManager, device: UsbDevice): Boolean {
        if (device.interfaceCount < SLOTS) return false
        val opened = manager.openDevice(device) ?: return false
        val claimed = (0 until SLOTS).map { device.getInterface(it) }
        if (!claimed.all { opened.claimInterface(it, true) }) {
            opened.close()
            return false
        }
        connection = opened
        interfaces = claimed
        deviceName = device.deviceName
        claimed.forEachIndexed { slot, usbInterface -> startReader(opened, usbInterface, slot) }
        return true
    }

    private fun startReader(opened: UsbDeviceConnection, usbInterface: UsbInterface, slot: Int) {
        val endpoint = (0 until usbInterface.endpointCount)
            .map { usbInterface.getEndpoint(it) }
            .firstOrNull { it.direction == UsbConstants.USB_DIR_IN } ?: return
        queues[slot].clear()
        thread(name = "WiimoteBar$slot", isDaemon = true) {
            val buffer = ByteArray(MAX_PAYLOAD)
            while (connection === opened) {
                val size = opened.bulkTransfer(endpoint, buffer, buffer.size, 100)
                if (size <= 0) {
                    Thread.sleep(1)
                    continue
                }
                while (queues[slot].size >= MAX_QUEUE) queues[slot].pollFirst()
                queues[slot].offerLast(buffer.copyOf(size))
            }
        }
    }

    @Synchronized
    fun close() {
        val opened = connection ?: return
        connection = null
        deviceName = null
        interfaces.forEach { opened.releaseInterface(it) }
        interfaces = emptyList()
        opened.close()
        queues.forEach { it.clear() }
    }

    @Keep
    @JvmStatic
    fun isOpen(): Boolean = connection != null

    @Keep
    @JvmStatic
    fun write(slot: Int, data: ByteArray): Boolean {
        val opened = connection ?: return false
        if (data.isEmpty()) return false
        val value = 0x0200 or 0xA2.toByte().toInt()
        return opened.controlTransfer(0x21, 0x09, value, slot, data, data.size, 200) >= 0
    }

    @Keep
    @JvmStatic
    fun read(slot: Int): ByteArray? = queues[slot].pollFirst()

    fun countRemotes(): Int = (0 until SLOTS).count { write(it, byteArrayOf(0x15, 0x00)) }
}
