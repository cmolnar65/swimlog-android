package com.cmolnar65.swimlog

import org.junit.Assert.assertEquals
import org.junit.Test

class HeaderMenuItemsTest {
    @Test fun menuLabelsStayInRequestedOrderWithUploadWorkoutAsThirdChoice() {
        assertEquals(listOf("Logout", "Settings", "Upload Workout"), HeaderMenuItems.entries.map { it.label })
        assertEquals(HeaderMenuAction.LOGOUT, HeaderMenuItems.entries[0].action)
        assertEquals(HeaderMenuAction.SETTINGS, HeaderMenuItems.entries[1].action)
        assertEquals(HeaderMenuAction.UPLOAD_WORKOUT, HeaderMenuItems.entries[2].action)
    }
}
