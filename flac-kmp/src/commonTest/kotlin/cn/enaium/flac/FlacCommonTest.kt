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

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlacCommonTest {

    private fun wave(frames: Int, channels: Int, amplitude: Int = 12_000): IntArray {
        val samples = IntArray(frames * channels)
        for (frame in 0 until frames) {
            for (channel in 0 until channels) {
                val phase = (frame * 97 + channel * 313) % 2000
                val triangle = if (phase <= 1000) phase - 500 else 1500 - phase
                samples[frame * channels + channel] = triangle * amplitude / 500
            }
        }
        return samples
    }

    private fun roundtrip(
        pcm: FlacPcm,
        options: FlacEncoderOptions = FlacEncoderOptions(),
        metadata: List<FlacMetadata> = emptyList(),
    ): FlacDecoded {
        val encoded = assertNotNull(Flac.encode(pcm, options, metadata), "encode failed")
        assertEquals(
            options.container,
            Flac.detectContainer(encoded),
            "unexpected container magic",
        )
        assertEquals(FlacContainer.NATIVE, Flac.defaultContainer(ByteArray(0)))
        val decoded = assertNotNull(Flac.decode(encoded), "decode failed")
        assertEquals(pcm.channels, decoded.channels)
        assertEquals(pcm.bitsPerSample, decoded.bitsPerSample)
        assertEquals(pcm.sampleRate, decoded.sampleRate)
        assertEquals(pcm.frames.toLong(), decoded.totalSamples)
        assertContentEquals(pcm.samples, decoded.samples, "PCM mismatch")
        val info = assertNotNull(Flac.streamInfo(encoded))
        assertEquals(pcm.channels, info.channels)
        assertEquals(pcm.bitsPerSample, info.bitsPerSample)
        assertEquals(pcm.sampleRate, info.sampleRate)
        assertEquals(pcm.frames.toLong(), info.totalSamples)
        assertEquals(16, info.md5.size)
        assertNotNull(Flac.readMetadata(encoded))
        return decoded
    }

    @Test
    fun versionAndFormatHelpers() {
        // libFLAC reports "1.5.0" when the tag is available and
        // "git-<hash> <date>" for a tagless checkout.
        val version = Flac.version()
        assertTrue(version.isNotBlank(), "version string must not be empty")
        assertTrue(version == "1.5.0" || version.startsWith("git-"), "unexpected version: $version")
        assertTrue(Flac.supportsOgg)

        assertTrue(Flac.sampleRateIsValid(44_100))
        assertTrue(Flac.sampleRateIsValid(192_000))
        assertFalse(Flac.sampleRateIsValid(2_000_000))
        assertTrue(Flac.sampleRateIsSubset(44_100))
        assertTrue(Flac.blocksizeIsSubset(4096, 44_100))
        assertFalse(Flac.blocksizeIsSubset(8192, 44_100))

        assertTrue(Flac.isVorbisCommentEntryLegal("TITLE=Hello"))
        assertTrue(Flac.isVorbisCommentEntryLegal("ARTIST=Enaium"))
        assertFalse(Flac.isVorbisCommentEntryLegal("TITLE"))
        assertFalse(Flac.isVorbisCommentEntryLegal("bad\u0001name=value"))
    }

    @Test
    fun invalidInputsAreRejected() {
        assertNull(Flac.readMetadata(ByteArray(0)))
        assertNull(Flac.readMetadata(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)))
        assertNull(Flac.decode(ByteArray(0)))
        assertNull(Flac.decode(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)))
        assertNull(Flac.detectContainer(byteArrayOf(1, 2, 3, 4)))
        assertEquals(FlacContainer.NATIVE, Flac.defaultContainer(byteArrayOf(1, 2, 3, 4)))

        val pcm = FlacPcm(wave(256, 2), 2, 16, 44_100)
        val encoded = assertNotNull(Flac.encode(pcm))
        assertNull(Flac.decode(encoded.copyOf(encoded.size / 2)))
        val corrupted = encoded.copyOf()
        corrupted[corrupted.lastIndex] = (corrupted.last().toInt() xor 0xFF).toByte()
        assertNull(Flac.decode(corrupted))
    }

    @Test
    fun encodedBodyConstructorsValidate() {
        assertFailsWith<IllegalArgumentException> { FlacPcm(IntArray(0), 2, 16, 44_100) }
        assertFailsWith<IllegalArgumentException> { FlacPcm(IntArray(5), 2, 16, 44_100) }
        assertFailsWith<IllegalArgumentException> { FlacPcm(IntArray(4), 9, 16, 44_100) }
        assertFailsWith<IllegalArgumentException> { FlacPcm(IntArray(4), 2, 3, 44_100) }
        assertFailsWith<IllegalArgumentException> { FlacPcm(IntArray(4), 2, 16, 0) }
        assertFailsWith<IllegalArgumentException> { FlacMetadata.Application("TOOLONG", ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { FlacMetadata.Padding(-1) }
        assertFailsWith<IllegalArgumentException> { FlacMetadata.Unknown(6, ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { FlacMetadata.StreamInfo(FlacStreamInfo(0, 0, 0, 0, 0, 0, 0, 0, ByteArray(1))) }
        assertFailsWith<IllegalArgumentException> { FlacEncoderOptions(compressionLevel = 9) }
        assertFailsWith<IllegalArgumentException> { FlacEncoderOptions(compressionLevel = -1) }
        assertFailsWith<IllegalArgumentException> { FlacEncoderOptions(blockSize = -1) }
        assertFailsWith<IllegalArgumentException> { FlacEncoderOptions(maxLpcOrder = -1) }
        assertFailsWith<IllegalArgumentException> { FlacEncoderOptions(qlpCoeffPrecision = -1) }
        assertFailsWith<IllegalArgumentException> { FlacEncoderOptions(minResidualPartitionOrder = -1) }
        assertFailsWith<IllegalArgumentException> { FlacEncoderOptions(maxResidualPartitionOrder = -1) }
        assertFailsWith<IllegalArgumentException> { FlacEncoderOptions(riceParameterSearchDist = -1) }
        assertFailsWith<IllegalArgumentException> { FlacEncoderOptions(numThreads = -1) }
        assertFailsWith<IllegalArgumentException> { FlacEncoderOptions(oggSerialNumber = -1) }

        val emptyValue = FlacMetadata.VorbisComment("vendor", listOf("TITLE=", "ARTIST=Enaium"))
        assertEquals(listOf(""), emptyValue.values("title"))
        assertEquals(listOf("Enaium"), emptyValue.values("artist"))
    }

    @Test
    fun nativeFlacRoundtripDefaultOptions() {
        val pcm = FlacPcm(wave(4096, 2), 2, 16, 44_100)
        val decoded = roundtrip(pcm)
        assertEquals(4096, decoded.frames)
        assertEquals(4096.0 / 44_100, decoded.durationSeconds, 1e-9)
        assertContentEquals(pcm.channel(0), decoded.channel(0))
        assertContentEquals(pcm.channel(1), decoded.channel(1))
        assertEquals(pcm[1, 7], decoded[1, 7])
    }

    @Test
    fun monoAndMultichannelRoundtrip() {
        val mono = FlacPcm.fromChannels(listOf(wave(2048, 1)), 16, 22_050)
        assertEquals(2048, mono.frames)
        roundtrip(mono, FlacEncoderOptions(verify = true))
        assertFailsWith<IllegalArgumentException> {
            FlacPcm.fromChannels(listOf(IntArray(4), IntArray(5)), 16, 44_100)
        }

        val four = FlacPcm(wave(2048, 4), 4, 24, 48_000)
        roundtrip(four, FlacEncoderOptions(compressionLevel = 3, blockSize = 1152))

        val six = FlacPcm(wave(1024, 6, amplitude = 1_000_000), 6, 24, 96_000)
        roundtrip(six, FlacEncoderOptions(compressionLevel = 0))
    }

    @Test
    fun oggFlacRoundtrip() {
        val pcm = FlacPcm(wave(2048, 2), 2, 16, 44_100)
        val comment = FlacMetadata.VorbisComment("flac-kmp-test", listOf("TITLE=Ogg Roundtrip"))
        val decoded = roundtrip(
            pcm,
            FlacEncoderOptions(
                container = FlacContainer.OGG,
                compressionLevel = 4,
                verify = true,
                oggSerialNumber = 1234567,
            ),
            listOf(comment),
        )
        val comments = decoded.metadata.filterIsInstance<FlacMetadata.VorbisComment>()
        assertEquals(1, comments.size)
        assertTrue(comments.single().comments.any { it == "TITLE=Ogg Roundtrip" })
        assertTrue(comments.single().values("title").contains("Ogg Roundtrip"))

        // Explicit container argument still works.
        val encoded = assertNotNull(Flac.encode(pcm, FlacEncoderOptions(container = FlacContainer.OGG)))
        assertEquals(FlacContainer.OGG, Flac.detectContainer(encoded))
        assertNotNull(Flac.decode(encoded, FlacContainer.OGG))
    }

    @Test
    fun encoderOptionsRoundtrip() {
        val pcm = FlacPcm(wave(3000, 2), 2, 16, 44_100)
        val options = FlacEncoderOptions(
            compressionLevel = 8,
            verify = true,
            streamableSubset = true,
            blockSize = 1024,
            doMidSideStereo = false,
            looseMidSideStereo = false,
            maxLpcOrder = 6,
            qlpCoeffPrecision = 12,
            doQlpCoeffPrecSearch = false,
            doEscapeCoding = false,
            doExhaustiveModelSearch = true,
            minResidualPartitionOrder = 0,
            maxResidualPartitionOrder = 4,
            riceParameterSearchDist = 0,
            limitMinBitrate = false,
            apodization = "tukey(0.5)",
        )
        roundtrip(pcm, options)

        // libFLAC rejects block sizes and LPC orders outside its limits.
        assertNull(Flac.encode(pcm, FlacEncoderOptions(blockSize = 15)))
        assertNull(Flac.encode(pcm, FlacEncoderOptions(maxLpcOrder = 33)))
    }

    @Test
    fun metadataBlocksRoundtrip() {
        val pcm = FlacPcm(wave(2048, 2), 2, 16, 44_100)
        val metadata = listOf(
            FlacMetadata.VorbisComment(
                vendor = "flac-kmp-test",
                comments = listOf("TITLE=Metadata", "ARTIST=Enaium", "TRACKNUMBER=1"),
            ),
            FlacMetadata.Padding(64),
            FlacMetadata.Application("TEST", byteArrayOf(1, 2, 3, 4, 5)),
            FlacMetadata.SeekTable(
                listOf(
                    FlacSeekPoint(0, 0, 0),
                    FlacSeekPoint(1024, 0, 0),
                    FlacSeekPoint(FlacSeekPoint.PLACEHOLDER_SAMPLE_NUMBER, 0, 0),
                ),
            ),
            FlacMetadata.CueSheet(
                FlacCueSheet(
                    mediaCatalogNumber = "1234567890123",
                    leadInSamples = 0,
                    isCd = false,
                    tracks = listOf(
                        FlacCueTrack(
                            offset = 0,
                            number = 1,
                            isrc = "USRC17607839",
                            type = FlacCueTrackType.AUDIO,
                            preEmphasis = false,
                            indices = listOf(FlacCueIndex(0, 1), FlacCueIndex(1024, 2)),
                        ),
                        FlacCueTrack(offset = 2048, number = 170),
                    ),
                ),
            ),
            FlacMetadata.Picture(
                type = FlacPictureType.FRONT_COVER,
                mimeType = "image/png",
                description = "cover",
                width = 1,
                height = 1,
                depth = 24,
                colors = 0,
                data = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
            ),
        )
        val encoded = assertNotNull(Flac.encode(pcm, FlacEncoderOptions(blockSize = 1024), metadata))
        val blocks = assertNotNull(Flac.readMetadata(encoded))
        assertTrue(blocks.first() is FlacMetadata.StreamInfo)

        val comments = blocks.filterIsInstance<FlacMetadata.VorbisComment>().single()
        assertTrue(comments.vendor.contains("libFLAC"), "unexpected vendor: ${comments.vendor}")
        assertEquals(listOf("TITLE=Metadata", "ARTIST=Enaium", "TRACKNUMBER=1"), comments.comments)
        assertEquals(listOf("Metadata"), comments.values("title"))

        assertEquals(64, blocks.filterIsInstance<FlacMetadata.Padding>().single().length)
        val application = blocks.filterIsInstance<FlacMetadata.Application>().single()
        assertEquals("TEST", application.id)
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 5), application.data)

        val seekTable = blocks.filterIsInstance<FlacMetadata.SeekTable>().single()
        assertEquals(3, seekTable.points.size)
        assertEquals(0L, seekTable.points[0].sampleNumber)
        assertEquals(1024L, seekTable.points[1].sampleNumber)
        assertEquals(FlacSeekPoint.PLACEHOLDER_SAMPLE_NUMBER, seekTable.points.last().sampleNumber)
        // libFLAC fills in frame_samples for frame-aligned seek points.
        assertEquals(1024, seekTable.points[0].frameSamples)
        assertEquals(1024, seekTable.points[1].frameSamples)
        assertEquals(0, seekTable.points.last().frameSamples)

        val cueSheet = blocks.filterIsInstance<FlacMetadata.CueSheet>().single().sheet
        assertEquals("1234567890123", cueSheet.mediaCatalogNumber)
        assertEquals(2, cueSheet.tracks.size)
        assertEquals("USRC17607839", cueSheet.tracks[0].isrc)
        assertEquals(listOf(FlacCueIndex(0, 1), FlacCueIndex(1024, 2)), cueSheet.tracks[0].indices)
        assertEquals(170, cueSheet.tracks[1].number)
        assertEquals(FlacCueTrackType.AUDIO, cueSheet.tracks[0].type)

        val picture = blocks.filterIsInstance<FlacMetadata.Picture>().single()
        assertEquals(FlacPictureType.FRONT_COVER, picture.type)
        assertEquals("image/png", picture.mimeType)
        assertEquals("cover", picture.description)
        assertEquals(1, picture.width)
        assertEquals(1, picture.height)
        assertEquals(24, picture.depth)
        assertEquals(0, picture.colors)
        assertContentEquals(
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
            picture.data,
        )

        val decoded = assertNotNull(Flac.decode(encoded))
        assertEquals(blocks, decoded.metadata)
        assertContentEquals(pcm.samples, decoded.samples)

        // StreamInfo entries in the input list are ignored by the encoder.
        val withStreamInfo = metadata + listOf(FlacMetadata.StreamInfo(Flac.streamInfo(encoded)!!))
        assertNotNull(Flac.encode(pcm, FlacEncoderOptions(), withStreamInfo))

        // Unknown metadata blocks cannot be encoded.
        assertNull(Flac.encode(pcm, FlacEncoderOptions(), listOf(FlacMetadata.Unknown(7, byteArrayOf(1)))))
    }

    @Test
    fun oggMetadataRoundtrip() {
        val pcm = FlacPcm(wave(2048, 2), 2, 16, 44_100)
        val metadata = listOf(
            FlacMetadata.VorbisComment("flac-kmp-test", listOf("TITLE=Ogg Metadata")),
            FlacMetadata.Picture(
                type = FlacPictureType.FRONT_COVER,
                mimeType = "image/png",
                description = "ogg cover",
                width = 2,
                height = 2,
                depth = 24,
                colors = 0,
                data = byteArrayOf(1, 2, 3),
            ),
        )
        val encoded = assertNotNull(
            Flac.encode(
                pcm,
                FlacEncoderOptions(container = FlacContainer.OGG, oggSerialNumber = 99),
                metadata,
            ),
        )
        assertEquals(FlacContainer.OGG, Flac.detectContainer(encoded))
        val blocks = assertNotNull(Flac.readMetadata(encoded))
        val comment = blocks.filterIsInstance<FlacMetadata.VorbisComment>().single()
        assertEquals(listOf("TITLE=Ogg Metadata"), comment.comments)
        val picture = blocks.filterIsInstance<FlacMetadata.Picture>().single()
        assertEquals("ogg cover", picture.description)
        assertContentEquals(byteArrayOf(1, 2, 3), picture.data)

        // Decoding an Ogg stream as native FLAC fails.
        assertNull(Flac.decode(encoded, FlacContainer.NATIVE))
        assertNull(Flac.readMetadata(encoded, FlacContainer.NATIVE))
    }

    @Test
    fun streamInfoLookupAndContainerDefaults() {
        val pcm = FlacPcm(wave(1000, 1), 1, 16, 44_100)
        val native = assertNotNull(Flac.encode(pcm))
        val ogg = assertNotNull(Flac.encode(pcm, FlacEncoderOptions(container = FlacContainer.OGG)))
        assertTrue(native.copyOfRange(0, 4).decodeToString() == "fLaC")
        assertTrue(ogg.copyOfRange(0, 4).decodeToString() == "OggS")
        assertEquals(FlacContainer.NATIVE, Flac.detectContainer(native))
        assertEquals(FlacContainer.OGG, Flac.detectContainer(ogg))
        assertNotNull(Flac.decode(native))
        assertNotNull(Flac.decode(ogg))
        assertEquals(1000L, Flac.streamInfo(ogg)?.totalSamples)
    }
}
