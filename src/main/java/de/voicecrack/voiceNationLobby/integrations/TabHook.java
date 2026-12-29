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
import java.util.logging.Level;

public final class TabHook implements AutoCloseable {
    private final JavaPlugin plugin;
    private final DatabaseManager database;
    private final PlaytimeCache playtimeCache;
    private final List<PlayerPlaceholder> placeholders = new ArrayList<>();
    private volatile DatabaseManager.LeaderboardSnapshot leaderboard =
            new DatabaseManager.LeaderboardSnapshot(List.of(), java.util.Map.of());
    private volatile long leaderboardRefreshAt;
    private volatile boolean closed;
    private PlaceholderManager manager;

    public TabHook(JavaPlugin plugin, DatabaseManager database, PlaytimeCache playtimeCache) {
        this.plugin = plugin;
        this.database = database;
        this.playtimeCache = playtimeCache;
    }

    public void register() {
        if (manager != null) throw new IllegalStateException("Lobby TAB placeholders are already registered.");
        TabAPI api = TabAPI.getInstance();
        if (api == null) throw new IllegalStateException("TAB is enabled but its API is unavailable.");
        manager = api.getPlaceholderManager();
        register("%voicenation_playtime%", player -> formatPlaytime(playtimeCache.seconds(player.getUniqueId())));
        register("%voicenation_playtime_seconds%", player -> Long.toString(playtimeCache.seconds(player.getUniqueId())));
        for (int rank = 1; rank <= 10; rank++) {
            int place = rank;
            register("%voicenation_lb_playtime_" + rank + "%", player -> leaderboardLine(place));
        }
        refreshLeaderboard();
    }

    private void register(String identifier, java.util.function.Function<TabPlayer, String> value) {
        placeholders.add(manager.registerPlayerPlaceholder(identifier, 1000, value));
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
        manager = null;
    }
}
