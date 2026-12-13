package cumulo.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SqlScriptSplitterTest {
    @Test
    fun `keeps trigger body semicolons with trigger statement`() {
        val statements = splitSqlStatements(
            """
            CREATE TRIGGER items_due_second_insert
            BEFORE INSERT ON items
            WHEN (NEW.due_minute IS NULL) IS NOT (NEW.due_second IS NULL)
            BEGIN
                SELECT RAISE(ABORT, 'due_second must be set iff due_minute is set');
            END;
            CREATE TRIGGER items_due_second_update
            BEFORE UPDATE OF due_minute, due_second ON items
            WHEN (NEW.due_minute IS NULL) IS NOT (NEW.due_second IS NULL)
            BEGIN
                SELECT RAISE(ABORT, 'due_second must be set iff due_minute is set');
            END;
            CREATE INDEX idx_items_due ON items(owner_id, due_date, due_minute, due_second);
            """.trimIndent(),
        )

        assertEquals(3, statements.size)
        assertTrue(statements[0].startsWith("CREATE TRIGGER items_due_second_insert"))
        assertTrue(statements[0].contains("RAISE(ABORT"))
        assertTrue(statements[0].endsWith("END"))
        assertTrue(statements[1].startsWith("CREATE TRIGGER items_due_second_update"))
        assertTrue(statements[1].endsWith("END"))
        assertTrue(statements[2].startsWith("CREATE INDEX idx_items_due"))
    }

    @Test
    fun `does not split semicolons inside strings or comments`() {
        val statements = splitSqlStatements(
            """
            INSERT INTO messages(value) VALUES ('first; it''s still text');
            -- an ignored ; comment
            /* and an ignored ; block comment */
            INSERT INTO messages(value) VALUES ("second; value");
            """.trimIndent(),
        )

        assertEquals(2, statements.size)
        assertTrue(statements[0].contains("'first; it''s still text'"))
        assertTrue(statements[1].contains("\"second; value\""))
    }
}
