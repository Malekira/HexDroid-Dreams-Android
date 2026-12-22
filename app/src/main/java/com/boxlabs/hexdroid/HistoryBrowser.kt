/* DreamsIRC Android — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

import java.io.File
import java.io.RandomAccessFile
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class HistorySource(val folder: String,val network: String,val server: String,val connection: String="")
internal data class HistoryProfile(val folder: String,val network: String,val server: String,val connection: String,
    val legacyFolder: String="")
internal fun resolveHistorySources(folders: Set<String>,profiles: List<HistoryProfile>,saved: Map<String,HistorySource>): Map<String,HistorySource> =
    folders.associateWith { folder ->
        val exact=profiles.firstOrNull { it.folder==folder }
        val legacy=profiles.filter { it.legacyFolder==folder }.singleOrNull()
        val profile=exact ?: legacy
        when {
            profile!=null -> HistorySource(folder,profile.network,profile.server,profile.connection)
            saved[folder]!=null -> saved.getValue(folder)
            else -> HistorySource(folder,"Sin asignar",folder)
        }
    }
internal enum class HistoryKind(val label: String) { ALL("Todas"),ROOM("Salas"),PRIVATE("Privados"),SYSTEM("Sistema") }
internal fun historyName(path: String): String {
    val name=path.substringAfter('/').removeSuffix(".txt")
    return if(name=="server" || name=="*server*") "Sistema" else name.removeSurrounding("*")
}
internal fun historyKind(path: String): HistoryKind {
    val name=path.substringAfter('/').removeSuffix(".txt")
    return when {
        name.firstOrNull()?.let { it in "#&!+" }==true -> HistoryKind.ROOM
        isSystemConversation(name,emptySet(),"rfc1459") || name in setOf("server","raw","notices","whois","comandos","notify","menciones") -> HistoryKind.SYSTEM
        else -> HistoryKind.PRIVATE
    }
}
private val historyDisplayDate=DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
private val historyStoredDates=listOf("yyyy-MM-dd HH:mm:ss","dd/MM/yyyy HH:mm:ss").map(DateTimeFormatter::ofPattern)
internal fun historyDate(time: Long): String = if(time<=0) "Sin fecha" else
    java.time.Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(historyDisplayDate)
internal fun historySize(bytes: Long): String = when {
    bytes>=1_000_000 -> String.format(Locale.getDefault(),"%.1f MB",bytes/1_000_000.0)
    bytes>=1_000 -> String.format(Locale.getDefault(),"%.1f KB",bytes/1_000.0)
    else -> "$bytes B"
}
/** Read only a bounded tail, never a whole multi-megabyte status log to draw a list row. */
internal fun historyLastTime(file: File): Long = runCatching {
    RandomAccessFile(file,"r").use { input ->
        val start=(input.length()-65_536).coerceAtLeast(0)
        input.seek(start)
        val data=ByteArray((input.length()-start).toInt());input.readFully(data)
        val lines=data.toString(Charsets.UTF_8).lineSequence().let { if(start>0)it.drop(1) else it }
        lines.mapNotNull { line ->
            val stamp=line.substringBefore('\t').removePrefix("[")
            val value=stamp.take(19)
            historyStoredDates.firstNotNullOfOrNull { formatter ->
                runCatching { LocalDateTime.parse(value,formatter).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
            }
        }.maxOrNull() ?: file.lastModified()
    }
}.getOrElse { file.lastModified() }
