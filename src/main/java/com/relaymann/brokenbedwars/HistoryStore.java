package com.relaymann.brokenbedwars;

import org.sqlite.SQLiteDataSource;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

public final class HistoryStore implements AutoCloseable {
    private final SQLiteDataSource dataSource;

    public HistoryStore(File file) throws SQLException {
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + file.getAbsolutePath());
        this.dataSource = source;
        initialize();
    }

    private void initialize() throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS server_state (key TEXT PRIMARY KEY, value REAL NOT NULL)");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS player_history (uuid TEXT PRIMARY KEY, discoveries TEXT NOT NULL DEFAULT '', encounters INTEGER NOT NULL DEFAULT 0)");
            statement.executeUpdate("INSERT OR IGNORE INTO server_state(key, value) VALUES ('world_instability', 0.0)");
        }
    }

    public synchronized double getWorldInstability() {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement query = connection.prepareStatement("SELECT value FROM server_state WHERE key = 'world_instability'");
             ResultSet result = query.executeQuery()) {
            return result.next() ? result.getDouble(1) : 0.0;
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to read world instability", exception);
        }
    }

    public synchronized void addWorldInstability(double amount) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement update = connection.prepareStatement("UPDATE server_state SET value = MAX(0, MIN(100, value + ?)) WHERE key = 'world_instability'")) {
            update.setDouble(1, amount);
            update.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to update world instability", exception);
        }
    }

    public synchronized void setWorldInstability(double value) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement update = connection.prepareStatement("UPDATE server_state SET value = ? WHERE key = 'world_instability'")) {
            update.setDouble(1, value);
            update.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to set world instability", exception);
        }
    }

    public synchronized void recordEncounter(UUID playerId) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("INSERT INTO player_history(uuid, encounters) VALUES (?, 1) ON CONFLICT(uuid) DO UPDATE SET encounters = encounters + 1")) {
            statement.setString(1, playerId.toString());
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to record player encounter", exception);
        }
    }

    @Override
    public void close() {
    }
}
