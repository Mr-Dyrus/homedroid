package dev.homedroid

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class GameCatalogTest {
    private fun paperProjects() = """{"versions":[{"version":{"id":"1.21.4"}},{"version":{"id":"1.21.3"}}]}""".toByteArray()
    @Test fun catalogueCachesForTenMinutesAndExplicitRefreshIsHonest() {
        var now = 0L; var calls = 0; var fail = false
        val client = GameCatalogClient({ calls++; if (fail) throw IOException("offline"); paperProjects() }, { now })
        val first = client.versions("paper"); first.getJSONArray("versions").put("mutation")
        assertEquals(2, client.versions("paper").getJSONArray("versions").length()); assertEquals(1, calls)
        now = 600_000_000_000L; client.versions("paper"); assertEquals(2, calls)
        client.versions("paper", true); assertEquals(3, calls)
        fail = true
        try { client.versions("paper", true); fail("Refresh must report failure") } catch (_: IOException) { }
        assertEquals(2, client.versions("paper").getJSONArray("versions").length()); assertEquals(4, calls)
    }
    @Test fun paperResolutionIsExplicitCachedAndUsesPinnedDownloadIdentity() {
        val calls = mutableListOf<String>(); val sha = "b".repeat(64)
        val client = GameCatalogClient({ url -> calls += url
            when {
                url.endsWith("/builds") -> """[{"id":123,"channel":"STABLE","downloads":{"server:default":{"url":"https://fill-data.papermc.io/v1/objects/$sha/paper.jar","checksums":{"sha256":"$sha"}}}}]""".toByteArray()
                url.contains("/versions/") -> """{"version":{"id":"${url.substringAfterLast('/')}","java":{"version":{"minimum":21}}}}""".toByteArray()
                else -> paperProjects()
            }
        })
        assertTrue(calls.isEmpty())
        val a = client.resolve("paper", "1.21.4"); assertEquals(sha, a.checksum); assertEquals("123", a.build)
        assertEquals(2, calls.size); client.resolve("paper", "1.21.4"); assertEquals(2, calls.size)
        client.resolve("paper", "1.21.4", true); assertEquals(4, calls.size)
        repeat(17) { client.resolve("paper", "1.21.${it + 10}") }
        val before = calls.size; client.resolve("paper", "1.21.4"); assertEquals(before + 2, calls.size)
    }
    @Test fun vanillaMetadataMustMatchManifestDigestBeforeParsingAndCachesResolvedResult() {
        val sha = "c".repeat(40)
        val meta = """{"id":"1.21.4","type":"release","javaVersion":{"majorVersion":21},"downloads":{"server":{"size":100,"sha1":"$sha","url":"https://piston-data.mojang.com/v1/objects/$sha/server.jar"}}}""".toByteArray()
        val hash = GameCatalog.hash(meta, "SHA-1")
        val url = "https://piston-meta.mojang.com/v1/packages/$hash/1.21.4.json"
        val manifest = JSONObject().put("versions", JSONArray().put(JSONObject().put("id", "1.21.4").put("type", "release")
            .put("sha1", hash).put("url", url))).toString().toByteArray()
        var calls = 0; var corrupt = false
        val client = GameCatalogClient({ path -> calls++; if (path == GameCatalogCore.MANIFEST) manifest else if (corrupt) "{}".toByteArray() else meta })
        val a = client.resolve("vanilla", "1.21.4"); assertEquals(sha, a.checksum); assertEquals("SHA-1", a.algorithm)
        client.resolve("vanilla", "1.21.4"); assertEquals(2, calls)
        corrupt = true
        try { client.resolve("vanilla", "1.21.4", true); fail("Must reject changed metadata") } catch (_: IllegalStateException) { }
    }
    @Test fun malformedUnsupportedAndOversizedRequestsNeverBecomeCachedSuccess() {
        var calls = 0
        val client = GameCatalogClient({ calls++; ByteArray(GameCatalogCore.MAX_JSON + 1) })
        try { client.versions("paper"); fail() } catch (_: IllegalArgumentException) { }
        try { client.versions("paper"); fail() } catch (_: IllegalArgumentException) { }
        assertEquals(2, calls)
        try { client.resolve("paper", "../../latest"); fail() } catch (_: IllegalArgumentException) { }
        try { client.versions("fabric"); fail() } catch (_: IllegalArgumentException) { }
        assertEquals(2, calls)
    }
}
