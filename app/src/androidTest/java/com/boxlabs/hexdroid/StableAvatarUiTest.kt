package com.boxlabs.hexdroid

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.boxlabs.hexdroid.connection.ProxyType
import com.boxlabs.hexdroid.data.SettingsRepository
import com.boxlabs.hexdroid.ui.*
import com.boxlabs.hexdroid.ui.theme.HexDroidIRCTheme
import kotlinx.collections.immutable.persistentListOf
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class StableAvatarUiTest {
    @get:Rule val compose=createComposeRule()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    @Composable private fun Chat(state:UiState) {
        ChatScreen(state,onSelectBuffer={},onSend={},onDisconnect={},onReconnect={},onExit={},onToggleBufferList={},onToggleNickList={},onToggleChannelsOnly={},onWhois={},
            onIgnoreNick={_,_->},onUnignoreNick={_,_->},onIgnoreNotifications={_,_->},onUnignoreNotifications={_,_->},onRefreshNicklist={},onRefreshChannelModes={},
            onOpenList={},onOpenSettings={},onOpenNetworks={},onSysInfo={},onAbout={},onUpdateSettings={})
    }
    @Test fun otherUsersMetadataDoesNotReloadVisiblePhotosAndOnlyChangedSourceReloads() {
        val id="stable-photo-demo";val key="$id::Alice"
        val profile=SettingsRepository(context).defaultNetworks().first().copy(id=id,host="irc.chatzona.org",proxyType=ProxyType.NONE)
        val alice="https://chat-avatars.chateagratis.net/alice.png";val bob="https://chat-avatars.chateagratis.net/bob.png"
        val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888).asImageBitmap();val calls=CopyOnWriteArrayList<String>()
        val loader:suspend(String,Long)->androidx.compose.ui.graphics.ImageBitmap?={url,_->calls+=url;bitmap}
        var state by mutableStateOf(UiState(networks=listOf(profile),activeNetworkId=id,selectedBuffer=key,
            buffers=mapOf(key to UiBuffer("Alice",log=BufferLog(messages=persistentListOf(UiMessage(1,System.currentTimeMillis(),"Alice","uno"),UiMessage(2,System.currentTimeMillis(),"Bob","dos"))))),
            connections=mapOf(id to NetConnState(myNick="OwnNick",avatarUrls=mapOf("alice" to alice,"bob" to bob),accountAvatars=AccountAvatarDirectory().bind("Alice","a","rfc1459").bind("Bob","b","rfc1459").metadata("Alice","avatar",alice,"rfc1459").metadata("Bob","avatar",bob,"rfc1459"))),
            settings=UiSettings(imagePreviewsEnabled=true,imagePreviewsWifiOnly=false,chatZonaAvatarsEnabled=true,chatZonaAvatarsInMessages=true),showBufferList=false,showNickList=false))
        compose.setContent { CompositionLocalProvider(LocalAvatarLoader provides loader) { HexDroidIRCTheme { Chat(state) } } }
        compose.waitUntil(5000) { calls.contains(alice) && calls.contains(bob) };compose.waitForIdle()
        val initial=calls.toList()
        compose.runOnIdle { state=state.copy(connections=mapOf(id to state.connections[id]!!.copy(accountAvatars=state.connections[id]!!.accountAvatars.bind("Carol","c","rfc1459").metadata("Carol","avatar","https://chat-avatars.chateagratis.net/carol.png","rfc1459"),avatarRevision=1,avatarUrls=state.connections[id]!!.avatarUrls+("carol" to "https://chat-avatars.chateagratis.net/carol.png")))) }
        compose.waitForIdle();assertEquals(initial,calls.toList())
        val updated="https://chat-avatars.chateagratis.net/alice-new.png"
        compose.runOnIdle { state=state.copy(connections=mapOf(id to state.connections[id]!!.copy(accountAvatars=state.connections[id]!!.accountAvatars.metadata("Alice","avatar",updated,"rfc1459"),avatarRevision=2,avatarUrls=state.connections[id]!!.avatarUrls+("alice" to updated)))) }
        compose.waitUntil(5000) { calls.contains(updated) };compose.waitForIdle()
        assertEquals(initial.count { it==bob },calls.count { it==bob })
    }
    @Test fun thumbnailsDoNotPollOrBlankAnExistingPhotoWhenRefreshFails() {
        val calls=java.util.concurrent.atomic.AtomicInteger();var token by mutableIntStateOf(0)
        val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888).asImageBitmap()
        val loader:suspend(String,Long)->androidx.compose.ui.graphics.ImageBitmap?={_,_->if(calls.incrementAndGet()==1)bitmap else null}
        compose.setContent { CompositionLocalProvider(LocalAvatarLoader provides loader) { HexDroidIRCTheme {
            AvatarThumbnail("https://chat-avatars.chateagratis.net/stable.png","Nick",Modifier,refreshToken=token,refreshEveryMs=20L,onOpen={})
        } } }
        compose.waitUntil(5000) { calls.get()==1 };compose.waitForIdle()
        val description=context.getString(R.string.dreams_expand_avatar,"Nick")
        compose.onNodeWithContentDescription(description).assertExists()
        compose.mainClock.advanceTimeBy(2000);compose.waitForIdle();assertEquals(1,calls.get())
        compose.runOnIdle { token++ };compose.waitUntil(5000) { calls.get()==2 };compose.waitForIdle()
        compose.onNodeWithContentDescription(description).assertExists()
    }
    @Test fun oldSavedTabsAreDisabledOnceAndLaterUserChoicesArePreserved() {
        val repo=SettingsRepository(context)
        val parse=SettingsRepository::class.java.getDeclaredMethod("parseSettings",String::class.java).apply { isAccessible=true }
        assertFalse(UiSettings().networkTabsAtBottom)
        assertFalse((parse.invoke(repo,"{\"chatDefaultsVersion\":2,\"networkTabsAtBottom\":true}") as UiSettings).networkTabsAtBottom)
        assertTrue((parse.invoke(repo,"{\"chatDefaultsVersion\":3,\"networkTabsAtBottom\":true}") as UiSettings).networkTabsAtBottom)
    }
    @Test fun returningToForegroundRevalidatesWithoutPollingOrBlanking() {
        val owner=object : androidx.lifecycle.LifecycleOwner {
            val registry=androidx.lifecycle.LifecycleRegistry(this)
            override val lifecycle: androidx.lifecycle.Lifecycle get()=registry
        }
        compose.runOnUiThread { owner.registry.currentState=androidx.lifecycle.Lifecycle.State.RESUMED }
        val calls=java.util.concurrent.atomic.AtomicInteger()
        val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888).asImageBitmap()
        val loader:suspend(String,Long)->androidx.compose.ui.graphics.ImageBitmap?={_,_->calls.incrementAndGet();bitmap}
        compose.setContent {
            CompositionLocalProvider(LocalAvatarLoader provides loader,androidx.lifecycle.compose.LocalLifecycleOwner provides owner) {
                AvatarThumbnail("https://chat-avatars.chateagratis.net/resume.png","Nick",onOpen={})
            }
        }
        compose.waitUntil(5000) { calls.get()==1 };compose.waitForIdle()
        compose.mainClock.advanceTimeBy(120_000);compose.waitForIdle()
        assertEquals(1,calls.get())
        compose.runOnIdle { owner.registry.currentState=androidx.lifecycle.Lifecycle.State.STARTED }
        compose.runOnIdle { owner.registry.currentState=androidx.lifecycle.Lifecycle.State.RESUMED }
        compose.waitUntil(5000) { calls.get()==2 }
        compose.onNodeWithContentDescription(context.getString(R.string.dreams_expand_avatar,"Nick")).assertExists()
    }
    @Test fun viewerRefreshCanFollowANewPublishedUrlWhileRemainingOpen() {
        val old="https://chat-avatars.chateagratis.net/avatar/Chat/Account/old.png"
        val current=old.replace("old.png","current.png")
        var url by mutableStateOf(old)
        val calls=CopyOnWriteArrayList<String>()
        val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888).asImageBitmap()
        compose.setContent { AvatarViewer(url,"Nick",onDismiss={},
            load={ source,_ -> calls+=source;bitmap },onRefreshSource={ url=current }) }
        compose.waitUntil(5000) { calls.contains(old) }
        compose.onNodeWithText("Actualizar foto").performClick()
        compose.waitUntil(5000) { calls.contains(current) }
        compose.onNodeWithTag("avatar-viewer").assertExists()
        compose.onNodeWithTag("avatar-full-image").assertExists()
    }

    @Test fun profilePreviewKeepsItsPhotoWhenRefreshFails() {
        val calls=java.util.concurrent.atomic.AtomicInteger()
        val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888).asImageBitmap()
        val loader:suspend(String,Long)->androidx.compose.ui.graphics.ImageBitmap?={_,_->if(calls.incrementAndGet()==1) bitmap else null}
        compose.setContent {
            CompositionLocalProvider(LocalAvatarLoader provides loader) {
                ProfileAvatarField("https://chat-avatars.chateagratis.net/profile.png",{},downloadsAllowed=true)
            }
        }
        compose.waitUntil(5000) { calls.get()==1 }
        compose.onNodeWithTag("profile-avatar-preview").assertExists()
        compose.onNodeWithTag("profile-avatar-refresh").performClick()
        compose.waitUntil(5000) { calls.get()==2 };compose.waitForIdle()
        compose.onNodeWithTag("profile-avatar-preview").assertExists()
    }

}
