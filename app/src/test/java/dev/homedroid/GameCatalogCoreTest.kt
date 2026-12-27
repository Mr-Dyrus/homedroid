package dev.homedroid

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GameCatalogCoreTest {
    private val sha1 = "a".repeat(40)
    private val sha256 = "b".repeat(64)
    private fun manifest(vararg rows: JSONObject) = JSONObject().put("versions", JSONArray(rows.toList())).toString()
    private fun version(id: String = "1.21.4", type: String = "release") = JSONObject().put("id", id).put("type", type)
        .put("sha1", sha1).put("url", "https://piston-meta.mojang.com/v1/packages/$sha1/$id.json")
    private fun vanilla(id: String = "1.21.4", java: Int = 21) = JSONObject().put("id", id).put("type", "release")
        .put("javaVersion", JSONObject().put("majorVersion", java)).put("downloads", JSONObject().put("server", JSONObject()
            .put("sha1", sha1).put("size", 100).put("url", "https://piston-data.mojang.com/v1/objects/$sha1/server.jar")))
    private fun rejects(work: () -> Unit) { try { work(); fail("Expected rejection") } catch (_: IllegalArgumentException) { } }
    @Test fun releasesAreSortedAndSnapshotsAndOldVersionsExcluded() {
        val result = GameCatalogCore.vanillaVersions(manifest(version("1.18.2"), version("1.21.4"), version("25w01a", "snapshot"), version("1.16.5")))
        assertEquals(listOf("1.21.4", "1.18.2"), result.map { it.id })
        assertEquals(emptyList<String>(), GameCatalogCore.vanillaVersions(manifest()).map { it.id })
    }
    @Test fun duplicateManifestAndMissingChecksumFailClosed() {
        rejects { GameCatalogCore.vanillaVersions(manifest(version(), version())) }
        rejects { GameCatalogCore.vanillaVersions(manifest(version().put("sha1", ""))) }
        rejects { GameCatalogCore.vanillaVersions(manifest(version().put("url", "https://example.com/meta.json"))) }
    }
    @Test fun urlsCannotIntroduceRedirectHostsQueriesPortsOrCredentials() {
        for (url in listOf("http://piston-data.mojang.com/v1/objects/$sha1/server.jar", "https://piston-data.mojang.com.evil/v1/objects/$sha1/server.jar",
            "https://user@piston-data.mojang.com/v1/objects/$sha1/server.jar", "https://piston-data.mojang.com:443/v1/objects/$sha1/server.jar",
            "https://piston-data.mojang.com/v1/objects/$sha1/server.jar?x=1", "https://piston-data.mojang.com/v1/objects/$sha1/server.jar#x",
            "https://piston-data.mojang.com/v1/objects/${"c".repeat(40)}/server.jar")) {
            rejects { GameCatalogCore.vanillaArtifact("1.21.4", vanilla().apply { getJSONObject("downloads").getJSONObject("server").put("url", url) }.toString()) }
        }
    }
    @Test fun vanillaServerMetadataRequiresExactVersionRuntimeSizeAndChecksum() {
        val a = GameCatalogCore.vanillaArtifact("1.21.4", vanilla().toString())
        assertEquals("vanilla", a.software); assertEquals(21, a.java); assertEquals(21, a.javaMinimum)
        assertEquals(100L, a.size); assertEquals("SHA-1", a.algorithm)
        rejects { GameCatalogCore.vanillaArtifact("1.21.3", vanilla().toString()) }
        rejects { GameCatalogCore.vanillaArtifact("1.21.4", vanilla(java = 26).toString()) }
        rejects { GameCatalogCore.vanillaArtifact("1.21.4", vanilla().put("type", "snapshot").toString()) }
        for (size in listOf(0, -1, 300_000_000, 1.5)) rejects {
            GameCatalogCore.vanillaArtifact("1.21.4", vanilla().apply { getJSONObject("downloads").getJSONObject("server").put("size", size) }.toString())
        }
    }
    @Test fun paperUsesExistingFillParserAndAuthoritativeJavaRequirement() {
        val doc = JSONObject().put("id", 123).put("downloads", JSONObject().put("server:default", JSONObject()
            .put("url", "https://fill-data.papermc.io/v1/objects/$sha256/paper-1.21.4-123.jar")
            .put("checksums", JSONObject().put("sha256", sha256))))
        val a = GameCatalogCore.paperArtifact("1.21.4", 21, doc.toString())
        assertEquals("123", a.build); assertEquals(21, a.java); assertEquals("SHA-256", a.algorithm)
        rejects { GameCatalogCore.paperArtifact("1.21.4", 26, doc.toString()) }
        rejects { GameCatalogCore.paperArtifact("1.21.4", 21, doc.put("downloads", JSONObject()).toString()) }
    }
    @Test fun paperVersionsUseFillV3ArrayAndStableBuildSelectionIgnoresAlpha() {
        val versions = """{"versions":[{"version":{"id":"1.18.2"}},{"version":{"id":"1.21.4"}},{"version":{"id":"1.21.4-pre1"}},{"version":{"id":"1.16.5"}}]}"""
        assertEquals(listOf("1.21.4", "1.18.2"), GameCatalogCore.paperVersions(versions))
        fun build(id: Int, channel: String) = JSONObject().put("id", id).put("channel", channel).put("downloads", JSONObject().put("server:default", JSONObject()
            .put("url", "https://fill-data.papermc.io/v1/objects/$sha256/paper.jar").put("size", 100)
            .put("checksums", JSONObject().put("sha256", sha256))))
        val rows = JSONArray().put(build(999, "ALPHA")).put(build(81, "STABLE")).put(build(79, "stable"))
        val a = GameCatalogCore.paperLatest("1.21.4", 21, rows.toString())
        assertEquals("81", a.build); assertEquals(100L, a.size)
        rejects { GameCatalogCore.paperLatest("1.21.4", 21, JSONArray().put(build(999, "BETA")).toString()) }
        rejects { GameCatalogCore.paperLatest("1.21.4", 21, JSONArray().toString()) }
        rejects { GameCatalogCore.paperArtifact("1.21.4", 21, build(81, "STABLE").put("id", 1.5).toString()) }
    }
    @Test fun paperJavaMetadataRequiresVersionIdentityAndIntegerMinimum() {
        val body = """{"version":{"id":"1.21.4","java":{"version":{"minimum":21}}}}"""
        assertEquals(21, GameCatalogCore.paperMinimum(body, "1.21.4"))
        rejects { GameCatalogCore.paperMinimum(body, "1.21.3") }
        rejects { GameCatalogCore.paperMinimum(body.replace(":21", ":21.5"), "1.21.4") }
    }
    @Test fun javaBoundariesAndLegacyOrFutureRequirementsAreExplicit() {
        assertEquals(listOf(17, 21, 21, 25, 25), listOf(17, 18, 21, 22, 25).map(GameCatalogCore::javaFor))
        for (minimum in listOf(-1, 0, 8, 16, 26, Int.MAX_VALUE)) rejects { GameCatalogCore.javaFor(minimum) }
        assertTrue(GameCatalogCore.compatible(25, 21)); assertFalse(GameCatalogCore.compatible(17, 21))
        assertFalse(GameCatalogCore.compatible(22, 21)); assertFalse(GameCatalogCore.compatible(25, 26))
        assertEquals("fabric", GameCatalogCore.provider("fabric")); rejects { GameCatalogCore.provider("forge") }; rejects { GameCatalogCore.version("../latest") }
        rejects { GameCatalogCore.version("1.21-pre1") }
    }
}
