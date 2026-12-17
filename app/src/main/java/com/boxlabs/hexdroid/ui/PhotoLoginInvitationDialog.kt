/* DreamsIRC Android — GPL-3.0-or-later. */
package com.boxlabs.hexdroid.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.boxlabs.hexdroid.IrcViewModel
import com.boxlabs.hexdroid.PhotoAccountController

@Composable
internal fun PhotoLoginInvitationDialog(vm: IrcViewModel,controller: PhotoAccountController=vm.photoAccounts) {
    val invitations by controller.invitations.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data=result.data
        controller.finishLogin(data?.getStringExtra("state"),data?.getStringExtra("token").takeIf { result.resultCode==android.app.Activity.RESULT_OK },data?.getStringExtra("error"))
    }
    val invitation=invitations.firstOrNull() ?: return
    LaunchedEffect(state.settings.askAvatarWebLogin) {
        if(!state.settings.askAvatarWebLogin) invitations.forEach { controller.dismissInvitation(it.id) }
    }
    if(!state.settings.askAvatarWebLogin) return
    val network=state.networks.firstOrNull { it.id==invitation.snapshot.network }?.name.orEmpty()
    AlertDialog(
        onDismissRequest={controller.dismissInvitation(invitation.id)},
        title={Text("Foto de tu cuenta")},
        text={Text("¿Querés iniciar sesión en la web de ChatZona para recuperar y publicar tu avatar?\n\nRed: $network\nCuenta IRC: ${invitation.snapshot.account}\n\nEs opcional y no cambia tu login IRC.")},
        confirmButton={TextButton(onClick={controller.acceptInvitation(invitation.id)?.let { launcher.launch(it) }}) {Text("Conectar cuenta web")}},
        dismissButton={TextButton(onClick={controller.dismissInvitation(invitation.id)}) {Text("Ahora no")}},
    )
}
