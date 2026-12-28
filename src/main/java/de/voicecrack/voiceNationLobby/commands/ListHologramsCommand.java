package de.voicecrack.voiceNationLobby.commands;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.managers.HologramManager;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;

public final class ListHologramsCommand implements CommandExecutor {
    private final LobbyConfig config;
    private final HologramManager manager;

    public ListHologramsCommand(LobbyConfig config, HologramManager manager) {
        this.config = config;
        this.manager = manager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            LobbyText.tell(sender, config, "This command can only be used in game.");
            return true;
        }
        if (!player.hasPermission("voicenation.lobby.build")) {
            LobbyText.tell(player, config, "You do not have permission to do that.");
            return true;
        }
        if (manager.list().isEmpty()) {
            LobbyText.tell(player, config, "No holograms have been placed.");
            return true;
        }
        for (HologramManager.HologramInfo hologram : manager.list()) {
            String subaction = hologram.type().equals("text") ? "custom text" : hologram.value();
            String line = String.format(Locale.ROOT, "%s <gray>| %s %s <gray>| <white>%s %.2f %.2f %.2f",
                    hologram.id(), hologram.type(), LobbyText.escape(subaction),
                    LobbyText.escape(hologram.world()), hologram.x(), hologram.y(), hologram.z());
            player.sendMessage(LobbyText.cleanMiniMessage(config.prefix()).append(
                    LobbyText.cleanMiniMessage(line)
                            .clickEvent(ClickEvent.runCommand("/spawnhologram teleport " + hologram.id()))));
        }
        return true;
    }
}
