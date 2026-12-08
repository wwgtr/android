package desu.inugram.helpers.tools

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

// entiny: strips identifying metadata per format on a copy; every result is checked to still open, and anything unsure falls back to an untouched copy so a file is never broken
object MetadataCleaner {
    class Result(val file: File, val cleaned: Boolean, val removed: List<String>)

    private val ZIP_DOCS = setOf("docx", "xlsx", "pptx", "docm", "xlsm", "pptm", "odt", "ods", "odp", "epub")
    private val MP4_FAMILY = setOf("mp4", "m4v", "mov", "m4a", "3gp", "3g2", "m4b")
    private val ZIP_TIME = 315532800000L + 12 * 3600_000L

    // entiny: under files/cache so the app's file provider can share the result; folders older than a day are dropped on the next run
    fun workDir(): File {
        val root = File(ApplicationLoader.applicationContext.filesDir, "cache/inu_clean")
        root.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 24 * 3600_000L) it.deleteRecursively() }
        return File(root, System.nanoTime().toString()).apply { mkdirs() }
    }

    fun clean(source: File, outName: String = source.name): Result {
        val out = File(workDir(), outName)
        source.copyTo(out, overwrite = true)
        val ext = source.extension.lowercase()
        val removed = ArrayList<String>()
        val head = runCatching { source.inputStream().use { s -> ByteArray(16).also { s.read(it) } } }.getOrDefault(ByteArray(16))
        val ok = try {
            when {
                isJpeg(head) -> cleanJpeg(source, out, removed)
                isPng(head) -> cleanPng(source, out, removed)
                isWebp(head) -> cleanWebp(source, out, removed)
                isGif(head) -> cleanGif(source, out, removed)
                isPdf(head) -> cleanPdf(out, removed)
                isId3(head) || ext == "mp3" -> cleanMp3(source, out, removed)
                isFlac(head) -> cleanFlac(source, out, removed)
                isOgg(head) -> cleanOgg(source, out, removed)
                isMp4(head) || ext in MP4_FAMILY -> cleanMp4(out, removed)
                ext in ZIP_DOCS -> cleanZipDoc(source, out, removed)
                else -> true
            }
        } catch (e: Throwable) {
            FileLog.e(e)
            false
        }
        if (!ok || !stillOpens(out, head, ext)) {
            source.copyTo(out, overwrite = true)
            return Result(out, false, emptyList())
        }
        return Result(out, removed.isNotEmpty(), removed)
    }

    // ---- detection

    private fun isJpeg(h: ByteArray) = h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte()
    private fun isPng(h: ByteArray) = h[0] == 0x89.toByte() && h[1] == 'P'.code.toByte() && h[2] == 'N'.code.toByte()
    private fun isWebp(h: ByteArray) = String(h, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(h, 8, 4, Charsets.ISO_8859_1) == "WEBP"
    private fun isGif(h: ByteArray) = String(h, 0, 4, Charsets.ISO_8859_1) == "GIF8"
    private fun isPdf(h: ByteArray) = String(h, 0, 5, Charsets.ISO_8859_1) == "%PDF-"
    private fun isId3(h: ByteArray) = String(h, 0, 3, Charsets.ISO_8859_1) == "ID3"
    private fun isFlac(h: ByteArray) = String(h, 0, 4, Charsets.ISO_8859_1) == "fLaC"
    private fun isOgg(h: ByteArray) = String(h, 0, 4, Charsets.ISO_8859_1) == "OggS"
    private fun isMp4(h: ByteArray) = String(h, 4, 4, Charsets.ISO_8859_1) == "ftyp"

    private fun stillOpens(file: File, head: ByteArray, ext: String): Boolean = try {
        when {
            isJpeg(head) || isPng(head) || isWebp(head) || isGif(head) -> {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, o)
                o.outWidth > 0 && o.outHeight > 0
            }
            isMp4(head) || ext in MP4_FAMILY || isOgg(head) || isFlac(head) || isId3(head) || ext == "mp3" -> {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(file.absolutePath)
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) != null ||
                        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) != null
                } finally {
                    runCatching { r.release() }
                }
            }
            ext in ZIP_DOCS -> ZipFile(file).use { it.size() > 0 }
            else -> file.length() > 0
        }
    } catch (e: Throwable) {
        FileLog.e(e)
        false
    }

    // ---- jpeg: drop app1..app15 (exif, xmp, iptc, makernotes, embedded thumbnails) and comments; keep jfif, icc and adobe colour info, re-add only the orientation

    private fun cleanJpeg(source: File, out: File, removed: MutableList<String>): Boolean {
        val orientation = runCatching { ExifInterface(source.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)
        val data = source.readBytes()
        val result = ByteArrayOutputStream(data.size)
        result.write(0xFF); result.write(0xD8)
        var orientPending = orientation in 2..8
        var i = 2
        while (i + 4 <= data.size) {
            if (data[i] != 0xFF.toByte()) return false
            val marker = data[i + 1].toInt() and 0xFF
            if (marker == 0xFF) { i++; continue }
            if (marker == 0xDA) {
                if (orientPending) result.write(orientationApp1(orientation))
                result.write(data, i, data.size - i)
                out.writeBytes(result.toByteArray())
                return true
            }
            if (marker == 0xD8 || marker in 0xD0..0xD7 || marker == 0x01) { result.write(data, i, 2); i += 2; continue }
            val len = ((data[i + 2].toInt() and 0xFF) shl 8) or (data[i + 3].toInt() and 0xFF)
            if (len < 2 || i + 2 + len > data.size) return false
            val id = String(data, i + 4, minOf(12, len - 2).coerceAtLeast(0), Charsets.ISO_8859_1)
            val keep = when (marker) {
                0xE0 -> true
                0xE2 -> id.startsWith("ICC_PROFILE")
                0xEE -> id.startsWith("Adobe")
                in 0xE1..0xEF -> false
                0xFE -> false
                else -> true
            }
            if (orientPending && marker != 0xE0) {
                result.write(orientationApp1(orientation))
                orientPending = false
            }
            if (keep) result.write(data, i, len + 2) else removed.add(jpegName(marker, id))
            i += len + 2
        }
        return false
    }

    private fun jpegName(marker: Int, id: String): String = when {
        marker == 0xFE -> "comment"
        id.startsWith("Exif") -> "EXIF (camera, GPS, dates)"
        id.startsWith("http") -> "XMP"
        marker == 0xED -> "IPTC"
        else -> "APP" + (marker - 0xE0)
    }

    private fun orientationApp1(o: Int): ByteArray {
        val tiff = byteArrayOf(
            'M'.code.toByte(), 'M'.code.toByte(), 0, 42, 0, 0, 0, 8,
            0, 1,
            0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, o.toByte(), 0, 0,
            0, 0, 0, 0,
        )
        val payload = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + tiff
        val len = payload.size + 2
        return byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), len.toByte()) + payload
    }

    // ---- png: text chunks, exif, timestamps go; image, palette, transparency, colour and apng chunks stay

    private val PNG_KEEP = setOf("IHDR", "PLTE", "IDAT", "IEND", "tRNS", "gAMA", "cHRM", "sRGB", "iCCP", "sBIT", "pHYs", "acTL", "fcTL", "fdAT", "bKGD", "cICP")

    private fun cleanPng(source: File, out: File, removed: MutableList<String>): Boolean {
        val data = source.readBytes()
        val result = ByteArrayOutputStream(data.size)
        result.write(data, 0, 8)
        var i = 8
        while (i + 12 <= data.size) {
            val len = readInt(data, i)
            if (len < 0 || i + 12 + len > data.size) return false
            val type = String(data, i + 4, 4, Charsets.ISO_8859_1)
            if (type in PNG_KEEP) result.write(data, i, len + 12) else removed.add("PNG $type")
            i += len + 12
            if (type == "IEND") break
        }
        out.writeBytes(result.toByteArray())
        return true
    }

    // ---- webp: exif and xmp chunks go and the extended header stops announcing them

    private fun cleanWebp(source: File, out: File, removed: MutableList<String>): Boolean {
        val data = source.readBytes()
        val body = ByteArrayOutputStream(data.size)
        var i = 12
        while (i + 8 <= data.size) {
            val type = String(data, i, 4, Charsets.ISO_8859_1)
            val len = readIntLe(data, i + 4)
            val total = 8 + len + (len and 1)
            if (len < 0 || i + 8 + len > data.size) return false
            when (type) {
                "EXIF", "XMP " -> removed.add("WebP ${type.trim()}")
                "VP8X" -> {
                    val chunk = data.copyOfRange(i, minOf(i + total, data.size))
                    chunk[8] = (chunk[8].toInt() and 0x08.inv() and 0x04.inv()).toByte()
                    body.write(chunk)
                }
                else -> body.write(data, i, minOf(total, data.size - i))
            }
            i += total
        }
        val bytes = body.toByteArray()
        val riff = ByteArrayOutputStream(bytes.size + 12)
        riff.write("RIFF".toByteArray(Charsets.ISO_8859_1))
        riff.write(intLe(bytes.size + 4))
        riff.write("WEBP".toByteArray(Charsets.ISO_8859_1))
        riff.write(bytes)
        out.writeBytes(riff.toByteArray())
        return true
    }

    // ---- gif: comments and application blocks go, except the netscape loop block

    private fun cleanGif(source: File, out: File, removed: MutableList<String>): Boolean {
        val d = source.readBytes()
        val r = ByteArrayOutputStream(d.size)
        if (d.size < 13) return false
        val flags = d[10].toInt() and 0xFF
        var i = 13 + if (flags and 0x80 != 0) 3 * (1 shl ((flags and 7) + 1)) else 0
        if (i > d.size) return false
        r.write(d, 0, i)
        fun subBlocksEnd(start: Int): Int {
            var p = start
            while (p < d.size) {
                val n = d[p].toInt() and 0xFF
                p += 1 + n
                if (n == 0) return p
            }
            return -1
        }
        while (i < d.size) {
            when (d[i].toInt() and 0xFF) {
                0x3B -> { r.write(0x3B); out.writeBytes(r.toByteArray()); return true }
                0x21 -> {
                    val label = d[i + 1].toInt() and 0xFF
                    val end = subBlocksEnd(i + 2)
                    if (end < 0) return false
                    val app = if (label == 0xFF && i + 14 <= d.size) String(d, i + 3, 11, Charsets.ISO_8859_1) else ""
                    val keep = label == 0xF9 || label == 0x01 || (label == 0xFF && (app.startsWith("NETSCAPE2.0") || app.startsWith("ANIMEXTS1.0")))
                    if (keep) r.write(d, i, end - i) else removed.add(if (label == 0xFE) "GIF comment" else "GIF app block")
                    i = end
                }
                0x2C -> {
                    if (i + 10 > d.size) return false
                    val lf = d[i + 9].toInt() and 0xFF
                    var p = i + 10 + if (lf and 0x80 != 0) 3 * (1 shl ((lf and 7) + 1)) else 0
                    p += 1
                    val end = subBlocksEnd(p)
                    if (end < 0) return false
                    r.write(d, i, end - i)
                    i = end
                }
                else -> return false
            }
        }
        return false
    }

    // ---- pdf: the info dictionary and xmp stream are unlinked and their text blanked in place, so every offset stays valid

    private fun cleanPdf(out: File, removed: MutableList<String>): Boolean {
        RandomAccessFile(out, "rw").use { f ->
            val bytes = ByteArray(f.length().toInt())
            f.readFully(bytes)
            val text = String(bytes, Charsets.ISO_8859_1)
            fun blank(start: Int, end: Int) {
                f.seek(start.toLong())
                f.write(ByteArray(end - start) { ' '.code.toByte() })
            }
            val infoRefs = Regex("/Info\\s+(\\d+)\\s+(\\d+)\\s+R").findAll(text).toList()
            for (m in infoRefs) {
                val obj = Regex("(?<![0-9])" + m.groupValues[1] + "\\s+" + m.groupValues[2] + "\\s+obj").find(text)
                if (obj != null) {
                    val open = text.indexOf("<<", obj.range.last)
                    val close = text.indexOf("endobj", obj.range.last)
                    if (open in 0 until close) {
                        val dictEnd = text.lastIndexOf(">>", close)
                        if (dictEnd > open + 2) blank(open + 2, dictEnd)
                    }
                }
                blank(m.range.first, m.range.last + 1)
                removed.add("PDF info (author, title, producer, dates)")
            }
            for (m in Regex("/Metadata\\s+\\d+\\s+\\d+\\s+R").findAll(text)) {
                blank(m.range.first, m.range.last + 1)
                removed.add("PDF XMP")
            }
        }
        return true
    }

    // ---- mp3: id3v2 at the start, id3v1 and ape tags at the end

    private fun cleanMp3(source: File, out: File, removed: MutableList<String>): Boolean {
        val d = source.readBytes()
        var start = 0
        while (d.size - start > 10 && String(d, start, 3, Charsets.ISO_8859_1) == "ID3") {
            val size = ((d[start + 6].toInt() and 0x7F) shl 21) or ((d[start + 7].toInt() and 0x7F) shl 14) or ((d[start + 8].toInt() and 0x7F) shl 7) or (d[start + 9].toInt() and 0x7F)
            val footer = if (d[start + 5].toInt() and 0x10 != 0) 10 else 0
            start += 10 + size + footer
            removed.add("ID3v2 (title, artist, cover, comments)")
        }
        var end = d.size
        if (end - start > 128 && String(d, end - 128, 3, Charsets.ISO_8859_1) == "TAG") { end -= 128; removed.add("ID3v1") }
        if (end - start > 32 && String(d, end - 32, 8, Charsets.ISO_8859_1) == "APETAGEX") {
            val size = readIntLe(d, end - 20)
            if (size in 32..(end - start)) { end -= size; if (end - start > 32 && String(d, end - 32, 8, Charsets.ISO_8859_1) == "APETAGEX") end -= 32; removed.add("APE tag") }
        }
        if (start >= end) return false
        out.outputStream().use { it.write(d, start, end - start) }
        return true
    }

    // ---- flac: only streaminfo and seektable survive

    private fun cleanFlac(source: File, out: File, removed: MutableList<String>): Boolean {
        val d = source.readBytes()
        val blocks = ArrayList<ByteArray>()
        var i = 4
        var last = false
        while (!last && i + 4 <= d.size) {
            val h = d[i].toInt() and 0xFF
            last = h and 0x80 != 0
            val type = h and 0x7F
            val len = ((d[i + 1].toInt() and 0xFF) shl 16) or ((d[i + 2].toInt() and 0xFF) shl 8) or (d[i + 3].toInt() and 0xFF)
            if (i + 4 + len > d.size) return false
            if (type == 0 || type == 3) blocks.add(d.copyOfRange(i, i + 4 + len))
            else removed.add(when (type) { 4 -> "FLAC tags"; 6 -> "FLAC cover"; 2 -> "FLAC app"; else -> "FLAC block $type" })
            i += 4 + len
        }
        if (blocks.isEmpty() || (blocks[0][0].toInt() and 0x7F) != 0) return false
        val r = ByteArrayOutputStream(d.size)
        r.write(d, 0, 4)
        blocks.forEachIndexed { n, b ->
            b[0] = ((b[0].toInt() and 0x7F) or (if (n == blocks.lastIndex) 0x80 else 0)).toByte()
            r.write(b)
        }
        r.write(d, i, d.size - i)
        out.writeBytes(r.toByteArray())
        return true
    }

    // ---- ogg (opus, vorbis): the comment header is rebuilt with only the vendor string when it sits alone in its page

    private fun cleanOgg(source: File, out: File, removed: MutableList<String>): Boolean {
        val d = source.readBytes()
        val pages = ArrayList<IntRange>()
        var i = 0
        while (i + 27 <= d.size && pages.size < 3) {
            if (String(d, i, 4, Charsets.ISO_8859_1) != "OggS") return false
            val segs = d[i + 26].toInt() and 0xFF
            var body = 0
            for (s in 0 until segs) body += d[i + 27 + s].toInt() and 0xFF
            val end = i + 27 + segs + body
            if (end > d.size) return false
            pages.add(i until end)
            i = end
        }
        if (pages.size < 2) return true
        val page = pages[1]
        val segs = d[page.first + 26].toInt() and 0xFF
        val laces = IntArray(segs) { d[page.first + 27 + it].toInt() and 0xFF }
        var firstLaces = 0
        var packetLen = 0
        while (firstLaces < segs) {
            packetLen += laces[firstLaces]
            firstLaces++
            if (laces[firstLaces - 1] < 255) break
        }
        if (firstLaces == segs && laces[segs - 1] == 255) return true
        val bodyStart = page.first + 27 + segs
        val packet = d.copyOfRange(bodyStart, bodyStart + packetLen)
        val magicLen = when {
            packet.size > 8 && String(packet, 0, 8, Charsets.ISO_8859_1) == "OpusTags" -> 8
            packet.size > 7 && packet[0] == 3.toByte() && String(packet, 1, 6, Charsets.ISO_8859_1) == "vorbis" -> 7
            else -> return true
        }
        val vendorLen = readIntLe(packet, magicLen)
        if (vendorLen < 0 || magicLen + 4 + vendorLen > packet.size) return false
        val np = ByteArrayOutputStream()
        np.write(packet, 0, magicLen + 4 + vendorLen)
        np.write(intLe(0))
        if (magicLen == 7) np.write(1)
        val newPacket = np.toByteArray()
        val lacing = ByteArrayOutputStream()
        var left = newPacket.size
        while (left >= 255) { lacing.write(255); left -= 255 }
        lacing.write(left)
        for (k in firstLaces until segs) lacing.write(laces[k])
        val lace = lacing.toByteArray()
        if (lace.size > 255) return true
        val header = d.copyOfRange(page.first, page.first + 27)
        header[26] = lace.size.toByte()
        for (k in 22..25) header[k] = 0
        val rest = d.copyOfRange(bodyStart + packetLen, page.last + 1)
        val newPage = header + lace + newPacket + rest
        val crc = oggCrc(newPage)
        newPage[22] = crc.toByte(); newPage[23] = (crc shr 8).toByte(); newPage[24] = (crc shr 16).toByte(); newPage[25] = (crc shr 24).toByte()
        out.outputStream().use { o ->
            o.write(d, 0, page.first)
            o.write(newPage)
            o.write(d, page.last + 1, d.size - page.last - 1)
        }
        removed.add("Ogg tags")
        return true
    }

    private val OGG_TABLE = IntArray(256).also { t ->
        for (i in 0 until 256) {
            var r = i shl 24
            repeat(8) { r = if (r and 0x80000000.toInt() != 0) (r shl 1) xor 0x04C11DB7 else r shl 1 }
            t[i] = r
        }
    }

    private fun oggCrc(b: ByteArray): Int {
        var crc = 0
        for (x in b) crc = (crc shl 8) xor OGG_TABLE[((crc ushr 24) xor (x.toInt() and 0xFF)) and 0xFF]
        return crc
    }

    // ---- mp4 family: user data, metadata and xmp boxes are renamed to "free" and creation times zeroed, so sizes and offsets never move

    private fun cleanMp4(out: File, removed: MutableList<String>): Boolean {
        RandomAccessFile(out, "rw").use { f -> walkBoxes(f, 0, f.length(), 0, removed) }
        return true
    }

    private val CONTAINERS = setOf("moov", "trak", "mdia", "minf", "stbl", "edts", "dinf", "meco")
    private val STRIP = setOf("udta", "meta", "uuid", "XMP_", "©xyz", "loci")

    private fun walkBoxes(f: RandomAccessFile, from: Long, to: Long, depth: Int, removed: MutableList<String>) {
        var pos = from
        val head = ByteArray(16)
        while (pos + 8 <= to && depth < 8) {
            f.seek(pos)
            f.readFully(head, 0, 8)
            var size = readInt(head, 0).toLong() and 0xFFFFFFFFL
            val type = String(head, 4, 4, Charsets.ISO_8859_1)
            var headerLen = 8
            if (size == 1L) {
                f.readFully(head, 8, 8)
                size = readLong(head, 8)
                headerLen = 16
            } else if (size == 0L) size = to - pos
            if (size < headerLen || pos + size > to) return
            when {
                type in STRIP && !(type == "meta" && depth == 0 && isHeif(f)) -> {
                    f.seek(pos + 4)
                    f.write("free".toByteArray(Charsets.ISO_8859_1))
                    f.seek(pos + headerLen)
                    var left = size - headerLen
                    val zeros = ByteArray(8192)
                    while (left > 0) {
                        val n = minOf(left, zeros.size.toLong()).toInt()
                        f.write(zeros, 0, n)
                        left -= n
                    }
                    removed.add("MP4 $type")
                }
                type == "mvhd" || type == "tkhd" || type == "mdhd" -> zeroTimes(f, pos + headerLen, removed)
                type in CONTAINERS -> walkBoxes(f, pos + headerLen, pos + size, depth + 1, removed)
            }
            pos += size
        }
    }

    // entiny: heif and avif keep their image items in the top-level meta box, so it must stay
    private fun isHeif(f: RandomAccessFile): Boolean {
        val b = ByteArray(12)
        f.seek(0)
        f.readFully(b)
        val brand = String(b, 8, 4, Charsets.ISO_8859_1)
        return brand in setOf("heic", "heix", "mif1", "msf1", "avif", "avis", "hevc")
    }

    private fun zeroTimes(f: RandomAccessFile, at: Long, removed: MutableList<String>) {
        f.seek(at)
        val version = f.read()
        f.seek(at + 4)
        f.write(ByteArray(if (version == 1) 16 else 8))
        if (removed.none { it == "MP4 dates" }) removed.add("MP4 dates")
    }

    // ---- office and odf: author, company, edit time and dates are replaced; every other part is copied as is with neutral timestamps

    private fun cleanZipDoc(source: File, out: File, removed: MutableList<String>): Boolean {
        ZipFile(source).use { zip ->
            ZipOutputStream(out.outputStream()).use { zos ->
                val mimetype = zip.getEntry("mimetype")
                if (mimetype != null) {
                    val bytes = zip.getInputStream(mimetype).use { it.readBytes() }
                    val e = ZipEntry("mimetype").apply {
                        method = ZipEntry.STORED
                        size = bytes.size.toLong()
                        compressedSize = bytes.size.toLong()
                        crc = CRC32().apply { update(bytes) }.value
                        time = ZIP_TIME
                    }
                    zos.putNextEntry(e)
                    zos.write(bytes)
                    zos.closeEntry()
                }
                for (entry in zip.entries()) {
                    if (entry.name == "mimetype") continue
                    val bytes = when (entry.name) {
                        "docProps/core.xml" -> { removed.add("author, editor, dates"); CORE_XML.toByteArray() }
                        "docProps/app.xml" -> { removed.add("company, app, edit time"); APP_XML.toByteArray() }
                        "docProps/custom.xml" -> { removed.add("custom properties"); CUSTOM_XML.toByteArray() }
                        "meta.xml" -> { removed.add("ODF meta"); ODF_META.toByteArray() }
                        else -> zip.getInputStream(entry).use { it.readBytes() }
                    }
                    zos.putNextEntry(ZipEntry(entry.name).apply { time = ZIP_TIME })
                    zos.write(bytes)
                    zos.closeEntry()
                }
            }
        }
        return true
    }

    private const val CORE_XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" xmlns:dcmitype=\"http://purl.org/dc/dcmitype/\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"></cp:coreProperties>"
    private const val APP_XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\" xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\"></Properties>"
    private const val CUSTOM_XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/custom-properties\" xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\"></Properties>"
    private const val ODF_META = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-meta xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" office:version=\"1.2\"><office:meta/></office:document-meta>"

    // ---- bytes

    private fun readInt(b: ByteArray, at: Int) =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)

    private fun readIntLe(b: ByteArray, at: Int) =
        (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)

    private fun readLong(b: ByteArray, at: Int) = (readInt(b, at).toLong() shl 32) or (readInt(b, at + 4).toLong() and 0xFFFFFFFFL)

    private fun intLe(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
}
