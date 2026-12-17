package com.pixelkarma.pklauncher

internal enum class VersionFormat(val key: String) {
    CODE("code"),
    MAJOR_MINOR("major-minor"),
    MAJOR_MINOR_PATCH("major-minor-patch");

    fun read(text: String): Long {
        val version = text.trim()
        val parts = version.split('.').map { part ->
            require(part.isNotEmpty() && part.all { it in '0'..'9' }) { "Invalid VERSION file" }
            part.toLongOrNull() ?: error("Invalid VERSION file")
        }
        val code = when (this) {
            CODE -> {
                require(parts.size == 1) { "VERSION must be a version code" }
                parts.single()
            }
            MAJOR_MINOR -> {
                require(parts.size == 2 && parts[0] <= 9999 && parts[1] <= 99999) {
                    "VERSION must use major.minor"
                }
                parts[0] * 100_000 + parts[1]
            }
            MAJOR_MINOR_PATCH -> {
                require(parts.size == 3 && parts.all { it <= 999 }) {
                    "VERSION must use major.minor.patch with parts from 0 to 999"
                }
                parts[0] * 1_000_000 + parts[1] * 1_000 + parts[2]
            }
        }
        require(code in 1..Int.MAX_VALUE.toLong()) { "VERSION code is out of range" }
        return code
    }
}
