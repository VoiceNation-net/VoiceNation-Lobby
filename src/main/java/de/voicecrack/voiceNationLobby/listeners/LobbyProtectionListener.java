package de.voicecrack.voiceNationLobby.listeners;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.gui.VoiceNationGuiHolder;
import de.voicecrack.voiceNationLobby.managers.HotbarManager;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.DyeColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Cushion;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Marker;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.weather.ThunderChangeEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class LobbyProtectionListener implements Listener {
    private static final String INTERACTABLE_TAG = "interactable";
    private static final double ENTITY_MARKER_RADIUS = 0.75;
    private static final double CUSHION_ATTACK_RADIUS_SQUARED = 36.0;
    private static final long RECENT_PLAYER_ACTION_MILLIS = 500L;
    private static final long RECENT_KILL_COMMAND_MILLIS = 1_000L;
    private final JavaPlugin plugin;
    private final LobbyConfig config;
    private final LobbyMovementListener movement;
    private final HotbarManager hotbar;
    private final Map<UUID, RecentPlayerAction> recentPlayerActions = new HashMap<>();
    private final List<Location> suppressedCushionDropLocations = new ArrayList<>();
    private long lastKillCommandAtMillis;

    public LobbyProtectionListener(JavaPlugin plugin, LobbyConfig config,
                                   LobbyMovementListener movement, HotbarManager hotbar) {
        this.plugin = plugin;
        this.config = config;
        this.movement = movement;
        this.hotbar = hotbar;
    }

    public void protectLoadedCushions() {
        for (World world : Bukkit.getWorlds()) {
            if (!config.isLobby(world)) continue;
            for (Chunk chunk : world.getLoadedChunks()) {
                protectCushions(chunk);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onChunkLoad(ChunkLoadEvent event) {
        if (config.isLobby(event.getWorld())) protectCushions(event.getChunk());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntitySpawn(EntitySpawnEvent event) {
        protectCushion(event.getEntity());
    }

    private void protectCushions(org.bukkit.Chunk chunk) {
        for (Entity entity : chunk.getEntities()) {
            protectCushion(entity);
        }
    }

    private void protectCushion(Entity entity) {
        if (entity.getType() == EntityType.CUSHION && config.isLobby(entity.getWorld())) {
            entity.setInvulnerable(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onPrePlayerAttackEarly(PrePlayerAttackEntityEvent event) {
        protectPrePlayerAttack(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPrePlayerAttack(PrePlayerAttackEntityEvent event) {
        protectPrePlayerAttack(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void trackCushionAttackAtMonitor(PrePlayerAttackEntityEvent event) {
        if (event.willAttack() && !event.isCancelled()) {
            rememberPlayerAction(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onPlayerArmSwing(PlayerArmSwingEvent event) {
        rememberPlayerAction(event.getPlayer());
    }

    private void protectPrePlayerAttack(PrePlayerAttackEntityEvent event) {
        Entity attacked = event.getAttacked();
        if (!config.isLobby(attacked.getWorld())) return;
        if (!canBuild(event.getPlayer())) {
            if (attacked instanceof Cushion && event.willAttack()) {
                suppressCushionDropsAt(attacked.getLocation());
            }
            event.setCancelled(true);
        }
    }

    private void rememberPlayerAction(Player player) {
        long now = System.currentTimeMillis();
        recentPlayerActions.entrySet().removeIf(entry ->
                now - entry.getValue().timestampMillis() > RECENT_PLAYER_ACTION_MILLIS);
        recentPlayerActions.put(player.getUniqueId(),
                new RecentPlayerAction(player.getLocation().clone(), now));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerKillCommand(PlayerCommandPreprocessEvent event) {
        if (isKillCommand(event.getMessage())) lastKillCommandAtMillis = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onServerKillCommand(ServerCommandEvent event) {
        if (isKillCommand(event.getCommand())) lastKillCommandAtMillis = System.currentTimeMillis();
    }

    private boolean isKillCommand(String command) {
        String normalized = command.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("/")) normalized = normalized.substring(1);
        int separator = normalized.indexOf(' ');
        String label = separator < 0 ? normalized : normalized.substring(0, separator);
        return label.equals("kill") || label.equals("minecraft:kill");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onCushionRemove(EntityRemoveEvent event) {
        if (!(event.getEntity() instanceof Cushion cushion)) return;
        if (event.getCause() != EntityRemoveEvent.Cause.DEATH
                || !config.isLobby(cushion.getWorld())) return;

        Location location = cushion.getLocation().clone();
        if (shouldAllowCushionRemoval(location)) return;

        CushionSnapshot snapshot = new CushionSnapshot(location, cushion.getCustomName(),
                Set.copyOf(cushion.getScoreboardTags()), cushion.getColor());
        suppressCushionDropsAt(location);
        Bukkit.getScheduler().runTask(plugin, () -> restoreCushionIfRemoved(cushion, snapshot));
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onCushionItemSpawnEarly(ItemSpawnEvent event) {
        protectCushionItemSpawn(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onCushionItemSpawn(ItemSpawnEvent event) {
        protectCushionItemSpawn(event);
    }

    private void protectCushionItemSpawn(ItemSpawnEvent event) {
        Location itemLocation = event.getLocation();
        if (!config.isLobby(itemLocation.getWorld())) return;
        for (Location cushionLocation : suppressedCushionDropLocations) {
            if (itemLocation.getWorld().equals(cushionLocation.getWorld())
                    && itemLocation.distanceSquared(cushionLocation) <= 1.0) {
                event.setCancelled(true);
                return;
            }
        }
    }

    private void suppressCushionDropsAt(Location location) {
        Location suppressionLocation = location.clone();
        suppressedCushionDropLocations.add(suppressionLocation);
        Bukkit.getScheduler().runTaskLater(plugin,
                () -> suppressedCushionDropLocations.remove(suppressionLocation), 1L);
    }

    private boolean shouldAllowCushionRemoval(Location cushionLocation) {
        long now = System.currentTimeMillis();
        if (lastKillCommandAtMillis > 0
                && now - lastKillCommandAtMillis <= RECENT_KILL_COMMAND_MILLIS) return true;

        recentPlayerActions.entrySet().removeIf(entry ->
                now - entry.getValue().timestampMillis() > RECENT_PLAYER_ACTION_MILLIS);
        for (Player player : cushionLocation.getWorld().getPlayers()) {
            if (!canBuild(player)
                    || player.getLocation().distanceSquared(cushionLocation) > CUSHION_ATTACK_RADIUS_SQUARED) {
                continue;
            }
            RecentPlayerAction action = recentPlayerActions.get(player.getUniqueId());
            if (action != null && action.location().getWorld().equals(cushionLocation.getWorld())
                    && action.location().distanceSquared(cushionLocation) <= CUSHION_ATTACK_RADIUS_SQUARED) {
                return true;
            }
        }
        return false;
    }

    private void restoreCushionIfRemoved(Cushion original, CushionSnapshot snapshot) {
        if (original.isValid()) return;
        Cushion restored = snapshot.location().getWorld().spawn(snapshot.location(), Cushion.class);
        restored.setCustomName(snapshot.customName());
        for (String tag : snapshot.scoreboardTags()) {
            restored.addScoreboardTag(tag);
        }
        restored.setColor(snapshot.color());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onBlockBreakEarly(BlockBreakEvent event) {
        protectBlockBreak(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockBreak(BlockBreakEvent event) {
        protectBlockBreak(event);
    }

    private void protectBlockBreak(BlockBreakEvent event) {
        if (config.isLobby(event.getBlock().getWorld()) && !canBuild(event.getPlayer())) {
            event.setCancelled(true);
            event.setDropItems(false);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onBlockDamageEarly(BlockDamageEvent event) {
        protectBlockDamage(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockDamage(BlockDamageEvent event) {
        protectBlockDamage(event);
    }

    private void protectBlockDamage(BlockDamageEvent event) {
        if (config.isLobby(event.getBlock().getWorld()) && !canBuild(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onBlockDestroyEarly(BlockDestroyEvent event) {
        protectBlockDestroy(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockDestroy(BlockDestroyEvent event) {
        protectBlockDestroy(event);
    }

    private void protectBlockDestroy(BlockDestroyEvent event) {
        if (config.isLobby(event.getBlock().getWorld())) {
            event.setCancelled(true);
            event.setWillDrop(false);
        }
    }

    @EventHandler
    public void onBlockPlace(BlockPlaceEvent event) {
        if (config.isLobby(event.getBlock().getWorld()) && !canBuild(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onBlockFade(BlockFadeEvent event) {
        if (config.isLobby(event.getBlock().getWorld())) event.setCancelled(true);
    }

    @EventHandler
    public void onBlockBurn(BlockBurnEvent event) {
        if (config.isLobby(event.getBlock().getWorld())) event.setCancelled(true);
    }

    @EventHandler
    public void onBlockSpread(BlockSpreadEvent event) {
        if (config.isLobby(event.getBlock().getWorld())) event.setCancelled(true);
    }

    @EventHandler
    public void onLeavesDecay(LeavesDecayEvent event) {
        if (config.isLobby(event.getBlock().getWorld())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onDamageEarly(EntityDamageEvent event) {
        protectDamage(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onDamage(EntityDamageEvent event) {
        protectDamage(event);
    }

    private void protectDamage(EntityDamageEvent event) {
        if (!config.isLobby(event.getEntity().getWorld())) return;
        if (event instanceof EntityDamageByEntityEvent damageEvent
                && damageEvent.getDamager() instanceof Player player && canBuild(player)) return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onDamageByEntityEarly(EntityDamageByEntityEvent event) {
        protectDamageByEntity(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        protectDamageByEntity(event);
    }

    private void protectDamageByEntity(EntityDamageByEntityEvent event) {
        if (!config.isLobby(event.getEntity().getWorld())) return;
        if (event.getDamager() instanceof Player player && canBuild(player)) return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onArmorStandManipulate(PlayerArmorStandManipulateEvent event) {
        if (config.isLobby(event.getRightClicked().getWorld()) && !canBuild(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHangingBreakByEntity(HangingBreakByEntityEvent event) {
        protectHangingBreak(event);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onHangingBreakEarly(HangingBreakEvent event) {
        protectHangingBreak(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHangingBreak(HangingBreakEvent event) {
        protectHangingBreak(event);
    }

    private void protectHangingBreak(HangingBreakEvent event) {
        if (config.isLobby(event.getEntity().getWorld())
                && (!(event instanceof HangingBreakByEntityEvent byEntity)
                || !(byEntity.getRemover() instanceof Player player) || !canBuild(player))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onVehicleDestroyEarly(VehicleDestroyEvent event) {
        protectVehicleDestroy(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onVehicleDestroy(VehicleDestroyEvent event) {
        protectVehicleDestroy(event);
    }

    private void protectVehicleDestroy(VehicleDestroyEvent event) {
        if (config.isLobby(event.getVehicle().getWorld())
                && (!(event.getAttacker() instanceof Player player) || !canBuild(player))) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onHunger(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && config.isLobby(player.getWorld()) && !canBuild(player)) {
            event.setFoodLevel(20);
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (config.isLobby(event.getPlayer().getWorld()) && !canBuild(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && config.isLobby(player.getWorld()) && !canBuild(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onLeftClickEarly(PlayerInteractEvent event) {
        if (isLobbyHotbarRightClick(event)) return;
        if ((event.getAction() == Action.LEFT_CLICK_BLOCK || event.getAction() == Action.LEFT_CLICK_AIR)
                && config.isLobby(event.getPlayer().getWorld()) && !canBuild(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && hasInteractableMarker(event.getClickedBlock())) {
            if (isLobbyHotbarRightClick(event)) return;
            event.setCancelled(false);
            return;
        }
        if (!config.isLobby(player.getWorld()) || canBuild(player)) return;
        if (event.getAction() == Action.PHYSICAL && movement.isJumpPad(event.getClickedBlock())) return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onEntityInteractEarly(PlayerInteractEntityEvent event) {
        protectEntityInteraction(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityInteract(PlayerInteractEntityEvent event) {
        protectEntityInteraction(event);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onEntityInteractAtEarly(PlayerInteractAtEntityEvent event) {
        protectEntityInteraction(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityInteractAt(PlayerInteractAtEntityEvent event) {
        protectEntityInteraction(event);
    }

    private void protectEntityInteraction(PlayerInteractEntityEvent event) {
        if (hasInteractableMarker(event.getRightClicked())) {
            event.setCancelled(false);
            return;
        }
        if (config.isLobby(event.getPlayer().getWorld()) && !canBuild(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onPlayerAnimationEarly(PlayerAnimationEvent event) {
        protectAnimation(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlayerAnimation(PlayerAnimationEvent event) {
        protectAnimation(event);
    }

    private void protectAnimation(PlayerAnimationEvent event) {
        Player player = event.getPlayer();
        if (config.isLobby(player.getWorld()) && !canBuild(player) && !isInteractableLookTarget(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)
                || event.getView().getTopInventory().getHolder() instanceof VoiceNationGuiHolder) return;
        if (config.isLobby(player.getWorld()) && !canBuild(player)) event.setCancelled(true);
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)
                || event.getView().getTopInventory().getHolder() instanceof VoiceNationGuiHolder) return;
        if (config.isLobby(player.getWorld()) && !canBuild(player)) event.setCancelled(true);
    }

    @EventHandler
    public void onSwapHandItems(PlayerSwapHandItemsEvent event) {
        if (config.isLobby(event.getPlayer().getWorld()) && !canBuild(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onWeather(WeatherChangeEvent event) {
        if (config.isLobby(event.getWorld())) event.setCancelled(true);
    }

    @EventHandler
    public void onThunder(ThunderChangeEvent event) {
        if (config.isLobby(event.getWorld())) event.setCancelled(true);
    }

    private boolean canBuild(Player player) {
        return player.getGameMode() == GameMode.CREATIVE
                && player.hasPermission("voicenation.lobby.build");
    }

    private boolean isLobbyHotbarRightClick(PlayerInteractEvent event) {
        return event.getAction().isRightClick() && event.getHand() == EquipmentSlot.HAND
                && event.getItem() != null && hotbar.isHotbarItem(event.getItem().getType());
    }

    private boolean hasInteractableMarker(Block block) {
        if (block == null) return false;
        for (Marker marker : block.getWorld().getEntitiesByClass(Marker.class)) {
            Location location = marker.getLocation();
            if (marker.getScoreboardTags().contains(INTERACTABLE_TAG)
                    && location.getBlockX() == block.getX()
                    && location.getBlockY() == block.getY()
                    && location.getBlockZ() == block.getZ()) {
                return true;
            }
        }
        return false;
    }

    private boolean hasInteractableMarker(Entity entity) {
        return hasInteractableMarker(entity.getLocation(), ENTITY_MARKER_RADIUS);
    }

    private boolean hasInteractableMarker(Location target, double radius) {
        double radiusSquared = radius * radius;
        for (Marker marker : target.getWorld().getEntitiesByClass(Marker.class)) {
            if (marker.getScoreboardTags().contains(INTERACTABLE_TAG)
                    && marker.getLocation().distanceSquared(target) <= radiusSquared) {
                return true;
            }
        }
        return false;
    }

    private boolean isInteractableLookTarget(Player player) {
        RayTraceResult entityTrace = player.getWorld().rayTraceEntities(
                player.getEyeLocation(), player.getEyeLocation().getDirection(), 5.0, 0.1,
                entity -> entity != player);
        if (entityTrace != null && entityTrace.getHitEntity() != null) {
            return hasInteractableMarker(entityTrace.getHitEntity());
        }
        return hasInteractableMarker(player.getTargetBlockExact(5));
    }

    private record RecentPlayerAction(Location location, long timestampMillis) {
    }

    private record CushionSnapshot(Location location, String customName, Set<String> scoreboardTags,
                                   DyeColor color) {
    }
}
