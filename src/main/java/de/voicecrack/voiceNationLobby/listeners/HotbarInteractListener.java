package de.voicecrack.voiceNationLobby.listeners;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.managers.GuiManager;
import de.voicecrack.voiceNationLobby.managers.HotbarManager;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.RayTraceResult;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class HotbarInteractListener implements Listener {
    private static final long CLICK_COOLDOWN_MILLIS = 200;

    private final LobbyConfig config;
    private final HotbarManager hotbar;
    private final GuiManager guiManager;
    private final Map<UUID, Long> lastHotbarClick = new HashMap<>();

    public HotbarInteractListener(LobbyConfig config, HotbarManager hotbar, GuiManager guiManager) {
        this.config = config;
        this.hotbar = hotbar;
        this.guiManager = guiManager;
    }

    @EventHandler
    public void onHotbarInteract(PlayerInteractEvent event) {
        if (event.getAction().isRightClick() && isLobbyCushionLookTarget(event.getPlayer())) return;
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (!event.getAction().isRightClick() || event.getAction() == Action.PHYSICAL
                || event.getItem() == null) return;
        String action = hotbar.hotbarAction(event.getItem());
        if (action == null) return;
        Player player = event.getPlayer();
        event.setCancelled(true);
        long now = System.currentTimeMillis();
        Long lastClick = lastHotbarClick.get(player.getUniqueId());
        if (lastClick != null && now - lastClick < CLICK_COOLDOWN_MILLIS) return;
        lastHotbarClick.put(player.getUniqueId(), now);
        switch (action) {
            case "navigator" -> guiManager.openNavigator(player, 0);
            case "friends" -> guiManager.openFriends(player, 0);
            case "rewards" -> guiManager.openRewards(player);
            case "visibility" -> hotbar.cycleVisibility(player);
            case "selector" -> guiManager.openLobbySelector(player);
            default -> { }
        }
    }

    private boolean isLobbyCushionLookTarget(Player player) {
        var eyeLocation = player.getEyeLocation();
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

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastHotbarClick.remove(event.getPlayer().getUniqueId());
    }
}
