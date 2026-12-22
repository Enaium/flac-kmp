# AGENTS.md — project & build guide

Repository facts, build system, publishing and CI for maintainers and coding
agents. User-facing documentation lives in [README.md](README.md).

## Layout

```
flac-kmp/                 the library
  src/commonMain          public API (cn.enaium.flac), metadata blob codec
  src/commonTest          shared tests (encode/decode/metadata/format helpers)
  src/jvmMain             JNI actuals (Jni), NativeLoader, FlacEngine
  src/nativeMain          cinterop actuals over the flat C bridge
  src/nativeInterop       cinterop definition (flac.def)
  src/wasmJsMain          JS-glue actuals (WasmBridge, FlacEngine)
bridge/                   flat C bridge shared by JNI, native and wasm
  flac_kmp_bridge.h/.c    encode/decode/readMetadata/format helpers + metadata blob
native/                   CMake build of libFLAC + libogg + bridge -> libflac_kmp.a
  merge_archives.cmake    extracts libFLAC/libogg archives into one static library
jni/                      JNI bridge (C), CMakeLists.txt, per-OS/arch Gradle modules
  flac_jni.c              Java_cn_enaium_flac_Jni_<name> exports
  jvm/<classifier>/       flac-kmp-jni-jvm-{os}-{arch} projects
  android-jvm/            flac-kmp-android-jvm AAR (per-ABI libflac_jni.so)
wasm/                     flac_wasm_shim.c (int handles/sizes) + flac_kmp_glue.js
examples/                 standalone KMP example modules (all targets)
  flac_encode/            native + Ogg encoding, options, comments, roundtrips
  flac_decode/            embedded FLAC fixture, metadata, PCM verification
  flac_metadata/          all metadata blocks, edit/re-encode, Ogg metadata
  <example>/android-jvm-app  pure-JVM Android app running the example
includes/flac/            FLAC submodule (tag 1.5.0, unmodified)
includes/ogg/             libogg submodule (tag v1.3.6, unmodified)
```

Three implementations of one common API (`Flac` in commonMain delegates to
`internal expect object FlacEngine`):

- **JVM / Android JVM** — `jni/flac_jni.c` forwards to the flat C bridge and is
  compiled into `libflac_jni` per OS/arch by the `jni/jvm/*` modules
  (`flac-kmp-jni-jvm-{os}-{arch}`). `flac-kmp`'s jvmMain depends on all five at
  runtime; `NativeLoader` extracts and loads the matching binary. The
  `android-jvm` AAR packages the four Android ABIs and `NativeLoader` falls
  back to `System.loadLibrary("flac_jni")`.
- **Native** — `native/CMakeLists.txt` adds libogg, then libFLAC (FLAC sees the
  existing `Ogg::ogg` target, so Ogg FLAC is enabled), then the bridge object,
  and merges everything into `libflac_kmp.a` via `merge_archives.cmake`.
  `flac-kmp/build.gradle.kts` embeds that archive into each cinterop klib with
  `-libraryPath <build>/native/<target> -staticLibrary libflac_kmp.a`.
- **wasmJs** — libFLAC + libogg + bridge are built with Emscripten into
  `flac_wasm.js`/`flac_wasm.wasm`; `wasm/flac_wasm_shim.c` exposes
  `flac_wasm_*` wrappers with 32-bit handles/sizes; `wasm/flac_kmp_glue.js`
  marshals typed arrays/strings and installs globals for Kotlin/Wasm. The
  module + glue ship as the `@enaium/flac-kmp` npm package.

## Versioning

`<binding version>-fixed.<FLAC release>`, e.g. `1.0.0-fixed.1.5.0`, in
`build.gradle.kts`. The `includes/flac` submodule pointer is the exact upstream
tag `1.5.0` commit; `includes/ogg` is tag `v1.3.6`. The same version string is
used for Maven artifacts and the npm package. The binding version changes
independently of FLAC.

## Toolchains

| Target | Built on | Requirement |
|---|---|---|
| macOS/iOS/tvOS/watchOS | macOS | Xcode command line tools |
| linuxX64 | Linux x86_64 | C compiler, make, CMake |
| linuxArm64 | Linux aarch64, or x86_64 with `aarch64-linux-gnu-gcc` | |
| mingwX64 | Linux with `x86_64-w64-mingw32-gcc`, or macOS with Homebrew `mingw-w64` | |
| androidNative* | any host with an Android NDK | `$ANDROID_HOME/ndk/<ver>` (or `ANDROID_SDK_ROOT` / `local.properties` `sdk.dir`) |
| wasmJs runtime | any host with the Emscripten SDK | `-Pwasm.emsdk=<emsdk>` (e.g. `$HOME/emsdk`) |
| JVM/JNI | current host | CMake, C compiler, JDK 21 |
| Windows JNI | Windows x64 | CMake, MinGW (`gcc`, `mingw32-make` on PATH) |

`canBuildNativeTarget()` in `flac-kmp/build.gradle.kts` gates per-host FLAC
builds; tasks for targets that cannot be built on the current host are skipped
(bindings-only klibs are still produced by cinterop if invoked). Each CI job
publishes only the targets it can actually build with the embedded archive.

- `linuxX64` requires an x86_64 Linux host; `linuxArm64` uses the host compiler
  on aarch64 Linux or `aarch64-linux-gnu-gcc` cross-compilation on x86_64.
- `mingwX64` static archives are cross-compiled on Linux/macOS with
  `x86_64-w64-mingw32-gcc`. Windows hosts intentionally skip the native
  archive build (CMake defaults to MSVC there, whose archives are incompatible
  with Kotlin/Native's MinGW linker).
- `watchosArm32` passes `-DCMAKE_TRY_COMPILE_TARGET_TYPE=STATIC_LIBRARY` because
  newer Xcode linkers no longer link armv7k executables; only the static
  archive is needed for cinterop. The example modules still declare
  `watchosArm32()` and compile a klib for it, but do not declare an executable
  binary for that target for the same linker reason.
- Android CMake configurations pass `-DHAVE_FSEEKO=1`: minSdk is 24 (bionic
  provides `fseeko`/`ftello`), but FLAC's `check_function_exists(fseeko)`
  probe fails on 32-bit ABIs and `share/compat.h` would then `#define fseeko
  fseek`, clashing with the NDK headers.
- Android NDK version is pinned to `27.0.12077973` (matches
  `android.ndkVersion` in `gradle.properties` and CI installs).

## Build & test

```bash
./gradlew :flac-kmp:compileKotlinJvm
./gradlew :flac-kmp:compileKotlinMacosArm64
./gradlew :flac-kmp:compileKotlinWasmJs
./gradlew :jni-jvm-darwin-aarch64:buildJniLibrary
./gradlew :flac-kmp:assembleWasmNpm -Pwasm.emsdk="$HOME/emsdk"

# Tests (host platform)
./gradlew :flac-kmp:jvmTest
./gradlew :flac-kmp:macosArm64Test
./gradlew :flac-kmp:linuxX64Test

# Cross builds / links
./gradlew :flac-kmp:compileKotlinMingwX64
./gradlew :flac-kmp:compileKotlinAndroidNativeArm64 \
          :flac-kmp:compileKotlinAndroidNativeArm32 \
          :flac-kmp:compileKotlinAndroidNativeX64 \
          :flac-kmp:compileKotlinAndroidNativeX86
```

The example modules declare every target the library supports (JVM, Android
JVM, macOS/iOS/tvOS/watchOS, Linux, MinGW, Android native, wasmJs):

```bash
# JVM
./gradlew :examples:flac_encode:jvmRun
./gradlew :examples:flac_decode:jvmRun
./gradlew :examples:flac_metadata:jvmRun

# Native (macosArm64; swap the task suffix for macosX64/linuxX64/etc.)
./gradlew :examples:flac_encode:runDebugExecutableMacosArm64
./gradlew :examples:flac_decode:runDebugExecutableMacosArm64
./gradlew :examples:flac_metadata:runDebugExecutableMacosArm64

# wasmJs headless (Node); stages the compiled executable + @enaium/flac-kmp
./gradlew :examples:flac_encode:runWasmApp -Pwasm.emsdk="$HOME/emsdk"
./gradlew :examples:flac_decode:runWasmApp -Pwasm.emsdk="$HOME/emsdk"
./gradlew :examples:flac_metadata:runWasmApp -Pwasm.emsdk="$HOME/emsdk"

# Android JVM apps (SDK + NDK)
./gradlew :examples:flac_encode:android-jvm-app:assembleDebug
./gradlew :examples:flac_decode:android-jvm-app:assembleDebug
./gradlew :examples:flac_metadata:android-jvm-app:assembleDebug

# Android native shared libraries (for consumer APKs)
./gradlew :examples:flac_decode:linkMainDebugSharedAndroidNativeArm64
```

The wasm runner task stages `build/wasmApp` with the compiled Kotlin/Wasm
executable, `run-wasm.mjs`, and `node_modules/@enaium/flac-kmp` copied from
`:flac-kmp:assembleWasmNpm`; no registry access or npm install is needed.

## Publishing

Maven Central artifacts: metadata + JVM + all Apple klibs (`flac-kmp`),
per-OS JNI artifacts
(`flac-kmp-jni-jvm-{linux-x86_64,linux-aarch64,darwin-x86_64,darwin-aarch64,windows-x86_64}`),
linuxX64/linuxArm64/mingwX64 klibs, four androidNative klibs, the Android KMP
AAR, `flac-kmp-android-jvm`, and the wasmJs klib. The npm package
`@enaium/flac-kmp` is staged by `:flac-kmp:assembleWasmNpm` and published
manually with `:flac-kmp:publishWasmNpm -Pnpm.publish.key=<token>` (not
published from CI).

Local publishing (signing properties optional for local-only checks):

```bash
./gradlew :flac-kmp:publishToMavenLocal \
          :jni-jvm-darwin-aarch64:publishToMavenLocal \
          :jni-jvm-darwin-x86_64:publishToMavenLocal      # macOS

./gradlew :flac-kmp:publishKotlinMultiplatformPublicationToMavenLocal \
          :flac-kmp:publishLinuxX64PublicationToMavenLocal \
          :flac-kmp:publishLinuxArm64PublicationToMavenLocal \
          :flac-kmp:publishMingwX64PublicationToMavenLocal \
          :jni-jvm-linux-x86_64:publishToMavenLocal \
          :jni-jvm-linux-aarch64:publishToMavenLocal      # Linux

./gradlew :jni-jvm-windows-x86_64:publishToMavenLocal     # Windows/MinGW
./gradlew :android-jvm:publishToMavenLocal                # SDK + NDK
```

Publishing credentials:

- Maven Central: `mavenCentralUsername` / `mavenCentralPassword` (Gradle
  properties or `ORG_GRADLE_PROJECT_*` env vars), signing via
  `signing.keyId`, `signing.secretKeyRingFile`, `signing.password`.
- The shared `gradle/jni-artifact.gradle.kts` script defines the CMake build
  (`configureJniLibrary`, `buildJniLibrary`) and copies the shared library
  into the module's `cn/enaium/flac/native/<classifier>/` resources. Each
  `jni/jvm/*` module sets the `jni*` extra properties and applies it; the
  module's `mavenPublishing` block declares coordinates/POM.

## CI

- `.github/workflows/test.yml` (manual `workflow_dispatch`) — publishes each
  platform's artifacts to Maven Local with signing (signing test), runs JVM +
  macOS/Linux native tests, runs all examples on JVM, macosArm64, linuxX64 and
  Node (wasmJs), links Apple/Mingw/Android-native examples, and assembles the
  three Android JVM APKs:
  - macOS runner: metadata/JVM/Apple klibs + darwin JNI artifacts, JVM tests,
    macosArm64 tests, JVM + macosArm64 examples, remaining Apple cross-links.
  - Linux runner: linuxX64/linuxArm64/mingwX64 klibs + linux JNI artifacts,
    JVM + linuxX64 tests, linuxX64 examples, mingwX64 example links.
  - Windows runner: windows-x86_64 JNI artifact, JVM tests, JVM examples.
  - Android runner: four androidNative klibs + Android AAR publications,
    androidNative example shared libs, example APKs.
  - Web runner: wasmJs klib publication, npm staging, wasm examples via Node.
- `.github/workflows/publish.yml` (manual `workflow_dispatch`) — Maven Central
  only; each publication is produced by exactly one runner (macOS for
  metadata/JVM/Apple/darwin JNI; Linux for linuxX64/linuxArm64/mingwX64 +
  linux JNI; Windows for windows-x86_64 JNI; Android for androidNative/Android
  AARs; Web for wasmJs).

Secrets: `MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD`, `SIGNING_KEY`
(base64 keyring), `SIGNING_KEY_ID`, `SIGNING_PASSWORD`.

## Invariants & gotchas

- Submodules are upstream-unmodified: `includes/flac` at tag `1.5.0`,
  `includes/ogg` at tag `v1.3.6`. Keep the version suffix in `build.gradle.kts`
  in step with the FLAC tag.
- `bridge/flac_kmp_bridge.h` is the single contract between C, JNI, native
  cinterop and the wasm shim. The option array order (`FLAC_KMP_OPT_*`) and
  metadata blob layout documented there must match `FlacOptions.kt`'s
  `toOptionArray()` and `FlacMetadataCodec.kt`. If you add a metadata block or
  encoder option, update the header, C bridge, Kotlin codec/options and tests
  together.
- Bridge output sizes (`flac_kmp_read_metadata`, `flac_kmp_encode`) are
  `uint64_t*`, not `size_t*`: Kotlin/Native maps `size_t` to `ULong` on 64-bit
  targets and `UInt` on 32-bit targets (watchOS armv7k/arm64_32, Android
  arm32/x86), while fixed-width `uint64_t` always maps to `ULongVar`.
  `size_t` return values are converted with `.toLong()` before bounds checks.
- When compiling against libFLAC statically, `FLAC__NO_DLL` must be defined
  (set on both `flac_kmp_bridge` and `flac_jni` targets); otherwise Windows
  headers declare `FLAC_API` as `__declspec(dllimport)` and the MinGW lld link
  rejects the bundled archive. `native/CMakeLists.txt` also lists the bridge
  object in the merge command dependencies so flag changes re-merge the
  archive.
- Android minSdk 24 provides `fseeko`/`ftello`; pass `-DHAVE_FSEEKO=1` to
  CMake for all Android ABI builds (including JNI), because FLAC's feature
  probe misdetects it on 32-bit ABIs and `share/compat.h` would otherwise
  macro-redefine `fseeko`/`ftello`, clashing with NDK headers.
- Metadata blob details: counts/lengths are little-endian; `PADDING` payload is
  the padding length (not raw padding bytes); `STREAMINFO` is generated by the
  encoder and skipped on input; `UNKNOWN` blocks decode but make `encode`
  return `null`. libFLAC rewrites the Vorbis vendor string and fills frame
  offsets/sample counts for frame-aligned seek points during encoding.
- Decode checks both `FLAC__stream_decoder_finish()` (MD5 mismatch) and the
  decoded frame count against STREAMINFO's `total_samples` when non-zero, so
  truncated streams return `null`.
- JNI: every `external fun` in `flac-kmp/src/jvmMain/.../Jni.kt` must have a
  matching `Java_cn_enaium_flac_Jni_<name>` export in `jni/flac_jni.c` with the
  same arity/types (jint handles are `jlong`; arrays are copied with
  `Get*ArrayRegion`; nullable array returns are declared nullable in Kotlin).
- The JNI library name is `flac_jni` (`libflac_jni.so`/`.dylib`,
  `flac_jni.dll`); `NativeLoader` resource base is `/cn/enaium/flac/native`.
- wasm: `flac-kmp/build.gradle.kts` discovers exports from
  `wasm/flac_wasm_shim.c` with `Regex("flac_wasm_\\w+(?=\\()")`; internal
  helpers must not use the `flac_wasm_` prefix. The glue exposes
  `flacKmpResultBytesGet` / `flacKmpResultI32ArrayGet` because Kotlin/Wasm
  cannot index JS typed arrays directly. 64-bit totals are split into
  low/high 32-bit shim functions and combined in JS (safe: FLAC total samples
  is 36 bits).
- Kotlin/Native executable entry points must live in the root package
  (`examples/*/src/nativeMain/.../Main.native.kt` has no package line);
  package-qualified `fun main()` links with "Could not find '/main' function".
- Examples' `androidNative` targets build `libmain.so` via
  `binaries.sharedLib("main")`; the Android app wrappers exercise the Android
  JVM target (JNI) instead.
- `watchosArm32` has no executable binary in examples (newer Xcode linkers);
  CI only compiles its klib and links the other watchOS targets.
- User-facing facts (platform support, install, API contracts, wasm init)
  belong in README.md; build/publishing/CI details belong here.
