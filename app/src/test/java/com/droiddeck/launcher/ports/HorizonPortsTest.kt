package com.droiddeck.launcher.ports

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [33], manifest = org.robolectric.annotation.Config.NONE)
class HorizonPortsTest {
    private val sha = "a".repeat(64)
    private val url = "https://github.com/example/port/releases/download/v1/arm64.apk"

    @Test fun matchSteamGamesAndPreferNativeCpu() {
        val response = JSONObject("""{"ports":[{"original_platform":"pc","id":"one","name":"Game",
          "forks":[{"repo":"example/port","signer_sha256":"$sha","package":"org.example.game",
          "release":{"tag":"v1","asset":{"url":"unused","abis":["x86"]},
          "variants":[{"url":"$url","size":20,"abis":["arm64-v8a"],"sha256":"$sha"}]}}],
          "assets":[{"instructions_md":"https://store.steampowered.com/app/620/"}]}]}""")
        val port = PortCatalog.fromRecompa(response, listOf("arm64-v8a")).single()
        assertEquals(setOf("620"),port.steamAppIds)
        assertTrue(NativePortInstall.verifiedBuild(port.apks.single()))
        assertTrue(PortMatch(mapOf("620" to "本地化名称")).matches(port))
        assertFalse(PortMatch(mapOf("999" to "Game")).matches(port))
        val classic = port.copy(game = "Doom", steamAppIds = emptySet())
        assertFalse(PortMatch(mapOf("379720" to "Doom")).matches(classic))
        assertTrue(PortMatch(mapOf("2280" to "Doom Classic Edition")).matches(classic))
    }

    @Test fun restrictAutomaticDownloadToIdentifiedGithubReleases() {
        fun allowed(link: String, signer: String = sha) = NativePortInstall.verifiedBuild(PortCatalog.Apk(
            "example/port", null, link, "game.apk", 3, sha, "v1", "", "org.example.app", setOf(signer)))
        assertTrue(allowed(url))
        assertFalse(allowed(url, ""))
        assertFalse(allowed(url.replace("github.com", "github.com.example")))
        assertFalse(allowed(url.replace("/example/", "/unknown/")))
        assertFalse(allowed(url.replace("v1", "..")))
        assertFalse(allowed(url.replace(".apk", ".zip")))
    }
}
