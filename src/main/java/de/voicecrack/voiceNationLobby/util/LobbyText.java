package de.voicecrack.voiceNationLobby.util;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;

public final class LobbyText {
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

    private LobbyText() {
    }

    public static Component cleanMiniMessage(String input) {
        return MINI_MESSAGE.deserialize(input)
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public static void tell(CommandSender sender, LobbyConfig config, String message) {
        sender.sendMessage(MINI_MESSAGE.deserialize(config.prefix() + message));
    }

    public static String escape(String input) {
        return input.replace("<", "\\<").replace(">", "\\>");
    }

    public static String formatDuration(long millis) {
        long seconds = Math.max(0, millis / 1000);
        long hours = seconds / 3600;
        long minutes = seconds % 3600 / 60;
        return hours + "h " + minutes + "m";
    }
}
