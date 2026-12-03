package app.zhuiju.nativeapp.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CalendarSyncErrorTest {
    @Test
    fun securityFailureExplainsHowToRecover() {
        assertEquals("无法访问系统日历，请检查日历权限", calendarSyncError(SecurityException()))
    }

    @Test
    fun unexpectedSyncFailureDoesNotExposeRawExceptionText() {
        assertEquals("系统日历同步失败，请稍后重试", calendarSyncError(IllegalStateException("internal")))
    }
}