package de.serverutilities;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

/** One connection, one ordered writer. No Bukkit objects cross the thread boundary. */
final class Sqlite implements AutoCloseable {
    record Update(String sql, Object... args) {}
    interface Row { void accept(ResultSet row) throws SQLException; }

    private final Connection connection;
    private final Logger logger;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
        Thread.ofPlatform().name("ServerUtilities-SQLite").factory());
    private final List<Update> outstanding = new ArrayList<>();

    Sqlite(Path file, Logger logger) {
        this.logger = logger;
        try {
            Class.forName("org.sqlite.JDBC");
            connection = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
            try (var statement = connection.createStatement()) {
                statement.execute("PRAGMA busy_timeout=5000");
                statement.execute("PRAGMA journal_mode=WAL");
            } catch (SQLException ex) {
                connection.close();
                throw ex;
            }
        } catch (ReflectiveOperationException | SQLException e) {
            throw new IllegalStateException("Cannot open " + file, e);
        }
    }

    private void commit() throws SQLException {
        if (outstanding.isEmpty()) {
            return;
        }
        connection.setAutoCommit(false);
        try {
            // Reuse a prepared statement for consecutive rows, preserving transaction order.
            int index = 0;
            while (index < outstanding.size()) {
                String sql = outstanding.get(index).sql();
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    do {
                        Update update = outstanding.get(index++);
                        for (int i = 0; i < update.args().length; i++) {
                            statement.setObject(i + 1, update.args()[i]);
                        }
                        statement.executeUpdate();
                    } while (index < outstanding.size() && sql.equals(outstanding.get(index).sql()));
                }
            }
            connection.commit();
            outstanding.clear();
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    void write(List<Update> batch, boolean wait) {
        if (batch.isEmpty() && !wait) {
            return;
        }
        var task = CompletableFuture.runAsync(() -> {
            outstanding.addAll(batch);
            try {
                commit();
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "SQLite transaction rolled back. Pending updates retained for retry.", e);
                throw new IllegalStateException(e);
            }
        }, worker);
        if (wait) {
            task.join();
        }
    }

    // Only startup and explicit history requests read from disk. Wait for preceding commits.
    void query(String sql, Row row, Object... args) {
        write(List.of(), true);
        try (var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            try (var results = statement.executeQuery()) {
                while (results.next()) {
                    row.accept(results);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("SQLite query failed", e);
        }
    }

    @Override
    public void close() {
        worker.close();
        try {
            connection.close();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot close SQLite database", e);
        }
    }
}
