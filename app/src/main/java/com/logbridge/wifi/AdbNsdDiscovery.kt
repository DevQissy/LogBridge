package com.logbridge.wifi

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Finds a wireless-debugging daemon on the local network through Android's NSD service.
 *
 * The library ships its own `AdbMdns`, but it is written for the case where the app talks to the
 * daemon running on **its own** device (the Shizuku pattern). Its `onServiceResolved` only reports
 * a service when the resolved address equals one of this phone's own interface addresses:
 *
 * ```
 * if (Objects.equals(localAddress, serviceInfo.getHost().getHostAddress())
 *         && isPortAvailable(serviceInfo.getPort())) { … }
 * ```
 *
 * A second phone never satisfies that equality, so discovery silently returned nothing and the
 * Wi-Fi card fell back to asking the user to copy two different ports by hand — which is exactly
 * where the connection attempts were failing. This implementation drops the filter and reports
 * whatever the network advertises.
 *
 * `NsdManager` callbacks are delivered on the main looper, so the blocking work (interface
 * enumeration, socket binds) never happens here: resolution is a suspend call that the caller
 * runs on [Dispatchers.IO].
 */
class AdbNsdDiscovery(context: Context) {

    private val nsdManager: NsdManager? =
        context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    /**
     * `NsdManager` keeps a single resolve request in flight: a second concurrent
     * `resolveService` fails with `FAILURE_ALREADY_ACTIVE`, which would look like "not found".
     */
    private val resolveMutex = Mutex()

    /** @return the first daemon advertising [serviceType], or null when none answered in time. */
    suspend fun find(serviceType: String, timeoutMs: Long): WifiEndpoint? {
        val manager = nsdManager ?: return null
        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(timeoutMs) {
                endpoints(manager, serviceType).firstOrNull()
            }
        }
    }

    private fun endpoints(manager: NsdManager, serviceType: String): Flow<WifiEndpoint> =
        callbackFlow {
            val listener = object : NsdManager.DiscoveryListener {

                override fun onDiscoveryStarted(registeredType: String) = Unit

                override fun onServiceFound(info: NsdServiceInfo) {
                    // Resolving is a second round trip; run it beside the discovery loop so a
                    // slow resolve cannot block the callback thread.
                    launch { resolve(manager, info)?.let { trySend(it) } }
                }

                override fun onServiceLost(info: NsdServiceInfo) = Unit

                override fun onDiscoveryStopped(serviceType: String) {
                    close()
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "discovery of $serviceType failed: $errorCode")
                    close()
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "stop discovery of $serviceType failed: $errorCode")
                }
            }

            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            awaitClose {
                // Throws IllegalArgumentException when the listener was already unregistered.
                runCatching { manager.stopServiceDiscovery(listener) }
            }
        }

    /**
     * `resolveService` is deprecated in API 34 in favour of the attribute based callback, but that
     * replacement needs API 34 while this app starts at 26, and the deprecated call still works on
     * every release that ships wireless debugging.
     */
    @Suppress("DEPRECATION")
    private suspend fun resolve(manager: NsdManager, info: NsdServiceInfo): WifiEndpoint? =
        withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
            resolveMutex.withLock {
                suspendCancellableCoroutine<WifiEndpoint?> { continuation ->
                    manager.resolveService(info, object : NsdManager.ResolveListener {

                        override fun onResolveFailed(
                            serviceInfo: NsdServiceInfo,
                            errorCode: Int,
                        ) {
                            Log.w(TAG, "resolve of ${serviceInfo.serviceName} failed: $errorCode")
                            if (continuation.isActive) continuation.resume(null)
                        }

                        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                            if (!continuation.isActive) return
                            val host = serviceInfo.host
                            val address = host?.hostAddress.orEmpty()
                            if (address.isEmpty() || serviceInfo.port <= 0) {
                                continuation.resume(null)
                            } else {
                                continuation.resume(WifiEndpoint(address, serviceInfo.port))
                            }
                        }
                    })
                }
            }
        }

    companion object {
        private const val TAG = "AdbNsdDiscovery"

        /** Android 11+: the TLS port that wireless debugging listens on. */
        const val SERVICE_TYPE_TLS_CONNECT = "_adb-tls-connect._tcp"

        /** Android 11+: only advertised while "Pair device with pairing code" is open. */
        const val SERVICE_TYPE_TLS_PAIRING = "_adb-tls-pairing._tcp"

        /** Android 10 and lower after `adb tcpip 5555`. */
        const val SERVICE_TYPE_LEGACY_ADB = "_adb._tcp"

        private const val RESOLVE_TIMEOUT_MS = 4_000L
    }
}
