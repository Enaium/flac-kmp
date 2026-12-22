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

/*
 * Glue between the Emscripten-compiled libFLAC module (flac_wasm.js) and
 * Kotlin/Wasm. Instantiates the module and exposes every bridge operation as
 * a global function so Kotlin's external declarations can call them.
 *
 * Marshaling conventions:
 *   - Kotlin passes Int8Array/Int32Array views; the glue copies them into the
 *     Emscripten heap for the duration of the call and frees them afterwards;
 *   - scalar results are returned directly; int32 array results are copied
 *     into the global flacKmpResultI32Array slot, byte results into the
 *     flacKmpResultBytes slot;
 *   - apodization strings are copied as NUL-terminated UTF-8.
 */

export async function initFlacKmp(options = {}) {
    const mod = await import('./flac_wasm.js');
    const loadFlac = typeof mod.default === 'function' ? mod.default : mod;
    const Module = await loadFlac({});

    const malloc = Module._malloc;
    const free = Module._free;
    const scratch = malloc(16);
    let resultBytes = new Int8Array(0);
    let resultInts = new Int32Array(0);

    globalThis.flacKmpResultBytesGet = () => resultBytes;
    globalThis.flacKmpResultI32ArrayGet = () => resultInts;

    const writeBytes = (bytes) => {
        if (!bytes || bytes.byteLength === 0) return 0;
        const pointer = malloc(bytes.byteLength);
        Module.HEAPU8.set(bytes, pointer);
        return pointer;
    };

    const writeInts = (values) => {
        if (!values || values.length === 0) return 0;
        const pointer = malloc(values.byteLength);
        Module.HEAP32.set(values, pointer >> 2);
        return pointer;
    };

    const freePointer = (pointer) => {
        if (pointer) free(pointer);
    };

    const setResultBytes = (pointer, size) => {
        if (pointer && size > 0) {
            const copy = Module.HEAPU8.slice(pointer, pointer + size);
            resultBytes = new Int8Array(copy.buffer, copy.byteOffset, copy.byteLength);
        } else {
            resultBytes = new Int8Array(0);
        }
    };

    /* ------------------------------------------------------------------
     * Version / format helpers
     * ------------------------------------------------------------------ */
    globalThis.flac_kmp_version = () => Module.UTF8ToString(Module._flac_wasm_version());
    globalThis.flac_kmp_supports_ogg = () => Module._flac_wasm_supports_ogg();

    globalThis.flac_kmp_format_sample_rate_is_valid = (sampleRate) =>
        Module._flac_wasm_format_sample_rate_is_valid(sampleRate);

    globalThis.flac_kmp_format_blocksize_is_subset = (blocksize, sampleRate) =>
        Module._flac_wasm_format_blocksize_is_subset(blocksize, sampleRate);

    globalThis.flac_kmp_format_sample_rate_is_subset = (sampleRate) =>
        Module._flac_wasm_format_sample_rate_is_subset(sampleRate);

    globalThis.flac_kmp_format_vorbiscomment_entry_is_legal = (entry) => {
        if (!entry || entry.byteLength === 0) return 0;
        const pointer = writeBytes(entry);
        const result = Module._flac_wasm_format_vorbiscomment_entry_is_legal(pointer, entry.byteLength);
        freePointer(pointer);
        return result;
    };

    /* ------------------------------------------------------------------
     * Metadata reading
     * ------------------------------------------------------------------ */
    globalThis.flac_kmp_read_metadata = (data, useOgg) => {
        if (!data || data.byteLength === 0) return 0;
        const pointer = writeBytes(data);
        const blob = Module._flac_wasm_read_metadata(pointer, data.byteLength, useOgg, scratch);
        freePointer(pointer);
        if (!blob) return 0;
        const size = Module.HEAP32[scratch >> 2];
        setResultBytes(blob, size);
        Module._flac_wasm_free(blob);
        return 1;
    };

    /* ------------------------------------------------------------------
     * Decode
     * ------------------------------------------------------------------ */
    globalThis.flac_kmp_decode = (data, useOgg) => {
        if (!data || data.byteLength === 0) return 0;
        const pointer = writeBytes(data);
        const handle = Module._flac_wasm_decode(pointer, data.byteLength, useOgg);
        freePointer(pointer);
        return handle;
    };

    globalThis.flac_kmp_decoded_channels = (handle) =>
        Module._flac_wasm_decoded_channels(handle);

    globalThis.flac_kmp_decoded_bits_per_sample = (handle) =>
        Module._flac_wasm_decoded_bits_per_sample(handle);

    globalThis.flac_kmp_decoded_sample_rate = (handle) =>
        Module._flac_wasm_decoded_sample_rate(handle);

    globalThis.flac_kmp_decoded_total_samples = (handle) => {
        const low = Module._flac_wasm_decoded_total_samples_lo(handle) >>> 0;
        const high = Module._flac_wasm_decoded_total_samples_hi(handle) >>> 0;
        return high * 4294967296 + low;
    };

    globalThis.flac_kmp_decoded_sample_count = (handle) =>
        Module._flac_wasm_decoded_sample_count(handle);

    globalThis.flac_kmp_decoded_samples = (handle) => {
        const count = Module._flac_wasm_decoded_sample_count(handle);
        if (count < 0) return 0;
        if (count === 0) {
            resultInts = new Int32Array(0);
            return 1;
        }
        const pointer = Module._flac_wasm_decoded_samples(handle);
        if (!pointer) return 0;
        resultInts = new Int32Array(Module.HEAP32.buffer, pointer, count).slice();
        return 1;
    };

    globalThis.flac_kmp_decoded_metadata = (handle) => {
        const pointer = Module._flac_wasm_decoded_metadata(handle, scratch);
        const size = Module.HEAP32[scratch >> 2];
        if (!pointer && size > 0) return 0;
        setResultBytes(pointer, size);
        return 1;
    };

    globalThis.flac_kmp_decoded_delete = (handle) =>
        Module._flac_wasm_decoded_delete(handle);

    /* ------------------------------------------------------------------
     * Encode
     * ------------------------------------------------------------------ */
    globalThis.flac_kmp_encode = (
        samples, channels, bitsPerSample, sampleRate, options, apodization, metadata,
    ) => {
        if (!samples || samples.length === 0 || !options) return 0;
        const samplesPointer = writeInts(samples);
        const optionsPointer = writeInts(options);
        const metadataPointer = metadata && metadata.byteLength > 0 ? writeBytes(metadata) : 0;
        const metadataSize = metadata ? metadata.byteLength : 0;
        let apodizationPointer = 0;
        if (apodization) {
            const length = Module.lengthBytesUTF8(apodization) + 1;
            apodizationPointer = malloc(length);
            Module.stringToUTF8(apodization, apodizationPointer, length);
        }
        const encoded = Module._flac_wasm_encode(
            samplesPointer, samples.length, channels, bitsPerSample, sampleRate,
            optionsPointer, apodizationPointer, metadataPointer, metadataSize, scratch,
        );
        freePointer(samplesPointer);
        freePointer(optionsPointer);
        freePointer(metadataPointer);
        freePointer(apodizationPointer);
        if (!encoded) return 0;
        const size = Module.HEAP32[scratch >> 2];
        setResultBytes(encoded, size);
        Module._flac_wasm_free(encoded);
        return 1;
    };
}
