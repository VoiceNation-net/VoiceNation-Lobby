package de.voicecrack.voiceNationLobby.commands;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.gui.GuiTitleBuilder;
import de.voicecrack.voiceNationLobby.gui.VoiceNationGuiHolder;
import de.voicecrack.voiceNationLobby.managers.AdminSpectateManager;
import de.voicecrack.voiceNationLobby.util.LobbyItems;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;

import java.util.List;
import java.util.Map;

import static de.voicecrack.voiceNationLobby.gui.VoiceNationGuiHolder.GuiType;

public final class AdminSpectateMenuCommand implements CommandExecutor {
    private final LobbyConfig config;
    private final AdminSpectateManager spectate;
    private final GuiTitleBuilder titleBuilder;

    public AdminSpectateMenuCommand(LobbyConfig config, AdminSpectateManager spectate,
                                    GuiTitleBuilder titleBuilder) {
        this.config = config;
        this.spectate = spectate;
        this.titleBuilder = titleBuilder;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            LobbyText.tell(sender, config, "This command can only be used by a player.");
            return true;
        }
        if (!player.hasPermission("voicenation.staff.spectate")) {
            LobbyText.tell(player, config, "You do not have permission to use this command.");
            return true;
        }
        if (!spectate.isSpectating(player)) {
            LobbyText.tell(player, config,
                    "You are not currently in admin spectate mode. Use /adminspectate <player>.");
            return true;
        }
        open(player);
        return true;
    }

    public void open(Player player) {
        VoiceNationGuiHolder holder = new VoiceNationGuiHolder(GuiType.ADMIN_SPECTATE, Map.of());
        Inventory inventory = Bukkit.createInventory(holder, 27,
                titleBuilder.build(player, GuiType.ADMIN_SPECTATE,
                        "<gradient:#E03CE0:#FF55FF>Admin Spectate Settings</gradient>"));
        holder.setInventory(inventory);
        inventory.setItem(10, toggleItem(player, Material.GRASS_BLOCK, "Build", AdminSpectateManager.Option.BUILD));
        inventory.setItem(12, toggleItem(player, Material.DIAMOND_PICKAXE, "Break", AdminSpectateManager.Option.BREAK));
        inventory.setItem(14, toggleItem(player, Material.DROPPER, "Drop and pickup items", AdminSpectateManager.Option.DROP));
        inventory.setItem(16, toggleItem(player, Material.SLIME_BALL, "Collision", AdminSpectateManager.Option.COLLISION));
        titleBuilder.applyCustomModelData(inventory, GuiType.ADMIN_SPECTATE);
        player.openInventory(inventory);
    }

    public void handleClick(Player player, int slot) {
        AdminSpectateManager.Option option = switch (slot) {
            case 10 -> AdminSpectateManager.Option.BUILD;
            case 12 -> AdminSpectateManager.Option.BREAK;
            case 14 -> AdminSpectateManager.Option.DROP;
            case 16 -> AdminSpectateManager.Option.COLLISION;
            default -> null;
        };
        if (option == null || !spectate.toggle(player, option)) return;
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.2f);
        open(player);
    }

    private org.bukkit.inventory.ItemStack toggleItem(Player player, Material material, String name,
                                                       AdminSpectateManager.Option option) {
        boolean enabled = spectate.allows(player.getUniqueId(), option);
        String status = enabled ? "<green>Enabled</green>" : "<red>Disabled</red>";
        List<String> lore = new java.util.ArrayList<>();
        lore.add("<gray>Status: " + status);
        lore.add("<gray>Click to toggle");
        if (option == AdminSpectateManager.Option.COLLISION) {
            lore.add("<dark_gray>When disabled, you do not block players or block placement.");
        }
        return LobbyItems.item(material, "<#E03CE0>" + name + "</#E03CE0>", lore);
    }
}
