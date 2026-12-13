package cumulo.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class MigrationIntegrityTest {
    @Test
    fun allPublishedMigrationAssetsMatchManifest() {
        val root = File("src/main/assets/db/migrations")
        val assets = root.listFiles()
            .orEmpty()
            .filter { it.isFile && it.extension == "sql" }
            .associate { it.name to it.readBytes() }
        MigrationIntegrity.verifyAssets(assets)
        assertEquals((1..CumuloDatabase.SCHEMA_VERSION).toList(), MigrationIntegrity.expectedSha256.keys.map { it.take(4).toInt() })
    }
}
