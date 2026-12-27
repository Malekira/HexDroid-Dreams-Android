package com.boxlabs.hexdroid

import com.boxlabs.hexdroid.ui.NickColors
import com.boxlabs.hexdroid.ui.nickListRoleColor
import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test

class AccountAvatarCompatibilityTest {
    private val mapping = "rfc1459"
    private val old = "https://chat-avatars.chateagratis.net/avatar/Chat/B%7C%7CueSky.png"
    private val fresh = "https://chat-avatars.chateagratis.net/avatar/Chat/B%7C%7CueSky/published.png"
    private fun directory() = AccountAvatarDirectory(providerHost="irc.chatzona.org").bind("Visible","B||ueSky",mapping)

    @Test fun fallbackUsesExactAccountSpellingAndSurvivesNickChanges() {
        val d=directory()
        assertEquals(old,d.url("Visible",mapping))
        val renamed=d.rename("Visible","Different",mapping)
        assertEquals(old,renamed.url("Different",mapping))
        assertEquals(d.scope("net","Visible",mapping),renamed.scope("net","Different",mapping))
        assertNull(renamed.url("Visible",mapping))
        assertNull(renamed.copy(providerHost="irc.other.example").url("Different",mapping))
        assertNotEquals(d.scope("a","Visible",mapping),d.scope("b","Visible",mapping))
    }
    @Test fun publishedUrlWinsAndDeletionNeverResurrectsLegacyFallback() {
        var d=directory().metadata("Visible","avatar",fresh,mapping)
        assertEquals(fresh,d.url("Visible",mapping))
        d=d.metadata("Visible","avatar",null,mapping,absent=true)
        assertEquals(fresh,d.url("Visible",mapping))
        d=d.metadata("Visible","avatar","",mapping)
        assertNull(d.url("Visible",mapping))
        assertNull(d.metadata("Visible","avatar-url",old,mapping).url("Visible",mapping))
        val restored=d.metadata("Visible","avatar",old,mapping)
        assertEquals(old,restored.url("Visible",mapping))
        assertNotEquals(d.scope("n","Visible",mapping),restored.scope("n","Visible",mapping))
    }
    @Test fun registeredFlagCannotGiveAnUnknownOrGuestAccountAPhoto() {
        assertNull(AccountAvatarDirectory(providerHost="irc.chatzona.org").registered("Visible",true,mapping).url("Visible",mapping))
        val d=directory()
        assertTrue(d.isRegistered("Visible",mapping))
        val revoked=d.registered("Visible",false,mapping)
        assertFalse(revoked.isRegistered("Visible",mapping))
        assertNull(revoked.url("Visible",mapping))
        assertNotEquals(d.scope("n","Visible",mapping),revoked.scope("n","Visible",mapping))
        assertNull(revoked.rename("Visible","Other",mapping).url("Other",mapping))
        assertEquals(old,revoked.registered("Visible",true,mapping).url("Visible",mapping))
        assertNull(d.bind("Visible","*",mapping).url("Visible",mapping))
        assertFalse(d.bind("Visible","*",mapping).isRegistered("Visible",mapping))
    }
    @Test fun registeredLavenderPreservesHigherPriorityChannelRoles() {
        val c=NetConnState(accountAvatars=directory())
        assertEquals(NickListRole.REGISTERED,nickListRole("Visible",c))
        assertEquals(NickListRole.NORMAL,nickListRole("Guest",c))
        assertEquals(NickListRole.OP,nickListRole("@Visible",c))
        assertEquals(NickListRole.VOICE,nickListRole("+Visible",c))
        assertEquals(NickListRole.BOT,nickListRole("Visible",c.copy(botNicks=setOf("visible"))))
        assertEquals(NickColors.registeredColor(0f),nickListRoleColor(NickListRole.REGISTERED,0f,Color.White))
        assertNotEquals(NickColors.registeredColor(0f),nickListRoleColor(NickListRole.OP,0f,Color.White))
    }
}
