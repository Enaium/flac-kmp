// Node.js runner for the wasmJs example.
// Initializes the Emscripten FLAC module, then imports the Kotlin/Wasm
// executable (which auto-invokes main()).
import { initFlacKmp } from '@enaium/flac-kmp';

await initFlacKmp();
await import('./__KOTLIN_WASM_ENTRY__');
