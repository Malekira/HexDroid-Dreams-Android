/* HexDreams IRC — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

private val avatarTokenPattern = Regex("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")
internal fun containsAvatarToken(text: String): Boolean = avatarTokenPattern.containsMatchIn(text)
internal fun redactAvatarTokens(text: String): String = avatarTokenPattern.replace(text, "<credencial oculta>")

/**
 * Decode a public photo hint, never an authentication decision. The caller verifies the
 * IRC service/recipient/network; the VM independently requires the IRC-confirmed account.
 * Tokens are neither retained nor passed to the image downloader.
 */
internal fun parseServiceAvatar(text: String, nowMs: Long): IrcEvent.AccountAvatarHint? = runCatching {
    if (text.length > 32_768) return null
    val token = avatarTokenPattern.find(text)?.value ?: return null
    if (token.length > 16_384) return null
    val bytes = Base64.getUrlDecoder().decode(token.split('.')[1])
    val decoded = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    val json = JSONObject(decoded)
    val expiry = (json.opt("exp") as? Number)?.toLong() ?: return null
    if (expiry <= nowMs / 1000 || expiry > Long.MAX_VALUE / 1000) return null
    val notBefore = (json.opt("nbf") as? Number)?.toLong()
    if (notBefore != null && notBefore > nowMs / 1000 + 60) return null
    val issuer = json.opt("iss")
    if (issuer != null && issuer != JSONObject.NULL &&
        (issuer !is String || issuer.trimEnd('/') != "https://login.chateagratis.net")) return null
    val audience = json.opt("aud")
    if (audience != null && audience != JSONObject.NULL) {
        val matches = when (audience) {
            is String -> audience == "d4dc748548cda7df49cc"
            is JSONArray -> (0 until audience.length()).any { audience.opt(it) == "d4dc748548cda7df49cc" }
            else -> false
        }
        if (!matches) return null
    }
    val account = (json.opt("name") as? String)?.takeIf {
        it.isNotBlank() && it.length <= 128 && it.none { c -> c.isWhitespace() || c.isISOControl() }
    }?.lowercase(Locale.ROOT) ?: return null
    if (!json.has("avatar") || json.isNull("avatar")) return null
    val raw = json.opt("avatar") as? String ?: return null
    val url = if (raw.isEmpty() || raw == "#") null else currentAccountAvatarUrl(raw) ?: return null
    IrcEvent.AccountAvatarHint(account, url, expiry * 1000)
}.getOrNull()

internal data class SessionAccountAvatar(val client: IrcClient, val hint: IrcEvent.AccountAvatarHint)

internal fun IrcViewModel.noteServiceAccountAvatar(net: String, hint: IrcEvent.AccountAvatarHint) {
    val client = runtimes[net]?.client ?: return
    val host = _state.value.networks.firstOrNull { it.id == net }?.host ?: return
    if (!isChatZonaHost(host) || hint.expiresAtMs <= System.currentTimeMillis()) return
    if (serviceAccountAvatars.size >= 64 && !serviceAccountAvatars.containsKey(net)) return
    serviceAccountAvatars[net] = SessionAccountAvatar(client,hint)
    applyServiceAccountAvatar(net)
}

internal fun IrcViewModel.applyServiceAccountAvatar(net: String) {
    val pending = serviceAccountAvatars[net] ?: return
    val conn = _state.value.connections[net] ?: return
    if (!conn.connected || runtimes[net]?.client !== pending.client ||
        pending.hint.expiresAtMs <= System.currentTimeMillis()) {
        serviceAccountAvatars.remove(net,pending)
        return
    }
    val account = conn.accountAvatars.account(conn.myNick,conn.avatarCaseMapping)
    if (account == null) {
        // Login confirmation may follow the token, even after an initial guest snapshot.
        return
    }
    if (account != pending.hint.account) {
        serviceAccountAvatars.remove(net,pending)
        return
    }
    val old = conn.accountAvatars
    val next = old.metadata(conn.myNick,"service-avatar",pending.hint.url ?: "",conn.avatarCaseMapping)
    if (next == old) return
    if (old.url(conn.myNick,conn.avatarCaseMapping) != next.url(conn.myNick,conn.avatarCaseMapping))
        RemoteBitmaps.invalidateScope(net + "\u0000" + account)
    setNetConn(net) { it.copy(accountAvatars = next,avatarRevision = it.avatarRevision + 1) }
}
