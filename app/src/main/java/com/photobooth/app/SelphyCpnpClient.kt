package com.photobooth.app

import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Canon SELPHY CPNP over Wi-Fi: status and single-page CP1500 jobs, no Android print dialog.
 *
 * Kotlin port of `internal/cpnp` from https://github.com/songquanpeng/selphy-cli
 * (MIT License, Copyright (c) 2026 songquanpeng). Outer CPNP headers are big-endian;
 * status payloads and inner print commands are little-endian.
 */
class SelphyCpnpException(message: String, val printerErrorCode: Long = 0L) : IOException(message)

data class SelphyPrinterStatus(
    val stateCode: Int,
    val trayCode: Int,
    val inkCode: Int,
    val errorCode: Long,
    val firmware: String,
    val jpegSupported: Boolean,
) {
    val isIdle: Boolean get() = stateCode == 1
    val trayLabel: String get() = SelphyCpnpClient.mediaLabel(trayCode)
    val inkLabel: String get() = SelphyCpnpClient.mediaLabel(inkCode)

    /** Guest-facing problem that blocks a postcard job, or null when the printer can take one. */
    fun problemMessage(): String? = when {
        errorCode != 0L -> SelphyCpnpClient.friendlyError(errorCode)
        trayCode == 1 -> "The SELPHY paper cassette is missing. Insert postcard paper."
        inkCode == 1 -> "The SELPHY ink cassette is missing. Insert a postcard ink cassette."
        trayCode in 2..3 -> "Load postcard (4×6) paper. The SELPHY has $trayLabel paper loaded."
        else -> null
    }
}

data class SelphySessionStatus(
    val deviceType: Int,
    val stateCode: Int,
    val errorCode: Long,
    val request: Long,
    val retry: Long,
    val offset: Long,
    val length: Long,
)

class SelphyCpnpClient(val host: String, private val timeoutMs: Int = 3000) {

    private val sequence = AtomicInteger(0)

    private fun nextId(): Int = sequence.getAndIncrement() % 65535 + 1

    private fun udp(command: Int, session: Int, payload: ByteArray): Packet {
        val id = nextId()
        val data = encode(command, id, session, payload)
        val address = InetAddress.getByName(host)
        DatagramSocket().use { socket ->
            val buffer = ByteArray(65535)
            repeat(3) {
                socket.send(DatagramPacket(data, data.size, address, PORT))
                val deadline = System.currentTimeMillis() + timeoutMs
                while (true) {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0) break
                    socket.soTimeout = remaining.toInt()
                    val datagram = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(datagram)
                    } catch (_: SocketTimeoutException) {
                        break
                    }
                    val p = decode(buffer, datagram.length) ?: continue
                    if (p.command != command || p.id != id) continue
                    requireOk(p)
                    return p
                }
            }
        }
        throw SelphyCpnpException(
            "No reply from the SELPHY at $host. Check that it is on and on the same Wi-Fi as this tablet."
        )
    }

    /** IEEE 1284 device ID, e.g. MFG=Canon, MDL=SELPHY CP1500. */
    fun deviceId(): Map<String, String> {
        val p = udp(0x30, 0, ByteArray(4))
        if (p.payload.size < 2) throw SelphyCpnpException("SELPHY device ID reply is too short")
        val text = String(p.payload, 2, p.payload.size - 2, Charsets.US_ASCII).trimEnd('\u0000')
        val result = text.split(';').mapNotNull { part ->
            val i = part.indexOf(':')
            if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
        }.toMap()
        if (result.isEmpty()) throw SelphyCpnpException("SELPHY returned an empty device ID")
        return result
    }

    fun status(): SelphyPrinterStatus {
        val b = udp(0x20, 0, EMPTY).payload
        if (b.size < 512) throw SelphyCpnpException("SELPHY status reply is too short (${b.size} bytes)")
        return SelphyPrinterStatus(
            stateCode = b.u8(0),
            trayCode = b.u8(2),
            inkCode = b.u8(3),
            errorCode = b.le32(68),
            firmware = (80 until 84).joinToString(".") { (b[it].toInt() and 0xff).toChar().toString() },
            jpegSupported = (b.le32(144) and 1L) != 0L,
        )
    }

    /** Opens the UDP-owned session, then the printer-assigned TCP data port. */
    fun open(): Session {
        val b = ByteArray(392)
        putUtf16Be(b, 8, "Photobooth")
        putUtf16Be(b, 72, "SPL v2.0")
        putUtf16Be(b, 136, "Square")
        val p = udp(0x10, 0, b)
        val port = if (p.payload.size >= 6) p.payload.be16(4) else 0
        if (p.session == 0 || port == 0) {
            throw SelphyCpnpException("The SELPHY is not ready for a new job. Turn it off and on, then try again.")
        }
        val socket = Socket()
        val session = Session(p.session, socket)
        try {
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            session.negotiateWriteSize()
        } catch (e: Exception) {
            session.close()
            throw e
        }
        return session
    }

    inner class Session internal constructor(private var id: Int, private val socket: Socket) : Closeable {
        private var maxWrite = 4096

        internal fun negotiateWriteSize() {
            exchange(0x52, ByteBuffer.allocate(4).putInt(MAX_WRITE).array())
            val p = exchange(0x51)
            if (p.payload.size < 4) throw SelphyCpnpException("SELPHY did not report a write size")
            val n = p.payload.be32(0)
            if (n < 1 || n > MAX_PAYLOAD) throw SelphyCpnpException("SELPHY reported an invalid write size: $n")
            maxWrite = minOf(n.toInt(), MAX_WRITE)
        }

        private fun exchange(command: Int, payload: ByteArray = EMPTY): Packet {
            val packetId = nextId()
            val out = socket.getOutputStream()
            out.write(encode(command, packetId, id, payload))
            out.flush()
            val input = DataInputStream(socket.getInputStream())
            val header = ByteArray(16)
            input.readFully(header)
            if (!header.hasResponseMagic()) throw SelphyCpnpException("Invalid CPNP TCP header from SELPHY")
            val n = header.be32(12)
            if (n > MAX_PAYLOAD) throw SelphyCpnpException("SELPHY response too large: $n")
            val full = ByteArray(16 + n.toInt())
            header.copyInto(full)
            input.readFully(full, 16, n.toInt())
            val p = decode(full, full.size) ?: throw SelphyCpnpException("Invalid CPNP response from SELPHY")
            requireOk(p)
            if (p.command != command || p.id != packetId || p.session != id) {
                throw SelphyCpnpException("SELPHY response did not match the request")
            }
            return p
        }

        fun write(data: ByteArray, checkCancelled: () -> Unit) {
            var offset = 0
            while (offset < data.size) {
                val n = minOf(data.size - offset, maxWrite)
                val p = exchange(0x21, data.copyOfRange(offset, offset + n))
                if (p.payload.size < 4) throw SelphyCpnpException("SELPHY did not acknowledge the data")
                val accepted = p.payload.be32(0)
                if (accepted > n) throw SelphyCpnpException("SELPHY acknowledged too much data: $accepted > $n")
                offset += accepted.toInt()
                if (accepted == 0L) {
                    checkCancelled()
                    Thread.sleep(200)
                }
            }
        }

        fun status(): SelphySessionStatus {
            val b = exchange(0x20).payload
            if (b.size < 64 || b.le16(0) != 0) throw SelphyCpnpException("Invalid SELPHY session status (${b.size} bytes)")
            return SelphySessionStatus(
                deviceType = b.u8(2),
                stateCode = b.le16(8),
                errorCode = b.le32(12),
                request = b.le32(16),
                retry = b.le32(20),
                offset = b.le32(24),
                length = b.le32(28),
            )
        }

        /** CP1500 briefly reports NO_SESSION, then idle, before it asks for START_PRINT. */
        fun waitForStartPrint(timeoutMs: Long, checkCancelled: () -> Unit): SelphySessionStatus {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                checkCancelled()
                val st = status()
                if (st.errorCode != 0L) throw SelphyCpnpException(friendlyError(st.errorCode), st.errorCode)
                if (st.request == REQUEST_START) return st
                if (System.currentTimeMillis() > deadline) {
                    throw SelphyCpnpException("The SELPHY did not get ready to print. Nothing was sent; try again.")
                }
                Thread.sleep(100)
            }
        }

        override fun close() {
            try {
                socket.close()
            } catch (_: Exception) {
            }
            if (id == 0) return
            val session = id
            id = 0
            try {
                udp(0x11, session, EMPTY)
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Sends one postcard page. Returns once the CP1500 has accepted it into its queue,
     * which is before the sheet comes out.
     */
    fun printPostcard(jpeg: ByteArray, width: Int, height: Int, optimize: Boolean, checkCancelled: () -> Unit) {
        open().use { session ->
            val initial = session.waitForStartPrint(15_000, checkCancelled)
            if (initial.deviceType != 1) {
                throw SelphyCpnpException("This printer is not a SELPHY CP model (type ${initial.deviceType}).")
            }
            try {
                session.write(startSpool(jpeg.size, optimize), checkCancelled)
                spoolPage(session, jpeg, width, height, checkCancelled)
            } catch (e: Exception) {
                try {
                    session.write(command(2, 64)) {}
                    session.write(command(3, 64)) {}
                } catch (_: Exception) {
                }
                throw e
            }
        }
    }

    private fun spoolPage(session: Session, jpeg: ByteArray, width: Int, height: Int, checkCancelled: () -> Unit) {
        var previous: SelphySessionStatus? = null
        var sent = false
        val deadline = System.currentTimeMillis() + JOB_TIMEOUT_MS
        while (true) {
            checkCancelled()
            if (System.currentTimeMillis() > deadline) {
                throw SelphyCpnpException("The SELPHY took too long to accept the photo.")
            }
            val st = session.status()
            if (st.errorCode != 0L) throw SelphyCpnpException(friendlyError(st.errorCode), st.errorCode)
            if (st.stateCode == 240 || st.stateCode == 15) {
                throw SelphyCpnpException("The SELPHY ended the job before accepting the photo.")
            }
            val req = st.request
            // Single page: after the image, the app closes the session instead of ExecuteSpoolPrint.
            if (sent && (req == REQUEST_EXECUTE_SPOOL || req == REQUEST_START)) return
            if (req == REQUEST_END) {
                if (!sent) throw SelphyCpnpException("The SELPHY ended the job without asking for the photo.")
                session.write(command(3, 64), checkCancelled)
                return
            }
            val isData = (req and 0xffffff00L) == REQUEST_DATA
            val changed = previous == null || st.request != previous.request || st.retry != previous.retry ||
                st.offset != previous.offset || st.length != previous.length
            if (isData && changed) {
                if ((req and 0xffL) != 0L) throw SelphyCpnpException("SELPHY asked for unexpected page ${req and 0xffL}")
                session.write(transfer(jpeg, width, height, st.offset, st.length), checkCancelled)
                sent = true
            } else if ((req or 0xffL) == 0x2ffffL) {
                throw SelphyCpnpException("SELPHY asked for custom overcoat data, which is not supported.")
            } else if (req == REQUEST_CANCEL) {
                throw SelphyCpnpException("The SELPHY cancelled the job.")
            }
            previous = st
            Thread.sleep(100)
        }
    }

    private class Packet(val command: Int, val result: Int, val id: Int, val session: Int, val payload: ByteArray)

    companion object {
        const val PORT = 8609
        const val POSTCARD_PAPER = 4

        private const val MAX_PAYLOAD = 2L shl 20
        private const val MAX_WRITE = 33792
        private const val JOB_TIMEOUT_MS = 90_000L
        private const val REQUEST_START = 0x10000L
        private const val REQUEST_DATA = 0x20000L
        private const val REQUEST_END = 0x30000L
        private const val REQUEST_CANCEL = 0x40000L
        private const val REQUEST_EXECUTE_SPOOL = 0x70000L
        private val EMPTY = ByteArray(0)
        private val MAGIC = "CPNP".toByteArray(Charsets.US_ASCII)

        private val ERROR_NAMES = mapOf(
            266L to "remove the printed sheet", 65793L to "paper empty", 65794L to "paper tray missing",
            65795L to "wrong paper tray size", 65798L to "paper width error", 65799L to "paper height error",
            65801L to "paper cover open", 65803L to "paper feed sensor error", 65804L to "wrong paper size",
            65805L to "incorrect paper loading", 66049L to "ink empty", 66050L to "ink cassette missing",
            66051L to "wrong ink size", 66052L to "wrong ink type", 66053L to "unknown ink cassette",
            66306L to "tray and ink missing", 66307L to "tray and ink mismatch", 130819L to "low battery",
            261893L to "JPEG decode error", 16711940L to "paper jam", 16712194L to "ink cassette error",
            16712198L to "ink abnormal", 16776960L to "printer error", 16776964L to "command error",
            16776966L to "firmware error", 16776967L to "battery error",
        )

        fun friendlyError(code: Long): String = when (code) {
            65793L -> "The SELPHY is out of paper. Load postcard paper."
            65794L -> "The SELPHY paper cassette is missing. Insert postcard paper."
            65795L, 65804L -> "Wrong paper size in the SELPHY. Load postcard (4×6) paper."
            65805L -> "Paper is loaded incorrectly in the SELPHY. Reload the paper."
            66049L -> "The SELPHY ink is used up. Replace the ink cassette."
            66050L -> "The SELPHY ink cassette is missing. Insert a postcard ink cassette."
            66051L, 66052L, 66307L -> "The SELPHY ink cassette does not match the paper. Use a postcard set."
            266L -> "Remove the printed photo from the SELPHY."
            16711940L -> "Paper jam in the SELPHY. Clear the jam and try again."
            else -> "SELPHY error: ${ERROR_NAMES[code] ?: "code 0x${code.toString(16)}"}."
        }

        fun mediaLabel(code: Int): String = when (code) {
            0 -> "unknown"
            1 -> "none"
            2 -> "card"
            3 -> "L"
            4, 5, 6 -> "postcard"
            16 -> "QX square"
            18 -> "QX card"
            else -> "unsupported"
        }

        /** NIC-info broadcast; returns printer IP to MAC. Never opens a print session. */
        fun discover(durationMs: Long = 3000): Map<String, String> {
            val results = linkedMapOf<String, String>()
            DatagramSocket().use { socket ->
                socket.broadcast = true
                val targets = discoveryTargets().mapNotNull {
                    try {
                        InetAddress.getByName(it)
                    } catch (_: Exception) {
                        null
                    }
                }
                fun send() {
                    for (address in targets) for (cmd in intArrayOf(1, 3)) {
                        val data = encode(cmd, 1, 0, EMPTY)
                        try {
                            socket.send(DatagramPacket(data, data.size, address, PORT))
                        } catch (_: Exception) {
                        }
                    }
                }
                send()
                val end = System.currentTimeMillis() + durationMs
                var nextSend = System.currentTimeMillis() + 1000
                val buffer = ByteArray(65535)
                while (System.currentTimeMillis() < end) {
                    if (System.currentTimeMillis() >= nextSend) {
                        send()
                        nextSend = System.currentTimeMillis() + 1000
                    }
                    socket.soTimeout = maxOf(1L, minOf(nextSend, end) - System.currentTimeMillis()).toInt()
                    val datagram = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(datagram)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    val p = decode(buffer, datagram.length) ?: continue
                    if ((p.command != 1 && p.command != 3) || p.id != 1 || p.payload.size < 16) continue
                    val mac = (6 until 12).joinToString(":") { "%02x".format(p.payload[it].toInt() and 0xff) }
                    datagram.address.hostAddress?.let { results[it] = mac }
                }
            }
            return results
        }

        private fun discoveryTargets(): List<String> {
            val result = mutableListOf("192.168.0.1", "255.255.255.255")
            try {
                for (ni in NetworkInterface.getNetworkInterfaces()) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (address in ni.interfaceAddresses) {
                        address.broadcast?.hostAddress?.let { if (it !in result) result.add(it) }
                    }
                }
            } catch (_: Exception) {
            }
            return result
        }

        private fun encode(command: Int, id: Int, session: Int, payload: ByteArray): ByteArray =
            ByteBuffer.allocate(16 + payload.size).order(ByteOrder.BIG_ENDIAN)
                .put(MAGIC).put(1).put(command.toByte()).putShort(0)
                .putShort(id.toShort()).putShort(session.toShort()).putInt(payload.size)
                .put(payload).array()

        private fun decode(b: ByteArray, length: Int): Packet? {
            if (length < 16 || !b.hasResponseMagic()) return null
            val n = b.be32(12)
            if (n > MAX_PAYLOAD || n + 16 != length.toLong()) return null
            return Packet(b.u8(5), b.be16(6), b.be16(8), b.be16(10), b.copyOfRange(16, length))
        }

        private fun requireOk(p: Packet) {
            if (p.result == 0) return
            val hint = when (p.result) {
                0x8501 -> " Another device is connected to the SELPHY."
                0x8502 -> " The SELPHY is busy. Close other printing apps and try again."
                else -> ""
            }
            throw SelphyCpnpException("SELPHY rejected command 0x%02x (result 0x%04x).$hint".format(p.command, p.result))
        }

        private fun command(code: Int, size: Int): ByteArray =
            ByteArray(size).also {
                it.putLe16(2, code)
                it.putLe32(4, size.toLong())
            }

        private fun startSpool(jpegSize: Int, optimize: Boolean): ByteArray =
            command(7, 192).also {
                it.putLe16(12, 1)
                it.putLe16(14, POSTCARD_PAPER)
                it[16] = 1
                it[17] = if (optimize) 3 else 2
                it[18] = 2
                it[19] = 2
                it.putLe32(32, jpegSize.toLong())
            }

        private fun transfer(jpeg: ByteArray, width: Int, height: Int, offset: Long, length: Long): ByteArray {
            if (length == 0L || offset + length > jpeg.size || length > (1L shl 20)) {
                throw SelphyCpnpException("SELPHY asked for an invalid photo range $offset+$length (photo ${jpeg.size})")
            }
            return command(1, 104 + length.toInt()).also {
                it.putLe32(12, 1)
                it.putLe32(20, jpeg.size.toLong())
                it.putLe32(24, width.toLong())
                it.putLe32(28, height.toLong())
                it[32] = 2
                it.putLe32(96, offset)
                it.putLe32(100, length)
                jpeg.copyInto(it, 104, offset.toInt(), (offset + length).toInt())
            }
        }

        private fun putUtf16Be(b: ByteArray, offset: Int, s: String) {
            s.take(32).forEachIndexed { i, c ->
                b[offset + i * 2] = (c.code shr 8).toByte()
                b[offset + i * 2 + 1] = c.code.toByte()
            }
        }

        private fun ByteArray.hasResponseMagic(): Boolean =
            size >= 5 && this[0] == MAGIC[0] && this[1] == MAGIC[1] && this[2] == MAGIC[2] &&
                this[3] == MAGIC[3] && this[4] == 0x81.toByte()

        private fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xff
        private fun ByteArray.be16(i: Int): Int = (u8(i) shl 8) or u8(i + 1)
        private fun ByteArray.be32(i: Int): Long =
            (u8(i).toLong() shl 24) or (u8(i + 1).toLong() shl 16) or (u8(i + 2).toLong() shl 8) or u8(i + 3).toLong()
        private fun ByteArray.le16(i: Int): Int = u8(i) or (u8(i + 1) shl 8)
        private fun ByteArray.le32(i: Int): Long =
            u8(i).toLong() or (u8(i + 1).toLong() shl 8) or (u8(i + 2).toLong() shl 16) or (u8(i + 3).toLong() shl 24)
        private fun ByteArray.putLe16(i: Int, v: Int) {
            this[i] = v.toByte()
            this[i + 1] = (v shr 8).toByte()
        }
        private fun ByteArray.putLe32(i: Int, v: Long) {
            for (k in 0 until 4) this[i + k] = (v shr (8 * k)).toByte()
        }
    }
}
