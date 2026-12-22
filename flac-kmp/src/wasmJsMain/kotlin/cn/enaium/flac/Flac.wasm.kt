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

@file:OptIn(kotlin.js.ExperimentalJsExport::class, kotlin.ExperimentalStdlibApi::class)

package cn.enaium.flac

import org.khronos.webgl.Int32Array
import org.khronos.webgl.toByteArray
import org.khronos.webgl.toInt8Array
import org.khronos.webgl.toInt32Array
import org.khronos.webgl.toIntArray

private fun Int32Array.toKotlinIntArray(): IntArray = toIntArray()

internal actual object FlacEngine {

    actual fun version(): String = flac_kmp_version()

    actual fun supportsOgg(): Boolean = flac_kmp_supports_ogg() != 0

    actual fun formatSampleRateIsValid(sampleRate: Int): Boolean =
        flac_kmp_format_sample_rate_is_valid(sampleRate) != 0

    actual fun formatBlocksizeIsSubset(blocksize: Int, sampleRate: Int): Boolean =
        flac_kmp_format_blocksize_is_subset(blocksize, sampleRate) != 0

    actual fun formatSampleRateIsSubset(sampleRate: Int): Boolean =
        flac_kmp_format_sample_rate_is_subset(sampleRate) != 0

    actual fun formatVorbisCommentEntryIsLegal(entry: ByteArray): Boolean =
        flac_kmp_format_vorbiscomment_entry_is_legal(entry.toInt8Array()) != 0

    actual fun readMetadata(data: ByteArray, useOgg: Boolean): ByteArray? {
        if (data.isEmpty()) return null
        if (flac_kmp_read_metadata(data.toInt8Array(), if (useOgg) 1 else 0) == 0) return null
        return flacKmpResultBytesGet().toByteArray()
    }

    actual fun decode(data: ByteArray, useOgg: Boolean): FlacRawDecoded? {
        if (data.isEmpty()) return null
        val handle = flac_kmp_decode(data.toInt8Array(), if (useOgg) 1 else 0)
        if (handle == 0) return null
        try {
            val channels = flac_kmp_decoded_channels(handle)
            val bitsPerSample = flac_kmp_decoded_bits_per_sample(handle)
            val sampleRate = flac_kmp_decoded_sample_rate(handle)
            val totalSamples = flac_kmp_decoded_total_samples(handle).toLong()
            if (flac_kmp_decoded_samples(handle) == 0) return null
            val samples = flacKmpResultI32ArrayGet().toKotlinIntArray()
            if (flac_kmp_decoded_metadata(handle) == 0) return null
            val metadata = flacKmpResultBytesGet().toByteArray()
            return FlacRawDecoded(
                channels = channels,
                bitsPerSample = bitsPerSample,
                sampleRate = sampleRate,
                totalSamples = totalSamples,
                samples = samples,
                metadataBlob = metadata,
            )
        } finally {
            flac_kmp_decoded_delete(handle)
        }
    }

    actual fun encode(
        samples: IntArray,
        channels: Int,
        bitsPerSample: Int,
        sampleRate: Int,
        options: IntArray,
        apodization: String?,
        metadataBlob: ByteArray?,
    ): ByteArray? {
        if (samples.isEmpty() || options.size < FLAC_OPTION_COUNT) return null
        val metadata = metadataBlob?.takeIf { it.isNotEmpty() }?.toInt8Array()
        if (flac_kmp_encode(
                samples.toInt32Array(),
                channels,
                bitsPerSample,
                sampleRate,
                options.toInt32Array(),
                apodization?.takeIf { it.isNotEmpty() },
                metadata,
            ) == 0
        ) {
            return null
        }
        return flacKmpResultBytesGet().toByteArray()
    }
}
