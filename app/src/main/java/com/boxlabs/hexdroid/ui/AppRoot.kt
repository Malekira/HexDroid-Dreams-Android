/*
* HexDroidIRC - An IRC Client for Android
* Copyright (C) 2026 boxlabs
*
* This program is free software: you can redistribute it and/or modify
* it under the terms of the GNU General Public License as published by
* the Free Software Foundation, either version 3 of the License, or
* (at your option) any later version.
*
* This program is distributed in the hope that it will be useful,
* but WITHOUT ANY WARRANTY; without even the implied warranty of
* MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
* GNU General Public License for more details.
*
* You should have received a copy of the GNU General Public License
* along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/

package com.boxlabs.hexdroid.ui
import com.boxlabs.hexdroid.dismissNotifyContact
import com.boxlabs.hexdroid.moveWhois
import com.boxlabs.hexdroid.minimizeWhois
import com.boxlabs.hexdroid.closeWhois
import com.boxlabs.hexdroid.setNativePrivateMode
import com.boxlabs.hexdroid.dismissPrivateAttempt

import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Modifier
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import com.boxlabs.hexdroid.HistoryProfile
import com.boxlabs.hexdroid.isChatZonaHost
import com.boxlabs.hexdroid.R
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.boxlabs.hexdroid.withPersonal
import com.boxlabs.hexdroid.personalLogNetwork
import com.boxlabs.hexdroid.callerIdAction
import com.boxlabs.hexdroid.resolvePrivateRequest
import com.boxlabs.hexdroid.revokePrivateAuthorizations
import com.boxlabs.hexdroid.ThemeRole
import com.boxlabs.hexdroid.readableThemeText
import androidx.compose.ui.graphics.toArgb
import com.boxlabs.hexdroid.AppScreen
import com.boxlabs.hexdroid.ui.script.ScriptsScreen
import com.boxlabs.hexdroid.ui.script.ScriptViewHost
import com.boxlabs.hexdroid.approveCertificate
import com.boxlabs.hexdroid.rejectCertificate
import com.boxlabs.hexdroid.IrcViewModel
import com.boxlabs.hexdroid.data.ThemeMode
import com.boxlabs.hexdroid.ui.theme.HexDroidIRCTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder

@Composable
fun AppRoot(
    vm: IrcViewModel,
    onExit: () -> Unit = {},
) {
    val mainActivity = LocalContext.current as? com.boxlabs.hexdroid.MainActivity
    val state by vm.state.collectAsStateWithLifecycle()
    androidx.lifecycle.compose.LifecycleResumeEffect(
        vm,state.screen,state.connections.mapValues { it.value.connected to it.value.hasUserMetadata },
        state.settings.chatZonaAvatarsEnabled,state.settings.avatarWifiOnly
    ) {
        state.connections.filterValues { it.connected }.keys.forEach { vm.refreshAvatarSources(it) }
        onPauseOrDispose { }
    }
    var settingsPrivacyRequested by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.whoisWindows.map { window -> Triple(window.id,window.network,window.nick to state.connections[window.network]?.let { it.accountAvatars.account(window.nick,it.avatarCaseMapping) }) },state.settings.chatZonaAvatarsEnabled) {
        if(state.settings.chatZonaAvatarsEnabled) state.whoisWindows.forEach { vm.requestAvatarMetadata(it.network,it.nick) }
    }
    state.connections.entries.firstOrNull { it.value.certificateApproval!=null }?.let { (netId,conn) ->
        conn.certificateApproval?.let { request -> CertificateApprovalDialog(request,
            onAccept={ vm.approveCertificate(netId,request.id) },onReject={ vm.rejectCertificate(netId,request.id) }) }
    }
    val scriptLaunchers by vm.scriptLaunchers.collectAsState()
    val mountedScriptView by vm.scriptView.collectAsState()
	val bouncerActions = remember(vm) {
		BouncerNetworkActions(
			refresh = vm::refreshBouncerNetworks,
			import = vm::cloneBouncerNetwork,
			importAll = vm::importAllBouncerNetworks,
			add = vm::addBouncerNetwork,
			edit = vm::editBouncerNetwork,
			delete = vm::deleteBouncerNetwork,
		)
	}

	// Android 17+: request ACCESS_LOCAL_NETWORK when user tries to connect to a LAN server.
	var localNetworkPermissionNetId by remember { mutableStateOf<String?>(null) }
	val requestLocalNetwork = rememberLauncherForActivityResult(
		ActivityResultContracts.RequestPermission()
	) { granted ->
		val netId = localNetworkPermissionNetId
		localNetworkPermissionNetId = null
		if (granted && netId != null) vm.retryAfterLocalNetworkPermission(netId)
		else vm.dismissLocalNetworkWarning()
	}

	LaunchedEffect(Unit) { vm.initScripts() }

    // Keep connection state in sync when returning to foreground.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.resyncConnectionsOnResume()
            }
        }
        val lifecycle = lifecycleOwner.lifecycle
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }


    val themeMode = state.settings.themeMode
    val darkTheme = when (themeMode) {
        ThemeMode.DARK, ThemeMode.MATRIX, ThemeMode.TERMINAL -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }


    val personalTheme = state.settings.personalThemes.firstOrNull { it.id == state.settings.selectedThemeId }
    val customStatusBar = personalTheme?.color(ThemeRole.TOP, darkTheme)
    val customNavigationBar = personalTheme?.let {
        if (state.screen == AppScreen.ABOUT) ABOUT_BACKGROUND_COLOR.toArgb()
        else it.color(if (state.screen == AppScreen.CHAT) ThemeRole.INPUT else ThemeRole.APP, darkTheme)
    }
    fun darkIcons(background: Int?, fallback: Boolean): Boolean = background?.let {
        readableThemeText(0xffffffff.toInt(), it) == 0xff000000.toInt()
    } ?: fallback
    // Ensure status/nav bar icon colors follow the in-app theme selection (not just system night mode).
    val view = LocalView.current
    val activity = LocalContext.current as? Activity
    DisposableEffect(darkTheme, view, customStatusBar, customNavigationBar) {
        activity?.let { act ->
            val controller = WindowCompat.getInsetsController(act.window, view)
            controller.isAppearanceLightStatusBars = darkIcons(customStatusBar, !darkTheme)
            controller.isAppearanceLightNavigationBars = darkIcons(customNavigationBar, !darkTheme)
            // On pre-API 30, the system bars are painted using the XML theme colours
            // (values/themes.xml hard-codes white for light mode). When the user picks a
            // dark in-app theme those XML colours are never updated, producing white
            // stripes on the status and nav bars. Set them programmatically here so they
            // always match the active in-app theme regardless of OS version.
            @Suppress("DEPRECATION") // statusBarColor/navigationBarColor deprecated in API 35,
            // but this branch only runs on pre-API 30 where they are the correct API.
            if (Build.VERSION.SDK_INT < 30) {
                val barColor = if (darkTheme) 0xFF121212.toInt() else 0xFFFFFFFF.toInt()
                act.window.statusBarColor = customStatusBar ?: barColor
                act.window.navigationBarColor = customNavigationBar ?: barColor
            }
        }
        onDispose { }
    }

    val baseDensity = LocalDensity.current
    val fontScale = state.settings.fontScale.coerceIn(0.60f, 1.50f)
    val scaledDensity = Density(density = baseDensity.density, fontScale = baseDensity.fontScale * fontScale)

    key(themeMode, state.settings.fontChoice, state.settings.customFontPath) {
        HexDroidIRCTheme(
            themeMode = themeMode,
            fontChoice = state.settings.fontChoice,
            customFontPath = state.settings.customFontPath,
            personalTheme = personalTheme
        ) {
        Surface(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize()) {

        CompositionLocalProvider(LocalDensity provides scaledDensity) {

	            // Only intercept back when we have an in-app screen to pop.
	            BackHandler(enabled = state.screen != AppScreen.CHAT &&
                (state.screen != AppScreen.NETWORKS || state.buffers.containsKey(state.selectedBuffer))) {
                when (state.screen) {
                    AppScreen.NETWORK_EDIT -> vm.cancelEditNetwork()
                    AppScreen.SETTINGS -> { settingsPrivacyRequested=false;vm.backToChat() }
                    AppScreen.LIST,
                    AppScreen.SCRIPTS,
                    AppScreen.ABOUT -> vm.backToChat()
                    AppScreen.PRIVATE_SCRIPT_SETTINGS -> vm.goTo(AppScreen.SCRIPTS)
                    AppScreen.IGNORE -> { settingsPrivacyRequested=true;vm.goTo(AppScreen.SETTINGS) }

                    AppScreen.NETWORKS -> vm.backToChat()
                    else -> vm.backToChat()
                }
            }


            Box(modifier = Modifier.fillMaxSize()) {

            // Preserve each screen's rememberSaveable state across navigation.
            val screenStateHolder = rememberSaveableStateHolder()
            screenStateHolder.SaveableStateProvider(state.screen) {

            when (state.screen) {
                AppScreen.CHAT -> ChatScreen(
                    onWritingStyle = { style -> vm.updateSettings { withPersonal { copy(writingStyle = style) } } },
                    state = state,
                    onSelectBuffer = vm::openBuffer,
                    onSend = vm::sendUserInput,
                    onSendReply = vm::sendToBuffer,
                    onSendReaction = { msgId, emoji, remove -> vm.sendReaction(msgId, emoji, remove) },
                    onDisconnect = vm::disconnectActive,
                    onReconnect = vm::reconnectActive,
                    onExit = onExit,
                    onEnterFloating = mainActivity?.let { act -> { act.toggleFloatingWindow() } },
                    onToggleBufferList = vm::toggleBufferList,
                    onToggleNickList = vm::toggleNickList,
                    onToggleChannelsOnly = vm::toggleChannelsOnly,
                    onWhois = vm::whois,
                    onIgnoreNick = vm::ignoreNick,
                    onUnignoreNick = vm::unignoreNick,
                    onIgnoreNotifications = vm::ignoreNotifications,
                    onUnignoreNotifications = vm::unignoreNotifications,
					onRefreshNicklist = vm::refreshNicklistForSelectedBuffer,
					onRefreshChannelModes = vm::refreshChannelModesForSelectedBuffer,
                    onDccChat = vm::startDccChat,
                    onOpenList = { vm.goTo(AppScreen.LIST) },
                    onOpenSettings = { vm.goTo(AppScreen.SETTINGS) },
                    onOpenScripts = { vm.goTo(AppScreen.SCRIPTS) },
                    onOpenLogViewer = { vm.goTo(AppScreen.PERSONAL_HISTORY) },
                    onOpenIgnored = vm::openIgnoreList,
                    scriptLaunchers = scriptLaunchers.map { it.label to it.command },
                    onRunLauncher = vm::runScriptLauncher,
                    onOpenNetworks = { vm.goTo(AppScreen.NETWORKS) },
                    onSysInfo = { vm.sendInput("/sysinfo") },
                    onAbout = { vm.goTo(AppScreen.ABOUT) },
                    onUpdateSettings = vm::updateSettings,
                    onReorderNetworks = vm::reorderNetworks,
                    onToggleNetworkExpanded = vm::toggleNetworkExpanded,
                    onTypingChanged = vm::notifyTypingChanged,
                    onMarkRead = vm::markBufferRead,
                    onViewingLatest = vm::onViewingLatest,
                    onHighlightConsumed = vm::clearHighlightScroll,
                    onCloseFindOverlay = vm::closeFindOverlay,
                    onFindNavigate = vm::findNavigate,
                    onShareTextConsumed = vm::consumeShareText,
                    onCollapseAllNetworks = vm::collapseOrExpandAllNetworks,
                    onMarkAllBuffersRead = vm::markAllBuffersRead,
                    onSearchFromToolbar = vm::searchFromToolbar,
                    onLoadOlderHistory = vm::loadOlderHistory,
                    draftFor = vm::draftFor,
                    onDraftChanged = vm::saveDraft,
                    viewModel = vm,
                    tourActive = false,
                    tourTarget = null,
                )

                AppScreen.NETWORKS -> NetworksScreen(
                    state = state,
					onBack = vm::backToChat,
                    onSelect = vm::setActiveNetwork,
                    onAdd = vm::startAddNetwork,
                    onEdit = vm::startEditNetwork,
                    onDuplicate = vm::startDuplicateNetwork,
                    onDelete = vm::deleteNetwork,
                    onSetAutoConnect = vm::setNetworkAutoConnect,
                    onSetShowInSidebar = vm::setNetworkShowInSidebar,
                    onConnect = { netId -> vm.connectNetwork(netId, openServerBuffer = true) },
                    onDisconnect = vm::disconnectAndCloseNetwork,
                    onAllowPlaintextConnect = vm::allowPlaintextAndConnect,
                    onDismissPlaintextWarning = vm::dismissPlaintextWarning,
                    onRequestLocalNetworkPermission = { netId ->
                        localNetworkPermissionNetId = netId
                        requestLocalNetwork.launch("android.permission.ACCESS_LOCAL_NETWORK")
                    },
                    onDismissLocalNetworkWarning = vm::dismissLocalNetworkWarning,
                    onOpenSettings = { vm.goTo(AppScreen.SETTINGS) },
                    onReorder = vm::reorderNetworks,
                    onToggleFavourite = vm::toggleFavourite,
                    bouncerActions = bouncerActions,
                    onDismissBouncerCloneMessage = vm::clearBouncerCloneMessage,
                    tourActive = false,
                    tourTarget = null,
                )

                AppScreen.NETWORK_EDIT -> NetworkEditScreen(
                    state = state,
                    onCancel = vm::cancelEditNetwork,
                    onSave = vm::saveEditingNetwork,
                    stsPolicyActive = state.editingNetwork?.host
                        ?.let { vm.hasActiveStsPolicy(it) } == true,
                    onClearStsPolicy = {
                        state.editingNetwork?.host?.let { vm.clearStsPolicy(it) }
                    },
                    onToggleOnePage = { vm.updateSettings { copy(settingsOnePage = !settingsOnePage) } },
                    onCertFingerprint = vm::networkCertFingerprint,
                    onAddCertToServices = vm::addCertToServices,
                    accountServiceFor = vm::accountService,
                    onRequestAvatarMetadata = vm::requestAvatarMetadata,
                )

                AppScreen.LIST -> ListScreen(
                    state = state,
                    onBack = vm::backToChat,
                    onRefresh = vm::requestList,
                    onFilterChange = vm::setListFilter,
                    onSortChange = vm::setListSort,
                    onJoin = vm::joinChannel,
                    onOpenSettings = { vm.goTo(AppScreen.SETTINGS) },
                )

                AppScreen.PERSONAL_HISTORY -> PersonalHistoryScreen(vm.historyArchive,vm::backToChat,
                    profiles=state.networks.map { profile ->
                        HistoryProfile(vm.personalLogNetwork(profile.id),
                            state.connections[profile.id]?.serverNetworkName?.takeIf { it.isNotBlank() }
                                ?: if(isChatZonaHost(profile.host)) "ChatZona" else profile.name,
                            "${profile.host}:${profile.port}",profile.name,vm.logs.networkDirName(profile.name))
                    })
                AppScreen.PRIVATE_REQUESTS -> PrivateRequestsScreen(state, vm::backToChat, vm::resolvePrivateRequest, vm::callerIdAction)
                AppScreen.PRIVATE_SCRIPT_SETTINGS -> PrivateRequestScriptSettingsScreen(state, { vm.goTo(AppScreen.SCRIPTS) },
                    vm::updateSettings, { vm.goTo(AppScreen.PRIVATE_REQUESTS) }, vm::revokePrivateAuthorizations)
                AppScreen.SETTINGS -> SettingsScreen(
                    initialCategory=if(settingsPrivacyRequested) SettingsCategory.PRIVACY else null,
                    onNativePrivateMode = vm::setNativePrivateMode,
                    onProfileAvatar = { network, url -> vm.setOwnMetadata(network, "avatar", url) },
                    onOpenPersonalHistory = { vm.goTo(AppScreen.PERSONAL_HISTORY) },
                    state = state,
                    onBack = { settingsPrivacyRequested=false;vm.backToChat() },
                    onUpdate = vm::updateSettings,
                    onRunTour = {},
                    onOpenNetworks = { vm.goTo(AppScreen.NETWORKS) },
                    onOpenIgnoreList = vm::openIgnoreList,
                    onOpenScripts = { vm.goTo(AppScreen.SCRIPTS) },
                    tourActive = false,
                    tourTarget = null,
                    onExportBackup = { uri, passphrase, history -> vm.exportBackup(uri, passphrase, history) },
                    onMeasureLogs = vm::internalLogsSize,
                    onExportLogs = vm::exportInternalLogs,
                    onExportOrganizedLogs = vm::exportOrganizedLogs,
                    onLogFolderGranted = vm::onLogFolderGranted,
                    onDeleteLogs = vm::deleteInternalLogs,
                    onImportBackup = { uri -> vm.importBackup(uri) },
                    onRestoreBackup = { uri, passphrase, withoutPasswords -> vm.restoreBackup(uri, passphrase, withoutPasswords) },
                    onCancelRestore = vm::cancelRestore,
                    onClearBackupMessage = vm::clearBackupMessage,
                    onWebPushToggled = vm::applyWebPushSetting,
                    onSelectPushDistributor = vm::selectPushDistributor,
                )

                AppScreen.SCRIPTS -> {
                    val scriptsState by vm.scriptsState.collectAsState()
                    val scriptCtx = LocalContext.current
                    val importLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.OpenDocument()
                    ) { uri ->
                        if (uri != null) runCatching {
                            val nm = scriptCtx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                                val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                if (i >= 0 && c.moveToFirst()) c.getString(i) else null
                            } ?: "imported.hex"
                            val src = scriptCtx.contentResolver.openInputStream(uri)
                                ?.bufferedReader()?.use { it.readText() }
                            if (src != null) vm.installScript(nm, src)
                        }
                    }
                    ScriptsScreen(
                        state = scriptsState,
                        onBack = vm::backToChat,
                        onToggle = { name, enabled -> vm.setScriptEnabled(name, enabled) },
                        onRemove = { name -> vm.removeScript(name) },
                        onReloadAll = { vm.reloadScripts() },
                        onImportFile = { importLauncher.launchPicker(scriptCtx, arrayOf("*/*")) },
                        onPaste = { name, source -> vm.installScript(name, source) },
                        onRead = { name -> vm.readScript(name) },
                        onRevert = { name -> vm.revertScript(name) },
                        onRestoreDefaults = { vm.restoreBundledScripts() },
                        launchers = scriptLaunchers.map { it.label to it.command },
                        onRunLauncher = vm::runScriptLauncher,
                    )
                }

                AppScreen.ABOUT -> AboutScreen(
                    onBack = vm::backToChat,
                    onBuildDebugInfo = vm::buildDebugInfo,
                )

                AppScreen.IGNORE -> IgnoreListScreen(
                    state = state,
                    onBack = { settingsPrivacyRequested=true;vm.goTo(AppScreen.SETTINGS) },
                    onIgnoreNick = vm::ignoreNick,
                    onUnignoreNick = vm::unignoreNick,
                    onSetIgnoreTypes = vm::setIgnoreTypes,
                )
}
            }


    PhotoLoginInvitationDialog(vm)

    if (state.screen == AppScreen.CHAT) {
        WhoisOverlay(state.whoisWindows, state.networks.associate { it.id to it.name },
            onMinimize = vm::minimizeWhois, onClose = vm::closeWhois, onMove = vm::moveWhois, avatarState=state)
        val notifyAlert = state.notifyAlerts.firstOrNull()
        NotifyContactOverlay(notifyAlert,state.networks.firstOrNull { it.id == notifyAlert?.network }?.name.orEmpty(),
            vm::dismissNotifyContact, { notifyAlert?.let { vm.openBuffer(it.network + "::" + com.boxlabs.hexdroid.NOTIFY_BUFFER) } })
        val privateAlert = state.privateAttemptAlerts.firstOrNull { it.network == state.selectedBuffer.substringBefore("::") }
        PrivateAttemptOverlay(privateAlert, state.networks.firstOrNull { it.id == privateAlert?.network }?.name.orEmpty(), vm::dismissPrivateAttempt)
    }

    mountedScriptView?.let { mv ->
        ScriptViewHost(
            view = mv,
            onAction = vm::scriptViewAction,
            onClose = vm::closeScriptView,
            onScreenChanged = vm::scriptScreenChanged,
        )
    }
}

        } // end Box (TV safe-area inset)
        }
        }
    }
    }
}
