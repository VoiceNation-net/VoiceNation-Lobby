package de.voicecrack.voiceNationLobby.gui;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.Map;

public final class VoiceNationGuiHolder implements InventoryHolder {
    public enum GuiType {
        NAVIGATOR,
        FRIENDS,
        REWARDS,
        LOBBY_SELECTOR,
        PUNISH_PLAYERS,
        PUNISH_CATEGORIES,
        REPORT_PLAYERS,
        REPORT_TYPE,
        REPORT_REVIEW,
        PARTY,
        ADMIN_SPECTATE
    }

    private final GuiType type;
    private final Map<String, Object> data;
    private Inventory inventory;

    public VoiceNationGuiHolder(GuiType type, Map<String, Object> data) {
        this.type = type;
        this.data = data;
    }

    public GuiType type() {
        return type;
    }

    public Map<String, Object> data() {
        return data;
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
