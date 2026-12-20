package com.hypervi.app.adb

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Base64
import com.hypervi.app.data.AppPreferencesStore
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbAuthenticationFailedException
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.ConnectException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Built-in Wireless ADB client powered by libadb-android + modern LocalAdbMdnsDiscovery.
 *
 * Key v2.8.0 fixes:
 * - Bounded connect timeout & throwOnUnauthorised=true to eliminate AbsAdbConnectionManager mLock deadlocks.
 * - Never inserts bundled Conscrypt globally (avoids HTTPS CA regressions; libadb loads it via reflection).
 * - Returns a fresh PrivateKey instance from cached PKCS#8 bytes so AdbConnection.close() can never poison it.
 * - Uses framed `exec:sh` (with `shell:` PTY fallback) + immediate sentinel break to bypass libadb-android 3.1.1's
 *   AdbStream.read() EOF hang / false "Stream closed." errors and AdbProtocol.generateOpen() UTF-8 / length limits.
 */
class EmbeddedAdbManager private constructor(
    private val appContext: Context
) : AbsAdbConnectionManager() {

    private val keyDir = File(appContext.filesDir, "hypervi_adb_keys").apply { mkdirs() }
    private val privateKeyFile = File(keyDir, "adb_key.pk8")
    private val certFile = File(keyDir, "adb_cert.der")

    private var cachedPrivateKeyBytes: ByteArray? = null
    private var cachedCert: Certificate? = null

    private var pairingMdns: LocalAdbMdnsDiscovery? = null
    private var connectMdns: LocalAdbMdnsDiscovery? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val shellMutex = Mutex()
    private val watchdogScope = CoroutineScope(Dispatchers.IO)

    @Volatile
    private var lastConnectedPort: Int? = null

    @Volatile
    private var lastErrorDetail: String? = null

    @Volatile
    private var preferPtyShell: Boolean = false

    fun getLastConnectedPort(): Int? = lastConnectedPort
    fun getLastErrorDetail(): String? = lastErrorDetail

    data class ActiveNetworkInfo(
        val ipAddress: String?,
        val label: String,
        val isWifiConnected: Boolean
    )

    init {
        api = Build.VERSION.SDK_INT
        setTimeout(4_500L, TimeUnit.MILLISECONDS)
        setThrowOnUnauthorised(true)
        ensureKeyPairLoaded()
    }

    override fun getPrivateKey(): PrivateKey {
        ensureKeyPairLoaded()
        val bytes = requireNotNull(cachedPrivateKeyBytes)
        return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(bytes))
    }

    override fun getCertificate(): Certificate {
        ensureKeyPairLoaded()
        return requireNotNull(cachedCert)
    }

    override fun getDeviceName(): String = "HyperVN-htr"

    fun isConnectedSafe(): Boolean {
        return runCatching { isConnected }.getOrDefault(false)
    }

    fun getActiveNetworkInfo(): ActiveNetworkInfo {
        return runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork
            val caps = cm?.getNetworkCapabilities(network)
            val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            val isEthernet = caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            val lp = cm?.getLinkProperties(network)
            val activeIp = lp?.linkAddresses
                ?.mapNotNull { it.address as? Inet4Address }
                ?.firstOrNull { !it.isLoopbackAddress }
                ?.hostAddress
                ?: getLocalIpv4Addresses().firstOrNull { it != "127.0.0.1" }

            val label = when {
                isWifi -> "Wi-Fi"
                isEthernet -> "Mạng dây"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Dữ liệu di động"
                activeIp != null -> "Mạng cục bộ"
                else -> "Chưa kết nối Wi-Fi"
            }
            ActiveNetworkInfo(
                ipAddress = activeIp,
                label = label,
                isWifiConnected = isWifi || isEthernet
            )
        }.getOrDefault(
            ActiveNetworkInfo(
                ipAddress = getLocalIpv4Addresses().firstOrNull { it != "127.0.0.1" },
                label = "Mạng cục bộ",
                isWifiConnected = false
            )
        )
    }

    fun getLocalIpv4Addresses(): Set<String> {
        val result = LinkedHashSet<String>()
        result.add("127.0.0.1")
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address) {
                        addr.hostAddress?.let { result.add(it) }
                    }
                }
            }
        }
        return result
    }

    /**
     * Collects all normalized local IPv4 and IPv6 addresses (stripping %iface scope IDs)
     * so Android 14–17 & Wi-Fi 7 MLO mDNS announcements resolved over IPv6 are never dropped.
     */
    fun getLocalIpAddressesNormalized(): Set<String> {
        val result = LinkedHashSet<String>()
        result.add("127.0.0.1")
        result.add("::1")
        result.add("0:0:0:0:0:0:0:1")
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    when (addr) {
                        is Inet4Address -> addr.hostAddress?.let { result.add(normalizeIpForMatch(it)) }
                        is Inet6Address -> addr.hostAddress?.let { result.add(normalizeIpForMatch(it)) }
                    }
                }
            }
        }
        return result
    }

    private fun acquireMulticastLock() {
        runCatching {
            if (multicastLock == null) {
                val wifi = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                multicastLock = wifi?.createMulticastLock("hypervn_adb_mdns")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) {
                multicastLock?.acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
    }

    fun startMdnsDiscovery(
        onPairingFound: (host: String, port: Int) -> Unit,
        onConnectFound: (host: String, port: Int) -> Unit,
        onPairingLost: () -> Unit = {},
        onConnectLost: () -> Unit = {}
    ) {
        stopMdnsDiscovery()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        acquireMulticastLock()
        runCatching {
            pairingMdns = LocalAdbMdnsDiscovery(
                context = appContext,
                serviceType = AdbMdns.SERVICE_TYPE_TLS_PAIRING,
                localIpsProvider = ::getLocalIpAddressesNormalized,
                activeIpv4Provider = { getActiveNetworkInfo().ipAddress },
                onFound = onPairingFound,
                onLost = onPairingLost
            ).apply { start() }

            connectMdns = LocalAdbMdnsDiscovery(
                context = appContext,
                serviceType = AdbMdns.SERVICE_TYPE_TLS_CONNECT,
                localIpsProvider = ::getLocalIpAddressesNormalized,
                activeIpv4Provider = { getActiveNetworkInfo().ipAddress },
                onFound = onConnectFound,
                onLost = onConnectLost
            ).apply { start() }
        }
    }

    fun stopMdnsDiscovery() {
        runCatching { pairingMdns?.stop() }
        runCatching { connectMdns?.stop() }
        pairingMdns = null
        connectMdns = null
        releaseMulticastLock()
    }

    suspend fun discoverPairingEndpoint(timeoutMs: Long = 5500L): Pair<String, Int>? = withContext(Dispatchers.IO) {
        discoverEndpoint(AdbMdns.SERVICE_TYPE_TLS_PAIRING, timeoutMs)
    }

    suspend fun discoverConnectEndpoint(timeoutMs: Long = 5000L): Pair<String, Int>? = withContext(Dispatchers.IO) {
        discoverEndpoint(AdbMdns.SERVICE_TYPE_TLS_CONNECT, timeoutMs)
    }

    private suspend fun discoverEndpoint(serviceType: String, timeoutMs: Long): Pair<String, Int>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val deferred = CompletableDeferred<Pair<String, Int>>()
        var tempMdns: LocalAdbMdnsDiscovery? = null
        val wasHeld = multicastLock?.isHeld == true
        acquireMulticastLock()
        return try {
            tempMdns = LocalAdbMdnsDiscovery(
                context = appContext,
                serviceType = serviceType,
                localIpsProvider = ::getLocalIpAddressesNormalized,
                activeIpv4Provider = { getActiveNetworkInfo().ipAddress },
                onFound = { host, port ->
                    if (port in 1..65535 && !deferred.isCompleted) {
                        deferred.complete(host to port)
                    }
                }
            )
            tempMdns.start()
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { tempMdns?.stop() }
            if (!wasHeld) releaseMulticastLock()
        }
    }

    suspend fun pairWireless(port: Int, pairingCode: String, host: String? = null): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                "Gỡ lỗi không dây tích hợp yêu cầu Android 11 trở lên"
            }
            require(port in 1..65535) { "Cổng ghép nối không hợp lệ ($port)" }
            val cleanCode = pairingCode.filter { it.isDigit() }
            require(cleanCode.length == 6) { "Mã ghép nối phải gồm đúng 6 chữ số" }

            val candidates = buildLocalHostCandidates(
                preferredHost = host,
                activeIpv4 = getActiveNetworkInfo().ipAddress,
                localIpv4s = getLocalIpv4Addresses()
            )
            var paired = false
            var lastError: Throwable? = null
            for (candidate in candidates) {
                val ok = runCatching { pair(candidate, port, cleanCode) }
                    .onFailure { lastError = it }
                    .getOrDefault(false)
                if (ok) {
                    paired = true
                    lastErrorDetail = null
                    break
                }
            }
            if (!paired) {
                val friendly = formatPairingError(port, lastError)
                lastErrorDetail = friendly
                throw IllegalStateException(friendly)
            }
        }
    }

    private fun formatPairingError(port: Int, err: Throwable?): String {
        val raw = err?.message.orEmpty()
        val lower = raw.lowercase()
        return when {
            err is ConnectException || lower.contains("refused") || lower.contains("econnrefused") ->
                "Cổng ghép nối $port đã đóng hoặc không khớp. Đừng thoát khỏi hộp thoại 'Ghép nối bằng mã' — hãy nhập 6 số qua thanh thông báo hoặc chia đôi màn hình."
            lower.contains("exchanging message") || lower.contains("peer info") || lower.contains("invalidciphertext") ->
                "Sai mã ghép nối 6 số (cổng $port). Kiểm tra lại 6 chữ số đang hiển thị trên màn hình."
            raw.isNotBlank() ->
                "Ghép nối thất bại ($raw). Kiểm tra lại mã 6 số đang hiển thị trên màn hình."
            else ->
                "Ghép nối thất bại trên cổng $port. Kiểm tra lại mã 6 số đang hiển thị trên màn hình."
        }
    }

    suspend fun connectWireless(port: Int? = null, host: String? = null): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (isConnectedSafe()) {
                lastErrorDetail = null
                return@runCatching
            }
            runCatching { disconnect() }

            val netIp = getActiveNetworkInfo().ipAddress
            val localIpv4s = getLocalIpv4Addresses()
            var pairingRequiredError: Throwable? = null

            suspend fun tryCandidates(targetPort: Int, preferredHost: String?): Boolean {
                if (targetPort !in 1..65535) return false
                val candidates = buildLocalHostCandidates(preferredHost, netIp, localIpv4s)
                for (candidate in candidates) {
                    val res = runCatching { connect(candidate, targetPort) }
                    val err = res.exceptionOrNull()
                    if (err is AdbPairingRequiredException || err is AdbAuthenticationFailedException) {
                        pairingRequiredError = err
                        return false
                    }
                    if (err != null) {
                        lastErrorDetail = "${candidate}:$targetPort -> ${err.javaClass.simpleName}: ${err.message}"
                    }
                    if (res.getOrDefault(false) && isConnectedSafe()) {
                        lastConnectedPort = targetPort
                        preferPtyShell = false
                        lastErrorDetail = null
                        return true
                    }
                }
                return false
            }

            if (port != null && tryCandidates(port, host)) {
                return@runCatching
            }

            val discoveredTls = discoverConnectEndpoint(3_500L)
            if (discoveredTls != null && tryCandidates(discoveredTls.second, discoveredTls.first)) {
                return@runCatching
            }

            val discoveredTcp = discoverEndpoint(AdbMdns.SERVICE_TYPE_ADB, 1_500L)
            if (discoveredTcp != null && tryCandidates(discoveredTcp.second, discoveredTcp.first)) {
                return@runCatching
            }

            val autoOk = runCatching { autoConnect(appContext, 2_500L) }
                .onFailure { err ->
                    if (err is AdbPairingRequiredException || err is AdbAuthenticationFailedException) {
                        pairingRequiredError = err
                    } else {
                        lastErrorDetail = "autoConnect -> ${err.javaClass.simpleName}: ${err.message}"
                    }
                }
                .getOrDefault(false)
            if (autoOk && isConnectedSafe()) {
                preferPtyShell = false
                lastErrorDetail = null
                return@runCatching
            }

            if (tryCandidates(5555, "127.0.0.1")) {
                return@runCatching
            }

            if (pairingRequiredError != null) {
                val msg = "Thiết bị chưa ủy quyền khóa ADB. Hãy ghép nối lại bằng mã 6 số mới."
                lastErrorDetail = msg
                throw IllegalStateException(msg)
            }

            val fallbackMsg = "Chưa tự kết nối được ADB không dây. Hãy đảm bảo Gỡ lỗi không dây đang bật trên cùng mạng Wi-Fi."
            if (lastErrorDetail.isNullOrBlank()) lastErrorDetail = fallbackMsg
            throw IllegalStateException(fallbackMsg)
        }
    }

    suspend fun execShell(command: String, timeoutMs: Long = 20_000L): Pair<Int, String> {
        if (!isConnectedSafe()) {
            val prefs = AppPreferencesStore(appContext)
            if (prefs.hasEverPairedAdb()) {
                tryAutoReconnect(prefs.getLastAdbConnectPort())
            }
        }
        val firstAttempt = execShellLocked(command, timeoutMs)
        if (firstAttempt.first == -1 && shouldRetryDroppedSocket(firstAttempt.second, isConnectedSafe())) {
            runCatching { disconnect() }
            val prefs = AppPreferencesStore(appContext)
            if (prefs.hasEverPairedAdb() && tryAutoReconnect(prefs.getLastAdbConnectPort())) {
                return execShellLocked(command, timeoutMs)
            }
        }
        return firstAttempt
    }

    private suspend fun execShellLocked(command: String, timeoutMs: Long): Pair<Int, String> =
        shellMutex.withLock {
            withContext(Dispatchers.IO) {
                if (!isConnectedSafe()) {
                    return@withContext Pair(-1, "ADB tích hợp chưa kết nối")
                }

                val nonce = "${System.nanoTime()}"
                var activeStream: AdbStream? = null
                val timedOut = AtomicBoolean(false)

                val watchdog = watchdogScope.launch {
                    delay(timeoutMs)
                    timedOut.set(true)
                    runCatching { activeStream?.close() }
                }

                try {
                    var usePty = preferPtyShell
                    val stream = if (!usePty) {
                        try {
                            openStream("exec:sh")
                        } catch (_: ConnectException) {
                            preferPtyShell = true
                            usePty = true
                            openStream("shell:")
                        }
                    } else {
                        openStream("shell:")
                    }
                    activeStream = stream

                    val script = buildFramedShellScript(command, nonce, isPty = usePty)
                    val scriptBytes = script.toByteArray(StandardCharsets.UTF_8)

                    stream.openOutputStream().let { output ->
                        var offset = 0
                        val writeChunk = 8_192
                        while (offset < scriptBytes.size) {
                            val end = (offset + writeChunk).coerceAtMost(scriptBytes.size)
                            output.write(scriptBytes, offset, end - offset)
                            offset = end
                        }
                        output.flush()
                    }

                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(4096)
                    val nonceTail = nonce.takeLast(8)
                    var readErr: IOException? = null

                    val input = stream.openInputStream()
                    while (true) {
                        val read = try {
                            input.read(buf)
                        } catch (ioe: IOException) {
                            readErr = ioe
                            break
                        }
                        if (read <= 0) break
                        out.write(buf, 0, read)

                        val curBytes = out.toByteArray()
                        val checkLen = curBytes.size.coerceAtMost(256)
                        val tail = String(curBytes, curBytes.size - checkLen, checkLen, StandardCharsets.UTF_8)
                        if (tail.contains(nonceTail) && findCompletedSentinelOffset(tail, nonce) != null) {
                            break
                        }
                    }

                    val raw = out.toString(StandardCharsets.UTF_8.name())
                    val parsed = parseFramedShellOutput(raw, nonce)
                    if (parsed != null) {
                        return@withContext parsed
                    }
                    if (timedOut.get()) {
                        return@withContext Pair(-1, "Lệnh ADB quá thời gian chờ (${timeoutMs / 1000}s)")
                    }
                    if (readErr != null && raw.isBlank()) {
                        return@withContext Pair(-1, readErr.message ?: "Lỗi đọc luồng ADB")
                    }
                    val cleaned = raw.replace("\r\n", "\n").replace("\r", "").trim()
                    if (cleaned.isNotEmpty()) {
                        Pair(0, cleaned)
                    } else {
                        Pair(-1, "Luồng ADB kết thúc bất ngờ")
                    }
                } catch (err: Throwable) {
                    if (timedOut.get()) {
                        Pair(-1, "Lệnh ADB quá thời gian chờ (${timeoutMs / 1000}s)")
                    } else {
                        Pair(-1, err.message ?: "Lỗi thực thi lệnh ADB tích hợp")
                    }
                } finally {
                    watchdog.cancel()
                    runCatching { activeStream?.close() }
                }
            }
        }

    suspend fun exists(path: String): Boolean {
        val (code, _) = execShell("[ -e ${shellQuote(path)} ]")
        return code == 0
    }

    suspend fun isDirectory(path: String): Boolean {
        val (code, _) = execShell("[ -d ${shellQuote(path)} ]")
        return code == 0
    }

    suspend fun listFiles(dirPath: String): List<String> {
        val q = shellQuote(dirPath)
        val (code, out) = execShell("for f in $q/*; do [ -e \"\$f\" ] && printf '%s\\n' \"\$f\"; done")
        if (code != 0 || out.isBlank()) return emptyList()
        return out.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.sorted().toList()
    }

    suspend fun fileSize(path: String): Long {
        val (code, out) = execShell("stat -c %s ${shellQuote(path)} 2>/dev/null || wc -c < ${shellQuote(path)}")
        if (code != 0) return 0L
        return out.trim().toLongOrNull() ?: 0L
    }

    suspend fun fileSizeAndSha1(path: String): Pair<Long, String>? {
        val q = shellQuote(path)
        val (code, out) = execShell(
            "sz=\$(stat -c %s $q 2>/dev/null || wc -c < $q); " +
                "h=\$(sha1sum $q 2>/dev/null | cut -d' ' -f1); " +
                "printf '%s|%s\\n' \"\$sz\" \"\$h\"",
            timeoutMs = 20_000L
        )
        if (code != 0) return null
        val line = out.lineSequence().map { it.trim() }.lastOrNull { it.contains('|') } ?: return null
        val pipe = line.lastIndexOf('|')
        val size = line.substring(0, pipe).trim().toLongOrNull() ?: return null
        val sha1 = line.substring(pipe + 1).trim().lowercase()
        if (size < 0L || sha1.length != 40 || !sha1.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return size to sha1
    }

    suspend fun pullFileToLocal(srcPath: String, destFile: File): Boolean = withContext(Dispatchers.IO) {
        val extDir = appContext.getExternalFilesDir(null) ?: return@withContext false
        extDir.mkdirs()
        val staged = File(extDir, "adb_pull_${System.nanoTime()}.tmp")
        try {
            val qExt = shellQuote(extDir.absolutePath)
            val qSrc = shellQuote(srcPath)
            val qStaged = shellQuote(staged.absolutePath)
            val (code, _) = execShell(
                "mkdir -p $qExt 2>/dev/null; " +
                    "(cp -f $qSrc $qStaged 2>/dev/null || cat $qSrc > $qStaged 2>/dev/null) " +
                    "&& { chmod 664 $qStaged 2>/dev/null || true; }",
                timeoutMs = 60_000L
            )
            if (code == 0 && staged.isFile && staged.canRead()) {
                destFile.parentFile?.mkdirs()
                if (destFile.exists()) destFile.delete()
                if (staged.parentFile == destFile.parentFile && staged.renameTo(destFile)) {
                    return@withContext true
                }
                staged.inputStream().use { input ->
                    destFile.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                return@withContext true
            }
            val sz = fileSize(srcPath)
            if (sz in 1L..(16L * 1024L * 1024L)) {
                val b64Bytes = readFileViaBase64(srcPath)
                if (b64Bytes != null && b64Bytes.isNotEmpty()) {
                    destFile.parentFile?.mkdirs()
                    destFile.writeBytes(b64Bytes)
                    return@withContext true
                }
            }
            false
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { if (staged.exists()) staged.delete() }
        }
    }

    suspend fun pushLocalFileAtomic(srcFile: File, destPath: String): Boolean = withContext(Dispatchers.IO) {
        if (!srcFile.isFile) return@withContext false
        val parent = File(destPath).parent ?: return@withContext false
        val tmpBin = "$destPath.hypervi-tmp"
        val extDir = appContext.getExternalFilesDir(null) ?: return@withContext false
        extDir.mkdirs()
        val srcCanonical = runCatching { srcFile.canonicalPath }.getOrDefault(srcFile.absolutePath)
        val extCanonical = runCatching { extDir.canonicalPath }.getOrDefault(extDir.absolutePath)
        val needsStage = !srcCanonical.startsWith(extCanonical)
        val staged = if (needsStage) File(extDir, "adb_push_${System.nanoTime()}.tmp") else srcFile
        try {
            if (needsStage) {
                srcFile.inputStream().use { input ->
                    staged.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
            }
            staged.setReadable(true, false)
            val qParent = shellQuote(parent)
            val qStaged = shellQuote(staged.absolutePath)
            val qTmp = shellQuote(tmpBin)
            val qDest = shellQuote(destPath)
            val cmd = "mkdir -p $qParent " +
                "&& { chmod 775 $qParent 2>/dev/null || true; } " +
                "&& (cp -f $qStaged $qTmp 2>/dev/null || cat $qStaged > $qTmp 2>/dev/null) " +
                "&& { chmod 664 $qTmp 2>/dev/null || true; } " +
                "&& mv -f $qTmp $qDest"
            val (code, _) = execShell(cmd, timeoutMs = 60_000L)
            code == 0
        } catch (_: Throwable) {
            false
        } finally {
            if (needsStage) {
                runCatching { staged.delete() }
            }
        }
    }

    private suspend fun readFileViaBase64(path: String): ByteArray? {
        val qPath = shellQuote(path)
        val (code, out) = execShell("(base64 $qPath 2>/dev/null || toybox base64 $qPath 2>/dev/null)", timeoutMs = 45_000L)
        if (code != 0) return null
        if (out.trim().isEmpty()) {
            return if (fileSize(path) == 0L) ByteArray(0) else null
        }
        return decodeBase64Payload(out)
    }

    suspend fun readFile(path: String): ByteArray? = withContext(Dispatchers.IO) {
        val extDir = appContext.getExternalFilesDir(null)
        if (extDir != null) {
            extDir.mkdirs()
            val staged = File(extDir, "adb_read_${System.nanoTime()}.tmp")
            try {
                val qExt = shellQuote(extDir.absolutePath)
                val qSrc = shellQuote(path)
                val qStaged = shellQuote(staged.absolutePath)
                val (code, _) = execShell(
                    "mkdir -p $qExt 2>/dev/null; " +
                        "(cp -f $qSrc $qStaged 2>/dev/null || cat $qSrc > $qStaged 2>/dev/null) " +
                        "&& { chmod 664 $qStaged 2>/dev/null || true; }",
                    timeoutMs = 30_000L
                )
                if (code == 0 && staged.isFile && staged.canRead() && staged.length() <= 64L * 1024L * 1024L) {
                    return@withContext staged.readBytes()
                }
            } catch (_: Throwable) {
                // Fall through to base64
            } finally {
                runCatching { if (staged.exists()) staged.delete() }
            }
        }
        readFileViaBase64(path)
    }

    suspend fun readTextFile(path: String): String? = withContext(Dispatchers.IO) {
        readFile(path)?.toString(StandardCharsets.UTF_8)?.let { return@withContext it }
        val (code, out) = execShell("cat ${shellQuote(path)} 2>/dev/null", timeoutMs = 20_000L)
        if (code == 0 && out.isNotEmpty()) out else null
    }

    suspend fun writeFileAtomic(destPath: String, data: ByteArray): Boolean {
        val parent = File(destPath).parent ?: return false
        val tmpBin = "$destPath.hypervi-tmp"

        // Fast path for payloads > 16 KB: stage in app external files dir (readable by UID 2000 shell)
        // and copy natively in 1 shell command — much faster than chunked Base64.
        if (data.size > 16_000) {
            val extDir = appContext.getExternalFilesDir(null)
            if (extDir != null) {
                extDir.mkdirs()
                val staged = File(extDir, "adb_stage_${System.nanoTime()}.tmp")
                try {
                    staged.writeBytes(data)
                    staged.setReadable(true, false)
                    val qParent = shellQuote(parent)
                    val qStaged = shellQuote(staged.absolutePath)
                    val qTmp = shellQuote(tmpBin)
                    val qDest = shellQuote(destPath)
                    val fastCmd = "mkdir -p $qParent " +
                        "&& { chmod 775 $qParent 2>/dev/null || true; } " +
                        "&& (cp -f $qStaged $qTmp 2>/dev/null || cat $qStaged > $qTmp 2>/dev/null) " +
                        "&& chmod 664 $qTmp " +
                        "&& mv -f $qTmp $qDest"
                    val (fastCode, _) = execShell(fastCmd, timeoutMs = 30_000L)
                    if (fastCode == 0) return true
                } catch (_: Throwable) {
                    // Fall through to chunked Base64 fallback
                } finally {
                    runCatching { staged.delete() }
                }
            }
        }

        val tmpB64 = "$destPath.hypervi-b64"
        val b64 = Base64.encodeToString(data, Base64.NO_WRAP)

        val (mkdirCode, _) = execShell(
            "mkdir -p ${shellQuote(parent)} && { chmod 775 ${shellQuote(parent)} 2>/dev/null || true; } && : > ${shellQuote(tmpB64)}"
        )
        if (mkdirCode != 0) return false

        val chunkSize = 8_000
        var offset = 0
        while (offset < b64.length) {
            val end = (offset + chunkSize).coerceAtMost(b64.length)
            val chunk = b64.substring(offset, end)
            val (c, _) = execShell("printf '%s' ${shellQuote(chunk)} >> ${shellQuote(tmpB64)}")
            if (c != 0) {
                execShell("rm -f ${shellQuote(tmpB64)}")
                return false
            }
            offset = end
        }

        val decodeCmd = "base64 -d ${shellQuote(tmpB64)} > ${shellQuote(tmpBin)} " +
            "&& chmod 664 ${shellQuote(tmpBin)} " +
            "&& mv -f ${shellQuote(tmpBin)} ${shellQuote(destPath)} " +
            "&& rm -f ${shellQuote(tmpB64)}"
        val (finalCode, _) = execShell(decodeCmd)
        return finalCode == 0
    }

    suspend fun copyFile(srcPath: String, destPath: String): Boolean {
        val parent = File(destPath).parent ?: return false
        val (code, _) = execShell(
            "mkdir -p ${shellQuote(parent)} && { chmod 775 ${shellQuote(parent)} 2>/dev/null || true; } " +
                "&& cp -f ${shellQuote(srcPath)} ${shellQuote(destPath)} " +
                "&& { chmod 664 ${shellQuote(destPath)} 2>/dev/null || true; }"
        )
        return code == 0
    }

    suspend fun deleteFile(path: String): Boolean {
        val (code, _) = execShell("rm -f ${shellQuote(path)}")
        return code == 0
    }

    suspend fun deleteDirectoryRecursive(dirPath: String): Boolean {
        val norm = dirPath.replace('\\', '/').trimEnd('/')
        if (norm.contains("..") || norm.isEmpty()) return false
        val extRoot = appContext.getExternalFilesDir(null)?.absolutePath?.replace('\\', '/')?.trimEnd('/')
        val cacheRoot = appContext.cacheDir?.absolutePath?.replace('\\', '/')?.trimEnd('/')
        val underAllBackup = norm.startsWith("/storage/emulated/0/MIUI/backup/AllBackup/") &&
            norm.removePrefix("/storage/emulated/0/MIUI/backup/AllBackup/").isNotBlank()
        val underAppExt = extRoot != null && norm.startsWith("$extRoot/")
        val underAppCache = cacheRoot != null && norm.startsWith("$cacheRoot/")
        if (!underAllBackup && !underAppExt && !underAppCache) return false

        val (code, _) = execShell("rm -rf ${shellQuote(norm)}")
        return code == 0
    }

    suspend fun tryAutoReconnect(lastPort: Int? = null): Boolean = withContext(Dispatchers.IO) {
        if (isConnectedSafe()) return@withContext true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext false
        val wasHeld = multicastLock?.isHeld == true
        acquireMulticastLock()
        try {
            runCatching {
                runCatching { disconnect() }
                val candidatePort = lastPort ?: lastConnectedPort
                val netIp = getActiveNetworkInfo().ipAddress
                val localIpv4s = getLocalIpv4Addresses()

                if (candidatePort != null && candidatePort in 1..65535) {
                    val hosts = buildLocalHostCandidates(null, netIp, localIpv4s)
                    for (host in hosts) {
                        if (runCatching { connect(host, candidatePort) }.getOrDefault(false) && isConnectedSafe()) {
                            lastConnectedPort = candidatePort
                            preferPtyShell = false
                            lastErrorDetail = null
                            return@runCatching true
                        }
                    }
                }

                val discovered = discoverConnectEndpoint(2_500L)
                if (discovered != null) {
                    val hosts = buildLocalHostCandidates(discovered.first, netIp, localIpv4s)
                    for (host in hosts) {
                        if (runCatching { connect(host, discovered.second) }.getOrDefault(false) && isConnectedSafe()) {
                            lastConnectedPort = discovered.second
                            preferPtyShell = false
                            lastErrorDetail = null
                            return@runCatching true
                        }
                    }
                }

                if (runCatching { autoConnect(appContext, 2_000L) }.getOrDefault(false) && isConnectedSafe()) {
                    preferPtyShell = false
                    lastErrorDetail = null
                    return@runCatching true
                }

                if (runCatching { connect("127.0.0.1", 5555) }.getOrDefault(false) && isConnectedSafe()) {
                    lastConnectedPort = 5555
                    preferPtyShell = false
                    lastErrorDetail = null
                    return@runCatching true
                }
                false
            }.getOrDefault(false)
        } finally {
            if (!wasHeld) releaseMulticastLock()
        }
    }

    private fun ensureKeyPairLoaded() {
        if (cachedPrivateKeyBytes != null && cachedCert != null) return
        if (privateKeyFile.isFile && certFile.isFile) {
            runCatching {
                val keyBytes = privateKeyFile.readBytes()
                val kf = KeyFactory.getInstance("RSA")
                // Validate key bytes before caching
                kf.generatePrivate(PKCS8EncodedKeySpec(keyBytes))
                val cf = CertificateFactory.getInstance("X.509")
                val cert = cf.generateCertificate(ByteArrayInputStream(certFile.readBytes()))
                cachedPrivateKeyBytes = keyBytes
                cachedCert = cert
                return
            }
        }
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val kp = kpg.generateKeyPair()

        val now = System.currentTimeMillis()
        val subject = X500Name("CN=HyperVN, O=htr, C=VN")
        val builder = JcaX509v3CertificateBuilder(
            subject,
            BigInteger.valueOf(now),
            Date(now - 86_400_000L),
            Date(now + 10L * 365L * 86_400_000L),
            subject,
            kp.public
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(kp.private)
        val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))

        val encodedKey = kp.private.encoded
        privateKeyFile.writeBytes(encodedKey)
        certFile.writeBytes(cert.encoded)
        cachedPrivateKeyBytes = encodedKey
        cachedCert = cert
    }

    companion object {
        @Volatile
        private var instance: EmbeddedAdbManager? = null

        fun getInstance(context: Context): EmbeddedAdbManager {
            return instance ?: synchronized(this) {
                instance ?: EmbeddedAdbManager(context.applicationContext).also { instance = it }
            }
        }

        fun shellQuote(value: String): String {
            return "'" + value.replace("'", "'\"'\"'") + "'"
        }

        fun decodeBase64Payload(raw: String): ByteArray? {
            val linePattern = Regex("^[A-Za-z0-9+/=]+$")
            val joined = raw
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && linePattern.matches(it) }
                .joinToString("")
            if (joined.length < 4) return null
            val padded = when (joined.length % 4) {
                0 -> joined
                2 -> "$joined=="
                3 -> "$joined="
                else -> return null
            }
            return runCatching { java.util.Base64.getDecoder().decode(padded) }.getOrNull()
        }

        fun normalizeIpForMatch(rawIp: String): String {
            return rawIp.trim()
                .removePrefix("[")
                .removeSuffix("]")
                .substringBefore('%')
                .lowercase()
        }

        fun isOwnLocalMdnsAddress(rawHostAddress: String?, normalizedLocalIps: Set<String>): Boolean {
            if (rawHostAddress.isNullOrBlank()) return true
            val norm = normalizeIpForMatch(rawHostAddress)
            if (norm.isEmpty()) return true
            return norm in normalizedLocalIps
        }

        fun selectPreferredLocalConnectHost(rawMdnsHost: String?, activeIpv4: String?): String {
            if (!activeIpv4.isNullOrBlank() && !activeIpv4.contains(':')) {
                return activeIpv4
            }
            val cleaned = rawMdnsHost?.let(::normalizeIpForMatch).orEmpty()
            return if (cleaned.isNotEmpty() && !cleaned.contains(':')) {
                cleaned
            } else {
                "127.0.0.1"
            }
        }

        /**
         * Orders local connection candidates with `127.0.0.1` FIRST (sub-2ms loopback connect/refuse,
         * immune to Wi-Fi AP isolation), followed only by validated local IPv4 addresses.
         */
        fun buildLocalHostCandidates(
            preferredHost: String?,
            activeIpv4: String?,
            localIpv4s: Set<String>
        ): List<String> {
            val result = LinkedHashSet<String>()
            result.add("127.0.0.1")
            val normLocal = localIpv4s.map(::normalizeIpForMatch).toSet()
            listOfNotNull(preferredHost, activeIpv4).forEach { raw ->
                val clean = normalizeIpForMatch(raw)
                if (clean.isNotEmpty() && !clean.contains(':') && clean in normLocal) {
                    result.add(clean)
                }
            }
            return result.toList()
        }

        fun buildFramedShellScript(command: String, nonce: String, isPty: Boolean): String {
            val cleanCmd = command.replace("\r\n", "\n").trimEnd('\n')
            val eofTag = "__HV_EOF_${nonce}__"
            val beginTag = "__HV_BEGIN_${nonce}__"
            val rcTag = "__HV_RC_${nonce}__"
            return buildString {
                if (isPty) append("stty -echo 2>/dev/null\n")
                append("__hv_cmd=\$(cat <<'$eofTag'\n")
                append(cleanCmd).append('\n')
                append("$eofTag\n)\n")
                append("printf '\\n%s\\n' '$beginTag'\n")
                append("(eval \"\$__hv_cmd\") </dev/null 2>&1\n")
                append("printf '\\n%s:%d\\n' '$rcTag' \$?\n")
                append("exit\n")
            }
        }

        fun findCompletedSentinelOffset(rawText: String, nonce: String): Pair<Int, Int>? {
            val rcTag = "__HV_RC_${nonce}__"
            val regex = Regex("(?:^|\\n)${Regex.escape(rcTag)}:(-?\\d+)\\r?\\n")
            val match = regex.findAll(rawText).lastOrNull() ?: return null
            val exitCode = match.groupValues[1].toIntOrNull() ?: 0
            val startIdx = if (rawText[match.range.first] == '\n') match.range.first + 1 else match.range.first
            return startIdx to exitCode
        }

        fun parseFramedShellOutput(rawText: String, nonce: String): Pair<Int, String>? {
            val normalized = rawText.replace("\r\n", "\n").replace("\r", "")
            val rcTag = "__HV_RC_${nonce}__"
            val beginTag = "__HV_BEGIN_${nonce}__"
            val rcRegex = Regex("(?:^|\\n)${Regex.escape(rcTag)}:(-?\\d+)(?:\\n|$)")
            val rcMatch = rcRegex.findAll(normalized).lastOrNull() ?: return null
            val exitCode = rcMatch.groupValues[1].toIntOrNull() ?: 0
            val beforeSentinel = normalized.substring(0, rcMatch.range.first)

            val beginRegex = Regex("(?:^|\\n)${Regex.escape(beginTag)}\\n")
            val beginMatch = beginRegex.findAll(beforeSentinel).lastOrNull()
            val body = if (beginMatch != null) {
                beforeSentinel.substring(beginMatch.range.last + 1)
            } else {
                beforeSentinel
            }
            return exitCode to body.trimEnd('\n', '\r')
        }

        fun shouldRetryDroppedSocket(message: String, stillConnected: Boolean): Boolean {
            val m = message.lowercase()
            if (m.contains("quá thời gian") || m.contains("timeout") || m.contains("permission")) {
                return false
            }
            if (!stillConnected) return true
            return m.contains("broken pipe") ||
                m.contains("connection reset") ||
                m.contains("not connected") ||
                m.contains("software caused connection abort") ||
                m.contains("chưa kết nối")
        }
    }
}
