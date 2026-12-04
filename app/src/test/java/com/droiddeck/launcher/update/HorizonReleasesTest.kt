package com.droiddeck.launcher.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HorizonReleasesTest {
    private val packageName = "org.projecthorizon.integrated.p3.integration.frontend"
    private val signer = "a".repeat(64)
    private val sha256 = "b".repeat(64)

    @Test fun projectTagsRouteToThreeSeparateChannels() {
        val releases = JSONArray().put(release(27, "recovery")).put(release(26, "preview"))
            .put(release(24)).put(release(25)).put(release(40).put("draft", true))
        val catalog = HorizonReleases.parse(releases, packageName, signer, checkedAt = 100L)
        assertEquals("v3.2.0.25", catalog.stable?.tag)
        assertEquals("v3.2.0.26-preview", catalog.preview?.tag)
        assertEquals("v3.2.0.27-recovery", catalog.recovery?.tag)
        assertEquals(packageName, catalog.stable?.apk?.packageName)
        assertEquals(sha256, catalog.stable?.apk?.sha256)
        assertEquals(signer, catalog.stable?.apk?.signerSha256)
        assertEquals(catalog.recovery?.tag, AppUpdates.readCachedCatalog(AppUpdates.writeCatalog(catalog)).recovery?.tag)
    }

    @Test fun foreignUrlMissingDigestAndWrongFilenameAreNotOfferedForInstall() {
        val wrongUrl = release(25)
        asset(wrongUrl).put("browser_download_url", "https://github.com/Another/Fork/releases/download/v3.2.0.25/Project-Horizon-3.2.0.25-arm64.apk")
        val noDigest = release(26)
        asset(noDigest).remove("digest")
        val wrongApk = release(27)
        asset(wrongApk).put("name", "DroidDeck-0.7.11.apk")
        for (row in listOf(wrongUrl, noDigest, wrongApk)) {
            val parsed = HorizonReleases.parse(JSONArray().put(row), packageName, signer, checkedAt = 0L)
            assertNotNull(parsed.stable)
            assertNull(parsed.stable?.apk)
        }
    }

    @Test fun plainTagMarkedPrereleaseStaysInPreview() {
        val releases = JSONArray().put(release(23).put("prerelease", true)).put(release(22).put("prerelease", true))
        val catalog = HorizonReleases.parse(releases, packageName, signer, checkedAt = 0L)
        assertNull(catalog.stable)
        assertEquals("v3.2.0.23", catalog.preview?.tag)
        assertNotNull(catalog.preview?.apk)
    }

    @Test fun ownReleaseComparesInstalledVersionCodeRatherThanUpstreamCommit() {
        val catalog = HorizonReleases.parse(JSONArray().put(release(25)), packageName, signer, checkedAt = 0L)
        val stable = AppUpdates.Follow(AppUpdates.Channel.STABLE)
        fun installed(code: Int) = AppUpdates.Installed("local-build", 0, "3.2.0.$code", code, updatable = true)
        assertEquals(AppUpdates.Offer.UPDATE, AppUpdates.offer(catalog, stable, installed(24)))
        assertEquals(AppUpdates.Offer.CURRENT, AppUpdates.offer(catalog, stable, installed(25)))
        assertEquals(AppUpdates.Offer.AHEAD, AppUpdates.offer(catalog, stable, installed(26)))
    }

    private fun release(code: Int, track: String? = null): JSONObject {
        val tag = "v3.2.0.$code" + if (track == null) "" else "-$track"
        val name = "Project-Horizon-3.2.0.$code-arm64.apk"
        return JSONObject().put("tag_name", tag).put("assets", JSONArray().put(
            JSONObject().put("name", name).put("state", "uploaded").put("size", 453_553_645L)
                .put("digest", "sha256:$sha256").put("browser_download_url", "${HorizonReleases.PAGE}/download/$tag/$name"),
        ))
    }

    private fun asset(release: JSONObject): JSONObject = release.getJSONArray("assets").getJSONObject(0)
}
