package com.dimobox.ollama

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/**
 * Встроенный ADB-клиент по Wi-Fi (без ПК и без adb на устройстве).
 * Подключается к любому устройству с «adb tcpip 5555» или беспроводной
 * отладкой, слушающей порт 5555: выполняет shell-команды и ставит APK,
 * включая старые приложения на новом Android (--bypass-low-target-sdk-block).
 * При первом подключении на целевом устройстве нужно подтвердить диалог
 * «Разрешить отладку?» (наш RSA-ключ, как у обычного adb).
 */
object AdbTools {

    private const val A_CNXN = 0x4e584e43
    private const val A_AUTH = 0x48545541
    private const val A_OPEN = 0x4e45504f
    private const val A_OKAY = 0x59414b4f
    private const val A_CLSE = 0x45534c43
    private const val A_WRTE = 0x45545257
    private const val A_VERSION = 0x01000000
    private const val MAX_PAYLOAD = 256 * 1024
    private const val AUTH_TOKEN = 1
    private const val AUTH_SIGNATURE = 2
    private const val AUTH_RSAPUBLICKEY = 3
    private const val MAX_OUTPUT = 65536

    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun keyPair(context: Context): KeyPair {
        val privFile = File(context.filesDir, "adbkey")
        val pubFile = File(context.filesDir, "adbkey.pub")
        if (privFile.exists() && pubFile.exists()) {
            val kf = KeyFactory.getInstance("RSA")
            val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
            val pub = kf.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
            return KeyPair(pub, priv)
        }
        val gen = KeyPairGenerator.getInstance("RSA")
        gen.initialize(2048)
        val kp = gen.generateKeyPair()
        privFile.writeBytes(kp.private.encoded)
        pubFile.writeBytes(kp.public.encoded)
        return kp
    }

    /** Кодирует публичный ключ в формате adb (RSAPublicKey struct, base64). */
    private fun adbPublicKey(pub: RSAPublicKey): ByteArray {
        val n = pub.modulus
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = BigInteger.ZERO.subtract(n.modInverse(r32)).mod(r32).toInt()
        val rr = BigInteger.ONE.shiftLeft(4096).mod(n)
        fun le256(v: BigInteger): ByteArray {
            val be = v.toByteArray()
            val trimmed = if (be.size > 256) be.copyOfRange(be.size - 256, be.size) else be
            val padded = ByteArray(256)
            System.arraycopy(trimmed, 0, padded, 256 - trimmed.size, trimmed.size)
            padded.reverse()
            return padded
        }
        val buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(64) // размер модуля в 32-битных словах (RSA-2048)
        buf.putInt(n0inv)
        buf.put(le256(n))
        buf.put(le256(rr))
        buf.putInt(pub.publicExponent.toInt())
        return buf.array()
    }

    private fun publicKeyPayload(context: Context): ByteArray {
        val kp = keyPair(context)
        val b64 = Base64.encodeToString(adbPublicKey(kp.public as RSAPublicKey), Base64.NO_WRAP)
        return "$b64 dimobox@dimobox\u0000".toByteArray(Charsets.UTF_8)
    }

    private class Conn(host: String, port: Int) : Closeable {
        private val socket = Socket()
        private val input: DataInputStream
        private val output: OutputStream

        init {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), 10000)
            socket.soTimeout = 30000
            input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            output = BufferedOutputStream(socket.getOutputStream())
        }

        @Synchronized
        fun send(cmd: Int, arg0: Int, arg1: Int, payload: ByteArray) {
            val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(cmd)
            buf.putInt(arg0)
            buf.putInt(arg1)
            buf.putInt(payload.size)
            var sum = 0
            for (b in payload) sum += b.toInt() and 0xFF
            buf.putInt(sum)
            buf.putInt(cmd.inv())
            output.write(buf.array())
            output.write(payload)
            output.flush()
        }

        fun readMessage(): Triple<Int, IntArray, ByteArray> {
            val hdr = ByteArray(24)
            input.readFully(hdr)
            val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
            val cmd = bb.int
            val a0 = bb.int
            val a1 = bb.int
            val len = bb.int
            bb.int // контрольная сумма (сумма байт) — доверяем TLS канала нет, но проверяем magic
            val magic = bb.int
            if (magic != cmd.inv()) throw IOException("ADB: повреждённый пакет")
            if (len < 0 || len > MAX_PAYLOAD * 2) throw IOException("ADB: неверная длина пакета")
            val payload = ByteArray(len)
            input.readFully(payload)
            return Triple(cmd, intArrayOf(a0, a1), payload)
        }

        override fun close() {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    /** Подключение с RSA-авторизацией (как у настольного adb). */
    private fun connect(host: String, port: Int): Conn {
        val ctx = appContext ?: throw IOException("ADB не инициализирован")
        val conn = Conn(host, port)
        conn.send(A_CNXN, A_VERSION, MAX_PAYLOAD, "host::\u0000".toByteArray())
        var attempts = 0
        while (true) {
            val (cmd, _, payload) = conn.readMessage()
            when (cmd) {
                A_CNXN -> return conn
                A_AUTH -> {
                    attempts++
                    if (attempts > 3) throw IOException(
                        "ADB: устройство не приняло ключ. Подтверди «Разрешить отладку?» на нём и повтори."
                    )
                    if (attempts <= 2) {
                        val sig = Signature.getInstance("SHA1withRSA")
                        sig.initSign(keyPair(ctx).private)
                        sig.update(payload)
                        conn.send(A_AUTH, AUTH_SIGNATURE, 0, sig.sign())
                    } else {
                        // Устройство не знает наш ключ — показываем его (диалог на том экране).
                        conn.send(A_AUTH, AUTH_RSAPUBLICKEY, 0, publicKeyPayload(ctx))
                    }
                }
                else -> throw IOException("ADB: неожиданный ответ ${cmd.toString(16)}")
            }
        }
    }

    /** Выполняет shell-команду на удалённом устройстве; stdin — опционально. */
    fun shell(host: String, port: Int, command: String, stdin: ByteArray? = null, timeoutSec: Int = 60): String {
        val conn = try {
            connect(host, port)
        } catch (e: Exception) {
            return "ADB: не удалось подключиться к $host:$port — ${e.message ?: e.javaClass.simpleName}. " +
                "На целевом устройстве включи «Беспроводную отладку»/adb tcpip 5555."
        }
        try {
            val localId = 1
            conn.send(A_OPEN, localId, 0, ("shell:$command\u0000").toByteArray())
            val out = StringBuilder()
            var remoteId = -1
            var stdinSent = stdin == null
            val deadline = System.currentTimeMillis() + timeoutSec * 1000L
            while (System.currentTimeMillis() < deadline) {
                val (cmd, args, payload) = try {
                    conn.readMessage()
                } catch (e: SocketTimeoutException) {
                    break
                }
                when (cmd) {
                    A_OKAY -> {
                        remoteId = args[0]
                        if (!stdinSent && stdin != null) {
                            var off = 0
                            while (off < stdin.size) {
                                val end = minOf(off + 65536, stdin.size)
                                conn.send(A_WRTE, localId, remoteId, stdin.copyOfRange(off, end))
                                off = end
                            }
                            stdinSent = true
                        }
                    }
                    A_WRTE -> {
                        remoteId = args[0]
                        if (out.length < MAX_OUTPUT) out.append(String(payload, Charsets.UTF_8))
                        conn.send(A_OKAY, localId, remoteId, ByteArray(0))
                    }
                    A_CLSE -> {
                        conn.send(A_CLSE, localId, if (remoteId >= 0) remoteId else args[0], ByteArray(0))
                        val text = out.toString()
                        return if (text.length > MAX_OUTPUT) text.substring(0, MAX_OUTPUT) + "\n[Вывод обрезан]"
                        else text.ifBlank { "(команда выполнена без вывода)" }
                    }
                    else -> {}
                }
            }
            return out.toString() + "\n[ADB: таймаут ${timeoutSec}с]"
        } catch (e: Exception) {
            return "ADB: ошибка — ${e.message ?: e.javaClass.simpleName}"
        } finally {
            conn.close()
        }
    }

    /** Выполняет shell-команду и возвращает сырой бинарный вывод (для screencap). */
    fun shellBytes(host: String, port: Int, command: String, timeoutSec: Int = 60): ByteArray? {
        val conn = try {
            connect(host, port)
        } catch (_: Exception) {
            return null
        }
        try {
            val localId = 1
            conn.send(A_OPEN, localId, 0, ("shell:$command\u0000").toByteArray())
            val out = java.io.ByteArrayOutputStream()
            var remoteId = -1
            val deadline = System.currentTimeMillis() + timeoutSec * 1000L
            while (System.currentTimeMillis() < deadline) {
                val (cmd, args, payload) = try {
                    conn.readMessage()
                } catch (e: SocketTimeoutException) {
                    break
                }
                when (cmd) {
                    A_WRTE -> {
                        remoteId = args[0]
                        out.write(payload)
                        conn.send(A_OKAY, localId, remoteId, ByteArray(0))
                    }
                    A_CLSE -> {
                        conn.send(A_CLSE, localId, if (remoteId >= 0) remoteId else args[0], ByteArray(0))
                        return out.toByteArray()
                    }
                    else -> {}
                }
            }
            val partial = out.toByteArray()
            return if (partial.isEmpty()) null else partial
        } catch (_: Exception) {
            return null
        } finally {
            conn.close()
        }
    }

    /** Скриншот экрана удалённого устройства → PNG-файл на этом телефоне. */
    fun screenshot(host: String, port: Int): String {
        val ctx = appContext ?: return "ADB не инициализирован."
        val bytes = shellBytes(host, port, "screencap -p", 60)
        if (bytes == null || bytes.size < 100 ||
            bytes[0] != 0x89.toByte() || bytes[1] != 0x50.toByte()
        ) {
            return "ADB: не удалось снять скриншот с $host:$port. " +
                "Проверь подключение и подтверди «Разрешить отладку?» на устройстве."
        }
        val dir = File(ctx.filesDir, "shots").apply { mkdirs() }
        val file = File(dir, "shot-${System.currentTimeMillis()}.png")
        file.writeBytes(bytes)
        return "SHOT:${file.absolutePath}\nСкриншот экрана $host сохранён (${bytes.size / 1024} КБ). " +
            "Он показан тебе как изображение, если у модели есть зрение: оцени цвета, верстку, обрезанный текст и недочёты, " +
            "затем исправь код и пересобери APK. Пользователь видит скриншот в чате."
    }

    /** Установка APK по Wi-Fi. Старые APK ставятся с обходом блокировки targetSdk. */
    fun installApk(host: String, port: Int, apkPath: String): String {
        val file = File(apkPath)
        if (!file.exists()) return "ADB: файл не найден: $apkPath"
        val bytes = try {
            file.readBytes()
        } catch (e: Exception) {
            return "ADB: не удалось прочитать APK: ${e.message}"
        }
        val remote = "/data/local/tmp/dimobox-install.apk"
        val cmd = "head -c ${bytes.size} > $remote && " +
            "(pm install -r -d --bypass-low-target-sdk-block $remote 2>&1 || pm install -r -d $remote 2>&1); " +
            "rc=\$?; rm -f $remote; echo PM_EXIT=\$rc"
        val result = shell(host, port, cmd, bytes, 300)
        return "Установка ${file.name} на $host:\n$result"
    }

    /** Точка входа для инструментов агента. */
    fun execute(name: String, args: JSONObject): String {
        val host = args.optString("host").trim()
        if (host.isEmpty()) return "Нужен параметр host (IP устройства)."
        val port = args.optInt("port", 5555).let { if (it in 1..65535) it else 5555 }
        return when (name) {
            "adb_exec" -> {
                val command = args.optString("command").trim()
                if (command.isEmpty()) return "Пустая команда."
                val timeout = args.optInt("timeout_sec", 60).coerceIn(5, 600)
                shell(host, port, command, null, timeout)
            }
            "adb_install" -> {
                val path = args.optString("path").trim()
                if (path.isEmpty()) return "Нужен параметр path (путь к APK на этом телефоне)."
                installApk(host, port, path)
            }
            "adb_screenshot" -> screenshot(host, port)
            else -> "Неизвестный инструмент: $name"
        }
    }
}
