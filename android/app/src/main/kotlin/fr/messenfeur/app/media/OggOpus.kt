package fr.messenfeur.app.media

import java.io.ByteArrayOutputStream
import kotlin.random.Random

/**
 * Writes Opus packets into an Ogg file (RFC 7845), as WhatsApp and Telegram send voice
 * messages: an ID header page, a comment header page, then the audio, with granule positions
 * counted in 48 kHz samples. Messenfeur writes the container itself rather than rely on each
 * phone maker's MediaRecorder, whose Ogg output some devices get wrong.
 */
class OggOpusWriter(
    private val channels: Int = 1,
    private val inputSampleRate: Int = 48_000,
    private val serial: Int = Random.nextInt(),
) {
    private val out = ByteArrayOutputStream()
    private var sequence = 0
    private var granule = 0L
    private var preSkip = DEFAULT_PRE_SKIP
    private var started = false
    private val page = mutableListOf<ByteArray>()
    private var pageSegments = 0
    private var pageSamples = 0

    /** Writes the two header pages. [preSkip] is the encoder's delay, in 48 kHz samples. */
    fun start(preSkip: Int = DEFAULT_PRE_SKIP) {
        check(!started)
        started = true
        this.preSkip = preSkip.coerceIn(0, 0xFFFF)
        val head = ByteArray(19).also { header ->
            "OpusHead".toByteArray(Charsets.US_ASCII).copyInto(header)
            header[8] = 1 // version
            header[9] = channels.toByte()
            putLe(header, 10, this.preSkip.toLong(), 2)
            putLe(header, 12, inputSampleRate.toLong(), 4)
            // Output gain 0, channel mapping family 0: already zero.
        }
        writePage(listOf(head), granule = 0, flags = FLAG_BOS)
        val vendor = "Messenfeur".toByteArray(Charsets.UTF_8)
        val tags = ByteArray(8 + 4 + vendor.size + 4).also { header ->
            "OpusTags".toByteArray(Charsets.US_ASCII).copyInto(header)
            putLe(header, 8, vendor.size.toLong(), 4)
            vendor.copyInto(header, 12)
            // No user comments: the count stays zero.
        }
        writePage(listOf(tags), granule = 0, flags = 0)
    }

    /** Adds one Opus packet; pages are written as they fill, about one per second of audio. */
    fun write(packet: ByteArray) {
        check(started)
        if (packet.isEmpty()) return
        val segments = packet.size / 255 + 1
        if (pageSegments + segments > MAX_SEGMENTS || pageSamples >= PAGE_SAMPLES) flush(flags = 0)
        page += packet
        pageSegments += segments
        val samples = samplesIn(packet)
        pageSamples += samples
        granule += samples
    }

    /** Ends the stream and returns the whole file. */
    fun finish(): ByteArray {
        check(started)
        flush(flags = FLAG_EOS, force = true)
        return out.toByteArray()
    }

    /** Whether any audio was written after the headers. */
    val hasAudio: Boolean get() = granule > 0

    private fun flush(flags: Int, force: Boolean = false) {
        if (page.isEmpty() && !force) return
        writePage(page.toList(), granule, flags)
        page.clear()
        pageSegments = 0
        pageSamples = 0
    }

    private fun writePage(packets: List<ByteArray>, granule: Long, flags: Int) {
        val lacing = ByteArrayOutputStream()
        packets.forEach { packet ->
            repeat(packet.size / 255) { lacing.write(255) }
            lacing.write(packet.size % 255)
        }
        val table = lacing.toByteArray()
        require(table.size <= MAX_SEGMENTS)
        val body = packets.fold(ByteArrayOutputStream()) { buffer, packet -> buffer.apply { write(packet) } }.toByteArray()
        val header = ByteArray(27 + table.size)
        "OggS".toByteArray(Charsets.US_ASCII).copyInto(header)
        header[4] = 0 // version
        header[5] = flags.toByte()
        putLe(header, 6, granule, 8)
        putLe(header, 14, serial.toLong(), 4)
        putLe(header, 18, sequence.toLong(), 4)
        // The checksum (22..25) is computed with these bytes at zero.
        header[26] = table.size.toByte()
        table.copyInto(header, 27)
        val crc = oggCrc(oggCrc(0, header), body)
        putLe(header, 22, crc.toLong(), 4)
        out.write(header)
        out.write(body)
        sequence++
    }

    companion object {
        /** libopus's look-ahead at 48 kHz, used when the encoder does not say. */
        const val DEFAULT_PRE_SKIP = 312
        private const val FLAG_BOS = 0x02
        private const val FLAG_EOS = 0x04
        private const val MAX_SEGMENTS = 255
        private const val PAGE_SAMPLES = 48_000

        /** The number of 48 kHz samples in an Opus packet, from its TOC byte (RFC 6716, 3.1). */
        fun samplesIn(packet: ByteArray): Int {
            if (packet.isEmpty()) return 0
            val toc = packet[0].toInt() and 0xFF
            val config = toc shr 3
            val frame = when {
                config < 12 -> intArrayOf(480, 960, 1920, 2880)[config % 4]
                config < 16 -> intArrayOf(480, 960)[config % 2]
                else -> intArrayOf(120, 240, 480, 960)[config % 4]
            }
            val frames = when (toc and 0x03) {
                0 -> 1
                1, 2 -> 2
                else -> if (packet.size > 1) packet[1].toInt() and 0x3F else 0
            }
            return frame * frames
        }

        /**
         * The encoder's delay in 48 kHz samples, from the codec-specific data Android's Opus
         * encoder hands out (its "AOPUSDLY" field, in nanoseconds), or null when it is not there.
         */
        fun preSkipFrom(codecConfig: ByteArray): Int? {
            val marker = "AOPUSDLY".toByteArray(Charsets.US_ASCII)
            val at = (0..codecConfig.size - marker.size - 16).firstOrNull { start ->
                marker.indices.all { codecConfig[start + it] == marker[it] }
            } ?: return null
            val nanoseconds = readLe(codecConfig, at + marker.size + 8, 8)
            if (nanoseconds <= 0 || nanoseconds > 1_000_000_000L) return null
            return (nanoseconds * 48_000L / 1_000_000_000L).toInt()
        }

        private val crcTable = IntArray(256) { index ->
            var crc = index shl 24
            repeat(8) { crc = if (crc and 0x80000000.toInt() != 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1 }
            crc
        }

        /** Ogg's CRC-32: polynomial 0x04C11DB7, not reflected, starting at zero. */
        internal fun oggCrc(start: Int, bytes: ByteArray): Int {
            var crc = start
            for (byte in bytes) crc = (crc shl 8) xor crcTable[((crc ushr 24) xor (byte.toInt() and 0xFF)) and 0xFF]
            return crc
        }

        private fun putLe(target: ByteArray, offset: Int, value: Long, size: Int) {
            for (index in 0 until size) target[offset + index] = (value ushr (8 * index)).toByte()
        }

        private fun readLe(source: ByteArray, offset: Int, size: Int): Long {
            var value = 0L
            for (index in 0 until size) value = value or ((source[offset + index].toLong() and 0xFF) shl (8 * index))
            return value
        }
    }
}
