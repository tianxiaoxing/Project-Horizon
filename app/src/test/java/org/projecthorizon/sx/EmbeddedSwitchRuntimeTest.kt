package org.projecthorizon.sx

import com.nx.android.data.PortRunner
import com.nx.android.data.library.LibraryFileScanner
import com.nx.android.domain.PlayerApiRevision
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class EmbeddedSwitchRuntimeTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun latestAndLegacyMarkersSelectTheirOwnRuntime() {
        val id = "0100000000000000"
        val profileHash = "ab".repeat(32)
        val pack = temp.newFolder("test-data")
        File(pack, "nx2a-data.json").writeText(JSONObject().put("title_id", id)
            .put("profile_h", profileHash).toString())
        val runtimes = temp.newFolder("runtimes")
        val marker = File(runtimes, "$id/build.json").apply { parentFile!!.mkdirs() }

        val modern = JSONObject().put("profile_h", profileHash).put("romfs", "")
        marker.writeText(modern.toString())
        val converted = requireNotNull(LibraryFileScanner.portFromPack(pack, runtimes))
        assertTrue(converted.runnable)
        assertEquals("libdmhost.so", converted.marker?.hostName)

        marker.writeText(modern.put("profile_h", "cd".repeat(32)).toString())
        assertFalse(requireNotNull(LibraryFileScanner.portFromPack(pack, runtimes)).runnable)

        val legacy = JSONObject().put("profile_h", profileHash)
            .put("player_api_revision", PlayerApiRevision.CURRENT).put("no_lsfg", true)
        marker.writeText(legacy.toString())
        val existing = requireNotNull(LibraryFileScanner.portFromPack(pack, runtimes))
        assertTrue(existing.runnable)
        assertEquals("libdmplay.so", existing.marker?.hostName)
    }

    @Test fun conversionUsesThePhoneCliAndItsSystemLanguageOption() {
        val args = PortRunner.portArgs("local.nsp", "local.keys", touch = true, fps60 = false,
            experimental = false, aliasHeadroom = -1)
        assertEquals(listOf("-m", "porter.phone_cli", "port"), args.take(3))
        assertEquals("system", args[args.indexOf("--language") + 1])
        assertFalse("--no-lsfg" in args)
        assertFalse("--language-preferred" in args)
    }
}
