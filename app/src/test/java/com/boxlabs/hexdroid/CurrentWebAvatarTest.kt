package com.boxlabs.hexdroid

import java.util.Base64
import java.security.SecureRandom
import org.junit.Assert.*
import org.junit.Test

class CurrentWebAvatarTest {
    private val fresh = "https://chat-avatars.chateagratis.net/avatar/Chat/Owner/current.png"
    private fun gecos(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
    private fun session(host: String) = IrcSession(IrcConfig(host=host,port=6697,useTls=true,
        allowInvalidCerts=false,nick="VisibleNick",altNick=null,username="u",realname="Normal"),SecureRandom())
    private fun line(s: String) = IrcParser().parse(s)!!
    @Test fun modernFirstFieldWinsOverLegacyPhotoAndNormalNamesStayIntact() {
        assertEquals(fresh,webPhotoFromGecos(gecos("$fresh|F|30|/old.png"))?.url)
        assertEquals("https://chat-avatars.chateagratis.net/old.png",webPhotoFromGecos(gecos("#|F|30|/old.png"))?.url)
        assertNull(webPhotoFromGecos(gecos("#|F|30|#"))?.url)
        assertNull(webPhotoFromGecos(gecos("https://evil.example/new.png|F|30|/old.png"))?.url)
        assertEquals("",displayRealname(gecos("$fresh|F|30|/old.png")))
        assertEquals("Normal real name",displayRealname("Normal real name"))
        assertNull(webPhotoFromGecos(Base64.getEncoder().encodeToString(byteArrayOf(0xc3.toByte(),0x28))))
    }
    @Test fun serviceHintRequiresAccountAndPreservesMetadataPriorityAndWithdrawal() {
        var d=AccountAvatarDirectory().metadata("Nick","saved-avatar",fresh.replace("current","old"),"rfc1459")
            .metadata("Nick","service-avatar",fresh,"rfc1459")
        assertNull(d.url("Nick","rfc1459"))
        d=d.bind("Nick","Account","rfc1459")
        assertEquals(fresh,d.url("Nick","rfc1459"))
        d=d.rename("Nick","Other","rfc1459")
        assertEquals(fresh,d.url("Other","rfc1459"))
        val authoritative=fresh.replace("current","metadata")
        d=d.metadata("Other","avatar",authoritative,"rfc1459")
        assertEquals(authoritative,d.url("Other","rfc1459"))
        d=d.metadata("Other","avatar","","rfc1459")
        assertNull(d.url("Other","rfc1459"))
        assertNull(d.metadata("Other","service-avatar",fresh,"rfc1459").url("Other","rfc1459"))
        assertNull(d.bind("Other","*","rfc1459").url("Other","rfc1459"))
        assertNull(AccountAvatarDirectory().bind("Other","Account","rfc1459").url("Other","rfc1459"))
    }
    @Test fun metadataWaitsForCompanionAcksAndSupportsPatchedSojuOnlyOnChatZona() {
        val s=session("irc.chatzona.org")
        val requested=s.onMessage(line(":srv CAP * LS :draft/metadata-2 batch standard-replies soju.im/bouncer-networks"))
            .filterIsInstance<IrcAction.Send>().joinToString(" ") { it.line }
        assertTrue(requested.contains("standard-replies"))
        s.onMessage(line(":srv CAP * ACK :draft/metadata-2"))
        assertFalse(s.metadataReady)
        assertNull(s.takeMetadataSubLine())
        s.onMessage(line(":srv CAP * ACK :batch"))
        assertNull(s.takeMetadataSubLine())
        s.onMessage(line(":srv CAP * ACK :standard-replies"))
        assertTrue(s.metadataReady)
        assertTrue(s.userMetadata)
        assertTrue(s.takeMetadataSubLine()!!.contains("SUB avatar"))
        val ordinary=session("bouncer.example")
        ordinary.onMessage(line(":srv CAP * LS :draft/metadata-2 soju.im/bouncer-networks"))
        ordinary.onMessage(line(":srv CAP * ACK :draft/metadata-2"))
        assertFalse(ordinary.userMetadata)
        assertEquals("METADATA * SUB soju.im/muted",ordinary.takeMetadataSubLine())
    }
    @Test fun rawCredentialsAreRedactedWithoutChangingNormalServiceMessages() {
        val token="eyJhbGciOiJSUzI1NiJ9.eyJuYW1lIjoiQWNjb3VudCJ9.signature"
        val raw=":Nick!service@server PRIVMSG Me :$token"
        assertFalse(redactRawLine(raw).contains(token))
        assertTrue(redactRawLine(raw).contains("<credencial oculta>"))
        assertEquals(":Nick!u@h NOTICE Me :Welcome",redactRawLine(":Nick!u@h NOTICE Me :Welcome"))
        assertFalse(redactRawLine("LOGIN Account secret").contains("secret"))
    }
}
