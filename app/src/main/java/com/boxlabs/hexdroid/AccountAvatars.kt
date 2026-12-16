/* HexDreams IRC — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import java.net.URI
import java.util.Locale

/** Public, server-announced URLs only. The old nick.png alias is not a current-photo source. */
internal fun currentAccountAvatarUrl(value: String?): String? {
    val url = normalizeWebPhotoUrl(value) ?: return null
    val uri = URI(url)
    if (uri.host in photoHosts && Regex("^/avatar/Chat/[^/]+\\.png$",RegexOption.IGNORE_CASE).matches(uri.path)) return null
    return url
}

data class AccountAvatarPhoto(val values: Map<String,String> = emptyMap(), val revision: Long = 0) {
    fun metadata(key: String, value: String?, absent: Boolean = false): AccountAvatarPhoto {
        if (absent) return this
        val normalized = if (absent || value.isNullOrBlank()) "" else normalizeWebPhotoUrl(value) ?: return this
        if (values[key] == normalized) return this
        val next = copy(values = values + (key to normalized))
        return next.copy(revision = revision + if (url() != next.url() || blocksFallback() != next.blocksFallback()) 1 else 0)
    }
    fun blocksFallback(): Boolean {
        for (key in listOf("avatar","avatar-url","service-avatar","web","saved-avatar")) {
            val value = values[key] ?: continue
            if (value.isEmpty()) return true
            if (currentAccountAvatarUrl(value) != null) return false
        }
        return false
    }
    fun withoutWeb(): AccountAvatarPhoto {
        if ("web" !in values) return this
        val next = copy(values = values - "web")
        return next.copy(revision = revision + if (url() != next.url() || blocksFallback() != next.blocksFallback()) 1 else 0)
    }
    fun url(): String? {
        for (key in listOf("avatar","avatar-url","service-avatar","web","saved-avatar")) {
            val value = values[key] ?: continue
            if (value.isEmpty()) return null
            currentAccountAvatarUrl(value)?.let { return it }
        }
        return null
    }
}

/** Connection-local account bindings. No photo is selected using the visible nick. */
data class AccountAvatarDirectory(
    val accounts: Map<String,String> = emptyMap(),
    val known: Set<String> = emptySet(),
    val photos: Map<String,AccountAvatarPhoto> = emptyMap(),
    val pending: Map<String,AccountAvatarPhoto> = emptyMap(),
    val providerHost: String = "",
) {
    private fun bounded(m: Map<String,AccountAvatarPhoto>) = m.entries.toList().takeLast(1024).associate { it.toPair() }
    fun account(nick: String, mapping: String): String? = accounts[ircCasefold(nick,mapping)]
    fun url(nick: String, mapping: String): String? = account(nick,mapping)?.let { account ->
        val photo = photos[account]
        photo?.url() ?: if (photo?.blocksFallback() == true) null else networkAccountAvatarUrl(providerHost,account)
    }
    fun chosenAvatarUrl(nick: String, mapping: String): String? = account(nick,mapping)?.let { photos[it]?.values?.get("saved-avatar") }
    fun scope(network: String, nick: String, mapping: String): String {
        val account = account(nick,mapping) ?: return network + "\u0000guest"
        return network + "\u0000" + account + "\u0000" + (photos[account]?.revision ?: 0)
    }
    fun bind(nick: String, raw: String?, mapping: String): AccountAvatarDirectory {
        val key = ircCasefold(nick,mapping)
        val account = raw?.trim()?.takeIf { it.isNotEmpty() && it != "*" && it != "0" }?.lowercase(Locale.ROOT)
        if (key in known && accounts[key] == account) return this
        val staged = if (key !in known && account != null) pending[key] else null
        val previousPhoto = account?.let { photos[it] } ?: AccountAvatarPhoto()
        val merged = staged?.let { AccountAvatarPhoto(previousPhoto.values + it.values,previousPhoto.revision) }
            ?.let { it.copy(revision = previousPhoto.revision + if (it.url() != previousPhoto.url()) 1 else 0) }
        return copy(accounts = if (account == null) accounts - key else accounts + (key to account),
            known = (known + key).takeLastSet(4096), pending = pending - key,
            photos = if (merged != null) bounded(photos + (account!! to merged)) else photos)
    }
    fun metadata(nick: String, key: String, value: String?, mapping: String, absent: Boolean = false): AccountAvatarDirectory =
        update(nick,mapping) { it.metadata(key,value,absent) }
    internal fun web(nick: String, value: WebPhoto?, mapping: String): AccountAvatarDirectory =
        update(nick,mapping) { if (value == null) it.withoutWeb() else it.metadata("web",value.url ?: "") }
    private fun update(nick: String, mapping: String, transform: (AccountAvatarPhoto)->AccountAvatarPhoto): AccountAvatarDirectory {
        val key = ircCasefold(nick,mapping); val account = accounts[key]
        if (account == null && key in known) return this
        val old = (if (account == null) pending[key] else photos[account]) ?: AccountAvatarPhoto()
        val next = transform(old); if (next == old) return this
        return if (account == null) copy(pending = bounded(pending + (key to next)))
        else copy(photos = bounded(photos + (account to next)))
    }
    fun forget(nick: String, mapping: String): AccountAvatarDirectory {
        val key = ircCasefold(nick,mapping)
        return copy(accounts = accounts - key,known = known - key,pending = pending - key)
    }
    fun rename(from: String, to: String, mapping: String): AccountAvatarDirectory {
        val a = ircCasefold(from,mapping); val b = ircCasefold(to,mapping)
        if (a == b) return this
        return copy(accounts = (accounts - a - b) + accounts[a]?.let { mapOf(b to it) }.orEmpty(),
            known = (known - a - b) + if (a in known) setOf(b) else emptySet(),
            pending = (pending - a - b) + pending[a]?.let { mapOf(b to it) }.orEmpty())
    }
}
private fun Set<String>.takeLastSet(limit: Int): Set<String> = if (size <= limit) this else toList().takeLast(limit).toSet()

internal fun IrcViewModel.noteAvatarAccount(net: String, nick: String, account: String?) {
    val conn = _state.value.connections[net] ?: return
    val host = _state.value.networks.firstOrNull { it.id == net }?.host ?: conn.accountAvatars.providerHost
    val next = conn.accountAvatars.copy(providerHost = host).bind(nick,account,conn.avatarCaseMapping)
    if (next == conn.accountAvatars) {
        applyServiceAccountAvatar(net)
        if (ircCasefold(nick,conn.avatarCaseMapping)==ircCasefold(conn.myNick,conn.avatarCaseMapping))
            photoAccounts.onAccountConfirmed(net)
        return
    }
    setNetConn(net) { it.copy(accountAvatars = next,avatarRevision = it.avatarRevision + 1) }
    applyServiceAccountAvatar(net)
    if (ircCasefold(nick,conn.avatarCaseMapping)==ircCasefold(conn.myNick,conn.avatarCaseMapping) &&
        next.account(nick,conn.avatarCaseMapping)==null) photoAccounts.onDisconnected(net)
    next.account(nick,conn.avatarCaseMapping)?.let { account ->
        if (conn.accountAvatars.url(nick,conn.avatarCaseMapping) != next.url(nick,conn.avatarCaseMapping))
            RemoteBitmaps.invalidateScope(net + "\u0000" + account)
        next.photos[account]?.let { avatarWithdrawals.record(net,account,it) }
        // Room members arrive through SUB/SYNC. Do not queue a GET for every WHOX reply:
        // that can delay chat commands on large channels. Query self and the visible private contact.
        val folded = ircCasefold(nick,conn.avatarCaseMapping)
        val visiblePrivate = _state.value.selectedBuffer.takeIf { it.startsWith(net + "::") }
            ?.substringAfter("::")?.let { ircCasefold(it,conn.avatarCaseMapping) == folded } == true
        if (folded == ircCasefold(conn.myNick,conn.avatarCaseMapping)) {
            restoreOwnAccountAvatar(net,account)
            photoAccounts.onAccountConfirmed(net)
        }
        else if (visiblePrivate || folded in conn.accountAvatars.known) requestAvatarMetadata(net,nick,force = true)
    }
}
internal fun IrcViewModel.noteAccountAvatarMetadata(net: String, nick: String, key: String, value: String?, absent: Boolean) {
    val conn = _state.value.connections[net] ?: return
    val target = if (nick == "*") conn.myNick else nick
    val old = conn.accountAvatars
    if (ircCasefold(target,conn.avatarCaseMapping) == ircCasefold(conn.myNick,conn.avatarCaseMapping))
        noteOwnAccountAvatarPublication(net,key,value,absent)
    val next = old.metadata(target,key,value,conn.avatarCaseMapping,absent)
    if (next == old) return
    old.account(target,conn.avatarCaseMapping)?.let { account ->
        if (old.url(target,conn.avatarCaseMapping) != next.url(target,conn.avatarCaseMapping)) RemoteBitmaps.invalidateScope(net + "\u0000" + account)
    }
    setNetConn(net) { it.copy(accountAvatars = next,avatarRevision = it.avatarRevision + 1) }
    next.account(target,conn.avatarCaseMapping)?.let { account -> next.photos[account]?.let { avatarWithdrawals.record(net,account,it) } }
}
internal fun IrcViewModel.noteAccountWebAvatar(net: String, nick: String, value: WebPhoto?) {
    val conn = _state.value.connections[net] ?: return
    val old = conn.accountAvatars; val next = old.web(nick,value,conn.avatarCaseMapping)
    if (next == old) return
    old.account(nick,conn.avatarCaseMapping)?.let { account ->
        if (old.url(nick,conn.avatarCaseMapping) != next.url(nick,conn.avatarCaseMapping)) RemoteBitmaps.invalidateScope(net + "\u0000" + account)
    }
    setNetConn(net) { it.copy(accountAvatars = next,avatarRevision = it.avatarRevision + 1) }
    next.account(nick,conn.avatarCaseMapping)?.let { account -> next.photos[account]?.let { avatarWithdrawals.record(net,account,it) } }
}
