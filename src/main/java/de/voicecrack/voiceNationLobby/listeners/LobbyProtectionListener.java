package de.voicecrack.voiceNationLobby.listeners;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.gui.VoiceNationGuiHolder;
import de.voicecrack.voiceNationLobby.managers.HotbarManager;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Cushion;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Marker;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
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
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.weather.ThunderChangeEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.RegisteredListener;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

public final class LobbyProtectionListener implements Listener {
    private static final String INTERACTABLE_TAG = "interactable";
    private static final double ENTITY_MARKER_RADIUS = 0.75;
    private static final long DEBUG_DURATION_MILLIS = 30_000L;
    private static final double DEBUG_RADIUS_SQUARED = 64.0;
    private static final double CUSHION_ATTACK_RADIUS_SQUARED = 36.0;
    private static final long AUTHORIZED_ATTACK_WINDOW_MILLIS = 2_000L;
    private final JavaPlugin plugin;
    private final Logger logger;
    private final LobbyConfig config;
    private final LobbyMovementListener movement;
    private final HotbarManager hotbar;
    private final Map<UUID, Long> debugSessions = new HashMap<>();
    private final Map<Event, DebugObservation> debugObservations = new IdentityHashMap<>();
    private final Map<UUID, AuthorizedCushionAttack> authorizedCushionAttacks = new HashMap<>();
    private final List<Location> suppressedCushionDropLocations = new ArrayList<>();

    public LobbyProtectionListener(JavaPlugin plugin, LobbyConfig config,
                                   LobbyMovementListener movement, HotbarManager hotbar) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        this.config = config;
        this.movement = movement;
        this.hotbar = hotbar;
    }

    public void startDebug(Player player) {
        debugSessions.put(player.getUniqueId(), System.currentTimeMillis() + DEBUG_DURATION_MILLIS);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void tracePrePlayerAttackAtLowest(PrePlayerAttackEntityEvent event) {
        captureDebug(event, event.getPlayer(), null, event.getAttacked(),
                "willAttack=" + event.willAttack());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void tracePrePlayerAttackAtMonitor(PrePlayerAttackEntityEvent event) {
        reportDebug(event, event.getPlayer(), null, event.getAttacked(),
                "willAttack=" + event.willAttack());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onPrePlayerAttackEarly(PrePlayerAttackEntityEvent event) {
        protectPrePlayerAttack(event, false);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPrePlayerAttack(PrePlayerAttackEntityEvent event) {
        protectPrePlayerAttack(event, true);
    }

    private void protectPrePlayerAttack(PrePlayerAttackEntityEvent event, boolean finalPass) {
        Entity attacked = event.getAttacked();
        if (!config.isLobby(attacked.getWorld())) return;
        if (!canBuild(event.getPlayer())) {
            if (attacked instanceof Cushion && event.willAttack()) {
                suppressCushionDropsAt(attacked.getLocation());
            }
            if (attacked instanceof Cushion) authorizedCushionAttacks.remove(attacked.getUniqueId());
            event.setCancelled(true);
            return;
        }
        if (!(attacked instanceof Cushion)) return;
        if (!event.willAttack() || event.isCancelled()) {
            if (finalPass) authorizedCushionAttacks.remove(attacked.getUniqueId());
            return;
        }
        authorizedCushionAttacks.put(attacked.getUniqueId(),
                new AuthorizedCushionAttack(event.getPlayer().getUniqueId(),
                        event.getPlayer().getLocation().clone(),
                        System.currentTimeMillis() + AUTHORIZED_ATTACK_WINDOW_MILLIS));
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void traceBlockBreakAtLowest(BlockBreakEvent event) {
        captureDebug(event, event.getPlayer(), event.getBlock(), null, "");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void traceBlockBreakAtMonitor(BlockBreakEvent event) {
        reportDebug(event, event.getPlayer(), event.getBlock(), null, "");
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void traceBlockDamageAtLowest(BlockDamageEvent event) {
        captureDebug(event, event.getPlayer(), event.getBlock(), null,
                "instaBreak=" + event.getInstaBreak());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void traceBlockDamageAtMonitor(BlockDamageEvent event) {
        reportDebug(event, event.getPlayer(), event.getBlock(), null,
                "instaBreak=" + event.getInstaBreak());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void traceBlockDestroyAtLowest(BlockDestroyEvent event) {
        captureDebug(event, null, event.getBlock(), null,
                "newState=" + event.getNewState().getAsString());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void traceBlockDestroyAtMonitor(BlockDestroyEvent event) {
        reportDebug(event, null, event.getBlock(), null,
                "newState=" + event.getNewState().getAsString());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void traceBlockPhysicsAtLowest(BlockPhysicsEvent event) {
        captureDebug(event, null, event.getBlock(), null,
                "changedType=" + event.getChangedType() + " changedData="
                        + event.getChangedBlockData().getAsString());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void traceBlockPhysicsAtMonitor(BlockPhysicsEvent event) {
        reportDebug(event, null, event.getBlock(), null,
                "changedType=" + event.getChangedType() + " changedData="
                        + event.getChangedBlockData().getAsString());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void traceBlockFadeAtLowest(BlockFadeEvent event) {
        captureDebug(event, null, event.getBlock(), null,
                "newState=" + event.getNewState().getBlockData().getAsString());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void traceBlockFadeAtMonitor(BlockFadeEvent event) {
        reportDebug(event, null, event.getBlock(), null,
                "newState=" + event.getNewState().getBlockData().getAsString());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void tracePlayerInteractAtLowest(PlayerInteractEvent event) {
        captureDebug(event, event.getPlayer(), event.getClickedBlock(), null, "action=" + event.getAction());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void tracePlayerInteractAtMonitor(PlayerInteractEvent event) {
        reportDebug(event, event.getPlayer(), event.getClickedBlock(), null, "action=" + event.getAction());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void tracePlayerInteractEntityAtLowest(PlayerInteractEntityEvent event) {
        captureDebug(event, event.getPlayer(), null, event.getRightClicked(), "");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void tracePlayerInteractEntityAtMonitor(PlayerInteractEntityEvent event) {
        reportDebug(event, event.getPlayer(), null, event.getRightClicked(), "");
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void tracePlayerInteractAtEntityAtLowest(PlayerInteractAtEntityEvent event) {
        captureDebug(event, event.getPlayer(), null, event.getRightClicked(), "");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void tracePlayerInteractAtEntityAtMonitor(PlayerInteractAtEntityEvent event) {
        reportDebug(event, event.getPlayer(), null, event.getRightClicked(), "");
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void traceEntityDamageByEntityAtLowest(EntityDamageByEntityEvent event) {
        Player attacker = event.getDamager() instanceof Player player ? player : null;
        captureDebug(event, attacker, null, event.getEntity(), "damager=" + describeEntity(event.getDamager()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void traceEntityDamageByEntityAtMonitor(EntityDamageByEntityEvent event) {
        Player attacker = event.getDamager() instanceof Player player ? player : null;
        reportDebug(event, attacker, null, event.getEntity(), "damager=" + describeEntity(event.getDamager()));
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void traceEntityRemoveAtLowest(EntityRemoveEvent event) {
        captureDebug(event, null, null, event.getEntity(), "cause=" + event.getCause());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void traceEntityRemoveAtMonitor(EntityRemoveEvent event) {
        reportDebug(event, null, null, event.getEntity(), "cause=" + event.getCause());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void traceEntityRemoveFromWorldAtLowest(EntityRemoveFromWorldEvent event) {
        captureDebug(event, null, null, event.getEntity(), "world=" + event.getWorld().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void traceEntityRemoveFromWorldAtMonitor(EntityRemoveFromWorldEvent event) {
        reportDebug(event, null, null, event.getEntity(), "world=" + event.getWorld().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onCushionRemove(EntityRemoveEvent event) {
        if (!(event.getEntity() instanceof Cushion cushion)) return;
        AuthorizedCushionAttack authorizedAttack = authorizedCushionAttacks.remove(cushion.getUniqueId());
        if (event.getCause() != EntityRemoveEvent.Cause.DEATH
                || !config.isLobby(cushion.getWorld())) return;

        Location location = cushion.getLocation().clone();
        if (wasAuthorizedCushionAttack(authorizedAttack, location)) return;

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

    private boolean wasAuthorizedCushionAttack(AuthorizedCushionAttack attack, Location cushionLocation) {
        if (attack == null || attack.expiresAtMillis() < System.currentTimeMillis()
                || !attack.playerLocation().getWorld().equals(cushionLocation.getWorld())
                || attack.playerLocation().distanceSquared(cushionLocation) > CUSHION_ATTACK_RADIUS_SQUARED) {
            return false;
        }
        Player attacker = Bukkit.getPlayer(attack.playerId());
        return attacker != null && canBuild(attacker)
                && attacker.getWorld().equals(cushionLocation.getWorld());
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
    public void tracePlayerAnimationAtLowest(PlayerAnimationEvent event) {
        captureDebug(event, event.getPlayer(), null, event.getPlayer(), "");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void tracePlayerAnimationAtMonitor(PlayerAnimationEvent event) {
        reportDebug(event, event.getPlayer(), null, event.getPlayer(), "");
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void tracePlayerDropItemAtLowest(PlayerDropItemEvent event) {
        captureDebug(event, event.getPlayer(), null, event.getItemDrop(), "");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void tracePlayerDropItemAtMonitor(PlayerDropItemEvent event) {
        reportDebug(event, event.getPlayer(), null, event.getItemDrop(), "");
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

    private void captureDebug(Event event, Player directPlayer, Block block, Entity entity, String details) {
        if (!isDebugRelevant(directPlayer, block, entity)) return;
        String cancellation = event instanceof Cancellable cancellable
                ? Boolean.toString(cancellable.isCancelled()) : "n/a";
        debugObservations.put(event, new DebugObservation(cancellation, describePlayer(directPlayer),
                describeBlock(block), describeEntity(entity), details));
    }

    private void reportDebug(Event event, Player directPlayer, Block block, Entity entity, String details) {
        DebugObservation observation = debugObservations.remove(event);
        if (observation == null && !isDebugRelevant(directPlayer, block, entity)) return;

        String cancellation = event instanceof Cancellable cancellable
                ? Boolean.toString(cancellable.isCancelled()) : "n/a";
        String initialCancellation = observation == null ? "unobserved"
                : observation.cancellationAtLowest();
        boolean cancellationChanged = !initialCancellation.equals("unobserved")
                && !initialCancellation.equals("n/a")
                && !initialCancellation.equals(cancellation);
        String listenerInfo = cancellationChanged
                ? "lastListener=not-exposed-by-Bukkit possibleListeners=" + describeRegisteredListeners(event)
                : "lastListener=not-identifiable";
        logger.info("[lobbydebug] event=" + event.getClass().getName()
                + " cancelled=" + cancellation
                + " cancelledAtLowest=" + initialCancellation
                + " cancellationChanged=" + cancellationChanged
                + " " + listenerInfo
                + " player=" + (observation == null ? describePlayer(directPlayer) : observation.player())
                + " block=" + (observation == null ? describeBlock(block) : observation.block())
                + " entity=" + (observation == null ? describeEntity(entity) : observation.entity())
                + " details=" + (observation == null ? details : observation.details()));
    }

    private boolean isDebugRelevant(Player directPlayer, Block block, Entity entity) {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, Long>> sessions = debugSessions.entrySet().iterator();
        while (sessions.hasNext()) {
            Map.Entry<UUID, Long> session = sessions.next();
            if (session.getValue() <= now) {
                sessions.remove();
                continue;
            }
            Player debugger = Bukkit.getPlayer(session.getKey());
            if (debugger == null || !config.isLobby(debugger.getWorld())) continue;
            if (directPlayer != null && directPlayer.getUniqueId().equals(debugger.getUniqueId())) return true;
            if (block != null && block.getWorld().equals(debugger.getWorld())
                    && block.getLocation().distanceSquared(debugger.getLocation()) <= DEBUG_RADIUS_SQUARED) {
                return true;
            }
            if (entity != null && entity.getWorld().equals(debugger.getWorld())
                    && entity.getLocation().distanceSquared(debugger.getLocation()) <= DEBUG_RADIUS_SQUARED) {
                return true;
            }
        }
        return false;
    }

    private String describeRegisteredListeners(Event event) {
        List<String> listeners = new ArrayList<>();
        for (RegisteredListener registered : event.getHandlers().getRegisteredListeners()) {
            listeners.add(registered.getPlugin().getName() + "/"
                    + registered.getListener().getClass().getName() + "@" + registered.getPriority());
        }
        return listeners.toString();
    }

    private String describePlayer(Player player) {
        if (player == null) return "n/a";
        return player.getName() + "/" + player.getUniqueId() + "@" + describeLocation(player.getLocation());
    }

    private String describeBlock(Block block) {
        if (block == null) return "n/a";
        return block.getType() + " " + block.getBlockData().getAsString()
                + "@" + describeLocation(block.getLocation());
    }

    private String describeEntity(Entity entity) {
        if (entity == null) return "n/a";
        String customName = entity.getCustomName();
        if (customName == null) customName = "n/a";
        customName = customName.replace('\n', ' ').replace('\r', ' ');
        return entity.getType() + " tags=" + entity.getScoreboardTags()
                + " customName=\"" + customName + "\"@" + describeLocation(entity.getLocation());
    }

    private String describeLocation(Location location) {
        return location.getWorld().getName() + "," + location.getBlockX()
                + "," + location.getBlockY() + "," + location.getBlockZ();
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

    private record DebugObservation(String cancellationAtLowest, String player,
                                    String block, String entity, String details) {
    }

    private record AuthorizedCushionAttack(UUID playerId, Location playerLocation, long expiresAtMillis) {
    }

    private record CushionSnapshot(Location location, String customName, Set<String> scoreboardTags,
                                   DyeColor color) {
    }
}
