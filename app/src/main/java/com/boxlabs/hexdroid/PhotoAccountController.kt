/* HexDreams IRC — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.boxlabs.hexdroid.connection.ProxyType
import com.boxlabs.hexdroid.data.SecretStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

internal data class PhotoAccountUi(val identity: String="",val account: String="",val connected: Boolean=false,
    val busy: Boolean=false,val message: String="",val revision: Long=0)
internal data class PhotoAccountSnapshot(val network: String,val host: String,val account: String,val client: IrcClient) {
    val identity: String get()=ownAvatarIdentity(network,host,account)
}
internal data class PhotoLoginInvitation(val id: String,val snapshot: PhotoAccountSnapshot)
internal data class PreparedAccountPhoto(val snapshot: PhotoAccountSnapshot,val bitmap: Bitmap)
internal interface PhotoTokens {
    fun read(identity: String): String?
    fun write(identity: String,token: String)
    fun clear(identity: String)
}
internal class StoredPhotoTokens(private val store: SecretStore): PhotoTokens {
    override fun read(identity: String)=store.getPhotoAccountToken(identity)
    override fun write(identity: String,token: String)=store.setPhotoAccountToken(identity,token)
    override fun clear(identity: String)=store.clearPhotoAccountToken(identity)
}
internal class PhotoAccountController(
    private val vm: IrcViewModel,
    api: WebPhotoAccountApi?=null,
    private val tokens: PhotoTokens=StoredPhotoTokens(SecretStore(vm.appContext)),
) {
    private val services=java.util.concurrent.ConcurrentHashMap<WebAvatarService,WebPhotoAccountApi>()
    private val injectedApi=api
    private fun service(s: PhotoAccountSnapshot): WebPhotoAccountApi {
        val provider=avatarNetworkPolicy(s.host).webAccount ?: throw PhotoAccountError("Esta red no dispone de login web de avatar.")
        return injectedApi ?: services.getOrPut(provider) { when(provider) { WebAvatarService.CHATZONA -> PhotoAccountApi() } }
    }
    private val invitationState=MutableStateFlow<List<PhotoLoginInvitation>>(emptyList())
    val invitations: StateFlow<List<PhotoLoginInvitation>> = invitationState
    private val invited=mutableMapOf<String,Pair<IrcClient,String>>()
    fun dismissInvitation(id: String) { invitationState.update { list -> list.filterNot { it.id==id } } }
    fun acceptInvitation(id: String): Intent? {
        val invitation=invitationState.value.firstOrNull { it.id==id } ?: return null
        dismissInvitation(id)
        return if(runCatching { verify(invitation.snapshot) }.isSuccess) beginLogin(invitation.snapshot.network) else null
    }
    private fun offerInvitation(s: PhotoAccountSnapshot) {
        if(!vm._state.value.settings.askAvatarWebLogin || runCatching { verify(s) }.isFailure) return
        val previous=invited[s.network]
        if(previous!=null && previous.first===s.client && previous.second==s.account) return
        invited[s.network]=s.client to s.account
        invitationState.update { list -> list.filterNot { it.snapshot.network==s.network } + PhotoLoginInvitation(photoState(),s) }
    }
    private val mutable=MutableStateFlow<Map<String,PhotoAccountUi>>(emptyMap())
    val state: StateFlow<Map<String,PhotoAccountUi>> = mutable
    private val jobs=mutableMapOf<String,Job>()
    private val synced=mutableMapOf<String,Pair<IrcClient,String>>()
    private val lastLinkedRefresh=mutableMapOf<String,Pair<PhotoAccountSnapshot,Long>>()
    private data class Challenge(val state: String,val snapshot: PhotoAccountSnapshot)
    private var challenge: Challenge?=null
    private var challengeTimeout: Job?=null

    fun snapshot(net: String): PhotoAccountSnapshot {
        val profile=vm._state.value.networks.firstOrNull { it.id==net }
            ?: throw PhotoAccountError("Seleccioná una red guardada.")
        if (avatarNetworkPolicy(profile.host).webAccount==null) throw PhotoAccountError("La cuenta web de fotos está disponible para ChatZona.")
        if (profile.proxyType!=ProxyType.NONE) throw PhotoAccountError("El acceso web a fotos está desactivado mientras usás proxy.")
        val conn=vm._state.value.connections[net]
        val account=conn?.accountAvatars?.account(conn.myNick,conn.avatarCaseMapping)
        val client=vm.runtimes[net]?.client
        if (conn?.connected!=true || account==null || client==null)
            throw PhotoAccountError("Identificá primero tu cuenta IRC para vincular la foto.")
        return PhotoAccountSnapshot(net,profile.host,account,client)
    }
    private fun verify(captured: PhotoAccountSnapshot) {
        val now=snapshot(captured.network)
        if (now.identity!=captured.identity || now.client!==captured.client)
            throw PhotoAccountError("La cuenta o la conexión cambió. Volvé a intentarlo.")
    }
    private fun update(s: PhotoAccountSnapshot,transform: (PhotoAccountUi)->PhotoAccountUi) {
        mutable.update { map ->
            val old=map[s.network]?.takeIf { it.identity==s.identity } ?: PhotoAccountUi(s.identity,s.account)
            map+(s.network to transform(old))
        }
    }
    fun message(net: String,text: String) {
        mutable.update { it+(net to (it[net] ?: PhotoAccountUi()).copy(message=text)) }
    }
    fun loadStatus(net: String) {
        val s=runCatching { snapshot(net) }.getOrElse { message(net,it.message.orEmpty());return }
        val revision=mutable.value[net]?.revision ?: 0
        vm.viewModelScope.launch {
            val linked=withContext(Dispatchers.IO) { runCatching { tokens.read(s.identity) }.getOrNull()!=null }
            if (runCatching { verify(s) }.isSuccess && mutable.value[net]?.busy!=true &&
                (mutable.value[net]?.revision ?: 0)==revision)
                update(s) { it.copy(connected=linked) }
        }
    }
    fun beginLogin(net: String): Intent? = try {
        val s=snapshot(net)
        if (challenge!=null || jobs[net]?.isActive==true) throw PhotoAccountError("Ya hay una operación de foto en curso.")
        val nonce=photoState()
        challenge=Challenge(nonce,s)
        update(s) { it.copy(busy=true,message="Conectando la cuenta web…") }
        challengeTimeout?.cancel()
        challengeTimeout=vm.viewModelScope.launch {
            delay(300_000)
            if (challenge?.state==nonce) cancelLogin("El inicio de sesión web expiró.")
        }
        when(avatarNetworkPolicy(s.host).webAccount) {
            WebAvatarService.CHATZONA -> Intent(vm.appContext,PhotoLoginActivity::class.java).putExtra("state",nonce)
            null -> throw PhotoAccountError("Esta red no dispone de login web de avatar.")
        }
    } catch (e: PhotoAccountError) { message(net,e.message.orEmpty());null }

    fun cancelLogin(text: String="Inicio de sesión cancelado.") {
        val pending=challenge ?: return
        challenge=null;challengeTimeout?.cancel();challengeTimeout=null
        update(pending.snapshot) { it.copy(busy=false,message=text) }
    }
    fun finishLogin(nonce: String?,token: String?,error: String?=null) {
        val pending=challenge ?: return
        if (nonce!=pending.state || token==null || !photoBearerValid(token)) {
            cancelLogin(error ?: "No se pudo confirmar el inicio de sesión web.");return
        }
        challenge=null;challengeTimeout?.cancel();challengeTimeout=null
        run(pending.snapshot) { s ->
            val profile=withContext(Dispatchers.IO) { service(s).account(token) }
            verifyProfile(s,profile)
            withContext(Dispatchers.IO) { tokens.write(s.identity,token) }
            verify(s)
            update(s) { it.copy(connected=true) }
            publish(s,profile)
        }
    }
    fun refresh(net: String) {
        val s=runCatching { snapshot(net) }.getOrElse { message(net,it.message.orEmpty());return }
        run(s) {
            val token=withContext(Dispatchers.IO) { tokens.read(s.identity) }
                ?: throw PhotoAccountExpired()
            val profile=withContext(Dispatchers.IO) { service(s).account(token) }
            verifyProfile(s,profile);publish(s,profile)
        }
    }
    fun unlink(net: String) {
        val s=runCatching { snapshot(net) }.getOrElse { message(net,it.message.orEmpty());return }
        run(s) {
            withContext(Dispatchers.IO) { tokens.clear(s.identity) }
            synced.remove(net)
            update(s) { it.copy(connected=false,message="Cuenta web desvinculada de esta red.") }
        }
    }
    private fun run(s: PhotoAccountSnapshot,action: suspend (PhotoAccountSnapshot)->Unit) {
        if (jobs[s.network]?.isActive==true || challenge?.snapshot?.network==s.network) {
            message(s.network,"Ya hay una operación de foto en curso.");return
        }
        update(s) { it.copy(busy=true,message="Actualizando la foto de la cuenta…") }
        val job=vm.viewModelScope.launch(start=CoroutineStart.LAZY) {
            try {
                verify(s);action(s)
            } catch (e: CancellationException) { throw e }
            catch (e: PhotoAccountExpired) {
                withContext(Dispatchers.IO) { tokens.clear(s.identity) }
                if (runCatching { verify(s) }.isSuccess) update(s) { it.copy(connected=false,message=e.message.orEmpty()) }
            } catch (e: Exception) {
                if (runCatching { verify(s) }.isSuccess)
                    update(s) { it.copy(message=if (e is PhotoAccountError) e.message.orEmpty() else "No se pudo actualizar la foto.") }
            } finally {
                if (jobs[s.network]===coroutineContext[Job]) {
                    // A completed lazy coroutine can retain its action/photo bitmap.
                    jobs.remove(s.network)
                    if (mutable.value[s.network]?.identity==s.identity) update(s) { it.copy(busy=false) }
                }
            }
        }
        jobs[s.network]=job
        job.start()
    }
    private fun verifyProfile(s: PhotoAccountSnapshot,profile: PhotoProfile) {
        verify(s)
        val mapping=vm._state.value.connections[s.network]?.avatarCaseMapping ?: "rfc1459"
        if (ircCasefold(profile.name,mapping)!=ircCasefold(s.account,mapping))
            throw PhotoAccountError("La cuenta web no coincide con la cuenta autenticada en IRC.")
    }
    private suspend fun publish(s: PhotoAccountSnapshot,profile: PhotoProfile) {
        verifyProfile(s,profile)
        val url=if (profile.avatar.isEmpty()) "" else normalizeWebPhotoUrl(profile.avatar,legacy=true)
            ?.let(::currentAccountAvatarUrl) ?: throw PhotoAccountError("La cuenta no publicó una URL vigente. Podés elegir una foto nueva.")
        val conn=vm._state.value.connections[s.network] ?: return
        // The authenticated web account is the authority for our own current photo.
        vm.noteAccountAvatarMetadata(s.network,conn.myNick,"avatar",url,false)
        vm.setNetConn(s.network) { current ->
            val directory=current.accountAvatars
            val photo=(directory.photos[s.account] ?: AccountAvatarPhoto())
            current.copy(ownMetadata=current.ownMetadata+("avatar" to url),
                accountAvatars=directory.copy(photos=directory.photos+(s.account to photo.copy(revision=photo.revision+1))),
                avatarRevision=current.avatarRevision+1)
        }
        lastLinkedRefresh[s.network]=s to System.currentTimeMillis()
        RemoteBitmaps.invalidateScope(s.network+"\u0000"+s.account)
        if (vm.serverSupportsMetadata(s.network))
            s.client.setOwnMetadata("avatar",url.ifEmpty { null })
        verify(s)
        update(s) { it.copy(connected=true,account=profile.name,busy=false,
            message=if (url.isEmpty()) "La cuenta no tiene foto." else "Foto actualizada desde tu cuenta web.",revision=it.revision+1) }
    }
    suspend fun prepare(s: PhotoAccountSnapshot,uri: Uri): PreparedAccountPhoto {
        verify(s)
        if (withContext(Dispatchers.IO) { tokens.read(s.identity) }==null) throw PhotoAccountExpired()
        val bitmap=withContext(Dispatchers.IO) { prepareAccountPhoto(vm.appContext,uri) }
        try { verify(s) } catch (e: Exception) { bitmap.recycle();throw e }
        return PreparedAccountPhoto(s,bitmap)
    }
    fun upload(photo: PreparedAccountPhoto,zoom: Float,x: Float,y: Float): Boolean {
        val s=photo.snapshot
        if (jobs[s.network]?.isActive==true) { message(s.network,"Ya hay una operación de foto en curso.");return false }
        run(s) {
            val token=withContext(Dispatchers.IO) { tokens.read(s.identity) } ?: throw PhotoAccountExpired()
            val profile=withContext(Dispatchers.IO) { service(s).account(token) }
            verifyProfile(s,profile)
            val bytes=withContext(Dispatchers.IO) { encodeAccountPhoto(photo.bitmap,zoom,x,y) }
            verify(s)
            val url=withContext(Dispatchers.IO) { service(s).upload(token,profile,bytes) }
            verify(s)
            withContext(Dispatchers.IO) { service(s).update(token,profile,url) }
            verify(s)
            // Read the account again: the server can canonicalize/version the URL.
            val current=withContext(Dispatchers.IO) { service(s).account(token) }
            verifyProfile(s,current);publish(s,current)
        }
        return true
    }
    /** Reuse a saved session silently. Never launch login or query an anonymous profile. */
    fun refreshLinkedIfDue(net: String, force: Boolean = false) {
        if (jobs[net]?.isActive==true || challenge?.snapshot?.network==net) return
        val s=runCatching { snapshot(net) }.getOrNull() ?: return
        val settings=vm._state.value.settings
        if (!settings.chatZonaAvatarsEnabled || (settings.avatarWifiOnly && !photoAccountWifi(vm.appContext))) return
        val now=System.currentTimeMillis()
        val previous=lastLinkedRefresh[net]
        if (!force && previous!=null && previous.first.identity==s.identity && previous.first.client===s.client &&
            now-previous.second < 60_000L) return
        lastLinkedRefresh[net]=s to now
        vm.viewModelScope.launch {
            val token=withContext(Dispatchers.IO) { runCatching { tokens.read(s.identity) }.getOrNull() }
            if (token!=null && runCatching { verify(s) }.isSuccess &&
                jobs[net]?.isActive!=true && challenge?.snapshot?.network!=net) refresh(net)
        }
    }
    fun onAccountConfirmed(net: String) {
        val s=runCatching { snapshot(net) }.getOrNull() ?: return
        val settings=vm._state.value.settings
        if (!settings.chatZonaAvatarsEnabled || (settings.avatarWifiOnly && !photoAccountWifi(vm.appContext))) return
        val previous=synced[net]
        if (previous!=null && previous.first===s.client && previous.second==s.account) return
        synced[net]=s.client to s.account
        vm.viewModelScope.launch {
            val token=withContext(Dispatchers.IO) { runCatching { tokens.read(s.identity) }.getOrNull() }
            if(runCatching { verify(s) }.isSuccess) {
                if(token!=null) refreshLinkedIfDue(net) else offerInvitation(s)
            }
        }
    }
    fun onDisconnected(net: String) {
        lastLinkedRefresh.remove(net)
        synced.remove(net);jobs.remove(net)?.cancel()
        invited.remove(net)
        invitationState.update { list -> list.filterNot { it.snapshot.network==net } }
        if (challenge?.snapshot?.network==net) cancelLogin("La conexión IRC cambió. Volvé a conectar la cuenta web.")
        mutable.update { map -> map[net]?.let { map+(net to it.copy(busy=false)) } ?: map }
    }
}

internal fun photoAccountWifi(context: android.content.Context): Boolean = runCatching {
    val manager=context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
    manager.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)==true
}.getOrDefault(false)
