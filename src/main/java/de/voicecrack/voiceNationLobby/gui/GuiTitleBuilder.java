package de.voicecrack.voiceNationLobby.gui;

import de.voicecrack.voiceNationLobby.util.LobbyText;
import org.bukkit.NamespacedKey;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static de.voicecrack.voiceNationLobby.gui.VoiceNationGuiHolder.GuiType;

public final class GuiTitleBuilder {
    private static final Key DEFAULT_FONT = Key.key("voicenation", "gui");
    private static final String DEFAULT_PREFIX = "\uF808";
    private static final Set<String> INVALID_COLOR_WARNINGS = ConcurrentHashMap.newKeySet();
    private static final Set<String> INVALID_ITEM_MODEL_WARNINGS = ConcurrentHashMap.newKeySet();

    private final JavaPlugin plugin;
    private volatile YamlConfiguration textures;

    public GuiTitleBuilder(JavaPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File configFile = new File(plugin.getDataFolder(), "gui-textures.yml");
        YamlConfiguration loaded = YamlConfiguration.loadConfiguration(configFile);
        int configVersion = loaded.getInt("config-version", 0);
        if (configVersion < 3) {
            try {
                String contents = Files.readString(configFile.toPath(), StandardCharsets.UTF_8);
                if (configVersion < 2) {
                    contents = contents.replaceAll("(?m)^([ \\t]*enabled:[ \\t]*)false[ \\t]*$", "$1true");
                }
                contents = contents
                        .replace("voicenation:icon_server", "voicenation:icon_lobby_selector")
                        .replace("voicenation:icon_chat_report", "voicenation:icon_report")
                        .replace("voicenation:icon_cheat_report", "voicenation:icon_report")
                        .replace("voicenation:icon_gameplay_report", "voicenation:icon_report");
                if (!loaded.contains("admin-spectate.items")) {
                    contents = insertMenuItems(contents, "admin-spectate",
                            "  items:\n    default:\n      item-model: \"voicenation:icon_spectate\"");
                }
                if (loaded.contains("config-version")) {
                    contents = contents.replaceAll("(?m)^config-version:[^\\r\\n]*$", "config-version: 3");
                } else {
                    contents = contents.stripTrailing() + "\n\nconfig-version: 3\n";
                }
                Files.writeString(configFile.toPath(), contents, StandardCharsets.UTF_8);
            } catch (IOException exception) {
                throw new IllegalStateException("Could not migrate gui-textures.yml to version 3.", exception);
            }
            loaded = YamlConfiguration.loadConfiguration(configFile);
        }
        if (loaded.getInt("config-version", 0) < 4) {
            try {
                migrateItemModelDefaults(loaded, configFile);
            } catch (IOException exception) {
                throw new IllegalStateException("Could not migrate gui-textures.yml to version 4.", exception);
            }
            loaded = YamlConfiguration.loadConfiguration(configFile);
        }
        textures = loaded;
        INVALID_COLOR_WARNINGS.clear();
        INVALID_ITEM_MODEL_WARNINGS.clear();
    }

    private void migrateItemModelDefaults(YamlConfiguration loaded, File configFile) throws IOException {
        InputStream resource = plugin.getResource("gui-textures.yml");
        if (resource == null) throw new IllegalStateException("Bundled gui-textures.yml is missing.");
        try (InputStream input = resource;
             InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            YamlConfiguration defaults = YamlConfiguration.loadConfiguration(reader);
            if (defaults.getKeys(false).isEmpty()) {
                throw new IllegalStateException("Bundled gui-textures.yml has no default entries.");
            }
            for (String menuId : defaults.getKeys(false)) {
                ConfigurationSection defaultItems = defaults.getConfigurationSection(menuId + ".items");
                if (defaultItems == null) continue;
                for (String itemId : defaultItems.getKeys(false)) {
                    String itemModel = defaultItems.getString(itemId + ".item-model");
                    String target = menuId + ".items." + itemId + ".item-model";
                    if (itemModel != null && !loaded.contains(target)) loaded.set(target, itemModel);
                }
            }
            ConfigurationSection defaultReasonInput = defaults.getConfigurationSection("reason-input");
            if (defaultReasonInput != null) {
                String prefix = defaultReasonInput.getString("negative-space-prefix");
                if (prefix == null) throw new IllegalStateException("Default reason-input prefix is missing.");
                loaded.set("reason-input.negative-space-prefix", prefix);
            }
            loaded.set("config-version", 4);
            loaded.save(configFile);
        }
    }

    private static String insertMenuItems(String contents, String menuId, String itemsYaml) {
        int menuStart = contents.indexOf(menuId + ":");
        if (menuStart < 0) return contents.stripTrailing() + "\n\n" + menuId + ":\n" + itemsYaml + "\n";
        int menuEnd = contents.length();
        int lineStart = contents.indexOf('\n', menuStart);
        while (lineStart >= 0 && lineStart + 1 < contents.length()) {
            lineStart++;
            int lineEnd = contents.indexOf('\n', lineStart);
            if (lineEnd < 0) lineEnd = contents.length();
            String line = contents.substring(lineStart, lineEnd);
            if (!line.isBlank() && !Character.isWhitespace(line.charAt(0))
                    && !line.startsWith("#") && line.endsWith(":")) {
                menuEnd = lineStart;
                break;
            }
            lineStart = lineEnd;
        }
        return contents.substring(0, menuEnd).stripTrailing() + "\n" + itemsYaml + "\n"
                + contents.substring(menuEnd);
    }

    public boolean isEnabled(GuiType guiType) {
        return textures.getBoolean(menuId(guiType) + ".enabled", true);
    }

    public Component build(Player player, GuiType guiType, String fallbackMiniMessage) {
        return build(player, menuId(guiType), fallbackMiniMessage, false);
    }

    public Component build(Player player, String menuId, String fallbackMiniMessage) {
        return build(player, menuId, fallbackMiniMessage, false);
    }

    public Component build(Player player, GuiType guiType, String fallbackMiniMessage, boolean hasMultiplePages) {
        return build(player, menuId(guiType), fallbackMiniMessage, hasMultiplePages);
    }

    public Component build(Player player, String menuId, String fallbackMiniMessage, boolean hasMultiplePages) {
        Component fallback = LobbyText.cleanMiniMessage(fallbackMiniMessage);
        ConfigurationSection menu = textures.getConfigurationSection(menuId);
        if (menu == null || !menu.getBoolean("enabled", true)
                || player.getUniqueId().getMostSignificantBits() == 0L) {
            return fallback;
        }

        String glyphKey = !hasMultiplePages && menu.contains("single-page-glyph")
                ? "single-page-glyph" : "glyph";
        String glyph = decodeUnicodeEscapes(menu.getString(glyphKey, ""));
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

    public void applyItemModels(Inventory inventory, GuiType guiType) {
        applyItemModels(inventory, menuId(guiType));
    }

    public void applyItemModels(Inventory inventory, String menuId) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item == null) continue;
            applyItemModel(item, menuId, "slot-" + slot);
            inventory.setItem(slot, item);
        }
    }

    public void applyItemModel(ItemStack item, GuiType guiType, String itemId) {
        applyItemModel(item, menuId(guiType), itemId);
    }

    public void applyItemModel(ItemStack item, String menuId, String itemId) {
        if (!textures.getBoolean(menuId + ".enabled", true)) return;
        String itemModel = textures.getString(menuId + ".items." + itemId + ".item-model",
                textures.getString(menuId + ".items.default.item-model", ""));
        if (itemModel == null || itemModel.isBlank()) return;
        NamespacedKey key = NamespacedKey.fromString(itemModel);
        if (key == null) {
            if (INVALID_ITEM_MODEL_WARNINGS.add(menuId + ":" + itemId)) {
                plugin.getLogger().warning("Invalid GUI item-model for '" + menuId + "." + itemId
                        + "': " + itemModel);
            }
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return;
        meta.setItemModel(key);
        item.setItemMeta(meta);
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
