package com.cmolnar65.swimlog

/** Keeps bottom-bar controls above the system navigation area. */
internal fun bottomBarBottomPadding(basePadding: Int, navigationBarInset: Int): Int =
    basePadding + navigationBarInset.coerceAtLeast(0)
