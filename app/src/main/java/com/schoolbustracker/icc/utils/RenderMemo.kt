package com.schoolbustracker.icc.utils

/** Remembers the last rendered input; [changed] is true (and stores it) only for a different value. */
class RenderMemo {
    private var last: Any? = UNSET
    fun changed(value: Any?): Boolean { if (last == value) return false; last = value; return true }
    fun reset() { last = UNSET }
    private companion object { val UNSET = Any() }
}
