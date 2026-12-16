package com.boxlabs.hexdroid

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.boxlabs.hexdroid.ui.PhotoAccountPanel
import com.boxlabs.hexdroid.ui.theme.HexDroidIRCTheme
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PhotoAccountPanelAndroidTest {
    @get:Rule val compose=createComposeRule()
    @Test fun compactControlsRequireIrcAuthenticationAndLinkedWebAccountAndAllowRenewal()=runBlocking {
        withPhotoFixture { f ->
            compose.setContent { HexDroidIRCTheme { PhotoAccountPanel(f.net,f.vm,f.controller) } }
            compose.onNodeWithTag("photo-account-connect").assertIsEnabled()
            compose.onNodeWithTag("photo-account-change").assertIsNotEnabled()
            withContext(Dispatchers.Main) {
                f.vm.setNetConn(f.net) { it.copy(myAccount=null,
                    accountAvatars=AccountAvatarDirectory().bind(it.myNick,"*","rfc1459")) }
            }
            compose.onNodeWithTag("photo-account-connect").assertIsNotEnabled()
            assertTrue(f.transport.requests.isEmpty())
            withContext(Dispatchers.Main) {
                f.vm.setNetConn(f.net) { it.copy(myAccount="account",
                    accountAvatars=AccountAvatarDirectory().bind(it.myNick,"account","rfc1459")) }
            }
            f.login()
            compose.waitUntil(10000) { f.controller.state.value[f.net]?.busy==false }
            compose.onNodeWithTag("photo-account-refresh").assertIsEnabled()
            compose.onNodeWithTag("photo-account-change").assertIsEnabled()
            compose.onNodeWithTag("photo-account-connect").assertDoesNotExist()
            f.transport.status=401
            compose.onNodeWithTag("photo-account-refresh").performClick()
            compose.waitUntil(10000) { f.controller.state.value[f.net]?.connected==false && f.controller.state.value[f.net]?.busy==false }
            compose.onNodeWithTag("photo-account-connect").assertIsEnabled()
            compose.onNodeWithTag("photo-account-change").assertIsNotEnabled()
        }
    }
}
