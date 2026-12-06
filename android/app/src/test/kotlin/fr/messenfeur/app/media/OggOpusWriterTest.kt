package fr.messenfeur.app.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OggOpusWriterTest {

    /** A 20 ms CELT fullband packet (config 31, one frame) of [size] bytes. */
    private fun packet(size: Int) = ByteArray(size) { if (it == 0) (31 shl 3).toByte() else it.toByte() }

    private class Page(val flags: Int, val granule: Long, val sequence: Int, val segments: IntArray, val body: ByteArray)

    private fun pages(file: ByteArray): List<Page> {
        val pages = mutableListOf<Page>()
        var at = 0
        while (at < file.size) {
            assertEquals("OggS", String(file, at, 4, Charsets.US_ASCII))
            fun le(offset: Int, size: Int) = (0 until size).fold(0L) { value, index -> value or ((file[at + offset + index].toLong() and 0xFF) shl (8 * index)) }
            val count = file[at + 26].toInt() and 0xFF
            val segments = IntArray(count) { file[at + 27 + it].toInt() and 0xFF }
            val length = segments.sum()
            val header = file.copyOfRange(at, at + 27 + count).also { for (i in 22..25) it[i] = 0 }
            val body = file.copyOfRange(at + 27 + count, at + 27 + count + length)
            val crc = OggOpusWriter.oggCrc(OggOpusWriter.oggCrc(0, header), body)
            assertEquals("page checksum", le(22, 4).toInt(), crc)
            pages += Page(file[at + 5].toInt(), le(6, 8), le(18, 4).toInt(), segments, body)
            at += 27 + count + length
        }
        return pages
    }

    @Test
    fun crcMatchesOggsReference() {
        // The checksum of "OggS" with Ogg's CRC-32 (polynomial 0x04C11DB7, no reflection).
        assertEquals(0x5FB0A94F, OggOpusWriter.oggCrc(0, "OggS".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun samplesFollowTheTocByte() {
        assertEquals(960, OggOpusWriter.samplesIn(byteArrayOf((31 shl 3).toByte())))
        assertEquals(480, OggOpusWriter.samplesIn(byteArrayOf((0 shl 3).toByte())))
        assertEquals(2880, OggOpusWriter.samplesIn(byteArrayOf((3 shl 3).toByte())))
        assertEquals(1920, OggOpusWriter.samplesIn(byteArrayOf(((31 shl 3) or 1).toByte())))
        assertEquals(3 * 960, OggOpusWriter.samplesIn(byteArrayOf(((31 shl 3) or 3).toByte(), 3)))
    }

    @Test
    fun writesHeadersThenAudioPagesWithGranules() {
        val writer = OggOpusWriter(serial = 7)
        writer.start(preSkip = 312)
        repeat(120) { writer.write(packet(80)) } // 2.4 s
        writer.write(packet(600)) // Spans three lacing values.
        val pages = pages(writer.finish())

        val head = pages[0]
        assertEquals(0x02, head.flags)
        assertEquals("OpusHead", String(head.body, 0, 8, Charsets.US_ASCII))
        assertEquals(1, head.body[9].toInt())
        assertEquals(312, (head.body[10].toInt() and 0xFF) or ((head.body[11].toInt() and 0xFF) shl 8))
        assertEquals("OpusTags", String(pages[1].body, 0, 8, Charsets.US_ASCII))
        assertEquals(0L, pages[1].granule)

        val audio = pages.drop(2)
        assertTrue(audio.size >= 3)
        assertEquals(0x04, audio.last().flags)
        assertEquals(121L * 960, audio.last().granule)
        audio.zipWithNext().forEach { (a, b) -> assertTrue(a.granule < b.granule) }
        assertEquals((0 until pages.size).toList(), pages.map { it.sequence })
        assertArrayEquals(intArrayOf(255, 255, 90), audio.last().segments.takeLast(3).toIntArray())
    }

    @Test
    fun preSkipIsReadFromAndroidCodecData() {
        val config = "AOPUSHDR".toByteArray() + ByteArray(8) + "AOPUSDLY".toByteArray() +
            byteArrayOf(8, 0, 0, 0, 0, 0, 0, 0) + longLe(6_500_000L) + "AOPUSPRL".toByteArray() + ByteArray(16)
        assertEquals(312, OggOpusWriter.preSkipFrom(config))
        assertEquals(null, OggOpusWriter.preSkipFrom(ByteArray(40)))
    }

    private fun longLe(value: Long) = ByteArray(8) { (value ushr (8 * it)).toByte() }
}
