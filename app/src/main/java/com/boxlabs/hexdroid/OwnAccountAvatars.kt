/* HexDreams IRC — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

import android.content.Context
import androidx.lifecycle.viewModelScope
import java.util.Base64
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class OwnAccountAvatar(val key: String, val url: String)

/** Only deliberate local choices; automatic provider URLs and nick aliases are never persisted. */
internal class OwnAccountAvatarStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("own_account_avatars_v1",Context.MODE_PRIVATE)
    private fun key(identity: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(identity.toByteArray(Charsets.UTF_8))
    fun read(identity: String): OwnAccountAvatar? = runCatching {
        val json = JSONObject(prefs.getString(key(identity),null) ?: return null)
        val name = json.getString("key")
        val value = json.getString("url")
        if (name !in setOf("avatar","avatar-url") || (value.isNotEmpty() && currentAccountAvatarUrl(value) == null)) return null
        OwnAccountAvatar(name,value)
    }.getOrNull()
    fun write(identity: String, choice: OwnAccountAvatar) {
        val name = key(identity)
        val edit = prefs.edit().putString(name,JSONObject().put("key",choice.key).put("url",choice.url).toString())
        if (prefs.all.size >= 256) prefs.all.keys.filter { it != name }.take(prefs.all.size - 255).forEach { edit.remove(it) }
        edit.commit()
    }
    fun remove(identity: String) { prefs.edit().remove(key(identity)).commit() }
}

internal fun ownAvatarIdentity(network: String, host: String, account: String): String =
    network + "\u0000" + host.trim().trimEnd('.').lowercase(Locale.ROOT) + "\u0000" + account.trim().lowercase(Locale.ROOT)

internal fun IrcViewModel.ownAvatarIdentity(net: String, account: String): String =
    ownAvatarIdentity(net,_state.value.networks.firstOrNull { it.id == net }?.host.orEmpty(),account)

internal fun IrcViewModel.restoreOwnAccountAvatar(net: String, account: String) {
    val client = runtimes[net]?.client
    val identity = ownAvatarIdentity(net,account)
    viewModelScope.launch {
        val saved = ownAvatarChoiceLock.withLock { withContext(Dispatchers.IO) { ownAccountAvatars.read(identity) } }
        val conn = _state.value.connections[net] ?: return@launch
        if (!conn.connected || runtimes[net]?.client !== client ||
            conn.accountAvatars.account(conn.myNick,conn.avatarCaseMapping) != account) return@launch
        if (saved != null) {
            val existing = conn.accountAvatars.photos[account] ?: AccountAvatarPhoto()
            val live = existing.values[saved.key]
            val selected = if (live != null && (live.isEmpty() || currentAccountAvatarUrl(live) != null))
                saved.copy(url = live) else saved
            ownAvatarChoices[identity] = selected
            if (selected != saved) viewModelScope.launch {
                ownAvatarChoiceLock.withLock { withContext(Dispatchers.IO) { ownAccountAvatars.write(identity,selected) } }
            }
            val photo = if (selected.url.isEmpty()) existing.metadata(selected.key,"")
                else existing.metadata("saved-avatar",selected.url)
            setNetConn(net) { current ->
                if (current.accountAvatars.account(current.myNick,current.avatarCaseMapping) != account) current
                else current.copy(accountAvatars = current.accountAvatars.copy(photos = current.accountAvatars.photos + (account to photo)),
                    ownMetadata = if (selected.key in current.ownMetadata) current.ownMetadata else current.ownMetadata + (selected.key to selected.url),
                    avatarRevision = current.avatarRevision + 1)
            }
        }
        requestAvatarMetadata(net,_state.value.connections[net]?.myNick ?: return@launch,force = true)
    }
}

internal suspend fun IrcViewModel.saveOwnAccountAvatar(net: String, key: String, value: String) {
    val conn = _state.value.connections[net] ?: return
    val account = conn.accountAvatars.account(conn.myNick,conn.avatarCaseMapping) ?: return
    if (!conn.connected || (value.isNotEmpty() && currentAccountAvatarUrl(value) == null)) return
    val client = runtimes[net]?.client
    val identity = ownAvatarIdentity(net,account)
    val selected = OwnAccountAvatar(key,value)
    ownAvatarChoiceLock.withLock { withContext(Dispatchers.IO) { ownAccountAvatars.write(identity,selected) } }
    val now = _state.value.connections[net] ?: return
    if (runtimes[net]?.client !== client || now.accountAvatars.account(now.myNick,now.avatarCaseMapping) != account) return
    ownAvatarChoices[identity] = selected
    val directory = now.accountAvatars.metadata(now.myNick,"saved-avatar",value,now.avatarCaseMapping)
        .metadata(now.myNick,key,value,now.avatarCaseMapping)
    RemoteBitmaps.invalidateScope(net + "\u0000" + account)
    setNetConn(net) { it.copy(accountAvatars = directory,ownMetadata = it.ownMetadata + (key to value),avatarRevision = it.avatarRevision + 1) }
    directory.photos[account]?.let { avatarWithdrawals.record(net,account,it) }
    if (serverSupportsMetadata(net)) {
        runCatching { client?.setOwnMetadata(key,value.ifEmpty { null }) }
        requestAvatarMetadata(net,now.myNick,force = true)
    }
}

/** KEYNOTSET is a missing session value, not an instruction to erase a local choice. */
internal fun IrcViewModel.noteOwnAccountAvatarPublication(net: String, key: String, value: String?, absent: Boolean) {
    val conn = _state.value.connections[net] ?: return
    val account = conn.accountAvatars.account(conn.myNick,conn.avatarCaseMapping) ?: return
    val identity = ownAvatarIdentity(net,account)
    val selected = ownAvatarChoices[identity] ?: return
    if (key != selected.key) return
    if (absent) {
        val client = runtimes[net]?.client ?: return
        if (selected.url.isEmpty() || !serverSupportsMetadata(net) || avatarRestoreClients[identity] === client) return
        // Do not re-publish over a newer live value or an explicit removal.
        if (conn.accountAvatars.photos[account]?.values?.containsKey(key) == true) return
        avatarRestoreClients[identity] = client
        viewModelScope.launch {
            val current = _state.value.connections[net] ?: return@launch
            if (runtimes[net]?.client !== client || current.accountAvatars.account(current.myNick,current.avatarCaseMapping) != account) return@launch
            runCatching { client.setOwnMetadata(key,selected.url) }
            requestAvatarMetadata(net,current.myNick,force = true)
        }
        return
    }
    val url = if (value.isNullOrBlank()) "" else currentAccountAvatarUrl(value) ?: return
    val next = OwnAccountAvatar(key,url)
    if (next == selected) return
    ownAvatarChoices[identity] = next
    viewModelScope.launch {
        ownAvatarChoiceLock.withLock { withContext(Dispatchers.IO) { ownAccountAvatars.write(identity,next) } }
    }
}
