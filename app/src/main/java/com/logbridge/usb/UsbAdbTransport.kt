package com.logbridge.usb

import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import com.logbridge.adb.AdbFailure
import com.logbridge.adb.AdbTransport
import java.io.IOException

/**
 * [AdbTransport] backed by the Android USB Host API.
 *
 * The whole ADB protocol runs on top of two bulk endpoints. Reads use a short timeout so the
 * reader thread can notice an unplugged cable instead of blocking forever, and writes are
 * chunked because a bulk transfer may accept fewer bytes than requested.
 */
class UsbAdbTransport(
    private val usbManager: UsbManager,
    private val adbDevice: AdbUsbDevice,
) : AdbTransport {

    private val connection: UsbDeviceConnection
    private var claimed = false

    @Volatile
    private var open = false

    init {
        connection = usbManager.openDevice(adbDevice.device)
            ?: throw AdbFailure.PermissionDenied()

        claimed = connection.claimInterface(adbDevice.usbInterface, true)
        if (!claimed) {
            connection.close()
            throw AdbFailure.Protocol("Unable to claim the ADB interface")
        }
        open = true
    }

    override val description: String
        get() = "USB · ${adbDevice.displayName}"

    override val isOpen: Boolean
        get() = open

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        while (open) {
            val count = connection.bulkTransfer(
                adbDevice.endpointIn,
                buffer,
                offset,
                length,
                READ_TIMEOUT_MS,
            )
            if (count > 0) return count
            if (count == 0) {
                // A zero length result would otherwise spin the reader thread.
                runCatching { Thread.sleep(ZERO_READ_DELAY_MS) }
            }

            // A negative result is a timeout (the common case while `adbd` is idle) or a real
            // error caused by the cable being pulled. Only the second one ends the stream.
            if (!isDeviceAttached()) {
                close()
                return -1
            }
        }
        return -1
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        var written = 0
        while (written < length) {
            if (!open) throw AdbFailure.Disconnected()
            val chunk = minOf(length - written, WRITE_CHUNK_BYTES)
            val count = connection.bulkTransfer(
                adbDevice.endpointOut,
                buffer,
                offset + written,
                chunk,
                WRITE_TIMEOUT_MS,
            )
            if (count <= 0) {
                throw AdbFailure.Disconnected(IOException("bulkTransfer returned $count"))
            }
            written += count
        }
    }

    override fun close() {
        if (!open) return
        open = false
        if (claimed) {
            runCatching { connection.releaseInterface(adbDevice.usbInterface) }
            claimed = false
        }
        runCatching { connection.close() }
    }

    private fun isDeviceAttached(): Boolean =
        usbManager.deviceList.containsKey(adbDevice.device.deviceName)

    private companion object {
        const val READ_TIMEOUT_MS = 200
        const val ZERO_READ_DELAY_MS = 20L
        const val WRITE_TIMEOUT_MS = 3_000
        const val WRITE_CHUNK_BYTES = 4_096
    }
}
