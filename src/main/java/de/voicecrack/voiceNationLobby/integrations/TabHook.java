package de.voicecrack.voiceNationLobby.integrations;

import de.voicecrack.voiceNationLobby.database.DatabaseManager;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import me.neznamy.tab.api.TabAPI;
import me.neznamy.tab.api.TabPlayer;
import me.neznamy.tab.api.placeholder.PlaceholderManager;
import me.neznamy.tab.api.placeholder.PlayerPlaceholder;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.logging.Level;

public final class TabHook implements AutoCloseable {
    private final JavaPlugin plugin;
    private final DatabaseManager database;
    private final ConcurrentMap<UUID, Long> playtimes = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Long> playtimeRefreshAt = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> playtimeRefreshInProgress = ConcurrentHashMap.newKeySet();
    private final List<PlayerPlaceholder> placeholders = new ArrayList<>();
    private volatile DatabaseManager.LeaderboardSnapshot leaderboard =
            new DatabaseManager.LeaderboardSnapshot(List.of(), java.util.Map.of());
    private volatile long leaderboardRefreshAt;
    private volatile boolean closed;
    private PlaceholderManager manager;

    public TabHook(JavaPlugin plugin, DatabaseManager database) {
        this.plugin = plugin;
        this.database = database;
    }

    public void register() {
        if (manager != null) throw new IllegalStateException("Lobby TAB placeholders are already registered.");
        TabAPI api = TabAPI.getInstance();
        if (api == null) throw new IllegalStateException("TAB is enabled but its API is unavailable.");
        manager = api.getPlaceholderManager();
        register("%voicenation_playtime%", player -> formatPlaytime(playtime(player.getUniqueId())));
        register("%voicenation_playtime_seconds%", player -> Long.toString(playtime(player.getUniqueId())));
        for (int rank = 1; rank <= 10; rank++) {
            int place = rank;
            register("%voicenation_lb_playtime_" + rank + "%", player -> leaderboardLine(place));
        }
        refreshLeaderboard();
    }

    private void register(String identifier, java.util.function.Function<TabPlayer, String> value) {
        placeholders.add(manager.registerPlayerPlaceholder(identifier, 1000, value));
    }

    private long playtime(UUID uuid) {
        long now = System.currentTimeMillis();
        if (!closed && now >= playtimeRefreshAt.getOrDefault(uuid, 0L)
                && playtimeRefreshInProgress.add(uuid)) {
            playtimeRefreshAt.put(uuid, now + 30_000);
            database.playtime(uuid).whenComplete((seconds, failure) -> {
                playtimeRefreshInProgress.remove(uuid);
                if (closed) return;
                if (failure != null) {
                    plugin.getLogger().log(Level.WARNING, "Could not refresh TAB playtime for " + uuid + ".", failure);
                    playtimeRefreshAt.put(uuid, System.currentTimeMillis() + 10_000);
                } else {
                    playtimes.put(uuid, Math.max(0, seconds));
                }
            });
        }
        return playtimes.getOrDefault(uuid, 0L);
    }

    private String leaderboardLine(int rank) {
        refreshLeaderboard();
        List<DatabaseManager.LeaderboardEntry> entries = leaderboard.playtime();
        if (rank > entries.size()) return "<dark_gray>#" + rank + " ---</dark_gray>";
        DatabaseManager.LeaderboardEntry entry = entries.get(rank - 1);
        return "<#FF55FF>#" + rank + "</#FF55FF> <white>" + LobbyText.escape(entry.username())
                + "</white> <dark_gray>┃</dark_gray> <gray>" + formatPlaytime(entry.score()) + "</gray>";
    }

    private void refreshLeaderboard() {
        long now = System.currentTimeMillis();
        if (closed || now < leaderboardRefreshAt) return;
        leaderboardRefreshAt = now + 10_000;
        database.leaderboardSnapshot().whenComplete((snapshot, failure) -> {
            if (closed) return;
            if (failure != null) {
                plugin.getLogger().log(Level.WARNING, "Could not refresh TAB playtime leaderboard.", failure);
                leaderboardRefreshAt = System.currentTimeMillis() + 10_000;
            } else {
                leaderboard = snapshot;
            }
        });
    }

    private String formatPlaytime(long totalSeconds) {
        long seconds = Math.max(0, totalSeconds);
        return seconds / 3600 + "h " + seconds % 3600 / 60 + "m";
    }

    @Override
    public void close() {
        closed = true;
        if (manager != null) {
            for (PlayerPlaceholder placeholder : placeholders) {
                try {
                    manager.unregisterPlaceholder(placeholder);
                } catch (RuntimeException exception) {
                    plugin.getLogger().log(Level.WARNING, "Could not unregister TAB placeholder "
                            + placeholder.getIdentifier() + ".", exception);
                }
            }
        }
        placeholders.clear();
        playtimes.clear();
        playtimeRefreshAt.clear();
        playtimeRefreshInProgress.clear();
        manager = null;
    }
}
