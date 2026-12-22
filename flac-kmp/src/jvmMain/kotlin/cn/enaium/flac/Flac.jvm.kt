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

internal actual object FlacEngine {

    actual fun version(): String = Jni.version()

    actual fun supportsOgg(): Boolean = Jni.supportsOgg()

    actual fun formatSampleRateIsValid(sampleRate: Int): Boolean =
        Jni.formatSampleRateIsValid(sampleRate)

    actual fun formatBlocksizeIsSubset(blocksize: Int, sampleRate: Int): Boolean =
        Jni.formatBlocksizeIsSubset(blocksize, sampleRate)

    actual fun formatSampleRateIsSubset(sampleRate: Int): Boolean =
        Jni.formatSampleRateIsSubset(sampleRate)

    actual fun formatVorbisCommentEntryIsLegal(entry: ByteArray): Boolean =
        Jni.formatVorbisCommentEntryIsLegal(entry)

    actual fun readMetadata(data: ByteArray, useOgg: Boolean): ByteArray? =
        Jni.readMetadata(data, useOgg)

    actual fun decode(data: ByteArray, useOgg: Boolean): FlacRawDecoded? {
        val handle = Jni.decode(data, useOgg)
        if (handle == 0L) return null
        try {
            val info = IntArray(3)
            if (!Jni.decodedInfo(handle, info)) return null
            val totalSamples = Jni.decodedTotalSamples(handle)
            val samples = Jni.decodedSamples(handle) ?: return null
            val metadata = Jni.decodedMetadata(handle) ?: return null
            return FlacRawDecoded(
                channels = info[0],
                bitsPerSample = info[1],
                sampleRate = info[2],
                totalSamples = totalSamples,
                samples = samples,
                metadataBlob = metadata,
            )
        } finally {
            Jni.decodedDelete(handle)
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
    ): ByteArray? = Jni.encode(
        samples = samples,
        channels = channels,
        bitsPerSample = bitsPerSample,
        sampleRate = sampleRate,
        options = options,
        apodization = apodization,
        metadata = metadataBlob,
    )
}
