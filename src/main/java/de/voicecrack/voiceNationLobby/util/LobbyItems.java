package de.voicecrack.voiceNationLobby.util;

import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.List;

public final class LobbyItems {
    private LobbyItems() {
    }

    public static ItemStack item(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(LobbyText.cleanMiniMessage(name));
        if (!lore.isEmpty()) meta.lore(lore.stream().map(LobbyText::cleanMiniMessage).toList());
        stack.setItemMeta(meta);
        return stack;
    }

    public static ItemStack playerHead(OfflinePlayer player, String name, List<String> lore) {
        ItemStack stack = item(Material.PLAYER_HEAD, name, lore);
        if (stack.getItemMeta() instanceof SkullMeta meta) {
            meta.setOwningPlayer(player);
            stack.setItemMeta(meta);
        }
        return stack;
    }
}
