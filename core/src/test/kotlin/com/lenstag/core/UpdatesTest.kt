package com.lenstag.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdatesTest {
    @Test fun readsBuildNumberFromReleaseTag() {
        assertEquals(7, Updates.buildNumber("build-7"))
        assertEquals(12, Updates.buildNumber("v-build-12"))
        assertNull(Updates.buildNumber("latest"))
        assertNull(Updates.buildNumber("build-"))
    }

    @Test fun onlyNewerBuildsAreOffered() {
        assertTrue(Updates.isNewer("build-3", installedBuild = 2))
        assertFalse(Updates.isNewer("build-2", installedBuild = 2))
        assertFalse(Updates.isNewer("build-1", installedBuild = 2))
        assertFalse(Updates.isNewer("weird", installedBuild = 2))
    }
}
