package fr.messenfeur.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {

    private fun release(tag: String, prerelease: Boolean = '-' in tag, draft: Boolean = false) =
        UpdateCheck.Release(tag, "https://example.invalid/$tag", draft, prerelease)

    private fun v(text: String) = Version.parse(text)!!

    @Test
    fun versionsSortLikeSemver() {
        val ordered = listOf("1.0.0-alpha", "1.0.0-beta.1", "1.0.0-beta.2", "1.0.0-beta.10", "1.0.0-rc.1", "1.0.0", "1.0.1", "1.1.0", "2.0.0")
        ordered.zipWithNext().forEach { (a, b) -> assertTrue("$a < $b", v(a) < v(b)) }
        assertEquals(0, v("1.0.0+build").compareTo(v("1.0.0")))
        assertNull(Version.parse("next"))
    }

    @Test
    fun betaSeesNewerBetasAndReleases() {
        val releases = listOf(release("v1.0.0-beta.2"), release("v1.0.0-beta.1"), release("v0.9.0"))
        assertEquals("v1.0.0-beta.2", UpdateCheck.newestUpdate("1.0.0-beta.1", releases)?.tag)
        assertEquals("v1.0.0", UpdateCheck.newestUpdate("1.0.0-beta.2", releases + release("v1.0.0"))?.tag)
        assertNull(UpdateCheck.newestUpdate("1.0.0-beta.2", releases))
    }

    @Test
    fun stableIgnoresPrereleasesAndDrafts() {
        val releases = listOf(release("v1.1.0-beta.1"), release("v1.0.1", draft = true), release("v1.0.0"))
        assertNull(UpdateCheck.newestUpdate("1.0.0", releases))
        assertEquals("v1.0.2", UpdateCheck.newestUpdate("1.0.0", releases + release("v1.0.2"))?.tag)
    }
}
