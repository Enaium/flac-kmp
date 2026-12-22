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

@file:OptIn(ExperimentalForeignApi::class)

package cn.enaium.flac

import flac.*
import kotlinx.cinterop.*
import platform.posix.memcpy

private fun copyBytes(ptr: CPointer<UByteVar>?, length: Int): ByteArray? {
    if (ptr == null) return null
    if (length <= 0) return ByteArray(0)
    val result = ByteArray(length)
    result.usePinned { pinned ->
        memcpy(pinned.addressOf(0), ptr, length.convert())
    }
    return result
}

private fun copyBytesAndFree(ptr: CPointer<UByteVar>?, length: Int): ByteArray? {
    if (ptr == null) return null
    val result = copyBytes(ptr, length)
    flac_kmp_free(ptr)
    return result
}

private fun copyInts(ptr: CPointer<IntVar>?, count: Int): IntArray? {
    if (ptr == null) return null
    if (count <= 0) return IntArray(0)
    if (count > Int.MAX_VALUE / Int.SIZE_BYTES) return null
    val result = IntArray(count)
    result.usePinned { pinned ->
        memcpy(pinned.addressOf(0), ptr, (count * Int.SIZE_BYTES).convert())
    }
    return result
}

private inline fun <T> ByteArray?.pinBytesOrNull(
    block: (CPointer<UByteVar>?, Int) -> T,
): T {
    if (this == null || isEmpty()) return block(null, 0)
    return usePinned { pinned -> block(pinned.addressOf(0).reinterpret(), size) }
}

internal actual object FlacEngine {

    actual fun version(): String = flac_kmp_version()?.toKString() ?: ""

    actual fun supportsOgg(): Boolean = flac_kmp_supports_ogg() != 0

    actual fun formatSampleRateIsValid(sampleRate: Int): Boolean =
        flac_kmp_format_sample_rate_is_valid(sampleRate.convert()) != 0

    actual fun formatBlocksizeIsSubset(blocksize: Int, sampleRate: Int): Boolean =
        flac_kmp_format_blocksize_is_subset(blocksize.convert(), sampleRate.convert()) != 0

    actual fun formatSampleRateIsSubset(sampleRate: Int): Boolean =
        flac_kmp_format_sample_rate_is_subset(sampleRate.convert()) != 0

    actual fun formatVorbisCommentEntryIsLegal(entry: ByteArray): Boolean {
        if (entry.isEmpty()) return false
        return entry.usePinned { pinned ->
            flac_kmp_format_vorbiscomment_entry_is_legal(
                pinned.addressOf(0).reinterpret(),
                entry.size.convert(),
            ) != 0
        }
    }

    actual fun readMetadata(data: ByteArray, useOgg: Boolean): ByteArray? {
        if (data.isEmpty()) return null
        return memScoped {
            val outSize = alloc<ULongVar>()
            val error = alloc<CPointerVar<ByteVar>>()
            error.value = null
            val result = data.usePinned { pinned ->
                flac_kmp_read_metadata(
                    pinned.addressOf(0).reinterpret(),
                    data.size.convert(),
                    if (useOgg) 1 else 0,
                    outSize.ptr,
                    error.ptr,
                )
            }
            flac_kmp_free(error.value)
            if (result == null || outSize.value > Int.MAX_VALUE.toULong()) {
                if (result != null) flac_kmp_free(result)
                return@memScoped null
            }
            copyBytesAndFree(result, outSize.value.toInt())
        }
    }

    actual fun decode(data: ByteArray, useOgg: Boolean): FlacRawDecoded? {
        if (data.isEmpty()) return null
        return memScoped {
            val error = alloc<CPointerVar<ByteVar>>()
            error.value = null
            val handle = data.usePinned { pinned ->
                flac_kmp_decode(
                    pinned.addressOf(0).reinterpret(),
                    data.size.convert(),
                    if (useOgg) 1 else 0,
                    error.ptr,
                )
            }
            flac_kmp_free(error.value)
            if (handle == null) return@memScoped null
            try {
                val sampleCount = flac_kmp_decoded_sample_count(handle).toLong()
                if (sampleCount > Int.MAX_VALUE.toLong()) return@memScoped null
                val metadataSize = flac_kmp_decoded_metadata_size(handle).toLong()
                if (metadataSize > Int.MAX_VALUE.toLong()) return@memScoped null
                val samples = copyInts(flac_kmp_decoded_samples(handle), sampleCount.toInt())
                    ?: return@memScoped null
                val metadata = copyBytes(flac_kmp_decoded_metadata(handle), metadataSize.toInt())
                    ?: return@memScoped null
                FlacRawDecoded(
                    channels = flac_kmp_decoded_channels(handle),
                    bitsPerSample = flac_kmp_decoded_bits_per_sample(handle),
                    sampleRate = flac_kmp_decoded_sample_rate(handle),
                    totalSamples = flac_kmp_decoded_total_samples(handle).toLong(),
                    samples = samples,
                    metadataBlob = metadata,
                )
            } finally {
                flac_kmp_decoded_delete(handle)
            }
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
        return memScoped {
            val apodizationPtr = apodization?.takeIf { it.isNotEmpty() }?.cstr?.ptr
            val outSize = alloc<ULongVar>()
            val error = alloc<CPointerVar<ByteVar>>()
            error.value = null
            val result = samples.usePinned { samplesPinned ->
                options.usePinned { optionsPinned ->
                    metadataBlob.pinBytesOrNull { metadataPtr, metadataSize ->
                        flac_kmp_encode(
                            samplesPinned.addressOf(0),
                            samples.size.convert(),
                            channels.convert(),
                            bitsPerSample.convert(),
                            sampleRate.convert(),
                            optionsPinned.addressOf(0),
                            apodizationPtr,
                            metadataPtr,
                            metadataSize.convert(),
                            outSize.ptr,
                            error.ptr,
                        )
                    }
                }
            }
            flac_kmp_free(error.value)
            if (result == null || outSize.value > Int.MAX_VALUE.toULong()) {
                if (result != null) flac_kmp_free(result)
                return@memScoped null
            }
            copyBytesAndFree(result, outSize.value.toInt())
        }
    }
}
