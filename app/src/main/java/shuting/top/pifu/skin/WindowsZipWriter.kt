package shuting.top.pifu.skin

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Calendar
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Minimal ZIP writer producing Windows-friendly metadata:
 *   - version made by 20 (MS-DOS/FAT, create_system = 0)
 *   - version needed 20
 *   - directories: stored, external attr 0x10
 *   - files: deflated, external attr 0x20
 *   - UTF-8 flag (0x0800) only when a name contains non-ASCII
 *   - pure ASCII names in practice (output file name is sanitized by the composer)
 */
object WindowsZipWriter {
    class Entry(val name: String, val data: ByteArray, val isDir: Boolean = false)

    fun write(out: OutputStream, entries: List<Entry>) {
        val now = Calendar.getInstance()
        val dosTime = ((now.get(Calendar.HOUR_OF_DAY) shl 11) or (now.get(Calendar.MINUTE) shl 5) or (now.get(Calendar.SECOND) / 2)) and 0xFFFF
        val dosDate = (((now.get(Calendar.YEAR) - 1980) shl 9) or ((now.get(Calendar.MONTH) + 1) shl 5) or now.get(Calendar.DAY_OF_MONTH)) and 0xFFFF

        class Central(val nameBytes: ByteArray, val flags: Int, val method: Int, val crc: Long,
                      val compSize: Long, val uncompSize: Long, val extAttr: Long, val offset: Long, val isDir: Boolean)

        val centrals = ArrayList<Central>()
        var offset = 0L

        fun writeShortLe(o: OutputStream, v: Int) { o.write(v and 0xFF); o.write((v shr 8) and 0xFF) }
        fun writeIntLe(o: OutputStream, v: Long) {
            o.write((v and 0xFF).toInt()); o.write(((v shr 8) and 0xFF).toInt())
            o.write(((v shr 16) and 0xFF).toInt()); o.write(((v shr 24) and 0xFF).toInt())
        }

        for (e in entries) {
            var name = e.name.replace('\\', '/')
            if (e.isDir && !name.endsWith("/")) name += "/"
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            val ascii = nameBytes.all { it in 0..127 }
            val flags = if (ascii) 0 else 0x0800
            val method: Int
            val payload: ByteArray
            val crc: Long
            val uncompSize: Long
            if (e.isDir) {
                method = 0
                payload = ByteArray(0)
                crc = 0L
                uncompSize = 0L
            } else {
                method = 8
                uncompSize = e.data.size.toLong()
                val c = CRC32().apply { update(e.data) }.value
                crc = c
                payload = deflateRaw(e.data)
            }
            val compSize = payload.size.toLong()
            val extAttr = if (e.isDir) 0x10L else 0x20L

            // Local file header
            writeIntLe(out, 0x04034b50L)
            writeShortLe(out, 20)            // version needed
            writeShortLe(out, flags)
            writeShortLe(out, method)
            writeShortLe(out, dosTime)
            writeShortLe(out, dosDate)
            writeIntLe(out, crc)
            writeIntLe(out, compSize)
            writeIntLe(out, uncompSize)
            writeShortLe(out, nameBytes.size)
            writeShortLe(out, 0)             // extra len
            out.write(nameBytes)
            out.write(payload)

            centrals.add(Central(nameBytes, flags, method, crc, compSize, uncompSize, extAttr, offset, e.isDir))
            offset += 30L + nameBytes.size + compSize
        }

        val cdStart = offset
        var cdSize = 0L
        for (c in centrals) {
            writeIntLe(out, 0x02014b50L)     // central dir signature
            writeShortLe(out, 20)            // version made by: 0x0014 = MS-DOS, v2.0
            writeShortLe(out, 20)            // version needed
            writeShortLe(out, c.flags)
            writeShortLe(out, c.method)
            writeShortLe(out, dosTime)
            writeShortLe(out, dosDate)
            writeIntLe(out, c.crc)
            writeIntLe(out, c.compSize)
            writeIntLe(out, c.uncompSize)
            writeShortLe(out, c.nameBytes.size)
            writeShortLe(out, 0)             // extra len
            writeShortLe(out, 0)             // comment len
            writeShortLe(out, 0)             // disk number start
            writeShortLe(out, 0)             // internal attrs
            writeIntLe(out, c.extAttr)       // external attrs
            writeIntLe(out, c.offset)        // relative offset of local header
            out.write(c.nameBytes)
            cdSize += 46L + c.nameBytes.size
        }

        // End of central directory
        writeIntLe(out, 0x06054b50L)
        writeShortLe(out, 0)
        writeShortLe(out, 0)
        writeShortLe(out, centrals.size)
        writeShortLe(out, centrals.size)
        writeIntLe(out, cdSize)
        writeIntLe(out, cdStart)
        writeShortLe(out, 0)
        out.flush()
    }

    private fun deflateRaw(data: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream(data.size.coerceAtLeast(64))
        val buf = ByteArray(16 * 1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) out.write(buf, 0, n) else break
        }
        deflater.end()
        return out.toByteArray()
    }
}
