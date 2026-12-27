package com.boxlabs.hexdroid

import org.junit.Assert.*
import org.junit.Test

class AccountAvatarPolicyTest {
    private val current = "https://chat-avatars.chateagratis.net/avatar/Chat/AccountOwner/published-file-a.png"
    private val newer = "https://chat-avatars.chateagratis.net/avatar/Chat/AccountOwner/published-file-b.png"
    private fun logged(nick: String = "VisibleNick") = AccountAvatarDirectory().bind(nick,"RegisteredAccount","rfc1459")
    @Test fun publishedVersionedAndLegacyMetadataUrlsAreBothAccepted() {
        assertEquals(current,currentAccountAvatarUrl(current))
        assertEquals("https://chat-avatars.chateagratis.net/avatar/Chat/VisibleNick.png?v=999999",currentAccountAvatarUrl("https://chat-avatars.chateagratis.net/avatar/Chat/VisibleNick.png?v=999999"))
        assertEquals(current,avatarRequestUrl(current,42,true))
        assertEquals(current,logged().metadata("VisibleNick","avatar",current,"rfc1459").url("VisibleNick","rfc1459"))
    }
    @Test fun unauthenticatedAndUnknownUsersNeverExposePhotosEvenWhenMetadataArrivesFirst() {
        var d = AccountAvatarDirectory().metadata("Nick","avatar",current,"rfc1459")
        assertNull(d.url("Nick","rfc1459"))
        d = d.bind("Nick","account","rfc1459")
        assertEquals(current,d.url("Nick","rfc1459"))
        d = d.bind("Nick","*","rfc1459").metadata("Nick","avatar",newer,"rfc1459")
        assertNull(d.url("Nick","rfc1459"))
    }
    @Test fun accountKeepsItsPhotoAcrossNickChangesAndReusedNicksDoNotInheritIt() {
        val original = logged().metadata("VisibleNick","avatar",current,"rfc1459")
        val changed = original.rename("VisibleNick","OtherNick","rfc1459")
        assertEquals(current,changed.url("OtherNick","rfc1459"))
        assertEquals(original.scope("red","VisibleNick","rfc1459"),changed.scope("red","OtherNick","rfc1459"))
        val reused = changed.bind("VisibleNick","DifferentAccount","rfc1459")
        assertNull(reused.url("VisibleNick","rfc1459"))
        assertEquals(current,reused.url("OtherNick","rfc1459"))
    }
    @Test fun networkAndAccountScopesAreIsolatedAndReconnectStartsUnauthenticated() {
        val a = logged().metadata("VisibleNick","avatar",current,"rfc1459")
        val b = logged().metadata("VisibleNick","avatar",newer,"rfc1459")
        assertNotEquals(a.scope("red-a","VisibleNick","rfc1459"),b.scope("red-b","VisibleNick","rfc1459"))
        assertEquals(current,a.url("VisibleNick","rfc1459"));assertEquals(newer,b.url("VisibleNick","rfc1459"))
        assertNull(AccountAvatarDirectory().url("VisibleNick","rfc1459"))
    }
    @Test fun urlChangesInvalidateOnlyThatAccountAndDeletionSuppressesEveryOlderSource() {
        var d = logged().metadata("VisibleNick","avatar-url",newer,"rfc1459").metadata("VisibleNick","avatar",current,"rfc1459")
        val before = d.scope("red","VisibleNick","rfc1459")
        d = d.metadata("VisibleNick","avatar",newer,"rfc1459")
        assertNotEquals(before,d.scope("red","VisibleNick","rfc1459"))
        d = d.metadata("VisibleNick","avatar","","rfc1459")
        assertNull(d.url("VisibleNick","rfc1459"))
        d = d.metadata("VisibleNick","avatar",current,"rfc1459").metadata("VisibleNick","avatar",null,"rfc1459",absent = true)
        assertEquals(current,d.url("VisibleNick","rfc1459"))
    }
    @Test fun secondaryMetadataNeverReloadsTheSameEffectivePhotoAndAccountsShareCurrentPublication() {
        val a = logged().metadata("VisibleNick","avatar",current,"rfc1459")
        val b = a.metadata("VisibleNick","avatar-url",newer,"rfc1459").bind("SecondSession","RegisteredAccount","rfc1459")
        assertEquals(a.scope("red","VisibleNick","rfc1459"),b.scope("red","VisibleNick","rfc1459"))
        assertEquals(current,b.url("SecondSession","rfc1459"))
    }
    @Test fun registeredModerationUsesServiceRequestsWithoutLocallyGrantingOperatorModes() {
        assertEquals("/msg Chan OP #room Alice",serviceModerationCommand("Chan",ServiceModerationAction.OP,"#room","Alice"))
        assertEquals("/msg Chan BAN #room *!*@host",serviceModerationCommand("Chan",ServiceModerationAction.BAN,"#room","*!*@host"))
        assertEquals("/msg Chan CUSTOM #room Alice",serviceModerationCommand("Chan",ServiceModerationAction.VOICE,"#room","Alice",templates = mapOf("VOICE" to "CUSTOM {channel} {nick}")))
        for (bot in listOf("Chan\r\nOPER x","bad nick")) {
            try { serviceModerationCommand(bot,ServiceModerationAction.OP,"#room","Alice");fail("injected service request") } catch (_: IllegalArgumentException) { }
        }
    }
}
