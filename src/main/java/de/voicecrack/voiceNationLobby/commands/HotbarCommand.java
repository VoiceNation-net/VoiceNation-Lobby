package de.voicecrack.voiceNationLobby.commands;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.managers.HotbarManager;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public final class HotbarCommand implements CommandExecutor {
    private final LobbyConfig config;
    private final HotbarManager hotbar;

    public HotbarCommand(LobbyConfig config, HotbarManager hotbar) {
        this.config = config;
        this.hotbar = hotbar;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("voicenation.command.hotbar")) {
            LobbyText.tell(sender, config, "You do not have permission to use this command.");
            return true;
        }
        if (!(sender instanceof Player player)) {
            LobbyText.tell(sender, config, "Only players can use this command.");
            return true;
        }
        player.getInventory().clear();
        hotbar.setHotbar(player);
        player.updateInventory();
        LobbyText.tell(player, config, "Your lobby hotbar has been restored.");
        return true;
    }
}
