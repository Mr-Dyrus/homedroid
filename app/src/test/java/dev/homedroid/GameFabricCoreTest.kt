package dev.homedroid

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class GameFabricCoreTest {
    private fun rejects(work: () -> Unit) { try { work(); fail("Expected rejection") } catch (_: IllegalArgumentException) { } }
    private fun directory(work: (File) -> Unit) { val root = Files.createTempDirectory("fabric-test").toFile(); try { work(root) } finally { root.deleteRecursively() } }
    private fun jar(root: File, main: String = "net.fabricmc.installer.ServerLauncher", extra: String = "data.txt", size: Int = 10): File {
        return File(root, "template.jar").also { file -> ZipOutputStream(file.outputStream()).use { out ->
            val entries = linkedMapOf("META-INF/MANIFEST.MF" to "Manifest-Version: 1.0\nMain-Class: $main\n\n".toByteArray(),
                "install.properties" to "game-version=old\nfabric-loader-version=old\n".toByteArray(), extra to ByteArray(size))
            for ((name, bytes) in entries) { out.putNextEntry(ZipEntry(name)); out.write(bytes); out.closeEntry() }
        } }
    }
    @Test fun stableGamesFilterSnapshotsAndSortNumerically() {
        assertEquals(listOf("1.21.4", "1.18.2"), GameFabricCore.games("""[{"version":"1.18.2","stable":true},{"version":"25w01a","stable":false},{"version":"1.21.4","stable":true},{"version":"1.16.5","stable":true}]"""))
    }
    @Test fun componentSelectionNeverUsesBetaOrOldUnattendedVersions() {
        val body = """[{"loader":{"version":"0.99.0","stable":false}},{"loader":{"version":"0.16.10","stable":true}},{"loader":{"version":"0.16.9","stable":true}}]"""
        assertEquals("0.16.10", GameFabricCore.stable(body, true, "0.12.0"))
        rejects { GameFabricCore.stable("""[{"version":"0.7.0","stable":true}]""", false, "0.8.0") }
        rejects { GameFabricCore.stable("[]", false, "0.8.0") }
        rejects { GameFabricCore.component("../latest") }; rejects { GameFabricCore.component("0.16.0-beta.1") }
    }
    @Test fun templateUrlCannotInjectAPathAndDigestIsMandatory() {
        assertEquals("https://maven.fabricmc.net/net/fabricmc/fabric-installer/1.0.3/fabric-installer-1.0.3-server.jar", GameFabricCore.templateUrl("1.0.3"))
        assertEquals("a".repeat(64), GameFabricCore.checksum(" A${"a".repeat(63)}\n"))
        rejects { GameFabricCore.checksum("not published") }; rejects { GameFabricCore.checksum("a".repeat(64) + " template.jar") }
        rejects { GameFabricCore.templateUrl("1.0.0?url=x") }
    }
    @Test fun assemblesExactlyOneUnattendedConfigWithoutExecutingOrChangingTemplate() = directory { root ->
        val source = jar(root); val original = source.readBytes(); val destination = File(root,"configured.jar")
        GameFabricCore.assemble(source,destination,"1.21.4","0.16.10")
        assertArrayEquals(original,source.readBytes()); GameServersCore.checkJar(destination)
        ZipFile(destination).use { zip ->
            val p = Properties().apply { zip.getInputStream(zip.getEntry("install.properties")).use(::load) }
            assertEquals("1.21.4",p.getProperty("game-version")); assertEquals("0.16.10",p.getProperty("fabric-loader-version"))
            assertEquals(1,zip.entries().asSequence().count { it.name == "install.properties" })
        }
        val again = File(root,"again.jar"); GameFabricCore.assemble(source,again,"1.21.4","0.16.10")
        assertArrayEquals(destination.readBytes(),again.readBytes())
    }
    @Test fun assemblyRejectsUnexpectedMainSignedTraversalAndBombEntries() = directory { root ->
        rejects { GameFabricCore.assemble(jar(root,main="Evil"),File(root,"out.jar"),"1.21.4","0.16.10") }
        for (path in listOf("../x", "/absolute", "a\\b", "META-INF/SIGNATURE.SF"))
            rejects { GameFabricCore.assemble(jar(root,extra=path),File(root,"out.jar"),"1.21.4","0.16.10") }
        rejects { GameFabricCore.assemble(jar(root,size=8*1024*1024+1),File(root,"out.jar"),"1.21.4","0.16.10") }
    }
    @Test fun fabricCatalogueResolvesPinnedRecipeThroughVerifiedVanillaMetadataAndCaches() {
        val sha = "b".repeat(40)
        val vanilla = """{"id":"1.21.4","type":"release","javaVersion":{"majorVersion":21},"downloads":{"server":{"size":100,"sha1":"$sha","url":"https://piston-data.mojang.com/v1/objects/$sha/server.jar"}}}""".toByteArray()
        val hash = GameCatalog.hash(vanilla,"SHA-1")
        val manifest = """{"versions":[{"id":"1.21.4","type":"release","sha1":"$hash","url":"https://piston-meta.mojang.com/v1/packages/$hash/1.21.4.json"}]}""".toByteArray()
        val calls = mutableListOf<String>(); var digest = "a".repeat(64)
        val client = GameCatalogClient({ url -> calls += url
            when {
                url == GameCatalogCore.MANIFEST -> manifest
                url.startsWith("https://piston-meta.mojang.com/v1/") -> vanilla
                url.endsWith("/game") -> """[{"version":"1.21.4","stable":true}]""".toByteArray()
                url.endsWith("/loader/1.21.4") -> """[{"loader":{"version":"0.16.10","stable":true}}]""".toByteArray()
                url.endsWith("/installer") -> """[{"version":"1.0.3","stable":true}]""".toByteArray()
                url.endsWith(".jar.sha256") -> digest.toByteArray()
                else -> error("Unexpected network request $url")
            }
        })
        assertEquals("1.21.4",client.versions("fabric").getJSONArray("versions").getString(0))
        val a = client.resolve("fabric","1.21.4")
        assertEquals("0.16.10/1.0.3",a.build); assertEquals(21,a.java); assertEquals("fabric",a.software)
        assertEquals(digest,a.checksum); assertEquals("0.16.10",a.loader)
        val count = calls.size; assertEquals(a,client.resolve("fabric","1.21.4")); assertEquals(count,calls.size)
        digest = "unavailable"; rejects { client.resolve("fabric","1.21.4",true) }
    }
    @Test fun fabricRegistryRoundTripAndSourceVersusAssembledMetadataRemainDistinct() = directory { root ->
        val store = GameServersCore.Store(File(root,"instances"))
        val i = GameServersCore.create(JSONObject().put("name","Mods").put("software","fabric").put("port",25566),emptyList())
        store.prepare(i); store.save(listOf(i)); assertEquals(i,store.all().single())
        val temp = File.createTempFile(".game-download-",".part",store.dir(i.id))
        GameFabricCore.assemble(jar(root),temp,"1.21.4","0.16.10")
        val a = GameCatalogCore.Artifact("fabric","1.21.4","0.16.10/1.0.3",21,21,GameFabricCore.templateUrl("1.0.3"),"SHA-256","a".repeat(64),null,"0.16.10","1.0.3")
        GameInstallCore.activate(store.dir(i.id),temp,a)
        val installed = GameInstallCore.installed(store.dir(i.id))!!
        assertEquals("fabric-unattended-v1",installed.getString("recipe")); assertEquals(a.checksum,installed.getString("checksum"))
        assertEquals(GameFabricCore.sha256(store.jar(i.id)),installed.getString("jarSha256"))
    }
}
