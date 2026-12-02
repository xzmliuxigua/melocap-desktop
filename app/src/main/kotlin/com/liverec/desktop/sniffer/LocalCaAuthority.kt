package com.liverec.desktop.sniffer

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.sun.jna.Platform
import com.sun.jna.platform.win32.Crypt32Util
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.InetAddress
import java.nio.charset.Charset
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * 纯 JDK 21 零第三方依赖本机根证书与按域名动态签发中心。
 *
 * 安全设计：
 * - 每台电脑在 `~/.liverec/certs/` 独立随机生成 2048 位 RSA 根证书与私钥（有效期 2 年）；
 * - PKCS12 密钥库口令随机生成并通过 Windows DPAPI (`Crypt32Util`) 仅对当前本机用户加密保护；
 * - 动态签发单域名叶证书仅缓存在内存中；
 * - 通过 JDK 原生 `Windows-ROOT` (`SunMSCAPI`) 检测系统信任状态，并借助 `certutil -user`
 *   实现无需管理员权限的当前用户级一键安装与一键卸载（独立守护线程排空输出确保超时保护生效）。
 */
class LocalCaAuthority(
    private val certDir: File = defaultCertDir(),
) {
    private val lock = Any()
    private val random = SecureRandom()

    @Volatile
    private var caCert: X509Certificate? = null

    @Volatile
    private var caPrivateKey: PrivateKey? = null

    @Volatile
    private var caKeyId: ByteArray? = null

    // 复用单会话叶证书 RSA 密钥对，使按域名动态签发从 ~200ms 降至 <3ms
    private val leafKeyPair: KeyPair by lazy { generateRsaKeyPair() }
    private val leafSslContexts = ConcurrentHashMap<String, SSLContext>()

    fun caCertFile(): File = File(certDir, CA_CRT_FILE_NAME)

    private fun caKeyStoreFile(): File = File(certDir, CA_P12_FILE_NAME)

    private fun caPasswordFile(): File = File(certDir, CA_KEY_FILE_NAME)

    fun caCertificate(): X509Certificate {
        ensureCaLoaded()
        return checkNotNull(caCert)
    }

    fun ensureCaLoaded() {
        if (caCert != null && caPrivateKey != null && caCertFile().isFile) return
        synchronized(lock) {
            if (caCert != null && caPrivateKey != null && caCertFile().isFile) return
            certDir.mkdirs()
            val p12 = caKeyStoreFile()
            if (p12.isFile && p12.length() > 0L) {
                val loaded = runCatching { loadExistingCa(p12) }.getOrNull()
                if (loaded != null) {
                    caCert = loaded.first
                    caPrivateKey = loaded.second
                    caKeyId = computeKeyId(loaded.first.publicKey)
                    if (!caCertFile().isFile) {
                        writePemAtomically(caCertFile(), loaded.first)
                    }
                    return
                }
            }

            val kp = generateRsaKeyPair()
            val keyId = computeKeyId(kp.public)
            val now = Instant.now()
            val cert = buildRootCaCertificate(
                keyPair = kp,
                keyId = keyId,
                notBefore = now.minus(1, ChronoUnit.DAYS),
                notAfter = now.plus(CA_VALIDITY_DAYS, ChronoUnit.DAYS),
            )
            val password = createAndSaveRandomPassword(caPasswordFile())
            saveCaFiles(p12, caCertFile(), cert, kp.private, password)
            caCert = cert
            caPrivateKey = kp.private
            caKeyId = keyId
            leafSslContexts.clear()
            AppLog.i(TAG, "已生成本机专属抓流根证书：${caCertFile().absolutePath}")
        }
    }

    fun issueLeafCert(hostname: String): Pair<X509Certificate, PrivateKey> {
        ensureCaLoaded()
        val host = hostname.trim().lowercase(Locale.ROOT)
        val now = Instant.now()
        val leaf = buildLeafCertificate(
            hostname = host,
            leafPublicKey = leafKeyPair.public,
            caPrivateKey = checkNotNull(caPrivateKey),
            caKeyId = checkNotNull(caKeyId),
            notBefore = now.minus(1, ChronoUnit.DAYS),
            notAfter = now.plus(365, ChronoUnit.DAYS),
        )
        return leaf to leafKeyPair.private
    }

    fun sslContextForHost(hostname: String): SSLContext {
        val host = hostname.trim().lowercase(Locale.ROOT)
        leafSslContexts[host]?.let { return it }
        if (leafSslContexts.size >= MAX_CACHED_LEAF_CONTEXTS) {
            leafSslContexts.clear()
        }
        return leafSslContexts.computeIfAbsent(host) {
            val (leaf, leafKey) = issueLeafCert(it)
            val root = caCertificate()
            val ks = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry("leaf", leafKey, LEAF_KS_PASSWORD, arrayOf(leaf, root))
            }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                init(ks, LEAF_KS_PASSWORD)
            }
            SSLContext.getInstance("TLS").apply {
                init(kmf.keyManagers, null, random)
            }
        }
    }

    fun isTrustedInWindowsRoot(): Boolean {
        if (!Platform.isWindows()) return false
        return runCatching {
            val targetFp = sha256Hex(caCertificate())
            val ks = KeyStore.getInstance("Windows-ROOT")
            ks.load(null, null)
            val aliases = ks.aliases()
            while (aliases.hasMoreElements()) {
                val alias = aliases.nextElement()
                val cert = ks.getCertificate(alias) as? X509Certificate ?: continue
                if (sha256Hex(cert).equals(targetFp, ignoreCase = true)) {
                    return@runCatching true
                }
            }
            false
        }.getOrElse { e ->
            AppLog.w(TAG, "读取 Windows 根证书库失败：${e.message}")
            false
        }
    }

    fun installToWindowsUserRoot(): Pair<Boolean, String> {
        if (!Platform.isWindows()) {
            return false to "仅 Windows 系统支持自动安装本机根证书"
        }
        ensureCaLoaded()
        if (isTrustedInWindowsRoot()) {
            return true to "本机根证书已处于受信任状态"
        }
        val crt = caCertFile()
        val (finished, output, err) = runCertUtil(
            args = listOf("certutil", "-user", "-addstore", "Root", crt.absolutePath),
            timeoutSeconds = 60L,
        )
        if (err != null) return false to "调用 certutil 安装证书失败：$err"
        if (!finished) {
            return false to "证书安装确认超时，请重试并在弹出的 Windows 安全提示中点击「是」"
        }
        val trusted = isTrustedInWindowsRoot()
        return if (trusted) {
            true to "本机根证书安装成功，现在可以一键监听视频号直播"
        } else {
            val reason = output.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty()
            false to if (reason.isNotBlank()) "未完成证书信任：$reason" else "已取消证书安装，视频号 HTTPS 流需要信任本机证书后才能识别"
        }
    }

    fun uninstallFromWindowsUserRoot(): Pair<Boolean, String> {
        if (!Platform.isWindows()) {
            return false to "仅 Windows 系统支持自动卸载本机根证书"
        }
        ensureCaLoaded()
        val thumbprint = sha1Hex(caCertificate())
        val (finished, _, err) = runCertUtil(
            args = listOf("certutil", "-user", "-delstore", "Root", thumbprint),
            timeoutSeconds = 20L,
        )
        if (err != null) return false to "卸载证书失败：$err"
        if (!finished) return false to "卸载证书操作超时，请重试"
        val stillTrusted = isTrustedInWindowsRoot()
        return if (!stillTrusted) {
            true to "已从当前用户受信任根证书库移除本机抓流证书"
        } else {
            false to "移除证书未完全生效，请在 Windows 证书管理器 (certmgr.msc) 中检查"
        }
    }

    /** 独立守护线程排空子进程输出，确保 `waitFor(timeout)` 绝不被管道读操作阻塞失效。 */
    private fun runCertUtil(args: List<String>, timeoutSeconds: Long): Triple<Boolean, String, String?> {
        return try {
            val proc = ProcessBuilder(args).redirectErrorStream(true).start()
            val outBuf = StringBuilder()
            val reader = Thread({
                runCatching {
                    proc.inputStream.bufferedReader(Charset.defaultCharset()).useLines { lines ->
                        lines.forEach { line ->
                            if (outBuf.length < 4096) {
                                outBuf.append(line).append('\n')
                            }
                        }
                    }
                }
            }, "certutil-output-drain").apply {
                isDaemon = true
                start()
            }
            val finished = proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
            }
            runCatching { reader.join(500L) }
            Triple(finished, outBuf.toString().trim(), null)
        } catch (e: Exception) {
            Triple(false, "", e.message ?: e.javaClass.simpleName)
        }
    }

    private fun createAndSaveRandomPassword(keyFile: File): CharArray {
        val raw = ByteArray(32).also { random.nextBytes(it) }
        val passString = Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
        val passBytes = passString.toByteArray(Charsets.UTF_8)
        val stored = if (Platform.isWindows()) {
            runCatching { Crypt32Util.cryptProtectData(passBytes) }.getOrElse { passBytes }
        } else {
            passBytes
        }
        writeBytesAtomically(keyFile, stored)
        return passString.toCharArray()
    }

    private fun readSavedPassword(keyFile: File): CharArray? {
        if (!keyFile.isFile || keyFile.length() <= 0L) return null
        val stored = runCatching { keyFile.readBytes() }.getOrNull() ?: return null
        val raw = if (Platform.isWindows()) {
            runCatching { Crypt32Util.cryptUnprotectData(stored) }.getOrElse { stored }
        } else {
            stored
        }
        return String(raw, Charsets.UTF_8).takeIf { it.isNotBlank() }?.toCharArray()
    }

    private fun loadExistingCa(p12File: File): Pair<X509Certificate, PrivateKey>? {
        val password = readSavedPassword(caPasswordFile()) ?: return null
        val ks = KeyStore.getInstance("PKCS12")
        p12File.inputStream().use { ks.load(it, password) }
        val cert = ks.getCertificate(CA_ALIAS) as? X509Certificate ?: return null
        val key = ks.getKey(CA_ALIAS, password) as? PrivateKey ?: return null
        val minExpiry = Date.from(Instant.now().plus(30, ChronoUnit.DAYS))
        if (cert.notAfter.before(minExpiry)) return null
        return cert to key
    }

    private fun saveCaFiles(
        p12File: File,
        crtFile: File,
        cert: X509Certificate,
        key: PrivateKey,
        password: CharArray,
    ) {
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry(CA_ALIAS, key, password, arrayOf(cert))
        }
        val p12Bytes = ByteArrayOutputStream().use { out ->
            ks.store(out, password)
            out.toByteArray()
        }
        writeBytesAtomically(p12File, p12Bytes)
        writePemAtomically(crtFile, cert)
    }

    private fun writePemAtomically(crtFile: File, cert: X509Certificate) {
        val b64 = Base64.getMimeEncoder(64, "\n".toByteArray(Charsets.US_ASCII))
            .encodeToString(cert.encoded)
        val pem = "-----BEGIN CERTIFICATE-----\n$b64\n-----END CERTIFICATE-----\n"
        AtomicFiles.writeTextAtomic(crtFile, pem)
    }

    private fun writeBytesAtomically(target: File, bytes: ByteArray) {
        val parent = target.absoluteFile.parentFile
        parent?.mkdirs()
        val temp = File.createTempFile(".${target.name}.", ".tmp", parent)
        try {
            temp.writeBytes(bytes)
            if (!AtomicFiles.promoteTemp(temp, target, replaceExisting = true)) {
                throw java.io.IOException("无法原子落盘文件：${target.absolutePath}")
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun generateRsaKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048, random) }.generateKeyPair()

    private fun computeKeyId(publicKey: PublicKey): ByteArray =
        MessageDigest.getInstance("SHA-1").digest(publicKey.encoded)

    private fun buildRootCaCertificate(
        keyPair: KeyPair,
        keyId: ByteArray,
        notBefore: Instant,
        notAfter: Instant,
    ): X509Certificate {
        val nameDer = Der.encodeName(org = CA_ORG, cn = CA_CN)
        val basicConstraints = Der.encodeExtension(
            oid = intArrayOf(2, 5, 29, 19),
            critical = true,
            valueDer = Der.encodeSequence(Der.encodeBoolean(true), Der.encodeInteger(BigInteger.ZERO)),
        )
        // keyCertSign (bit 5 = 0x04) | cRLSign (bit 6 = 0x02) -> 0x06, unusedBits = 1
        val keyUsage = Der.encodeExtension(
            oid = intArrayOf(2, 5, 29, 15),
            critical = true,
            valueDer = Der.encodeBitString(byteArrayOf(0x06), unusedBits = 1),
        )
        val ski = Der.encodeExtension(
            oid = intArrayOf(2, 5, 29, 14),
            critical = false,
            valueDer = Der.encodeOctetString(keyId),
        )
        return signX509v3(
            issuerDer = nameDer,
            subjectDer = nameDer,
            subjectPublicKey = keyPair.public,
            signingPrivateKey = keyPair.private,
            notBefore = notBefore,
            notAfter = notAfter,
            extensions = listOf(basicConstraints, keyUsage, ski),
        )
    }

    private fun buildLeafCertificate(
        hostname: String,
        leafPublicKey: PublicKey,
        caPrivateKey: PrivateKey,
        caKeyId: ByteArray,
        notBefore: Instant,
        notAfter: Instant,
    ): X509Certificate {
        val issuerDer = Der.encodeName(org = CA_ORG, cn = CA_CN)
        val subjectDer = Der.encodeName(org = CA_ORG, cn = hostname)
        val basicConstraints = Der.encodeExtension(
            oid = intArrayOf(2, 5, 29, 19),
            critical = true,
            valueDer = Der.encodeSequence(),
        )
        // digitalSignature (bit 0 = 0x80) | keyEncipherment (bit 2 = 0x20) -> 0xA0, unusedBits = 5
        val keyUsage = Der.encodeExtension(
            oid = intArrayOf(2, 5, 29, 15),
            critical = true,
            valueDer = Der.encodeBitString(byteArrayOf(0xA0.toByte()), unusedBits = 5),
        )
        // id-kp-serverAuth (1.3.6.1.5.5.7.3.1)
        val extKeyUsage = Der.encodeExtension(
            oid = intArrayOf(2, 5, 29, 37),
            critical = false,
            valueDer = Der.encodeSequence(Der.encodeOid(1, 3, 6, 1, 5, 5, 7, 3, 1)),
        )
        val sanEntry = if (isIpLiteral(hostname)) {
            val ipBytes = InetAddress.getByName(hostname.trim('[', ']')).address
            Der.encodeTag(0x87, ipBytes)
        } else {
            Der.encodeTag(0x82, hostname.toByteArray(Charsets.US_ASCII))
        }
        val san = Der.encodeExtension(
            oid = intArrayOf(2, 5, 29, 17),
            critical = false,
            valueDer = Der.encodeSequence(sanEntry),
        )
        val aki = Der.encodeExtension(
            oid = intArrayOf(2, 5, 29, 35),
            critical = false,
            valueDer = Der.encodeSequence(Der.encodeTag(0x80, caKeyId)),
        )
        return signX509v3(
            issuerDer = issuerDer,
            subjectDer = subjectDer,
            subjectPublicKey = leafPublicKey,
            signingPrivateKey = caPrivateKey,
            notBefore = notBefore,
            notAfter = notAfter,
            extensions = listOf(basicConstraints, keyUsage, extKeyUsage, san, aki),
        )
    }

    private fun signX509v3(
        issuerDer: ByteArray,
        subjectDer: ByteArray,
        subjectPublicKey: PublicKey,
        signingPrivateKey: PrivateKey,
        notBefore: Instant,
        notAfter: Instant,
        extensions: List<ByteArray>,
    ): X509Certificate {
        val serial = BigInteger(127, random).let { if (it <= BigInteger.ZERO) BigInteger.ONE else it }
        val sigAlgId = Der.sha256WithRsaAlgId()
        val validity = Der.encodeSequence(Der.encodeTime(notBefore), Der.encodeTime(notAfter))
        val version = Der.encodeTag(0xA0, Der.encodeInteger(BigInteger.valueOf(2)))
        val extWrapper = Der.encodeTag(0xA3, Der.encodeSequence(*extensions.toTypedArray()))

        val tbs = Der.encodeSequence(
            version,
            Der.encodeInteger(serial),
            sigAlgId,
            issuerDer,
            validity,
            subjectDer,
            subjectPublicKey.encoded,
            extWrapper,
        )

        val sigBytes = Signature.getInstance("SHA256withRSA").apply {
            initSign(signingPrivateKey, random)
            update(tbs)
        }.sign()

        val certDer = Der.encodeSequence(
            tbs,
            sigAlgId,
            Der.encodeBitString(sigBytes, unusedBits = 0),
        )
        val factory = CertificateFactory.getInstance("X.509")
        return factory.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
    }

    companion object {
        private const val TAG = "LocalCaAuthority"
        private const val CA_CN = "MeloCap Local Sniffer CA"
        private const val CA_ORG = "MeloCap Desktop"
        private const val CA_ALIAS = "melocap-ca"
        private const val CA_P12_FILE_NAME = "melocap-sniffer-ca.p12"
        private const val CA_CRT_FILE_NAME = "melocap-sniffer-ca.crt"
        private const val CA_KEY_FILE_NAME = "melocap-sniffer-ca.key"
        private const val CA_VALIDITY_DAYS = 730L
        private const val MAX_CACHED_LEAF_CONTEXTS = 256
        private val LEAF_KS_PASSWORD = "leaf".toCharArray()

        fun defaultCertDir(): File {
            val home = System.getProperty("user.home") ?: "."
            return File(File(home, ".liverec"), "certs")
        }

        fun sha256Hex(cert: X509Certificate): String = digestHex("SHA-256", cert.encoded)

        fun sha1Hex(cert: X509Certificate): String = digestHex("SHA-1", cert.encoded)

        private fun digestHex(alg: String, bytes: ByteArray): String =
            MessageDigest.getInstance(alg).digest(bytes).joinToString("") { "%02x".format(it) }

        internal fun isIpLiteral(host: String): Boolean {
            val clean = host.trim('[', ']')
            if (clean.isEmpty()) return false
            if (clean.contains(':')) return true
            val parts = clean.split('.')
            return parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
        }
    }

    /** 极简 RFC 5280 ASN.1 DER 编码器，仅覆盖 X.509v3 证书签发所需标签。 */
    private object Der {
        fun encodeTag(tag: Int, content: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(content.size + 6)
            out.write(tag)
            writeLength(out, content.size)
            out.write(content)
            return out.toByteArray()
        }

        private fun writeLength(out: ByteArrayOutputStream, len: Int) {
            if (len < 128) {
                out.write(len)
            } else {
                val lenBytes = ByteArrayOutputStream(4)
                var rem = len
                while (rem > 0) {
                    lenBytes.write(rem and 0xFF)
                    rem = rem ushr 8
                }
                val raw = lenBytes.toByteArray().reversedArray()
                out.write(0x80 or raw.size)
                out.write(raw)
            }
        }

        fun encodeSequence(vararg elements: ByteArray): ByteArray {
            val buf = ByteArrayOutputStream()
            elements.forEach { buf.write(it) }
            return encodeTag(0x30, buf.toByteArray())
        }

        fun encodeSet(vararg elements: ByteArray): ByteArray {
            val buf = ByteArrayOutputStream()
            elements.forEach { buf.write(it) }
            return encodeTag(0x31, buf.toByteArray())
        }

        fun encodeInteger(value: BigInteger): ByteArray = encodeTag(0x02, value.toByteArray())

        fun encodeBoolean(value: Boolean): ByteArray =
            encodeTag(0x01, byteArrayOf(if (value) 0xFF.toByte() else 0x00))

        fun encodeNull(): ByteArray = byteArrayOf(0x05, 0x00)

        fun encodeBitString(bytes: ByteArray, unusedBits: Int = 0): ByteArray {
            val payload = ByteArray(bytes.size + 1)
            payload[0] = unusedBits.toByte()
            System.arraycopy(bytes, 0, payload, 1, bytes.size)
            return encodeTag(0x03, payload)
        }

        fun encodeOctetString(bytes: ByteArray): ByteArray = encodeTag(0x04, bytes)

        fun encodeUtf8String(value: String): ByteArray =
            encodeTag(0x0C, value.toByteArray(Charsets.UTF_8))

        fun encodeOid(vararg arcs: Int): ByteArray {
            require(arcs.size >= 2)
            val out = ByteArrayOutputStream()
            out.write(arcs[0] * 40 + arcs[1])
            for (i in 2 until arcs.size) {
                var v = arcs[i]
                val chunks = ArrayList<Int>(5)
                chunks.add(v and 0x7F)
                v = v ushr 7
                while (v > 0) {
                    chunks.add((v and 0x7F) or 0x80)
                    v = v ushr 7
                }
                for (j in chunks.lastIndex downTo 0) {
                    out.write(chunks[j])
                }
            }
            return encodeTag(0x06, out.toByteArray())
        }

        fun encodeTime(instant: Instant): ByteArray {
            val year = ZonedDateTime.ofInstant(instant, ZoneOffset.UTC).year
            return if (year in 1950..2049) {
                val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                encodeTag(0x17, fmt.format(Date.from(instant)).toByteArray(Charsets.US_ASCII))
            } else {
                val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                encodeTag(0x18, fmt.format(Date.from(instant)).toByteArray(Charsets.US_ASCII))
            }
        }

        fun sha256WithRsaAlgId(): ByteArray =
            encodeSequence(encodeOid(1, 2, 840, 113549, 1, 1, 11), encodeNull())

        fun encodeName(org: String, cn: String): ByteArray {
            val rdnOrg = encodeSet(encodeSequence(encodeOid(2, 5, 4, 10), encodeUtf8String(org)))
            val rdnCn = encodeSet(encodeSequence(encodeOid(2, 5, 4, 3), encodeUtf8String(cn)))
            return encodeSequence(rdnOrg, rdnCn)
        }

        fun encodeExtension(oid: IntArray, critical: Boolean, valueDer: ByteArray): ByteArray {
            val parts = mutableListOf<ByteArray>()
            parts.add(encodeOid(*oid))
            if (critical) parts.add(encodeBoolean(true))
            parts.add(encodeOctetString(valueDer))
            return encodeSequence(*parts.toTypedArray())
        }
    }
}
