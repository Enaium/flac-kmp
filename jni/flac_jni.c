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
 * JNI bridge for the JVM / Android-JVM targets. Every function maps 1:1 to an
 * `external fun` on the Kotlin `cn.enaium.flac.Jni` object and forwards to the
 * flat C bridge (bridge/flac_kmp_bridge.h).
 */

#include <jni.h>
#include <limits.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "flac_kmp_bridge.h"

_Static_assert(sizeof(jint) == sizeof(int32_t), "jint must be 32-bit");

#define FLAC_JNI_FUNC(ret) JNIEXPORT ret JNICALL
#define FLAC_JNI_NAME(name) Java_cn_enaium_flac_Jni_##name

/* ========================================================================= */
/* Marshaling helpers                                                        */
/* ========================================================================= */

static jbyteArray jni_new_bytes(JNIEnv* env, const uint8_t* data, size_t length) {
    if (length > INT32_MAX) return NULL;
    jbyteArray array = (*env)->NewByteArray(env, (jsize)length);
    if (array == NULL) return NULL;
    if (length > 0) {
        (*env)->SetByteArrayRegion(env, array, 0, (jsize)length,
                                   (const jbyte*)data);
    }
    return array;
}

/* Copies a Java byte[] into a malloc'd buffer (NULL for an empty array). */
static int jni_read_bytes(JNIEnv* env, jbyteArray array, uint8_t** out, size_t* out_length) {
    *out = NULL;
    *out_length = 0;
    if (array == NULL) return 1;
    jsize length = (*env)->GetArrayLength(env, array);
    if (length < 0) return 0;
    if (length == 0) return 1;
    uint8_t* buffer = (uint8_t*)malloc((size_t)length);
    if (buffer == NULL) return 0;
    (*env)->GetByteArrayRegion(env, array, 0, length, (jbyte*)buffer);
    if ((*env)->ExceptionCheck(env)) {
        free(buffer);
        return 0;
    }
    *out = buffer;
    *out_length = (size_t)length;
    return 1;
}

/* Copies a Java int[] into a malloc'd buffer (NULL for an empty array). */
static int jni_read_ints(JNIEnv* env, jintArray array, jint** out, size_t* out_length) {
    *out = NULL;
    *out_length = 0;
    if (array == NULL) return 1;
    jsize length = (*env)->GetArrayLength(env, array);
    if (length < 0) return 0;
    if (length == 0) return 1;
    jint* buffer = (jint*)malloc((size_t)length * sizeof(jint));
    if (buffer == NULL) return 0;
    (*env)->GetIntArrayRegion(env, array, 0, length, buffer);
    if ((*env)->ExceptionCheck(env)) {
        free(buffer);
        return 0;
    }
    *out = buffer;
    *out_length = (size_t)length;
    return 1;
}

/* ========================================================================= */
/* Version / format helpers                                                  */
/* ========================================================================= */

FLAC_JNI_FUNC(jstring)
FLAC_JNI_NAME(version)(JNIEnv* env, jclass cls) {
    (void)cls;
    return (*env)->NewStringUTF(env, flac_kmp_version());
}

FLAC_JNI_FUNC(jboolean)
FLAC_JNI_NAME(supportsOgg)(JNIEnv* env, jclass cls) {
    (void)env;
    (void)cls;
    return flac_kmp_supports_ogg() ? JNI_TRUE : JNI_FALSE;
}

FLAC_JNI_FUNC(jboolean)
FLAC_JNI_NAME(formatSampleRateIsValid)(JNIEnv* env, jclass cls, jint sample_rate) {
    (void)env;
    (void)cls;
    return flac_kmp_format_sample_rate_is_valid((uint32_t)sample_rate)
               ? JNI_TRUE
               : JNI_FALSE;
}

FLAC_JNI_FUNC(jboolean)
FLAC_JNI_NAME(formatBlocksizeIsSubset)(JNIEnv* env, jclass cls, jint blocksize,
                                       jint sample_rate) {
    (void)env;
    (void)cls;
    return flac_kmp_format_blocksize_is_subset((uint32_t)blocksize,
                                               (uint32_t)sample_rate)
               ? JNI_TRUE
               : JNI_FALSE;
}

FLAC_JNI_FUNC(jboolean)
FLAC_JNI_NAME(formatSampleRateIsSubset)(JNIEnv* env, jclass cls, jint sample_rate) {
    (void)env;
    (void)cls;
    return flac_kmp_format_sample_rate_is_subset((uint32_t)sample_rate)
               ? JNI_TRUE
               : JNI_FALSE;
}

FLAC_JNI_FUNC(jboolean)
FLAC_JNI_NAME(formatVorbisCommentEntryIsLegal)(JNIEnv* env, jclass cls,
                                               jbyteArray entry) {
    (void)cls;
    uint8_t* bytes = NULL;
    size_t length = 0;
    if (!jni_read_bytes(env, entry, &bytes, &length)) return JNI_FALSE;
    jboolean result = JNI_FALSE;
    if (bytes != NULL && length <= UINT32_MAX) {
        result = flac_kmp_format_vorbiscomment_entry_is_legal(
                     bytes, (uint32_t)length)
                     ? JNI_TRUE
                     : JNI_FALSE;
    }
    free(bytes);
    return result;
}

/* ========================================================================= */
/* Decode / metadata reading                                                 */
/* ========================================================================= */

FLAC_JNI_FUNC(jbyteArray)
FLAC_JNI_NAME(readMetadata)(JNIEnv* env, jclass cls, jbyteArray data,
                            jboolean use_ogg) {
    (void)cls;
    uint8_t* bytes = NULL;
    size_t length = 0;
    if (!jni_read_bytes(env, data, &bytes, &length)) return NULL;

    uint64_t metadata_size = 0;
    char* error = NULL;
    uint8_t* metadata = flac_kmp_read_metadata(
        bytes, length, use_ogg == JNI_TRUE ? 1 : 0, &metadata_size, &error);
    free(bytes);
    flac_kmp_free(error);
    if (metadata == NULL || metadata_size > (uint64_t)INT32_MAX) {
        flac_kmp_free(metadata);
        return NULL;
    }
    jbyteArray result = jni_new_bytes(env, metadata, (size_t)metadata_size);
    flac_kmp_free(metadata);
    return result;
}

FLAC_JNI_FUNC(jlong)
FLAC_JNI_NAME(decode)(JNIEnv* env, jclass cls, jbyteArray data,
                      jboolean use_ogg) {
    (void)cls;
    uint8_t* bytes = NULL;
    size_t length = 0;
    if (!jni_read_bytes(env, data, &bytes, &length)) return 0L;

    char* error = NULL;
    FlacKmpDecoded* decoded = flac_kmp_decode(
        bytes, length, use_ogg == JNI_TRUE ? 1 : 0, &error);
    free(bytes);
    flac_kmp_free(error);
    return (jlong)(intptr_t)decoded;
}

FLAC_JNI_FUNC(jboolean)
FLAC_JNI_NAME(decodedInfo)(JNIEnv* env, jclass cls, jlong handle, jintArray out) {
    (void)cls;
    const FlacKmpDecoded* decoded = (const FlacKmpDecoded*)(intptr_t)handle;
    if (decoded == NULL || out == NULL ||
        (*env)->GetArrayLength(env, out) < 3) {
        return JNI_FALSE;
    }
    const jint values[3] = {
        (jint)flac_kmp_decoded_channels(decoded),
        (jint)flac_kmp_decoded_bits_per_sample(decoded),
        (jint)flac_kmp_decoded_sample_rate(decoded),
    };
    (*env)->SetIntArrayRegion(env, out, 0, 3, values);
    return (*env)->ExceptionCheck(env) ? JNI_FALSE : JNI_TRUE;
}

FLAC_JNI_FUNC(jlong)
FLAC_JNI_NAME(decodedTotalSamples)(JNIEnv* env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    const FlacKmpDecoded* decoded = (const FlacKmpDecoded*)(intptr_t)handle;
    return (jlong)flac_kmp_decoded_total_samples(decoded);
}

FLAC_JNI_FUNC(jintArray)
FLAC_JNI_NAME(decodedSamples)(JNIEnv* env, jclass cls, jlong handle) {
    (void)cls;
    const FlacKmpDecoded* decoded = (const FlacKmpDecoded*)(intptr_t)handle;
    if (decoded == NULL) return NULL;
    size_t count = flac_kmp_decoded_sample_count(decoded);
    if (count > (size_t)INT32_MAX) return NULL;
    jintArray array = (*env)->NewIntArray(env, (jsize)count);
    if (array == NULL) return NULL;
    if (count > 0) {
        const jint* samples =
            (const jint*)flac_kmp_decoded_samples(decoded);
        (*env)->SetIntArrayRegion(env, array, 0, (jsize)count, samples);
        if ((*env)->ExceptionCheck(env)) return NULL;
    }
    return array;
}

FLAC_JNI_FUNC(jbyteArray)
FLAC_JNI_NAME(decodedMetadata)(JNIEnv* env, jclass cls, jlong handle) {
    (void)cls;
    const FlacKmpDecoded* decoded = (const FlacKmpDecoded*)(intptr_t)handle;
    if (decoded == NULL) return NULL;
    return jni_new_bytes(env, flac_kmp_decoded_metadata(decoded),
                         flac_kmp_decoded_metadata_size(decoded));
}

FLAC_JNI_FUNC(void)
FLAC_JNI_NAME(decodedDelete)(JNIEnv* env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    flac_kmp_decoded_delete((FlacKmpDecoded*)(intptr_t)handle);
}

/* ========================================================================= */
/* Encode                                                                    */
/* ========================================================================= */

FLAC_JNI_FUNC(jbyteArray)
FLAC_JNI_NAME(encode)(JNIEnv* env, jclass cls, jintArray samples,
                      jint channels, jint bits_per_sample, jint sample_rate,
                      jintArray options, jstring apodization,
                      jbyteArray metadata) {
    (void)cls;
    jbyteArray result = NULL;
    jint* sample_buffer = NULL;
    size_t sample_count = 0;
    jint* option_buffer = NULL;
    size_t option_count = 0;
    uint8_t* metadata_bytes = NULL;
    size_t metadata_size = 0;
    const char* apodization_chars = NULL;

    if (!jni_read_ints(env, samples, &sample_buffer, &sample_count)) goto done;
    if (!jni_read_ints(env, options, &option_buffer, &option_count)) goto done;
    if (option_buffer == NULL || option_count < FLAC_KMP_OPT_COUNT) goto done;
    if (!jni_read_bytes(env, metadata, &metadata_bytes, &metadata_size)) goto done;

    if (apodization != NULL) {
        apodization_chars = (*env)->GetStringUTFChars(env, apodization, NULL);
        if (apodization_chars == NULL) goto done;
    }

    uint64_t out_size = 0;
    char* error = NULL;
    uint8_t* encoded = flac_kmp_encode(
        (const int32_t*)sample_buffer, sample_count, (uint32_t)channels,
        (uint32_t)bits_per_sample, (uint32_t)sample_rate,
        (const int32_t*)option_buffer, apodization_chars,
        metadata_bytes, metadata_size, &out_size, &error);
    flac_kmp_free(error);
    if (encoded != NULL) {
        if (out_size <= (uint64_t)INT32_MAX) {
            result = jni_new_bytes(env, encoded, (size_t)out_size);
        }
        flac_kmp_free(encoded);
    }

done:
    if (apodization_chars != NULL) {
        (*env)->ReleaseStringUTFChars(env, apodization, apodization_chars);
    }
    free(sample_buffer);
    free(option_buffer);
    free(metadata_bytes);
    return result;
}
