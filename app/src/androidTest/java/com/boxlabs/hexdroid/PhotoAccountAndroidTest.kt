package com.boxlabs.hexdroid

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.boxlabs.hexdroid.data.SecretStore
import com.boxlabs.hexdroid.data.SettingsRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class PhotoTestTransport: PhotoTransport {
    data class Request(val path: String,val body: ByteArray?,val type: String?)
    val requests=CopyOnWriteArrayList<Request>()
    @Volatile var avatar="https://chat-avatars.chateagratis.net/avatar/Chat/Account/current.png"
    @Volatile var name="Account"
    @Volatile var status=200
    @Volatile var beforeAccount: (() -> Unit)?=null
    @Volatile var onMain=false
    val uploaded="https://chat-avatars.chateagratis.net/avatar/Chat/Account/upload-result.png"
    val canonical="https://chat-avatars.chateagratis.net/avatar/Chat/Account/canonical-result.png"
    override fun request(path: String,token: String,body: ByteArray?,contentType: String?): PhotoHttpReply {
        if (android.os.Looper.myLooper()==android.os.Looper.getMainLooper()) onMain=true
        requests+=Request(path,body,contentType)
        if (status!=200) return PhotoHttpReply(status,"{}")
        val data: Any=when (path.substringBefore('?')) {
            "/api/get-account" -> {
                beforeAccount?.invoke()
                JSONObject().put("name",name).put("owner","Chat").put("avatar",avatar)
            }
            "/api/upload-resource" -> uploaded
            "/api/update-user" -> {
                avatar=canonical
                JSONObject()
            }
            else -> throw AssertionError("Unexpected endpoint")
        }
        return PhotoHttpReply(200,JSONObject().put("status","ok").put("data",data).toString())
    }
}
internal class PhotoTestFixture(val vm: IrcViewModel,val net: String,val store: SecretStore,
    val transport: PhotoTestTransport,val controller: PhotoAccountController) {
    val token="photo-account-test-"+System.nanoTime()
    val identity get()=ownAvatarIdentity(net,"irc.chatzona.org","account")
    suspend fun until(check: () -> Boolean) = withTimeout(10000) { while (!check()) delay(20) }
    suspend fun login() {
        withContext(Dispatchers.Main) {
            val intent=controller.beginLogin(net)!!
            controller.finishLogin(intent.getStringExtra("state"),token)
        }
        until { controller.state.value[net]?.busy==false && controller.state.value[net]?.connected==true }
    }
    fun client()=IrcClient(IrcConfig(host="irc.chatzona.org",port=6697,useTls=true,allowInvalidCerts=false,
        nick="Visible",altNick=null,username="u",realname="Normal"))
    fun photo()=vm.state.value.connections.getValue(net).let { it.accountAvatars.url(it.myNick,it.avatarCaseMapping) }
}
internal suspend fun withPhotoFixture(block: suspend (PhotoTestFixture)->Unit) {
    val context=InstrumentationRegistry.getInstrumentation().targetContext
    val repo=SettingsRepository(context);val holder=ViewModelStore()
    lateinit var vm:IrcViewModel
    withContext(Dispatchers.Main) { vm=IrcViewModel(repo,context);holder.put("photo-account",vm) }
    withTimeout(10000) { vm.state.first { it.settingsLoaded && it.networks.isNotEmpty() } }
    val net="web-photo-"+System.nanoTime()
    val profile=repo.defaultNetworks().first().copy(id=net,host="irc.chatzona.org",autoConnect=false,chatZonaAccount="")
    val store=SecretStore(context);val transport=PhotoTestTransport()
    val controller=PhotoAccountController(vm,PhotoAccountApi(transport),StoredPhotoTokens(store))
    val fixture=PhotoTestFixture(vm,net,store,transport,controller)
    try {
        withContext(Dispatchers.Main) {
            vm._state.update { it.copy(networks=listOf(profile),activeNetworkId=net,
                settings=it.settings.copy(chatZonaAvatarsEnabled=false),
                connections=mapOf(net to NetConnState(connected=true,myNick="Visible",myAccount="account",
                    accountAvatars=AccountAvatarDirectory().bind("Visible","account","rfc1459")))) }
            vm.runtimes[net]=IrcViewModel.NetRuntime(net,fixture.client())
        }
        block(fixture)
    } finally {
        withContext(Dispatchers.Main) { controller.onDisconnected(net);holder.clear() }
        withContext(Dispatchers.IO) { store.clearPhotoAccountToken(fixture.identity);store.clearPhotoAccountToken(fixture.identity+"-other") }
    }
}

class PhotoAccountAndroidTest {
    @Test fun specialAccountCanLoginPublishLegacyPhotoAndKeepItAfterNickChange()=runBlocking {
        withPhotoFixture { f ->
            val identity=ownAvatarIdentity(f.net,"irc.chatzona.org","b||uesky")
            try {
                f.transport.name="B||ueSky"
                f.transport.avatar="https://chat-avatars.chateagratis.net/avatar/Chat/B%7C%7CueSky.png"
                withContext(Dispatchers.Main) {
                    f.vm.setNetConn(f.net) { it.copy(myAccount="b||uesky",
                        accountAvatars=AccountAvatarDirectory(providerHost="irc.chatzona.org").bind(it.myNick,"B||ueSky","rfc1459")) }
                }
                f.login()
                assertEquals(f.transport.avatar,f.photo())
                withContext(Dispatchers.Main) { f.vm.handleEvent(f.net,IrcEvent.NickChanged("Visible","NewVisible")) }
                assertEquals(f.transport.avatar,f.photo())
                withContext(Dispatchers.Main) { f.vm.handleEvent(f.net,IrcEvent.OwnUserModes("-r")) }
                assertNull(f.photo())
                withContext(Dispatchers.Main) { f.vm.handleEvent(f.net,IrcEvent.OwnUserModes("+r")) }
                assertEquals(f.transport.avatar,f.photo())
                assertFalse(f.transport.onMain)
            } finally { withContext(Dispatchers.IO) { f.store.clearPhotoAccountToken(identity) } }
        }
    }
    @Test fun loginUsesVerifiedAccountAndEncryptedStorageAndRefreshSurvivesNickChanges()=runBlocking {
        withPhotoFixture { f ->
            f.login()
            f.until { f.photo()==f.transport.avatar }
            assertEquals(f.token,withContext(Dispatchers.IO) { SecretStore(InstrumentationRegistry.getInstrumentation().targetContext).getPhotoAccountToken(f.identity) })
            val raw=InstrumentationRegistry.getInstrumentation().targetContext.getSharedPreferences("hexdroid_secrets",0).all.toString()
            assertFalse(raw.contains(f.token))
            withContext(Dispatchers.Main) { f.vm.handleEvent(f.net,IrcEvent.NickChanged("Visible","DifferentNick")) }
            assertEquals(f.transport.avatar,f.photo())
            f.transport.avatar=f.transport.avatar.replace("current","newer")
            withContext(Dispatchers.Main) { f.controller.refresh(f.net) }
            f.until { f.photo()==f.transport.avatar && f.controller.state.value[f.net]?.busy==false }
            assertFalse(f.transport.onMain)
            assertTrue(f.transport.requests.all { it.path=="/api/get-account" })
            assertEquals(f.transport.avatar,f.vm.state.value.connections.getValue(f.net).ownMetadata["avatar"])
        }
    }
    @Test fun wrongAccountAndWrongStateNeverBindTheSessionOrPublishAPhoto()=runBlocking {
        withPhotoFixture { f ->
            withContext(Dispatchers.IO) { f.store.setPhotoAccountToken(f.identity,f.token) }
            val request=withContext(Dispatchers.Main) {
                val pending=f.controller.beginLogin(f.net)!!
                f.controller.refresh(f.net)
                pending
            }
            delay(150)
            assertTrue(f.transport.requests.isEmpty())
            assertTrue(f.controller.state.value[f.net]?.busy==true)
            withContext(Dispatchers.Main) { f.controller.finishLogin(request.getStringExtra("state")+"bad",f.token) }
            assertEquals(f.token,withContext(Dispatchers.IO) { f.store.getPhotoAccountToken(f.identity) })
            withContext(Dispatchers.IO) { f.store.clearPhotoAccountToken(f.identity) }
            f.transport.name="OtherAccount"
            withContext(Dispatchers.Main) {
                val request=f.controller.beginLogin(f.net)!!
                f.controller.finishLogin(request.getStringExtra("state"),f.token)
            }
            f.until { f.controller.state.value[f.net]?.busy==false }
            assertFalse(f.controller.state.value[f.net]?.connected==true)
            assertNull(f.photo())
            assertNull(withContext(Dispatchers.IO) { f.store.getPhotoAccountToken(f.identity) })
        }
    }
    @Test fun expiryAndUnlinkClearOnlyTheirOwnSessionWithoutDeletingThePublicAvatar()=runBlocking {
        withPhotoFixture { f ->
            f.login();f.until { f.photo()!=null }
            val public=f.photo()
            withContext(Dispatchers.IO) { f.store.setPhotoAccountToken(f.identity+"-other","another-private-session") }
            f.transport.status=401
            withContext(Dispatchers.Main) { f.controller.refresh(f.net) }
            f.until { f.controller.state.value[f.net]?.busy==false && f.controller.state.value[f.net]?.connected==false }
            assertNull(withContext(Dispatchers.IO) { f.store.getPhotoAccountToken(f.identity) })
            assertEquals("another-private-session",withContext(Dispatchers.IO) { f.store.getPhotoAccountToken(f.identity+"-other") })
            assertEquals(public,f.photo())
            f.transport.status=200;f.login()
            withContext(Dispatchers.Main) { f.controller.unlink(f.net) }
            f.until { f.controller.state.value[f.net]?.busy==false && f.controller.state.value[f.net]?.connected==false }
            assertEquals(public,f.photo())
        }
    }
    @Test fun lateAccountResponseFromPreviousConnectionIsDiscarded()=runBlocking {
        withPhotoFixture { f ->
            val started=CountDownLatch(1);val release=CountDownLatch(1)
            f.transport.beforeAccount={ started.countDown();assertTrue(release.await(8,TimeUnit.SECONDS)) }
            withContext(Dispatchers.Main) {
                val request=f.controller.beginLogin(f.net)!!
                f.controller.finishLogin(request.getStringExtra("state"),f.token)
            }
            assertTrue(withContext(Dispatchers.IO) { started.await(8,TimeUnit.SECONDS) })
            withContext(Dispatchers.Main) {
                f.vm.runtimes[f.net]=IrcViewModel.NetRuntime(f.net,f.client())
            }
            release.countDown()
            f.until { f.controller.state.value[f.net]?.busy==false }
            assertNull(f.photo())
            assertNull(withContext(Dispatchers.IO) { f.store.getPhotoAccountToken(f.identity) })
        }
    }
    @Test fun croppedUploadUpdatesTheProfileThenReadsItsCanonicalUrlAndHonorsRemoval()=runBlocking {
        withPhotoFixture { f ->
            f.login()
            val bitmap=Bitmap.createBitmap(400,200,Bitmap.Config.ARGB_8888)
            for (x in 0 until 400) for (y in 0 until 200) bitmap.setPixel(x,y,if (x<200) Color.RED else Color.BLUE)
            val out=ByteArrayOutputStream();bitmap.compress(Bitmap.CompressFormat.PNG,100,out);bitmap.recycle()
            val file=java.io.File.createTempFile("photo",".png",InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
            try {
                withContext(Dispatchers.IO) { file.writeBytes(out.toByteArray()) }
                val prepared=withContext(Dispatchers.Main) { f.controller.prepare(f.controller.snapshot(f.net),Uri.fromFile(file)) }
                val encoded=withContext(Dispatchers.IO) { encodeAccountPhoto(prepared.bitmap,1f,1f,.5f) }
                val decoded=BitmapFactory.decodeByteArray(encoded,0,encoded.size)
                assertEquals(512,decoded.width);assertEquals(512,decoded.height);assertEquals(Color.BLUE,decoded.getPixel(256,256))
                decoded.recycle()
                val oldScope=f.vm.state.value.connections.getValue(f.net).accountAvatars.scope(f.net,"Visible","rfc1459")
                withContext(Dispatchers.Main) { f.controller.upload(prepared,1f,1f,.5f) }
                f.until { f.photo()==f.transport.canonical && f.controller.state.value[f.net]?.busy==false }
                prepared.bitmap.recycle()
                val upload=f.transport.requests.single { it.path.startsWith("/api/upload-resource?") }
                assertTrue(upload.path.contains("fullFilePath=avatar%2FChat%2FAccount.png"))
                assertTrue(upload.path.contains("application=chat_gratis"))
                assertTrue(upload.type!!.startsWith("multipart/form-data; boundary="))
                val update=f.transport.requests.single { it.path.startsWith("/api/update-user?") }
                assertEquals(f.transport.uploaded,JSONObject(update.body!!.toString(Charsets.UTF_8)).getString("avatar"))
                assertNotEquals(oldScope,f.vm.state.value.connections.getValue(f.net).accountAvatars.scope(f.net,"Visible","rfc1459"))
                f.transport.avatar=""
                withContext(Dispatchers.Main) { f.controller.refresh(f.net) }
                f.until { f.photo()==null && f.controller.state.value[f.net]?.busy==false }
                assertTrue(f.vm.state.value.connections.getValue(f.net).accountAvatars.photos.getValue("account").blocksFallback())
                assertFalse(f.transport.onMain)
            } finally { file.delete() }
        }
    }
    @Test fun loginInvitationUsesAuthenticatedAccountAndDoesNotRepeatUntilReconnect()=runBlocking {
        withPhotoFixture { f ->
            withContext(Dispatchers.Main) {
                f.vm._state.update { it.copy(settings=it.settings.copy(chatZonaAvatarsEnabled=true,askAvatarWebLogin=true)) }
                f.controller.onAccountConfirmed(f.net)
            }
            f.until { f.controller.invitations.value.size==1 }
            assertEquals("account",f.controller.invitations.value.single().snapshot.account)
            assertTrue(f.transport.requests.isEmpty())
            withContext(Dispatchers.Main) {
                f.controller.dismissInvitation(f.controller.invitations.value.single().id)
                f.controller.onAccountConfirmed(f.net)
            }
            delay(100)
            assertTrue(f.controller.invitations.value.isEmpty())
            withContext(Dispatchers.Main) {
                f.controller.onDisconnected(f.net)
                f.vm.runtimes[f.net]=IrcViewModel.NetRuntime(f.net,f.client())
                f.controller.onAccountConfirmed(f.net)
            }
            f.until { f.controller.invitations.value.size==1 }
            withContext(Dispatchers.Main) { f.controller.onDisconnected(f.net) }
            assertTrue(f.controller.invitations.value.isEmpty())
        }
    }
    @Test fun disabledInvitationAndOtherNetworkNeverOpenChatZonaLogin()=runBlocking {
        withPhotoFixture { f ->
            withContext(Dispatchers.Main) {
                f.vm._state.update { it.copy(settings=it.settings.copy(chatZonaAvatarsEnabled=true,askAvatarWebLogin=false)) }
                f.controller.onAccountConfirmed(f.net)
            }
            delay(100)
            assertTrue(f.controller.invitations.value.isEmpty())
            withContext(Dispatchers.Main) {
                f.controller.onDisconnected(f.net)
                f.vm._state.update { it.copy(networks=it.networks.map { n -> if(n.id==f.net)n.copy(host="irc.other.example") else n },
                    settings=it.settings.copy(askAvatarWebLogin=true)) }
                f.controller.onAccountConfirmed(f.net)
                assertNull(f.controller.beginLogin(f.net))
            }
            assertTrue(f.controller.invitations.value.isEmpty())
            assertTrue(f.transport.requests.isEmpty())
        }
    }
    @Test fun linkedAccountAutomaticallyRefreshesOncePerConnectionAndRespectsAutomaticLoading()=runBlocking {
        withPhotoFixture { f ->
            withContext(Dispatchers.IO) { f.store.setPhotoAccountToken(f.identity,f.token) }
            withContext(Dispatchers.Main) {
                f.vm._state.update { it.copy(settings=it.settings.copy(chatZonaAvatarsEnabled=true)) }
                f.controller.onAccountConfirmed(f.net);f.controller.onAccountConfirmed(f.net)
            }
            f.until { f.photo()!=null && f.controller.state.value[f.net]?.busy==false }
            assertEquals(1,f.transport.requests.size)
            withContext(Dispatchers.Main) {
                f.controller.onDisconnected(f.net)
                f.vm.runtimes[f.net]=IrcViewModel.NetRuntime(f.net,f.client())
                f.vm.setNetConn(f.net) { it.copy(accountAvatars=AccountAvatarDirectory().bind(it.myNick,"account","rfc1459")) }
                f.vm._state.update { it.copy(settings=it.settings.copy(chatZonaAvatarsEnabled=false)) }
                f.controller.onAccountConfirmed(f.net)
            }
            delay(100);assertEquals(1,f.transport.requests.size);assertNull(f.photo())
            f.transport.avatar=f.transport.avatar.replace("current","reconnected")
            withContext(Dispatchers.Main) {
                f.vm._state.update { it.copy(settings=it.settings.copy(chatZonaAvatarsEnabled=true)) }
                f.controller.onAccountConfirmed(f.net)
            }
            f.until { f.photo()==f.transport.avatar && f.controller.state.value[f.net]?.busy==false }
            assertEquals(2,f.transport.requests.size)
        }
    }
    @Test fun jpegOrientationIsAppliedBeforeShowingAndCroppingThePhoto()=runBlocking {
        withContext(Dispatchers.IO) {
            val context=InstrumentationRegistry.getInstrumentation().targetContext
            val file=java.io.File.createTempFile("orientation",".jpg",context.cacheDir)
            try {
                val source=Bitmap.createBitmap(400,200,Bitmap.Config.ARGB_8888)
                file.outputStream().use { source.compress(Bitmap.CompressFormat.JPEG,95,it) };source.recycle()
                android.media.ExifInterface(file.absolutePath).apply {
                    setAttribute(android.media.ExifInterface.TAG_ORIENTATION,android.media.ExifInterface.ORIENTATION_ROTATE_90.toString())
                    saveAttributes()
                }
                val oriented=decodeAccountPhoto(file.readBytes())
                assertEquals(200,oriented.width);assertEquals(400,oriented.height);oriented.recycle()
            } finally { file.delete() }
        }
    }
    @Test fun invalidImagesAreRejectedAndServerReturnedLegacyUploadUrlsAreAccepted()=runBlocking {
        withContext(Dispatchers.IO) {
            try { decodeAccountPhoto(byteArrayOf(1,2,3));fail("Non-image accepted") } catch (_: PhotoAccountError) {}
            try { decodeAccountPhoto(ByteArray(5*1024*1024+1));fail("Oversized image accepted") } catch (_: PhotoAccountError) {}
            val paths=mutableListOf<String>()
            val api=PhotoAccountApi(PhotoTransport { path,_,_,_ ->
                paths+=path
                PhotoHttpReply(200,JSONObject().put("status","ok").put("data","https://chat-avatars.chateagratis.net/avatar/Chat/Account.png").toString())
            })
            assertEquals("https://chat-avatars.chateagratis.net/avatar/Chat/Account.png",api.upload("token",PhotoProfile("Account","Chat",""),byteArrayOf(1)))
            assertEquals(1,paths.size)
            assertTrue(paths.none { it.startsWith("/api/update-user") })
        }
    }
    @Test fun savedWebSessionRefreshesWithoutAnotherLoginAndIsThrottled()=runBlocking {
        withPhotoFixture { f ->
            f.login()
            f.transport.avatar=f.transport.avatar.replace("current","changed-elsewhere")
            withContext(Dispatchers.Main) {
                f.vm._state.update { it.copy(settings=it.settings.copy(chatZonaAvatarsEnabled=true)) }
                f.controller.refreshLinkedIfDue(f.net,force=true)
            }
            f.until { f.photo()==f.transport.avatar && f.controller.state.value[f.net]?.busy==false }
            val requests=f.transport.requests.size
            withContext(Dispatchers.Main) { repeat(3) { f.controller.refreshLinkedIfDue(f.net) } }
            delay(150)
            assertEquals(requests,f.transport.requests.size)
            assertFalse(f.transport.onMain)
        }
    }
    @Test fun publicIrcPhotoDoesNotRequireOrOpenAWebSession()=runBlocking {
        withPhotoFixture { f ->
            val current=f.transport.avatar
            withContext(Dispatchers.Main) {
                f.vm._state.update { it.copy(settings=it.settings.copy(chatZonaAvatarsEnabled=true,askAvatarWebLogin=false)) }
                f.vm.handleEvent(f.net,IrcEvent.MetadataChanged("Visible","avatar","*",current))
                f.controller.refreshLinkedIfDue(f.net)
            }
            delay(150)
            assertEquals(current,f.photo())
            assertTrue(f.transport.requests.isEmpty())
            assertTrue(f.controller.invitations.value.isEmpty())
            val newer=current.replace("current","new-publication")
            withContext(Dispatchers.Main) { f.vm.handleEvent(f.net,IrcEvent.MetadataChanged("Visible","avatar","*",newer)) }
            assertEquals(newer,f.photo())
        }
    }

}
