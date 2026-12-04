package fr.messenfeur.sms

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class MmsPduTest {

    @Test
    fun encodesUintvarsLikeWsp() {
        fun encode(value: Int) = ByteArrayOutputStream().also { MmsPdu.uintvar(it, value) }.toByteArray().map { it.toInt() and 0xFF }
        assertEquals(listOf(0x00), encode(0))
        assertEquals(listOf(0x7F), encode(127))
        assertEquals(listOf(0x81, 0x00), encode(128))
        assertEquals(listOf(0x83, 0x98, 0x5F), encode(52_319))
    }

    @Test
    fun sendRequestStartsWithItsHeadersAndEndsWithThePicture() {
        val picture = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())
        val pdu = MmsPdu.sendRequest(
            recipients = listOf("+33 6 00 00 00 01"),
            parts = listOf(MmsPdu.Part("image/jpeg", "photo.jpg", picture), MmsPdu.Part("text/plain", "text.txt", "Salut".toByteArray())),
            transactionId = "T1",
        )
        val head = pdu.take(10).map { it.toInt() and 0xFF }
        // m-send-req, transaction "T1", version 1.2, From: insert-address-token.
        assertEquals(listOf(0x8C, 0x80, 0x98, 'T'.code, '1'.code, 0, 0x8D, 0x92, 0x89, 0x01), head)
        val ascii = String(pdu, Charsets.ISO_8859_1)
        assertTrue(ascii.contains("+33600000001/TYPE=PLMN\u0000"))
        assertTrue(ascii.contains("application/smil"))
        assertTrue(ascii.contains("<img src=\"photo.jpg\" region=\"Image\"/>"))
        // The last part is the text, right after the picture's bytes and the text's headers.
        assertTrue(ascii.endsWith("Salut"))
        val pictureAt = ascii.indexOf(String(picture, Charsets.ISO_8859_1))
        assertTrue(pictureAt > 0)
        assertArrayEquals(picture, pdu.copyOfRange(pictureAt, pictureAt + picture.size))
    }

    @Test
    fun partNamesStayAscii() {
        assertEquals("photo__t_.jpg", MmsPdu.partName(0, "image/jpeg", "photo été.jpg"))
        assertEquals("part2.mp4", MmsPdu.partName(2, "video/mp4", null))
        assertEquals("clip.mp4", MmsPdu.partName(1, "video/mp4", "clip.mp4"))
    }
}
