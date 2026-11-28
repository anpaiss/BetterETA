package com.anpaiss.bettereta

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeFieldAmPmTest {
    private val en = arrayOf("AM", "PM")

    @Test fun twelveHour() = assertEquals("2:45" to "PM", NativeField.splitAmPm("2:45 PM", en))
    @Test fun narrowSpace() = assertEquals("11:05" to "AM", NativeField.splitAmPm("11:05 AM", en))
    @Test fun approx() = assertEquals("~2:45" to "PM", NativeField.splitAmPm("~2:45 PM", en))
    @Test fun twentyFourHour() = assertEquals("14:45" to "", NativeField.splitAmPm("14:45", en))
    @Test fun wordEndingInMarker() = assertEquals("NO ROUTE PM" to "", NativeField.splitAmPm("NO ROUTE PM", en))
}
