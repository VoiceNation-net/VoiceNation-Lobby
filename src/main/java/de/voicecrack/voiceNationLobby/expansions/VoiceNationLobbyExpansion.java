package de.voicecrack.voiceNationLobby.expansions;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.database.DatabaseManager;
import de.voicecrack.voiceNationLobby.managers.CoreMessagingBridge;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.OfflinePlayer;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.Collections;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

public final class VoiceNationLobbyExpansion extends PlaceholderExpansion {
    private final JavaPlugin plugin;
    private final LobbyConfig config;
    private final DatabaseManager database;
    private final CoreMessagingBridge messaging;
    private volatile Set<String> configuredServers = Set.of();
    private final Set<String> requestedServers = new ConcurrentSkipListSet<>(String.CASE_INSENSITIVE_ORDER);
    private final AtomicBoolean refreshInProgress = new AtomicBoolean();
    private volatile DatabaseManager.LeaderboardSnapshot leaderboardCache =
            new DatabaseManager.LeaderboardSnapshot(List.of(), Map.of());
    private final BukkitTask refreshTask;

    public VoiceNationLobbyExpansion(JavaPlugin plugin, LobbyConfig config, DatabaseManager database,
                                     CoreMessagingBridge messaging) {
        this.plugin = plugin;
        this.config = config;
        this.database = database;
        this.messaging = messaging;
        collectConfiguredServers();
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
        if (normalized.equals("online_total")) return Long.toString(onlineCount(null));
        if (normalized.startsWith("online_group_")) {
            String prefix = normalized.substring("online_group_".length()).trim();
            return prefix.isEmpty() ? null : Long.toString(onlineCount(prefix));
        }
        if (normalized.startsWith("online_")) {
            String server = parameters.substring("online_".length()).trim();
            if (server.isEmpty()) return null;
            if (!configuredServers.contains(server) && requestedServers.add(server)) refreshServerCounts();
            return Integer.toString(Math.max(0, messaging.playerCount(server)));
        }
        return null;
    }

    public void shutdown() {
        refreshTask.cancel();
    }

    public void refreshServerCounts() {
        if (plugin.isEnabled()) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                collectConfiguredServers();
                requestServerCounts();
            });
        }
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
        requestServerListAndCounts();
    }

    private void requestServerListAndCounts() {
        Player carrier = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        if (carrier == null) return;
        messaging.requestServerList(carrier);
        collectConfiguredServers();
        requestServerCounts(carrier);
    }

    private void requestServerCounts() {
        Player carrier = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        if (carrier != null) requestServerCounts(carrier);
    }

    private void requestServerCounts(Player carrier) {
        Set<String> serversToQuery = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        serversToQuery.addAll(configuredServers);
        serversToQuery.addAll(requestedServers);
        for (String server : serversToQuery) messaging.requestPlayerCount(carrier, server);
    }

    private void collectConfiguredServers() {
        Set<String> servers = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        servers.addAll(config.lobbyServers());
        servers.addAll(config.proxyCache());
        for (Map<?, ?> mode : config.gameModes()) {
            Object value = mode.get("server");
            if (value != null && !value.toString().isBlank()) servers.add(value.toString());
        }
        configuredServers = Collections.unmodifiableSet(servers);
    }

    private long onlineCount(String prefix) {
        long count = 0;
        for (String server : configuredServers) {
            if (prefix == null || server.regionMatches(true, 0, prefix, 0, prefix.length())) {
                count += Math.max(0, messaging.playerCount(server));
            }
        }
        return count;
    }
}
