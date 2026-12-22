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

import org.khronos.webgl.Int32Array
import org.khronos.webgl.Int8Array
import kotlin.js.ExperimentalJsExport

/*
 * Declarations for the JS glue (flac_kmp_glue.js, shipped in the
 * @enaium/flac-kmp npm package) wrapping the Emscripten-compiled libFLAC
 * module. The glue is loaded and initialized by the host page BEFORE the
 * Kotlin module runs, so these globals always exist.
 */

@OptIn(ExperimentalJsExport::class)
internal external fun flacKmpResultBytesGet(): Int8Array

@OptIn(ExperimentalJsExport::class)
internal external fun flacKmpResultI32ArrayGet(): Int32Array

// =========================================================================
// Version / format helpers
// =========================================================================

internal external fun flac_kmp_version(): String
internal external fun flac_kmp_supports_ogg(): Int
internal external fun flac_kmp_format_sample_rate_is_valid(sampleRate: Int): Int
internal external fun flac_kmp_format_blocksize_is_subset(blocksize: Int, sampleRate: Int): Int
internal external fun flac_kmp_format_sample_rate_is_subset(sampleRate: Int): Int
internal external fun flac_kmp_format_vorbiscomment_entry_is_legal(entry: Int8Array): Int

// =========================================================================
// Decode / metadata reading
// =========================================================================

internal external fun flac_kmp_read_metadata(data: Int8Array, useOgg: Int): Int
internal external fun flac_kmp_decode(data: Int8Array, useOgg: Int): Int
internal external fun flac_kmp_decoded_channels(handle: Int): Int
internal external fun flac_kmp_decoded_bits_per_sample(handle: Int): Int
internal external fun flac_kmp_decoded_sample_rate(handle: Int): Int
internal external fun flac_kmp_decoded_total_samples(handle: Int): Double
internal external fun flac_kmp_decoded_sample_count(handle: Int): Int
internal external fun flac_kmp_decoded_samples(handle: Int): Int
internal external fun flac_kmp_decoded_metadata(handle: Int): Int
internal external fun flac_kmp_decoded_delete(handle: Int)

// =========================================================================
// Encode
// =========================================================================

internal external fun flac_kmp_encode(
    samples: Int32Array,
    channels: Int,
    bitsPerSample: Int,
    sampleRate: Int,
    options: Int32Array,
    apodization: String?,
    metadataBlob: Int8Array?,
): Int
