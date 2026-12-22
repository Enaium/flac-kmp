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

#include "flac_kmp_bridge.h"

#include <FLAC/all.h>

#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/* ========================================================================= */
/* Small helpers                                                             */
/* ========================================================================= */

static void kmp_set_error(char** out_error, const char* fmt, ...) {
    if (out_error == NULL) return;
    *out_error = NULL;
    va_list ap;
    va_start(ap, fmt);
    va_list measure;
    va_copy(measure, ap);
    int length = vsnprintf(NULL, 0, fmt, measure);
    va_end(measure);
    if (length >= 0) {
        char* message = (char*)malloc((size_t)length + 1);
        if (message != NULL) {
            vsnprintf(message, (size_t)length + 1, fmt, ap);
            *out_error = message;
        }
    }
    va_end(ap);
}

static size_t kmp_strnlen(const char* text, size_t max_length) {
    size_t length = 0;
    while (length < max_length && text[length] != '\0') length++;
    return length;
}

typedef struct {
    uint8_t* data;
    size_t size;
    size_t capacity;
    int failed;
} KmpBuffer;

static int kmp_buffer_reserve(KmpBuffer* buffer, size_t needed) {
    if (buffer->failed) return 0;
    if (needed <= buffer->capacity) return 1;
    size_t capacity = buffer->capacity == 0 ? 256 : buffer->capacity;
    while (capacity < needed) {
        if (capacity > SIZE_MAX / 2) {
            capacity = needed;
            break;
        }
        capacity *= 2;
    }
    uint8_t* grown = (uint8_t*)realloc(buffer->data, capacity);
    if (grown == NULL) {
        buffer->failed = 1;
        return 0;
    }
    buffer->data = grown;
    buffer->capacity = capacity;
    return 1;
}

static void kmp_buffer_append(KmpBuffer* buffer, const void* data, size_t length) {
    if (length == 0 || buffer->failed) return;
    if (length > SIZE_MAX - buffer->size) {
        buffer->failed = 1;
        return;
    }
    if (!kmp_buffer_reserve(buffer, buffer->size + length)) return;
    memcpy(buffer->data + buffer->size, data, length);
    buffer->size += length;
}

static void kmp_buffer_u8(KmpBuffer* buffer, uint32_t value) {
    uint8_t byte = (uint8_t)(value & 0xFFu);
    kmp_buffer_append(buffer, &byte, 1);
}

static void kmp_buffer_u32(KmpBuffer* buffer, uint32_t value) {
    uint8_t bytes[4] = {
        (uint8_t)(value & 0xFFu),
        (uint8_t)((value >> 8) & 0xFFu),
        (uint8_t)((value >> 16) & 0xFFu),
        (uint8_t)((value >> 24) & 0xFFu),
    };
    kmp_buffer_append(buffer, bytes, 4);
}

static void kmp_buffer_u64(KmpBuffer* buffer, uint64_t value) {
    uint8_t bytes[8];
    for (int i = 0; i < 8; i++) bytes[i] = (uint8_t)((value >> (i * 8)) & 0xFFu);
    kmp_buffer_append(buffer, bytes, 8);
}

static void kmp_buffer_patch_u32(KmpBuffer* buffer, size_t offset, uint32_t value) {
    if (buffer->failed || offset + 4 > buffer->size) return;
    buffer->data[offset + 0] = (uint8_t)(value & 0xFFu);
    buffer->data[offset + 1] = (uint8_t)((value >> 8) & 0xFFu);
    buffer->data[offset + 2] = (uint8_t)((value >> 16) & 0xFFu);
    buffer->data[offset + 3] = (uint8_t)((value >> 24) & 0xFFu);
}

static void kmp_buffer_string(KmpBuffer* buffer, const char* text, size_t length) {
    kmp_buffer_u32(buffer, (uint32_t)length);
    kmp_buffer_append(buffer, text, length);
}

/* ========================================================================= */
/* Version / format helpers                                                  */
/* ========================================================================= */

const char* flac_kmp_version(void) {
    return FLAC__VERSION_STRING;
}

int flac_kmp_supports_ogg(void) {
    return FLAC_API_SUPPORTS_OGG_FLAC ? 1 : 0;
}

int flac_kmp_format_sample_rate_is_valid(uint32_t sample_rate) {
    return FLAC__format_sample_rate_is_valid(sample_rate) ? 1 : 0;
}

int flac_kmp_format_blocksize_is_subset(uint32_t blocksize, uint32_t sample_rate) {
    return FLAC__format_blocksize_is_subset(blocksize, sample_rate) ? 1 : 0;
}

int flac_kmp_format_sample_rate_is_subset(uint32_t sample_rate) {
    return FLAC__format_sample_rate_is_subset(sample_rate) ? 1 : 0;
}

int flac_kmp_format_vorbiscomment_entry_name_is_legal(const char* name) {
    return name != NULL && FLAC__format_vorbiscomment_entry_name_is_legal(name) ? 1 : 0;
}

int flac_kmp_format_vorbiscomment_entry_value_is_legal(const uint8_t* value, uint32_t length) {
    return value != NULL &&
                   FLAC__format_vorbiscomment_entry_value_is_legal(value, length)
               ? 1
               : 0;
}

int flac_kmp_format_vorbiscomment_entry_is_legal(const uint8_t* entry, uint32_t length) {
    return entry != NULL && FLAC__format_vorbiscomment_entry_is_legal(entry, length) ? 1 : 0;
}

/* ========================================================================= */
/* Metadata blob serialization                                               */
/* ========================================================================= */

static void kmp_write_metadata_payload(KmpBuffer* payload, const FLAC__StreamMetadata* metadata) {
    switch (metadata->type) {
        case FLAC__METADATA_TYPE_STREAMINFO: {
            const FLAC__StreamMetadata_StreamInfo* info = &metadata->data.stream_info;
            kmp_buffer_u32(payload, info->min_blocksize);
            kmp_buffer_u32(payload, info->max_blocksize);
            kmp_buffer_u32(payload, info->min_framesize);
            kmp_buffer_u32(payload, info->max_framesize);
            kmp_buffer_u32(payload, info->sample_rate);
            kmp_buffer_u32(payload, info->channels);
            kmp_buffer_u32(payload, info->bits_per_sample);
            kmp_buffer_u64(payload, info->total_samples);
            kmp_buffer_append(payload, info->md5sum, 16);
            break;
        }
        case FLAC__METADATA_TYPE_PADDING:
            kmp_buffer_u32(payload, metadata->length);
            break;
        case FLAC__METADATA_TYPE_APPLICATION: {
            const FLAC__StreamMetadata_Application* application = &metadata->data.application;
            kmp_buffer_append(payload, application->id, 4);
            uint32_t data_length = metadata->length > 4 ? metadata->length - 4 : 0;
            if (data_length > 0 && application->data != NULL) {
                kmp_buffer_append(payload, application->data, data_length);
            }
            break;
        }
        case FLAC__METADATA_TYPE_SEEKTABLE: {
            const FLAC__StreamMetadata_SeekTable* table = &metadata->data.seek_table;
            kmp_buffer_u32(payload, table->num_points);
            for (uint32_t i = 0; i < table->num_points; i++) {
                kmp_buffer_u64(payload, table->points[i].sample_number);
                kmp_buffer_u64(payload, table->points[i].stream_offset);
                kmp_buffer_u32(payload, table->points[i].frame_samples);
            }
            break;
        }
        case FLAC__METADATA_TYPE_VORBIS_COMMENT: {
            const FLAC__StreamMetadata_VorbisComment* comment = &metadata->data.vorbis_comment;
            kmp_buffer_string(payload,
                              (const char*)comment->vendor_string.entry,
                              comment->vendor_string.length);
            kmp_buffer_u32(payload, comment->num_comments);
            for (uint32_t i = 0; i < comment->num_comments; i++) {
                kmp_buffer_string(payload,
                                  (const char*)comment->comments[i].entry,
                                  comment->comments[i].length);
            }
            break;
        }
        case FLAC__METADATA_TYPE_CUESHEET: {
            const FLAC__StreamMetadata_CueSheet* sheet = &metadata->data.cue_sheet;
            size_t catalog_length = kmp_strnlen(sheet->media_catalog_number, 128);
            kmp_buffer_string(payload, sheet->media_catalog_number, catalog_length);
            kmp_buffer_u64(payload, sheet->lead_in);
            kmp_buffer_u8(payload, sheet->is_cd ? 1u : 0u);
            kmp_buffer_u32(payload, sheet->num_tracks);
            for (uint32_t i = 0; i < sheet->num_tracks; i++) {
                const FLAC__StreamMetadata_CueSheet_Track* track = &sheet->tracks[i];
                kmp_buffer_u64(payload, track->offset);
                kmp_buffer_u8(payload, track->number);
                size_t isrc_length = kmp_strnlen(track->isrc, 12);
                kmp_buffer_string(payload, track->isrc, isrc_length);
                kmp_buffer_u8(payload, track->type ? 1u : 0u);
                kmp_buffer_u8(payload, track->pre_emphasis ? 1u : 0u);
                kmp_buffer_u32(payload, track->num_indices);
                for (uint32_t j = 0; j < track->num_indices; j++) {
                    kmp_buffer_u64(payload, track->indices[j].offset);
                    kmp_buffer_u8(payload, track->indices[j].number);
                }
            }
            break;
        }
        case FLAC__METADATA_TYPE_PICTURE: {
            const FLAC__StreamMetadata_Picture* picture = &metadata->data.picture;
            kmp_buffer_u32(payload, (uint32_t)picture->type);
            const char* mime = picture->mime_type != NULL ? picture->mime_type : "";
            kmp_buffer_string(payload, mime, strlen(mime));
            const char* description = picture->description != NULL
                                          ? (const char*)picture->description
                                          : "";
            kmp_buffer_string(payload, description, strlen(description));
            kmp_buffer_u32(payload, picture->width);
            kmp_buffer_u32(payload, picture->height);
            kmp_buffer_u32(payload, picture->depth);
            kmp_buffer_u32(payload, picture->colors);
            kmp_buffer_u32(payload, picture->data_length);
            if (picture->data_length > 0 && picture->data != NULL) {
                kmp_buffer_append(payload, picture->data, picture->data_length);
            }
            break;
        }
        default: {
            kmp_buffer_append(payload, metadata->data.unknown.data, metadata->length);
            break;
        }
    }
}

static int kmp_append_metadata_block(KmpBuffer* blob, const FLAC__StreamMetadata* metadata) {
    KmpBuffer payload = {0};
    kmp_write_metadata_payload(&payload, metadata);
    if (payload.failed) {
        free(payload.data);
        return 0;
    }
    kmp_buffer_u8(blob, (uint32_t)metadata->type);
    kmp_buffer_u32(blob, (uint32_t)payload.size);
    kmp_buffer_append(blob, payload.data, payload.size);
    free(payload.data);
    return !blob->failed;
}

/* ========================================================================= */
/* Decode / metadata reading                                                 */
/* ========================================================================= */

typedef struct {
    const uint8_t* data;
    size_t size;
    size_t position;

    KmpBuffer metadata;
    uint32_t metadata_count;
    int failed;

    int collect_samples;
    int32_t* samples;
    size_t sample_count;
    size_t sample_capacity;

    uint32_t channels;
    uint32_t bits_per_sample;
    uint32_t sample_rate;
    uint64_t stream_total_samples;
    int has_streaminfo;
    char last_error[160];
} KmpDecodeContext;

static FLAC__StreamDecoderReadStatus kmp_decoder_read(
    const FLAC__StreamDecoder* decoder,
    FLAC__byte buffer[],
    size_t* bytes,
    void* client_data) {
    (void)decoder;
    KmpDecodeContext* context = (KmpDecodeContext*)client_data;
    if (*bytes == 0) return FLAC__STREAM_DECODER_READ_STATUS_ABORT;
    size_t remaining = context->size - context->position;
    if (remaining == 0) {
        *bytes = 0;
        return FLAC__STREAM_DECODER_READ_STATUS_END_OF_STREAM;
    }
    size_t count = *bytes < remaining ? *bytes : remaining;
    memcpy(buffer, context->data + context->position, count);
    context->position += count;
    *bytes = count;
    return FLAC__STREAM_DECODER_READ_STATUS_CONTINUE;
}

static FLAC__StreamDecoderSeekStatus kmp_decoder_seek(
    const FLAC__StreamDecoder* decoder,
    FLAC__uint64 absolute_byte_offset,
    void* client_data) {
    (void)decoder;
    KmpDecodeContext* context = (KmpDecodeContext*)client_data;
    if (absolute_byte_offset > (FLAC__uint64)context->size) {
        return FLAC__STREAM_DECODER_SEEK_STATUS_ERROR;
    }
    context->position = (size_t)absolute_byte_offset;
    return FLAC__STREAM_DECODER_SEEK_STATUS_OK;
}

static FLAC__StreamDecoderTellStatus kmp_decoder_tell(
    const FLAC__StreamDecoder* decoder,
    FLAC__uint64* absolute_byte_offset,
    void* client_data) {
    (void)decoder;
    KmpDecodeContext* context = (KmpDecodeContext*)client_data;
    *absolute_byte_offset = (FLAC__uint64)context->position;
    return FLAC__STREAM_DECODER_TELL_STATUS_OK;
}

static FLAC__StreamDecoderLengthStatus kmp_decoder_length(
    const FLAC__StreamDecoder* decoder,
    FLAC__uint64* stream_length,
    void* client_data) {
    (void)decoder;
    KmpDecodeContext* context = (KmpDecodeContext*)client_data;
    *stream_length = (FLAC__uint64)context->size;
    return FLAC__STREAM_DECODER_LENGTH_STATUS_OK;
}

static FLAC__bool kmp_decoder_eof(
    const FLAC__StreamDecoder* decoder,
    void* client_data) {
    (void)decoder;
    KmpDecodeContext* context = (KmpDecodeContext*)client_data;
    return context->position >= context->size;
}

static FLAC__StreamDecoderWriteStatus kmp_decoder_write(
    const FLAC__StreamDecoder* decoder,
    const FLAC__Frame* frame,
    const FLAC__int32* const buffer[],
    void* client_data) {
    (void)decoder;
    KmpDecodeContext* context = (KmpDecodeContext*)client_data;
    if (!context->collect_samples) return FLAC__STREAM_DECODER_WRITE_STATUS_CONTINUE;
    if (context->failed) return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;

    uint32_t channels = frame->header.channels;
    uint32_t blocksize = frame->header.blocksize;
    if (channels == 0 || channels > FLAC__MAX_CHANNELS) {
        context->failed = 1;
        snprintf(context->last_error, sizeof(context->last_error),
                 "invalid channel count in frame: %u", channels);
        return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;
    }
    if (context->channels == 0) {
        context->channels = channels;
        context->bits_per_sample = frame->header.bits_per_sample;
        context->sample_rate = frame->header.sample_rate;
    }
    if (context->channels != channels) {
        context->failed = 1;
        snprintf(context->last_error, sizeof(context->last_error),
                 "channel count changed mid-stream: %u -> %u",
                 context->channels, channels);
        return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;
    }
    for (uint32_t channel = 0; channel < channels; channel++) {
        if (buffer[channel] == NULL) {
            context->failed = 1;
            snprintf(context->last_error, sizeof(context->last_error),
                     "decoder supplied a NULL channel buffer");
            return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;
        }
    }
    if (blocksize == 0) return FLAC__STREAM_DECODER_WRITE_STATUS_CONTINUE;

    size_t needed = (size_t)blocksize * (size_t)channels;
    if (needed > SIZE_MAX - context->sample_count) {
        context->failed = 1;
        snprintf(context->last_error, sizeof(context->last_error),
                 "decoded sample buffer overflow");
        return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;
    }
    size_t target = context->sample_count + needed;
    if (target > context->sample_capacity) {
        size_t capacity = context->sample_capacity == 0 ? 4096 : context->sample_capacity;
        while (capacity < target) {
            if (capacity > SIZE_MAX / 2) {
                capacity = target;
                break;
            }
            capacity *= 2;
        }
        int32_t* grown = (int32_t*)realloc(context->samples, capacity * sizeof(int32_t));
        if (grown == NULL) {
            context->failed = 1;
            snprintf(context->last_error, sizeof(context->last_error),
                     "out of memory while growing decoded sample buffer");
            return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;
        }
        context->samples = grown;
        context->sample_capacity = capacity;
    }

    int32_t* destination = context->samples + context->sample_count;
    for (uint32_t sample = 0; sample < blocksize; sample++) {
        for (uint32_t channel = 0; channel < channels; channel++) {
            *destination++ = buffer[channel][sample];
        }
    }
    context->sample_count = target;
    return FLAC__STREAM_DECODER_WRITE_STATUS_CONTINUE;
}

static void kmp_decoder_metadata(
    const FLAC__StreamDecoder* decoder,
    const FLAC__StreamMetadata* metadata,
    void* client_data) {
    (void)decoder;
    KmpDecodeContext* context = (KmpDecodeContext*)client_data;
    if (context->failed) return;

    if (metadata->type == FLAC__METADATA_TYPE_STREAMINFO) {
        context->channels = metadata->data.stream_info.channels;
        context->bits_per_sample = metadata->data.stream_info.bits_per_sample;
        context->sample_rate = metadata->data.stream_info.sample_rate;
        context->stream_total_samples = metadata->data.stream_info.total_samples;
        context->has_streaminfo = 1;
    }
    if (!kmp_append_metadata_block(&context->metadata, metadata)) {
        context->failed = 1;
        snprintf(context->last_error, sizeof(context->last_error),
                 "out of memory while serializing metadata");
        return;
    }
    context->metadata_count++;
}

static void kmp_decoder_error(
    const FLAC__StreamDecoder* decoder,
    FLAC__StreamDecoderErrorStatus status,
    void* client_data) {
    (void)decoder;
    KmpDecodeContext* context = (KmpDecodeContext*)client_data;
    const char* message = "unknown decoder error";
    if ((int)status >= 0 &&
        (int)status <= (int)FLAC__STREAM_DECODER_ERROR_STATUS_UNPARSEABLE_STREAM) {
        message = FLAC__StreamDecoderErrorStatusString[status];
    }
    snprintf(context->last_error, sizeof(context->last_error),
             "FLAC decoder error: %s", message);
}

static void kmp_decode_context_reset_metadata(KmpDecodeContext* context) {
    memset(&context->metadata, 0, sizeof(context->metadata));
    context->metadata_count = 0;
    kmp_buffer_u32(&context->metadata, 0);
}

static FLAC__StreamDecoder* kmp_decoder_create(
    KmpDecodeContext* context,
    int use_ogg,
    char** out_error) {
    if (context->data == NULL || context->size == 0) {
        kmp_set_error(out_error, "input is empty");
        return NULL;
    }
    FLAC__StreamDecoder* decoder = FLAC__stream_decoder_new();
    if (decoder == NULL) {
        kmp_set_error(out_error, "FLAC__stream_decoder_new() failed");
        return NULL;
    }
    (void)FLAC__stream_decoder_set_md5_checking(decoder, true);
    (void)FLAC__stream_decoder_set_metadata_respond_all(decoder);

    FLAC__StreamDecoderInitStatus status = use_ogg
        ? FLAC__stream_decoder_init_ogg_stream(
              decoder,
              kmp_decoder_read,
              kmp_decoder_seek,
              kmp_decoder_tell,
              kmp_decoder_length,
              kmp_decoder_eof,
              kmp_decoder_write,
              kmp_decoder_metadata,
              kmp_decoder_error,
              context)
        : FLAC__stream_decoder_init_stream(
              decoder,
              kmp_decoder_read,
              kmp_decoder_seek,
              kmp_decoder_tell,
              kmp_decoder_length,
              kmp_decoder_eof,
              kmp_decoder_write,
              kmp_decoder_metadata,
              kmp_decoder_error,
              context);
    if (status != FLAC__STREAM_DECODER_INIT_STATUS_OK) {
        kmp_set_error(out_error, "failed to initialize FLAC stream decoder: %s",
                      FLAC__StreamDecoderInitStatusString[status]);
        FLAC__stream_decoder_delete(decoder);
        return NULL;
    }
    return decoder;
}

uint8_t* flac_kmp_read_metadata(
    const uint8_t* data,
    size_t size,
    int use_ogg,
    uint64_t* out_size,
    char** out_error) {
    if (out_size != NULL) *out_size = 0;
    if (out_error != NULL) *out_error = NULL;

    KmpDecodeContext context;
    memset(&context, 0, sizeof(context));
    context.data = data;
    context.size = size;
    kmp_decode_context_reset_metadata(&context);

    FLAC__StreamDecoder* decoder = kmp_decoder_create(&context, use_ogg, out_error);
    if (decoder == NULL) {
        free(context.metadata.data);
        return NULL;
    }

    FLAC__bool ok = FLAC__stream_decoder_process_until_end_of_metadata(decoder);
    FLAC__StreamDecoderState state = FLAC__stream_decoder_get_state(decoder);
    FLAC__stream_decoder_finish(decoder);
    FLAC__stream_decoder_delete(decoder);

    if (!ok || context.failed || context.metadata.failed) {
        if (!context.failed && !context.metadata.failed) {
            kmp_set_error(out_error, "failed to read FLAC metadata: %s",
                          FLAC__StreamDecoderStateString[state]);
        } else {
            kmp_set_error(out_error, "%s",
                          context.last_error[0] != '\0'
                              ? context.last_error
                              : "out of memory while reading FLAC metadata");
        }
        free(context.metadata.data);
        free(context.samples);
        return NULL;
    }

    kmp_buffer_patch_u32(&context.metadata, 0, context.metadata_count);
    if (context.metadata.failed) {
        kmp_set_error(out_error, "out of memory while reading FLAC metadata");
        free(context.metadata.data);
        free(context.samples);
        return NULL;
    }
    free(context.samples);
    if (out_size != NULL) *out_size = (uint64_t)context.metadata.size;
    return context.metadata.data;
}

struct FlacKmpDecoded {
    int32_t* samples;
    size_t sample_count;
    uint8_t* metadata;
    size_t metadata_size;
    int channels;
    int bits_per_sample;
    int sample_rate;
    uint64_t total_samples;
};

FlacKmpDecoded* flac_kmp_decode(
    const uint8_t* data,
    size_t size,
    int use_ogg,
    char** out_error) {
    if (out_error != NULL) *out_error = NULL;

    KmpDecodeContext context;
    memset(&context, 0, sizeof(context));
    context.data = data;
    context.size = size;
    context.collect_samples = 1;
    kmp_decode_context_reset_metadata(&context);

    FLAC__StreamDecoder* decoder = kmp_decoder_create(&context, use_ogg, out_error);
    if (decoder == NULL) {
        free(context.metadata.data);
        return NULL;
    }

    FLAC__bool ok = FLAC__stream_decoder_process_until_end_of_stream(decoder);
    FLAC__StreamDecoderState state = FLAC__stream_decoder_get_state(decoder);
    FLAC__bool finished = FLAC__stream_decoder_finish(decoder);
    FLAC__stream_decoder_delete(decoder);

    if (!ok || !finished || context.failed || context.metadata.failed) {
        if (!context.failed && !context.metadata.failed) {
            kmp_set_error(out_error, "failed to decode FLAC stream: %s%s",
                          FLAC__StreamDecoderStateString[state],
                          finished ? "" : " (MD5 signature mismatch or incomplete stream)");
        } else {
            kmp_set_error(out_error, "%s",
                          context.last_error[0] != '\0'
                              ? context.last_error
                              : "out of memory while decoding FLAC stream");
        }
        free(context.metadata.data);
        free(context.samples);
        return NULL;
    }

    if (context.channels > 0 && context.has_streaminfo &&
        context.stream_total_samples > 0) {
        uint64_t decoded_frames =
            (uint64_t)(context.sample_count / context.channels);
        if (decoded_frames != context.stream_total_samples) {
            kmp_set_error(out_error,
                          "incomplete FLAC stream: decoded %llu of %llu frames",
                          (unsigned long long)decoded_frames,
                          (unsigned long long)context.stream_total_samples);
            free(context.metadata.data);
            free(context.samples);
            return NULL;
        }
    }

    kmp_buffer_patch_u32(&context.metadata, 0, context.metadata_count);
    if (context.metadata.failed) {
        kmp_set_error(out_error, "out of memory while decoding FLAC stream");
        free(context.metadata.data);
        free(context.samples);
        return NULL;
    }

    FlacKmpDecoded* decoded = (FlacKmpDecoded*)calloc(1, sizeof(FlacKmpDecoded));
    if (decoded == NULL) {
        kmp_set_error(out_error, "out of memory");
        free(context.metadata.data);
        free(context.samples);
        return NULL;
    }
    decoded->samples = context.samples;
    decoded->sample_count = context.sample_count;
    decoded->metadata = context.metadata.data;
    decoded->metadata_size = context.metadata.size;
    decoded->channels = (int)context.channels;
    decoded->bits_per_sample = (int)context.bits_per_sample;
    decoded->sample_rate = (int)context.sample_rate;
    decoded->total_samples = decoded->channels > 0
        ? (uint64_t)(decoded->sample_count / (size_t)decoded->channels)
        : 0;
    return decoded;
}

void flac_kmp_decoded_delete(FlacKmpDecoded* decoded) {
    if (decoded == NULL) return;
    free(decoded->samples);
    free(decoded->metadata);
    free(decoded);
}

int flac_kmp_decoded_channels(const FlacKmpDecoded* decoded) {
    return decoded != NULL ? decoded->channels : 0;
}

int flac_kmp_decoded_bits_per_sample(const FlacKmpDecoded* decoded) {
    return decoded != NULL ? decoded->bits_per_sample : 0;
}

int flac_kmp_decoded_sample_rate(const FlacKmpDecoded* decoded) {
    return decoded != NULL ? decoded->sample_rate : 0;
}

uint64_t flac_kmp_decoded_total_samples(const FlacKmpDecoded* decoded) {
    return decoded != NULL ? decoded->total_samples : 0;
}

size_t flac_kmp_decoded_sample_count(const FlacKmpDecoded* decoded) {
    return decoded != NULL ? decoded->sample_count : 0;
}

const int32_t* flac_kmp_decoded_samples(const FlacKmpDecoded* decoded) {
    return decoded != NULL ? decoded->samples : NULL;
}

const uint8_t* flac_kmp_decoded_metadata(const FlacKmpDecoded* decoded) {
    return decoded != NULL ? decoded->metadata : NULL;
}

size_t flac_kmp_decoded_metadata_size(const FlacKmpDecoded* decoded) {
    return decoded != NULL ? decoded->metadata_size : 0;
}

/* ========================================================================= */
/* Encode                                                                    */
/* ========================================================================= */

typedef struct {
    KmpBuffer output;
    size_t position;
    int failed;
    char error[200];
} KmpEncodeContext;

static FLAC__StreamEncoderWriteStatus kmp_encoder_write(
    const FLAC__StreamEncoder* encoder,
    const FLAC__byte buffer[],
    size_t bytes,
    uint32_t samples,
    uint32_t current_frame,
    void* client_data) {
    (void)encoder;
    (void)samples;
    (void)current_frame;
    KmpEncodeContext* context = (KmpEncodeContext*)client_data;
    if (context->failed) return FLAC__STREAM_ENCODER_WRITE_STATUS_FATAL_ERROR;
    if (bytes == 0) return FLAC__STREAM_ENCODER_WRITE_STATUS_OK;
    if (context->position > SIZE_MAX - bytes) {
        context->failed = 1;
        snprintf(context->error, sizeof(context->error), "output buffer overflow");
        return FLAC__STREAM_ENCODER_WRITE_STATUS_FATAL_ERROR;
    }
    size_t end = context->position + bytes;
    if (end > context->output.capacity &&
        !kmp_buffer_reserve(&context->output, end)) {
        context->failed = 1;
        snprintf(context->error, sizeof(context->error),
                 "out of memory while growing encoded output buffer");
        return FLAC__STREAM_ENCODER_WRITE_STATUS_FATAL_ERROR;
    }
    if (end > context->output.size) {
        if (context->position > context->output.size) {
            /* A seek past the current end creates a zero-filled hole. */
            memset(context->output.data + context->output.size, 0,
                   context->position - context->output.size);
        }
        context->output.size = end;
    }
    memcpy(context->output.data + context->position, buffer, bytes);
    context->position = end;
    return FLAC__STREAM_ENCODER_WRITE_STATUS_OK;
}

static FLAC__StreamEncoderSeekStatus kmp_encoder_seek(
    const FLAC__StreamEncoder* encoder,
    FLAC__uint64 absolute_byte_offset,
    void* client_data) {
    (void)encoder;
    KmpEncodeContext* context = (KmpEncodeContext*)client_data;
    if (absolute_byte_offset > (FLAC__uint64)SIZE_MAX) {
        return FLAC__STREAM_ENCODER_SEEK_STATUS_ERROR;
    }
    context->position = (size_t)absolute_byte_offset;
    return FLAC__STREAM_ENCODER_SEEK_STATUS_OK;
}

static FLAC__StreamEncoderTellStatus kmp_encoder_tell(
    const FLAC__StreamEncoder* encoder,
    FLAC__uint64* absolute_byte_offset,
    void* client_data) {
    (void)encoder;
    KmpEncodeContext* context = (KmpEncodeContext*)client_data;
    *absolute_byte_offset = (FLAC__uint64)context->position;
    return FLAC__STREAM_ENCODER_TELL_STATUS_OK;
}

static FLAC__StreamEncoderReadStatus kmp_encoder_read(
    const FLAC__StreamEncoder* encoder,
    FLAC__byte buffer[],
    size_t* bytes,
    void* client_data) {
    (void)encoder;
    KmpEncodeContext* context = (KmpEncodeContext*)client_data;
    if (*bytes == 0) return FLAC__STREAM_ENCODER_READ_STATUS_ABORT;
    if (context->position >= context->output.size) {
        *bytes = 0;
        return FLAC__STREAM_ENCODER_READ_STATUS_END_OF_STREAM;
    }
    size_t remaining = context->output.size - context->position;
    size_t count = *bytes < remaining ? *bytes : remaining;
    memcpy(buffer, context->output.data + context->position, count);
    context->position += count;
    *bytes = count;
    return FLAC__STREAM_ENCODER_READ_STATUS_CONTINUE;
}

/* ========================================================================= */
/* Metadata blob parsing (encode input)                                      */
/* ========================================================================= */

typedef struct {
    const uint8_t* data;
    size_t size;
    size_t position;
} KmpReader;

static int kmp_read_bytes(KmpReader* reader, void* out, size_t length) {
    if (length > reader->size - reader->position) return 0;
    if (length > 0 && out != NULL) {
        memcpy(out, reader->data + reader->position, length);
    }
    reader->position += length;
    return 1;
}

static int kmp_read_u8(KmpReader* reader, uint8_t* out) {
    return kmp_read_bytes(reader, out, 1);
}

static int kmp_read_u32(KmpReader* reader, uint32_t* out) {
    uint8_t bytes[4];
    if (!kmp_read_bytes(reader, bytes, 4)) return 0;
    *out = (uint32_t)bytes[0] | ((uint32_t)bytes[1] << 8) |
           ((uint32_t)bytes[2] << 16) | ((uint32_t)bytes[3] << 24);
    return 1;
}

static int kmp_read_u64(KmpReader* reader, uint64_t* out) {
    uint8_t bytes[8];
    if (!kmp_read_bytes(reader, bytes, 8)) return 0;
    uint64_t value = 0;
    for (int i = 7; i >= 0; i--) value = (value << 8) | bytes[i];
    *out = value;
    return 1;
}

/* Returns a malloc'd NUL-terminated copy of a length-prefixed string. */
static char* kmp_read_string(KmpReader* reader, uint32_t* out_length) {
    uint32_t length = 0;
    if (!kmp_read_u32(reader, &length)) return NULL;
    if (length > reader->size - reader->position) return NULL;
    char* text = (char*)malloc((size_t)length + 1);
    if (text == NULL) return NULL;
    if (length > 0 && !kmp_read_bytes(reader, text, length)) {
        free(text);
        return NULL;
    }
    text[length] = '\0';
    if (out_length != NULL) *out_length = length;
    return text;
}

static void kmp_free_metadata_blocks(FLAC__StreamMetadata** blocks, uint32_t count) {
    if (blocks == NULL) return;
    for (uint32_t i = 0; i < count; i++) {
        if (blocks[i] != NULL) FLAC__metadata_object_delete(blocks[i]);
    }
    free(blocks);
}

static FLAC__StreamMetadata* kmp_parse_metadata_payload(
    uint8_t type,
    KmpReader* reader,
    size_t end,
    int* oom) {
    *oom = 0;
    FLAC__StreamMetadata* object = FLAC__metadata_object_new((FLAC__MetadataType)type);
    if (object == NULL) {
        *oom = 1;
        return NULL;
    }

    int ok = 1;
    switch (type) {
        case FLAC__METADATA_TYPE_STREAMINFO: {
            /* Skipped by caller; consume nothing. */
            break;
        }
        case FLAC__METADATA_TYPE_PADDING: {
            uint32_t length = 0;
            ok = kmp_read_u32(reader, &length);
            if (ok) object->length = length;
            break;
        }
        case FLAC__METADATA_TYPE_APPLICATION: {
            uint8_t id[4];
            ok = kmp_read_bytes(reader, id, 4);
            if (ok) {
                memcpy(object->data.application.id, id, 4);
                size_t remaining = end - reader->position;
                const uint8_t* payload = reader->data + reader->position;
                reader->position = end;
                if (remaining > UINT32_MAX) {
                    ok = 0;
                } else {
                    if (remaining == 0) {
                        ok = FLAC__metadata_object_application_set_data(
                            object, NULL, 0, false);
                    } else {
                        ok = FLAC__metadata_object_application_set_data(
                            object, (FLAC__byte*)payload, (uint32_t)remaining, true);
                    }
                }
            }
            break;
        }
        case FLAC__METADATA_TYPE_SEEKTABLE: {
            uint32_t count = 0;
            ok = kmp_read_u32(reader, &count);
            if (ok) {
                if (count > 0 &&
                    !FLAC__metadata_object_seektable_resize_points(object, count)) {
                    ok = 0;
                }
            }
            for (uint32_t i = 0; ok && i < count; i++) {
                uint64_t sample_number = 0, stream_offset = 0;
                uint32_t frame_samples = 0;
                ok = kmp_read_u64(reader, &sample_number) &&
                     kmp_read_u64(reader, &stream_offset) &&
                     kmp_read_u32(reader, &frame_samples);
                if (ok) {
                    object->data.seek_table.points[i].sample_number = sample_number;
                    object->data.seek_table.points[i].stream_offset = stream_offset;
                    object->data.seek_table.points[i].frame_samples = frame_samples;
                }
            }
            break;
        }
        case FLAC__METADATA_TYPE_VORBIS_COMMENT: {
            uint32_t vendor_length = 0;
            char* vendor = kmp_read_string(reader, &vendor_length);
            ok = vendor != NULL;
            if (ok) {
                FLAC__StreamMetadata_VorbisComment_Entry entry;
                entry.length = vendor_length;
                entry.entry = (FLAC__byte*)vendor;
                ok = FLAC__metadata_object_vorbiscomment_set_vendor_string(
                    object, entry, true);
                free(vendor);
            }
            uint32_t count = 0;
            if (ok) ok = kmp_read_u32(reader, &count);
            if (ok && count > 0 &&
                !FLAC__metadata_object_vorbiscomment_resize_comments(object, count)) {
                ok = 0;
            }
            for (uint32_t i = 0; ok && i < count; i++) {
                uint32_t length = 0;
                char* comment = kmp_read_string(reader, &length);
                if (comment == NULL) {
                    ok = 0;
                    break;
                }
                FLAC__StreamMetadata_VorbisComment_Entry entry;
                entry.length = length;
                entry.entry = (FLAC__byte*)comment;
                ok = FLAC__metadata_object_vorbiscomment_set_comment(
                    object, i, entry, true);
                free(comment);
            }
            break;
        }
        case FLAC__METADATA_TYPE_CUESHEET: {
            uint32_t catalog_length = 0;
            char* catalog = kmp_read_string(reader, &catalog_length);
            ok = catalog != NULL && catalog_length <= 128;
            if (ok) {
                memset(object->data.cue_sheet.media_catalog_number, 0, 129);
                memcpy(object->data.cue_sheet.media_catalog_number, catalog,
                       catalog_length);
            }
            free(catalog);
            uint64_t lead_in = 0;
            uint8_t is_cd = 0;
            uint32_t track_count = 0;
            if (ok) {
                ok = kmp_read_u64(reader, &lead_in) &&
                     kmp_read_u8(reader, &is_cd) &&
                     kmp_read_u32(reader, &track_count);
            }
            if (ok) {
                object->data.cue_sheet.lead_in = lead_in;
                object->data.cue_sheet.is_cd = is_cd != 0;
                if (track_count > 0 &&
                    !FLAC__metadata_object_cuesheet_resize_tracks(object, track_count)) {
                    ok = 0;
                }
            }
            for (uint32_t t = 0; ok && t < track_count; t++) {
                uint64_t offset = 0;
                uint8_t number = 0;
                ok = kmp_read_u64(reader, &offset) &&
                     kmp_read_u8(reader, &number);
                uint32_t isrc_length = 0;
                char* isrc = ok ? kmp_read_string(reader, &isrc_length) : NULL;
                if (ok && (isrc == NULL || isrc_length > 12)) ok = 0;
                if (ok) {
                    FLAC__StreamMetadata_CueSheet_Track* track =
                        &object->data.cue_sheet.tracks[t];
                    track->offset = offset;
                    track->number = number;
                    memset(track->isrc, 0, 13);
                    memcpy(track->isrc, isrc, isrc_length);
                }
                free(isrc);
                uint8_t track_type = 0, pre_emphasis = 0;
                uint32_t index_count = 0;
                if (ok) {
                    ok = kmp_read_u8(reader, &track_type) &&
                         kmp_read_u8(reader, &pre_emphasis) &&
                         kmp_read_u32(reader, &index_count);
                }
                if (ok) {
                    FLAC__StreamMetadata_CueSheet_Track* track =
                        &object->data.cue_sheet.tracks[t];
                    track->type = track_type != 0 ? 1u : 0u;
                    track->pre_emphasis = pre_emphasis != 0 ? 1u : 0u;
                    if (index_count > 0 &&
                        !FLAC__metadata_object_cuesheet_track_resize_indices(
                            object, t, index_count)) {
                        ok = 0;
                    }
                }
                for (uint32_t j = 0; ok && j < index_count; j++) {
                    uint64_t index_offset = 0;
                    uint8_t index_number = 0;
                    ok = kmp_read_u64(reader, &index_offset) &&
                         kmp_read_u8(reader, &index_number);
                    if (ok) {
                        FLAC__StreamMetadata_CueSheet_Track* track =
                            &object->data.cue_sheet.tracks[t];
                        track->indices[j].offset = index_offset;
                        track->indices[j].number = index_number;
                    }
                }
            }
            break;
        }
        case FLAC__METADATA_TYPE_PICTURE: {
            uint32_t picture_type = 0;
            uint32_t mime_length = 0, description_length = 0;
            uint32_t width = 0, height = 0, depth = 0, colors = 0;
            ok = kmp_read_u32(reader, &picture_type);
            char* mime = ok ? kmp_read_string(reader, &mime_length) : NULL;
            if (ok && mime == NULL) ok = 0;
            char* description = ok ? kmp_read_string(reader, &description_length) : NULL;
            if (ok && description == NULL) ok = 0;
            if (ok) {
                ok = kmp_read_u32(reader, &width) &&
                     kmp_read_u32(reader, &height) &&
                     kmp_read_u32(reader, &depth) &&
                     kmp_read_u32(reader, &colors);
            }
            if (ok) {
                object->data.picture.type = (FLAC__StreamMetadata_Picture_Type)picture_type;
                ok = FLAC__metadata_object_picture_set_mime_type(object, mime, true) &&
                     FLAC__metadata_object_picture_set_description(
                         object, (FLAC__byte*)description, true);
                object->data.picture.width = width;
                object->data.picture.height = height;
                object->data.picture.depth = depth;
                object->data.picture.colors = colors;
            }
            free(mime);
            free(description);
            uint32_t data_length = 0;
            if (ok) ok = kmp_read_u32(reader, &data_length);
            if (ok) {
                if ((size_t)data_length != end - reader->position) {
                    ok = 0;
                } else if (data_length > 0) {
                    ok = FLAC__metadata_object_picture_set_data(
                        object,
                        (FLAC__byte*)(reader->data + reader->position),
                        data_length,
                        true);
                    reader->position = end;
                }
            }
            break;
        }
        default:
            ok = 0;
            break;
    }

    if (!ok || reader->position != end) {
        FLAC__metadata_object_delete(object);
        return NULL;
    }
    return object;
}

/*
 * Parses a metadata blob into FLAC metadata objects. STREAMINFO blocks are
 * skipped because the encoder generates the authoritative block itself.
 * Returns 1 on success; on failure returns 0 and writes a message into
 * error_buffer.
 */
static int kmp_parse_metadata_blob(
    const uint8_t* blob,
    size_t size,
    FLAC__StreamMetadata*** out_blocks,
    uint32_t* out_count,
    char* error_buffer,
    size_t error_size) {
    *out_blocks = NULL;
    *out_count = 0;
    if (blob == NULL || size == 0) return 1;

    KmpReader reader = {blob, size, 0};
    uint32_t block_count = 0;
    if (!kmp_read_u32(&reader, &block_count)) {
        snprintf(error_buffer, error_size, "truncated metadata blob header");
        return 0;
    }
    if (block_count > 1024) {
        snprintf(error_buffer, error_size, "too many metadata blocks: %u", block_count);
        return 0;
    }

    FLAC__StreamMetadata** blocks = NULL;
    if (block_count > 0) {
        blocks = (FLAC__StreamMetadata**)calloc(block_count, sizeof(FLAC__StreamMetadata*));
        if (blocks == NULL) {
            snprintf(error_buffer, error_size, "out of memory");
            return 0;
        }
    }
    uint32_t parsed = 0;
    for (uint32_t i = 0; i < block_count; i++) {
        uint8_t type = 0;
        uint32_t payload_size = 0;
        if (!kmp_read_u8(&reader, &type) || !kmp_read_u32(&reader, &payload_size) ||
            (size_t)payload_size > reader.size - reader.position) {
            snprintf(error_buffer, error_size, "truncated metadata block %u", i);
            kmp_free_metadata_blocks(blocks, parsed);
            return 0;
        }
        size_t payload_start = reader.position;
        size_t payload_end = payload_start + payload_size;
        if (type == FLAC__METADATA_TYPE_STREAMINFO) {
            reader.position = payload_end;
            continue;
        }
        if (type > FLAC__METADATA_TYPE_PICTURE) {
            snprintf(error_buffer, error_size,
                     "unsupported metadata block type for encoding: %u", type);
            kmp_free_metadata_blocks(blocks, parsed);
            return 0;
        }
        if (type == FLAC__METADATA_TYPE_UNDEFINED) {
            snprintf(error_buffer, error_size, "invalid metadata block type: %u", type);
            kmp_free_metadata_blocks(blocks, parsed);
            return 0;
        }
        int oom = 0;
        FLAC__StreamMetadata* object =
            kmp_parse_metadata_payload(type, &reader, payload_end, &oom);
        if (object == NULL) {
            snprintf(error_buffer, error_size,
                     oom ? "out of memory while parsing metadata block %u"
                         : "invalid metadata block %u payload",
                     i);
            kmp_free_metadata_blocks(blocks, parsed);
            return 0;
        }
        blocks[parsed++] = object;
    }
    *out_blocks = blocks;
    *out_count = parsed;
    return 1;
}

static int kmp_apply_option_bool(
    FLAC__StreamEncoder* encoder,
    int32_t value,
    FLAC__bool (*setter)(FLAC__StreamEncoder*, FLAC__bool)) {
    if (value < 0) return 1;
    return setter(encoder, value != 0) ? 1 : 0;
}

uint8_t* flac_kmp_encode(
    const int32_t* samples,
    size_t sample_count,
    uint32_t channels,
    uint32_t bits_per_sample,
    uint32_t sample_rate,
    const int32_t* options,
    const char* apodization,
    const uint8_t* metadata_blob,
    size_t metadata_blob_size,
    uint64_t* out_size,
    char** out_error) {
    if (out_size != NULL) *out_size = 0;
    if (out_error != NULL) *out_error = NULL;

    if (samples == NULL || sample_count == 0) {
        kmp_set_error(out_error, "no PCM samples to encode");
        return NULL;
    }
    if (channels == 0 || channels > FLAC__MAX_CHANNELS) {
        kmp_set_error(out_error, "invalid channel count: %u", channels);
        return NULL;
    }
    if (sample_count % channels != 0) {
        kmp_set_error(out_error,
                      "sample count %zu is not a multiple of channel count %u",
                      sample_count, channels);
        return NULL;
    }
    if (bits_per_sample < 4 || bits_per_sample > 32) {
        kmp_set_error(out_error, "invalid bits per sample: %u", bits_per_sample);
        return NULL;
    }
    if (!FLAC__format_sample_rate_is_valid(sample_rate)) {
        kmp_set_error(out_error, "invalid sample rate: %u", sample_rate);
        return NULL;
    }

    int32_t opt[FLAC_KMP_OPT_COUNT];
    for (int i = 0; i < FLAC_KMP_OPT_COUNT; i++) opt[i] = -1;
    if (options != NULL) {
        for (int i = 0; i < FLAC_KMP_OPT_COUNT; i++) opt[i] = options[i];
    }
    int use_ogg = opt[FLAC_KMP_OPT_USE_OGG] > 0;

    FLAC__StreamMetadata** metadata_blocks = NULL;
    uint32_t metadata_count = 0;
    char metadata_error[200];
    metadata_error[0] = '\0';
    if (!kmp_parse_metadata_blob(metadata_blob, metadata_blob_size,
                                 &metadata_blocks, &metadata_count,
                                 metadata_error, sizeof(metadata_error))) {
        kmp_set_error(out_error, "%s",
                      metadata_error[0] != '\0' ? metadata_error : "invalid metadata blob");
        return NULL;
    }

    FLAC__StreamEncoder* encoder = FLAC__stream_encoder_new();
    if (encoder == NULL) {
        kmp_free_metadata_blocks(metadata_blocks, metadata_count);
        kmp_set_error(out_error, "FLAC__stream_encoder_new() failed");
        return NULL;
    }

    KmpEncodeContext context;
    memset(&context, 0, sizeof(context));

    int ok = 1;
    const char* failure = "failed to configure FLAC encoder";
    int32_t compression_level =
        opt[FLAC_KMP_OPT_COMPRESSION_LEVEL] >= 0 ? opt[FLAC_KMP_OPT_COMPRESSION_LEVEL] : 5;

    if (!FLAC__stream_encoder_set_channels(encoder, channels)) {
        failure = "invalid channel count";
        ok = 0;
    }
    if (ok && !FLAC__stream_encoder_set_bits_per_sample(encoder, bits_per_sample)) {
        failure = "invalid bits per sample";
        ok = 0;
    }
    if (ok && !FLAC__stream_encoder_set_sample_rate(encoder, sample_rate)) {
        failure = "invalid sample rate";
        ok = 0;
    }
    if (ok && !FLAC__stream_encoder_set_compression_level(encoder,
                                                          (uint32_t)compression_level)) {
        failure = "invalid compression level (expected 0..8)";
        ok = 0;
    }
    if (ok) {
        ok = kmp_apply_option_bool(encoder, opt[FLAC_KMP_OPT_VERIFY],
                                   FLAC__stream_encoder_set_verify) &&
             kmp_apply_option_bool(encoder, opt[FLAC_KMP_OPT_STREAMABLE_SUBSET],
                                   FLAC__stream_encoder_set_streamable_subset) &&
             kmp_apply_option_bool(encoder, opt[FLAC_KMP_OPT_DO_MID_SIDE_STEREO],
                                   FLAC__stream_encoder_set_do_mid_side_stereo) &&
             kmp_apply_option_bool(encoder, opt[FLAC_KMP_OPT_LOOSE_MID_SIDE_STEREO],
                                   FLAC__stream_encoder_set_loose_mid_side_stereo) &&
             kmp_apply_option_bool(encoder, opt[FLAC_KMP_OPT_DO_QLP_COEFF_PREC_SEARCH],
                                   FLAC__stream_encoder_set_do_qlp_coeff_prec_search) &&
             kmp_apply_option_bool(encoder, opt[FLAC_KMP_OPT_DO_ESCAPE_CODING],
                                   FLAC__stream_encoder_set_do_escape_coding) &&
             kmp_apply_option_bool(encoder, opt[FLAC_KMP_OPT_DO_EXHAUSTIVE_MODEL_SEARCH],
                                   FLAC__stream_encoder_set_do_exhaustive_model_search) &&
             kmp_apply_option_bool(encoder, opt[FLAC_KMP_OPT_LIMIT_MIN_BITRATE],
                                   FLAC__stream_encoder_set_limit_min_bitrate);
        if (!ok) failure = "failed to apply a boolean encoder option";
    }
    if (ok && opt[FLAC_KMP_OPT_BLOCKSIZE] >= 0 &&
        !FLAC__stream_encoder_set_blocksize(encoder, (uint32_t)opt[FLAC_KMP_OPT_BLOCKSIZE])) {
        failure = "invalid blocksize";
        ok = 0;
    }
    if (ok && opt[FLAC_KMP_OPT_MAX_LPC_ORDER] >= 0 &&
        !FLAC__stream_encoder_set_max_lpc_order(
            encoder, (uint32_t)opt[FLAC_KMP_OPT_MAX_LPC_ORDER])) {
        failure = "invalid max LPC order";
        ok = 0;
    }
    if (ok && opt[FLAC_KMP_OPT_QLP_COEFF_PRECISION] >= 0 &&
        !FLAC__stream_encoder_set_qlp_coeff_precision(
            encoder, (uint32_t)opt[FLAC_KMP_OPT_QLP_COEFF_PRECISION])) {
        failure = "invalid QLP coefficient precision";
        ok = 0;
    }
    if (ok && opt[FLAC_KMP_OPT_MIN_RESIDUAL_PARTITION_ORDER] >= 0 &&
        !FLAC__stream_encoder_set_min_residual_partition_order(
            encoder, (uint32_t)opt[FLAC_KMP_OPT_MIN_RESIDUAL_PARTITION_ORDER])) {
        failure = "invalid minimum residual partition order";
        ok = 0;
    }
    if (ok && opt[FLAC_KMP_OPT_MAX_RESIDUAL_PARTITION_ORDER] >= 0 &&
        !FLAC__stream_encoder_set_max_residual_partition_order(
            encoder, (uint32_t)opt[FLAC_KMP_OPT_MAX_RESIDUAL_PARTITION_ORDER])) {
        failure = "invalid maximum residual partition order";
        ok = 0;
    }
    if (ok && opt[FLAC_KMP_OPT_RICE_PARAMETER_SEARCH_DIST] >= 0 &&
        !FLAC__stream_encoder_set_rice_parameter_search_dist(
            encoder, (uint32_t)opt[FLAC_KMP_OPT_RICE_PARAMETER_SEARCH_DIST])) {
        failure = "invalid Rice parameter search distance";
        ok = 0;
    }
    if (ok && opt[FLAC_KMP_OPT_NUM_THREADS] >= 0) {
        uint32_t thread_status = FLAC__stream_encoder_set_num_threads(
            encoder, (uint32_t)opt[FLAC_KMP_OPT_NUM_THREADS]);
        if (thread_status != FLAC__STREAM_ENCODER_SET_NUM_THREADS_OK) {
            failure = "numThreads is not supported by this build (or exceeds the thread limit)";
            ok = 0;
        }
    }
    if (ok && apodization != NULL && apodization[0] != '\0' &&
        !FLAC__stream_encoder_set_apodization(encoder, apodization)) {
        failure = "invalid apodization specification";
        ok = 0;
    }
    if (ok) {
        uint64_t frames = (uint64_t)(sample_count / channels);
        if (!FLAC__stream_encoder_set_total_samples_estimate(encoder, frames)) {
            failure = "failed to set total samples estimate";
            ok = 0;
        }
    }
    if (ok && use_ogg) {
        long serial = 0;
        if (opt[FLAC_KMP_OPT_OGG_SERIAL_NUMBER] >= 0) {
            serial = (long)(uint32_t)opt[FLAC_KMP_OPT_OGG_SERIAL_NUMBER];
        }
        if (!FLAC__stream_encoder_set_ogg_serial_number(encoder, serial)) {
            failure = "failed to set Ogg serial number";
            ok = 0;
        }
    }
    if (ok && metadata_count > 0) {
        if (!FLAC__stream_encoder_set_metadata(encoder, metadata_blocks, metadata_count)) {
            failure = "invalid metadata";
            ok = 0;
        }
    }

    FLAC__StreamEncoderInitStatus init_status = FLAC__STREAM_ENCODER_INIT_STATUS_OK;
    if (ok) {
        init_status = use_ogg
            ? FLAC__stream_encoder_init_ogg_stream(
                  encoder,
                  kmp_encoder_read,
                  kmp_encoder_write,
                  kmp_encoder_seek,
                  kmp_encoder_tell,
                  NULL,
                  &context)
            : FLAC__stream_encoder_init_stream(
                  encoder,
                  kmp_encoder_write,
                  kmp_encoder_seek,
                  kmp_encoder_tell,
                  NULL,
                  &context);
        if (init_status != FLAC__STREAM_ENCODER_INIT_STATUS_OK) {
            failure = FLAC__StreamEncoderInitStatusString[init_status];
            ok = 0;
        }
    }
    if (ok) {
        FLAC__bool processed = FLAC__stream_encoder_process_interleaved(
            encoder, samples, (uint32_t)(sample_count / channels));
        if (!processed) {
            failure = FLAC__stream_encoder_get_resolved_state_string(encoder);
            ok = 0;
        }
    }
    if (ok) {
        if (!FLAC__stream_encoder_finish(encoder)) {
            failure = FLAC__stream_encoder_get_resolved_state_string(encoder);
            ok = 0;
        }
    } else {
        (void)FLAC__stream_encoder_finish(encoder);
    }
    (void)FLAC__stream_encoder_delete(encoder);
    kmp_free_metadata_blocks(metadata_blocks, metadata_count);

    if (!ok || context.failed) {
        kmp_set_error(out_error, "%s",
                      context.error[0] != '\0' ? context.error : failure);
        free(context.output.data);
        return NULL;
    }
    if (context.output.data == NULL || context.output.size == 0) {
        kmp_set_error(out_error, "FLAC encoder produced no output");
        free(context.output.data);
        return NULL;
    }
    if (out_size != NULL) *out_size = (uint64_t)context.output.size;
    return context.output.data;
}

void flac_kmp_free(void* ptr) {
    free(ptr);
}
