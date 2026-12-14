/* HexDreams IRC — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

enum class ServiceModerationAction(val template: String) {
    OP("OP {channel} {nick}"), DEOP("DEOP {channel} {nick}"),
    VOICE("VOICE {channel} {nick}"), DEVOICE("DEVOICE {channel} {nick}"),
    KICK("KICK {channel} {nick} {reason}"), BAN("BAN {channel} {nick}"),
    UNBAN("UNBAN {channel} {nick}")
}

/** Service requests never give the caller a local/optimistic operator mode. The server decides. */
internal fun serviceModerationCommand(bot: String, action: ServiceModerationAction, channel: String,
    target: String, reason: String = "", templates: Map<String,String> = emptyMap()): String {
    fun single(value: String) = value.isNotBlank() && value.none { it.isWhitespace() || it.isISOControl() || it in ",:" }
    require(isReplyNick(bot) && single(bot))
    require(single(channel) && channel.first() in "#&!+")
    require(single(target) && !target.startsWith(':'))
    if (action !in setOf(ServiceModerationAction.BAN,ServiceModerationAction.UNBAN)) require(isReplyNick(target))
    val template = templates[action.name]?.takeIf { it.isNotBlank() } ?: action.template
    require(template.length <= 320 && template.none { it.isISOControl() } && !template.startsWith('/'))
    require("{channel}" in template && "{nick}" in template)
    require(Regex("\\{[^}]*\\}").findAll(template).all { it.value in setOf("{channel}","{nick}","{reason}") })
    val command = template.replace("{channel}",channel).replace("{nick}",target)
        .replace("{reason}",safeAutomaticText(reason)).trim()
    require(command.toByteArray(Charsets.UTF_8).size + bot.toByteArray(Charsets.UTF_8).size <= 450)
    return "/msg " + bot + " " + command
}
