package com.mohen.mophotos

import com.mohen.mophotos.update.SemanticVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateVersionTest {

    @Test
    fun strictTagAndComparisonWork() {
        val v100 = SemanticVersion.parseStrictTag("v1.0.0")!!
        val v101 = SemanticVersion.parseStrictTag("v1.0.1")!!
        val v110 = SemanticVersion.parseStrictTag("v1.1.0")!!
        val v200 = SemanticVersion.parseStrictTag("v2.0.0")!!

        assertTrue(v101 > v100)
        assertTrue(v110 > v101)
        assertTrue(v200 > v110)
        assertNull(SemanticVersion.parseStrictTag("1.0.1"))
        assertNull(SemanticVersion.parseStrictTag("v1.0.1-beta1"))
    }

    @Test
    fun extractExpectedSha256ParsesStandardChecksumLines() {
        val hash = "462a45eced4d1e279303ec134f82b88a65c4ed8e84a88bf6c707e30297f7f347"
        val sums = """
            $hash  MoPhotos-v1.0.1.apk
            0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef *other.zip
        """.trimIndent()

        assertEquals(hash, SemanticVersion.extractExpectedSha256(sums, "MoPhotos-v1.0.1.apk"))
        assertNull(SemanticVersion.extractExpectedSha256(sums, "MoPhotos-v1.0.2.apk"))
    }
}
