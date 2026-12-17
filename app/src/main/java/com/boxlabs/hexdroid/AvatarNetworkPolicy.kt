/* DreamsIRC Android — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

/** A network selects its avatar mechanism; IRC metadata still requires negotiated capabilities. */
internal enum class AvatarNetworkKind { CHATZONA, VICIOCHAT, IRC_METADATA }
internal enum class WebAvatarService { CHATZONA }
internal data class AvatarNetworkPolicy(
    val kind: AvatarNetworkKind,
    val webAccount: WebAvatarService? = null,
    val upstreamSojuMetadata: Boolean = false,
)
internal fun avatarNetworkPolicy(host: String): AvatarNetworkPolicy = when {
    isChatZonaHost(host) -> AvatarNetworkPolicy(AvatarNetworkKind.CHATZONA,WebAvatarService.CHATZONA,true)
    isVicioChatHost(host) -> AvatarNetworkPolicy(AvatarNetworkKind.VICIOCHAT)
    else -> AvatarNetworkPolicy(AvatarNetworkKind.IRC_METADATA)
}
internal interface WebPhotoAccountApi {
    fun account(token: String): PhotoProfile
    fun upload(token: String,profile: PhotoProfile,png: ByteArray): String
    fun update(token: String,profile: PhotoProfile,url: String)
}
