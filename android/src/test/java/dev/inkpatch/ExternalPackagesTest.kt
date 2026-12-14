package dev.inkpatch

import java.io.ByteArrayOutputStream
import java.util.zip.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExternalPackagesTest {
    private val binary = java.io.File(System.getProperty("patchtree.engine"))
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun publicSourcesAndIndexesAreVersioned() {
        val dir = folder.newFolder()
        var requests = 0
        val disk = Disk(dir)
        val provider =
            ExternalPackages(disk, binary) { url, _ ->
                requests++
                if (url.startsWith("https://api.github.com/"))
                    """[{"name":"path.go"},{"name":"path_test.go"}]""".toByteArray()
                else "package filepath".toByteArray()
            }
        val req = provider.resolve("module example.org/p\ngo 1.25.0", "path/filepath")!!
        provider.download(req)
        val file = provider.paths(req.dir)!!.single()
        assertEquals("package filepath", provider.file(file))
        val fresh = ExternalPackages(Disk(dir), binary) { _, _ -> error("unexpected network") }
        fresh.download(req)
        assertEquals("package filepath", fresh.file(file))
        assertEquals(2, requests)
        assertEquals(indexPrefix("a", "sha", file), indexPrefix("b", "other", file))
        assertNotEquals(
            indexPrefix("a", "sha", file),
            indexPrefix("a", "sha", file.replace("1.25.0", "1.26.1")),
        )
        assertNotEquals(indexPrefix("a", "sha", "file.go"), indexPrefix("b", "sha", "file.go"))
    }

    @Test
    fun reusesArchiveForAnotherPackage() {
        val dir = folder.newFolder()
        val req =
            ExternalPackages(Disk(dir), binary)
                .resolve("require (\n example.org/lib/v2 v2.1.3\n)", "example.org/lib/v2/p")!!
        val data = ByteArrayOutputStream()
        ZipOutputStream(data).use { zip ->
            for (p in listOf("p", "q")) {
                zip.putNextEntry(ZipEntry("${req.root}/$p/a.go"))
                zip.write("package $p".toByteArray())
                zip.closeEntry()
            }
        }
        var requests = 0
        val packages =
            ExternalPackages(Disk(dir), binary) { _, _ ->
                requests++
                data.toByteArray()
            }
        for (p in listOf("p", "q")) {
            val r = req.copy(pkg = "${req.module}/$p")
            packages.download(r)
            assertEquals("package $p", packages.file(packages.paths(r.dir)!!.single()))
        }
        assertEquals(1, requests)
    }
}
