package de.voicecrack.voiceNationLobby.expansions;

import de.voicecrack.voiceNationLobby.database.DatabaseManager;
import de.voicecrack.voiceNationLobby.managers.CoreMessagingBridge;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.OfflinePlayer;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

public final class VoiceNationLobbyExpansion extends PlaceholderExpansion {
    private final JavaPlugin plugin;
    private final DatabaseManager database;
    private final CoreMessagingBridge messaging;
    private final AtomicBoolean refreshInProgress = new AtomicBoolean();
    private final ConcurrentMap<UUID, Long> playtimeCache = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Long> playtimeRefreshAt = new ConcurrentHashMap<>();
    private final Set<UUID> playtimeRefreshInProgress = ConcurrentHashMap.newKeySet();
    private volatile DatabaseManager.LeaderboardSnapshot leaderboardCache =
            new DatabaseManager.LeaderboardSnapshot(List.of(), Map.of());
    private final BukkitTask refreshTask;

    public VoiceNationLobbyExpansion(JavaPlugin plugin, DatabaseManager database, CoreMessagingBridge messaging) {
        this.plugin = plugin;
        this.database = database;
        this.messaging = messaging;
        refreshTask = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshCache, 1L, 200L);
    }

    @Override
    public String getIdentifier() {
        return "voicenation";
    }

    @Override
    public String getAuthor() {
        return String.join(", ", plugin.getDescription().getAuthors());
    }

    @Override
    public String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String parameters) {
        if (parameters == null) return null;
        String normalized = parameters.toLowerCase(Locale.ROOT);
        if (normalized.equals("playtime") || normalized.equals("playtime_seconds")) {
            long seconds = cachedPlaytime(player);
            return normalized.equals("playtime_seconds") ? Long.toString(seconds) : formatPlaytime(seconds);
        }
        if (normalized.startsWith("lb_playtime_")) {
            return leaderboardLine(leaderboardCache.playtime(),
                    normalized.substring("lb_playtime_".length()), true);
        }
        if (normalized.startsWith("lb_")) {
            int separator = normalized.lastIndexOf('_');
            if (separator <= 3 || separator == normalized.length() - 1) return null;
            String gamemode = normalized.substring(3, separator);
            List<DatabaseManager.LeaderboardEntry> entries =
                    leaderboardCache.gameModes().getOrDefault(gamemode, List.of());
            return leaderboardLine(entries, normalized.substring(separator + 1), false);
        }
        if (normalized.equals("online_total")) return Integer.toString(messaging.proxyPlayerCount());
        if (normalized.startsWith("online_group_")) {
            String prefix = normalized.substring("online_group_".length()).trim();
            return prefix.isEmpty() ? null : Long.toString(onlineCount(prefix));
        }
        if (normalized.startsWith("online_")) {
            String server = normalized.substring("online_".length()).trim();
            if (server.isEmpty()) return null;
            return Integer.toString(Math.max(0, messaging.playerCount(server)));
        }
        return null;
    }

    public void shutdown() {
        refreshTask.cancel();
        playtimeCache.clear();
        playtimeRefreshAt.clear();
        playtimeRefreshInProgress.clear();
    }

    private String leaderboardLine(List<DatabaseManager.LeaderboardEntry> entries, String rankText,
                                   boolean playtime) {
        int rank;
        try {
            rank = Integer.parseInt(rankText);
        } catch (NumberFormatException exception) {
            return null;
        }
        if (rank < 1 || rank > 10) return null;
        if (rank > entries.size()) return "<dark_gray>#" + rank + " ---</dark_gray>";
        DatabaseManager.LeaderboardEntry entry = entries.get(rank - 1);
        return "<#FF55FF>#" + rank + "</#FF55FF> <white>" + LobbyText.escape(entry.username())
                + "</white> <dark_gray>┃</dark_gray> <gray>"
                + (playtime ? formatPlaytime(entry.score()) : Math.max(0, entry.score())) + "</gray>";
    }

    private String formatPlaytime(long seconds) {
        seconds = Math.max(0, seconds);
        long hours = seconds / 3600;
        long minutes = seconds % 3600 / 60;
        return hours + "h " + minutes + "m";
    }

    private void refreshCache() {
        if (!plugin.isEnabled()) return;
        if (refreshInProgress.compareAndSet(false, true)) {
            database.leaderboardSnapshot().whenComplete((snapshot, failure) -> {
                refreshInProgress.set(false);
                if (failure != null) {
                    plugin.getLogger().log(Level.WARNING, "Could not refresh PlaceholderAPI leaderboards.", failure);
                    return;
                }
                if (plugin.isEnabled()) leaderboardCache = snapshot;
            });
        }
    }

    private long cachedPlaytime(OfflinePlayer player) {
        UUID uuid = player == null ? null : player.getUniqueId();
        if (uuid == null) return 0;
        long now = System.currentTimeMillis();
        if (now >= playtimeRefreshAt.getOrDefault(uuid, 0L)
                && playtimeRefreshInProgress.add(uuid)) {
            playtimeRefreshAt.put(uuid, now + 30_000);
            database.playtime(uuid).whenComplete((seconds, failure) -> {
                playtimeRefreshInProgress.remove(uuid);
                if (failure != null) {
                    plugin.getLogger().log(Level.WARNING,
                            "Could not refresh network playtime for " + uuid + ".", failure);
                    playtimeRefreshAt.put(uuid, System.currentTimeMillis() + 10_000);
                } else {
                    playtimeCache.put(uuid, Math.max(0, seconds));
                }
            });
        }
        return playtimeCache.getOrDefault(uuid, 0L);
    }

    private long onlineCount(String prefix) {
        long count = 0;
        for (Map.Entry<String, Integer> entry : messaging.serverCounts().entrySet()) {
            if (entry.getKey().startsWith(prefix)) {
                count += Math.max(0, entry.getValue());
            }
        }
        return count;
    }
}
