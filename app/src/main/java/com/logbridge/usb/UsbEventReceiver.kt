package com.logbridge.usb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Outcome of a `UsbManager.requestPermission` call. */
data class UsbPermissionResult(val deviceId: String, val granted: Boolean)

/**
 * Small bridge between the manifest declared [UsbEventReceiver] (which runs outside any
 * ViewModel scope) and the screen that asked for the permission.
 */
object UsbEventBus {

    private val _permissions = MutableSharedFlow<UsbPermissionResult>(
        // replay = 1: the answer is not lost if the screen subscribes a moment later.
        replay = 1,
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val permissions: SharedFlow<UsbPermissionResult> = _permissions.asSharedFlow()

    internal fun publish(result: UsbPermissionResult) {
        _permissions.tryEmit(result)
    }
}

/**
 * Receives the answer to the USB permission dialog.
 *
 * The pending intent is explicit (it targets this receiver), which is the only reliable way to
 * get the system answer on Android 12+ where implicit broadcasts are restricted.
 */
class UsbEventReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_USB_PERMISSION) return

        val device = intent.usbDevice()
        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
        if (device != null) {
            UsbEventBus.publish(UsbPermissionResult(device.deviceName, granted))
        }
    }

    @Suppress("DEPRECATION")
    private fun Intent.usbDevice(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }

    companion object {
        const val ACTION_USB_PERMISSION = "com.logbridge.action.USB_PERMISSION"
    }
}
