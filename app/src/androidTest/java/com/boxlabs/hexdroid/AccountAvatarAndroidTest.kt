package com.boxlabs.hexdroid

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.boxlabs.hexdroid.data.SettingsRepository
import com.boxlabs.hexdroid.data.ChannelPrefs
import com.boxlabs.hexdroid.data.ChannelPrefsCodec
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AccountAvatarAndroidTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val current="https://chat-avatars.chateagratis.net/avatar/Chat/AccountOwner/published-file-a.png"
    @Test fun publishedPhotoTracksVerifiedAccountAndLogoutDeletionAndReconnectClearItsUse()=runBlocking {
        val repo=SettingsRepository(context);val holder=ViewModelStore()
        lateinit var vm:IrcViewModel
        withContext(Dispatchers.Main) { vm=IrcViewModel(repo,context);holder.put("avatars",vm) }
        try {
            withTimeout(10000) { vm.state.first { it.settingsLoaded && it.networks.isNotEmpty() } }
            val profile=repo.defaultNetworks().first().copy(id="account-avatar-test",autoConnect=false)
            withContext(Dispatchers.Main) {
                vm._state.update { it.copy(networks=listOf(profile),
                    connections=mapOf(profile.id to NetConnState(connected=true,myNick="VisibleNick")),
                    profileAvatarUrls=mapOf(profile.id to "https://chat-avatars.chateagratis.net/avatar/Chat/VisibleNick.png")) }
                vm.handleEvent(profile.id,IrcEvent.MetadataChanged("VisibleNick","avatar","*",current))
                assertNull(vm.state.value.connections.getValue(profile.id).accountAvatars.url("VisibleNick","rfc1459"))
                vm.handleEvent(profile.id,IrcEvent.AccountChanged("VisibleNick","account"))
                assertEquals(current,vm.state.value.connections.getValue(profile.id).accountAvatars.url("VisibleNick","rfc1459"))
                vm.handleEvent(profile.id,IrcEvent.MetadataChanged("VisibleNick","avatar","*",""))
                assertNull(vm.state.value.connections.getValue(profile.id).accountAvatars.url("VisibleNick","rfc1459"))
                vm.handleEvent(profile.id,IrcEvent.MetadataChanged("VisibleNick","avatar","*",current))
                vm.handleEvent(profile.id,IrcEvent.AccountChanged("VisibleNick","*"))
                assertNull(vm.state.value.connections.getValue(profile.id).accountAvatars.url("VisibleNick","rfc1459"))
                vm.handleEvent(profile.id,IrcEvent.AccountChanged("VisibleNick","account"))
                vm.handleEvent(profile.id,IrcEvent.MetadataChanged("VisibleNick","avatar","*",current))
                vm.handleEvent(profile.id,IrcEvent.Disconnected("test"))
                assertNull(vm.state.value.connections.getValue(profile.id).myAccount)
                assertTrue(vm.state.value.connections.getValue(profile.id).accountAvatars.accounts.isEmpty())
            }
        } finally { withContext(Dispatchers.Main) { holder.clear() } }
    }
    private fun png(width:Int,height:Int,color:Int)=ByteArrayOutputStream().also { out ->
        Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG,100,out)
    }.toByteArray()
    private class Connection(url:URL,val bytes:ByteArray,val gate:CountDownLatch?=null):HttpURLConnection(url) {
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy()=false
        override fun getResponseCode()=200
        override fun getContentLengthLong()=bytes.size.toLong()
        override fun getInputStream():ByteArrayInputStream {
            check(Looper.myLooper()!=Looper.getMainLooper())
            check(gate?.await(10,TimeUnit.SECONDS)!=false)
            return ByteArrayInputStream(bytes)
        }
    }
    @Test fun decodingKeepsFullThumbnailQualityAndProportionsOffTheMainThread()=runBlocking {
        val original=RemoteBitmaps.connectionFactory;val bytes=png(160,80,Color.BLUE);val scope="quality-"+System.nanoTime()
        RemoteBitmaps.connectionFactory={ target -> Connection(target,bytes) }
        try {
            val image=RemoteBitmaps.fetch(current,scope=scope)!!
            assertEquals(96,image.width);assertEquals(48,image.height)
        } finally { RemoteBitmaps.connectionFactory=original;RemoteBitmaps.invalidateScope(scope) }
    }
    @Test fun obsoleteAccountDownloadCannotRepopulateCacheAfterUrlChange()=runBlocking {
        val original=RemoteBitmaps.connectionFactory
        val release=CountDownLatch(1);val entered=CountDownLatch(1)
        val network="late-account-"+System.nanoTime();val oldScope=network+"\u0000account\u00001"
        RemoteBitmaps.connectionFactory={ target -> entered.countDown();Connection(target,png(8,8,Color.RED),release) }
        try {
            val old=async(Dispatchers.IO) { RemoteBitmaps.fetch(current,scope=oldScope) }
            assertTrue(withContext(Dispatchers.IO) { entered.await(5,TimeUnit.SECONDS) })
            RemoteBitmaps.invalidateScope(network+"\u0000account")
            release.countDown()
            assertNull(old.await());assertNull(RemoteBitmaps.cached(current,scope=oldScope))
        } finally { release.countDown();RemoteBitmaps.connectionFactory=original;RemoteBitmaps.invalidateScope(network) }
    }
    @Test fun avatarWithdrawalSurvivesReconnectionAndOnlyANewAnnouncementRestoresThePhoto() {
        val net="withdrawal-"+System.nanoTime();val journal=AvatarWithdrawalJournal(context)
        try {
            journal.record(net,"account",AccountAvatarPhoto(mapOf("avatar" to "")))
            val reconnected=AccountAvatarDirectory(photos=AvatarWithdrawalJournal(context).seed(net))
                .bind("DifferentNick","account","rfc1459").metadata("DifferentNick","web",current,"rfc1459")
            assertNull(reconnected.url("DifferentNick","rfc1459"))
            val updated=reconnected.metadata("DifferentNick","avatar",current,"rfc1459")
            assertEquals(current,updated.url("DifferentNick","rfc1459"))
            journal.record(net,"account",updated.photos.getValue("account"))
            assertTrue(AvatarWithdrawalJournal(context).seed(net).isEmpty())
        } finally { journal.forgetNetwork(net) }
    }

    @Test fun registeredModerationPreferencesRoundTripPerRoomWithoutChangingOtherNetworks() {
        val a=ChannelPrefs(serviceModeration=true,moderationService="Chan",
            moderationTemplates=mapOf("OP" to "OP {channel} {nick}"))
        val restored=ChannelPrefsCodec.decode(ChannelPrefsCodec.encode(mapOf("network-a::#room" to a,"network-b::#room" to ChannelPrefs(muted=true))))
        assertEquals(a,restored["network-a::#room"])
        assertFalse(restored.getValue("network-b::#room").serviceModeration)
        assertTrue(restored.getValue("network-b::#room").muted)
    }
    @Test fun urlInvalidationFindsNestedAccountScopesAndKeepsOtherNetworks()=runBlocking {
        val original=RemoteBitmaps.connectionFactory
        val network="nested-avatar-"+System.nanoTime();val other=network+"-other"
        val a=network+"\u0000account\u00001";val b=other+"\u0000account\u00001"
        val bytes=png(160,80,Color.BLUE)
        RemoteBitmaps.connectionFactory={ target -> Connection(target,bytes) }
        try {
            assertNotNull(RemoteBitmaps.fetch(current,fullSize=true,scope=a))
            assertNotNull(RemoteBitmaps.fetch(current,fullSize=true,scope=b))
            RemoteBitmaps.invalidate(current,network)
            assertNull(RemoteBitmaps.cached(current,scope=a))
            assertNull(RemoteBitmaps.cached(current,fullSize=true,scope=a))
            assertNotNull(RemoteBitmaps.cached(current,scope=b))
            assertNotNull(RemoteBitmaps.cached(current,fullSize=true,scope=b))
            RemoteBitmaps.invalidate(current)
            assertNull(RemoteBitmaps.cached(current,scope=b))
            assertNull(RemoteBitmaps.cached(current,fullSize=true,scope=b))
        } finally { RemoteBitmaps.connectionFactory=original;RemoteBitmaps.invalidateScope(network);RemoteBitmaps.invalidateScope(other) }
    }
    @Test fun urlInvalidationRejectsLateDownloadInsideNestedAccountScope()=runBlocking {
        val original=RemoteBitmaps.connectionFactory
        val release=CountDownLatch(1);val entered=CountDownLatch(1)
        val network="nested-late-"+System.nanoTime();val scope=network+"\u0000account\u00001"
        RemoteBitmaps.connectionFactory={ target -> entered.countDown();Connection(target,png(8,8,Color.RED),release) }
        try {
            val old=async(Dispatchers.IO) { RemoteBitmaps.fetch(current,scope=scope) }
            assertTrue(withContext(Dispatchers.IO) { entered.await(5,TimeUnit.SECONDS) })
            RemoteBitmaps.invalidate(current,network)
            release.countDown()
            assertNull(old.await())
            assertNull(RemoteBitmaps.cached(current,scope=scope))
        } finally { release.countDown();RemoteBitmaps.connectionFactory=original;RemoteBitmaps.invalidateScope(network) }
    }
    @Test fun fullSizeFreshnessRevalidatesSameUrlWithoutLosingQualityOrThumbnail()=runBlocking {
        val original=RemoteBitmaps.connectionFactory
        val scope="large-fresh-"+System.nanoTime()
        var requests=0
        RemoteBitmaps.connectionFactory={ target -> requests++;Connection(target,png(160,80,if(requests==1) Color.RED else Color.BLUE)) }
        try {
            val first=RemoteBitmaps.fetchFresh(current,60_000L,scope,fullSize=true)!!
            assertEquals(160,first.width);assertEquals(80,first.height)
            assertEquals(Color.RED,first.getPixel(0,0));assertEquals(1,requests)
            assertSame(first,RemoteBitmaps.fetchFresh(current,60_000L,scope,fullSize=true))
            assertEquals(1,requests)
            val next=RemoteBitmaps.fetchFresh(current,0L,scope,fullSize=true)!!
            assertEquals(2,requests)
            assertEquals(160,next.width);assertEquals(80,next.height)
            assertEquals(Color.BLUE,next.getPixel(0,0))
            val thumbnail=RemoteBitmaps.cached(current,scope=scope)!!
            assertEquals(96,thumbnail.width);assertEquals(48,thumbnail.height)
            assertEquals(Color.BLUE,thumbnail.getPixel(0,0))
        } finally { RemoteBitmaps.connectionFactory=original;RemoteBitmaps.invalidateScope(scope) }
    }

}
