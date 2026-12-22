# flac-kmp

[![License](https://img.shields.io/github/license/Enaium/flac-kmp)](LICENSE)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Platforms](https://img.shields.io/badge/platform-JVM%20%7C%20Native%20%7C%20Wasm%20%7C%20Android-6A4C93)]()

Kotlin Multiplatform bindings for [FLAC](https://github.com/xiph/flac) (libFLAC
1.5.0 with Ogg FLAC support via libogg 1.3.6). One common API
(`cn.enaium.flac`) for JVM, Kotlin/Native, Android and wasmJs.

- **In-memory API** — encode and decode native FLAC and Ogg FLAC buffers, read
  every metadata block, and write Vorbis comments, pictures, seek tables,
  cue sheets, application blocks and padding. No filesystem calls are required.
- **Self-contained** — libFLAC and libogg are built from the pinned upstream
  sources and shipped inside the artifacts. Nothing extra to install or link.
- **Native** — the merged libFLAC + libogg static archive is embedded in the
  published klibs, so a consumer binary has no dynamic FLAC dependency.
- **JVM / Android** — per-OS/arch `flac-kmp-jni-jvm-*` artifacts (or the
  `flac-kmp-android-jvm` AAR on Android) carry `libflac_jni`;
  `NativeLoader` extracts and loads it from the classpath automatically.
- **Version scheme** — `<binding version>-fixed.<FLAC release>`, e.g.
  `1.0.0-fixed.1.5.0`.
- **Verification** — decoding performs libFLAC's MD5 stream check and rejects
  truncated streams with a frame-count mismatch.

## Supported platforms

| Platform | Targets |
|---|---|
| JVM | `jvm` (Linux x86_64/arm64, macOS x86_64/arm64, Windows x86_64) |
| Android (JVM) | `android` (SDK 36 / minSdk 24; `flac-kmp-android` + `flac-kmp-android-jvm` AARs) |
| Android (native) | `androidNativeArm64`, `androidNativeArm32`, `androidNativeX64`, `androidNativeX86` |
| macOS | `macosArm64`, `macosX64` |
| iOS | `iosArm64`, `iosX64`, `iosSimulatorArm64` |
| tvOS | `tvosArm64`, `tvosX64`, `tvosSimulatorArm64` |
| watchOS | `watchosArm32`, `watchosArm64`, `watchosDeviceArm64`, `watchosSimulatorArm64`, `watchosX64` |
| Linux | `linuxX64`, `linuxArm64` |
| Windows | `mingwX64` |
| Web | `wasmJs` |

## Install

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("cn.enaium.flac:flac-kmp:1.0.0-fixed.1.5.0")
        }
    }
}
```

The JVM variant resolves its `flac-kmp-jni-jvm-{os}-{arch}` runtime dependency
transitively; the Android variant brings the Kotlin bindings and the per-ABI
`libflac_jni.so`; native klibs carry the libFLAC/libogg static archive and its
linker flags, so the final binary needs no extra link options. Keep your Kotlin
version in sync with the published klibs (built with Kotlin 2.4.21) — a
different Kotlin/Native version fails at the first FLAC call with
`IrLinkageError`.

For wasmJs also add the npm package that carries the Emscripten module and JS
glue:

```bash
npm install @enaium/flac-kmp
```

## Quick start

### Encode and decode

```kotlin
import cn.enaium.flac.*

// Interleaved signed PCM: [left0, right0, left1, right1, ...].
val samples = IntArray(44_100 * 2) { index ->
    val frame = index / 2
    val channel = index % 2
    val tone = (frame + channel * 50) * 37 % 2000 - 1000
    tone * 10
}
val pcm = FlacPcm(samples, channels = 2, bitsPerSample = 16, sampleRate = 44_100)

val comments = FlacMetadata.VorbisComment(
    vendor = "my-app",
    comments = listOf("TITLE=Example", "ARTIST=Enaium"),
)
val encoded = Flac.encode(
    pcm,
    FlacEncoderOptions(compressionLevel = 8, verify = true),
    metadata = listOf(comments),
) ?: error("FLAC encoding failed")

val decoded = Flac.decode(encoded) ?: error("FLAC decoding failed")
println("${decoded.frames} frames, ${decoded.channels} ch, ${decoded.bitsPerSample}-bit")
println("samples match: ${decoded.samples.contentEquals(samples)}")
println("title: ${decoded.metadata.filterIsInstance<FlacMetadata.VorbisComment>().single().values("title")}")
```

`FlacPcm.fromChannels(listOf(left, right), bitsPerSample = 16, sampleRate = 44_100)`
builds a `FlacPcm` from per-channel arrays. `FlacDecoded` exposes `samples`
(interleaved), `channel(index)`, `frames`, `durationSeconds`, `streamInfo` and
`metadata`.

### Ogg FLAC

```kotlin
val ogg = Flac.encode(
    pcm,
    FlacEncoderOptions(
        container = FlacContainer.OGG,
        compressionLevel = 5,
        verify = true,
        oggSerialNumber = 0x12345678,
    ),
    metadata = listOf(FlacMetadata.VorbisComment("my-app", listOf("TITLE=Ogg Example"))),
) ?: error("Ogg FLAC encoding failed")

check(Flac.detectContainer(ogg) == FlacContainer.OGG)

// Flac.decode auto-detects native FLAC ("fLaC") and Ogg FLAC ("OggS");
// passing the container explicitly is also supported.
val decodedOgg = Flac.decode(ogg, FlacContainer.OGG) ?: error("Ogg FLAC decoding failed")
```

### Metadata

`Flac.readMetadata(data)` reads every metadata block without decoding audio;
`Flac.streamInfo(data)` reads only the STREAMINFO block. `Flac.encode`
accepts the same `List<FlacMetadata>` (`STREAMINFO` entries are ignored
because the encoder generates them):

- `FlacMetadata.StreamInfo(FlacStreamInfo(...))`
- `FlacMetadata.Padding(length)`
- `FlacMetadata.Application(id, data)` — 4-character application ID
- `FlacMetadata.SeekTable(points)` — `FlacSeekPoint(sampleNumber, streamOffset, frameSamples)`
- `FlacMetadata.VorbisComment(vendor, comments)` — `NAME=value` entries; `values("title")` matches names case-insensitively
- `FlacMetadata.CueSheet(FlacCueSheet(catalogNumber, leadInSamples, isCd, tracks))`
- `FlacMetadata.Picture(type, mimeType, description, width, height, depth, colors, data)`
- `FlacMetadata.Unknown(typeCode, data)` — decoded when present in a stream; not accepted when encoding

`FlacMetadata.Picture` and `FlacMetadata.CueSheet` metadata are passed through
libFLAC's legality checks, so invalid pictures, cue sheets, seek tables or
comments make `Flac.encode` return `null`. libFLAC always writes its own
Vorbis vendor string and may fill in frame offsets/sample counts in a seek
table while encoding.

```kotlin
val blocks = Flac.readMetadata(encoded) ?: error("invalid FLAC data")
val info = Flac.streamInfo(encoded) ?: error("STREAMINFO missing")
println("${info.sampleRate} Hz, ${info.channels} ch, ${info.bitsPerSample}-bit, ${info.durationSeconds}s, md5=${info.md5Hex}")

val edited = blocks.map { block ->
    if (block is FlacMetadata.VorbisComment) {
        block.copy(comments = block.comments + "ALBUM=Edited")
    } else {
        block
    }
}
val reencoded = Flac.encode(decoded.toPcm(), metadata = edited)
```

### Encoder options

`FlacEncoderOptions` mirrors libFLAC's encoder settings. `compressionLevel`
(0..8) is applied first; every nullable field overrides the value selected by
that level, and `null` leaves it untouched:

| Field | Meaning |
|---|---|
| `container` | `FlacContainer.NATIVE` or `FlacContainer.OGG` |
| `compressionLevel` | libFLAC preset, 0 (fastest) to 8 |
| `verify` | decode each frame internally and compare |
| `streamableSubset` | restrict output to the FLAC streamable subset |
| `blockSize` | frame block size in samples (`null` = level default) |
| `doMidSideStereo`, `looseMidSideStereo` | mid-side stereo evaluation |
| `maxLpcOrder`, `qlpCoeffPrecision` | LPC model limits |
| `doQlpCoeffPrecSearch`, `doEscapeCoding`, `doExhaustiveModelSearch` | model search switches |
| `minResidualPartitionOrder`, `maxResidualPartitionOrder` | Rice partition bounds |
| `riceParameterSearchDist` | Rice parameter search distance |
| `numThreads` | encoder worker threads (0..128, 0 behaves like 1; requires a threaded build) |
| `limitMinBitrate` | avoid tiny constant frames in streamed output |
| `oggSerialNumber` | non-negative 32-bit Ogg stream serial number (Ogg container only) |
| `apodization` | libFLAC apodization specification, e.g. `"tukey(0.5)"` |

Invalid combinations (for example `blockSize = 15` or `maxLpcOrder = 33`)
make `Flac.encode` return `null`. Unknown apodization tokens are ignored by
libFLAC, as in libFLAC itself.

`Flac` also exposes the format helpers `sampleRateIsValid`,
`blocksizeIsSubset`, `sampleRateIsSubset` and `isVorbisCommentEntryLegal`.

## Web (wasmJs)

Add the npm package and initialize libFLAC before importing the Kotlin/Wasm
module:

```bash
npm install @enaium/flac-kmp
```

```html
<script type="module">
    import { initFlacKmp } from '@enaium/flac-kmp';
    await initFlacKmp();          // instantiate the Emscripten FLAC module
    await import('./index.mjs');  // your Kotlin/Wasm module; main() auto-runs
</script>
```

Bundlers resolve the bare specifier; a plain static page can use an import map.
`examples/flac_decode` is a complete runnable wasmJs app.

## Platform notes

- **JVM** — the matching native library is extracted to a temp directory on
  first use; no `-Djava.library.path` setup is needed. If no bundled binary
  matches the host, the bindings fall back to
  `System.loadLibrary("flac_jni")`.
- **Android (JVM)** — the Android JVM target shares the JVM implementation;
  the `flac-kmp-android-jvm` AAR ships `libflac_jni.so` for `arm64-v8a`,
  `armeabi-v7a`, `x86_64` and `x86`, loaded via `System.loadLibrary`.
- **Android (native)** — links the embedded static libFLAC/libogg directly;
  minSdk 24 matches the `fseeko`/`ftello` APIs used by libFLAC.
- **Apple / Linux / Windows native** — the static archive is linked into the
  consumer binary; no dynamic FLAC library is required. Linux builds enable
  libFLAC's pthread-based multi-threading.
- **wasmJs** — libFLAC is compiled with Emscripten without threading support;
  setting `numThreads` explicitly (even to 1) makes `Flac.encode` return
  `null`; leave it `null` to use the encoder's single-threaded default.
  The wasm module is instantiated asynchronously by `initFlacKmp()`.
- **Ogg** — both native FLAC and Ogg FLAC are supported on every platform; Ogg
  encoding uses `FlacContainer.OGG` and an optional `oggSerialNumber`.

## Examples

The `examples/` directory contains standalone Kotlin Multiplatform modules that
serve as API references and each declares every supported platform target:

- `examples/flac_encode` — interleaved PCM generation, native FLAC encoding
  (compression level, verification, block size, apodization), Vorbis comments,
  Ogg FLAC encoding, size/bitrate comparison and roundtrip checks.
- `examples/flac_decode` — decoding an embedded real FLAC fixture, metadata and
  STREAMINFO inspection, sample verification, invalid/truncated input handling,
  container auto-detection and Ogg roundtrip.
- `examples/flac_metadata` — writing and reading every supported metadata
  block, editing comments/padding/seek tables and re-encoding, Ogg metadata
  roundtrip and unknown-block encode rejection.

Each example also has an `android-jvm-app` Android application module.

## License

MIT. The bundled libFLAC and libogg submodules are licensed under their
upstream licenses (libFLAC: BSD-3-Clause; libogg: BSD-3-Clause).
