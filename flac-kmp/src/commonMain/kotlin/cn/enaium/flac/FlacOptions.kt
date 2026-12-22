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

/**
 * Options for [Flac.encode].
 *
 * [compressionLevel] is applied first (0..8, libFLAC's default is 5). Every
 * other nullable encoder setting overrides the value selected by the
 * compression level / libFLAC constructor; `null` leaves it untouched.
 *
 * @property container target container format (native FLAC or Ogg FLAC)
 * @property compressionLevel libFLAC compression preset, 0 (fastest) to 8
 * @property verify verify encoded frames by decoding them internally
 * @property streamableSubset restrict to the FLAC streamable subset
 * @property blockSize frame block size in samples, or null for the default
 * @property doMidSideStereo evaluate mid-side stereo decorrelation
 * @property looseMidSideStereo loosen mid-side stereo decisions
 * @property maxLpcOrder maximum LPC order, 0 selects fixed predictors only
 * @property qlpCoeffPrecision quantized LPC coefficient precision
 * @property doQlpCoeffPrecSearch search for the best QLP precision
 * @property doEscapeCoding allow escape coding for constant residuals
 * @property doExhaustiveModelSearch try every LPC order
 * @property minResidualPartitionOrder minimum Rice partition order
 * @property maxResidualPartitionOrder maximum Rice partition order
 * @property riceParameterSearchDist maximum Rice parameter search distance
 * @property numThreads encoder worker threads (0/1..128); requires a threaded build
 * @property limitMinBitrate avoid constant-subframe frames in streamable output
 * @property oggSerialNumber non-negative 32-bit Ogg serial number for
 *   [FlacContainer.OGG]
 * @property apodization libFLAC apodization specification, e.g. `"tukey(0.5)"`
 */
data class FlacEncoderOptions(
    val container: FlacContainer = FlacContainer.NATIVE,
    val compressionLevel: Int = 5,
    val verify: Boolean = false,
    val streamableSubset: Boolean? = null,
    val blockSize: Int? = null,
    val doMidSideStereo: Boolean? = null,
    val looseMidSideStereo: Boolean? = null,
    val maxLpcOrder: Int? = null,
    val qlpCoeffPrecision: Int? = null,
    val doQlpCoeffPrecSearch: Boolean? = null,
    val doEscapeCoding: Boolean? = null,
    val doExhaustiveModelSearch: Boolean? = null,
    val minResidualPartitionOrder: Int? = null,
    val maxResidualPartitionOrder: Int? = null,
    val riceParameterSearchDist: Int? = null,
    val numThreads: Int? = null,
    val limitMinBitrate: Boolean? = null,
    val oggSerialNumber: Int? = null,
    val apodization: String? = null,
) {
    init {
        require(compressionLevel in 0..8) { "compressionLevel must be in 0..8, got $compressionLevel" }
        requireNonNegative(blockSize, "blockSize")
        requireNonNegative(maxLpcOrder, "maxLpcOrder")
        requireNonNegative(qlpCoeffPrecision, "qlpCoeffPrecision")
        requireNonNegative(minResidualPartitionOrder, "minResidualPartitionOrder")
        requireNonNegative(maxResidualPartitionOrder, "maxResidualPartitionOrder")
        requireNonNegative(riceParameterSearchDist, "riceParameterSearchDist")
        requireNonNegative(numThreads, "numThreads")
        requireNonNegative(oggSerialNumber, "oggSerialNumber")
    }
}

private fun requireNonNegative(value: Int?, name: String) {
    if (value != null) {
        require(value >= 0) { "$name must not be negative, got $value" }
    }
}

// =========================================================================
// Option array layout shared with bridge/flac_kmp_bridge.h
// =========================================================================

internal const val FLAC_OPT_COMPRESSION_LEVEL = 0
internal const val FLAC_OPT_VERIFY = 1
internal const val FLAC_OPT_STREAMABLE_SUBSET = 2
internal const val FLAC_OPT_BLOCKSIZE = 3
internal const val FLAC_OPT_DO_MID_SIDE_STEREO = 4
internal const val FLAC_OPT_LOOSE_MID_SIDE_STEREO = 5
internal const val FLAC_OPT_MAX_LPC_ORDER = 6
internal const val FLAC_OPT_QLP_COEFF_PRECISION = 7
internal const val FLAC_OPT_DO_QLP_COEFF_PREC_SEARCH = 8
internal const val FLAC_OPT_DO_ESCAPE_CODING = 9
internal const val FLAC_OPT_DO_EXHAUSTIVE_MODEL_SEARCH = 10
internal const val FLAC_OPT_MIN_RESIDUAL_PARTITION_ORDER = 11
internal const val FLAC_OPT_MAX_RESIDUAL_PARTITION_ORDER = 12
internal const val FLAC_OPT_RICE_PARAMETER_SEARCH_DIST = 13
internal const val FLAC_OPT_NUM_THREADS = 14
internal const val FLAC_OPT_LIMIT_MIN_BITRATE = 15
internal const val FLAC_OPT_USE_OGG = 16
internal const val FLAC_OPT_OGG_SERIAL_NUMBER = 17
internal const val FLAC_OPTION_COUNT = 18

internal fun FlacEncoderOptions.toOptionArray(): IntArray = IntArray(FLAC_OPTION_COUNT).also { o ->
    o[FLAC_OPT_COMPRESSION_LEVEL] = compressionLevel
    o[FLAC_OPT_VERIFY] = if (verify) 1 else 0
    o[FLAC_OPT_STREAMABLE_SUBSET] = streamableSubset.toOptionFlag()
    o[FLAC_OPT_BLOCKSIZE] = blockSize ?: -1
    o[FLAC_OPT_DO_MID_SIDE_STEREO] = doMidSideStereo.toOptionFlag()
    o[FLAC_OPT_LOOSE_MID_SIDE_STEREO] = looseMidSideStereo.toOptionFlag()
    o[FLAC_OPT_MAX_LPC_ORDER] = maxLpcOrder ?: -1
    o[FLAC_OPT_QLP_COEFF_PRECISION] = qlpCoeffPrecision ?: -1
    o[FLAC_OPT_DO_QLP_COEFF_PREC_SEARCH] = doQlpCoeffPrecSearch.toOptionFlag()
    o[FLAC_OPT_DO_ESCAPE_CODING] = doEscapeCoding.toOptionFlag()
    o[FLAC_OPT_DO_EXHAUSTIVE_MODEL_SEARCH] = doExhaustiveModelSearch.toOptionFlag()
    o[FLAC_OPT_MIN_RESIDUAL_PARTITION_ORDER] = minResidualPartitionOrder ?: -1
    o[FLAC_OPT_MAX_RESIDUAL_PARTITION_ORDER] = maxResidualPartitionOrder ?: -1
    o[FLAC_OPT_RICE_PARAMETER_SEARCH_DIST] = riceParameterSearchDist ?: -1
    o[FLAC_OPT_NUM_THREADS] = numThreads ?: -1
    o[FLAC_OPT_LIMIT_MIN_BITRATE] = limitMinBitrate.toOptionFlag()
    o[FLAC_OPT_USE_OGG] = if (container == FlacContainer.OGG) 1 else 0
    o[FLAC_OPT_OGG_SERIAL_NUMBER] = oggSerialNumber ?: -1
}

private fun Boolean?.toOptionFlag(): Int = when (this) {
    null -> -1
    true -> 1
    false -> 0
}

/** Returns the container detected from the stream magic bytes, or null. */
fun detectFlacContainer(data: ByteArray): FlacContainer? = when {
    data.startsWithAscii("fLaC") -> FlacContainer.NATIVE
    data.startsWithAscii("OggS") -> FlacContainer.OGG
    else -> null
}

internal fun ByteArray.startsWithAscii(prefix: String): Boolean {
    if (size < prefix.length) return false
    for (index in prefix.indices) {
        if (this[index].toInt() and 0xFF != prefix[index].code) return false
    }
    return true
}
