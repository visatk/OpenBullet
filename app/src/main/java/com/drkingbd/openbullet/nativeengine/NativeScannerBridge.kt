package com.drkingbd.openbullet.nativeengine

enum class KeyScanOutcome(val code: Int, val label: String) {
    NONE(0, "TO_CHECK"),
    HIT(1, "HIT"),
    CUSTOM(2, "CUSTOM"),
    FAIL(3, "FAIL");

    companion object {
        fun fromCode(code: Int): KeyScanOutcome =
            entries.firstOrNull { it.code == code } ?: NONE
    }
}

data class ComboLineAnalysis(
    val left: String,
    val right: String,
    val isEmailLeft: Boolean,
    val isValidPair: Boolean,
    val fnv1aHashHex: String
)

object NativeScannerBridge {

    private val comboSeparators = charArrayOf(':', ';', '|')

    val isNativeLoaded: Boolean = runCatching {
        System.loadLibrary("openbullet_scanner")
        true
    }.getOrDefault(false)

    private external fun nativeClassifyResponsePacked(
        body: String,
        successKeys: Array<String>,
        customKeys: Array<String>,
        failureKeys: Array<String>
    ): Int

    private external fun nativeFastHashLine(line: String): Long

    private external fun nativeGetEngineInfo(): String

    fun engineBanner(): String {
        return if (isNativeLoaded) {
            runCatching { nativeGetEngineInfo() }.getOrDefault("NDK C++17 Scanner Active")
        } else {
            "JVM Fast-Scan Engine (NDK C++17 source ready)"
        }
    }

    fun scanResponseKeys(
        body: String,
        successKeys: List<String>,
        customKeys: List<String>,
        failureKeys: List<String>
    ): Pair<KeyScanOutcome, String?> {
        if (isNativeLoaded) {
            val packed = runCatching {
                nativeClassifyResponsePacked(
                    body = body,
                    successKeys = successKeys.toTypedArray(),
                    customKeys = customKeys.toTypedArray(),
                    failureKeys = failureKeys.toTypedArray()
                )
            }.getOrNull()
            if (packed != null) {
                val code = (packed ushr 24) and 0xFF
                val idx = packed and 0x00FFFFFF
                val outcome = KeyScanOutcome.fromCode(code)
                val matched = when (outcome) {
                    KeyScanOutcome.FAIL -> failureKeys.getOrNull(idx)
                    KeyScanOutcome.HIT -> successKeys.getOrNull(idx)
                    KeyScanOutcome.CUSTOM -> customKeys.getOrNull(idx)
                    KeyScanOutcome.NONE -> null
                }
                return outcome to matched
            }
        }

        // Optimized JVM fallback matching identical precedence (FAIL -> HIT -> CUSTOM -> NONE)
        failureKeys.firstOrNull { it.isNotEmpty() && body.contains(it, ignoreCase = true) }?.let {
            return KeyScanOutcome.FAIL to it
        }
        successKeys.firstOrNull { it.isNotEmpty() && body.contains(it, ignoreCase = true) }?.let {
            return KeyScanOutcome.HIT to it
        }
        customKeys.firstOrNull { it.isNotEmpty() && body.contains(it, ignoreCase = true) }?.let {
            return KeyScanOutcome.CUSTOM to it
        }
        return KeyScanOutcome.NONE to null
    }

    fun fastHashLine(line: String): Long {
        if (isNativeLoaded) {
            val nativeVal = runCatching { nativeFastHashLine(line) }.getOrNull()
            if (nativeVal != null) return nativeVal
        }
        var hash = -3750763034362895579L // 14695981039346656037UL signed
        for (b in line.toByteArray(Charsets.UTF_8)) {
            hash = hash xor (b.toInt() and 0xFF).toLong()
            hash *= 1099511628211L
        }
        return hash
    }

    fun analyzeComboLine(rawLine: String): ComboLineAnalysis {
        val trimmed = rawLine.trim()
        val sepIndex = trimmed.indexOfAny(comboSeparators)
        val left = if (sepIndex > 0) trimmed.substring(0, sepIndex).trim() else trimmed
        val right = if (sepIndex > 0 && sepIndex + 1 < trimmed.length) trimmed.substring(sepIndex + 1).trim() else ""
        val atIndex = left.indexOf('@')
        val isEmail = atIndex >= 0 && left.indexOf('.', atIndex + 1) > atIndex
        val hashHex = java.lang.Long.toUnsignedString(fastHashLine(trimmed), 16).padStart(16, '0')
        return ComboLineAnalysis(
            left = left,
            right = right,
            isEmailLeft = isEmail,
            isValidPair = left.isNotEmpty() && right.isNotEmpty(),
            fnv1aHashHex = hashHex
        )
    }
}
