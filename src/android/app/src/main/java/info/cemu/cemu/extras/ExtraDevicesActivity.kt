package info.cemu.cemu.extras

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

class ExtraDevicesActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var barStatus: TextView

    private val refreshBar = object : Runnable {
        override fun run() {
            barStatus.text = if (!ExtraDevices.isWiimoteEnabled) "" else when (WiimoteBar.open(this@ExtraDevicesActivity)) {
                WiimoteBar.State.NOT_FOUND -> "DolphinBar not found. Plug it in with a USB OTG adapter, in mode 4."
                WiimoteBar.State.WAITING_FOR_PERMISSION -> "Waiting for USB permission. Replug the bar if no dialog appears."
                WiimoteBar.State.FAILED -> "DolphinBar found but it couldn't be opened. Replug it."
                WiimoteBar.State.OPEN -> "DolphinBar connected. Wii Remotes answering: ${WiimoteBar.countRemotes()}"
            }
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (16 * resources.displayMetrics.density).roundToInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }

        content.addView(header("Wireless GamePad: this device runs the game"))
        val hostInfo = TextView(this)
        val host = Switch(this).apply {
            text = "Host"
            isChecked = ExtraDevices.isHostingEnabled
            setOnCheckedChangeListener { _, checked ->
                ExtraDevices.isHostingEnabled = checked
                showHostInfo(hostInfo)
            }
        }
        content.addView(host)
        content.addView(hostInfo)
        showHostInfo(hostInfo)

        content.addView(header("Wireless GamePad: this device is the GamePad"))
        val address = EditText(this).apply {
            hint = "Host address, for example 192.168.1.10"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(ExtraDevices.lastHostAddress)
        }
        content.addView(address)
        content.addView(Button(this).apply {
            text = "Connect"
            setOnClickListener {
                val value = address.text.toString().trim()
                if (value.isEmpty()) return@setOnClickListener
                ExtraDevices.lastHostAddress = value
                startActivity(
                    Intent(this@ExtraDevicesActivity, WirelessPadClientActivity::class.java)
                        .putExtra(WirelessPadClientActivity.EXTRA_ADDRESS, value)
                )
            }
        })

        content.addView(header("Real Wii Remotes (DolphinBar)"))
        content.addView(Switch(this).apply {
            text = "Use real Wii Remotes as players 2 to 5"
            isChecked = ExtraDevices.isWiimoteEnabled
            setOnCheckedChangeListener { _, checked ->
                ExtraDevices.isWiimoteEnabled = checked
                if (!checked) WiimoteBar.close()
                handler.removeCallbacks(refreshBar)
                handler.post(refreshBar)
            }
        })
        barStatus = TextView(this)
        content.addView(barStatus)

        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(content)
        })
    }

    private fun header(title: String) = TextView(this).apply {
        text = title
        textSize = 18f
        setPadding(0, (24 * resources.displayMetrics.density).roundToInt(), 0, 0)
    }

    private fun showHostInfo(view: TextView) {
        view.text = if (!ExtraDevices.isHostingEnabled) "" else
            "On the other device, connect to: " +
                ExtraDevices.localAddresses().joinToString().ifEmpty { "no network" } +
                "\nAnyone on the same network can connect while this is on."
    }

    override fun onResume() {
        super.onResume()
        handler.post(refreshBar)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshBar)
        super.onPause()
    }
}
