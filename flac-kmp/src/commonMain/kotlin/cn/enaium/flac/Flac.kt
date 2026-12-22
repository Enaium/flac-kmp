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

/** Raw decode result exchanged with the platform bridge. */
internal class FlacRawDecoded(
    val channels: Int,
    val bitsPerSample: Int,
    val sampleRate: Int,
    val totalSamples: Long,
    val samples: IntArray,
    val metadataBlob: ByteArray,
)

/**
 * Platform primitives backed by JNI (JVM/Android), cinterop + the embedded
 * static libFLAC archive (Kotlin/Native), or the Emscripten module (wasmJs).
 */
internal expect object FlacEngine {
    fun version(): String
    fun supportsOgg(): Boolean
    fun formatSampleRateIsValid(sampleRate: Int): Boolean
    fun formatBlocksizeIsSubset(blocksize: Int, sampleRate: Int): Boolean
    fun formatSampleRateIsSubset(sampleRate: Int): Boolean
    fun formatVorbisCommentEntryIsLegal(entry: ByteArray): Boolean
    fun readMetadata(data: ByteArray, useOgg: Boolean): ByteArray?
    fun decode(data: ByteArray, useOgg: Boolean): FlacRawDecoded?
    fun encode(
        samples: IntArray,
        channels: Int,
        bitsPerSample: Int,
        sampleRate: Int,
        options: IntArray,
        apodization: String?,
        metadataBlob: ByteArray?,
    ): ByteArray?
}

/**
 * Kotlin Multiplatform bindings for [FLAC](https://github.com/xiph/flac)
 * (libFLAC with Ogg FLAC support).
 *
 * The same API works on the JVM (bundled JNI shared library), Android,
 * Kotlin/Native targets (embedded static libFLAC archive) and wasmJs
 * (Emscripten module + JS glue). All operations exchange whole in-memory
 * buffers: no filesystem or system library setup is required.
 */
object Flac {

    /** libFLAC version string (`FLAC__VERSION_STRING`), e.g. `"1.5.0"`. */
    fun version(): String = FlacEngine.version()

    /** Whether the bundled libFLAC was built with Ogg FLAC support. */
    val supportsOgg: Boolean get() = FlacEngine.supportsOgg()

    /** Detects native FLAC (`fLaC`) or Ogg FLAC (`OggS`) from the magic bytes. */
    fun detectContainer(data: ByteArray): FlacContainer? = detectFlacContainer(data)

    /** Detects the container, defaulting to [FlacContainer.NATIVE] when unknown. */
    fun defaultContainer(data: ByteArray): FlacContainer =
        detectFlacContainer(data) ?: FlacContainer.NATIVE

    /** Returns whether [sampleRate] is valid for FLAC. */
    fun sampleRateIsValid(sampleRate: Int): Boolean =
        FlacEngine.formatSampleRateIsValid(sampleRate)

    /** Returns whether [blocksize] conforms to the FLAC subset at [sampleRate]. */
    fun blocksizeIsSubset(blocksize: Int, sampleRate: Int): Boolean =
        FlacEngine.formatBlocksizeIsSubset(blocksize, sampleRate)

    /** Returns whether [sampleRate] is expressible in the FLAC subset. */
    fun sampleRateIsSubset(sampleRate: Int): Boolean =
        FlacEngine.formatSampleRateIsSubset(sampleRate)

    /**
     * Returns whether [entry] is a legal Vorbis comment `NAME=value` entry
     * (legal field name, `=` separator and valid UTF-8 value).
     */
    fun isVorbisCommentEntryLegal(entry: String): Boolean =
        FlacEngine.formatVorbisCommentEntryIsLegal(entry.encodeToByteArray())

    /**
     * Reads all metadata blocks from a FLAC stream without decoding audio.
     * Returns null for invalid input. The [FlacMetadata.StreamInfo] block is
     * normally first.
     */
    fun readMetadata(
        data: ByteArray,
        container: FlacContainer = defaultContainer(data),
    ): List<FlacMetadata>? {
        if (data.isEmpty()) return null
        val blob = FlacEngine.readMetadata(data, container == FlacContainer.OGG) ?: return null
        return decodeMetadataBlob(blob)
    }

    /** Reads only the STREAMINFO block, or null when unavailable. */
    fun streamInfo(
        data: ByteArray,
        container: FlacContainer = defaultContainer(data),
    ): FlacStreamInfo? =
        (readMetadata(data, container)?.firstOrNull { it is FlacMetadata.StreamInfo }
            as? FlacMetadata.StreamInfo)?.info

    /**
     * Decodes a complete FLAC stream to interleaved integer PCM and parses
     * its metadata blocks. MD5 checking is enabled. Returns null for invalid
     * input or when decoding fails.
     */
    fun decode(
        data: ByteArray,
        container: FlacContainer = defaultContainer(data),
    ): FlacDecoded? {
        if (data.isEmpty()) return null
        val raw = FlacEngine.decode(data, container == FlacContainer.OGG) ?: return null
        if (raw.channels !in 1..8 || raw.bitsPerSample !in 4..32 || raw.sampleRate <= 0) return null
        if (raw.samples.size % raw.channels != 0) return null
        val metadata = decodeMetadataBlob(raw.metadataBlob) ?: return null
        return FlacDecoded(
            channels = raw.channels,
            bitsPerSample = raw.bitsPerSample,
            sampleRate = raw.sampleRate,
            totalSamples = raw.totalSamples,
            samples = raw.samples,
            metadata = metadata,
        )
    }

    /**
     * Encodes [pcm] to a native or Ogg FLAC bitstream.
     *
     * [FlacMetadata.StreamInfo] entries in [metadata] are ignored (the encoder
     * generates STREAMINFO itself); all other supported metadata blocks are
     * written before the audio frames. Returns null when encoding fails, for
     * example with invalid options or unsupported metadata.
     */
    fun encode(
        pcm: FlacPcm,
        options: FlacEncoderOptions = FlacEncoderOptions(),
        metadata: List<FlacMetadata> = emptyList(),
    ): ByteArray? {
        val metadataBlob = if (metadata.isEmpty()) {
            null
        } else {
            encodeMetadataBlob(metadata) ?: return null
        }
        return FlacEngine.encode(
            samples = pcm.samples,
            channels = pcm.channels,
            bitsPerSample = pcm.bitsPerSample,
            sampleRate = pcm.sampleRate,
            options = options.toOptionArray(),
            apodization = options.apodization?.takeIf { it.isNotEmpty() },
            metadataBlob = metadataBlob,
        )
    }

    /** Convenience overload of [encode] taking interleaved PCM directly. */
    fun encode(
        samples: IntArray,
        channels: Int,
        bitsPerSample: Int,
        sampleRate: Int,
        options: FlacEncoderOptions = FlacEncoderOptions(),
        metadata: List<FlacMetadata> = emptyList(),
    ): ByteArray? = encode(
        FlacPcm(samples, channels, bitsPerSample, sampleRate),
        options,
        metadata,
    )
}
