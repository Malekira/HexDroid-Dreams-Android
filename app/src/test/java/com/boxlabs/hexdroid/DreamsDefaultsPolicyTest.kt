package com.boxlabs.hexdroid
import org.junit.Assert.*
import org.junit.Test
class DreamsDefaultsPolicyTest {
    @Test fun defaultChatIsQuietAndAvatarsAreVisible() {
        val s=UiSettings()
        assertTrue(s.hideJoins && s.hideParts && s.hideQuits && s.hideNickChanges)
        assertTrue(s.hideTopicChanges && s.hideKicks && s.hideModeChanges && s.hideAwayNotify)
        assertTrue(s.hideTopicOnEntry && s.hideMotdOnConnect && s.hideConnectionEvents)
        assertTrue(s.chatZonaAvatarsEnabled && s.chatZonaAvatarsInMessages && s.askAvatarWebLogin)
        assertTrue(s.welcomeCompleted)
        assertEquals(INTRO_TOUR_VERSION,s.introTourSeenVersion)
        assertFalse(s.copy(hideJoins=false).hideJoins)
    }
    @Test fun webLoginBelongsToTheNetworkProvider() {
        assertEquals(WebAvatarService.CHATZONA,avatarNetworkPolicy("irc.chatzona.org").webAccount)
        assertNull(avatarNetworkPolicy("irc.other.example").webAccount)
        assertNull(avatarNetworkPolicy("irc.chatzona.org.attacker.example").webAccount)
        assertEquals(AvatarNetworkKind.IRC_METADATA,avatarNetworkPolicy("irc.other.example").kind)
    }
}
