/*
 * Copyright (c) 2026 Enaium
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package cn.enaium.flac

// Binary metadata blob shared with bridge/flac_kmp_bridge.h (little-endian).
// Keeping the format in common code means JNI, Kotlin/Native and wasmJs only
// exchange flat buffers; the layout is documented in the bridge header.

internal fun encodeMetadataBlob(metadata: List<FlacMetadata>): ByteArray? {
    val writer = MetadataWriter()
    writer.u32(0)
    var count = 0
    for (block in metadata) {
        if (block is FlacMetadata.StreamInfo) continue
        val type: Int
        val body = MetadataWriter()
        when (block) {
            is FlacMetadata.StreamInfo -> continue
            is FlacMetadata.Padding -> {
                type = block.typeCode
                body.u32(block.length)
            }
            is FlacMetadata.Application -> {
                type = block.typeCode
                if (!body.ascii4(block.id)) return null
                body.bytes(block.data)
            }
            is FlacMetadata.SeekTable -> {
                type = block.typeCode
                body.u32(block.points.size)
                for (point in block.points) {
                    body.u64(point.sampleNumber)
                    body.u64(point.streamOffset)
                    body.u32(point.frameSamples)
                }
            }
            is FlacMetadata.VorbisComment -> {
                type = block.typeCode
                body.string(block.vendor)
                body.u32(block.comments.size)
                for (comment in block.comments) body.string(comment)
            }
            is FlacMetadata.CueSheet -> {
                type = block.typeCode
                val sheet = block.sheet
                body.string(sheet.mediaCatalogNumber)
                body.u64(sheet.leadInSamples)
                body.u8(if (sheet.isCd) 1 else 0)
                body.u32(sheet.tracks.size)
                for (track in sheet.tracks) {
                    body.u64(track.offset)
                    body.u8(track.number)
                    body.string(track.isrc)
                    body.u8(track.type.value)
                    body.u8(if (track.preEmphasis) 1 else 0)
                    body.u32(track.indices.size)
                    for (index in track.indices) {
                        body.u64(index.offset)
                        body.u8(index.number)
                    }
                }
            }
            is FlacMetadata.Picture -> {
                type = block.typeCode
                body.u32(block.type.value)
                body.string(block.mimeType)
                body.string(block.description)
                body.u32(block.width)
                body.u32(block.height)
                body.u32(block.depth)
                body.u32(block.colors)
                body.u32(block.data.size)
                body.bytes(block.data)
            }
            is FlacMetadata.Unknown -> return null
        }
        val payload = body.toByteArray()
        writer.u8(type)
        writer.u32(payload.size)
        writer.bytes(payload)
        count++
    }
    writer.patchU32(0, count)
    return writer.toByteArray()
}

internal fun decodeMetadataBlob(blob: ByteArray): List<FlacMetadata>? {
    val reader = MetadataReader(blob)
    val count = reader.u32() ?: return null
    if (count < 0 || count > MAX_METADATA_BLOCKS) return null
    val blocks = ArrayList<FlacMetadata>(count)
    repeat(count) {
        val type = reader.u8() ?: return null
        val payloadSize = reader.u32() ?: return null
        val payload = reader.subReader(payloadSize) ?: return null
        val block = decodeMetadataBlock(type, payload) ?: return null
        if (payload.remaining != 0) return null
        blocks += block
    }
    if (reader.remaining != 0) return null
    return blocks
}

private const val MAX_METADATA_BLOCKS = 1024

private fun decodeMetadataBlock(type: Int, reader: MetadataReader): FlacMetadata? = when (type) {
    0 -> {
        val minBlockSize = reader.u32() ?: return null
        val maxBlockSize = reader.u32() ?: return null
        val minFrameSize = reader.u32() ?: return null
        val maxFrameSize = reader.u32() ?: return null
        val sampleRate = reader.u32() ?: return null
        val channels = reader.u32() ?: return null
        val bitsPerSample = reader.u32() ?: return null
        val totalSamples = reader.u64() ?: return null
        val md5 = reader.bytes(16) ?: return null
        if (minBlockSize < 0 || maxBlockSize < 0 || minFrameSize < 0 || maxFrameSize < 0 ||
            sampleRate < 0 || channels < 0 || bitsPerSample < 0
        ) {
            return null
        }
        FlacMetadata.StreamInfo(
            FlacStreamInfo(
                minBlockSize = minBlockSize,
                maxBlockSize = maxBlockSize,
                minFrameSize = minFrameSize,
                maxFrameSize = maxFrameSize,
                sampleRate = sampleRate,
                channels = channels,
                bitsPerSample = bitsPerSample,
                totalSamples = totalSamples,
                md5 = md5,
            ),
        )
    }
    1 -> {
        val length = reader.u32() ?: return null
        if (length < 0) return null
        FlacMetadata.Padding(length)
    }
    2 -> {
        val idBytes = reader.bytes(4) ?: return null
        val id = buildString(4) {
            for (byte in idBytes) append((byte.toInt() and 0xFF).toChar())
        }
        val data = reader.bytes(reader.remaining) ?: return null
        FlacMetadata.Application(id, data)
    }
    3 -> {
        val count = reader.u32() ?: return null
        if (count < 0 || count > reader.remaining / 20) return null
        val points = ArrayList<FlacSeekPoint>(count)
        repeat(count) {
            val sampleNumber = reader.u64() ?: return null
            val streamOffset = reader.u64() ?: return null
            val frameSamples = reader.u32() ?: return null
            if (frameSamples < 0) return null
            points += FlacSeekPoint(sampleNumber, streamOffset, frameSamples)
        }
        FlacMetadata.SeekTable(points)
    }
    4 -> {
        val vendor = reader.string() ?: return null
        val count = reader.u32() ?: return null
        if (count < 0 || count > reader.remaining / 4) return null
        val comments = ArrayList<String>(count)
        repeat(count) {
            comments += reader.string() ?: return null
        }
        FlacMetadata.VorbisComment(vendor, comments)
    }
    5 -> {
        val catalog = reader.string() ?: return null
        if (catalog.length > 128) return null
        val leadIn = reader.u64() ?: return null
        val isCd = (reader.u8() ?: return null) != 0
        val trackCount = reader.u32() ?: return null
        if (trackCount < 0 || trackCount > reader.remaining / 14) return null
        val tracks = ArrayList<FlacCueTrack>(trackCount)
        repeat(trackCount) {
            val offset = reader.u64() ?: return null
            val number = reader.u8() ?: return null
            val isrc = reader.string() ?: return null
            if (isrc.length > 12) return null
            val trackType = reader.u8() ?: return null
            val preEmphasis = (reader.u8() ?: return null) != 0
            val indexCount = reader.u32() ?: return null
            if (indexCount < 0 || indexCount > reader.remaining / 9) return null
            val indices = ArrayList<FlacCueIndex>(indexCount)
            repeat(indexCount) {
                val indexOffset = reader.u64() ?: return null
                val indexNumber = reader.u8() ?: return null
                indices += FlacCueIndex(indexOffset, indexNumber)
            }
            tracks += FlacCueTrack(
                offset = offset,
                number = number,
                isrc = isrc,
                type = FlacCueTrackType.fromValue(trackType),
                preEmphasis = preEmphasis,
                indices = indices,
            )
        }
        FlacMetadata.CueSheet(FlacCueSheet(catalog, leadIn, isCd, tracks))
    }
    6 -> {
        val pictureType = reader.u32() ?: return null
        val mimeType = reader.string() ?: return null
        val description = reader.string() ?: return null
        val width = reader.u32() ?: return null
        val height = reader.u32() ?: return null
        val depth = reader.u32() ?: return null
        val colors = reader.u32() ?: return null
        val dataLength = reader.u32() ?: return null
        if (width < 0 || height < 0 || depth < 0 || colors < 0 || dataLength < 0) return null
        val data = reader.bytes(dataLength) ?: return null
        FlacMetadata.Picture(
            type = FlacPictureType.fromValue(pictureType),
            mimeType = mimeType,
            description = description,
            width = width,
            height = height,
            depth = depth,
            colors = colors,
            data = data,
        )
    }
    in 7..126 -> {
        val data = reader.bytes(reader.remaining) ?: return null
        FlacMetadata.Unknown(type, data)
    }
    else -> null
}

private class MetadataWriter {
    private var buffer = ByteArray(64)
    private var size = 0

    fun u8(value: Int) {
        ensure(1)
        buffer[size++] = value.toByte()
    }

    fun u32(value: Int) {
        ensure(4)
        buffer[size++] = value.toByte()
        buffer[size++] = (value ushr 8).toByte()
        buffer[size++] = (value ushr 16).toByte()
        buffer[size++] = (value ushr 24).toByte()
    }

    fun u64(value: Long) {
        ensure(8)
        for (shift in 0 until 64 step 8) {
            buffer[size++] = (value ushr shift).toByte()
        }
    }

    fun bytes(data: ByteArray, offset: Int = 0, length: Int = data.size - offset) {
        if (length <= 0) return
        ensure(length)
        data.copyInto(buffer, size, offset, offset + length)
        size += length
    }

    fun string(value: String) {
        val encoded = value.encodeToByteArray()
        u32(encoded.size)
        bytes(encoded)
    }

    fun ascii4(value: String): Boolean {
        if (value.length != 4) return false
        for (character in value) {
            if (character.code > 0xFF) return false
        }
        for (character in value) u8(character.code)
        return true
    }

    fun patchU32(offset: Int, value: Int) {
        buffer[offset] = value.toByte()
        buffer[offset + 1] = (value ushr 8).toByte()
        buffer[offset + 2] = (value ushr 16).toByte()
        buffer[offset + 3] = (value ushr 24).toByte()
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)

    private fun ensure(extra: Int) {
        val needed = size + extra
        if (needed <= buffer.size) return
        var capacity = buffer.size
        while (capacity < needed) {
            capacity = if (capacity > Int.MAX_VALUE / 2) needed else capacity * 2
        }
        buffer = buffer.copyOf(capacity)
    }
}

private class MetadataReader(
    private val data: ByteArray,
    start: Int = 0,
    private val end: Int = data.size,
) {
    private var position = start

    val remaining: Int get() = end - position

    fun u8(): Int? {
        if (remaining < 1) return null
        return data[position++].toInt() and 0xFF
    }

    fun u32(): Int? {
        if (remaining < 4) return null
        var value = 0
        for (shift in 0 until 32 step 8) {
            value = value or ((data[position++].toInt() and 0xFF) shl shift)
        }
        return value
    }

    fun u64(): Long? {
        if (remaining < 8) return null
        var value = 0L
        for (shift in 0 until 64 step 8) {
            value = value or ((data[position++].toLong() and 0xFF) shl shift)
        }
        return value
    }

    fun bytes(length: Int): ByteArray? {
        if (length < 0 || length > remaining) return null
        val result = data.copyOfRange(position, position + length)
        position += length
        return result
    }

    fun string(): String? {
        val length = u32() ?: return null
        if (length < 0) return null
        val bytes = bytes(length) ?: return null
        return bytes.decodeToString()
    }

    fun subReader(length: Int): MetadataReader? {
        if (length < 0 || length > remaining) return null
        val result = MetadataReader(data, position, position + length)
        position += length
        return result
    }
}
