package com.basoncao.ngherachu

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Ghép phụ đề mềm (softsub, tắt/bật được, không hardsub) vào MP4 bằng
 * cách hậu xử lý hộp MP4: thêm một track `tx3g` (mov_text) vào `moov`
 * và nối dữ liệu mẫu phụ đề trong một `mdat` mới ở cuối file.
 *
 * Vì sao tự ghi hộp: MediaMuxer của Android không hỗ trợ track phụ đề.
 * Cách này không nén lại hình/tiếng, chỉ thêm track chữ.
 *
 * An toàn offset: mẫu phụ đề nằm ở cuối file nên không xê dịch dữ liệu cũ.
 * Nếu `moov` nằm trước `mdat` (faststart), việc chèn track làm `mdat`
 * dịch đi đúng bằng kích thước track mới — code cộng phần dịch này vào
 * mọi mục `stco`/`co64` của các track cũ. Nếu `moov` nằm sau `mdat`
 * (MediaMuxer thường ghi vậy) thì offset cũ giữ nguyên.
 *
 * Trình phát: VLC và MX Player đọc được track tx3g trong MP4 và cho
 * tắt/bật phụ đề. Một số trình phát mặc định của máy/TV có thể bỏ qua
 * track phụ đề MP4; file SRT rời vẫn được xuất kèm như cũ.
 */
object Mp4SoftSub {

    class SoftSubException(message: String) : Exception(message)

    private data class Box(val type: String, val start: Long, val size: Long) {
        val contentStart: Long get() = start + headerSize
        val headerSize: Long get() = if (size == 1L) 16 else 8
        val end: Long get() = start + if (size == 1L) largeSize else size
        var largeSize: Long = 0
    }

    /** Một mẫu phụ đề trên timeline (ms), text rỗng = khoảng trống. */
    internal data class Sample(val durationMs: Long, val text: String)

    /**
     * Dựng danh sách mẫu tx3g phủ kín [0, durationMs]: cue có chữ xen kẽ
     * mẫu rỗng ở khoảng trống, để trình phát hiện/ẩn đúng lúc.
     */
    internal fun buildSamples(
        cues: List<TextExport.SubtitleCue>,
        durationMs: Long,
    ): List<Sample> {
        val sorted = cues
            .map {
                val start = (it.startSec * 1000).toLong().coerceAtLeast(0)
                val end = (it.endSec * 1000).toLong().coerceAtLeast(start + 100)
                Triple(start, end, it.text.trim())
            }
            .filter { it.third.isNotEmpty() }
            .sortedBy { it.first }
        val samples = mutableListOf<Sample>()
        var cursor = 0L
        for ((start, end, text) in sorted) {
            val cueStart = maxOf(start, cursor)
            if (cueStart > cursor) {
                samples += Sample(cueStart - cursor, "")
                cursor = cueStart
            }
            val cueEnd = maxOf(end, cursor + 100)
            samples += Sample(cueEnd - cursor, text)
            cursor = cueEnd
        }
        val total = maxOf(durationMs, cursor)
        if (total > cursor) {
            samples += Sample(total - cursor, "")
        }
        if (samples.isEmpty()) {
            samples += Sample(maxOf(durationMs, 1000), "")
        }
        return samples
    }

    /** Mã hóa một mẫu tx3g: uint16 độ dài + UTF-8. */
    internal fun encodeSample(text: String): ByteArray {
        val utf8 = text.toByteArray(Charsets.UTF_8)
        val clipped = if (utf8.size > 0xFFFF) utf8.copyOf(0xFFFF) else utf8
        val buffer = ByteBuffer.allocate(2 + clipped.size).order(ByteOrder.BIG_ENDIAN)
        buffer.putShort(clipped.size.toShort())
        buffer.put(clipped)
        return buffer.array()
    }

    /**
     * Thêm track phụ đề mềm vào [input] MP4, ghi ra [output].
     * [langCode] "vi"/"en" cho mã ngôn ngữ track; [title] tên track hiện
     * trong trình phát (hộp `udta/name` của track).
     */
    fun addSubtitleTrack(
        input: File,
        output: File,
        cues: List<TextExport.SubtitleCue>,
        durationSec: Double,
        langCode: String,
        title: String,
    ) {
        if (cues.isEmpty()) throw SoftSubException("Không có cue phụ đề để ghép.")
        val inputBytes = input.readBytes()
        val topBoxes = parseBoxes(inputBytes, 0, inputBytes.size.toLong())
        val moov = topBoxes.firstOrNull { it.type == "moov" }
            ?: throw SoftSubException("File MP4 không có hộp moov.")
        val mdat = topBoxes.firstOrNull { it.type == "mdat" }
            ?: throw SoftSubException("File MP4 không có hộp mdat.")
        if (moov.size == 1L) {
            throw SoftSubException("MP4 dùng hộp moov 64-bit, chưa ghép phụ đề mềm được.")
        }

        val durationMs = (durationSec * 1000).toLong().coerceAtLeast(1000)
        val samples = buildSamples(cues, durationMs)
        val encoded = samples.map { encodeSample(it.text) }
        val sampleDataSize = encoded.sumOf { it.size }
        val mdatHeaderSize = 8
        // Vị trí dữ liệu mẫu phụ đề trong file ra: cuối file + header mdat mới.
        // (Moov lớn thêm không ảnh hưởng vì mdat mới nối sau mọi thứ.)
        val trackId = nextTrackId(inputBytes, moov)
        val movieTimescale = movieTimescale(inputBytes, moov)
        // Kích thước track phụ thuộc offset mẫu (stco) nhưng offset mẫu lại
        // phụ thuộc kích thước moov mới nếu moov nằm trước phần nối thêm.
        // stco là 32-bit cố định nên kích thước track không đổi theo giá trị
        // offset: dựng thử với offset 0 để đo kích thước, rồi dựng thật.
        val probe = buildTrak(samples, encoded, 0, trackId, durationMs, langCode, title)
        val moovGrowth = probe.size.toLong()
        val subtitleDataOffset = inputBytes.size + moovGrowth + mdatHeaderSize
        if (subtitleDataOffset > 0xFFFF_FFFFL) {
            throw SoftSubException("Video quá lớn để ghép phụ đề mềm kiểu này.")
        }
        val trak = buildTrak(
            samples, encoded, subtitleDataOffset, trackId, durationMs, langCode, title,
        )
        check(trak.size == probe.size) { "Kích thước track phụ đề thay đổi bất thường." }
        check(movieTimescale > 0) { "Không đọc được timescale của MP4." }

        // Chèn trak vào cuối moov, tăng kích thước moov tương ứng.
        val out = ByteBuffer.allocate(
            inputBytes.size + trak.size + mdatHeaderSize + sampleDataSize,
        ).order(ByteOrder.BIG_ENDIAN)
        val moovEnd = moov.end.toInt()
        out.put(inputBytes, 0, moovEnd)
        out.put(trak)
        out.put(inputBytes, moovEnd, inputBytes.size - moovEnd)
        // Cập nhật kích thước moov.
        out.putInt(moov.start.toInt(), (moov.size + trak.size).toInt())
        // Nếu moov nằm trước mdat, dữ liệu cũ dịch đi trak.size byte:
        // cộng vào mọi stco/co64 của track cũ (không đụng track phụ đề mới,
        // offset của nó đã tính theo vị trí cuối file ra).
        if (moov.start < mdat.start) {
            adjustChunkOffsets(out, moov, trak.size.toLong())
        }
        // Nối mdat chứa mẫu phụ đề ở cuối file.
        out.position(inputBytes.size + trak.size)
        out.putInt(mdatHeaderSize + sampleDataSize)
        out.put("mdat".toByteArray(Charsets.US_ASCII))
        for (sample in encoded) out.put(sample)

        output.outputStream().use { it.write(out.array()) }
        if (!output.isFile || output.length() == 0L) {
            throw SoftSubException("Ghép phụ đề mềm thất bại (file ra trống).")
        }
    }

    // ------------------------------------------------------------ đọc hộp

    internal fun parseBoxes(bytes: ByteArray, start: Long, end: Long): List<Box> {
        val boxes = mutableListOf<Box>()
        var pos = start
        while (pos + 8 <= end && pos + 8 <= bytes.size) {
            val size32 = u32(bytes, pos)
            val type = String(bytes, pos.toInt() + 4, 4, Charsets.US_ASCII)
            val box = Box(type, pos, size32)
            when {
                size32 == 1L -> {
                    if (pos + 16 > bytes.size) break
                    box.largeSize = u64(bytes, pos + 8)
                    if (box.largeSize < 16) break
                }
                size32 == 0L -> box.largeSize = end - pos // hộp tới cuối file
                size32 < 8 -> break
            }
            val boxEnd = if (size32 == 0L) end else box.end
            if (boxEnd > end + 8 || boxEnd <= pos) break
            boxes += box
            pos = boxEnd
        }
        return boxes
    }

    private fun u32(bytes: ByteArray, at: Long): Long {
        val i = at.toInt()
        return ((bytes[i].toLong() and 0xFF) shl 24) or
            ((bytes[i + 1].toLong() and 0xFF) shl 16) or
            ((bytes[i + 2].toLong() and 0xFF) shl 8) or
            (bytes[i + 3].toLong() and 0xFF)
    }

    private fun u64(bytes: ByteArray, at: Long): Long {
        var value = 0L
        for (k in 0 until 8) {
            value = (value shl 8) or (bytes[at.toInt() + k].toLong() and 0xFF)
        }
        return value
    }

    private fun children(bytes: ByteArray, box: Box): List<Box> =
        parseBoxes(bytes, box.contentStart, box.end)

    private fun findChild(bytes: ByteArray, box: Box, type: String): Box? =
        children(bytes, box).firstOrNull { it.type == type }

    /** Track ID lớn nhất hiện có + 1 (đọc từ tkhd các trak). */
    private fun nextTrackId(bytes: ByteArray, moov: Box): Int {
        var maxId = 0
        for (trak in children(bytes, moov).filter { it.type == "trak" }) {
            val tkhd = findChild(bytes, trak, "tkhd") ?: continue
            val version = bytes[tkhd.contentStart.toInt()].toInt() and 0xFF
            val idOffset = tkhd.contentStart + if (version == 1) 20 else 12
            val id = u32(bytes, idOffset).toInt()
            if (id > maxId) maxId = id
        }
        return maxId + 1
    }

    private fun movieTimescale(bytes: ByteArray, moov: Box): Long {
        val mvhd = findChild(bytes, moov, "mvhd") ?: return 1000
        val version = bytes[mvhd.contentStart.toInt()].toInt() and 0xFF
        val offset = mvhd.contentStart + if (version == 1) 20 else 12
        val timescale = u32(bytes, offset)
        return if (timescale > 0) timescale else 1000
    }

    /** Cộng [delta] vào mọi mục stco/co64 trong các trak cũ của moov. */
    private fun adjustChunkOffsets(out: ByteBuffer, moov: Box, delta: Long) {
        val bytes = out.array()
        for (trak in children(bytes, moov).filter { it.type == "trak" }) {
            adjustInBox(out, trak, delta)
        }
    }

    private fun adjustInBox(out: ByteBuffer, box: Box, delta: Long) {
        val bytes = out.array()
        for (child in children(bytes, box)) {
            when (child.type) {
                "stco" -> {
                    val count = u32(bytes, child.contentStart + 4)
                    for (i in 0 until count) {
                        val at = (child.contentStart + 8 + i * 4).toInt()
                        out.putInt(at, (u32(bytes, at.toLong()) + delta).toInt())
                    }
                }
                "co64" -> {
                    val count = u32(bytes, child.contentStart + 4)
                    for (i in 0 until count) {
                        val at = (child.contentStart + 8 + i * 8).toInt()
                        out.putLong(at, u64(bytes, at.toLong()) + delta)
                    }
                }
                "mdia", "minf", "stbl" -> adjustInBox(out, child, delta)
            }
        }
    }

    // ------------------------------------------------------------ ghi hộp

    private fun box(type: String, content: ByteArray): ByteArray {
        val buffer = ByteBuffer.allocate(8 + content.size).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(8 + content.size)
        buffer.put(type.toByteArray(Charsets.US_ASCII))
        buffer.put(content)
        return buffer.array()
    }

    private fun fullBox(type: String, version: Int, flags: Int, content: ByteArray): ByteArray {
        val buffer = ByteBuffer.allocate(4 + content.size).order(ByteOrder.BIG_ENDIAN)
        buffer.put(version.toByte())
        buffer.put((flags shr 16).toByte())
        buffer.put((flags shr 8).toByte())
        buffer.put(flags.toByte())
        buffer.put(content)
        return box(type, buffer.array())
    }

    private fun concat(parts: List<ByteArray>): ByteArray {
        val total = parts.sumOf { it.size }
        val buffer = ByteBuffer.allocate(total)
        parts.forEach { buffer.put(it) }
        return buffer.array()
    }

    /** Mã ngôn ngữ ISO 639-2/T đóng gói 15 bit kiểu MP4 (mỗi chữ - 0x60). */
    internal fun packedLanguage(langCode: String): Int {
        val code = when (langCode) {
            "vi" -> "vie"
            "en" -> "eng"
            else -> "und"
        }
        var packed = 0
        for (ch in code) {
            packed = (packed shl 5) or (ch.code - 0x60)
        }
        return packed
    }

    private fun buildTrak(
        samples: List<Sample>,
        encoded: List<ByteArray>,
        dataOffset: Long,
        trackId: Int,
        durationMs: Long,
        langCode: String,
        title: String,
    ): ByteArray {
        val now = (System.currentTimeMillis() / 1000) + 2_082_844_800L // epoch 1904
        // tkhd version 0, flags enabled|in_movie|in_preview = 0x7
        val tkhdContent = ByteBuffer.allocate(80).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(now.toInt())          // creation
            putInt(now.toInt())          // modification
            putInt(trackId)
            putInt(0)                    // reserved
            putInt(durationMs.toInt())   // duration (timescale phim, xấp xỉ ms)
            putInt(0); putInt(0)         // reserved
            putShort(0)                  // layer
            putShort(0)                  // alternate group
            putShort(0)                  // volume (không phải audio)
            putShort(0)                  // reserved
            // ma trận đơn vị
            putInt(0x00010000); putInt(0); putInt(0)
            putInt(0); putInt(0x00010000); putInt(0)
            putInt(0); putInt(0); putInt(0x40000000)
            putInt(0)                    // width
            putInt(0)                    // height
        }.array()
        val tkhd = fullBox("tkhd", 0, 0x7, tkhdContent)

        // mdhd: timescale 1000 (ms)
        val mdhdContent = ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(now.toInt())
            putInt(now.toInt())
            putInt(1000)
            putInt(durationMs.toInt())
            putShort(packedLanguage(langCode).toShort())
            putShort(0)
        }.array()
        val mdhd = fullBox("mdhd", 0, 0, mdhdContent)

        // hdlr: handler 'text'
        val hdlrContent = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0) // pre_defined
            put("text".toByteArray(Charsets.US_ASCII))
            putInt(0); putInt(0); putInt(0) // reserved
        }.array()
        val hdlr = fullBox(
            "hdlr", 0, 0,
            concat(listOf(hdlrContent, "SubtitleHandler\u0000".toByteArray(Charsets.UTF_8))),
        )

        // minf: nmhd + dinf(dref url tự chứa) + stbl
        val nmhd = fullBox("nmhd", 0, 0, ByteArray(0))
        val url = fullBox("url ", 0, 1, ByteArray(0))
        val dref = fullBox(
            "dref", 0, 0,
            concat(
                listOf(
                    ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
                        .putInt(1).array(),
                    url,
                ),
            ),
        )
        val dinf = box("dinf", dref)

        // stsd: một entry tx3g
        val stsd = fullBox(
            "stsd", 0, 0,
            concat(
                listOf(
                    ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
                        .putInt(1).array(),
                    tx3gEntry(),
                ),
            ),
        )
        // stts: gộp các mẫu liên tiếp cùng thời lượng
        val sttsRuns = mutableListOf<Pair<Long, Long>>() // count, delta
        for (sample in samples) {
            val last = sttsRuns.lastOrNull()
            if (last != null && last.second == sample.durationMs) {
                sttsRuns[sttsRuns.lastIndex] = (last.first + 1) to last.second
            } else {
                sttsRuns += 1L to sample.durationMs
            }
        }
        val sttsContent = ByteBuffer.allocate(4 + sttsRuns.size * 8)
            .order(ByteOrder.BIG_ENDIAN).apply {
                putInt(sttsRuns.size)
                for ((count, delta) in sttsRuns) {
                    putInt(count.toInt())
                    putInt(delta.toInt())
                }
            }.array()
        val stts = fullBox("stts", 0, 0, sttsContent)
        // stsc: một chunk chứa mọi mẫu
        val stsc = fullBox(
            "stsc", 0, 0,
            ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
                putInt(1)              // entry count
                putInt(1)              // first chunk
                putInt(samples.size)   // samples per chunk
                putInt(1)              // sample description index
            }.array(),
        )
        // stsz
        val stszContent = ByteBuffer.allocate(8 + encoded.size * 4)
            .order(ByteOrder.BIG_ENDIAN).apply {
                putInt(0) // sample size (0 = theo bảng)
                putInt(encoded.size)
                for (sample in encoded) putInt(sample.size)
            }.array()
        val stsz = fullBox("stsz", 0, 0, stszContent)
        // stco: một chunk tại dataOffset
        val stco = fullBox(
            "stco", 0, 0,
            ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
                putInt(1)
                putInt(dataOffset.toInt())
            }.array(),
        )
        val stbl = box("stbl", concat(listOf(stsd, stts, stsc, stsz, stco)))
        val minf = box("minf", concat(listOf(nmhd, dinf, stbl)))
        val mdia = box("mdia", concat(listOf(mdhd, hdlr, minf)))

        // udta/name: tên track hiện trong trình phát
        val nameBox = box(
            "name",
            concat(
                listOf(
                    byteArrayOf(0, 0, 0, 0), // version/flags kiểu QuickTime
                    title.toByteArray(Charsets.UTF_8),
                ),
            ),
        )
        val udta = box("udta", nameBox)

        return box("trak", concat(listOf(tkhd, mdia, udta)))
    }

    /**
     * Sample entry tx3g (3GPP timed text): nền trong suốt, chữ trắng,
     * căn giữa dưới, font mặc định của trình phát.
     */
    private fun tx3gEntry(): ByteArray {
        val ftab = box(
            "ftab",
            concat(
                listOf(
                    ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN)
                        .putShort(1).array(), // số font
                    ByteBuffer.allocate(3).order(ByteOrder.BIG_ENDIAN).apply {
                        putShort(1) // font ID
                        put(0)      // độ dài tên font
                    }.array(),
                ),
            ),
        )
        val content = ByteBuffer.allocate(8 + 26).order(ByteOrder.BIG_ENDIAN).apply {
            put(ByteArray(6))       // reserved
            putShort(1)             // data reference index
            putInt(0)               // display flags
            put(1)                  // horizontal justification: center
            put(-1)                 // vertical justification: bottom
            putInt(0)               // background color RGBA (trong suốt)
            putShort(0); putShort(0) // text box top, left
            putShort(0); putShort(0) // text box bottom, right (toàn khung)
            putShort(1)             // font ID
            put(0)                  // font face
            put(18)                 // font size
            putInt(0xFFFFFFFF.toInt()) // text color RGBA: trắng
        }.array()
        return box("tx3g", concat(listOf(content, ftab)))
    }
}
