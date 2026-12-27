package de.voicecrack.voiceNationLobby.listeners;

import de.voicecrack.voiceNationLobby.gui.VoiceNationGuiHolder;
import de.voicecrack.voiceNationLobby.commands.AdminSpectateMenuCommand;
import de.voicecrack.voiceNationLobby.managers.GuiManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.view.AnvilView;

public final class GuiClickListener implements Listener {
    private final GuiManager guiManager;
    private final AdminSpectateMenuCommand adminSpectateMenu;

    public GuiClickListener(GuiManager guiManager, AdminSpectateMenuCommand adminSpectateMenu) {
        this.guiManager = guiManager;
        this.adminSpectateMenu = adminSpectateMenu;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (guiManager.hasPendingReasonSession(player)
                && event.getView().getTopInventory().getType() == InventoryType.ANVIL) {
            event.setCancelled(true);
            if (event.getClickedInventory() == event.getView().getTopInventory()
                    && event.getRawSlot() == 2
                    && event.getCurrentItem() != null
                    && event.getView() instanceof AnvilView anvilView) {
                guiManager.handleReasonOutputClick(player, anvilView.getRenameText());
            }
            return;
        }
        if (!(event.getView().getTopInventory().getHolder() instanceof VoiceNationGuiHolder holder)) return;
        event.setCancelled(true);
        if (holder.type() == VoiceNationGuiHolder.GuiType.ADMIN_SPECTATE) {
            if (event.getClickedInventory() == event.getView().getTopInventory()) {
                adminSpectateMenu.handleClick(player, event.getRawSlot());
            }
            return;
        }
        if (event.getClickedInventory() != event.getView().getTopInventory()) return;
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= event.getView().getTopInventory().getSize()) return;
        if (event.getCurrentItem() == null) return;
        if (slot == 16 && (holder.type() == VoiceNationGuiHolder.GuiType.REPORT_REVIEW
                || holder.type() == VoiceNationGuiHolder.GuiType.PUNISH_CATEGORIES)) {
            guiManager.handleReportDenyClick(player, holder);
            return;
        }
        if (holder.type() == VoiceNationGuiHolder.GuiType.REPORT_REVIEW) {
            guiManager.handleReportReviewClick(player, holder, slot);
            return;
        }
        guiManager.handleGuiClick(player, holder, slot, event.isShiftClick());
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && guiManager.hasPendingReasonSession(player)
                && event.getView().getTopInventory().getType() == InventoryType.ANVIL) {
            event.setCancelled(true);
        } else if (event.getView().getTopInventory().getHolder() instanceof VoiceNationGuiHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        guiManager.handlePrepareAnvil(event);
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player && event.getInventory().getType() == InventoryType.ANVIL
                && guiManager.hasPendingReasonSession(player)) {
            guiManager.handlePunishReasonClose(player, event.getInventory());
        }
    }
}
