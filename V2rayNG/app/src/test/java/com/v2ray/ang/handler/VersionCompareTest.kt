package com.v2ray.ang.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VersionCompareTest {

    @Test
    fun plainReleasesCompareByNumericCore() {
        assertTrue(UpdateCheckerManager.compareVersions("2.4.5", "2.4.4") > 0)
        assertTrue(UpdateCheckerManager.compareVersions("2.4.4", "2.4.5") < 0)
        assertEquals(0, UpdateCheckerManager.compareVersions("2.4.5", "2.4.5"))
        assertEquals(0, UpdateCheckerManager.compareVersions("2.4.5", "2.4.5.0"))
        assertEquals(0, UpdateCheckerManager.compareVersions("2.4", "2.4.0"))
        assertTrue(UpdateCheckerManager.compareVersions("2.10.0", "2.9.9") > 0)
        assertTrue(UpdateCheckerManager.compareVersions("10.0.0", "9.9.9") > 0)
    }

    @Test
    fun forkRevisionSuffixIsNewerThanItsBaseRelease() {
        // The fork ships "2.4.5-1" as the first build on top of upstream 2.4.5, so a user on 2.4.5
        // must be offered the update and a user on 2.4.5-1 must not be offered 2.4.5.
        assertTrue(UpdateCheckerManager.compareVersions("2.4.5-1", "2.4.5") > 0)
        assertTrue(UpdateCheckerManager.compareVersions("2.4.5", "2.4.5-1") < 0)
        assertEquals(0, UpdateCheckerManager.compareVersions("2.4.5-1", "2.4.5-1"))
    }

    @Test
    fun revisionSuffixComparesNumerically() {
        assertTrue(UpdateCheckerManager.compareVersions("2.4.5-2", "2.4.5-1") > 0)
        assertTrue(UpdateCheckerManager.compareVersions("2.4.5-10", "2.4.5-9") > 0)
        assertTrue(UpdateCheckerManager.compareVersions("2.4.5-1", "2.4.6") < 0)
        assertTrue(UpdateCheckerManager.compareVersions("2.4.6", "2.4.5-9") > 0)
    }

    @Test
    fun tagPrefixesAndUnparsableSuffixesDoNotThrow() {
        assertEquals(0, UpdateCheckerManager.compareVersions("v2.4.5-1", "2.4.5-1"))
        assertTrue(UpdateCheckerManager.compareVersions("v2.4.5", "v2.4.4") > 0)
        assertEquals(0, UpdateCheckerManager.compareVersions("2.4.5+build7", "2.4.5+build7"))
        // A non-numeric suffix falls back to a lexicographic comparison; the point is that it stays
        // total and deterministic instead of throwing NumberFormatException.
        assertTrue(UpdateCheckerManager.compareVersions("2.4.5-beta", "2.4.5-alpha") > 0)
        assertEquals(0, UpdateCheckerManager.compareVersions("2.4.5-beta", "2.4.5-beta"))
        assertEquals(0, UpdateCheckerManager.compareVersions("2.4.5-", "2.4.5"))
    }
}
