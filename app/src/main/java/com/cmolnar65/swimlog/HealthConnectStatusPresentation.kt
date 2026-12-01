package com.cmolnar65.swimlog

internal data class HealthConnectStatusPresentation(
    val title: String,
    val description: String,
    val lastSyncSummary: String?,
) {
    companion object {
        fun from(enabled: Boolean, lastSyncSummary: String?) = HealthConnectStatusPresentation(
            title = if (enabled) "Sync is enabled" else "Sync is off",
            description = if (enabled) {
                "Selected Health Connect records can be sent to your private Swim Log account."
            } else {
                "Health Connect sync is off. You can enable it below whenever you are ready."
            },
            lastSyncSummary = lastSyncSummary?.takeIf(String::isNotBlank),
        )
    }
}
