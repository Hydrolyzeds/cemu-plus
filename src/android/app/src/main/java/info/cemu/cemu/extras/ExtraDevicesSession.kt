package info.cemu.cemu.extras

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

suspend fun runExtraDevices(context: Context) {
    WirelessPadHost.isEmulationReady = true
    try {
        withContext(Dispatchers.IO) {
            while (ExtraDevices.isWiimoteEnabled) {
                if (WiimoteBar.open(context) == WiimoteBar.State.OPEN) {
                    WiimoteBar.nativeAssignRemotes()
                }
                delay(2000)
            }
        }
        awaitCancellation()
    } finally {
        WirelessPadHost.isEmulationReady = false
    }
}
