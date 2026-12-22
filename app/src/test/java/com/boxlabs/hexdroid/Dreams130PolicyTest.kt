package com.boxlabs.hexdroid

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class Dreams130PolicyTest {
    @Test fun channelCompletionCyclesInCommandsWithoutNickDecorationOrSuffixDamage() {
        val rooms=listOf("#chat","#amor","#[Room]")
        val first=advanceChannelCompletion("/msg # texto",6,rooms,null)!!
        assertEquals("/msg #amor texto",first.text)
        val next=advanceChannelCompletion(first.text,first.cursor,rooms,first)!!
        assertEquals("/msg #chat texto",next.text)
        val back=advanceChannelCompletion(next.text,next.cursor,rooms,next,true)!!
        assertEquals(first.text,back.text)
        assertEquals("#[Room] ",advanceChannelCompletion("#{r",3,rooms,null)!!.text)
        assertNull(advanceChannelCompletion("#missing",8,rooms,null))
    }
    @Test fun onlyJoinedRoomsFromTheActiveNetworkAreOffered() {
        val state=UiState(connections=mapOf("a" to NetConnState(connected=true,myNick="[Me]"),
            "b" to NetConnState(connected=true,myNick="[Me]")),
            nicklists=mapOf("a::#mine" to listOf("@{me}"),"a::#left" to listOf("Alice"),"b::#elsewhere" to listOf("[Me]")))
        assertEquals(listOf("#mine"),joinedCompletionRooms(state,"a"))
        assertTrue(joinedCompletionRooms(state.copy(connections=mapOf("a" to NetConnState())),"a").isEmpty())
    }
    @Test fun archivedSourcesUseStableIdentityAndNeverGuessAnAmbiguousOldFolder() {
        val profiles=listOf(HistoryProfile("id-a","Net A","a.example:6697","Same","Same"),
            HistoryProfile("id-b","Net B","b.example:6697","Same","Same"))
        val saved=mapOf("deleted" to HistorySource("deleted","Old net","old.example:6697"))
        val result=resolveHistorySources(setOf("id-a","id-b","Same","deleted"),profiles,saved)
        assertEquals("Net A",result.getValue("id-a").network)
        assertEquals("Net B",result.getValue("id-b").network)
        assertEquals("Sin asignar",result.getValue("Same").network)
        assertEquals("Old net",result.getValue("deleted").network)
    }
    @Test fun historyListUsesMessageDatesEvenWhenTheFileWasRestoredToday() {
        val root=kotlin.io.path.createTempDirectory().toFile()
        try {
            val file=File(root,"account/#room.txt");file.parentFile!!.mkdirs()
            file.writeText("2026-12-21 06:25:00\t<Alice> Secret preview\n")
            file.setLastModified(System.currentTimeMillis())
            val row=HistoryFiles.list(root).single()
            assertEquals("21/12/2026 06:25",historyDate(row.lastMessageAt))
            assertEquals("#room",historyName(row.path))
            assertEquals(HistoryKind.ROOM,historyKind(row.path))
            assertEquals(HistoryKind.SYSTEM,historyKind("account/server.txt"))
            assertEquals(HistoryKind.PRIVATE,historyKind("account/Alice.txt"))
            assertTrue(historySize(84_641_067).endsWith("MB"))
        } finally { root.deleteRecursively() }
    }
}
