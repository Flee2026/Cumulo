package cumulo.data

import java.security.MessageDigest

object MigrationIntegrity {
    val expectedSha256: Map<String, String> = java.util.Collections.unmodifiableMap(linkedMapOf(
        "0001_initial_schema.sql" to "5b4431e844cd38841784ed9f0ebf5e906ee9152757d796827eff0ff5dad577a3",
        "0002_consolidate_schema.sql" to "50a9d39bc60d54ae040e1a96a6e535f6ba129a4c92d0a7231a0a038b65680bd2",
        "0003_stars_repeat_festivals.sql" to "43b816230e3d5fd9e5c33dbb037a0639babec9ed2a449f60096b5c4e1d274399",
        "0004_due_seconds.sql" to "d768a83323bd8428ce89aff321b308a8c2219e5ca6590b998535a4d0e1311f77",
        "0005_repeat_year_months.sql" to "ab2fc14d71f7f42bfdbb126705c944edd424d1ba2a969077e9908adbde6af2f3",
        "0006_holiday_key_kind.sql" to "299a311f44fb9d31660a37c105ff017c9c17ee6ed44ac4929a571847c559a375",
        "0007_trash_and_timeline_order.sql" to "1fefc66a8dee704d61baa97d7e1d035f4a543b13df91a4d21ae956f89900bad3",
        "0008_drop_timeline_order.sql" to "0f646a7969318f12279464446fa58fccd87feb92e8a695adfb692cb51b5ef10e",
        "0009_dimension_subject.sql" to "8657363c8ba50977af86bf661fd606dffe5de157a22e62427349dbc0e0573ee5",
        "0010_drop_occurrence_local_display.sql" to "562698567c10feb3c294fb879c6bf216dda84c46fd2146ad24dc63a5391486ec",
        "0011_todo_order_and_drop_dimension_color.sql" to "5c9c9ef41b3e26b2a16b5d7af4b7d70691f0da71b0553015a49f2b172a6f7cf0",
        "0012_reminder_deliveries.sql" to "a0b736059dcb834934914d38a780f17c5f72559d8e93651b4eca61f46cdab1f5",
        "0013_reminder_series.sql" to "6b0986e6331e640bbd6f8ca4d18f2563e6682fc95fae06b4bf0ca3381b15f813",
    ))

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

    fun verifyAssets(assets: Map<String, ByteArray>) {
        check(assets.keys == expectedSha256.keys) {
            "Migration assets differ from the published migration set"
        }
        for ((name, expected) in expectedSha256) {
            val actual = sha256(checkNotNull(assets[name]))
            check(actual == expected) { "Published migration $name checksum mismatch" }
        }
    }

    fun verifyAsset(fileName: String, bytes: ByteArray) {
        val expected = checkNotNull(expectedSha256[fileName]) {
            "Unregistered migration asset: $fileName"
        }
        check(sha256(bytes) == expected) { "Published migration $fileName asset checksum mismatch" }
    }
}
