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
 * Flat C bridge shared by the JNI, Kotlin/Native cinterop and Emscripten
 * targets. Only C types cross the boundary (integers, byte buffers and
 * NUL-terminated strings); FLAC objects and callbacks stay inside this file.
 */
#ifndef FLAC_KMP_BRIDGE_H
#define FLAC_KMP_BRIDGE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/*
 * Layout of the int32 option array passed to flac_kmp_encode().
 *
 * Every slot accepts -1 to mean "leave at the FLAC encoder default / the
 * value selected by the compression level". Boolean slots accept 0 or 1.
 */
enum {
    /* 0..8; applied first with FLAC__stream_encoder_set_compression_level() */
    FLAC_KMP_OPT_COMPRESSION_LEVEL = 0,
    FLAC_KMP_OPT_VERIFY = 1,
    FLAC_KMP_OPT_STREAMABLE_SUBSET = 2,
    FLAC_KMP_OPT_BLOCKSIZE = 3,
    FLAC_KMP_OPT_DO_MID_SIDE_STEREO = 4,
    FLAC_KMP_OPT_LOOSE_MID_SIDE_STEREO = 5,
    FLAC_KMP_OPT_MAX_LPC_ORDER = 6,
    FLAC_KMP_OPT_QLP_COEFF_PRECISION = 7,
    FLAC_KMP_OPT_DO_QLP_COEFF_PREC_SEARCH = 8,
    FLAC_KMP_OPT_DO_ESCAPE_CODING = 9,
    FLAC_KMP_OPT_DO_EXHAUSTIVE_MODEL_SEARCH = 10,
    FLAC_KMP_OPT_MIN_RESIDUAL_PARTITION_ORDER = 11,
    FLAC_KMP_OPT_MAX_RESIDUAL_PARTITION_ORDER = 12,
    FLAC_KMP_OPT_RICE_PARAMETER_SEARCH_DIST = 13,
    FLAC_KMP_OPT_NUM_THREADS = 14,
    FLAC_KMP_OPT_LIMIT_MIN_BITRATE = 15,
    FLAC_KMP_OPT_USE_OGG = 16,
    FLAC_KMP_OPT_OGG_SERIAL_NUMBER = 17,
    FLAC_KMP_OPT_COUNT = 18
};

/*
 * Metadata blob layout (all integers little-endian):
 *
 *   u32 block_count
 *   block_count * {
 *     u8  type            (FLAC__MetadataType: 0..6, >= 7 unknown)
 *     u32 payload_size
 *     u8  payload[payload_size]
 *   }
 *
 * Payloads by type:
 *   0 STREAMINFO:
 *     u32 min_blocksize, u32 max_blocksize, u32 min_framesize,
 *     u32 max_framesize, u32 sample_rate, u32 channels,
 *     u32 bits_per_sample, u64 total_samples, u8 md5[16]
 *   1 PADDING:
 *     u32 padding_length
 *   2 APPLICATION:
 *     u8 id[4], data bytes (payload_size - 4)
 *   3 SEEKTABLE:
 *     u32 num_points, num_points * { u64 sample_number, u64 stream_offset,
 *                                    u32 frame_samples }
 *   4 VORBIS_COMMENT:
 *     u32 vendor_length, vendor bytes,
 *     u32 comment_count, comment_count * { u32 length, bytes }
 *   5 CUESHEET:
 *     u32 catalog_length, catalog bytes, u64 lead_in, u8 is_cd,
 *     u32 num_tracks, num_tracks * {
 *       u64 offset, u8 number, u32 isrc_length, isrc bytes,
 *       u8 type, u8 pre_emphasis, u32 num_indices,
 *       num_indices * { u64 offset, u8 number }
 *     }
 *   6 PICTURE:
 *     u32 type, u32 mime_length, mime bytes,
 *     u32 description_length, description bytes,
 *     u32 width, u32 height, u32 depth, u32 colors,
 *     u32 data_length, data bytes
 */

/** libFLAC version string (`FLAC__VERSION_STRING`). */
const char* flac_kmp_version(void);

/** 1 when built with Ogg FLAC support, else 0. */
int flac_kmp_supports_ogg(void);

int flac_kmp_format_sample_rate_is_valid(uint32_t sample_rate);
int flac_kmp_format_blocksize_is_subset(uint32_t blocksize, uint32_t sample_rate);
int flac_kmp_format_sample_rate_is_subset(uint32_t sample_rate);
int flac_kmp_format_vorbiscomment_entry_name_is_legal(const char* name);
int flac_kmp_format_vorbiscomment_entry_value_is_legal(const uint8_t* value, uint32_t length);
int flac_kmp_format_vorbiscomment_entry_is_legal(const uint8_t* entry, uint32_t length);

/**
 * Reads every metadata block from a native or Ogg FLAC stream without
 * decoding audio. Returns a malloc'd metadata blob (free with
 * flac_kmp_free) and stores its size in *out_size. On failure returns NULL
 * and, when out_error is non-NULL, stores a malloc'd message in *out_error.
 */
uint8_t* flac_kmp_read_metadata(
    const uint8_t* data,
    size_t size,
    int use_ogg,
    uint64_t* out_size,
    char** out_error);

/** Opaque decoded stream owning interleaved PCM and its metadata blob. */
typedef struct FlacKmpDecoded FlacKmpDecoded;

/**
 * Decodes a native or Ogg FLAC stream from memory with full MD5 checking.
 * Returns NULL on failure and, when out_error is non-NULL, stores a
 * malloc'd message in *out_error.
 */
FlacKmpDecoded* flac_kmp_decode(
    const uint8_t* data,
    size_t size,
    int use_ogg,
    char** out_error);

void flac_kmp_decoded_delete(FlacKmpDecoded* decoded);

int flac_kmp_decoded_channels(const FlacKmpDecoded* decoded);
int flac_kmp_decoded_bits_per_sample(const FlacKmpDecoded* decoded);
int flac_kmp_decoded_sample_rate(const FlacKmpDecoded* decoded);
uint64_t flac_kmp_decoded_total_samples(const FlacKmpDecoded* decoded);

/** Number of interleaved int32 samples (`frames * channels`). */
size_t flac_kmp_decoded_sample_count(const FlacKmpDecoded* decoded);

/** Interleaved int32 PCM samples; valid until the handle is deleted. */
const int32_t* flac_kmp_decoded_samples(const FlacKmpDecoded* decoded);

/** Metadata blob; valid until the handle is deleted. */
const uint8_t* flac_kmp_decoded_metadata(const FlacKmpDecoded* decoded);
size_t flac_kmp_decoded_metadata_size(const FlacKmpDecoded* decoded);

/**
 * Encodes interleaved int32 PCM into a native or Ogg FLAC bitstream.
 *
 * \param samples       interleaved samples, sample_count values total
 * \param sample_count  frames * channels
 * \param options       FLAC_KMP_OPT_COUNT entries (-1 = default), may be NULL
 * \param apodization   optional FLAC apodization string, may be NULL
 * \param metadata      optional metadata blob (STREAMINFO is skipped), may be NULL
 *
 * Returns a malloc'd bitstream (free with flac_kmp_free) and stores its size
 * in *out_size. On failure returns NULL and stores a malloc'd message in
 * *out_error when non-NULL.
 */
uint8_t* flac_kmp_encode(
    const int32_t* samples,
    size_t sample_count,
    uint32_t channels,
    uint32_t bits_per_sample,
    uint32_t sample_rate,
    const int32_t* options,
    const char* apodization,
    const uint8_t* metadata,
    size_t metadata_size,
    uint64_t* out_size,
    char** out_error);

/** Frees any buffer returned by this bridge (including error strings). */
void flac_kmp_free(void* ptr);

#ifdef __cplusplus
}
#endif

#endif /* FLAC_KMP_BRIDGE_H */
