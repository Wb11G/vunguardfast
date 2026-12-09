package com.vendguard.sdk

import java.net.URI

data class VendGuardConfig(
    val baseUrl: String,
    val allowInsecureLan: Boolean = false,
) {
    val normalizedBaseUrl: String = UrlPolicy.validate(baseUrl, allowInsecureLan)
}

internal object UrlPolicy {
    fun validate(raw: String, allowInsecureLan: Boolean): String {
        val value = raw.trim().removeSuffix("/")
        val uri = runCatching { URI(value) }.getOrElse { throw IllegalArgumentException("URL server tidak valid") }
        require(uri.scheme == "https" || uri.scheme == "http") { "URL server harus memakai HTTPS" }
        require(!uri.host.isNullOrBlank()) { "URL server harus memiliki host" }
        require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
            uri.rawPath.isNullOrEmpty()) { "Gunakan URL dasar tanpa jalur, kredensial, query, atau fragmen" }
        if (uri.scheme == "http") {
            require(allowInsecureLan && isPrivateHost(uri.host)) {
                "HTTP hanya diizinkan untuk host LAN privat saat allowInsecureLan=true"
            }
        }
        return value
    }

    private fun isPrivateHost(host: String): Boolean {
        val parts = host.split(".")
        if (parts.size != 4) return false
        val bytes = parts.map { part ->
            part.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == part } ?: return false
        }
        return bytes[0] == 10 || bytes[0] == 127 ||
            (bytes[0] == 192 && bytes[1] == 168) ||
            (bytes[0] == 172 && bytes[1] in 16..31)
    }
}

