package dev.homedroid

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GameContentCoreTest {
    private fun directory(work: (File) -> Unit) { val root = Files.createTempDirectory("content-test").toFile(); try { work(root) } finally { root.deleteRecursively() } }
    private fun rejects(work: () -> Unit) { try { work(); fail("Expected rejection") } catch (_: IllegalArgumentException) { } }
    private fun jar(root: File, path: String = "fabric.mod.json", text: String = """{"schemaVersion":1,"id":"example","name":"Example <mod>","version":"1.2.3","depends":{"fabricloader":">=0.16.0","minecraft":["1.21.4","1.21.5"]}}"""): File = File.createTempFile("content-", ".part",root).also { file ->
        ZipOutputStream(file.outputStream()).use { out -> out.putNextEntry(ZipEntry(path)); out.write(text.toByteArray()); out.closeEntry() }
    }
    @Test fun fabricMetadataDoesNotNeedRunnableMainAndExposesDeclaredConstraints() = directory { root ->
        val info = GameContentCore.inspect(jar(root),"fabric")
        assertEquals("example",info.id); assertEquals("Example <mod>",info.name); assertEquals("1.2.3",info.version)
        assertEquals(2,info.depends.getJSONArray("minecraft").length()); assertEquals("*",info.environment)
    }
    @Test fun pluginMetadataReadsOnlyTopLevelScalarsWithoutInterpretingYaml() = directory { root ->
        val file = jar(root,"plugin.yml","name: 'MyPlugin'\nversion: \"1.2.3\"\ndescription: !untrusted anything\ncommands:\n  name: nested\n")
        val info = GameContentCore.inspect(file,"paper")
        assertEquals("myplugin",info.id); assertEquals("MyPlugin",info.name); assertEquals("1.2.3",info.version)
        rejects { GameContentCore.inspect(jar(root,"plugin.yml","name: !java Dangerous\nversion: 1\n"),"paper") }
        rejects { GameContentCore.inspect(jar(root,"plugin.yml","name: A\nname: B\nversion: 1\n"),"paper") }
    }
    @Test fun unsupportedMetadataHugeEntriesAndWrongPlatformAreRejected() = directory { root ->
        rejects { GameContentCore.inspect(jar(root,text="""{"schemaVersion":2,"id":"example","version":"1"}"""),"fabric") }
        rejects { GameContentCore.inspect(jar(root),"paper") }
        rejects { GameContentCore.inspect(jar(root,"fabric.mod.json","x".repeat(256*1024+1)),"fabric") }
        rejects { GameContentCore.inspect(jar(root,"fabric.mod.json","""{"schemaVersion":1,"id":"../x","version":"1"}"""),"fabric") }
        rejects { GameContentCore.folder("vanilla") }
        assertEquals("fabric-api-0.119.3+1.21.4.jar", GameContentCore.name("fabric-api-0.119.3+1.21.4.jar"))
        for (name in listOf("../x.jar","a/b.jar","a\\b.jar",".hidden.jar","x.jar/../../world","a.jar\n","x..jar")) rejects { GameContentCore.name(name) }
    }
    @Test fun uploadsAreDisabledThenCanEnableDisableAndDeleteWithoutTouchingConfig() = directory { root ->
        val instance = File(root,"instance").apply { mkdir() }; val store = GameContentCore.Store(instance,"fabric")
        val uploaded = store.upload(jar(root),"Example.jar")
        assertEquals("Example.jar.disabled",uploaded.getString("file")); assertFalse(uploaded.getBoolean("enabled"))
        val config = File(instance,"config").apply { mkdir() }; File(config,"example.json").writeText("precious")
        val hash = uploaded.getString("sha256")
        store.mutate("Example.jar.disabled",hash,"enable"); assertTrue(store.list().single().getBoolean("enabled"))
        store.mutate("Example.jar",hash,"disable"); assertFalse(store.list().single().getBoolean("enabled"))
        store.mutate("Example.jar.disabled",hash,"delete"); assertTrue(store.list().isEmpty())
        assertEquals("precious",File(config,"example.json").readText())
    }
    @Test fun duplicateIdsFilenamesAndClientOnlyModsCannotUpload() = directory { root ->
        val instance = File(root,"instance").apply { mkdir() }; val store = GameContentCore.Store(instance,"fabric")
        store.upload(jar(root),"Example.jar")
        rejects { store.upload(jar(root),"Other.jar") }
        rejects { store.upload(jar(root,text="""{"schemaVersion":1,"id":"other","version":"1"}"""),"EXAMPLE.jar") }
        rejects { store.upload(jar(root,text="""{"schemaVersion":1,"id":"clientmod","version":"1","environment":"client"}"""),"Client.jar") }
        rejects { store.upload(jar(root),"Disabled.jar.disabled") }
    }
    @Test fun revisionsAreRehashedBeforeMutationsAndCacheCannotAuthorizeTampering() = directory { root ->
        val instance = File(root,"instance").apply { mkdir() }; val store = GameContentCore.Store(instance,"fabric")
        val row = store.upload(jar(root),"Example.jar"); val old = row.getString("sha256")
        val file = File(instance,"mods/Example.jar.disabled"); val size = file.length(); val time = file.lastModified()
        val changed = file.readBytes(); changed[changed.lastIndex] = (changed.last()+1).toByte(); file.writeBytes(changed); file.setLastModified(time)
        assertEquals(size,file.length())
        rejects { store.mutate("Example.jar.disabled",old,"enable") }
        assertTrue(file.exists()); assertFalse(File(instance,"mods/Example.jar").exists())
    }
    @Test fun symlinksInInstanceContentDirectoryOrFilesCannotBeFollowed() = directory { root ->
        val target = File(root,"target").apply { mkdir() }; val instance = File(root,"instance").apply { mkdir() }
        Files.createSymbolicLink(File(instance,"mods").toPath(),target.toPath())
        rejects { GameContentCore.Store(instance,"fabric").list() }
        File(instance,"mods").delete(); File(instance,"mods").mkdir()
        val external = jar(root)
        Files.createSymbolicLink(File(instance,"mods/Example.jar").toPath(),external.toPath())
        val store = GameContentCore.Store(instance,"fabric"); assertTrue(store.list().isEmpty())
        rejects { store.mutate("Example.jar",GameFabricCore.sha256(external),"delete") }
        assertTrue(external.exists())
    }
    @Test fun commitGuardRejectsEndedServiceBeforeAnyActivationOrRemoval() = directory { root ->
        val instance = File(root,"instance").apply { mkdir() }; val store = GameContentCore.Store(instance,"fabric")
        val stage = jar(root)
        try { store.upload(stage,"Example.jar") { throw IllegalStateException("owner ended") }; fail() } catch (_: IllegalStateException) { }
        assertTrue(stage.exists()); assertTrue(store.list().isEmpty())
        val row = store.upload(stage,"Example.jar")
        try { store.mutate("Example.jar.disabled",row.getString("sha256"),"delete") { throw IllegalStateException("owner ended") }; fail() } catch (_: IllegalStateException) { }
        assertEquals(1,store.list().size)
    }
    @Test fun malformedJarsAreVisibleWithErrorAndCanBeRemovedByRevision() = directory { root ->
        val mods = File(root,"mods").apply { mkdir() }; File(mods,"Broken.jar").writeText("not a zip")
        val store = GameContentCore.Store(root,"fabric"); val row = store.list().single()
        assertTrue(row.has("error")); assertTrue(row.has("sha256"))
        row.put("file","malicious cache mutation")
        assertEquals("Broken.jar",store.list().single().getString("file"))
        store.mutate("Broken.jar",row.getString("sha256"),"delete"); assertTrue(store.list().isEmpty())
    }
    @Test fun retryRecoversOnlyRecognizedInterruptedUploadStages() = directory { root ->
        val stage = File.createTempFile(".content-", ".part", root).apply { writeText("partial") }
        val world = File(root,"world").apply { mkdir() }; val data = File(world,"level.dat").apply { writeText("valuable") }
        val unknown = File(root,"other.part").apply { writeText("not owned") }
        GameContentCore.recoverStaging(root)
        assertFalse(stage.exists()); assertEquals("valuable",data.readText()); assertTrue(unknown.exists())
        val external = File(root,"outside").apply { writeText("keep") }
        Files.createSymbolicLink(File(root,".content-123.part").toPath(),external.toPath())
        rejects { GameContentCore.recoverStaging(root) }
        assertEquals("keep",external.readText())
    }

}
