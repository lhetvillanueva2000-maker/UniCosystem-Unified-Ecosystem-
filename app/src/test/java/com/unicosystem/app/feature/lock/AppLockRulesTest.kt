package com.unicosystem.app.feature.lock

import com.unicosystem.app.feature.lock.AppLock.Kind
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AppLockRulesTest {
    @Test fun pinRules() {
        assertNotNull(AppLock.problem(Kind.PIN, "123"))        // too short
        assertNotNull(AppLock.problem(Kind.PIN, "1111"))       // one digit repeated
        assertNotNull(AppLock.problem(Kind.PIN, "1234"))       // a run
        assertNotNull(AppLock.problem(Kind.PIN, "12a4"))       // not digits
        assertNull(AppLock.problem(Kind.PIN, "2580"))
    }

    @Test fun passwordNeedsFifteen() {
        assertNotNull(AppLock.problem(Kind.PASSWORD, "short pass"))
        assertNotNull(AppLock.problem(Kind.PASSWORD, "aaaaaaaaaaaaaaaaaaa"))
        assertNull(AppLock.problem(Kind.PASSWORD, "purple tablet at noon"))
    }

    @Test fun stackedPatternNeedsBoth() {
        assertNotNull(AppLock.problem(Kind.PATTERN, "0-1-2", 1))             // 3 dots
        assertNull(AppLock.problem(Kind.PATTERN, "0-1-2-5", 1))
        assertNotNull(AppLock.problem(Kind.PATTERN, "0-1-2-5", 2))           // only one drawn
        assertNotNull(AppLock.problem(Kind.PATTERN, "0-1-2-5|6-7", 2))       // second too short
        assertNull(AppLock.problem(Kind.PATTERN, "0-1-2-5|6-7-8-5", 2))
    }
}
