package de.voicecrack.voiceNationLobby.listeners;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.database.DatabaseManager;
import de.voicecrack.voiceNationLobby.managers.CoreMessagingBridge;
import de.voicecrack.voiceNationLobby.managers.HotbarManager;
import de.voicecrack.voiceNationLobby.util.RankMessageFormatter;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class LobbyMovementListener implements Listener {
    private static final long LANDING_COOLDOWN_MILLIS = 600;

    private final JavaPlugin plugin;
    private final LobbyConfig config;
    private final DatabaseManager database;
    private final HotbarManager hotbar;
    private final CoreMessagingBridge messaging;
    private final Map<UUID, Boolean> doubleJumpReady = new ConcurrentHashMap<>();
    private final Map<UUID, Long> doubleJumpLaunchedAt = new ConcurrentHashMap<>();
    private final Map<UUID, Long> jumpPadCooldown = new ConcurrentHashMap<>();

    public LobbyMovementListener(JavaPlugin plugin, LobbyConfig config, DatabaseManager database,
                                 HotbarManager hotbar, CoreMessagingBridge messaging) {
        this.plugin = plugin;
        this.config = config;
        this.database = database;
        this.hotbar = hotbar;
        this.messaging = messaging;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        event.joinMessage(RankMessageFormatter.joined(plugin, player));
        player.teleport(config.spawnLocation());
        player.setGameMode(GameMode.SURVIVAL);
        player.setHealth(player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
        player.setFoodLevel(20);
        player.setSaturation(20);
        player.setAllowFlight(true);
        player.setFlying(false);
        player.getInventory().clear();
        hotbar.initializePlayer(player);
        hotbar.setHotbar(player);
        hotbar.loadVisibility(player);
        player.updateInventory();
        database.rememberPlayer(player.getUniqueId(), player.getName());
        messaging.setPlayerServer(player.getUniqueId(), config.currentLobby());
        doubleJumpReady.put(player.getUniqueId(), true);
        doubleJumpLaunchedAt.remove(player.getUniqueId());
        Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> refreshNpcSkins(player), 60L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) hotbar.applyVisibilityToOnlinePlayers();
        }, 5L);
    }

    private void refreshNpcSkins(Player player) {
        if (!player.isOnline() || !Bukkit.getPluginManager().isPluginEnabled("FancyNpcs")) return;

        Plugin fancyNpcs = Bukkit.getPluginManager().getPlugin("FancyNpcs");
        if (fancyNpcs == null) {
            plugin.getLogger().warning("FancyNpcs is enabled but its plugin instance is unavailable.");
            return;
        }

        try {
            Class<?> apiType = Class.forName("de.oliver.fancynpcs.api.FancyNpcsPlugin",
                    true, fancyNpcs.getClass().getClassLoader());
            Object api = apiType.getMethod("get").invoke(null);
            Object npcManager = apiType.getMethod("getNpcManager").invoke(api);
            Method getAllNpcs = publicMethod(npcManager, "getAllNpcs");
            Object result = getAllNpcs.invoke(npcManager);
            if (!(result instanceof Iterable<?> npcs)) {
                plugin.getLogger().warning("FancyNpcs returned a non-iterable NPC collection.");
                return;
            }

            for (Object npc : npcs) {
                try {
                    Method remove = publicMethod(npc, "remove", Player.class);
                    Method spawn = publicMethod(npc, "spawn", Player.class);
                    remove.invoke(npc, player);
                    spawn.invoke(npc, player);
                } catch (ReflectiveOperationException exception) {
                    plugin.getLogger().log(Level.WARNING,
                            "Could not refresh a FancyNpcs NPC for " + player.getName() + ".", exception);
                }
            }
        } catch (ReflectiveOperationException | LinkageError exception) {
            plugin.getLogger().log(Level.WARNING,
                    "Could not access the FancyNpcs API to refresh NPC skins for " + player.getName() + ".",
                    exception);
        }
    }

    private Method publicMethod(Object target, String methodName, Class<?>... parameterTypes)
            throws ReflectiveOperationException {
        Method method = target.getClass().getMethod(methodName, parameterTypes);
        if (!method.canAccess(target) && !method.trySetAccessible()) {
            throw new IllegalAccessException("Could not access FancyNpcs method " + methodName + ".");
        }
        return method;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        event.quitMessage(RankMessageFormatter.left(plugin, player));
        doubleJumpReady.remove(player.getUniqueId());
        doubleJumpLaunchedAt.remove(player.getUniqueId());
        jumpPadCooldown.remove(player.getUniqueId());
        hotbar.removePlayer(player.getUniqueId());
        messaging.removePlayer(player.getUniqueId());
        for (Player online : Bukkit.getOnlinePlayers()) online.showPlayer(plugin, player);
    }

    @EventHandler
    public void onPhysicalInteract(PlayerInteractEvent event) {
        if (event.getAction() == Action.PHYSICAL && config.isLobby(event.getPlayer().getWorld())
                && config.isJumpPad(event.getClickedBlock())) {
            Player player = event.getPlayer();
            launchFromJumpPad(player, event.getClickedBlock(), player.getLocation());
        }
    }

    @EventHandler
    public void onToggleFlight(PlayerToggleFlightEvent event) {
        Player player = event.getPlayer();
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) return;
        if ((player.getGameMode() != GameMode.SURVIVAL && player.getGameMode() != GameMode.ADVENTURE)
                || !config.isLobby(player.getWorld())) return;
        event.setCancelled(true);
        if (player.isOnGround() || !doubleJumpReady.getOrDefault(player.getUniqueId(), false)) return;
        doubleJumpReady.put(player.getUniqueId(), false);
        player.setFlying(false);
        player.setAllowFlight(false);
        doubleJumpLaunchedAt.put(player.getUniqueId(), System.currentTimeMillis());
        applyLaunch(player);
    }

    @EventHandler
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        GameMode newGameMode = event.getNewGameMode();
        if (newGameMode != GameMode.SURVIVAL && newGameMode != GameMode.ADVENTURE) return;
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.getGameMode() != newGameMode) return;
            player.setAllowFlight(true);
            player.setFlying(false);
            doubleJumpReady.put(player.getUniqueId(), true);
            doubleJumpLaunchedAt.remove(player.getUniqueId());
        });
    }

    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        if (event.getTo() == null) return;
        Player player = event.getPlayer();
        if (config.isLobby(player.getWorld()) && event.getTo().getY() <= config.voidY()) {
            teleportToSpawn(player);
            return;
        }
        Long launchedAt = doubleJumpLaunchedAt.get(player.getUniqueId());
        if (launchedAt != null && config.isLobby(player.getWorld())
                && System.currentTimeMillis() - launchedAt >= LANDING_COOLDOWN_MILLIS) {
            Block below = player.getLocation().clone().subtract(0, 0.1, 0).getBlock();
            if (player.isOnGround() || below.getType().isSolid()) {
                doubleJumpLaunchedAt.remove(player.getUniqueId());
                doubleJumpReady.put(player.getUniqueId(), true);
                player.setAllowFlight(true);
            }
        }
        if (sameBlock(event) || !config.isLobby(player.getWorld())) return;
        Block plate = jumpPadAt(event.getTo());
        if (plate != null) {
            launchFromJumpPad(player, plate, event.getTo());
        }
    }

    @EventHandler
    public void onVoidDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || event.getCause() != EntityDamageEvent.DamageCause.VOID
                || !config.isLobby(player.getWorld())
                || player.getLocation().getY() > config.voidY()) return;
        event.setCancelled(true);
        teleportToSpawn(player);
    }

    public boolean isJumpPad(Block block) {
        return config.isJumpPad(block);
    }

    private boolean sameBlock(PlayerMoveEvent event) {
        return event.getFrom().getBlockX() == event.getTo().getBlockX()
                && event.getFrom().getBlockY() == event.getTo().getBlockY()
                && event.getFrom().getBlockZ() == event.getTo().getBlockZ();
    }

    private Block jumpPadAt(org.bukkit.Location location) {
        Block block = location.getBlock();
        if (config.isJumpPad(block)) return block;
        Block slightlyAbove = location.clone().add(0, 0.06, 0).getBlock();
        return config.isJumpPad(slightlyAbove) ? slightlyAbove : null;
    }

    private void launchFromJumpPad(Player player, Block plateBlock, org.bukkit.Location playerLocation) {
        if (player.getGameMode() == GameMode.SPECTATOR || !config.isJumpPad(plateBlock)) return;
        double relativeY = playerLocation.getY() - plateBlock.getY();
        if (relativeY < -0.05 || relativeY > config.jumpPadMaxHeightOffset()) return;

        long now = System.currentTimeMillis();
        Long previous = jumpPadCooldown.get(player.getUniqueId());
        if (previous != null && now - previous < config.jumpPadCooldownMillis()) return;
        jumpPadCooldown.put(player.getUniqueId(), now);
        applyLaunch(player);
    }

    private void applyLaunch(Player player) {
        Vector direction = player.getLocation().getDirection().setY(0).normalize();
        if (direction.lengthSquared() < 0.001) direction = new Vector(0, 0, 1);
        player.setVelocity(direction.multiply(config.jumpPadForwardPower()).setY(config.jumpPadUpPower()));
        player.getWorld().spawnParticle(Particle.CLOUD, player.getLocation(), 16, 0.25, 0.1, 0.25, 0.03);
        player.playSound(player.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 0.7f, 1.25f);
    }

    private void teleportToSpawn(Player player) {
        player.setFallDistance(0f);
        player.teleport(config.spawnLocation());
    }
}
