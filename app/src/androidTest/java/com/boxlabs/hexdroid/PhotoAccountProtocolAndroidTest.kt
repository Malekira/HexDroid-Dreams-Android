package com.boxlabs.hexdroid

import java.net.InetAddress
import java.net.ServerSocket
import java.io.BufferedWriter
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class PhotoAccountProtocolAndroidTest {
    @Test fun linkedPhotoIsPublishedToIrcAndKeepsTheAccountWhenTheVisibleNickChanges()=runBlocking {
        withPhotoFixture { f ->
            val peer=Peer()
            val active=IrcClient(IrcConfig(host="127.0.0.1",port=peer.port,useTls=false,allowInvalidCerts=false,
                nick="Visible",altNick=null,username="u",realname="Normal",isBouncer=true))
            active.strings={ resource,_ -> "text"+resource }
            active.plurals={ resource,_,_ -> "text"+resource }
            withContext(Dispatchers.Main) {
                f.vm.runtimes[f.net]=IrcViewModel.NetRuntime(f.net,active)
                f.vm.setNetConn(f.net) { NetConnState(connected=true,myNick="Visible") }
            }
            val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
            val collector=scope.launch {
                active.events().collect { event -> withContext(Dispatchers.Main) { f.vm.handleEvent(f.net,event) } }
            }
            try {
                f.until { f.vm.state.value.connections[f.net]?.myAccount=="account" && f.vm.serverSupportsMetadata(f.net) }
                f.login()
                f.until { peer.lines.any { it=="METADATA * SET avatar :"+f.transport.avatar } }
                peer.nick="Different";peer.send(":Visible!u@host NICK :Different")
                f.until { f.vm.state.value.connections[f.net]?.myNick=="Different" }
                assertEquals(f.transport.avatar,f.photo())
                f.transport.avatar=f.transport.avatar.replace("current","changed-after-nick")
                withContext(Dispatchers.Main) { f.controller.refresh(f.net) }
                f.until { peer.lines.any { it=="METADATA * SET avatar :"+f.transport.avatar } }
                assertEquals(f.transport.avatar,f.photo())
                f.transport.avatar=""
                withContext(Dispatchers.Main) { f.controller.refresh(f.net) }
                f.until { peer.lines.any { it=="METADATA * SET avatar" } }
                f.until { f.photo()==null }
                assertFalse(peer.lines.any { it.startsWith("WHOIS ") || it.startsWith("WHO ") })
            } finally {
                active.forceClose();collector.cancelAndJoin();scope.cancel();peer.close()
            }
        }
    }
    private class Peer {
        private val server=ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))
        val port get()=server.localPort
        val lines=CopyOnWriteArrayList<String>()
        @Volatile var nick="Visible"
        @Volatile private var writer: BufferedWriter?=null
        @Volatile private var socket: java.net.Socket?=null
        private val worker=thread(isDaemon=true) {
            runCatching {
                val connection=server.accept();socket=connection;writer=connection.getOutputStream().bufferedWriter()
                connection.getInputStream().bufferedReader().useLines { input -> input.forEach { line ->
                    lines+=line
                    when {
                        line.startsWith("CAP LS") -> send(":srv CAP * LS :batch standard-replies draft/metadata-2 account-notify")
                        line.startsWith("CAP REQ :") -> send(":srv CAP * ACK :"+line.substringAfter("CAP REQ :"))
                        line=="CAP END" -> {
                            send(":srv 001 Visible :Welcome")
                            send(":srv 005 Visible CHANTYPES=# PREFIX=(ov)@+ NETWORK=ChatZona :supported")
                            send(":srv 900 Visible Visible!u@host account :Logged in")
                            send(":srv 422 Visible :No MOTD")
                        }
                        line.startsWith("METADATA * SET avatar") -> send(":srv 761 "+nick+" "+nick+" avatar * :"+line.substringAfter(" :",""))
                        line.startsWith("PING ") -> send("PONG :"+line.substringAfter(':'))
                    }
                } }
            }
        }
        @Synchronized fun send(line: String) { writer?.apply { write(line);write("\r\n");flush() } }
        fun close() { runCatching { socket?.close() };runCatching { server.close() };worker.join(1000) }
    }
}
