package de.voicecrack.voiceNationLobby.listeners;

import de.voicecrack.voiceNationLobby.managers.GuiManager;
import de.voicecrack.voiceNationLobby.managers.HotbarManager;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class HotbarInteractListener implements Listener {
    private static final long CLICK_COOLDOWN_MILLIS = 200;

    private final HotbarManager hotbar;
    private final GuiManager guiManager;
    private final Map<UUID, Long> lastHotbarClick = new HashMap<>();

    public HotbarInteractListener(HotbarManager hotbar, GuiManager guiManager) {
        this.hotbar = hotbar;
        this.guiManager = guiManager;
    }

    @EventHandler
    public void onHotbarInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (!event.getAction().isRightClick() || event.getAction() == Action.PHYSICAL
                || event.getItem() == null) return;
        Material type = event.getItem().getType();
        if (!hotbar.isHotbarItem(type)) return;
        Player player = event.getPlayer();
        long now = System.currentTimeMillis();
        Long lastClick = lastHotbarClick.get(player.getUniqueId());
        if (lastClick != null && now - lastClick < CLICK_COOLDOWN_MILLIS) return;
        lastHotbarClick.put(player.getUniqueId(), now);
        event.setCancelled(true);
        if (type == Material.COMPASS) guiManager.openNavigator(player, 0);
        else if (type == Material.PLAYER_HEAD) guiManager.openFriends(player, 0);
        else if (type == Material.ENDER_CHEST) guiManager.openRewards(player);
        else if (type == Material.LIME_DYE || type == Material.ORANGE_DYE || type == Material.RED_DYE) {
            hotbar.cycleVisibility(player);
        } else if (type == Material.NETHER_STAR) guiManager.openLobbySelector(player);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastHotbarClick.remove(event.getPlayer().getUniqueId());
    }
}
