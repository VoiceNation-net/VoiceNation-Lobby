package de.voicecrack.voiceNationLobby.commands;

import de.voicecrack.voiceNationLobby.VoiceNationLobby;
import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.List;
import java.util.Locale;

public final class LobbyAdminCommand implements CommandExecutor, TabCompleter {
    private static final String ADMIN_PERMISSION = "voicenation.lobby.admin";

    private final VoiceNationLobby plugin;
    private final LobbyConfig config;

    public LobbyAdminCommand(VoiceNationLobby plugin, LobbyConfig config) {
        this.plugin = plugin;
        this.config = config;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(ADMIN_PERMISSION)) {
            LobbyText.tell(sender, config, "You do not have permission to reload the lobby configuration.");
            return true;
        }
        if (args.length != 1 || !args[0].equalsIgnoreCase("reload")) {
            LobbyText.tell(sender, config, "Usage: /vnlobby reload");
            return true;
        }

        plugin.reloadLobbyConfiguration();
        LobbyText.tell(sender, config, "VoiceNation-Lobby configuration and gui-textures.yml reloaded!");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission(ADMIN_PERMISSION) || args.length != 1) return List.of();
        return "reload".startsWith(args[0].toLowerCase(Locale.ROOT)) ? List.of("reload") : List.of();
    }
}
