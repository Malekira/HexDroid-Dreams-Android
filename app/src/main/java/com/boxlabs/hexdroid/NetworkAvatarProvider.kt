/* HexDreams IRC — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

import java.net.URI
import java.security.MessageDigest
import java.util.Locale

internal fun isVicioChatHost(host: String): Boolean {
    val value = host.trim().trimEnd('.').lowercase(Locale.ROOT)
    return value == "viciochat.org" || value.endsWith(".viciochat.org")
}

/**
 * Account provider used by HexDreams Windows (feat/mirc-compat-beta-040,
 * src/services/avatar-policy.js). This MD5 is VicioChat's account-file
 * convention; it is never applied to ChatZona's versioned photo filenames.
 */
private val accountAvatarLocations = object : LinkedHashMap<String,String>(32,.75f,true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,String>) = size > 512
}

internal fun networkAccountAvatarUrl(host: String, account: String?): String? {
    val identity = account?.trim()?.takeIf { it.isNotEmpty() && it !in setOf("*","0") } ?: return null
    if (isChatZonaHost(host)) return chatZonaAvatarUrl(host,null,identity)
    if (avatarNetworkPolicy(host).kind!=AvatarNetworkKind.VICIOCHAT) return null
    val canonical = identity.lowercase(Locale.ROOT)
    synchronized(accountAvatarLocations) { accountAvatarLocations[canonical]?.let { return it } }
    val bytes = MessageDigest.getInstance("MD5").digest(canonical.toByteArray(Charsets.UTF_8))
    val digest = buildString(32) {
        val hex = "0123456789abcdef"
        for (value in bytes) { val unsigned = value.toInt() and 255; append(hex[unsigned ushr 4]); append(hex[unsigned and 15]) }
    }
    val url = "https://www.viciochat.org/auth/assets/uploads/users/" + digest
    synchronized(accountAvatarLocations) { accountAvatarLocations[canonical] = url }
    return url
}

/** Host grants come only from the selected provider and user-configured/selected URLs. */
internal fun networkAvatarAllowedHost(host: String, template: String, chosenUrl: String? = null): String? {
    val configured = avatarTemplateHost(template)
    val chosen = normalizeWebPhotoUrl(chosenUrl)?.let { URI(it).host.lowercase(Locale.ROOT) }
    val values = (listOfNotNull(if (isVicioChatHost(host)) "www.viciochat.org" else null,configured,chosen))
        .filterNot { it in photoHosts }.distinct()
    return values.joinToString("|").ifEmpty { configured }
}

internal fun isVicioAccountAvatarUrl(value: String): Boolean = runCatching {
    val uri = URI(value)
    uri.scheme == "https" && uri.host == "www.viciochat.org" &&
        Regex("^/auth/assets/uploads/users/[a-f0-9]{32}$").matches(uri.path)
}.getOrDefault(false)
