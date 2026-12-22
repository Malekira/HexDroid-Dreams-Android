/* DreamsIRC Android — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

internal data class ChannelCompletion(val text: String,val cursor: Int,val prefix: String,val start: Int,
    val matches: List<String>,val index: Int)
internal fun joinedCompletionRooms(state: UiState,network: String): List<String> {
    val conn=state.connections[network]?.takeIf { it.connected } ?: return emptyList()
    val mapping=conn.avatarCaseMapping
    val own=ircCasefold(conn.myNick,mapping)
    return state.nicklists.entries.mapNotNull { (key,members) ->
        if(key.substringBefore("::")!=network) return@mapNotNull null
        val room=key.substringAfter("::","")
        room.takeIf { it.startsWith("#") && members.any { nick -> ircCasefold(bareMember(nick),mapping)==own } }
    }.distinctBy { ircCasefold(it,mapping) }.sortedBy { ircCasefold(it,mapping) }
}
internal fun channelToken(text: String,cursor: Int): Pair<Int,String>? {
    if(cursor !in 0..text.length) return null
    val start=text.lastIndexOfAny(charArrayOf(' ','\t','\n'),cursor-1).let { it+1 }
    val token=text.substring(start,cursor)
    return if(token.startsWith("#")) start to token else null
}
internal fun advanceChannelCompletion(text: String,cursor: Int,rooms: List<String>,previous: ChannelCompletion?,
    backwards: Boolean=false,mapping: String="rfc1459"): ChannelCompletion? {
    val live=previous?.takeIf { it.text==text && it.cursor==cursor }
    val token=channelToken(text,cursor)
    val start=live?.start ?: token?.first ?: return null
    val prefix=live?.prefix ?: token!!.second
    val matches=rooms.filter { ircCasefold(it,mapping).startsWith(ircCasefold(prefix,mapping)) }
        .distinctBy { ircCasefold(it,mapping) }.sortedBy { ircCasefold(it,mapping) }
    if(matches.isEmpty()) return null
    val index=if(live!=null && live.matches==matches)
        Math.floorMod(live.index+if(backwards)-1 else 1,matches.size) else if(backwards)matches.lastIndex else 0
    val end=if(live!=null)cursor else text.indexOfAny(charArrayOf(' ','\t','\n'),cursor).let { if(it<0)text.length else it }
    val tail=text.substring(end)
    val separator=if(tail.firstOrNull()?.isWhitespace()==true) "" else " "
    val insertion=matches[index]+separator
    return ChannelCompletion(text.substring(0,start)+insertion+tail,start+insertion.length,prefix,start,matches,index)
}
