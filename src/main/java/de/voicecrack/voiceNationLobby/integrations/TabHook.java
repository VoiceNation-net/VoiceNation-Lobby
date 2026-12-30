package de.voicecrack.voiceNationLobby.integrations;

import de.voicecrack.voiceNationLobby.database.DatabaseManager;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.logging.Level;

public final class TabHook implements AutoCloseable {
    private static final String TAB_API_CLASS = "me.neznamy.tab.api.TabAPI";

    private final JavaPlugin plugin;
    private final DatabaseManager database;
    private final PlaytimeCache playtimeCache;
    private volatile DatabaseManager.LeaderboardSnapshot leaderboard =
            new DatabaseManager.LeaderboardSnapshot(List.of(), java.util.Map.of());
    private volatile long leaderboardRefreshAt;
    private volatile boolean closed;
    private AutoCloseable registration;

    public TabHook(JavaPlugin plugin, DatabaseManager database, PlaytimeCache playtimeCache) {
        this.plugin = plugin;
        this.database = database;
        this.playtimeCache = playtimeCache;
    }

    public boolean register() {
        if (registration != null) throw new IllegalStateException("Lobby TAB placeholders are already registered.");
        if (!isTabApiAvailable()) return false;
        try {
            registration = TabApiRegistration.register(plugin, playtimeCache, this::leaderboardLine);
            return registration != null;
        } catch (RuntimeException | LinkageError failure) {
            plugin.getLogger().log(Level.FINE,
                    "TAB API is unavailable on this backend; TAB-Bridge will use PlaceholderAPI placeholders.",
                    failure);
            return false;
        }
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

    private static String formatPlaytime(long totalSeconds) {
        long seconds = Math.max(0, totalSeconds);
        return seconds / 3600 + "h " + seconds % 3600 / 60 + "m";
    }

    @Override
    public void close() {
        closed = true;
        AutoCloseable current = registration;
        registration = null;
        if (current != null) {
            try {
                current.close();
            } catch (Exception | LinkageError failure) {
                plugin.getLogger().log(Level.WARNING, "Could not unregister Lobby TAB placeholders.", failure);
            }
        }
    }

    private boolean isTabApiAvailable() {
        try {
            Class.forName(TAB_API_CLASS, false, TabHook.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError failure) {
            plugin.getLogger().log(Level.FINE,
                    "TAB API is unavailable on this backend; TAB-Bridge will use PlaceholderAPI placeholders.",
                    failure);
            return false;
        }
    }

    private static final class TabApiRegistration implements AutoCloseable {
        private final JavaPlugin plugin;
        private final me.neznamy.tab.api.placeholder.PlaceholderManager manager;
        private final List<me.neznamy.tab.api.placeholder.PlayerPlaceholder> placeholders = new ArrayList<>();

        private TabApiRegistration(JavaPlugin plugin,
                                   me.neznamy.tab.api.placeholder.PlaceholderManager manager) {
            this.plugin = plugin;
            this.manager = manager;
        }

        private static TabApiRegistration register(JavaPlugin plugin, PlaytimeCache playtimeCache,
                                                   Function<Integer, String> leaderboardLine) {
            me.neznamy.tab.api.TabAPI api = me.neznamy.tab.api.TabAPI.getInstance();
            if (api == null) return null;
            TabApiRegistration registration = new TabApiRegistration(plugin, api.getPlaceholderManager());
            try {
                registration.register("%voicenation_playtime%",
                        player -> formatPlaytime(playtimeCache.seconds(player.getUniqueId())));
                registration.register("%voicenation_playtime_seconds%",
                        player -> Long.toString(playtimeCache.seconds(player.getUniqueId())));
                registration.register("%voicenation_manhunt_role_order%", player -> "4");
                registration.register("%voicenation_manhunt_tab_prefix%", player -> "");
                for (int rank = 1; rank <= 10; rank++) {
                    int place = rank;
                    registration.register("%voicenation_lb_playtime_" + rank + "%",
                            player -> leaderboardLine.apply(place));
                }
                return registration;
            } catch (RuntimeException | LinkageError failure) {
                registration.close();
                throw failure;
            }
        }

        private void register(String identifier,
                              Function<me.neznamy.tab.api.TabPlayer, String> value) {
            placeholders.add(manager.registerPlayerPlaceholder(identifier, 1000, value));
        }

        @Override
        public void close() {
            for (me.neznamy.tab.api.placeholder.PlayerPlaceholder placeholder : placeholders) {
                try {
                    manager.unregisterPlaceholder(placeholder);
                } catch (RuntimeException | LinkageError failure) {
                    plugin.getLogger().log(Level.WARNING, "Could not unregister TAB placeholder "
                            + placeholder.getIdentifier() + ".", failure);
                }
            }
            placeholders.clear();
        }
    }
}
