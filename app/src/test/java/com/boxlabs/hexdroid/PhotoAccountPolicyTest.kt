package com.boxlabs.hexdroid

import org.junit.Assert.*
import org.junit.Test

class PhotoAccountPolicyTest {
    private val state="a".repeat(48)
    private val token="eyJhbGciOiJSUzI1NiJ9.payload.signature"
    @Test fun oauthCallbackChecksExactOriginPathStateAndUniqueFields() {
        val callback=PHOTO_ACCOUNT_CALLBACK+"#access_token="+photoEncode(token)+"&state="+state
        assertEquals(token,photoCallbackToken(callback,state))
        assertNull(photoCallbackToken(callback,"b".repeat(48)))
        assertNull(photoCallbackToken(callback+"&state="+state,state))
        assertNull(photoCallbackToken(callback+"&access_token=other",state))
        assertNull(photoCallbackToken(callback.replace("https:","http:"),state))
        assertNull(photoCallbackToken(callback.replace("chat.chateagratis.net","chat.chateagratis.net.evil.example"),state))
        assertNull(photoCallbackToken(callback.replace("/redirect.html","/other.html"),state))
        assertNull(photoCallbackToken(callback.replace("payload.signature","payload%0D%0Asignature"),state))
        assertFalse(photoBearerValid("a\r\nAuthorization: other"))
    }
    @Test fun authorizationOnlyUsesTheVerifiedOfficialFlowAndBlocksUnsafeNavigation() {
        val url=photoAuthorizationUrl(state)
        assertTrue(url.startsWith(PHOTO_ACCOUNT_ORIGIN+"/login/oauth/authorize?"))
        assertTrue(url.contains("response_type=token"))
        assertTrue(url.contains("redirect_uri="+photoEncode(PHOTO_ACCOUNT_CALLBACK)))
        assertFalse(url.contains("password"))
        assertTrue(photoLoginNavigation(url))
        assertFalse(photoLoginNavigation("https://login.chateagratis.net.evil.example/login"))
        assertFalse(photoLoginNavigation("https://user:secret@login.chateagratis.net/login"))
        assertFalse(photoLoginNavigation("file:///sdcard/photo"))
        assertFalse(photoLoginNavigation("http://login.chateagratis.net/login"))
        assertFalse(photoLoginNavigation("https://127.0.0.1/login"))
        assertTrue(photoLoginSubframe("https://challenges.cloudflare.com/widget"))
        assertFalse(photoLoginNavigation("https://challenges.cloudflare.com/widget"))
        assertFalse(photoLoginSubframe("file:///sdcard/private"))
        assertFalse(photoLoginSubframe("intent://other-app"))
        assertFalse(photoLoginSubframe("http://insecure.example/frame"))
        assertFalse(photoLoginNavigation("https://login.chateagratis.net:8443/login"))
    }
    @Test fun cropKeepsSquareProportionsAndRejectsInvalidGeometry() {
        assertEquals(PhotoCropRect(250,0,500),photoCropRect(1000,500,1f,.5f,.5f))
        assertEquals(PhotoCropRect(750,250,250),photoCropRect(1000,500,2f,1f,1f))
        assertEquals(PhotoCropRect(0,0,1),photoCropRect(1,1,3f,0f,0f))
        for (zoom in listOf(0f,4f,Float.NaN,Float.POSITIVE_INFINITY)) {
            try { photoCropRect(1000,500,zoom,.5f,.5f);fail("Invalid zoom accepted") } catch (_: IllegalArgumentException) {}
        }
        assertTrue(photoProfileNameValid("B||ueSky"))
        assertTrue(photoProfileNameValid("[Account]"))
        assertFalse(photoProfileNameValid("other/account"))
        assertFalse(photoProfileNameValid("other\naccount"))
        assertEquals("account",photoAccountName("AcCoUnT"))
    }
    @Test fun photoSessionIdentityIsStableAcrossNickChangesAndSeparatedByNetworkHostAndAccount() {
        val identity=ownAvatarIdentity("network","IRC.CHATZONA.ORG.","Account")
        assertEquals(identity,ownAvatarIdentity("network","irc.chatzona.org","ACCOUNT"))
        assertNotEquals(identity,ownAvatarIdentity("other","irc.chatzona.org","account"))
        assertNotEquals(identity,ownAvatarIdentity("network","irc.other.example","account"))
        assertNotEquals(identity,ownAvatarIdentity("network","irc.chatzona.org","other"))
        val a=photoState();val b=photoState()
        assertEquals(48,a.length);assertNotEquals(a,b)
        assertTrue(a.matches(Regex("[a-f0-9]{48}")))
    }
}
