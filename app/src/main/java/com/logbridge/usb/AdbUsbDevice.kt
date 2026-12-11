package com.logbridge.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager

/**
 * A USB device together with the ADB interface and the bulk endpoints used to talk to `adbd`.
 */
data class AdbUsbDevice(
    val device: UsbDevice,
    val usbInterface: UsbInterface,
    val endpointIn: UsbEndpoint,
    val endpointOut: UsbEndpoint,
) {
    val deviceName: String get() = device.deviceName

    val vendorId: Int get() = device.vendorId

    val productId: Int get() = device.productId

    /** `1A2B:3C4D`, handy when the product name is empty. */
    val vidPid: String get() = "%04X:%04X".format(vendorId, productId)

    /** Best effort human readable name, taken from the USB descriptors. */
    val displayName: String
        get() = device.productName?.takeIf { it.isNotBlank() }
            ?: device.manufacturerName?.takeIf { it.isNotBlank() }
            ?: "USB device $vidPid"
}

/**
 * Locates devices that expose the ADB interface.
 *
 * ADB is identified by interface class `0xFF`, subclass `0x42`, protocol `0x01`
 * (`ADB_CLASS`, `ADB_SUBCLASS`, `ADB_PROTOCOL` in AOSP). The interface carries one bulk IN and
 * one bulk OUT endpoint.
 */
object AdbUsbFinder {

    const val ADB_INTERFACE_CLASS = 0xFF
    const val ADB_INTERFACE_SUBCLASS = 0x42
    const val ADB_INTERFACE_PROTOCOL = 0x01

    fun findDevices(usbManager: UsbManager): List<AdbUsbDevice> =
        usbManager.deviceList.values.mapNotNull { resolve(it) }

    /** Returns the ADB interface of [device], or `null` when it is not an ADB device. */
    fun resolve(device: UsbDevice): AdbUsbDevice? {
        for (index in 0 until device.interfaceCount) {
            val candidate = device.getInterface(index)
            if (!isAdbInterface(candidate)) continue

            var endpointIn: UsbEndpoint? = null
            var endpointOut: UsbEndpoint? = null
            for (endpointIndex in 0 until candidate.endpointCount) {
                val endpoint = candidate.getEndpoint(endpointIndex)
                if (endpoint.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (endpoint.direction == UsbConstants.USB_DIR_IN) {
                    endpointIn = endpoint
                } else {
                    endpointOut = endpoint
                }
            }
            if (endpointIn != null && endpointOut != null) {
                return AdbUsbDevice(device, candidate, endpointIn, endpointOut)
            }
        }
        return null
    }

    fun isAdbInterface(usbInterface: UsbInterface): Boolean =
        usbInterface.interfaceClass == ADB_INTERFACE_CLASS &&
            usbInterface.interfaceSubclass == ADB_INTERFACE_SUBCLASS &&
            usbInterface.interfaceProtocol == ADB_INTERFACE_PROTOCOL
}
