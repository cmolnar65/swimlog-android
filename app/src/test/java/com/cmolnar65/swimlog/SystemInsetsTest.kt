package com.cmolnar65.swimlog

import org.junit.Assert.assertEquals
import org.junit.Test

class SystemInsetsTest {
    @Test fun navigationInsetIsAddedToBottomNavigationPadding() {
        assertEquals(8, bottomBarBottomPadding(8, 0))
        assertEquals(32, bottomBarBottomPadding(8, 24))
    }

    @Test fun negativeNavigationInsetDoesNotReduceBottomPadding() {
        assertEquals(8, bottomBarBottomPadding(8, -1))
    }
}
