/* DreamsIRC Android — GPL-3.0-or-later. */
package com.boxlabs.hexdroid.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.boxlabs.hexdroid.*
import kotlinx.coroutines.*

@OptIn(ExperimentalMaterial3Api::class,ExperimentalFoundationApi::class)
@Composable
internal fun PersonalHistoryScreen(archive: HistoryArchive,back: ()->Unit,networkLabels: Map<String,String> = emptyMap(),
    profiles: List<HistoryProfile> = emptyList()) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var files by remember { mutableStateOf<List<HistoryConversation>>(emptyList()) }
    var catalog by remember { mutableStateOf<Map<String,HistorySource>>(emptyMap()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var conversation by rememberSaveable { mutableStateOf<String?>(null) }
    var external by rememberSaveable { mutableStateOf<String?>(null) }
    var externalName by rememberSaveable { mutableStateOf("Historial externo") }
    var network by rememberSaveable { mutableStateOf("") }
    var server by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf(HistoryKind.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Set<String>?>(null) }
    var exportPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var exportPath by remember { mutableStateOf<String?>(null) }
    var exportType by remember { mutableStateOf<String?>(null) }
    val opened=conversation!=null || external!=null
    fun backToFiles() { conversation=null;external=null }
    BackHandler(opened || selected.isNotEmpty()) { if(opened)backToFiles() else selected=emptySet() }
    suspend fun refresh() {
        val snapshot=withContext(Dispatchers.IO) { archive.list() to archive.sources() }
        files=snapshot.first;catalog=snapshot.second
        selected=selected.intersect(files.map { it.path }.toSet())
    }
    fun work(task: suspend ()->String) {
        scope.launch {
            busy=true
            try { status=task();refresh() }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) { status="Error: ${e.message}" }
            finally { busy=false }
        }
    }
    val sources=remember(files,profiles,catalog,networkLabels) {
        val fallback=networkLabels.map { (folder,label) -> HistoryProfile(folder,label,"Servidor no identificado",label) }
        resolveHistorySources(files.map { it.path.substringBefore('/') }.toSet(),profiles+fallback,catalog)
    }
    val networks=sources.values.map { it.network }.distinct().sorted()
    val servers=sources.values.filter { it.network==network }.distinctBy { it.server+"\u0000"+it.connection }
        .sortedBy { it.server+it.connection }
    fun sourceKey(source: HistorySource)=source.server+"\u0000"+source.connection
    LaunchedEffect(networks) {
        if(network !in networks) { network=networks.singleOrNull().orEmpty();server="";selected=emptySet() }
    }
    LaunchedEffect(network,servers) {
        if(servers.none { sourceKey(it)==server }) server=servers.singleOrNull()?.let(::sourceKey).orEmpty()
    }
    val scoped=files.filter { file ->
        val source=sources[file.path.substringBefore('/')]
        source!=null && source.network==network && sourceKey(source)==server
    }
    val candidates=scoped.filter { kind==HistoryKind.ALL || historyKind(it.path)==kind }
    var matches by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(query,candidates) {
        searching=query.isNotBlank()
        try {
            if(query.isBlank()) { matches=candidates.map { it.path }.toSet();return@LaunchedEffect }
            delay(300)
            val terms=query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            matches=withContext(Dispatchers.IO) {
                val found=mutableSetOf<String>()
                for(file in candidates) {
                    ensureActive()
                    if(terms.all { historyName(file.path).contains(it,true) }) { found+=file.path;continue }
                    HistoryFiles.resolve(archive.root,file.path).bufferedReader().use { reader ->
                        while(true) {
                            ensureActive()
                            val line=reader.readLine() ?: break
                            if(terms.all { line.contains(it,true) }) { found+=file.path;break }
                        }
                    }
                }
                found
            }
        } catch(e: CancellationException) { throw e }
          catch(e: Exception) { matches=emptySet();status="No se pudo buscar: ${e.message}" }
        finally { searching=false }
    }
    val visible=candidates.filter { query.isBlank() || it.path in matches }.sortedWith(
        compareByDescending<HistoryConversation> { it.lastMessageAt }.thenBy { historyName(it.path) })
    val openLog=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) {
            externalName=runCatching {
                ctx.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { if(it.moveToFirst())it.getString(0) else null }
            }.getOrNull() ?: "Historial externo"
            conversation=null;external=uri.toString()
        }
    }
    val zip=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if(uri!=null) { val paths=exportPaths;work { withContext(Dispatchers.IO) { archive.export(paths,requireNotNull(ctx.contentResolver.openOutputStream(uri))) };"Exportadas ${paths.size} conversaciones" } }
    }
    val txt=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if(uri!=null) exportPath?.let { path -> work { withContext(Dispatchers.IO) { archive.exportText(path,requireNotNull(ctx.contentResolver.openOutputStream(uri))) };"Historial exportado" } }
    }
    val restore=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if(uri!=null) work {
            val count=withContext(Dispatchers.IO) { archive.restore(requireNotNull(ctx.contentResolver.openInputStream(uri))) }
            "Importación terminada: $count líneas nuevas; las existentes se conservaron"
        }
    }
    LaunchedEffect(Unit) { refresh() }
    Scaffold(topBar={
        PersonalTopAppBar(title={Text(if(selected.isNotEmpty() && !opened)"${selected.size} seleccionadas" else "Historial")},
            navigationIcon={IconButton(onClick={if(opened)backToFiles() else if(selected.isNotEmpty())selected=emptySet() else back()}) {Text("←")}},
            actions={
                if(!opened) IconButton(onClick={search=!search;if(!search)query=""},modifier=Modifier.testTag("history-search-toggle")) {Icon(Icons.Default.Search,contentDescription=if(search)"Cerrar búsqueda" else "Buscar en el historial")}
                Box {
                    IconButton(onClick={menu=true},modifier=Modifier.testTag("history-menu")) {Text("⋮")}
                    PersonalDropdownMenu(menu,{menu=false}) {
                        if(!opened) {
                            DropdownMenuItem(text={Text("Abrir TXT / LOG")},onClick={menu=false;openLog.launch(arrayOf("text/*","application/octet-stream"))},modifier=Modifier.testTag("open-log-document"))
                            DropdownMenuItem(text={Text("Importar ZIP")},enabled=!busy,onClick={menu=false;restore.launch(arrayOf("application/zip","application/octet-stream"))})
                            DropdownMenuItem(text={Text("Exportar ZIP")},enabled=!busy && (selected.isNotEmpty() || visible.isNotEmpty()),
                                onClick={menu=false;exportPaths=selected.ifEmpty { visible.map { it.path }.toSet() };exportType="zip"})
                            HorizontalDivider()
                            DropdownMenuItem(text={Text("Seleccionar todos")},enabled=visible.isNotEmpty(),onClick={menu=false;selected=visible.map { it.path }.toSet()})
                            DropdownMenuItem(text={Text("Cancelar selección")},enabled=selected.isNotEmpty(),onClick={menu=false;selected=emptySet()})
                            DropdownMenuItem(text={Text("Eliminar selección",color=MaterialTheme.colorScheme.error)},enabled=!busy && selected.isNotEmpty(),
                                onClick={menu=false;deleting=selected})
                            DropdownMenuItem(text={Text("Actualizar")},onClick={menu=false;scope.launch { refresh() }})
                        } else {
                            DropdownMenuItem(text={Text("Volver a conversaciones")},onClick={menu=false;backToFiles()})
                        }
                    }
                }
            })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal=12.dp),
            verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if(status.isNotBlank()) SelectionContainer { Text(status,style=MaterialTheme.typography.bodySmall) }
            if(busy || searching) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(!opened) {
                HistorySelector("Red",network.ifBlank { "Seleccionar red" },networks.map { it to it }) {
                    network=it;server="";selected=emptySet()
                }
                val repeated=servers.groupingBy { it.server }.eachCount()
                HistorySelector("Servidor",servers.firstOrNull { sourceKey(it)==server }?.let {
                    it.server+if(repeated[it.server]!!>1)" · ${it.connection}" else ""
                } ?: "Seleccionar servidor",servers.map {
                    sourceKey(it) to (it.server+if(repeated[it.server]!!>1)" · ${it.connection}" else "")
                }) { server=it;selected=emptySet() }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    HistoryKind.entries.forEach { item -> FilterChip(selected=kind==item,onClick={kind=item;selected=emptySet()},label={Text(item.label)}) }
                }
                if(search) OutlinedTextField(query,{query=it},singleLine=true,label={Text("Buscar conversación o palabras")},
                    modifier=Modifier.fillMaxWidth().testTag("history-search"))
                Text("${scoped.size} conversaciones · ${historySize(scoped.sumOf { it.bytes })}",style=MaterialTheme.typography.bodySmall)
                if(files.isEmpty()) Text("Todavía no hay historial.")
                else if(network.isBlank() || server.isBlank()) Text("Seleccioná una red y un servidor.")
                else if(!searching && visible.isEmpty()) Text("Sin conversaciones coincidentes.")
                LazyColumn(Modifier.weight(1f).testTag("history-conversations")) {
                    items(visible,key={it.path}) { file ->
                        val checked=file.path in selected
                        Row(Modifier.fillMaxWidth().testTag("history-row-${file.path}")
                            .combinedClickable(onClick={
                                if(selected.isNotEmpty()) selected=if(checked)selected-file.path else selected+file.path
                                else conversation=file.path
                            },onLongClick={selected=if(checked)selected-file.path else selected+file.path})
                            .padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            if(selected.isNotEmpty()) Checkbox(checked,{selected=if(checked)selected-file.path else selected+file.path})
                            Text(historyName(file.path),modifier=Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text(historyDate(file.lastMessageAt),style=MaterialTheme.typography.labelSmall,maxLines=1)
                        }
                        HorizontalDivider()
                    }
                }
            } else {
                val document=external;val path=conversation
                key(document ?: path) {
                    SearchableLogContent(title=if(document!=null)externalName else historyName(requireNotNull(path)),
                        readPage={query,offset ->
                            if(document!=null) readLogPage(requireNotNull(ctx.contentResolver.openInputStream(Uri.parse(document))).reader(Charsets.UTF_8),query,offset)
                            else archive.page(requireNotNull(path),query,offset)
                        },onExport=if(path==null)null else ({exportPath=path;exportType="txt"}),modifier=Modifier.weight(1f))
                }
            }
        }
    }
    exportType?.let { type ->
        AlertDialog(onDismissRequest={exportType=null},title={Text("Exportar historial")},
            text={Text("El archivo puede contener información privada y mensajes descifrados. Guardalo en un lugar seguro.")},
            confirmButton={TextButton(onClick={exportType=null;if(type=="zip")zip.launch("DreamsIRC-historial.zip") else txt.launch(exportPath!!.substringAfterLast('/'))}) {Text("Continuar")}},
            dismissButton={TextButton(onClick={exportType=null}) {Text("Cancelar")}})
    }
    deleting?.let { paths ->
        AlertDialog(onDismissRequest={deleting=null},title={Text("¿Eliminar ${paths.size} historiales?")},
            text={Text("Podés exportar una copia antes de eliminarlos.")},
            confirmButton={TextButton(onClick={deleting=null;work {withContext(Dispatchers.IO) {archive.delete(paths)};selected=emptySet();"Historiales eliminados"}}) {Text("Eliminar")}},
            dismissButton={TextButton(onClick={deleting=null}) {Text("Cancelar")}})
    }
}

@Composable
private fun HistorySelector(label: String,value: String,options: List<Pair<String,String>>,onSelect: (String)->Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text("$label:",modifier=Modifier.width(68.dp))
        Box(Modifier.weight(1f)) {
            OutlinedButton(onClick={expanded=true},enabled=options.isNotEmpty(),modifier=Modifier.fillMaxWidth().testTag("history-selector-$label")) {
                Text(value,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f));Text(" ▾")
            }
            PersonalDropdownMenu(expanded,{expanded=false}) {
                options.forEach { (id,name) -> DropdownMenuItem(text={Text(name)},onClick={expanded=false;onSelect(id)}) }
            }
        }
    }
}
