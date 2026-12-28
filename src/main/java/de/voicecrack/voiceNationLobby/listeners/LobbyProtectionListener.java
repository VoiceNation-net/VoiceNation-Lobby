package de.voicecrack.voiceNationLobby.listeners;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.gui.VoiceNationGuiHolder;
import de.voicecrack.voiceNationLobby.managers.AdminSpectateManager;
import de.voicecrack.voiceNationLobby.managers.HotbarManager;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Marker;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockCanBuildEvent;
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
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.weather.ThunderChangeEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.RayTraceResult;

public final class LobbyProtectionListener implements Listener {
    private static final String INTERACTABLE_TAG = "interactable";
    private static final double ENTITY_MARKER_RADIUS = 0.75;
    private final LobbyConfig config;
    private final LobbyMovementListener movement;
    private final HotbarManager hotbar;
    private final AdminSpectateManager adminSpectate;

    public LobbyProtectionListener(LobbyConfig config, LobbyMovementListener movement, HotbarManager hotbar,
                                  AdminSpectateManager adminSpectate) {
        this.config = config;
        this.movement = movement;
        this.hotbar = hotbar;
        this.adminSpectate = adminSpectate;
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

    private void protectPrePlayerAttack(PrePlayerAttackEntityEvent event) {
        Entity attacked = event.getAttacked();
        Player player = event.getPlayer();
        if (!config.isLobby(attacked.getWorld()) || attacked.getType() == EntityType.CUSHION) return;
        if (adminSpectate.isSpectating(player)) {
            event.setCancelled(!adminSpectate.allows(player.getUniqueId(), AdminSpectateManager.Option.BREAK));
        } else if (!canBuild(player)) event.setCancelled(true);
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
        Player player = event.getPlayer();
        if (!config.isLobby(event.getBlock().getWorld())) return;
        if (adminSpectate.isSpectating(player)) {
            boolean allowed = adminSpectate.allows(player.getUniqueId(), AdminSpectateManager.Option.BREAK);
            event.setCancelled(!allowed);
            if (!allowed) event.setDropItems(false);
            return;
        }
        if (!canBuild(player)) {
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
        Player player = event.getPlayer();
        if (!config.isLobby(event.getBlock().getWorld())) return;
        if (adminSpectate.isSpectating(player)) {
            event.setCancelled(!adminSpectate.allows(player.getUniqueId(), AdminSpectateManager.Option.BREAK));
        } else if (!canBuild(player)) event.setCancelled(true);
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

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (!config.isLobby(event.getBlock().getWorld())) return;
        if (adminSpectate.isSpectating(player)) {
            event.setCancelled(!adminSpectate.allows(player.getUniqueId(), AdminSpectateManager.Option.BUILD));
        } else if (!canBuild(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockCanBuild(BlockCanBuildEvent event) {
        if (config.isLobby(event.getBlock().getWorld()) && !event.isBuildable() && event.getBlock().isPassable()
                && adminSpectate.hasNonCollidableAdminAt(event.getBlock(), event.getPlayer())) {
            event.setBuildable(true);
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
        if (event.getCause() == EntityDamageEvent.DamageCause.KILL
                || event.getCause() == EntityDamageEvent.DamageCause.VOID) return;
        if (event instanceof EntityDamageByEntityEvent damageEvent
                && damageEvent.getDamager() instanceof Player player && canBreak(player)) return;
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
        if (event.getCause() == EntityDamageEvent.DamageCause.KILL
                || event.getCause() == EntityDamageEvent.DamageCause.VOID) return;
        if (event.getDamager() instanceof Player player && canBreak(player)) return;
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
        Player player = event.getPlayer();
        if (!config.isLobby(player.getWorld())) return;
        if (adminSpectate.isSpectating(player)) {
            event.setCancelled(!adminSpectate.allows(player.getUniqueId(), AdminSpectateManager.Option.DROP));
        } else if (!canBuild(player)) event.setCancelled(true);
    }

    @EventHandler
    public void onPickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player player) || !config.isLobby(player.getWorld())) return;
        if (adminSpectate.isSpectating(player)) {
            event.setCancelled(!adminSpectate.allows(player.getUniqueId(), AdminSpectateManager.Option.DROP));
        } else if (!canBuild(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onLeftClickEarly(PlayerInteractEvent event) {
        if (isLobbyHotbarRightClick(event)) return;
        Player player = event.getPlayer();
        if ((event.getAction() == Action.LEFT_CLICK_BLOCK || event.getAction() == Action.LEFT_CLICK_AIR)
                && config.isLobby(player.getWorld())
                && (adminSpectate.isSpectating(player)
                ? !adminSpectate.allows(player.getUniqueId(), AdminSpectateManager.Option.BREAK)
                : !canBuild(player))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (event.getAction().isRightClick() && isLobbyCushionLookTarget(player)) {
            event.setCancelled(false);
            return;
        }
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && hasInteractableMarker(event.getClickedBlock())) {
            if (isLobbyHotbarRightClick(event)) return;
            event.setCancelled(false);
            return;
        }
        if (!config.isLobby(player.getWorld()) || canBuild(player)
                || (adminSpectate.isSpectating(player)
                && adminSpectate.allows(player.getUniqueId(), AdminSpectateManager.Option.BUILD))) return;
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
        Player player = event.getPlayer();
        Entity target = event.getRightClicked();
        if (target.getType() == EntityType.CUSHION && config.isLobby(target.getWorld())) {
            event.setCancelled(!canBuild(player) && !hasInteractableCushionMarker(target));
            return;
        }
        if (hasInteractableMarker(event.getRightClicked())) {
            event.setCancelled(false);
            return;
        }
        if (config.isLobby(player.getWorld()) && !canBuild(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onEntityMountEarly(EntityMountEvent event) {
        protectEntityMount(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityMount(EntityMountEvent event) {
        protectEntityMount(event);
    }

    private void protectEntityMount(EntityMountEvent event) {
        Entity mount = event.getMount();
        if (event.getEntity() instanceof Player player && mount.getType() == EntityType.CUSHION
                && config.isLobby(mount.getWorld())) {
            event.setCancelled(!canBuild(player) && !hasInteractableCushionMarker(mount));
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

    private boolean canBreak(Player player) {
        return adminSpectate.isSpectating(player)
                ? adminSpectate.allows(player.getUniqueId(), AdminSpectateManager.Option.BREAK)
                : canBuild(player);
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

    private boolean hasInteractableCushionMarker(Entity cushion) {
        Location target = cushion.getLocation();
        for (Marker marker : target.getWorld().getEntitiesByClass(Marker.class)) {
            Location markerLocation = marker.getLocation();
            if (marker.getScoreboardTags().contains(INTERACTABLE_TAG)
                    && markerLocation.getBlockX() == target.getBlockX()
                    && markerLocation.getBlockY() == target.getBlockY()
                    && markerLocation.getBlockZ() == target.getBlockZ()) {
                return true;
            }
        }
        return false;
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

    private boolean isLobbyCushionLookTarget(Player player) {
        Location eyeLocation = player.getEyeLocation();
        var direction = eyeLocation.getDirection();
        RayTraceResult entityTrace = player.getWorld().rayTraceEntities(
                eyeLocation, direction, 5.0, 0.1, entity -> entity != player);
        if (entityTrace == null || entityTrace.getHitEntity() == null) return false;
        Entity target = entityTrace.getHitEntity();
        if (target.getType() != EntityType.CUSHION || !config.isLobby(target.getWorld())) return false;
        RayTraceResult blockTrace = player.getWorld().rayTraceBlocks(eyeLocation, direction, 5.0);
        return blockTrace == null
                || eyeLocation.toVector().distanceSquared(entityTrace.getHitPosition())
                <= eyeLocation.toVector().distanceSquared(blockTrace.getHitPosition());
    }

}
