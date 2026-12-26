package de.voicecrack.voiceNationLobby.listeners;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.gui.VoiceNationGuiHolder;
import org.bukkit.Location;
import org.bukkit.GameMode;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.weather.ThunderChangeEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.entity.Player;

public final class LobbyProtectionListener implements Listener {
    private static final String INTERACTABLE_TAG = "interactable";
    private final LobbyConfig config;
    private final LobbyMovementListener movement;

    public LobbyProtectionListener(LobbyConfig config, LobbyMovementListener movement) {
        this.config = config;
        this.movement = movement;
    }

    @EventHandler
    public void onBlockBreak(BlockBreakEvent event) {
        if (config.isLobby(event.getBlock().getWorld()) && !canBuild(event.getPlayer())) {
            event.setCancelled(true);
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

    @EventHandler
    public void onDamage(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.KILL) return;
        if (config.isLobby(event.getEntity().getWorld())) event.setCancelled(true);
    }

    @EventHandler
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.KILL
                && config.isLobby(event.getEntity().getWorld())) event.setCancelled(true);
    }

    @EventHandler
    public void onArmorStandManipulate(PlayerArmorStandManipulateEvent event) {
        if (config.isLobby(event.getRightClicked().getWorld()) && !canBuild(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onHangingBreakByEntity(HangingBreakByEntityEvent event) {
        if (config.isLobby(event.getEntity().getWorld())
                && (!(event.getRemover() instanceof Player player) || !canBuild(player))) {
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

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!config.isLobby(player.getWorld()) || canBuild(player)) return;
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && hasInteractableMarker(event.getClickedBlock())) return;
        if (event.getAction() == Action.PHYSICAL && movement.isJumpPad(event.getClickedBlock())) return;
        event.setCancelled(true);
    }

    @EventHandler
    public void onEntityInteract(PlayerInteractEntityEvent event) {
        if (config.isLobby(event.getPlayer().getWorld()) && !canBuild(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onEntityInteractAt(PlayerInteractAtEntityEvent event) {
        if (config.isLobby(event.getPlayer().getWorld()) && !canBuild(event.getPlayer())) {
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
        return player.hasPermission("voicenation.lobby.build") && player.getGameMode() == GameMode.CREATIVE;
    }

    private boolean hasInteractableMarker(org.bukkit.block.Block block) {
        if (block == null) return false;
        Location center = block.getLocation().add(0.5, 0.5, 0.5);
        for (Entity entity : block.getWorld().getNearbyEntities(center, 1.2, 1.2, 1.2)) {
            if (entity.getType() == EntityType.MARKER && entity.getScoreboardTags().contains(INTERACTABLE_TAG)) {
                return true;
            }
        }
        return false;
    }
}
