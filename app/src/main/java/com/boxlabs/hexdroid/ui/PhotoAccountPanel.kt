/* HexDreams IRC — GPL-3.0-or-later. */
package com.boxlabs.hexdroid.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.boxlabs.hexdroid.*
import com.boxlabs.hexdroid.connection.ProxyType
import kotlinx.coroutines.launch

@Composable
internal fun PhotoAccountPanel(networkId: String,viewModel: IrcViewModel,
    controller: PhotoAccountController=viewModel.photoAccounts) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val profile=ui.networks.firstOrNull { it.id==networkId } ?: return
    if (avatarNetworkPolicy(profile.host).webAccount==null) return
    val connection=ui.connections[networkId]
    val account=connection?.accountAvatars?.account(connection.myNick,connection.avatarCaseMapping)
    val identity=account?.let { ownAvatarIdentity(networkId,profile.host,it) }.orEmpty()
    val states by controller.state.collectAsStateWithLifecycle()
    val status=states[networkId]?.takeIf { it.identity==identity } ?: PhotoAccountUi(identity,account.orEmpty())
    val ready=connection?.connected==true && account!=null && profile.proxyType==ProxyType.NONE
    val linked=status.connected
    val scope=rememberCoroutineScope()
    var preparing by remember(networkId) { mutableStateOf(false) }
    var pickingFor by remember { mutableStateOf<PhotoAccountSnapshot?>(null) }
    var prepared by remember(networkId) { mutableStateOf<PreparedAccountPhoto?>(null) }
    var uploadRevision by remember(networkId) { mutableStateOf<Long?>(null) }

    val login=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        controller.finishLogin(result.data?.getStringExtra("state"),
            result.data?.getStringExtra("token").takeIf { result.resultCode==Activity.RESULT_OK },
            result.data?.getStringExtra("error"))
    }
    val choose=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val captured=pickingFor;pickingFor=null
        if (uri!=null && captured!=null) scope.launch {
            preparing=true
            try { prepared=controller.prepare(captured,uri) }
            catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                controller.message(networkId,if (e is PhotoAccountError) e.message.orEmpty() else "No se pudo preparar la imagen. El máximo es 5 MB.")
            } finally { preparing=false }
        }
    }
    LaunchedEffect(networkId,identity,connection?.connected) { controller.loadStatus(networkId) }
    LaunchedEffect(identity,connection?.connected) {
        if (prepared?.snapshot?.identity!=identity || connection?.connected!=true) prepared=null
    }
    LaunchedEffect(status.revision) {
        if (uploadRevision?.let { status.revision>it }==true) {
            prepared=null;uploadRevision=null
        }
    }
    Column(Modifier.fillMaxWidth().testTag("photo-account-panel"),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Text("Foto de tu cuenta",style=MaterialTheme.typography.titleSmall)
        Text(if (linked) "Cuenta web · "+status.account else "Vinculá la misma cuenta que usás en IRC.",
            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            if (!linked) TextButton(enabled=ready && !status.busy && !preparing,
                modifier=Modifier.testTag("photo-account-connect"),
                onClick={ controller.beginLogin(networkId)?.let { login.launch(it) } }) { Text("Conectar cuenta web") }
            else {
                TextButton(enabled=ready && !status.busy && !preparing,modifier=Modifier.testTag("photo-account-refresh"),
                    onClick={ controller.refresh(networkId) }) { Text("Actualizar foto") }
                TextButton(enabled=ready && !status.busy && !preparing,
                    onClick={ controller.unlink(networkId) }) { Text("Desvincular") }
            }
        }
        TextButton(enabled=ready && linked && !status.busy && !preparing,
            modifier=Modifier.testTag("photo-account-change"),onClick={
                runCatching {
                    pickingFor=controller.snapshot(networkId)
                    choose.launch("image/*")
                }.onFailure { controller.message(networkId,if (it is PhotoAccountError) it.message.orEmpty()
                    else "No se pudo abrir el selector de fotos.") }
            }) { Text("Cambiar foto…") }
        if (!ready) Text(if (profile.proxyType!=ProxyType.NONE) "Acceso web desactivado mientras usás proxy."
            else "Conectate e identificá tu cuenta IRC primero.",style=MaterialTheme.typography.bodySmall)
        if (status.busy || preparing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.message.isNotBlank()) Text(status.message,style=MaterialTheme.typography.bodySmall,
            modifier=Modifier.testTag("photo-account-message"))
        HorizontalDivider()
    }
    prepared?.let { photo ->
        var zoom by remember(photo) { mutableFloatStateOf(1f) }
        var horizontal by remember(photo) { mutableFloatStateOf(.5f) }
        var vertical by remember(photo) { mutableFloatStateOf(.5f) }
        val image=remember(photo) { photo.bitmap.asImageBitmap() }
        val rect=photoCropRect(photo.bitmap.width,photo.bitmap.height,zoom,horizontal,vertical)
        AlertDialog(onDismissRequest={ if (!status.busy) prepared=null },title={ Text("Cambiar foto") },
            text={
                Column(Modifier.heightIn(max=480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Canvas(Modifier.fillMaxWidth().aspectRatio(1f).testTag("photo-crop-preview")) {
                        drawImage(image,srcOffset=IntOffset(rect.left,rect.top),srcSize=IntSize(rect.side,rect.side),
                            dstSize=IntSize(size.width.toInt(),size.height.toInt()))
                    }
                    Text("Zoom",style=MaterialTheme.typography.labelMedium)
                    Slider(value=zoom,onValueChange={ zoom=it },valueRange=1f..3f,enabled=!status.busy)
                    Text("Horizontal",style=MaterialTheme.typography.labelMedium)
                    Slider(value=horizontal,onValueChange={ horizontal=it },enabled=!status.busy && photo.bitmap.width>rect.side)
                    Text("Vertical",style=MaterialTheme.typography.labelMedium)
                    Slider(value=vertical,onValueChange={ vertical=it },enabled=!status.busy && photo.bitmap.height>rect.side)
                    Text(if (status.busy) "Guardando foto…" else "Se actualizará la foto de tu cuenta web.",
                        style=MaterialTheme.typography.bodySmall)
                    if (uploadRevision!=null && !status.busy && status.message.isNotBlank())
                        Text(status.message,style=MaterialTheme.typography.bodySmall)
                }
            },confirmButton={
                TextButton(enabled=!status.busy,modifier=Modifier.testTag("photo-account-upload"),onClick={
                    if (controller.upload(photo,zoom,horizontal,vertical)) uploadRevision=status.revision
                }) { Text("Guardar foto") }
            },dismissButton={
                TextButton(enabled=!status.busy,onClick={ prepared=null;uploadRevision=null }) { Text("Cancelar") }
            })
    }
}
