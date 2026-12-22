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

/** Container format of a FLAC stream. */
enum class FlacContainer(val value: Int) {
    /** Native FLAC stream starting with `fLaC`. */
    NATIVE(0),

    /** FLAC stream carried in an Ogg container starting with `OggS`. */
    OGG(1),
}

/** FLAC STREAMINFO metadata block. */
data class FlacStreamInfo(
    val minBlockSize: Int,
    val maxBlockSize: Int,
    val minFrameSize: Int,
    val maxFrameSize: Int,
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val totalSamples: Long,
    val md5: ByteArray,
) {
    init {
        require(md5.size == 16) { "STREAMINFO MD5 must be 16 bytes, got ${md5.size}" }
    }

    /** MD5 signature as 32 lowercase hex characters. */
    val md5Hex: String
        get() = buildString(32) {
            for (byte in md5) {
                val value = byte.toInt() and 0xFF
                append(HEX_DIGITS[value ushr 4])
                append(HEX_DIGITS[value and 0x0F])
            }
        }

    /** Duration in seconds, or 0 when [totalSamples] is unknown. */
    val durationSeconds: Double
        get() = if (sampleRate > 0 && totalSamples > 0) totalSamples.toDouble() / sampleRate else 0.0

    override fun equals(other: Any?): Boolean =
        other is FlacStreamInfo &&
            minBlockSize == other.minBlockSize &&
            maxBlockSize == other.maxBlockSize &&
            minFrameSize == other.minFrameSize &&
            maxFrameSize == other.maxFrameSize &&
            sampleRate == other.sampleRate &&
            channels == other.channels &&
            bitsPerSample == other.bitsPerSample &&
            totalSamples == other.totalSamples &&
            md5.contentEquals(other.md5)

    override fun hashCode(): Int {
        var result = minBlockSize
        result = 31 * result + maxBlockSize
        result = 31 * result + minFrameSize
        result = 31 * result + maxFrameSize
        result = 31 * result + sampleRate
        result = 31 * result + channels
        result = 31 * result + bitsPerSample
        result = 31 * result + totalSamples.hashCode()
        result = 31 * result + md5.contentHashCode()
        return result
    }
}

private const val HEX_DIGITS = "0123456789abcdef"

/** One point in a FLAC SEEKTABLE metadata block. */
data class FlacSeekPoint(
    val sampleNumber: Long,
    val streamOffset: Long,
    val frameSamples: Int,
) {
    companion object {
        /** Sample number marking an unused placeholder seek point. */
        const val PLACEHOLDER_SAMPLE_NUMBER: Long = -1L
    }
}

/** Index point inside a FLAC CUESHEET track. */
data class FlacCueIndex(val offset: Long, val number: Int) {
    init {
        require(number in 0..255) { "index number must be in 0..255, got $number" }
    }
}

/** Track type of a FLAC CUESHEET track. */
enum class FlacCueTrackType(val value: Int) {
    AUDIO(0),
    NON_AUDIO(1);

    companion object {
        fun fromValue(value: Int): FlacCueTrackType =
            entries.firstOrNull { it.value == value } ?: AUDIO
    }
}

/** Track inside a FLAC CUESHEET metadata block. */
data class FlacCueTrack(
    val offset: Long,
    val number: Int,
    val isrc: String = "",
    val type: FlacCueTrackType = FlacCueTrackType.AUDIO,
    val preEmphasis: Boolean = false,
    val indices: List<FlacCueIndex> = emptyList(),
) {
    init {
        require(number in 0..255) { "track number must be in 0..255, got $number" }
        require(isrc.length <= 12) { "ISRC must be at most 12 characters, got ${isrc.length}" }
    }
}

/** FLAC CUESHEET metadata block. */
data class FlacCueSheet(
    val mediaCatalogNumber: String = "",
    val leadInSamples: Long = 0,
    val isCd: Boolean = false,
    val tracks: List<FlacCueTrack> = emptyList(),
) {
    init {
        require(mediaCatalogNumber.length <= 128) {
            "media catalog number must be at most 128 characters, got ${mediaCatalogNumber.length}"
        }
    }
}

/** PICTURE block type values (`FLAC__StreamMetadata_Picture_Type`). */
enum class FlacPictureType(val value: Int) {
    OTHER(0),
    FILE_ICON_STANDARD(1),
    FILE_ICON(2),
    FRONT_COVER(3),
    BACK_COVER(4),
    LEAFLET_PAGE(5),
    MEDIA(6),
    LEAD_ARTIST(7),
    ARTIST(8),
    CONDUCTOR(9),
    BAND(10),
    COMPOSER(11),
    LYRICIST(12),
    RECORDING_LOCATION(13),
    DURING_RECORDING(14),
    DURING_PERFORMANCE(15),
    VIDEO_SCREEN_CAPTURE(16),
    FISH(17),
    ILLUSTRATION(18),
    BAND_LOGOTYPE(19),
    PUBLISHER_LOGOTYPE(20),
    UNDEFINED(21);

    companion object {
        fun fromValue(value: Int): FlacPictureType =
            entries.firstOrNull { it.value == value } ?: UNDEFINED
    }
}

/**
 * A FLAC metadata block.
 *
 * [StreamInfo] is generated by the encoder and ignored when passed to
 * [Flac.encode]; [Unknown] blocks are returned by [Flac.readMetadata] but
 * cannot be written back. All other blocks can be both read and encoded.
 */
sealed interface FlacMetadata {
    /** Block type code as stored in the FLAC stream. */
    val typeCode: Int

    /** STREAMINFO block (type 0). */
    data class StreamInfo(val info: FlacStreamInfo) : FlacMetadata {
        override val typeCode: Int get() = 0
    }

    /** PADDING block (type 1); [length] is the padding size in bytes. */
    data class Padding(val length: Int) : FlacMetadata {
        init {
            require(length >= 0) { "padding length must not be negative: $length" }
        }

        override val typeCode: Int get() = 1
    }

    /** APPLICATION block (type 2); [id] is the 4-character application ID. */
    class Application(val id: String, val data: ByteArray) : FlacMetadata {
        init {
            require(id.length == 4) { "application id must be exactly 4 characters: '$id'" }
        }

        override val typeCode: Int get() = 2

        override fun equals(other: Any?): Boolean =
            other is Application && id == other.id && data.contentEquals(other.data)

        override fun hashCode(): Int = 31 * id.hashCode() + data.contentHashCode()

        override fun toString(): String =
            "Application(id=$id, bytes=${data.size})"
    }

    /** SEEKTABLE block (type 3). */
    data class SeekTable(val points: List<FlacSeekPoint>) : FlacMetadata {
        override val typeCode: Int get() = 3
    }

    /**
     * VORBIS_COMMENT block (type 4). Entries are UTF-8 `NAME=value` strings;
     * [vendor] is the encoder vendor string.
     */
    data class VorbisComment(
        val vendor: String,
        val comments: List<String>,
    ) : FlacMetadata {
        override val typeCode: Int get() = 4

        /** Values of all entries whose field name matches [name], ignoring case. */
        fun values(name: String): List<String> {
            val prefix = "$name="
            return comments
                .filter { it.length >= prefix.length && it.regionMatches(0, prefix, 0, prefix.length, ignoreCase = true) }
                .map { it.substring(prefix.length) }
        }
    }

    /** CUESHEET block (type 5). */
    data class CueSheet(val sheet: FlacCueSheet) : FlacMetadata {
        override val typeCode: Int get() = 5
    }

    /** PICTURE block (type 6). */
    class Picture(
        val type: FlacPictureType,
        val mimeType: String,
        val description: String,
        val width: Int,
        val height: Int,
        val depth: Int,
        val colors: Int,
        val data: ByteArray,
    ) : FlacMetadata {
        init {
            require(width >= 0 && height >= 0 && depth >= 0 && colors >= 0) {
                "picture dimensions and color counts must not be negative"
            }
        }

        override val typeCode: Int get() = 6

        override fun equals(other: Any?): Boolean =
            other is Picture &&
                type == other.type &&
                mimeType == other.mimeType &&
                description == other.description &&
                width == other.width &&
                height == other.height &&
                depth == other.depth &&
                colors == other.colors &&
                data.contentEquals(other.data)

        override fun hashCode(): Int {
            var result = type.hashCode()
            result = 31 * result + mimeType.hashCode()
            result = 31 * result + description.hashCode()
            result = 31 * result + width
            result = 31 * result + height
            result = 31 * result + depth
            result = 31 * result + colors
            result = 31 * result + data.contentHashCode()
            return result
        }

        override fun toString(): String =
            "Picture(type=$type, mimeType=$mimeType, ${width}x$height, bytes=${data.size})"
    }

    /** Metadata block with a type code not defined by FLAC (type >= 7). */
    class Unknown(override val typeCode: Int, val data: ByteArray) : FlacMetadata {
        init {
            require(typeCode in 7..126) { "unknown metadata type code must be in 7..126, got $typeCode" }
        }

        override fun equals(other: Any?): Boolean =
            other is Unknown && typeCode == other.typeCode && data.contentEquals(other.data)

        override fun hashCode(): Int = 31 * typeCode + data.contentHashCode()

        override fun toString(): String =
            "Unknown(type=$typeCode, bytes=${data.size})"
    }
}

/**
 * Interleaved integer PCM passed to [Flac.encode].
 *
 * [samples] holds `frames * channels` signed samples in channel-interleaved
 * order (left, right, ... per frame). Values must fit in [bitsPerSample]
 * signed bits; the encoder does not use unused high bits.
 */
class FlacPcm(
    val samples: IntArray,
    val channels: Int,
    val bitsPerSample: Int,
    val sampleRate: Int,
) {
    init {
        require(channels in 1..8) { "channels must be in 1..8, got $channels" }
        require(bitsPerSample in 4..32) { "bitsPerSample must be in 4..32, got $bitsPerSample" }
        require(sampleRate > 0) { "sampleRate must be positive, got $sampleRate" }
        require(samples.isNotEmpty()) { "samples must not be empty" }
        require(samples.size % channels == 0) {
            "sample count ${samples.size} is not a multiple of channels $channels"
        }
    }

    /** Number of frames (one sample per channel). */
    val frames: Int get() = samples.size / channels

    /** Duration in seconds. */
    val durationSeconds: Double get() = frames.toDouble() / sampleRate

    /** Value of [channel] at [frame]. */
    operator fun get(channel: Int, frame: Int): Int {
        require(channel in 0 until channels) { "channel out of range: $channel" }
        require(frame in 0 until frames) { "frame out of range: $frame" }
        return samples[frame * channels + channel]
    }

    /** Extracts one channel as a contiguous array. */
    fun channel(channel: Int): IntArray {
        require(channel in 0 until channels) { "channel out of range: $channel" }
        return IntArray(frames) { frame -> samples[frame * channels + channel] }
    }

    companion object {
        /** Interleaves per-channel sample arrays into a [FlacPcm]. */
        fun fromChannels(
            channels: List<IntArray>,
            bitsPerSample: Int,
            sampleRate: Int,
        ): FlacPcm {
            require(channels.isNotEmpty()) { "at least one channel is required" }
            val frameCount = channels.first().size
            require(channels.all { it.size == frameCount }) {
                "all channels must have the same number of frames"
            }
            val interleaved = IntArray(frameCount * channels.size)
            var index = 0
            for (frame in 0 until frameCount) {
                for (channel in channels) {
                    interleaved[index++] = channel[frame]
                }
            }
            return FlacPcm(interleaved, channels.size, bitsPerSample, sampleRate)
        }
    }
}

/** Result of [Flac.decode]. */
class FlacDecoded(
    val channels: Int,
    val bitsPerSample: Int,
    val sampleRate: Int,
    val totalSamples: Long,
    val samples: IntArray,
    val metadata: List<FlacMetadata>,
) {
    /** Number of decoded frames (one sample per channel). */
    val frames: Int get() = if (channels > 0) samples.size / channels else 0

    /** STREAMINFO block from [metadata], when present. */
    val streamInfo: FlacStreamInfo?
        get() = (metadata.firstOrNull { it is FlacMetadata.StreamInfo } as? FlacMetadata.StreamInfo)?.info

    /** Decoded duration in seconds. */
    val durationSeconds: Double get() = if (sampleRate > 0) frames.toDouble() / sampleRate else 0.0

    /** Value of [channel] at [frame]. */
    operator fun get(channel: Int, frame: Int): Int {
        require(channel in 0 until channels) { "channel out of range: $channel" }
        require(frame in 0 until frames) { "frame out of range: $frame" }
        return samples[frame * channels + channel]
    }

    /** Extracts one decoded channel as a contiguous array. */
    fun channel(channel: Int): IntArray {
        require(channel in 0 until channels) { "channel out of range: $channel" }
        return IntArray(frames) { frame -> samples[frame * channels + channel] }
    }

    /** Returns this PCM as a [FlacPcm] ready to be re-encoded. */
    fun toPcm(): FlacPcm = FlacPcm(samples.copyOf(), channels, bitsPerSample, sampleRate)

    fun copyMetadata(): List<FlacMetadata> = metadata.toList()

    override fun equals(other: Any?): Boolean =
        other is FlacDecoded &&
            channels == other.channels &&
            bitsPerSample == other.bitsPerSample &&
            sampleRate == other.sampleRate &&
            totalSamples == other.totalSamples &&
            samples.contentEquals(other.samples) &&
            metadata == other.metadata

    override fun hashCode(): Int {
        var result = channels
        result = 31 * result + bitsPerSample
        result = 31 * result + sampleRate
        result = 31 * result + totalSamples.hashCode()
        result = 31 * result + samples.contentHashCode()
        result = 31 * result + metadata.hashCode()
        return result
    }

    override fun toString(): String =
        "FlacDecoded(channels=$channels, bitsPerSample=$bitsPerSample, sampleRate=$sampleRate, frames=$frames, blocks=${metadata.size})"
}
