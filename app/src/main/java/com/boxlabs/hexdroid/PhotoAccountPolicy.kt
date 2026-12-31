/* HexDreams IRC — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

import java.net.URI
import java.net.URLEncoder
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.Locale

internal const val PHOTO_ACCOUNT_ORIGIN = "https://login.chateagratis.net"
internal const val PHOTO_ACCOUNT_CALLBACK = "https://chat.chateagratis.net/static/plugins/redirect.html"
internal const val PHOTO_CLIENT_ID = "d4dc748548cda7df49cc"
internal fun photoEncode(value: String): String = URLEncoder.encode(value,"UTF-8").replace("+","%20")
internal fun photoAccountName(value: String): String = value.lowercase(Locale.ROOT)
internal fun photoState(): String = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 255) }
internal fun photoBearerValid(value: String): Boolean =
    value.length in 1..8192 && value.matches(Regex("[A-Za-z0-9._~+/-]+=*"))
internal fun photoAuthorizationUrl(state: String): String {
    require(state.matches(Regex("[a-f0-9]{48}")))
    return PHOTO_ACCOUNT_ORIGIN + "/login/oauth/authorize?client_id=" + PHOTO_CLIENT_ID +
        "&response_type=token&redirect_uri=" + photoEncode(PHOTO_ACCOUNT_CALLBACK) + "&state=" + state
}
internal fun photoCallbackMatches(value: String): Boolean = runCatching {
    val uri=URI(value)
    uri.scheme=="https" && uri.host=="chat.chateagratis.net" && uri.port in listOf(-1,443) &&
        uri.rawUserInfo==null && uri.path=="/static/plugins/redirect.html"
}.getOrDefault(false)
internal fun photoCallbackToken(value: String, state: String): String? = runCatching {
    if (!photoCallbackMatches(value)) return null
    val fragment=URI(value).rawFragment ?: return null
    if (fragment.length>16384) return null
    val entries=fragment.split('&').map {
        URLDecoder.decode(it.substringBefore('='),"UTF-8") to URLDecoder.decode(it.substringAfter('=',""),"UTF-8")
    }
    if (entries.groupBy { it.first }.any { it.value.size!=1 }) return null
    val params=entries.toMap()
    if (params["state"]!=state || !params["error"].isNullOrEmpty()) return null
    params["access_token"]?.takeIf(::photoBearerValid)
}.getOrNull()
internal fun photoLoginNavigation(value: String): Boolean = runCatching {
    val uri=URI(value)
    uri.scheme=="https" && uri.host in setOf("login.chateagratis.net","chat.chateagratis.net") &&
        uri.port in listOf(-1,443) && uri.rawUserInfo==null
}.getOrDefault(false)
internal fun photoProfileNameValid(name: String): Boolean =
    name.isNotBlank() && name.length<=128 && name.none { it.isWhitespace() || it.isISOControl() || it == '/' || it.code == 92 }
internal data class PhotoCropRect(val left: Int,val top: Int,val side: Int)
internal fun photoCropRect(width: Int,height: Int,zoom: Float,x: Float,y: Float): PhotoCropRect {
    require(width>0 && height>0 && listOf(zoom,x,y).all { it.isFinite() } &&
        zoom in 1f..3f && x in 0f..1f && y in 0f..1f)
    val side=(minOf(width,height)/zoom).toInt().coerceAtLeast(1)
    return PhotoCropRect(((width-side)*x).toInt(),((height-side)*y).toInt(),side)
}

/** Verification widgets may use HTTPS subframes; they cannot navigate the login window. */
internal fun photoLoginSubframe(value: String): Boolean = runCatching {
    val uri=URI(value)
    uri.scheme in setOf("https","data","blob") || value=="about:blank"
}.getOrDefault(false)
