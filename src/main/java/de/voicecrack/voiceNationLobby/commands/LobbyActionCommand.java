package de.voicecrack.voiceNationLobby.commands;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.managers.CoreMessagingBridge;
import de.voicecrack.voiceNationLobby.managers.GuiManager;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;

public final class LobbyActionCommand implements CommandExecutor {
    private final LobbyConfig config;
    private final CoreMessagingBridge messaging;
    private final GuiManager guiManager;

    public LobbyActionCommand(LobbyConfig config, CoreMessagingBridge messaging, GuiManager guiManager) {
        this.config = config;
        this.messaging = messaging;
        this.guiManager = guiManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            LobbyText.tell(sender, config, "This action can only be used by a player.");
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("server") && !args[1].isBlank()) {
            messaging.connectWhenAvailable(player, args[1]);
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("gui")) {
            switch (args[1].toLowerCase(Locale.ROOT)) {
                case "rewards" -> guiManager.openRewards(player);
                case "friends" -> guiManager.openFriends(player, 0);
                case "navigator" -> guiManager.openNavigator(player, 0);
                case "lobbies" -> guiManager.openLobbySelector(player);
                default -> sendUsage(player);
            }
            return true;
        }
        sendUsage(player);
        return true;
    }

    private void sendUsage(Player player) {
        LobbyText.tell(player, config,
                "Use /lobbyaction server <serverName> or /lobbyaction gui <rewards|friends|navigator|lobbies>.");
    }
}
