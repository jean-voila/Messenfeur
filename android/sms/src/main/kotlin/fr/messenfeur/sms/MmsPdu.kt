package fr.messenfeur.sms

import java.io.ByteArrayOutputStream

/**
 * Encodes an MMS send request (m-send-req, OMA MMS encapsulation 1.2) for
 * SmsManager.sendMultimediaMessage. Android has no public PDU composer, so this writes the
 * few headers a send needs: recipients, a multipart/related body and its SMIL layout.
 */
internal object MmsPdu {

    class Part(val mimeType: String, val name: String, val data: ByteArray) {
        val isText: Boolean get() = mimeType == "text/plain"
    }

    fun sendRequest(recipients: List<String>, parts: List<Part>, transactionId: String): ByteArray {
        require(recipients.isNotEmpty() && parts.isNotEmpty())
        val out = ByteArrayOutputStream()
        out.write(MESSAGE_TYPE); out.write(M_SEND_REQ)
        out.write(TRANSACTION_ID); text(out, transactionId)
        out.write(MMS_VERSION); out.write(0x80 or 0x12) // 1.2
        out.write(FROM); out.write(1); out.write(INSERT_ADDRESS_TOKEN)
        recipients.forEach { out.write(TO); text(out, "${it.filter { c -> c.isDigit() || c == '+' }}/TYPE=PLMN") }
        out.write(MESSAGE_CLASS); out.write(CLASS_PERSONAL)

        val withSmil = listOf(Part("application/smil", SMIL_NAME, smil(parts).toByteArray())) + parts
        out.write(CONTENT_TYPE)
        val type = ByteArrayOutputStream().apply {
            write(MULTIPART_RELATED)
            write(PARAM_TYPE); text(this, "application/smil")
            write(PARAM_START); text(this, "<$SMIL_NAME>")
        }.toByteArray()
        valueLength(out, type.size); out.write(type)

        uintvar(out, withSmil.size)
        withSmil.forEachIndexed { index, part -> writePart(out, part, if (index == 0) SMIL_NAME else part.name) }
        return out.toByteArray()
    }

    /** A layout that shows each picture or video above the text, one slide per part. */
    fun smil(parts: List<Part>): String = buildString {
        append("<smil><head><layout><root-layout/>")
        append("<region id=\"Image\" left=\"0\" top=\"0\" width=\"100%\" height=\"80%\" fit=\"meet\"/>")
        append("<region id=\"Text\" left=\"0\" top=\"80%\" width=\"100%\" height=\"20%\" fit=\"scroll\"/>")
        append("</layout></head><body>")
        parts.forEach { part ->
            append("<par dur=\"5000ms\">")
            val element = when {
                part.isText -> "text src=\"${part.name}\" region=\"Text\""
                part.mimeType.startsWith("image/") -> "img src=\"${part.name}\" region=\"Image\""
                part.mimeType.startsWith("video/") -> "video src=\"${part.name}\" region=\"Image\""
                part.mimeType.startsWith("audio/") -> "audio src=\"${part.name}\""
                else -> "ref src=\"${part.name}\""
            }
            append("<$element/></par>")
        }
        append("</body></smil>")
    }

    /** A file name a PDU can carry: ASCII letters, digits, dots, dashes and underscores. */
    fun partName(index: Int, mimeType: String, original: String?): String {
        val cleaned = original.orEmpty().map { if (it.isLetterOrDigit() && it.code < 0x80 || it in ".-_") it else '_' }.joinToString("")
        if (cleaned.isNotBlank() && '.' in cleaned) return cleaned.takeLast(40)
        val extension = when (mimeType) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            "video/mp4" -> "mp4"
            "video/3gpp" -> "3gp"
            "audio/mp4", "audio/aac" -> "m4a"
            "text/plain" -> "txt"
            else -> "bin"
        }
        return "part$index.$extension"
    }

    private fun writePart(out: ByteArrayOutputStream, part: Part, name: String) {
        val headers = ByteArrayOutputStream()
        val type = ByteArrayOutputStream().apply {
            text(this, part.mimeType)
            if (part.isText || part.mimeType == "application/smil") { write(PARAM_CHARSET); write(0x80 or UTF_8) }
            write(PARAM_NAME); text(this, name)
        }.toByteArray()
        valueLength(headers, type.size); headers.write(type)
        headers.write(CONTENT_ID); headers.write(QUOTE); headers.write("<$name>".toByteArray(Charsets.US_ASCII)); headers.write(0)
        headers.write(CONTENT_LOCATION); text(headers, name)
        val headerBytes = headers.toByteArray()
        uintvar(out, headerBytes.size)
        uintvar(out, part.data.size)
        out.write(headerBytes)
        out.write(part.data)
    }

    private fun text(out: ByteArrayOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.isNotEmpty() && bytes[0].toInt() and 0x80 != 0) out.write(0x7F)
        out.write(bytes); out.write(0)
    }

    private fun valueLength(out: ByteArrayOutputStream, length: Int) {
        if (length <= 30) out.write(length) else { out.write(0x1F); uintvar(out, length) }
    }

    fun uintvar(out: ByteArrayOutputStream, value: Int) {
        require(value >= 0)
        val groups = ArrayDeque<Int>()
        var rest = value
        groups.addFirst(rest and 0x7F)
        rest = rest ushr 7
        while (rest > 0) {
            groups.addFirst(0x80 or (rest and 0x7F))
            rest = rest ushr 7
        }
        groups.forEach(out::write)
    }

    private const val SMIL_NAME = "smil.xml"

    // Header fields (short-integer encoded).
    private const val MESSAGE_TYPE = 0x8C
    private const val TRANSACTION_ID = 0x98
    private const val MMS_VERSION = 0x8D
    private const val FROM = 0x89
    private const val TO = 0x97
    private const val MESSAGE_CLASS = 0x8A
    private const val CONTENT_TYPE = 0x84
    private const val CONTENT_LOCATION = 0x8E
    private const val CONTENT_ID = 0xC0

    // Values.
    private const val M_SEND_REQ = 0x80
    private const val INSERT_ADDRESS_TOKEN = 0x81
    private const val CLASS_PERSONAL = 0x80
    private const val MULTIPART_RELATED = 0xB3
    private const val PARAM_CHARSET = 0x81
    private const val PARAM_NAME = 0x85
    private const val PARAM_TYPE = 0x89
    private const val PARAM_START = 0x8A
    private const val UTF_8 = 106
    private const val QUOTE = 0x22
}
