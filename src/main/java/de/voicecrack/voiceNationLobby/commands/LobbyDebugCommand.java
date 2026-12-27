package de.voicecrack.voiceNationLobby.commands;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.listeners.LobbyProtectionListener;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public final class LobbyDebugCommand implements CommandExecutor {
    private final LobbyConfig config;
    private final LobbyProtectionListener protection;

    public LobbyDebugCommand(LobbyConfig config, LobbyProtectionListener protection) {
        this.config = config;
        this.protection = protection;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("voicenation.lobby.build")) {
            LobbyText.tell(sender, config, "You do not have permission to use this command.");
            return true;
        }
        if (!(sender instanceof Player player)) {
            LobbyText.tell(sender, config, "Only players can start a lobby event trace.");
            return true;
        }
        if (args.length != 0) {
            LobbyText.tell(sender, config, "Usage: /lobbydebug");
            return true;
        }
        protection.startDebug(player);
        LobbyText.tell(player, config, "Lobby event tracing is active near you for 30 seconds.");
        return true;
    }
}
