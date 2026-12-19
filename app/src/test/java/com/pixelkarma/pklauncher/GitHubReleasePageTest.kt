package com.pixelkarma.pklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubReleasePageTest {
    private val digest = "a".repeat(64)
    private val apk = "/pixelkarma/PkLauncher/releases/download/v0.1.10/PkLauncher-0.1.10.apk"

    @Test fun findsTheOnlyApkAndItsOwnDigest() {
        val html = asset(apk, digest) +
            asset("/pixelkarma/PkLauncher/releases/download/v0.1.10/checksums.txt", "b".repeat(64))

        assertEquals(PublicReleaseApk("https://github.com$apk", digest),
            publicReleaseApk(html, "pixelkarma/pklauncher", "v0.1.10"))
    }

    @Test fun rejectsAnAmbiguousApkOrAChecksumFromAnotherAsset() {
        assertNull(publicReleaseApk(asset(apk, digest) + asset(apk.replace("PkLauncher-", "Other-"), digest),
            "pixelkarma/PkLauncher", "v0.1.10"))
        assertNull(publicReleaseApk(asset(apk, null) + asset(apk.replace(".apk", ".txt"), digest),
            "pixelkarma/PkLauncher", "v0.1.10"))
        assertNull(publicReleaseApk(asset(apk, digest), "pixelkarma/PkLauncher", "v0.1.9"))
    }

    @Test fun respectsTheLaterOfTheRetryAndWindowResetTimes() {
        assertEquals(300, githubRetryAt(100, "30", "300", "0"))
        assertEquals(130, githubRetryAt(100, "30", "300", "20"))
        assertEquals(160, githubRetryAt(100, null, "99", "0"))
    }

    private fun asset(path: String, digest: String?): String = """
        <li class="Box-row">
            <a href="$path">Download</a>
            ${digest?.let { """<clipboard-copy value="sha256:$it"></clipboard-copy>""" }.orEmpty()}
        </li>
    """.trimIndent()
}
