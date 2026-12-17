/* DreamsIRC Android — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

internal const val DREAMS_PRESENTATION_VERSION = 1
/** Apply the requested presentation once; every option remains editable afterwards. */
internal fun UiSettings.withDreamsPresentationDefaults(): UiSettings = copy(
    hideJoins=true,hideParts=true,hideQuits=true,hideNickChanges=true,
    hideTopicChanges=true,hideKicks=true,hideModeChanges=true,hideAwayNotify=true,
    hideTopicOnEntry=true,hideMotdOnConnect=true,hideConnectionEvents=true,
    chatZonaAvatarsEnabled=true,chatZonaAvatarsInMessages=true,
    welcomeCompleted=true,introTourSeenVersion=INTRO_TOUR_VERSION,
    askAvatarWebLogin=true,
)
