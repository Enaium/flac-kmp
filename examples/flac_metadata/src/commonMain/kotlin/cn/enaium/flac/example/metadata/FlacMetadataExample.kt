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

package cn.enaium.flac.example.metadata

import cn.enaium.flac.Flac
import cn.enaium.flac.FlacContainer
import cn.enaium.flac.FlacCueIndex
import cn.enaium.flac.FlacCueSheet
import cn.enaium.flac.FlacCueTrack
import cn.enaium.flac.FlacCueTrackType
import cn.enaium.flac.FlacEncoderOptions
import cn.enaium.flac.FlacMetadata
import cn.enaium.flac.FlacMetadata.Application
import cn.enaium.flac.FlacMetadata.CueSheet
import cn.enaium.flac.FlacMetadata.Padding
import cn.enaium.flac.FlacMetadata.Picture
import cn.enaium.flac.FlacMetadata.SeekTable
import cn.enaium.flac.FlacMetadata.StreamInfo
import cn.enaium.flac.FlacMetadata.VorbisComment
import cn.enaium.flac.FlacMetadata.Unknown
import cn.enaium.flac.FlacPcm
import cn.enaium.flac.FlacPictureType
import cn.enaium.flac.FlacSeekPoint

private const val SAMPLE_RATE = 44_100
private const val FRAMES = 2048

private fun generatePcm(): FlacPcm {
    val left = IntArray(FRAMES) { frame -> ((frame * 181) % 4000 - 2000) * 5 }
    val right = IntArray(FRAMES) { frame -> ((frame * 127 + 500) % 4000 - 2000) * 4 }
    return FlacPcm.fromChannels(listOf(left, right), 16, SAMPLE_RATE)
}

private fun sampleMetadata(): List<FlacMetadata> = listOf(
    VorbisComment(
        vendor = "flac-kmp-metadata-example",
        comments = listOf(
            "TITLE=Metadata Example",
            "ARTIST=Enaium",
            "ALBUM=Kotlin Multiplatform",
            "TRACKNUMBER=1",
        ),
    ),
    Padding(32),
    Application("KMP1", byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)),
    SeekTable(
        listOf(
            FlacSeekPoint(sampleNumber = 0, streamOffset = 0, frameSamples = 0),
            FlacSeekPoint(sampleNumber = 1024, streamOffset = 0, frameSamples = 0),
            FlacSeekPoint(FlacSeekPoint.PLACEHOLDER_SAMPLE_NUMBER, 0, 0),
        ),
    ),
    CueSheet(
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
    Picture(
        type = FlacPictureType.FRONT_COVER,
        mimeType = "image/png",
        description = "tiny cover",
        width = 2,
        height = 2,
        depth = 24,
        colors = 0,
        data = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        ),
    ),
)

fun runMetadataExample(): String = buildString {
    appendLine("flac-kmp metadata example (libFLAC ${Flac.version()})")

    val pcm = generatePcm()
    val options = FlacEncoderOptions(compressionLevel = 6, blockSize = 1024, verify = true)
    val encoded = requireNotNull(Flac.encode(pcm, options, sampleMetadata())) {
        "encode with metadata failed"
    }
    appendLine("encoded ${encoded.size} bytes with 6 metadata blocks")

    val blocks = requireNotNull(Flac.readMetadata(encoded)) { "readMetadata failed" }
    val streamInfo = blocks.filterIsInstance<StreamInfo>().single().info
    val comments = blocks.filterIsInstance<VorbisComment>().single()
    val padding = blocks.filterIsInstance<Padding>().single()
    val application = blocks.filterIsInstance<Application>().single()
    val seekTable = blocks.filterIsInstance<SeekTable>().single()
    val cueSheet = blocks.filterIsInstance<CueSheet>().single().sheet
    val picture = blocks.filterIsInstance<Picture>().single()

    appendLine("streaminfo: ${streamInfo.sampleRate} Hz, ${streamInfo.channels} ch, ${streamInfo.bitsPerSample}-bit, ${streamInfo.totalSamples} samples")
    appendLine("vorbis: title=${comments.values("title")}, artist=${comments.values("artist")}, album=${comments.values("album")}")
    appendLine("padding: ${padding.length} bytes")
    appendLine("application: id=${application.id}, data=${application.data.joinToString { it.toString() }}")
    appendLine("seektable: ${seekTable.points.joinToString { "${it.sampleNumber}@${it.streamOffset}+${it.frameSamples}" }}")
    appendLine(
        "cuesheet: catalog=${cueSheet.mediaCatalogNumber}, tracks=" +
            cueSheet.tracks.joinToString { "${it.number}:${it.offset}:${it.isrc}:${it.indices.size}indices" },
    )
    appendLine("picture: ${picture.type} ${picture.mimeType} '${picture.description}' ${picture.width}x${picture.height} ${picture.data.size} bytes")

    check(streamInfo.sampleRate == SAMPLE_RATE && streamInfo.totalSamples == FRAMES.toLong())
    check(comments.values("title") == listOf("Metadata Example"))
    check(comments.values("artist") == listOf("Enaium"))
    check(padding.length == 32)
    check(application.id == "KMP1" && application.data.contentEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)))
    check(seekTable.points.size == 3)
    check(seekTable.points[0].sampleNumber == 0L && seekTable.points[0].frameSamples == 1024)
    check(seekTable.points[1].sampleNumber == 1024L && seekTable.points[1].frameSamples == 1024)
    check(seekTable.points[2].sampleNumber == FlacSeekPoint.PLACEHOLDER_SAMPLE_NUMBER)
    check(cueSheet.mediaCatalogNumber == "1234567890123" && cueSheet.tracks.size == 2)
    check(cueSheet.tracks[0].isrc == "USRC17607839")
    check(cueSheet.tracks[0].indices == listOf(FlacCueIndex(0, 1), FlacCueIndex(1024, 2)))
    check(cueSheet.tracks[1].number == 170)
    check(picture.type == FlacPictureType.FRONT_COVER && picture.mimeType == "image/png")
    check(picture.data.contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 0x49, 0x48, 0x44, 0x52)))

    val decoded = requireNotNull(Flac.decode(encoded)) { "decode failed" }
    check(decoded.samples.contentEquals(pcm.samples))
    check(decoded.metadata == blocks)
    appendLine("decode metadata equality: ok")

    // Edit the metadata list and re-encode the same audio.
    val edited = decoded.metadata.map { block ->
        when (block) {
            is VorbisComment -> block.copy(comments = block.comments + "ALBUMARTIST=Enaium")
            is Padding -> Padding(16)
            is SeekTable -> block.copy(points = block.points.filter { it.sampleNumber >= 0 })
            else -> block
        }
    }
    val reencoded = requireNotNull(Flac.encode(decoded.toPcm(), options, edited)) {
        "re-encode with edited metadata failed"
    }
    val editedBlocks = requireNotNull(Flac.readMetadata(reencoded))
    val editedComments = editedBlocks.filterIsInstance<VorbisComment>().single()
    check(editedComments.values("albumartist") == listOf("Enaium"))
    check(editedComments.values("title") == listOf("Metadata Example"))
    check(editedBlocks.filterIsInstance<Padding>().single().length == 16)
    appendLine("edited metadata: albumartist=${editedComments.values("albumartist")}, padding=16")

    // Ogg FLAC carries the Vorbis comment and picture blocks too.
    val oggSource = listOf(
        VorbisComment("flac-kmp-metadata-example", listOf("TITLE=Ogg Metadata Example")),
        Picture(
            type = FlacPictureType.FRONT_COVER,
            mimeType = "image/png",
            description = "ogg cover",
            width = 2,
            height = 2,
            depth = 24,
            colors = 0,
            data = byteArrayOf(1, 2, 3, 4),
        ),
    )
    val ogg = requireNotNull(
        Flac.encode(
            pcm,
            options.copy(container = FlacContainer.OGG, oggSerialNumber = 42),
            oggSource,
        ),
    ) { "Ogg metadata encode failed" }
    check(Flac.detectContainer(ogg) == FlacContainer.OGG)
    val oggBlocks = requireNotNull(Flac.readMetadata(ogg))
    check(oggBlocks.filterIsInstance<VorbisComment>().single().values("title") == listOf("Ogg Metadata Example"))
    check(oggBlocks.filterIsInstance<Picture>().single().description == "ogg cover")
    appendLine("ogg metadata: ${ogg.size} bytes, blocks=${oggBlocks.size}")

    // Unknown metadata blocks can be decoded but are rejected when encoding.
    val unknown = Unknown(7, byteArrayOf(1, 2, 3))
    check(unknown.typeCode == 7)
    check(Flac.encode(pcm, options, listOf(unknown)) == null)
    appendLine("unknown metadata encode rejection: ok")

    appendLine("metadata example OK")
}
