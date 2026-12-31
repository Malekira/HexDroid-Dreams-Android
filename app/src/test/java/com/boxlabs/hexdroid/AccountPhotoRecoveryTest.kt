package com.boxlabs.hexdroid

import org.junit.Assert.*
import org.junit.Test

class AccountPhotoRecoveryTest {
    @Test fun vicioProviderUsesAuthenticatedAccountAcrossNickChangesAndNeverAnotherNetwork() {
        val expected = "https://www.viciochat.org/auth/assets/uploads/users/6384e2b2184bcbf58eccf10ca7a6563c"
        var d = AccountAvatarDirectory(providerHost = "irc.viciochat.org")
        assertNull(d.url("VisibleNick","rfc1459"))
        d = d.bind("VisibleNick","ALIce","rfc1459")
        assertEquals(expected,d.url("VisibleNick","rfc1459"))
        val scope = d.scope("net","VisibleNick","rfc1459")
        d = d.rename("VisibleNick","DifferentNick","rfc1459")
        assertEquals(expected,d.url("DifferentNick","rfc1459"))
        assertEquals(scope,d.scope("net","DifferentNick","rfc1459"))
        assertNull(d.copy(providerHost = "irc.other.example").url("DifferentNick","rfc1459"))
        assertNull(networkAccountAvatarUrl("viciochat.org.evil.example","Alice"))
        assertEquals("https://chat-avatars.chateagratis.net/avatar/Chat/Alice.png",networkAccountAvatarUrl("irc.chatzona.org","Alice"))
        assertNull(d.bind("DifferentNick","*","rfc1459").url("DifferentNick","rfc1459"))
    }
    @Test fun metadataOverridesTheProviderAndOnlyExplicitWithdrawalDisablesThePhoto() {
        val published = "https://www.viciochat.org/new.jpg"
        var d = AccountAvatarDirectory(providerHost = "irc.viciochat.org").bind("[Nick]","Alice","rfc1459")
        d = d.metadata("{nick}","avatar",published,"rfc1459")
        assertEquals(published,d.url("[Nick]","rfc1459"))
        assertEquals(published,d.metadata("[Nick]","avatar",null,"rfc1459",absent = true).url("[Nick]","rfc1459"))
        d = d.metadata("[Nick]","avatar","","rfc1459")
        assertNull(d.url("{nick}","rfc1459"))
        assertNull(d.rename("[Nick]","Other","rfc1459").url("Other","rfc1459"))
        assertEquals("www.viciochat.org",networkAvatarAllowedHost("IRC.VICIOCHAT.ORG.",DEFAULT_AVATAR_TEMPLATE))
        assertTrue(automaticAvatarAllowed(networkAccountAvatarUrl("irc.viciochat.org","Alice")!!,"www.viciochat.org"))
        assertFalse(automaticAvatarAllowed("https://evil.example/a.png","www.viciochat.org"))
        val permitted = networkAvatarAllowedHost("irc.viciochat.org","https://photos.example/{nick}.png","https://chosen.example/my.png")
        assertTrue(automaticAvatarAllowed("https://photos.example/a.png",permitted))
        assertTrue(automaticAvatarAllowed("https://chosen.example/my.png",permitted))
        assertTrue(automaticAvatarAllowed(networkAccountAvatarUrl("viciochat.org","Alice")!!,permitted))
        assertFalse(automaticAvatarAllowed("https://chosen.example.evil/my.png",permitted))
    }
    @Test fun refreshVersionsOnlyTheKnownMutableProviderNotChatZonaVersionedFiles() {
        val provider = networkAccountAvatarUrl("viciochat.org","Alice")!!
        assertEquals(provider + "?v=2",avatarRequestUrl(provider,120000,false))
        assertEquals(provider + "?v=120001",avatarRequestUrl(provider,120001,true))
        val published = "https://chat-avatars.chateagratis.net/avatar/Chat/Owner/current.png?v=published"
        assertEquals(published,avatarRequestUrl(published,120001,true))
        assertNotEquals(ownAvatarIdentity("net","irc.one","Alice"),ownAvatarIdentity("net","irc.two","Alice"))
        assertEquals(ownAvatarIdentity("net","IRC.ONE.","ALICE"),ownAvatarIdentity("net","irc.one","alice"))
    }
    @Test fun tabCyclesRoomMatchesBeforeContactsAndDeduplicatesWithIrcCaseMapping() {
        val pool = roomThenContactNicks(listOf("@Alzo","+[Person]"),listOf("Alfa","{person}"),"rfc1459")
        assertEquals(listOf("Alzo","[Person]","Alfa"),pool)
        val first = advanceNickCompletion("/notice Al",10,pool,null,preserveOrder = true)!!
        assertEquals("/notice Alzo ",first.text)
        val second = advanceNickCompletion(first.text,first.cursor,pool,first,preserveOrder = true)!!
        assertEquals("/notice Alfa ",second.text)
        val previous = advanceNickCompletion(second.text,second.cursor,pool,second,backwards = true,preserveOrder = true)!!
        assertEquals("/notice Alzo ",previous.text)
        assertEquals(listOf("[A]","{A}"),roomThenContactNicks(listOf("[A]"),listOf("{A}"),"ascii"))
    }
}
