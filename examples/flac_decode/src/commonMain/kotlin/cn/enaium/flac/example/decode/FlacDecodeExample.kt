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

package cn.enaium.flac.example.decode

import cn.enaium.flac.Flac
import cn.enaium.flac.FlacContainer
import cn.enaium.flac.FlacEncoderOptions
import cn.enaium.flac.FlacMetadata

// 512-frame stereo 16-bit 44.1 kHz native FLAC file with a SEEKTABLE and a
// "TITLE=Fixture" Vorbis comment, generated with libFLAC 1.5.0 (--no-padding).
private const val FIXTURE_HEX =
    "664c614300000022100010000000ce0000ce0ac442f0000002004d045dcfd31e76eea0fd929687233da0030000120000" +
        "0000000000000000000000000000020084000039200000007265666572656e6365206c6962464c414320312e352e3020" +
        "3230323530323131010000000d0000005449544c453d46697874757265fff8991800e6151f80f81143fff0ffff0ffff0" +
        "ffff0ffff0ffff0ffff0ffff0ffff0ffff0ffff0ffff0ffff0ffff0ffff0ffff50001f80004104104104104104104104" +
        "01fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe2a7f01f81143fff0ffff" +
        "0ffff0ffff0ffff0ffff0ffff0ffff0ffff0ffff0ffff0ffff0ffff0ffff0ffff0ffff50001f80004104104104104104" +
        "10410401fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffe1fffecf5c"

private fun hexToBytes(hex: String): ByteArray {
    require(hex.length % 2 == 0) { "hex string must have an even length" }
    return ByteArray(hex.length / 2) { index ->
        val high = hex[index * 2].digitToInt(16)
        val low = hex[index * 2 + 1].digitToInt(16)
        ((high shl 4) or low).toByte()
    }
}

fun runDecodeExample(): String = buildString {
    appendLine("flac-kmp decode example (libFLAC ${Flac.version()}, ogg support=${Flac.supportsOgg})")

    val fixture = hexToBytes(FIXTURE_HEX)
    check(Flac.detectContainer(fixture) == FlacContainer.NATIVE)
    check(Flac.detectContainer(fixture) == Flac.defaultContainer(fixture))

    val blocks = requireNotNull(Flac.readMetadata(fixture)) { "readMetadata failed" }
    appendLine("metadata blocks: ${blocks.joinToString { it::class.simpleName ?: "Unknown" }}")

    val info = requireNotNull(Flac.streamInfo(fixture)) { "STREAMINFO missing" }
    appendLine(
        "streaminfo: ${info.channels} channels, ${info.bitsPerSample}-bit, " +
            "${info.sampleRate} Hz, ${info.totalSamples} samples, " +
            "block ${info.minBlockSize}..${info.maxBlockSize}, md5=${info.md5Hex}",
    )
    check(info.channels == 2)
    check(info.bitsPerSample == 16)
    check(info.sampleRate == 44_100)
    check(info.totalSamples == 512L)
    check(info.minBlockSize == 4096 && info.maxBlockSize == 4096)
    check(info.md5Hex == "4d045dcfd31e76eea0fd929687233da0")

    val comments = blocks.filterIsInstance<FlacMetadata.VorbisComment>().single()
    appendLine(
        "vorbis comment: vendor='${comments.vendor}', TITLE=${comments.values("title")}",
    )
    check(comments.values("title") == listOf("Fixture"))
    check(comments.comments.any { it == "TITLE=Fixture" })

    val seekTable = blocks.filterIsInstance<FlacMetadata.SeekTable>().single()
    appendLine("seektable: ${seekTable.points}")
    check(seekTable.points.size == 1)
    check(seekTable.points.single().sampleNumber == 0L)
    check(seekTable.points.single().streamOffset == 0L)
    check(seekTable.points.single().frameSamples == 512)

    val decoded = requireNotNull(Flac.decode(fixture)) { "decode failed" }
    appendLine(
        "decoded: ${decoded.frames} frames, ${decoded.channels} channels, " +
            "${decoded.sampleRate} Hz, ${decoded.durationSeconds}s",
    )
    check(decoded.frames == 512)
    check(decoded.totalSamples == 512L)
    check(decoded.metadata == blocks)
    for (frame in 0 until decoded.frames) {
        val expectedLeft = ((frame * 16) % 4096) - 2048
        val expectedRight = ((frame * 8) % 2048) - 1024
        check(decoded[0, frame] == expectedLeft) { "left mismatch at frame $frame" }
        check(decoded[1, frame] == expectedRight) { "right mismatch at frame $frame" }
    }
    check(decoded.channel(0).contentEquals(IntArray(512) { frame -> ((frame * 16) % 4096) - 2048 }))
    appendLine(
        "pcm verified: first=(${decoded[0, 0]}, ${decoded[1, 0]}), " +
            "last=(${decoded[0, 511]}, ${decoded[1, 511]})",
    )

    // Invalid and truncated streams are rejected instead of returning partial audio.
    check(Flac.decode(fixture.copyOf(fixture.size / 2)) == null)
    check(Flac.decode(byteArrayOf(1, 2, 3, 4)) == null)
    check(Flac.readMetadata(byteArrayOf(1, 2, 3, 4)) == null)
    check(Flac.decode(ByteArray(0)) == null)
    appendLine("invalid input handling: ok")

    // Re-encode the decoded PCM as Ogg FLAC and decode it through the default
    // container auto-detection.
    val ogg = requireNotNull(
        Flac.encode(
            decoded.toPcm(),
            FlacEncoderOptions(container = FlacContainer.OGG, verify = true, oggSerialNumber = 77),
            listOf(FlacMetadata.VorbisComment("flac-kmp-example", listOf("TITLE=Fixture as Ogg"))),
        ),
    ) { "Ogg encode failed" }
    check(Flac.detectContainer(ogg) == FlacContainer.OGG)
    val oggDecoded = requireNotNull(Flac.decode(ogg)) { "Ogg decode failed" }
    check(oggDecoded.samples.contentEquals(decoded.samples))
    check(oggDecoded.metadata.filterIsInstance<FlacMetadata.VorbisComment>().single().values("title") == listOf("Fixture as Ogg"))
    appendLine("ogg roundtrip: ${ogg.size} bytes, ${oggDecoded.frames} frames")

    appendLine("decode example OK")
}
