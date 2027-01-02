package de.voicecrack.voiceNationLobby.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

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
    private final Map<UUID, PlayerSkin> playerSkins = new ConcurrentHashMap<>();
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
            hikariConfig.setDriverClassName("org.mariadb.jdbc.Driver");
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
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS vn_leaderboard_stats ("
                        + "gamemode VARCHAR(32) NOT NULL, uuid VARCHAR(36) NOT NULL, "
                        + "username VARCHAR(32) NOT NULL, score BIGINT NOT NULL DEFAULT 0, "
                        + "PRIMARY KEY (gamemode, uuid))");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS vn_server_playtime ("
                        + "uuid VARCHAR(36) NOT NULL, server_name VARCHAR(32) NOT NULL, "
                        + "seconds BIGINT NOT NULL DEFAULT 0, PRIMARY KEY (uuid, server_name))");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS vn_player_profiles ("
                        + "uuid VARCHAR(36) PRIMARY KEY, textures_value MEDIUMTEXT NOT NULL, "
                        + "textures_signature MEDIUMTEXT NULL, updated_at BIGINT NOT NULL)");
                loadPlayerSkins(connection);
                statement.executeUpdate("INSERT IGNORE INTO vn_server_playtime (uuid, server_name, seconds) "
                        + "SELECT p.uuid, 'lobby', p.total_playtime_seconds FROM vn_players p "
                        + "WHERE p.total_playtime_seconds > 0 AND NOT EXISTS "
                        + "(SELECT 1 FROM vn_server_playtime s WHERE s.uuid=p.uuid)");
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

    public CompletableFuture<Void> savePlaytime(Player player, long playtimeSeconds) {
        UUID uuid = player.getUniqueId();
        String username = player.getName();
        boolean bedrock = username.startsWith(".");
        long lastSeen = System.currentTimeMillis();
        return start().thenRunAsync(() -> {
            try (Connection connection = source.getConnection();
                 PreparedStatement playerStatement = connection.prepareStatement(
                         "INSERT INTO vn_players (uuid, username, is_bedrock, last_seen, total_playtime_seconds) "
                                 + "VALUES (?, ?, ?, ?, 0) ON DUPLICATE KEY UPDATE username=VALUES(username), "
                                 + "is_bedrock=VALUES(is_bedrock), last_seen=VALUES(last_seen)");
                 PreparedStatement playtimeStatement = connection.prepareStatement(
                         "INSERT INTO vn_server_playtime (uuid, server_name, seconds) VALUES (?, ?, ?) "
                                  + "ON DUPLICATE KEY UPDATE seconds=GREATEST(seconds, VALUES(seconds))");
                 PreparedStatement totalStatement = connection.prepareStatement(
                         "UPDATE vn_players SET total_playtime_seconds=(SELECT COALESCE(SUM(seconds), 0) "
                                 + "FROM vn_server_playtime WHERE uuid=?) WHERE uuid=?")) {
                playerStatement.setString(1, uuid.toString());
                playerStatement.setString(2, username);
                playerStatement.setBoolean(3, bedrock);
                playerStatement.setLong(4, lastSeen);
                playerStatement.executeUpdate();
                playtimeStatement.setString(1, uuid.toString());
                playtimeStatement.setString(2, config.serverName());
                playtimeStatement.setLong(3, Math.max(0, playtimeSeconds));
                playtimeStatement.executeUpdate();
                totalStatement.setString(1, uuid.toString());
                totalStatement.setString(2, uuid.toString());
                totalStatement.executeUpdate();
            } catch (SQLException exception) {
                throw new CompletionException(exception);
            }
        });
    }

    public CompletableFuture<Long> playtime(UUID uuid) {
        return start().thenApplyAsync(ignored -> {
            try (Connection connection = source.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT COALESCE(SUM(seconds), 0) FROM vn_server_playtime WHERE uuid=?")) {
                statement.setString(1, uuid.toString());
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next()) throw new SQLException("Playtime sum query returned no result.");
                    return result.getLong(1);
                }
            } catch (SQLException exception) {
                throw new CompletionException(exception);
            }
        });
    }

    public CompletableFuture<Long> otherServerPlaytime(UUID uuid) {
        return start().thenApplyAsync(ignored -> {
            try (Connection connection = source.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT COALESCE(SUM(seconds), 0) FROM vn_server_playtime "
                                 + "WHERE uuid=? AND server_name <> ?")) {
                statement.setString(1, uuid.toString());
                statement.setString(2, config.serverName());
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next()) throw new SQLException("Other-server playtime query returned no result.");
                    return result.getLong(1);
                }
            } catch (SQLException exception) {
                throw new CompletionException(exception);
            }
        });
    }

    public CompletableFuture<Void> backfillOfflinePlaytimes(Map<UUID, Long> playtimes) {
        Map<UUID, Long> snapshot = Map.copyOf(playtimes);
        if (snapshot.isEmpty()) return CompletableFuture.completedFuture(null);
        return start().thenRunAsync(() -> {
            try (Connection connection = source.getConnection();
                 PreparedStatement playtimeStatement = connection.prepareStatement(
                         "INSERT INTO vn_server_playtime (uuid, server_name, seconds) VALUES (?, ?, ?) "
                                 + "ON DUPLICATE KEY UPDATE seconds=GREATEST(seconds, VALUES(seconds))");
                 PreparedStatement totalStatement = connection.prepareStatement(
                         "UPDATE vn_players SET total_playtime_seconds=(SELECT COALESCE(SUM(seconds), 0) "
                                 + "FROM vn_server_playtime WHERE uuid=?) WHERE uuid=?")) {
                for (Map.Entry<UUID, Long> entry : snapshot.entrySet()) {
                    if (entry.getValue() <= 0) continue;
                    playtimeStatement.setString(1, entry.getKey().toString());
                    playtimeStatement.setString(2, config.serverName());
                    playtimeStatement.setLong(3, entry.getValue());
                    playtimeStatement.executeUpdate();
                    totalStatement.setString(1, entry.getKey().toString());
                    totalStatement.setString(2, entry.getKey().toString());
                    totalStatement.executeUpdate();
                }
            } catch (SQLException exception) {
                throw new CompletionException(exception);
            }
        });
    }

    public CompletableFuture<LeaderboardSnapshot> leaderboardSnapshot() {
        return start().thenApplyAsync(ignored -> {
            try (Connection connection = source.getConnection()) {
                List<LeaderboardEntry> playtime = new ArrayList<>();
                try (PreparedStatement statement = connection.prepareStatement(
                         "SELECT p.username, CASE WHEN COUNT(s.uuid) > 0 THEN SUM(s.seconds) "
                                 + "ELSE p.total_playtime_seconds END AS score "
                                 + "FROM vn_players p LEFT JOIN vn_server_playtime s ON s.uuid=p.uuid "
                                 + "GROUP BY p.uuid, p.username, p.total_playtime_seconds "
                                 + "ORDER BY score DESC LIMIT 10");
                     ResultSet result = statement.executeQuery()) {
                    while (result.next()) {
                        playtime.add(new LeaderboardEntry(
                                result.getString("username"), result.getLong("score")));
                    }
                }
                List<String> gamemodes = new ArrayList<>();
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT DISTINCT gamemode FROM vn_leaderboard_stats");
                     ResultSet result = statement.executeQuery()) {
                    while (result.next()) {
                        String gamemode = result.getString("gamemode");
                        if (gamemode != null && !gamemode.isBlank()) gamemodes.add(gamemode);
                    }
                }
                Map<String, List<LeaderboardEntry>> gameModes = new HashMap<>();
                for (String gamemode : gamemodes) {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "SELECT username, score FROM vn_leaderboard_stats "
                                    + "WHERE gamemode=? ORDER BY score DESC LIMIT 10")) {
                        statement.setString(1, gamemode);
                        try (ResultSet result = statement.executeQuery()) {
                            List<LeaderboardEntry> entries = new ArrayList<>();
                            while (result.next()) {
                                entries.add(new LeaderboardEntry(
                                        result.getString("username"), result.getLong("score")));
                            }
                            gameModes.put(gamemode.toLowerCase(Locale.ROOT), List.copyOf(entries));
                        }
                    }
                }
                return new LeaderboardSnapshot(playtime, gameModes);
            } catch (SQLException exception) {
                throw new CompletionException(exception);
            }
        });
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

    public CompletableFuture<Void> savePlayerSkin(UUID uuid, String value, String signature) {
        PlayerSkin skin = new PlayerSkin(value, signature);
        playerSkins.put(uuid, skin);
        long updatedAt = System.currentTimeMillis();
        return start().thenRunAsync(() -> {
            try (Connection connection = source.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "INSERT INTO vn_player_profiles "
                                 + "(uuid, textures_value, textures_signature, updated_at) VALUES (?, ?, ?, ?) "
                                 + "ON DUPLICATE KEY UPDATE textures_value=VALUES(textures_value), "
                                 + "textures_signature=VALUES(textures_signature), updated_at=VALUES(updated_at)")) {
                statement.setString(1, uuid.toString());
                statement.setString(2, skin.value());
                statement.setString(3, skin.signature());
                statement.setLong(4, updatedAt);
                statement.executeUpdate();
            } catch (SQLException exception) {
                throw new CompletionException(exception);
            }
        });
    }

    public PlayerSkin cachedPlayerSkin(UUID uuid) {
        return playerSkins.get(uuid);
    }

    private void loadPlayerSkins(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT uuid, textures_value, textures_signature FROM vn_player_profiles");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                UUID uuid = UUID.fromString(result.getString("uuid"));
                playerSkins.putIfAbsent(uuid, new PlayerSkin(
                        result.getString("textures_value"), result.getString("textures_signature")));
            }
        }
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

    @Override
    public void close() {
        HikariDataSource current = source;
        if (current != null && !current.isClosed()) current.close();
    }

    public record RewardState(boolean ready, int streak, long remainingMillis) {
    }

    public record ClaimResult(boolean claimed, int streak, long remainingMillis) {
    }

    public record LeaderboardEntry(String username, long score) {
    }

    public record LeaderboardSnapshot(List<LeaderboardEntry> playtime,
                                     Map<String, List<LeaderboardEntry>> gameModes) {
        public LeaderboardSnapshot {
            playtime = List.copyOf(playtime);
            Map<String, List<LeaderboardEntry>> snapshot = new HashMap<>();
            gameModes.forEach((gamemode, entries) -> snapshot.put(gamemode, List.copyOf(entries)));
            gameModes = Map.copyOf(snapshot);
        }
    }

    public record PlayerSkin(String value, String signature) {
    }
}
