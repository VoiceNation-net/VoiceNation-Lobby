package de.voicecrack.voiceNationLobby.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import org.bukkit.OfflinePlayer;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

public final class DatabaseManager implements AutoCloseable {
    private static final long DAILY_MILLIS = TimeUnit.HOURS.toMillis(24);
    private static final Set<String> SHARED_TABLES =
            Set.of("vn_players", "vn_friends", "vn_friend_requests", "vn_reports");

    private final LobbyConfig config;
    private final BiConsumer<UUID, String> playerServerConsumer;
    private final Map<UUID, String> playerCache = new ConcurrentHashMap<>();
    private volatile HikariDataSource source;
    private CompletableFuture<Void> startup;

    public DatabaseManager(LobbyConfig config, BiConsumer<UUID, String> playerServerConsumer) {
        this.config = config;
        this.playerServerConsumer = playerServerConsumer;
    }

    public synchronized CompletableFuture<Void> start() {
        if (startup != null) return startup;
        LobbyConfig.DatabaseSettings settings = config.databaseSettings();
        startup = CompletableFuture.runAsync(() -> {
            HikariConfig hikariConfig = new HikariConfig();
            hikariConfig.setJdbcUrl("jdbc:mariadb://" + settings.host() + ":" + settings.port()
                    + "/" + settings.schema() + "?useUnicode=true&characterEncoding=utf8");
            hikariConfig.setDriverClassName(org.mariadb.jdbc.Driver.class.getName());
            hikariConfig.setUsername(settings.username());
            hikariConfig.setPassword(settings.password());
            hikariConfig.setMaximumPoolSize(settings.poolSize());
            hikariConfig.setConnectionTimeout(settings.connectionTimeoutMillis());
            hikariConfig.setPoolName("VoiceNation-Lobby");
            source = new HikariDataSource(hikariConfig);
            try (Connection connection = source.getConnection();
                 Statement statement = connection.createStatement()) {
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS vn_rewards ("
                        + "uuid VARCHAR(36) PRIMARY KEY, last_daily_claim BIGINT NOT NULL DEFAULT 0, "
                        + "streak INT NOT NULL DEFAULT 0)");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS vn_lobby_settings ("
                        + "uuid VARCHAR(36) PRIMARY KEY, visibility VARCHAR(16) NOT NULL DEFAULT 'ALL')");
                for (String table : SHARED_TABLES) {
                    try (ResultSet ignored = statement.executeQuery("SELECT * FROM " + table + " LIMIT 0")) {
                        // Validate that each shared Core table is present and readable.
                    }
                }
            } catch (SQLException exception) {
                close();
                throw new CompletionException(exception);
            }
        });
        return startup;
    }

    public CompletableFuture<String> loadVisibility(UUID uuid) {
        return start().thenApplyAsync(ignored -> {
            try (Connection connection = source.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT visibility FROM vn_lobby_settings WHERE uuid=?")) {
                statement.setString(1, uuid.toString());
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? result.getString("visibility") : "ALL";
                }
            } catch (SQLException exception) {
                throw new CompletionException(exception);
            }
        });
    }

    public CompletableFuture<Void> saveVisibility(UUID uuid, String visibility) {
        return start().thenRunAsync(() -> {
            try (Connection connection = source.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "INSERT INTO vn_lobby_settings (uuid, visibility) VALUES (?, ?) "
                                 + "ON DUPLICATE KEY UPDATE visibility=VALUES(visibility)")) {
                statement.setString(1, uuid.toString());
                statement.setString(2, visibility);
                statement.executeUpdate();
            } catch (SQLException exception) {
                throw new CompletionException(exception);
            }
        });
    }

    public void seedOfflinePlayers(OfflinePlayer[] players) {
        for (OfflinePlayer player : players) {
            if (player.getUniqueId() != null && player.getName() != null) {
                playerCache.put(player.getUniqueId(), player.getName());
            }
        }
    }

    public void rememberPlayer(UUID uuid, String name) {
        playerCache.put(uuid, name);
    }

    public CompletableFuture<Void> loadPlayerCache() {
        return CompletableFuture.runAsync(() -> {
            for (Map<String, Object> row : readRows("vn_players")) {
                UUID uuid = uuidValue(row, "uuid", "player_uuid", "unique_id", "java_uuid", "bedrock_uuid");
                String name = stringValue(row, "username", "name", "player_name", "last_name");
                if (uuid != null && name != null) playerCache.put(uuid, name);
                String currentServer = stringValue(row, "current_server", "server", "server_name");
                if (uuid != null && currentServer != null) playerServerConsumer.accept(uuid, currentServer);
            }
        });
    }

    public CompletableFuture<List<UUID>> friends(UUID owner) {
        return CompletableFuture.supplyAsync(() -> {
            List<UUID> result = new ArrayList<>();
            for (Map<String, Object> row : readRows("vn_friends")) {
                UUID first = uuidValue(row, "player_uuid", "owner_uuid", "user_uuid", "uuid", "player");
                UUID second = uuidValue(row, "friend_uuid", "target_uuid", "friend", "friend_id");
                if (first == null || second == null) continue;
                Object status = row.get("status");
                if (status != null && status.toString().toLowerCase(Locale.ROOT).contains("pending")) continue;
                if (first.equals(owner)) result.add(second);
                else if (second.equals(owner)) result.add(first);
            }
            return result.stream().distinct().toList();
        });
    }

    public CompletableFuture<List<Map<String, Object>>> requestsFor(UUID target) {
        return CompletableFuture.supplyAsync(() -> readRows("vn_friend_requests").stream()
                .filter(row -> target.equals(uuidValue(row, "target_uuid", "to_uuid", "receiver_uuid",
                        "recipient_uuid", "friend_uuid")))
                .toList());
    }

    public CompletableFuture<Void> respondRequest(UUID target, UUID sender, boolean accept) {
        return CompletableFuture.runAsync(() -> {
            try (Connection connection = source.getConnection()) {
                connection.setAutoCommit(false);
                List<String> columns = columns(connection, "vn_friend_requests");
                String receiver = chooseColumn(columns, "target_uuid", "to_uuid", "receiver_uuid",
                        "recipient_uuid", "friend_uuid");
                String senderColumn = chooseColumn(columns, "sender_uuid", "from_uuid", "requester_uuid",
                        "player_uuid", "uuid");
                if (receiver == null || senderColumn == null) {
                    throw new SQLException("Friend request schema is missing UUID columns.");
                }
                try (PreparedStatement delete = connection.prepareStatement("DELETE FROM vn_friend_requests WHERE "
                        + receiver + "=? AND " + senderColumn + "=?")) {
                    delete.setString(1, target.toString());
                    delete.setString(2, sender.toString());
                    delete.executeUpdate();
                }
                if (accept) {
                    List<String> friendColumns = columns(connection, "vn_friends");
                    String first = chooseColumn(friendColumns, "player_uuid", "owner_uuid", "user_uuid", "uuid");
                    String second = chooseColumn(friendColumns, "friend_uuid", "target_uuid", "friend");
                    if (first == null || second == null) {
                        throw new SQLException("Friend table schema is missing UUID columns.");
                    }
                    try (PreparedStatement insert = connection.prepareStatement(
                            "INSERT INTO vn_friends (" + first + "," + second + ") VALUES (?,?)")) {
                        insert.setString(1, target.toString());
                        insert.setString(2, sender.toString());
                        insert.executeUpdate();
                    }
                }
                connection.commit();
            } catch (SQLException exception) {
                throw new CompletionException(exception);
            }
        });
    }

    public CompletableFuture<RewardState> reward(UUID uuid) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection connection = source.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT last_daily_claim, streak FROM vn_rewards WHERE uuid=?")) {
                statement.setString(1, uuid.toString());
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next()) return new RewardState(true, 0, 0);
                    long last = result.getLong("last_daily_claim");
                    long remaining = Math.max(0, last + DAILY_MILLIS - System.currentTimeMillis());
                    return new RewardState(remaining == 0, result.getInt("streak"), remaining);
                }
            } catch (SQLException exception) {
                throw new CompletionException(exception);
            }
        });
    }

    public CompletableFuture<ClaimResult> claimReward(UUID uuid) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection connection = source.getConnection()) {
                connection.setAutoCommit(false);
                long last = 0;
                int streak = 0;
                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT IGNORE INTO vn_rewards (uuid,last_daily_claim,streak) VALUES (?,0,0)")) {
                    insert.setString(1, uuid.toString());
                    insert.executeUpdate();
                }
                try (PreparedStatement select = connection.prepareStatement(
                        "SELECT last_daily_claim, streak FROM vn_rewards WHERE uuid=? FOR UPDATE")) {
                    select.setString(1, uuid.toString());
                    try (ResultSet result = select.executeQuery()) {
                        if (result.next()) {
                            last = result.getLong("last_daily_claim");
                            streak = result.getInt("streak");
                        }
                    }
                }
                long now = System.currentTimeMillis();
                long remaining = Math.max(0, last + DAILY_MILLIS - now);
                if (remaining > 0) {
                    connection.rollback();
                    return new ClaimResult(false, streak, remaining);
                }
                streak = last == 0 || now - last > DAILY_MILLIS * 2 ? 1 : streak + 1;
                try (PreparedStatement upsert = connection.prepareStatement(
                        "INSERT INTO vn_rewards (uuid,last_daily_claim,streak) VALUES (?,?,?) "
                                + "ON DUPLICATE KEY UPDATE last_daily_claim=VALUES(last_daily_claim), "
                                + "streak=VALUES(streak)")) {
                    upsert.setString(1, uuid.toString());
                    upsert.setLong(2, now);
                    upsert.setInt(3, streak);
                    upsert.executeUpdate();
                }
                connection.commit();
                return new ClaimResult(true, streak, 0);
            } catch (SQLException exception) {
                throw new CompletionException(exception);
            }
        });
    }

    public CompletableFuture<Map.Entry<UUID, String>> findPlayer(String query) {
        return CompletableFuture.supplyAsync(() -> {
            for (Map.Entry<UUID, String> entry : playerCache.entrySet()) {
                if (entry.getValue().equalsIgnoreCase(query)) return entry;
            }
            for (Map<String, Object> row : readRows("vn_players")) {
                String name = stringValue(row, "username", "name", "player_name", "last_name");
                if (name == null || !name.equalsIgnoreCase(query)) continue;
                UUID uuid = uuidValue(row, "uuid", "player_uuid", "unique_id", "java_uuid", "bedrock_uuid");
                if (uuid != null) {
                    playerCache.put(uuid, name);
                    return Map.entry(uuid, name);
                }
            }
            return null;
        });
    }

    public CompletableFuture<Map<String, Object>> findReport(String reportId) {
        return CompletableFuture.supplyAsync(() -> {
            for (Map<String, Object> report : readRows("vn_reports")) {
                String id = stringValue(report, "id", "report_id", "uuid");
                if (reportId.equals(id)) return report;
            }
            return null;
        });
    }

    public CompletableFuture<Boolean> resolveReport(int reportId, String handledBy, String status) {
        if (!status.equals("ACCEPTED") && !status.equals("DENIED")) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid report resolution status."));
        }
        return CompletableFuture.supplyAsync(() -> {
            try (Connection connection = source.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "UPDATE vn_reports SET status=?, handled_by=? WHERE id=? AND status='OPEN'")) {
                statement.setString(1, status);
                statement.setString(2, handledBy);
                statement.setInt(3, reportId);
                return statement.executeUpdate() > 0;
            } catch (SQLException exception) {
                throw new CompletionException(exception);
            }
        });
    }

    public String cachedName(UUID uuid) {
        return playerCache.getOrDefault(uuid, uuid.toString());
    }

    public Map<UUID, String> knownNames() {
        return Map.copyOf(playerCache);
    }

    public CompletableFuture<Map<UUID, String>> loadKnownPlayers() {
        return start().thenApplyAsync(ignored -> {
            Map<UUID, String> players = new HashMap<>();
            for (Map<String, Object> row : readRows("vn_players")) {
                UUID uuid = uuidValue(row, "uuid", "player_uuid", "unique_id", "java_uuid", "bedrock_uuid");
                String name = stringValue(row, "username", "name", "player_name", "last_name");
                if (uuid == null || name == null) continue;
                players.put(uuid, name);
                playerCache.put(uuid, name);
            }
            return Map.copyOf(players);
        });
    }

    public UUID uuidValue(Map<String, Object> row, String... keys) {
        for (String key : keys) {
            Object value = row.get(key);
            if (value == null) continue;
            try {
                return UUID.fromString(value.toString());
            } catch (IllegalArgumentException ignored) {
                for (Map.Entry<UUID, String> entry : playerCache.entrySet()) {
                    if (entry.getValue().equalsIgnoreCase(value.toString())) return entry.getKey();
                }
            }
        }
        return null;
    }

    public String stringValue(Map<String, Object> row, String... keys) {
        for (String key : keys) {
            Object value = row.get(key);
            if (value != null && !value.toString().isBlank()) return value.toString();
        }
        return null;
    }

    private List<Map<String, Object>> readRows(String table) {
        if (!SHARED_TABLES.contains(table)) throw new IllegalArgumentException("Unexpected database table.");
        try (Connection connection = source.getConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT * FROM " + table)) {
            List<Map<String, Object>> rows = new ArrayList<>();
            int count = result.getMetaData().getColumnCount();
            while (result.next()) {
                Map<String, Object> row = new HashMap<>();
                for (int i = 1; i <= count; i++) {
                    row.put(result.getMetaData().getColumnLabel(i).toLowerCase(Locale.ROOT), result.getObject(i));
                }
                rows.add(row);
            }
            return rows;
        } catch (SQLException exception) {
            throw new CompletionException(exception);
        }
    }

    private List<String> columns(Connection connection, String table) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (ResultSet result = connection.getMetaData().getColumns(connection.getCatalog(), null, table, null)) {
            while (result.next()) columns.add(result.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
        }
        return columns;
    }

    private String chooseColumn(List<String> columns, String... choices) {
        for (String choice : choices) if (columns.contains(choice)) return choice;
        return null;
    }

    @Override
    public void close() {
        HikariDataSource current = source;
        if (current != null && !current.isClosed()) current.close();
    }

    public record RewardState(boolean ready, int streak, long remainingMillis) {
    }

    public record ClaimResult(boolean claimed, int streak, long remainingMillis) {
    }
}
