/* HexDreams IRC — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

import android.content.Context
import java.util.Base64

/** Persist withdrawals only, never old photo URLs. Loaded on IO before an IRC connection starts. */
internal class AvatarWithdrawalJournal(context: Context) {
    private val app = context.applicationContext
    private val prefs by lazy { app.getSharedPreferences("account_avatar_withdrawals_v1",Context.MODE_PRIVATE) }
    private fun encoded(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))
    private fun prefix(net: String) = encoded(net) + "."
    fun seed(net: String): Map<String,AccountAvatarPhoto> = buildMap {
        val prefix = prefix(net)
        for ((key,value) in prefs.all) {
            if (!key.startsWith(prefix) || value !is String) continue
            val account = runCatching { String(Base64.getUrlDecoder().decode(key.removePrefix(prefix)),Charsets.UTF_8) }.getOrNull() ?: continue
            val keys = value.split(',').filter { it in setOf("avatar","avatar-url","web") }
            if (keys.isNotEmpty()) put(account,AccountAvatarPhoto(keys.associateWith { "" }))
        }
    }
    fun record(net: String, account: String, photo: AccountAvatarPhoto) {
        val key = prefix(net) + encoded(account)
        val removed = photo.values.filter { it.key in setOf("avatar","avatar-url","web") && it.value.isEmpty() }.keys.sorted().joinToString(",")
        if (removed.isEmpty()) {
            if (prefs.contains(key)) prefs.edit().remove(key).apply()
        } else if (prefs.getString(key,null) != removed) {
            val edit = prefs.edit().putString(key,removed)
            if (prefs.all.size >= 1024) prefs.all.keys.filter { it != key }.take(prefs.all.size - 1023).forEach { edit.remove(it) }
            edit.apply()
        }
    }
    fun forgetNetwork(net: String) {
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith(prefix(net)) }.forEach { edit.remove(it) }
        edit.apply()
    }
}
