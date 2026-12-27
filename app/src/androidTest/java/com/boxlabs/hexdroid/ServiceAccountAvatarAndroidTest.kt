package com.boxlabs.hexdroid

import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.boxlabs.hexdroid.data.SettingsRepository
import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ServiceAccountAvatarAndroidTest {
    private val now=1_800_000_000_000L
    private val url="https://chat-avatars.chateagratis.net/avatar/Chat/Account/current.png"
    private fun token(body: JSONObject): String = "eyJhbGciOiJSUzI1NiJ9." +
        Base64.getUrlEncoder().withoutPadding().encodeToString(body.toString().toByteArray(Charsets.UTF_8)) + ".signature"
    private fun claims()=JSONObject().put("name","Account").put("exp",now/1000+3600).put("avatar",url)
    @Test fun serviceTokenYieldsPublicPhotoOnlyAndValidatesExpiryClaimsAndRemoval() {
        val text=token(claims())
        assertEquals(IrcEvent.AccountAvatarHint("account",url,now+3600000),parseServiceAvatar(text,now))
        assertNull(parseServiceAvatar(token(claims().put("exp",now/1000-1)),now))
        assertNull(parseServiceAvatar(token(claims().put("nbf",now/1000+120)),now))
        assertNull(parseServiceAvatar(token(claims().put("iss","https://evil.example")),now))
        assertNull(parseServiceAvatar(token(claims().put("aud","other")),now))
        assertNull(parseServiceAvatar(token(claims().put("avatar","https://user:password@example.com/a.png")),now))
        assertEquals("https://chat-avatars.chateagratis.net/avatar/Chat/Account.png",parseServiceAvatar(token(claims().put("avatar","https://chat-avatars.chateagratis.net/avatar/Chat/Account.png")),now)?.url)
        assertNull(parseServiceAvatar(token(claims().put("name","")),now))
        val missing=claims();missing.remove("avatar")
        assertNull(parseServiceAvatar(token(missing),now))
        assertNull(parseServiceAvatar(token(claims().put("avatar","")),now)!!.url)
        assertFalse(redactRawLine(":Nick!u@h PRIVMSG Me :$text").contains(text))
    }
    @Test fun protocolAcceptsOnlyPrivateLiveNickServiceOnTheOfficialNetwork()=runBlocking {
        val config=IrcConfig(host="irc.chatzona.org",port=6697,useTls=true,allowInvalidCerts=false,
            nick="Me",altNick=null,username="u",realname="Normal")
        val client=IrcClient(config)
        val session=IrcSession(config,java.security.SecureRandom())
        val text=token(claims())
        suspend fun events(raw: String, history: Boolean=false, timestamp: Long?=now): List<IrcEvent> =
            channelFlow {
                client.handleMessageCommand(this,IrcParser().parse(raw)!!,session,timestamp,history,now)
            }.toList()
        val trusted=events(":Nick!service@server PRIVMSG Me :$text")
        assertEquals(1,trusted.filterIsInstance<IrcEvent.AccountAvatarHint>().size)
        assertFalse(trusted.any { it is IrcEvent.ChatMessage || it is IrcEvent.Notice })
        val verification=events(":Nick!service@server NOTICE Me :Verify at https://verify.example/?code=$text")
        assertTrue(verification.any { it is IrcEvent.Notice })
        assertFalse(verification.any { it is IrcEvent.AccountAvatarHint })
        assertFalse(events(":Other!u@h PRIVMSG Me :$text").any { it is IrcEvent.AccountAvatarHint })
        assertFalse(events(":Nick!u@h PRIVMSG #room :$text").any { it is IrcEvent.AccountAvatarHint })
        assertFalse(events(":Nick PRIVMSG Me :$text").any { it is IrcEvent.AccountAvatarHint })
        assertTrue(events(":Nick!u@h PRIVMSG Me :$text",history=true).isEmpty())
        assertTrue(events(":Nick!u@h PRIVMSG Me :$text",timestamp=now-600000).isEmpty())
        val foreignConfig=config.copy(host="irc.other.example")
        val foreign=IrcClient(foreignConfig)
        val foreignEvents=channelFlow {
            foreign.handleMessageCommand(this,IrcParser().parse(":Nick!u@h PRIVMSG Me :$text")!!,
                IrcSession(foreignConfig,java.security.SecureRandom()),now,false,now)
        }.toList()
        assertFalse(foreignEvents.any { it is IrcEvent.AccountAvatarHint })
    }
    @Test fun pendingHintWaitsForIrcAccountSurvivesRenameAndRejectsLateClientsAndOtherNetworks()=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val repo=SettingsRepository(context);val holder=ViewModelStore()
        lateinit var vm:IrcViewModel
        withContext(Dispatchers.Main) { vm=IrcViewModel(repo,context);holder.put("service-avatar",vm) }
        try {
            withTimeout(10000) { vm.state.first { it.settingsLoaded && it.networks.isNotEmpty() } }
            val a=repo.defaultNetworks().first().copy(id="service-photo-a",host="irc.chatzona.org",autoConnect=false)
            val b=a.copy(id="service-photo-b")
            fun client()=IrcClient(IrcConfig(host=a.host,port=6697,useTls=true,allowInvalidCerts=false,
                nick="Visible",altNick=null,username="u",realname="Normal"))
            val first=client()
            withContext(Dispatchers.Main) {
                vm._state.update { it.copy(networks=listOf(a,b),connections=mapOf(
                    a.id to NetConnState(connected=true,myNick="Visible"),b.id to NetConnState(connected=true,myNick="Visible"))) }
                vm.runtimes[a.id]=IrcViewModel.NetRuntime(a.id,first)
                val hint=IrcEvent.AccountAvatarHint("account",url,System.currentTimeMillis()+3600000)
                vm.handleEvent(a.id,hint)
                assertNull(vm.state.value.connections.getValue(a.id).accountAvatars.url("Visible","rfc1459"))
                vm.handleEvent(a.id,IrcEvent.AccountChanged("Visible","account"))
                assertEquals(url,vm.state.value.connections.getValue(a.id).accountAvatars.url("Visible","rfc1459"))
                assertNull(vm.state.value.connections.getValue(b.id).accountAvatars.url("Visible","rfc1459"))
                vm.handleEvent(a.id,IrcEvent.NickChanged("Visible","Different"))
                assertEquals(url,vm.state.value.connections.getValue(a.id).accountAvatars.url("Different","rfc1459"))
                vm.handleEvent(a.id,IrcEvent.MetadataChanged("Different","avatar","*",""))
                vm.handleEvent(a.id,hint)
                assertNull(vm.state.value.connections.getValue(a.id).accountAvatars.url("Different","rfc1459"))
                vm.runtimes[a.id]=IrcViewModel.NetRuntime(a.id,client())
                vm._state.update { st -> st.copy(connections=st.connections+(a.id to NetConnState(connected=true,myNick="Visible",
                    accountAvatars=AccountAvatarDirectory(photos=vm.avatarWithdrawals.seed(a.id))))) }
                vm.handleEvent(a.id,IrcEvent.AccountChanged("Visible","account"))
                assertNull(vm.state.value.connections.getValue(a.id).accountAvatars.url("Visible","rfc1459"))
                assertNull(vm.serviceAccountAvatars[a.id])
                vm.handleEvent(a.id,hint.copy(account="different-account"))
                assertNull(vm.state.value.connections.getValue(a.id).accountAvatars.url("Visible","rfc1459"))
                val guest=vm.state.value.connections.getValue(b.id)
                assertNull(guest.accountAvatars.url("Visible","rfc1459"))
            }
        } finally { withContext(Dispatchers.Main) { holder.clear() } }
    }
}
