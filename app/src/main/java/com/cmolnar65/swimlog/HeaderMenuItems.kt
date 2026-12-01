package com.cmolnar65.swimlog

internal enum class HeaderMenuAction {
    LOGOUT,
    SETTINGS,
    UPLOAD_WORKOUT,
}

internal data class HeaderMenuEntry(val label: String, val action: HeaderMenuAction)

internal object HeaderMenuItems {
    val entries = listOf(
        HeaderMenuEntry("Logout", HeaderMenuAction.LOGOUT),
        HeaderMenuEntry("Settings", HeaderMenuAction.SETTINGS),
        HeaderMenuEntry("Upload Workout", HeaderMenuAction.UPLOAD_WORKOUT),
    )
}
