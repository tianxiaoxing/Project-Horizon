package org.projecthorizon.sx

import com.nx.android.data.PortRunner
import com.nx.android.data.library.LibraryFileScanner
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [33], manifest = org.robolectric.annotation.Config.NONE)
class SxEdgeTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun useOfficialOverlayWithoutChangingNormalArgs() {
        val inputs = temp.newFolder()
        val archive = File("src/debug/assets/horizon/sx-builds/edge.zip")
        val configs = archive.inputStream().use { SxEdge.unpack(it, inputs) }
        val installed = File(configs, "edge")
        assertEquals(88, JSONObject(File(installed, "manifest.json").readText()).getJSONObject("files").length())
        assertTrue(File(installed, "overlay/porter/phone_cli.py").isFile)
        assertTrue(File(installed, "overlay/nxnative/dm/android/front_android.c").isFile)
        fun args(use: Boolean) = PortRunner.portArgs("game", "key", true, false, false, -1, edge = use)
        val normal = args(false)
        assertFalse("--config" in normal)
        val edge = args(true)
        assertEquals("edge", edge[edge.indexOf("--config") + 1])
        assertEquals(normal, edge.filterNot { it == "edge" || it == "--config" })
    }

    @Test fun unreadableOrEscapingPatchCannotRegister() {
        for (name in listOf("overlay/porter/patch.py", "overlay/porter/../../../other")) {
            val output = ByteArrayOutputStream()
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write("""{"schema":"nx2a.config.v2","title":"edge","base_code_version":"0.5.0@cedaee93","files":{"$name":"bad"}}""".toByteArray())
                zip.putNextEntry(ZipEntry(name))
                zip.write(byteArrayOf(1))
            }
            val job = temp.newFolder()
            assertTrue(runCatching { SxEdge.unpack(output.toByteArray().inputStream(), job) }.isFailure)
            assertFalse(File(job, "configs/edge/manifest.json").exists())
        }
    }

    @Test fun gameBuildLabelsComeFromTheManifest() {
        val dir = temp.newFolder()
        val manifest = File(dir, "nx2a-data.json")
        val doc = JSONObject().put("title_id","0123456789ABCDEF")
        manifest.writeText(doc.toString())
        assertFalse(LibraryFileScanner.portFromPack(dir)!!.edge)
        doc.put("built_from", JSONObject().put("kind","config").put("folder","edge"))
        manifest.writeText(doc.toString())
        assertTrue(LibraryFileScanner.portFromPack(dir)!!.edge)
    }
}
