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

/**
 * JNI declarations for the JVM / Android-JVM targets.
 *
 * Every `external fun` maps 1:1 to a `Java_cn_enaium_flac_Jni_<name>` function
 * in `jni/flac_jni.c`. Members are public so their JVM names are not mangled.
 */
internal object Jni {

    init {
        NativeLoader.load()
    }

    // =========================================================================
    // Version / format helpers
    // =========================================================================

    external fun version(): String
    external fun supportsOgg(): Boolean
    external fun formatSampleRateIsValid(sampleRate: Int): Boolean
    external fun formatBlocksizeIsSubset(blocksize: Int, sampleRate: Int): Boolean
    external fun formatSampleRateIsSubset(sampleRate: Int): Boolean
    external fun formatVorbisCommentEntryIsLegal(entry: ByteArray): Boolean

    // =========================================================================
    // Decode / metadata reading
    // =========================================================================

    external fun readMetadata(data: ByteArray, useOgg: Boolean): ByteArray?

    /** Returns an opaque decoded-stream handle, or 0 on failure. */
    external fun decode(data: ByteArray, useOgg: Boolean): Long

    /** Fills [out] with `[channels, bitsPerSample, sampleRate]`. */
    external fun decodedInfo(handle: Long, out: IntArray): Boolean
    external fun decodedTotalSamples(handle: Long): Long
    external fun decodedSamples(handle: Long): IntArray?
    external fun decodedMetadata(handle: Long): ByteArray?
    external fun decodedDelete(handle: Long)

    // =========================================================================
    // Encode
    // =========================================================================

    external fun encode(
        samples: IntArray,
        channels: Int,
        bitsPerSample: Int,
        sampleRate: Int,
        options: IntArray,
        apodization: String?,
        metadata: ByteArray?,
    ): ByteArray?
}
