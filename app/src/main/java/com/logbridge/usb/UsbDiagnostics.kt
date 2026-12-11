package com.logbridge.usb

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build

/** One endpoint of a USB interface, as reported by the USB descriptors. */
data class UsbEndpointInfo(
    val address: Int,
    val direction: String,
    val type: String,
    val maxPacketSize: Int,
)

/** One interface of a USB device. */
data class UsbInterfaceInfo(
    val index: Int,
    val interfaceClass: Int,
    val subClass: Int,
    val protocol: Int,
    val isAdb: Boolean,
    val endpoints: List<UsbEndpointInfo>,
) {
    /** `FF/42/01` style description of the interface triple. */
    val triple: String get() = "%02X/%02X/%02X".format(interfaceClass, subClass, protocol)
}

/** A USB device as seen by the host, including interfaces that are *not* ADB. */
data class UsbDeviceReport(
    val deviceId: String,
    val name: String,
    val manufacturer: String?,
    val vidPid: String,
    val deviceClass: Int,
    val hasPermission: Boolean,
    val hasAdbInterface: Boolean,
    val interfaces: List<UsbInterfaceInfo>,
)

/** Everything the diagnostics screen shows about the host side of the link. */
data class HostReport(
    val hostFeature: Boolean,
    val usbManagerAvailable: Boolean,
    val androidRelease: String,
    val sdkInt: Int,
    val model: String,
    val devices: List<UsbDeviceReport>,
) {
    val adbDeviceCount: Int get() = devices.count { it.hasAdbInterface }
}

/**
 * Reads the host USB state without asking for permission, so the diagnostics screen can show
 * *why* no ADB device is available: no device at all (role problem), a device without an ADB
 * interface (USB debugging off, or the phone enumerated as MTP/PTP), or a device we may use.
 */
object UsbDiagnostics {

    fun buildHostReport(context: Context, usbManager: UsbManager): HostReport {
        val devices = usbManager.deviceList.values
            .map { describe(usbManager, it) }
            .sortedWith(compareByDescending<UsbDeviceReport> { it.hasAdbInterface }.thenBy { it.deviceId })

        return HostReport(
            hostFeature = context.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST),
            usbManagerAvailable = true,
            androidRelease = Build.VERSION.RELEASE ?: "?",
            sdkInt = Build.VERSION.SDK_INT,
            model = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            devices = devices,
        )
    }

    private fun describe(usbManager: UsbManager, device: UsbDevice): UsbDeviceReport {
        val interfaces = (0 until device.interfaceCount).map { index ->
            val usbInterface = device.getInterface(index)
            val endpoints = (0 until usbInterface.endpointCount).map { endpointIndex ->
                val endpoint = usbInterface.getEndpoint(endpointIndex)
                UsbEndpointInfo(
                    address = endpoint.address,
                    direction = if (endpoint.direction == UsbConstants.USB_DIR_IN) "IN" else "OUT",
                    type = endpointType(endpoint.type),
                    maxPacketSize = endpoint.maxPacketSize,
                )
            }
            UsbInterfaceInfo(
                index = index,
                interfaceClass = usbInterface.interfaceClass,
                subClass = usbInterface.interfaceSubclass,
                protocol = usbInterface.interfaceProtocol,
                isAdb = AdbUsbFinder.isAdbInterface(usbInterface),
                endpoints = endpoints,
            )
        }

        return UsbDeviceReport(
            deviceId = device.deviceName,
            name = device.productName?.takeIf { it.isNotBlank() }
                ?: device.manufacturerName?.takeIf { it.isNotBlank() }
                ?: "USB device",
            manufacturer = device.manufacturerName,
            vidPid = "%04X:%04X".format(device.vendorId, device.productId),
            deviceClass = device.deviceClass,
            hasPermission = usbManager.hasPermission(device),
            hasAdbInterface = interfaces.any { it.isAdb },
            interfaces = interfaces,
        )
    }

    private fun endpointType(type: Int): String = when (type) {
        UsbConstants.USB_ENDPOINT_XFER_BULK -> "BULK"
        UsbConstants.USB_ENDPOINT_XFER_INT -> "INT"
        UsbConstants.USB_ENDPOINT_XFER_ISOC -> "ISOC"
        UsbConstants.USB_ENDPOINT_XFER_CONTROL -> "CTRL"
        else -> "0x%02X".format(type)
    }
}
