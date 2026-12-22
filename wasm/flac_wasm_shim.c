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
 * Emscripten-facing wrappers around bridge/flac_kmp_bridge.c.
 *
 * wasm32 pointers fit in 32 bits and JS sees i32 as a Number, so object
 * handles, sizes and 64-bit totals are split into `int` values here. All
 * exported functions are prefixed `flac_wasm_`; flac-kmp/build.gradle.kts
 * discovers them for emcc's EXPORTED_FUNCTIONS list.
 */

#include <stddef.h>
#include <stdint.h>

#include "flac_kmp_bridge.h"

static int wasm_handle_out(const void* pointer) {
    return (int)(uintptr_t)pointer;
}

static FlacKmpDecoded* wasm_decoded_in(int handle) {
    return (FlacKmpDecoded*)(uintptr_t)(uint32_t)handle;
}

const char* flac_wasm_version(void) { return flac_kmp_version(); }

int flac_wasm_supports_ogg(void) { return flac_kmp_supports_ogg(); }

int flac_wasm_format_sample_rate_is_valid(int sample_rate) {
    return flac_kmp_format_sample_rate_is_valid((uint32_t)sample_rate);
}

int flac_wasm_format_blocksize_is_subset(int blocksize, int sample_rate) {
    return flac_kmp_format_blocksize_is_subset((uint32_t)blocksize,
                                               (uint32_t)sample_rate);
}

int flac_wasm_format_sample_rate_is_subset(int sample_rate) {
    return flac_kmp_format_sample_rate_is_subset((uint32_t)sample_rate);
}

int flac_wasm_format_vorbiscomment_entry_is_legal(const uint8_t* entry,
                                                  int length) {
    if (entry == NULL || length < 0) return 0;
    return flac_kmp_format_vorbiscomment_entry_is_legal(
        entry, (uint32_t)length);
}

int flac_wasm_read_metadata(const uint8_t* data, int size, int use_ogg,
                            int* out_size) {
    if (out_size != NULL) *out_size = 0;
    uint64_t metadata_size = 0;
    char* error = NULL;
    uint8_t* metadata = flac_kmp_read_metadata(
        data, size > 0 ? (size_t)size : 0, use_ogg != 0, &metadata_size,
        &error);
    flac_kmp_free(error);
    if (metadata == NULL) return 0;
    if (out_size != NULL) *out_size = (int)metadata_size;
    return wasm_handle_out(metadata);
}

int flac_wasm_decode(const uint8_t* data, int size, int use_ogg) {
    char* error = NULL;
    FlacKmpDecoded* decoded = flac_kmp_decode(
        data, size > 0 ? (size_t)size : 0, use_ogg != 0, &error);
    flac_kmp_free(error);
    return wasm_handle_out(decoded);
}

int flac_wasm_decoded_channels(int handle) {
    return flac_kmp_decoded_channels(wasm_decoded_in(handle));
}

int flac_wasm_decoded_bits_per_sample(int handle) {
    return flac_kmp_decoded_bits_per_sample(wasm_decoded_in(handle));
}

int flac_wasm_decoded_sample_rate(int handle) {
    return flac_kmp_decoded_sample_rate(wasm_decoded_in(handle));
}

int flac_wasm_decoded_total_samples_lo(int handle) {
    uint64_t total = flac_kmp_decoded_total_samples(wasm_decoded_in(handle));
    return (int)(uint32_t)(total & 0xFFFFFFFFu);
}

int flac_wasm_decoded_total_samples_hi(int handle) {
    uint64_t total = flac_kmp_decoded_total_samples(wasm_decoded_in(handle));
    return (int)(uint32_t)(total >> 32);
}

int flac_wasm_decoded_sample_count(int handle) {
    return (int)flac_kmp_decoded_sample_count(wasm_decoded_in(handle));
}

const int32_t* flac_wasm_decoded_samples(int handle) {
    return flac_kmp_decoded_samples(wasm_decoded_in(handle));
}

const uint8_t* flac_wasm_decoded_metadata(int handle, int* out_size) {
    if (out_size != NULL) *out_size = 0;
    const FlacKmpDecoded* decoded = wasm_decoded_in(handle);
    if (decoded == NULL) return NULL;
    if (out_size != NULL) {
        *out_size = (int)flac_kmp_decoded_metadata_size(decoded);
    }
    return flac_kmp_decoded_metadata(decoded);
}

void flac_wasm_decoded_delete(int handle) {
    flac_kmp_decoded_delete(wasm_decoded_in(handle));
}

uint8_t* flac_wasm_encode(const int32_t* samples, int sample_count,
                          int channels, int bits_per_sample, int sample_rate,
                          const int32_t* options, const char* apodization,
                          const uint8_t* metadata, int metadata_size,
                          int* out_size) {
    if (out_size != NULL) *out_size = 0;
    uint64_t encoded_size = 0;
    char* error = NULL;
    uint8_t* encoded = flac_kmp_encode(
        samples, sample_count > 0 ? (size_t)sample_count : 0,
        (uint32_t)channels, (uint32_t)bits_per_sample, (uint32_t)sample_rate,
        options, apodization, metadata,
        metadata_size > 0 ? (size_t)metadata_size : 0, &encoded_size, &error);
    flac_kmp_free(error);
    if (encoded == NULL) return NULL;
    if (out_size != NULL) *out_size = (int)encoded_size;
    return encoded;
}

void flac_wasm_free(void* pointer) { flac_kmp_free(pointer); }
