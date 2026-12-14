package info.cemu.cemu.extras

import android.content.Context
import android.content.SharedPreferences
import java.net.Inet4Address
import java.net.NetworkInterface

object ExtraDevices {
    private lateinit var preferences: SharedPreferences

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences("extra_devices", Context.MODE_PRIVATE)
        if (isHostingEnabled) WirelessPadHost.start()
    }

    var isHostingEnabled: Boolean
        get() = preferences.getBoolean("host", false)
        set(value) {
            preferences.edit().putBoolean("host", value).apply()
            if (value) WirelessPadHost.start() else WirelessPadHost.stop()
        }

    var isWiimoteEnabled: Boolean
        get() = preferences.getBoolean("wiimote", false)
        set(value) = preferences.edit().putBoolean("wiimote", value).apply()

    var lastHostAddress: String
        get() = preferences.getString("address", "") ?: ""
        set(value) = preferences.edit().putString("address", value).apply()

    fun localAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
    }.getOrDefault(emptyList())
}
