/* HexDreams IRC — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal open class PhotoAccountError(message: String): Exception(message)
internal class PhotoAccountExpired: PhotoAccountError("La sesión web venció. Conectá de nuevo tu cuenta.")
internal data class PhotoProfile(val name: String,val owner: String,val avatar: String)
internal data class PhotoHttpReply(val status: Int,val body: String)
internal fun interface PhotoTransport {
    fun request(path: String,token: String,body: ByteArray?,contentType: String?): PhotoHttpReply
}
internal class OfficialPhotoTransport: PhotoTransport {
    private val http=okhttp3.OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(10,TimeUnit.SECONDS).readTimeout(25,TimeUnit.SECONDS).callTimeout(45,TimeUnit.SECONDS)
        .dns(object: okhttp3.Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                if (hostname!="login.chateagratis.net") throw java.net.UnknownHostException()
                val all=InetAddress.getAllByName(hostname).toList()
                if (all.isEmpty() || all.any { !publicAvatarAddress(it) }) throw java.net.UnknownHostException()
                return all
            }
        }).build()
    override fun request(path: String,token: String,body: ByteArray?,contentType: String?): PhotoHttpReply {
        require(photoBearerValid(token))
        require(path.substringBefore('?') in setOf("/api/get-account","/api/upload-resource","/api/update-user"))
        val builder=okhttp3.Request.Builder().url(PHOTO_ACCOUNT_ORIGIN+path)
            .header("Accept","application/json").header("Authorization","Bearer "+token)
        if (body!=null) builder.post(body.toRequestBody(requireNotNull(contentType).toMediaType()))
        return http.newCall(builder.build()).execute().use { response ->
            if (response.code==401 || response.code==403) throw PhotoAccountExpired()
            if (response.code!=200) throw PhotoAccountError("El servicio de fotos respondió HTTP "+response.code+".")
            val bytes=response.body.byteStream().use { readAvatarBytes(it,response.body.contentLength(),1024*1024) }
            PhotoHttpReply(response.code,bytes.toString(Charsets.UTF_8))
        }
    }
}
internal class PhotoAccountApi(private val transport: PhotoTransport=OfficialPhotoTransport()): WebPhotoAccountApi {
    private fun request(path: String,token: String,body: ByteArray?=null,type: String?=null): JSONObject {
        try {
            val response=transport.request(path,token,body,type)
            if (response.status==401 || response.status==403) throw PhotoAccountExpired()
            if (response.status!=200) throw PhotoAccountError("El servicio de fotos respondió HTTP "+response.status+".")
            if (response.body.length>1024*1024) throw PhotoAccountError("Respuesta de fotos demasiado grande.")
            val json=JSONObject(response.body)
            if (json.optString("status")!="ok") throw PhotoAccountError("El servicio no pudo completar la operación.")
            return json
        } catch (e: PhotoAccountError) { throw e }
        catch (_: Exception) { throw PhotoAccountError("No se pudo contactar con el servicio de fotos.") }
    }
    override fun account(token: String): PhotoProfile {
        val data=request("/api/get-account",token).optJSONObject("data")
            ?: throw PhotoAccountError("El servicio no devolvió el perfil de la cuenta.")
        val name=data.opt("name") as? String ?: throw PhotoAccountError("La cuenta no tiene nombre válido.")
        val owner=data.optString("owner").ifBlank { "Chat" }
        if (!photoProfileNameValid(name) || !owner.matches(Regex("[A-Za-z0-9_-]{1,80}")))
            throw PhotoAccountError("El servicio devolvió una cuenta no válida.")
        val raw=if (!data.has("avatar") || data.isNull("avatar")) "" else data.opt("avatar") as? String
            ?: throw PhotoAccountError("La cuenta devolvió una foto no válida.")
        if (raw.length>2048 || raw.any { it.isISOControl() })
            throw PhotoAccountError("La cuenta devolvió una foto no válida.")
        val avatar=if (raw.isBlank() || raw=="#") "" else raw
        return PhotoProfile(name,owner,avatar)
    }
    /** Uses the server's returned URL. The upload filename is never used to resolve the photo. */
    override fun upload(token: String,profile: PhotoProfile,png: ByteArray): String {
        require(png.size<=5*1024*1024)
        val params=linkedMapOf("owner" to profile.owner,"user" to profile.name,"application" to "chat_gratis",
            "tag" to "avatar","parent" to "CropperDivModal",
            "fullFilePath" to "avatar/"+profile.owner+"/"+profile.name+".png","provider" to "")
        val query=params.entries.joinToString("&") { photoEncode(it.key)+"="+photoEncode(it.value) }
        val boundary="hexdreams-"+photoState()
        val body=("--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\"avatar.png\"\r\nContent-Type: image/png\r\n\r\n").toByteArray() +
            png + ("\r\n--"+boundary+"--\r\n").toByteArray()
        val value=request("/api/upload-resource?"+query,token,body,"multipart/form-data; boundary="+boundary).opt("data") as? String
        return normalizeWebPhotoUrl(value,legacy=true)?.let(::currentAccountAvatarUrl)
            ?: throw PhotoAccountError("El servicio no devolvió la URL vigente de la foto.")
    }
    override fun update(token: String,profile: PhotoProfile,url: String) {
        require(currentAccountAvatarUrl(url)!=null)
        val data=JSONObject().put("owner",profile.owner).put("name",profile.name).put("avatar",url).toString().toByteArray()
        request("/api/update-user?id="+photoEncode(profile.owner+"/"+profile.name)+"&columns=avatar",
            token,data,"application/json")
    }
}
