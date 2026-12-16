package com.boxlabs.hexdroid

import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.boxlabs.hexdroid.data.SettingsRepository
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.io.BufferedWriter
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import org.junit.Assert.*
import org.junit.Test

class OwnAccountAvatarAndroidTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private suspend fun until(check: () -> Boolean) = withTimeout(10000) { while (!check()) delay(25) }

    @Test fun ownChoiceSurvivesAppRestartAndNickChangeAndMissingSessionMetadataWithoutResurrectingRemoval() = runBlocking {
        val repo = SettingsRepository(context)
        val previous = repo.networksFlow.first()
        val settings = repo.settingsFlow.first()
        val net = repo.defaultNetworks().first().copy(id = "own-photo-" + System.nanoTime(),
            host = "irc.example.invalid",autoConnect = false,chatZonaAccount = "")
        val url = "https://chat-avatars.chateagratis.net/avatar/Chat/Owner/current.png"
        val identity = ownAvatarIdentity(net.id,net.host,"account")
        val disk = OwnAccountAvatarStore(context)
        var holder = ViewModelStore()
        var peer: Peer? = null
        var client: IrcClient? = null
        var collector: Job? = null
        lateinit var vm: IrcViewModel
        suspend fun closeSession() {
            client?.forceClose(); peer?.close(); collector?.cancelAndJoin()
            withContext(Dispatchers.Main) { holder.clear() }
            client = null; peer = null; collector = null
        }
        suspend fun connect(nick: String, publishedAlias: String? = null) {
            holder = ViewModelStore()
            withContext(Dispatchers.Main) { vm = IrcViewModel(repo,context); holder.put("own",vm) }
            withTimeout(10000) { vm.state.first { it.settingsLoaded && it.networks.any { p -> p.id == net.id } } }
            val server = Peer(publishedAlias); peer = server
            val active = IrcClient(IrcConfig(host = "127.0.0.1",port = server.port,useTls = false,
                allowInvalidCerts = false,nick = nick,altNick = null,username = "u",realname = "Normal name",isBouncer = true))
            client = active
            active.strings = { resource,_ -> "text" + resource }
            active.plurals = { resource,_,_ -> "text" + resource }
            withContext(Dispatchers.Main) {
                vm.runtimes[net.id] = IrcViewModel.NetRuntime(net.id,active)
                vm._state.update { it.copy(connections = mapOf(net.id to NetConnState(connected = true,myNick = nick)),activeNetworkId = net.id) }
            }
            collector = CoroutineScope(Dispatchers.IO).launch {
                active.events().collect { event ->
                    if (event is IrcEvent.AccountChanged || event is IrcEvent.MetadataChanged || event is IrcEvent.NickChanged)
                        withContext(Dispatchers.Main) { vm.handleEvent(net.id,event) }
                }
            }
            until { vm.state.value.connections[net.id]?.myAccount == "account" }
        }
        try {
            repo.saveNetworks(listOf(net))
            repo.updateSettings { it.copy(loggingEnabled = false,notificationsEnabled = false,keepAliveInBackground = false,showConnectionStatusNotification = false) }
            connect("VisibleNick")
            withContext(Dispatchers.Main) { vm.setOwnMetadata(net.id,"avatar",url) }
            until { peer!!.lines.any { it == "METADATA * SET avatar :" + url } }
            until { disk.read(identity)?.url == url }
            peer!!.rename("DifferentNick")
            until { vm.state.value.connections[net.id]?.myNick == "DifferentNick" }
            assertEquals(url,vm.state.value.connections.getValue(net.id).accountAvatars.url("DifferentNick","rfc1459"))
            closeSession()

            // A fresh client and ViewModel see a server that forgot its session metadata.
            connect("AnotherVisibleNick")
            until { peer!!.lines.any { it == "METADATA * SET avatar :" + url } }
            until { vm.state.value.connections[net.id]?.accountAvatars?.url("AnotherVisibleNick","rfc1459") == url }
            assertEquals(url,vm.state.value.connections.getValue(net.id).ownMetadata["avatar"])
            assertFalse(peer!!.lines.any { it.startsWith("WHOIS ") })
            closeSession()

            val newer = url.replace("current.png","newer.png")
            connect("PublishedNick",publishedAlias = newer)
            until { vm.state.value.connections[net.id]?.accountAvatars?.url("PublishedNick","rfc1459") == newer }
            until { disk.read(identity)?.url == newer }
            assertFalse(peer!!.lines.any { it == "METADATA * SET avatar :" + url })
            peer!!.send(":srv METADATA PublishedNick avatar-url * :")
            until { disk.read(identity)?.url == "" }
            assertNull(vm.state.value.connections.getValue(net.id).accountAvatars.url("PublishedNick","rfc1459"))
            closeSession()

            connect("LastVisibleNick")
            until { peer!!.lines.any { it.startsWith("METADATA LastVisibleNick GET ") } }
            assertNull(vm.state.value.connections.getValue(net.id).accountAvatars.url("LastVisibleNick","rfc1459"))
            assertFalse(peer!!.lines.any { it == "METADATA * SET avatar :" + url })
            assertNull(disk.read(ownAvatarIdentity(net.id,net.host,"other-account")))
            assertNull(disk.read(ownAvatarIdentity(net.id,"irc.other.invalid","account")))
        } finally {
            closeSession()
            disk.remove(identity)
            repo.saveNetworks(previous); repo.updateSettings { settings }
        }
    }

    private class Peer(private val publishedAlias: String? = null) : AutoCloseable {
        private val server = ServerSocket(0,50,InetAddress.getByName("127.0.0.1"))
        val port get() = server.localPort
        val lines = CopyOnWriteArrayList<String>()
        @Volatile private var socket: Socket? = null
        @Volatile private var writer: BufferedWriter? = null
        @Volatile private var nick = "me"
        private var avatar: String? = null
        init {
            thread(isDaemon = true,name = "avatar-test-peer") {
                runCatching {
                    val accepted = server.accept(); socket = accepted
                    writer = accepted.getOutputStream().bufferedWriter()
                    accepted.getInputStream().bufferedReader().useLines { input -> input.forEach { line ->
                        lines += line
                        when {
                            line.startsWith("CAP LS") -> send(":srv CAP * LS :draft/metadata-2 account-notify account-tag extended-join")
                            line.startsWith("CAP REQ") -> send(":srv CAP * ACK :" + line.substringAfter("REQ :"))
                            line.startsWith("NICK ") -> nick = line.substringAfter("NICK ").trimStart(':')
                            line == "CAP END" -> {
                                send(":srv 001 " + nick + " :Welcome")
                                send(":srv 900 " + nick + " " + nick + "!u@host account :You are now logged in as account")
                            }
                            line.startsWith("METADATA ") && " GET " in line -> {
                                val target = line.split(' ')[1]
                                for (key in line.substringAfter(" GET ").split(' ')) {
                                    val value = if (key == "avatar") avatar else if (key == "avatar-url") publishedAlias else null
                                    if (value == null) send(":srv 766 " + nick + " " + target + " " + key + " :key not set")
                                    else send(":srv 761 " + nick + " " + target + " " + key + " * :" + value)
                                }
                            }
                            line.startsWith("METADATA * SET avatar") -> {
                                avatar = if (" :" in line) line.substringAfter(" :") else ""
                                send(":srv METADATA " + nick + " avatar * :" + avatar)
                            }
                            line.startsWith("PING ") -> send("PONG :" + line.substringAfter("PING ").trimStart(':'))
                        }
                    } }
                }
            }
        }
        fun send(value: String) = synchronized(this) {
            writer?.apply { write(value); write("\r\n"); flush() }
            Unit
        }
        fun rename(next: String) {
            val old = nick; nick = next
            send(":" + old + "!u@host NICK :" + next)
        }
        override fun close() { runCatching { socket?.close() }; runCatching { server.close() } }
    }
}
