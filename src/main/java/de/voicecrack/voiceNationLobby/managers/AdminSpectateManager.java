package de.voicecrack.voiceNationLobby.managers;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class AdminSpectateManager implements Listener {
    public enum Option {
        BUILD,
        BREAK,
        DROP,
        COLLISION
    }

    private static final String COLLISION_TEAM = "vn_admin_spectate";
    private final JavaPlugin plugin;
    private final LobbyConfig config;
    private final Map<UUID, SpectateState> sessions = new HashMap<>();

    public AdminSpectateManager(JavaPlugin plugin, LobbyConfig config) {
        this.plugin = plugin;
        this.config = config;
    }

    public boolean start(Player admin, Player target) {
        if (!admin.hasPermission("voicenation.staff.spectate") || !admin.isOnline()
                || !target.isOnline() || !config.isLobby(target.getWorld())) return false;
        SpectateState state = sessions.get(admin.getUniqueId());
        if (state == null) {
            Team previousTeam = Bukkit.getScoreboardManager().getMainScoreboard()
                    .getEntryTeam(admin.getName());
            state = new SpectateState(admin.getGameMode(), admin.getLocation().clone(),
                    admin.getAllowFlight(), admin.isFlying(), admin.getAffectsSpawning(),
                    admin.isCollidable(), previousTeam == null ? null : previousTeam.getName());
            sessions.put(admin.getUniqueId(), state);
            hideFromNormalPlayers(admin, state);
        }
        admin.setGameMode(GameMode.CREATIVE);
        admin.setAllowFlight(true);
        admin.setFlying(true);
        admin.setAffectsSpawning(false);
        admin.setCollidable(false);
        addCollisionTeam(admin);
        if (admin.teleport(target.getLocation())) return true;
        stop(admin.getUniqueId());
        return false;
    }

    public boolean stop(UUID adminId) {
        SpectateState state = sessions.remove(adminId);
        if (state == null) return false;
        Player admin = Bukkit.getPlayer(adminId);
        removeCollisionTeam(adminId, admin == null ? null : admin.getName());
        if (admin != null && state.previousTeamName != null) {
            Team previousTeam = Bukkit.getScoreboardManager().getMainScoreboard()
                    .getTeam(state.previousTeamName);
            if (previousTeam != null) previousTeam.addEntry(admin.getName());
        }
        if (admin == null) return true;
        for (UUID viewerId : state.hiddenFrom) {
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer != null) viewer.showPlayer(plugin, admin);
        }
        admin.setGameMode(state.gameMode);
        admin.setAllowFlight(state.allowFlight);
        admin.setFlying(state.allowFlight && state.isFlying);
        admin.setAffectsSpawning(state.affectsSpawning);
        admin.setCollidable(state.collidable);
        Location restore = state.location;
        if (restore.getWorld() == null) restore = config.spawnLocation();
        admin.teleport(restore);
        return true;
    }

    public void stopAll() {
        for (UUID adminId : List.copyOf(sessions.keySet())) stop(adminId);
    }

    public boolean isSpectating(Player player) {
        return sessions.containsKey(player.getUniqueId());
    }

    public boolean isSpectating(UUID playerId) {
        return sessions.containsKey(playerId);
    }

    public boolean allows(UUID playerId, Option option) {
        SpectateState state = sessions.get(playerId);
        if (state == null) return false;
        return switch (option) {
            case BUILD -> state.allowBuild;
            case BREAK -> state.allowBreak;
            case DROP -> state.allowDrop;
            case COLLISION -> state.allowCollision;
        };
    }

    public boolean toggle(Player player, Option option) {
        SpectateState state = sessions.get(player.getUniqueId());
        if (state == null) return false;
        switch (option) {
            case BUILD -> state.allowBuild = !state.allowBuild;
            case BREAK -> state.allowBreak = !state.allowBreak;
            case DROP -> state.allowDrop = !state.allowDrop;
            case COLLISION -> state.allowCollision = !state.allowCollision;
        }
        if (option == Option.COLLISION) {
            player.setCollidable(state.allowCollision);
            if (state.allowCollision) removeCollisionTeam(player.getUniqueId(), player.getName());
            else addCollisionTeam(player);
        }
        return true;
    }

    public boolean hasNonCollidableAdminAt(Block block, Player builder) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!isSpectating(player) || allows(player.getUniqueId(), Option.COLLISION)
                    || !player.getWorld().equals(block.getWorld())) continue;
            if (!player.getBoundingBox().overlaps(block.getBoundingBox())) continue;
            for (Entity entity : block.getWorld().getNearbyEntities(block.getBoundingBox())) {
                if (entity instanceof Player otherPlayer && !otherPlayer.equals(builder)
                        && !otherPlayer.equals(player) && otherPlayer.isCollidable()
                        && otherPlayer.getBoundingBox().overlaps(block.getBoundingBox())) return false;
            }
            return true;
        }
        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player viewer = event.getPlayer();
        if (isPrivilegedViewer(viewer)) return;
        for (Map.Entry<UUID, SpectateState> entry : sessions.entrySet()) {
            Player admin = Bukkit.getPlayer(entry.getKey());
            if (admin != null && !viewer.equals(admin)) hide(viewer, admin, entry.getValue());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        stop(event.getPlayer().getUniqueId());
    }

    private void hideFromNormalPlayers(Player admin, SpectateState state) {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (!viewer.equals(admin) && !isPrivilegedViewer(viewer)) hide(viewer, admin, state);
        }
    }

    private void hide(Player viewer, Player admin, SpectateState state) {
        if (viewer.canSee(admin)) {
            state.hiddenFrom.add(viewer.getUniqueId());
            viewer.hidePlayer(plugin, admin);
        }
    }

    private boolean isPrivilegedViewer(Player player) {
        return player.hasPermission("voicenation.staff.spectate")
                || player.hasPermission("voicenation.lobby.vanish.bypass");
    }

    private void addCollisionTeam(Player player) {
        Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
        Team team = scoreboard.getTeam(COLLISION_TEAM);
        if (team == null) team = scoreboard.registerNewTeam(COLLISION_TEAM);
        team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
        team.addEntry(player.getName());
    }

    private void removeCollisionTeam(UUID adminId, String name) {
        if (name == null) return;
        Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
        Team team = scoreboard.getTeam(COLLISION_TEAM);
        if (team == null) return;
        team.removeEntry(name);
        if (team.getEntries().isEmpty()) team.unregister();
    }

    private static final class SpectateState {
        private final GameMode gameMode;
        private final Location location;
        private final boolean allowFlight;
        private final boolean isFlying;
        private final boolean affectsSpawning;
        private final boolean collidable;
        private final String previousTeamName;
        private final Set<UUID> hiddenFrom = new HashSet<>();
        private boolean allowBuild;
        private boolean allowBreak;
        private boolean allowDrop;
        private boolean allowCollision;

        private SpectateState(GameMode gameMode, Location location, boolean allowFlight, boolean isFlying,
                              boolean affectsSpawning, boolean collidable, String previousTeamName) {
            this.gameMode = gameMode;
            this.location = location;
            this.allowFlight = allowFlight;
            this.isFlying = isFlying;
            this.affectsSpawning = affectsSpawning;
            this.collidable = collidable;
            this.previousTeamName = previousTeamName;
        }
    }
}
