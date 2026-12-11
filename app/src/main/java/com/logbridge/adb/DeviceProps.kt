package com.logbridge.adb

/**
 * Reads a few `getprop` values from the target in one round trip.
 *
 * One `shell:` stream instead of five keeps the handshake chatter down and gives a stable
 * `key=value` output that is trivial to parse even when a property is empty.
 */
object DeviceProps {

    const val COMMAND =
        "for p in ro.product.manufacturer ro.product.model ro.build.version.release " +
            "ro.build.version.sdk ro.serialno; do echo \"\$p=\$(getprop \$p)\"; done"

    const val MANUFACTURER = "ro.product.manufacturer"
    const val MODEL = "ro.product.model"
    const val RELEASE = "ro.build.version.release"
    const val SDK = "ro.build.version.sdk"
    const val SERIAL = "ro.serialno"

    fun parse(output: String): Map<String, String> = output.lineSequence()
        .mapNotNull { line ->
            val separator = line.indexOf('=')
            if (separator <= 0) {
                null
            } else {
                line.substring(0, separator).trim() to line.substring(separator + 1).trim()
            }
        }
        .toMap()
}
