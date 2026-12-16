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

    public HistoryStore(File file, double startingInstability) throws SQLException {
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + file.getAbsolutePath());
        this.dataSource = source;
        double initial = Double.isFinite(startingInstability)
                ? Math.max(0.0, Math.min(100.0, startingInstability)) : 0.0;
        initialize(initial);
    }

    private void initialize(double startingInstability) throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS server_state (key TEXT PRIMARY KEY, value REAL NOT NULL)");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS player_history (uuid TEXT PRIMARY KEY, discoveries TEXT NOT NULL DEFAULT '', encounters INTEGER NOT NULL DEFAULT 0)");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS player_discoveries (uuid TEXT NOT NULL, discovery_key TEXT NOT NULL, discovered_at INTEGER NOT NULL, PRIMARY KEY(uuid, discovery_key))");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS server_discoveries (discovery_key TEXT PRIMARY KEY, discovered_at INTEGER NOT NULL)");
            try (PreparedStatement insert = connection.prepareStatement("INSERT OR IGNORE INTO server_state(key, value) VALUES ('world_instability', ?)")) {
                insert.setDouble(1, startingInstability);
                insert.executeUpdate();
            }
        }
    }

    public synchronized double getWorldInstability() {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement query = connection.prepareStatement("SELECT value FROM server_state WHERE key = 'world_instability'");
             ResultSet result = query.executeQuery()) {
            if (!result.next()) return 0.0;
            double value = result.getDouble(1);
            return Double.isFinite(value) ? Math.max(0.0, Math.min(100.0, value)) : 0.0;
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to read world instability", exception);
        }
    }

    public synchronized void addWorldInstability(double amount) {
        if (!Double.isFinite(amount)) return;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement update = connection.prepareStatement("UPDATE server_state SET value = MAX(0, MIN(100, value + ?)) WHERE key = 'world_instability'")) {
            update.setDouble(1, amount);
            update.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to update world instability", exception);
        }
    }

    public synchronized void setWorldInstability(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("World instability must be finite");
        value = Math.max(0.0, Math.min(100.0, value));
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

    public synchronized boolean recordPlayerDiscovery(UUID playerId, String discoveryKey) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT OR IGNORE INTO player_discoveries(uuid, discovery_key, discovered_at) VALUES (?, ?, ?)")) {
            statement.setString(1, playerId.toString());
            statement.setString(2, discoveryKey);
            statement.setLong(3, System.currentTimeMillis());
            return statement.executeUpdate() > 0;
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to record player discovery", exception);
        }
    }

    public synchronized boolean recordServerDiscovery(String discoveryKey) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT OR IGNORE INTO server_discoveries(discovery_key, discovered_at) VALUES (?, ?)")) {
            statement.setString(1, discoveryKey);
            statement.setLong(2, System.currentTimeMillis());
            return statement.executeUpdate() > 0;
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to record server discovery", exception);
        }
    }

    public synchronized int getEncounterCount(UUID playerId) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT encounters FROM player_history WHERE uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getInt(1) : 0;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to read player encounter history", exception);
        }
    }

    public synchronized int getPlayerDiscoveryCount(UUID playerId) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM player_discoveries WHERE uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getInt(1) : 0;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to read player discoveries", exception);
        }
    }

    public synchronized int getServerDiscoveryCount() {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT COUNT(*) FROM server_discoveries");
             ResultSet result = statement.executeQuery()) {
            return result.next() ? result.getInt(1) : 0;
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to read server discoveries", exception);
        }
    }

    @Override
    public void close() {
    }
}
