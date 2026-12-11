# LogBridge

Android logcat viewer over USB and Wireless ADB, built with Kotlin and Jetpack Compose.

LogBridge lets one Android device act as an ADB host to inspect live logcat output from another Android device—without needing a PC—or capture logs from the device itself.

## Features

- **USB ADB (OTG):** Connects directly to a target device over USB using a Kotlin ADB protocol implementation, with the RSA host key encrypted via Android Keystore.
- **Wireless ADB (Wi-Fi / TLS):** Discovers devices via mDNS (`NsdManager`) and supports Android 11+ wireless debugging pairing and TLS 1.3 connections.
- **Local device logs:** Captures logcat on the current device (optionally with full system logs via `READ_LOGS`).
- **Live filtering:** Filter incoming log entries by log level, tag, and search text; pause, resume, or clear the stream at any time.
- **Background capture & export:** Runs capture in a foreground service so logs continue while the screen is off, and saves captured logs to `Download/LogBridge`.
- **Device lock gate:** Prompts for the phone's lock screen credential (PIN, pattern, or password) before opening.
- **System theme:** Follows the system light and dark theme with Material 3.

## Requirements

- Android 8.0 or higher (`minSdk 26`, `targetSdk 36`)
- USB Host (OTG) support for USB connections
- Wireless Debugging enabled on the target device for Wi-Fi connections

## Building

Clone the repository and build with Gradle (JDK 21 is configured for the Gradle daemon):

```bash
./gradlew assembleDebug
```

Run unit tests:

```bash
./gradlew testDebugUnitTest
```

## Optional: Full Local Logs

To allow the **This device** source to read system-wide logs instead of only LogBridge's own process logs, grant `READ_LOGS` once from a computer:

```bash
adb shell pm grant com.logbridge android.permission.READ_LOGS
```

## Project Structure

```text
app/src/main/java/com/logbridge/
├── adb/       # ADB protocol framing, RSA crypto, key storage, session & stream management
├── usb/       # USB OTG transport, device discovery, permission receiver
├── wifi/      # Wireless ADB over TCP/TLS, certificates, mDNS discovery
├── log/       # Logcat parser, filtering, capture session, local log source
├── service/   # Foreground capture service
├── export/    # Log file writer (Download/LogBridge)
└── ui/        # Boot screen, connection flow, terminal view, Material 3 theme
```

## Third-Party Notices

See [NOTICE.md](NOTICE.md) for third-party attributions and licenses.

## License

Licensed under the [MIT License](LICENSE).
