package com.cmolnar65.swimlog

import org.junit.Assert.assertEquals
import org.junit.Test

class SystemInsetsTest {
    @Test fun headerContentStartsBelowTheStatusBarInset() {
        assertEquals(0, statusBarTopPadding(0))
        assertEquals(24, statusBarTopPadding(24))
    }

    @Test fun negativeStatusBarInsetDoesNotMoveHeaderAboveTheScreen() {
        assertEquals(0, statusBarTopPadding(-1))
    }

    @Test fun navigationInsetIsAddedToBottomNavigationPadding() {
        assertEquals(8, bottomBarBottomPadding(8, 0))
        assertEquals(32, bottomBarBottomPadding(8, 24))
    }

    @Test fun negativeNavigationInsetDoesNotReduceBottomPadding() {
        assertEquals(8, bottomBarBottomPadding(8, -1))
    }
}
