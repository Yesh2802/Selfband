package com.noop.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SelfUpdaterTest {

    @get:Rule val tmp = TemporaryFolder()

    private val hash = "a".repeat(64)

    private fun json(
        code: Any = 4,
        name: String = "1.3.0",
        apk: String = "Selfband-1.3.0.apk",
        sha: String = hash,
    ) = """{"versionCode":$code,"versionName":"$name","apk":"$apk","sha256":"$sha","notes":"hi"}"""

    @Test fun `a well formed manifest parses`() {
        val m = SelfUpdater.parseManifest(json())
        assertNotNull(m)
        assertEquals(4, m!!.versionCode)
        assertEquals("1.3.0", m.versionName)
        assertEquals("Selfband-1.3.0.apk", m.apk)
        assertEquals(hash, m.sha256)
        assertEquals("hi", m.notes)
    }

    @Test fun `the checksum is normalised to lower case`() {
        assertEquals(hash, SelfUpdater.parseManifest(json(sha = "A".repeat(64)))!!.sha256)
    }

    @Test fun `an apk name that is a path or another host is refused`() {
        assertNull(SelfUpdater.parseManifest(json(apk = "../evil.apk")))
        assertNull(SelfUpdater.parseManifest(json(apk = "https://example.com/x.apk")))
        assertNull(SelfUpdater.parseManifest(json(apk = "dir/x.apk")))
        assertNull(SelfUpdater.parseManifest(json(apk = "notes.txt")))
    }

    @Test fun `a missing or malformed field is refused`() {
        assertNull(SelfUpdater.parseManifest(json(sha = "1234")))
        assertNull(SelfUpdater.parseManifest(json(code = 0)))
        assertNull(SelfUpdater.parseManifest(json(code = "\"x\"")))
        assertNull(SelfUpdater.parseManifest("""{"versionCode":4}"""))
        assertNull(SelfUpdater.parseManifest("not json"))
    }

    @Test fun `only a higher version code is an update`() {
        val m = SelfUpdater.parseManifest(json(code = 4))!!
        assertTrue(SelfUpdater.isNewer(m, 3))
        assertFalse(SelfUpdater.isNewer(m, 4))
        assertFalse(SelfUpdater.isNewer(m, 5))
    }

    @Test fun `sha256 of a file matches the known digest`() {
        val f = tmp.newFile("x.bin").apply { writeText("abc") }
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            SelfUpdater.sha256Hex(f),
        )
    }
}
