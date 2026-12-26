package de.serverutilities;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqliteTransactionTest {
    @Test
    void failedBatchRollsBackAndIsRetriedExactlyOnce(@TempDir Path folder) throws Exception {
        Path path = folder.resolve("test.db");
        try (var store = new Sqlite(path, Logger.getAnonymousLogger());
             var reader = DriverManager.getConnection("jdbc:sqlite:" + path);
             var sql = reader.createStatement()) {
            store.write(List.of(new Sqlite.Update("CREATE TABLE credits(amount INTEGER)")), true);
            var batch = List.of(new Sqlite.Update("INSERT INTO credits VALUES(?)", 25),
                new Sqlite.Update("INSERT INTO missing_table VALUES(?)", 42));
            assertThrows(CompletionException.class, () -> store.write(batch, true));
            try (var rows = sql.executeQuery("SELECT count(*) FROM credits")) {
                assertTrue(rows.next());
                assertEquals(0, rows.getInt(1));
            }
            sql.execute("CREATE TABLE missing_table(amount INTEGER)");
            store.write(List.of(new Sqlite.Update("INSERT INTO credits VALUES(?)", 10)), false);
            store.query("SELECT sum(amount) FROM credits", row -> assertEquals(35, row.getInt(1)));
            store.query("SELECT sum(amount) FROM missing_table", row -> assertEquals(42, row.getInt(1)));
        }
    }
}
