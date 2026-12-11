package com.logbridge

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbManager
import com.logbridge.adb.AdbKeyManager
import com.logbridge.adb.AdbLinkHub
import com.logbridge.adb.AdbSessionManager
import com.logbridge.log.LocalLogLink
import com.logbridge.log.LogSession
import com.logbridge.log.LogSourceManager
import com.logbridge.wifi.WifiAdbLink

/**
 * Manual dependency container. Small enough that a DI framework would only add noise.
 *
 * Everything here is application scoped: the ADB links and the log terminal must outlive the
 * activity (rotation, backgrounding, the capture service).
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val usbManager: UsbManager =
        requireNotNull(appContext.getSystemService(UsbManager::class.java)) {
            "USB host support is required to read logs over a cable"
        }

    private val keyManager = AdbKeyManager(appContext)

    /** ADB over the USB cable. */
    val sessionManager = AdbSessionManager(keyManager)

    /** ADB over Wi-Fi debugging (TLS + pairing). */
    val wifiLink = WifiAdbLink(appContext, keyManager)

    /** Decides which of the two links feeds the terminal. */
    val linkHub = AdbLinkHub(sessionManager, wifiLink)

    /** `logcat` on this phone, with no ADB involved. */
    private val localLink = LocalLogLink()

    /** Chooses between this phone's logs and the target phone's, and remembers the choice. */
    val logSource = LogSourceManager(appContext, linkHub, localLink)

    /** The live log terminal shared by the UI and the foreground service. */
    val logSession = LogSession(logSource)
}

class LogBridgeApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
