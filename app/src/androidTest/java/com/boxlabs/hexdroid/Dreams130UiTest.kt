package com.boxlabs.hexdroid

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.boxlabs.hexdroid.data.SettingsRepository
import com.boxlabs.hexdroid.data.NetworkProfile
import com.boxlabs.hexdroid.ui.*
import com.boxlabs.hexdroid.ui.theme.HexDroidIRCTheme
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class Dreams130UiTest {
    @get:Rule val compose=createComposeRule()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun profile(id: String)=SettingsRepository(context).defaultNetworks().single().copy(id=id,name=id,autoConnect=false)
    private fun chatState(): UiState=UiState(
        networks=listOf(profile("a"),profile("b")),activeNetworkId="a",selectedBuffer="a::#amor",
        buffers=mapOf("a::#amor" to UiBuffer("#amor"),"a::#chat" to UiBuffer("#chat"),"a::#old" to UiBuffer("#old")),
        connections=mapOf("a" to NetConnState(connected=true,myNick="Me"),"b" to NetConnState(connected=true,myNick="Me")),
        nicklists=mapOf("a::#amor" to listOf("@Me","Alice"),"a::#chat" to listOf("Me"),"a::#old" to listOf("Alice"),"b::#foreign" to listOf("Me")),
        showBufferList=false,showNickList=false)
    @Composable private fun Chat(state: UiState,onIgnored: ()->Unit={}) {
        ChatScreen(state,onSelectBuffer={},onSend={},onDisconnect={},onReconnect={},onExit={},
            onToggleBufferList={},onToggleNickList={},onToggleChannelsOnly={},onWhois={},
            onIgnoreNick={_,_->},onUnignoreNick={_,_->},onIgnoreNotifications={_,_->},onUnignoreNotifications={_,_->},
            onRefreshNicklist={},onRefreshChannelModes={},onOpenList={},onOpenSettings={},onOpenScripts={},
            onOpenMetadata={},onOpenLogViewer={},onOpenIgnored=onIgnored,onOpenNetworks={},onSysInfo={},onAbout={},onUpdateSettings={})
    }
    @Test fun quickMenuUsesApprovedOrderAndOpensIgnoredForTheCurrentNetwork() {
        var opened=false
        compose.setContent { HexDroidIRCTheme { Chat(chatState()) {opened=true} } }
        compose.onNodeWithTag("general-menu-button").performClick()
        val labels=listOf(context.getString(R.string.menu_channel_list),context.getString(R.string.contacts_notify),
            "Ignorados","Historial",context.getString(R.string.quick_metadata),"Scripts",
            context.getString(R.string.menu_networks),context.getString(R.string.menu_settings),
            context.getString(R.string.menu_about),context.getString(R.string.menu_reconnect),
            context.getString(R.string.menu_disconnect),context.getString(R.string.menu_exit))
        val positions=labels.map { compose.onNodeWithText(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top }
        assertTrue(positions.zipWithNext().all { (a,b)->a<b })
        compose.onNodeWithText("Ignorados").performClick()
        compose.runOnIdle { assertTrue(opened) }
    }
    @Test fun tabCompletesJoinedRoomsAndCommandArgumentsWithoutNickStyle() {
        compose.setContent { HexDroidIRCTheme { Chat(chatState()) } }
        val input=compose.onNodeWithTag("chat-input")
        input.performTextReplacement("#")
        compose.onNodeWithTag("nick-tab-button").assertIsEnabled().performClick()
        input.assertTextEquals("#amor ")
        compose.onNodeWithTag("nick-tab-button").performClick()
        input.assertTextEquals("#chat ")
        compose.onNodeWithTag("nick-tab-button").performClick()
        input.assertTextEquals("#amor ")
        input.performTextReplacement("/join #ch")
        compose.onNodeWithTag("nick-tab-button").performClick()
        input.assertTextEquals("/join #chat ")
    }
    @Test fun networkCardHasSettingsAndOverflowAndNeverShowsRawProtocolStatus() {
        val state=mutableStateOf(UiState(networks=listOf(profile("a")),activeNetworkId="a",
            connections=mapOf("a" to NetConnState(connected=true,status="CAP ACK: draft/metadata-2"))))
        val actions=mutableListOf<String>()
        compose.setContent { HexDroidIRCTheme {
            NetworksScreen(state.value,onBack={},onSelect={},onAdd={},onEdit={actions+="edit:$it"},
                onDuplicate={actions+="duplicate:$it"},onDelete={actions+="delete:$it"},
                onSetAutoConnect={id,on-> actions+="auto:$id:$on";state.value=state.value.copy(networks=state.value.networks.map {it.copy(autoConnect=on)})},
                onSetShowInSidebar={_,_->},onConnect={},onDisconnect={},onAllowPlaintextConnect={},
                onDismissPlaintextWarning={},onOpenSettings={actions+="app-settings"})
        } }
        compose.onNodeWithText("Conectado").assertIsDisplayed()
        compose.onNodeWithText("CAP ACK",substring=true).assertDoesNotExist()
        compose.onNodeWithTag("network-settings-a").performClick()
        compose.runOnIdle { assertTrue("edit:a" in actions) }
        compose.onNodeWithTag("network-active-settings").performClick()
        compose.runOnIdle {
            assertEquals(2,actions.count { it=="edit:a" })
            assertFalse("app-settings" in actions)
        }
        compose.onNodeWithTag("network-app-menu").performClick()
        compose.onNodeWithText("Preferencias de la aplicación").performClick()
        compose.runOnIdle { assertEquals(1,actions.count { it=="app-settings" }) }
        compose.onNodeWithTag("network-menu-a").performClick()
        compose.onNodeWithText("Auto-conectar").performClick()
        compose.runOnIdle { assertTrue("auto:a:true" in actions) }
        compose.onNodeWithTag("network-menu-a").performClick()
        compose.onNodeWithText("Duplicar").performClick()
        compose.runOnIdle { assertTrue("duplicate:a" in actions) }
        compose.onNodeWithTag("network-menu-a").performClick()
        compose.onNodeWithText("Eliminar").performClick()
        compose.runOnIdle { assertFalse("delete:a" in actions) }
        compose.onNodeWithText("Eliminar").performClick()
        compose.runOnIdle { assertTrue("delete:a" in actions) }
    }
    @Test fun historyFiltersByNetworkAndServerHasInlineDatesAndNoPreview() {
        val archive=HistoryArchive(context)
        val folder="history-ui-"+System.nanoTime()
        val a="$folder-a/#only-a.txt";val privatePath="$folder-a/Alice.txt";val b="$folder-b/#only-b.txt"
        try {
            archive.append(a,"2026-12-21 06:25:00\t<Alice> PRIVATE_PREVIEW_SHOULD_NOT_APPEAR")
            archive.append(privatePath,"2026-12-20 19:40:00\t<Alice> Private body")
            archive.append(b,"2026-12-20 08:00:00\t<Bob> Other network body")
            val network="UI network $folder"
            val profiles=listOf(HistoryProfile("$folder-a",network,"a.example:6697","A"),
                HistoryProfile("$folder-b",network,"b.example:6697","B"))
            compose.setContent { HexDroidIRCTheme { PersonalHistoryScreen(archive,{},profiles=profiles) } }
            compose.waitUntil(10000) { runCatching { !compose.onNodeWithTag("history-selector-Red").fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled) }.getOrDefault(false) }
            compose.onNodeWithTag("history-selector-Red").performClick()
            val networkChoices=compose.onAllNodesWithText(network)
            networkChoices[networkChoices.fetchSemanticsNodes().lastIndex].performClick()
            compose.onNodeWithTag("history-selector-Servidor").performClick()
            compose.onNodeWithText("a.example:6697").performClick()
            compose.onNodeWithTag("history-row-$a").assertIsDisplayed().assertTextContains("#only-a").assertTextContains("21/12/2026 06:25")
            compose.onNodeWithText("#only-b").assertDoesNotExist()
            compose.onNodeWithText("PRIVATE_PREVIEW_SHOULD_NOT_APPEAR",substring=true).assertDoesNotExist()
            compose.onNodeWithText("Salas").performClick()
            compose.onNodeWithText("Alice").assertDoesNotExist()
            compose.onNodeWithTag("history-row-$a").performTouchInput { longClick() }
            compose.onNodeWithTag("history-menu").performClick()
            compose.onNodeWithText("Exportar ZIP").performClick()
            compose.onNodeWithText("El archivo puede contener información privada",substring=true).assertIsDisplayed()
            compose.onNodeWithText("Cancelar").performClick()
            compose.onNodeWithText("Todas").performClick()
            compose.onNodeWithTag("history-search-toggle").performClick()
            compose.onNodeWithTag("history-search").performTextInput("Private body")
            compose.waitUntil(10000) {
                compose.onAllNodesWithTag("history-row-$privatePath").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("history-row-$a").fetchSemanticsNodes().isEmpty()
            }
        } finally { archive.delete(setOf(a,privatePath,b));archive.close() }
    }
    @Test fun ignoredListKeepsEntriesAndActionsInsideTheSelectedNetwork() {
        assertEquals(SettingsCategory.PRIVACY,SETTINGS_SEARCH_INDEX.single { it.titleRes==R.string.setting_ignore_list }.category)
        val state=mutableStateOf(UiState(networks=listOf(profile("Net A").copy(ignoredNicks=listOf("Alice")),profile("Net B")),activeNetworkId="Net A"))
        var added=""
        compose.setContent { HexDroidIRCTheme {
            IgnoreListScreen(state.value,onBack={},onIgnoreNick={net,nick->added="$net:$nick"},onUnignoreNick={_,_->})
        } }
        compose.onNodeWithText("Alice").assertIsDisplayed()
        compose.onNodeWithText("Net A").performClick()
        compose.onNodeWithText("Net B").performClick()
        compose.onNodeWithText("Alice").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.ignore_nick_label)).performTextInput("Bob")
        compose.onNodeWithText(context.getString(R.string.ignore_add)).performClick()
        compose.runOnIdle { assertEquals("Net B:Bob",added) }
    }
    @Test fun whoisShowsTheAccountPhotoAndFallsBackAfterLogout()=runBlocking {
        withPhotoFixture { f ->
            f.login()
            val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
            val image=bitmap.asImageBitmap()
            val loads=java.util.concurrent.atomic.AtomicInteger()
            compose.setContent {
                val state by f.vm.state.collectAsState()
                CompositionLocalProvider(LocalAvatarLoader provides { _,_-> loads.incrementAndGet();image }) {
                    HexDroidIRCTheme {
                        WhoisOverlay(listOf(WhoisWindow(1,f.net,"Visible",mapOf("account" to "account"),emptyList())),
                            mapOf(f.net to "ChatZona"),{_,_->},{},{_,_,_->},avatarState=state)
                    }
                }
            }
            // The account fixture disables automatic loading until the test enables it.
            withContext(Dispatchers.Main) { f.vm._state.value=f.vm._state.value.let {it.copy(settings=it.settings.copy(chatZonaAvatarsEnabled=true))} }
            compose.waitUntil(10000) { loads.get()>0 }
            compose.onNodeWithTag("avatar-Visible").assertIsDisplayed()
            withContext(Dispatchers.Main) { f.vm.setNetConn(f.net) {it.copy(accountAvatars=it.accountAvatars.bind("Visible","*","rfc1459"))} }
            compose.onNodeWithTag("avatar-Visible").assertDoesNotExist()
            compose.onNodeWithTag("whois-avatar").assertIsDisplayed()
        }
    }
}
