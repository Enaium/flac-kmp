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

package cn.enaium.flac.example.encode

import cn.enaium.flac.Flac
import cn.enaium.flac.FlacContainer
import cn.enaium.flac.FlacEncoderOptions
import cn.enaium.flac.FlacMetadata
import cn.enaium.flac.FlacPcm

private const val SAMPLE_RATE = 44_100
private const val FRAMES = 11_025

private fun generatePcm(): FlacPcm {
    val left = IntArray(FRAMES) { frame -> ((frame * 97) % 2000 - 1000) * 10 }
    val right = IntArray(FRAMES) { frame -> ((frame * 53 + 300) % 2000 - 1000) * 8 }
    return FlacPcm.fromChannels(listOf(left, right), 16, SAMPLE_RATE)
}

private fun bitrateKbps(bytes: Int, seconds: Double): Int =
    if (seconds > 0.0) (bytes * 8.0 / seconds / 1000.0).toInt() else 0

fun runEncodeExample(): String = buildString {
    appendLine("flac-kmp encode example (libFLAC ${Flac.version()}, ogg support=${Flac.supportsOgg})")

    val pcm = generatePcm()
    appendLine(
        "pcm: ${pcm.frames} frames, ${pcm.channels} channels, " +
            "${pcm.bitsPerSample}-bit, ${pcm.sampleRate} Hz, ${pcm.durationSeconds}s",
    )

    val nativeComments = FlacMetadata.VorbisComment(
        vendor = "flac-kmp-example",
        comments = listOf("TITLE=Encode Example", "ARTIST=Enaium"),
    )
    val nativeOptions = FlacEncoderOptions(
        compressionLevel = 8,
        verify = true,
        blockSize = 4096,
        apodization = "tukey(0.5)",
    )
    val native = requireNotNull(Flac.encode(pcm, nativeOptions, listOf(nativeComments))) {
        "native FLAC encoding failed"
    }
    check(Flac.detectContainer(native) == FlacContainer.NATIVE)
    val nativeInfo = requireNotNull(Flac.streamInfo(native)) { "STREAMINFO missing" }
    check(nativeInfo.channels == pcm.channels)
    check(nativeInfo.bitsPerSample == pcm.bitsPerSample)
    check(nativeInfo.sampleRate == pcm.sampleRate)
    check(nativeInfo.totalSamples == pcm.frames.toLong())

    val nativeDecoded = requireNotNull(Flac.decode(native)) { "native FLAC decoding failed" }
    check(nativeDecoded.samples.contentEquals(pcm.samples)) { "native FLAC roundtrip mismatch" }
    appendLine(
        "native FLAC: ${native.size} bytes, ${bitrateKbps(native.size, pcm.durationSeconds)} kbit/s, " +
            "md5=${nativeInfo.md5Hex}, verify=$nativeDecoded.frames frames",
    )

    val oggComments = FlacMetadata.VorbisComment(
        vendor = "flac-kmp-example",
        comments = listOf("TITLE=Ogg Encode Example", "ARTIST=Enaium"),
    )
    val oggOptions = FlacEncoderOptions(
        container = FlacContainer.OGG,
        compressionLevel = 5,
        verify = true,
        oggSerialNumber = 0x12345678,
    )
    val ogg = requireNotNull(Flac.encode(pcm, oggOptions, listOf(oggComments))) {
        "Ogg FLAC encoding failed"
    }
    check(Flac.detectContainer(ogg) == FlacContainer.OGG)
    val oggDecoded = requireNotNull(Flac.decode(ogg)) { "Ogg FLAC decoding failed" }
    check(oggDecoded.samples.contentEquals(pcm.samples)) { "Ogg FLAC roundtrip mismatch" }
    appendLine(
        "Ogg FLAC: ${ogg.size} bytes, ${bitrateKbps(ogg.size, pcm.durationSeconds)} kbit/s, " +
            "decoded=${oggDecoded.frames} frames, container=${Flac.detectContainer(ogg)}",
    )

    val nativeTags = nativeDecoded.metadata
        .filterIsInstance<FlacMetadata.VorbisComment>()
        .single()
    appendLine("native tags: title=${nativeTags.values("title")}, artist=${nativeTags.values("artist")}")
    val oggTags = oggDecoded.metadata
        .filterIsInstance<FlacMetadata.VorbisComment>()
        .single()
    appendLine("ogg tags: title=${oggTags.values("title")}, artist=${oggTags.values("artist")}")

    // Compression levels trade CPU time for a smaller stream; the exact ratio
    // depends on the signal, so verify the roundtrip instead of the size.
    val fast = requireNotNull(
        Flac.encode(pcm, FlacEncoderOptions(compressionLevel = 0)),
    ) { "fast encode failed" }
    val fastDecoded = requireNotNull(Flac.decode(fast)) { "fast decode failed" }
    check(fastDecoded.samples.contentEquals(pcm.samples)) { "fast roundtrip mismatch" }
    appendLine("compression level 0: ${fast.size} bytes (level 8: ${native.size} bytes)")

    appendLine("encode example OK")
}
