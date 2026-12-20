package com.hypervi.app.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Modern Android 11–17 Wireless ADB mDNS discovery replacing libadb-android's AdbMdns:
 * - API 34+ (Android 14–17 / HyperOS 2–4): uses NsdManager.registerServiceInfoCallback with
 *   multi-address hostAddresses inspection so IPv6/Wi-Fi 7 MLO announcements are never dropped.
 * - API 30–33: serializes legacy NsdManager.resolveService calls with retry on FAILURE_ALREADY_ACTIVE.
 * - Evaluates local IP addresses dynamically on every callback so Wi-Fi switches never go stale.
 */
class LocalAdbMdnsDiscovery(
    context: Context,
    serviceType: String,
    private val localIpsProvider: () -> Set<String>,
    private val activeIpv4Provider: () -> String?,
    private val onFound: (host: String, port: Int) -> Unit,
    private val onLost: () -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val normalizedServiceType: String = if (serviceType.startsWith("_")) {
        serviceType
    } else {
        "_${serviceType}._tcp"
    }

    private val running = AtomicBoolean(false)
    private val registered = AtomicBoolean(false)
    private val stateLock = Any()

    @Volatile
    private var activeServiceName: String? = null

    private var callbackExecutor: ExecutorService? = null
    private var retryScheduler: ScheduledExecutorService? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    // API 34+ callback map keyed by serviceName
    private val infoCallbacks = ConcurrentHashMap<String, Any>()

    // API 30–33 serialized resolve queue
    private val resolveQueue = ArrayDeque<Pair<NsdServiceInfo, Int>>()
    private var isResolving = false

    fun isRunning(): Boolean = running.get()

    fun start() {
        val mgr = nsdManager ?: return
        if (!running.compareAndSet(false, true)) return

        callbackExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "hypervn-mdns-cb").apply { isDaemon = true }
        }
        retryScheduler = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "hypervn-mdns-retry").apply { isDaemon = true }
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String?) {
                registered.set(true)
            }

            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                registered.set(false)
                running.set(false)
            }

            override fun onDiscoveryStopped(serviceType: String?) {
                registered.set(false)
            }

            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {
                registered.set(false)
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
                if (!running.get() || serviceInfo == null) return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    registerInfoCallbackApi34(mgr, serviceInfo)
                } else {
                    enqueueLegacyResolve(mgr, serviceInfo, attempt = 0)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo?) {
                if (serviceInfo == null) return
                val lostName = serviceInfo.serviceName ?: return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    unregisterInfoCallbackApi34(mgr, lostName)
                }
                if (lostName == activeServiceName) {
                    activeServiceName = null
                    onLost()
                }
            }
        }
        discoveryListener = listener

        runCatching {
            mgr.discoverServices(normalizedServiceType, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            running.set(false)
            registered.set(false)
            shutdownExecutors()
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        val mgr = nsdManager
        if (mgr != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val keys = infoCallbacks.keys.toList()
            for (k in keys) {
                unregisterInfoCallbackApi34(mgr, k)
            }
        }
        infoCallbacks.clear()

        synchronized(stateLock) {
            resolveQueue.clear()
            isResolving = false
        }

        val listener = discoveryListener
        discoveryListener = null
        if (mgr != null && listener != null && registered.getAndSet(false)) {
            runCatching { mgr.stopServiceDiscovery(listener) }
        }
        activeServiceName = null
        shutdownExecutors()
    }

    private fun shutdownExecutors() {
        runCatching { callbackExecutor?.shutdownNow() }
        runCatching { retryScheduler?.shutdownNow() }
        callbackExecutor = null
        retryScheduler = null
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerInfoCallbackApi34(mgr: NsdManager, info: NsdServiceInfo) {
        val name = info.serviceName ?: return
        val executor = callbackExecutor ?: return
        unregisterInfoCallbackApi34(mgr, name)

        val cb = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                infoCallbacks.remove(name)
            }

            override fun onServiceUpdated(updated: NsdServiceInfo) {
                if (!running.get()) return
                val port = updated.port
                if (port !in 1..65535) return
                val addrs = updated.hostAddresses.mapNotNull { it.hostAddress }
                val matched = selectMatchingLocalHost(
                    candidateAddresses = addrs,
                    normalizedLocalIps = localIpsProvider(),
                    activeIpv4 = activeIpv4Provider()
                ) ?: return
                activeServiceName = updated.serviceName ?: name
                onFound(matched, port)
            }

            override fun onServiceLost() {
                if (activeServiceName == name) {
                    activeServiceName = null
                    onLost()
                }
            }

            override fun onServiceInfoCallbackUnregistered() {
                infoCallbacks.remove(name)
            }
        }

        infoCallbacks[name] = cb
        runCatching {
            mgr.registerServiceInfoCallback(info, executor, cb)
        }.onFailure {
            infoCallbacks.remove(name)
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun unregisterInfoCallbackApi34(mgr: NsdManager, serviceName: String) {
        val existing = infoCallbacks.remove(serviceName) as? NsdManager.ServiceInfoCallback ?: return
        runCatching {
            mgr.unregisterServiceInfoCallback(existing)
        }
    }

    private fun enqueueLegacyResolve(mgr: NsdManager, info: NsdServiceInfo, attempt: Int) {
        synchronized(stateLock) {
            resolveQueue.addLast(info to attempt)
            if (isResolving) return
            isResolving = true
        }
        pumpNextLegacyResolve(mgr)
    }

    private fun pumpNextLegacyResolve(mgr: NsdManager) {
        val next: Pair<NsdServiceInfo, Int> = synchronized(stateLock) {
            if (!running.get() || resolveQueue.isEmpty()) {
                isResolving = false
                return
            }
            resolveQueue.removeFirst()
        }
        val (info, attempt) = next
        runCatching {
            @Suppress("DEPRECATION")
            mgr.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(failedInfo: NsdServiceInfo?, errorCode: Int) {
                    if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && attempt < 3 && running.get()) {
                        val scheduler = retryScheduler
                        if (scheduler != null && !scheduler.isShutdown) {
                            runCatching {
                                scheduler.schedule({
                                    if (running.get() && failedInfo != null) {
                                        enqueueLegacyResolve(mgr, failedInfo, attempt + 1)
                                    }
                                }, 200L, TimeUnit.MILLISECONDS)
                            }
                        }
                    }
                    pumpNextLegacyResolve(mgr)
                }

                override fun onServiceResolved(resolved: NsdServiceInfo?) {
                    if (running.get() && resolved != null) {
                        val port = resolved.port
                        if (port in 1..65535) {
                            @Suppress("DEPRECATION")
                            val addrs = listOfNotNull(resolved.host?.hostAddress)
                            val matched = selectMatchingLocalHost(
                                candidateAddresses = addrs,
                                normalizedLocalIps = localIpsProvider(),
                                activeIpv4 = activeIpv4Provider()
                            )
                            if (matched != null) {
                                activeServiceName = resolved.serviceName
                                onFound(matched, port)
                            }
                        }
                    }
                    pumpNextLegacyResolve(mgr)
                }
            })
        }.onFailure {
            pumpNextLegacyResolve(mgr)
        }
    }

    companion object {
        /**
         * Verifies an mDNS service announcement belongs to THIS phone and selects the best
         * IPv4 address to connect to.
         *
         * Returns `null` if [candidateAddresses] is non-empty and NONE of its addresses match
         * [normalizedLocalIps] (ignoring advertisements from other devices on the same LAN).
         */
        fun selectMatchingLocalHost(
            candidateAddresses: List<String>,
            normalizedLocalIps: Set<String>,
            activeIpv4: String?
        ): String? {
            if (candidateAddresses.isNotEmpty()) {
                val matched = candidateAddresses.filter { addr ->
                    EmbeddedAdbManager.isOwnLocalMdnsAddress(addr, normalizedLocalIps)
                }
                if (matched.isEmpty()) return null

                val nonLoopbackIpv4 = matched.firstNotNullOfOrNull { addr ->
                    val norm = EmbeddedAdbManager.normalizeIpForMatch(addr)
                    if (norm.isNotEmpty() && !norm.contains(':') && norm != "127.0.0.1") norm else null
                }
                if (nonLoopbackIpv4 != null) return nonLoopbackIpv4
            }

            val cleanActive = activeIpv4?.let(EmbeddedAdbManager::normalizeIpForMatch).orEmpty()
            return if (cleanActive.isNotEmpty() && !cleanActive.contains(':')) {
                cleanActive
            } else {
                "127.0.0.1"
            }
        }
    }
}
