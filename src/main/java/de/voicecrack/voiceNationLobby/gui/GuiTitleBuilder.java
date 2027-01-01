package de.voicecrack.voiceNationLobby.gui;

import de.voicecrack.voiceNationLobby.util.LobbyText;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static de.voicecrack.voiceNationLobby.gui.VoiceNationGuiHolder.GuiType;

public final class GuiTitleBuilder {
    private static final Key DEFAULT_FONT = Key.key("voicenation", "gui");
    private static final String DEFAULT_PREFIX = "\uF808";
    private static final int TRANSPARENT_SLOT_MODEL_DATA = 1001;
    private static final Set<String> INVALID_COLOR_WARNINGS = ConcurrentHashMap.newKeySet();

    private final JavaPlugin plugin;
    private volatile YamlConfiguration textures;

    public GuiTitleBuilder(JavaPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        textures = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "gui-textures.yml"));
        INVALID_COLOR_WARNINGS.clear();
    }

    public Component build(Player player, GuiType guiType, String fallbackMiniMessage) {
        return build(player, menuId(guiType), fallbackMiniMessage);
    }

    public Component build(Player player, String menuId, String fallbackMiniMessage) {
        Component fallback = LobbyText.cleanMiniMessage(fallbackMiniMessage);
        ConfigurationSection menu = textures.getConfigurationSection(menuId);
        if (menu == null || !menu.getBoolean("enabled", false)
                || player.getUniqueId().getMostSignificantBits() == 0L) {
            return fallback;
        }

        String glyph = decodeUnicodeEscapes(menu.getString("glyph", ""));
        if (glyph.isEmpty()) return fallback;
        String color = menu.getString("title-color", "#FFFFFF");
        if (!"#FFFFFF".equalsIgnoreCase(color) && INVALID_COLOR_WARNINGS.add(menuId)) {
            plugin.getLogger().warning("GUI texture title-color for '" + menuId
                    + "' must remain #FFFFFF; rendering it white.");
        }

        Key font = fontKey(menu.getString("font", "voicenation:gui"), menuId);
        String prefix = decodeUnicodeEscapes(menu.getString("negative-space-prefix", DEFAULT_PREFIX));
        Component title = Component.text(prefix + glyph).font(font).color(NamedTextColor.WHITE);
        String overlay = decodeUnicodeEscapes(menu.getString("overlay-title", ""));
        if (!overlay.isEmpty()) title = title.append(Component.text(overlay, NamedTextColor.WHITE));
        return title;
    }

    public void applyCustomModelData(Inventory inventory, GuiType guiType) {
        applyCustomModelData(inventory, menuId(guiType));
    }

    public void applyCustomModelData(Inventory inventory, String menuId) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item == null) continue;
            applyCustomModelData(item, menuId, "slot-" + slot);
            inventory.setItem(slot, item);
        }
    }

    public void applyCustomModelData(ItemStack item, GuiType guiType, String itemId) {
        applyCustomModelData(item, menuId(guiType), itemId);
    }

    private void applyCustomModelData(ItemStack item, String menuId, String itemId) {
        if (isTransparentFiller(item, menuId)) return;
        int customModelData = textures.getInt(
                menuId + ".items." + itemId + ".custom-model-data",
                textures.getInt(menuId + ".items.default.custom-model-data", 0));
        if (customModelData <= 0) return;

        ItemMeta meta = item.getItemMeta();
        if (meta == null) return;
        meta.setCustomModelData(customModelData);
        item.setItemMeta(meta);
    }

    public void hideFillerIfEnabled(ItemStack item, GuiType guiType) {
        hideFillerIfEnabled(item, menuId(guiType));
    }

    private void hideFillerIfEnabled(ItemStack item, String menuId) {
        if (item == null || !textures.getBoolean(menuId + ".enabled", false)) return;
        item.setType(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return;
        meta.displayName(Component.empty());
        meta.setCustomModelData(TRANSPARENT_SLOT_MODEL_DATA);
        item.setItemMeta(meta);
    }

    private boolean isTransparentFiller(ItemStack item, String menuId) {
        if (!textures.getBoolean(menuId + ".enabled", false) || item.getType() != Material.PAPER) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.hasCustomModelData()
                && meta.getCustomModelData() == TRANSPARENT_SLOT_MODEL_DATA;
    }

    private String menuId(GuiType guiType) {
        return switch (guiType) {
            case NAVIGATOR -> "server-navigator";
            case FRIENDS -> "friends";
            case REWARDS -> "daily-rewards";
            case LOBBY_SELECTOR -> "lobby-selector";
            case PUNISH_PLAYERS -> "punish-players";
            case PUNISH_CATEGORIES -> "punish-categories";
            case REPORT_PLAYERS -> "report-players";
            case REPORT_TYPE -> "report-type";
            case REPORT_REVIEW -> "report-review";
            case PARTY -> "party-menu";
            case ADMIN_SPECTATE -> "admin-spectate";
        };
    }

    private Key fontKey(String value, String menuId) {
        try {
            String[] parts = value.split(":", 2);
            return parts.length == 2 ? Key.key(parts[0], parts[1]) : Key.key("minecraft", parts[0]);
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("Invalid GUI font for '" + menuId + "'; using voicenation:gui.");
            return DEFAULT_FONT;
        }
    }

    private String decodeUnicodeEscapes(String value) {
        StringBuilder decoded = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); index++) {
            if (value.charAt(index) == '\\' && index + 5 < value.length()
                    && value.charAt(index + 1) == 'u') {
                int codeUnit = 0;
                boolean valid = true;
                for (int digitIndex = index + 2; digitIndex <= index + 5; digitIndex++) {
                    int digit = Character.digit(value.charAt(digitIndex), 16);
                    if (digit < 0) {
                        valid = false;
                        break;
                    }
                    codeUnit = (codeUnit << 4) | digit;
                }
                if (valid) {
                    decoded.append((char) codeUnit);
                    index += 5;
                    continue;
                }
            }
            decoded.append(value.charAt(index));
        }
        return decoded.toString();
    }
}
