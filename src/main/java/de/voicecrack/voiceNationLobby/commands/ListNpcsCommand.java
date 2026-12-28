package de.voicecrack.voiceNationLobby.commands;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.managers.NpcManager;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;

public final class ListNpcsCommand implements CommandExecutor {
    private final LobbyConfig config;
    private final NpcManager manager;

    public ListNpcsCommand(LobbyConfig config, NpcManager manager) {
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
            LobbyText.tell(player, config, "No NPCs have been placed.");
            return true;
        }
        for (NpcManager.NpcInfo npc : manager.list()) {
            String subaction = LobbyText.escape(npc.value());
            String line = String.format(Locale.ROOT, "%s <gray>| %s %s <gray>| <white>%s %.2f %.2f %.2f",
                    npc.id(), npc.action(), LobbyText.escape(subaction), LobbyText.escape(npc.world()),
                    npc.x(), npc.y(), npc.z());
            player.sendMessage(LobbyText.cleanMiniMessage(config.prefix()).append(
                    LobbyText.cleanMiniMessage(line)
                            .clickEvent(ClickEvent.runCommand("/spawnnpc teleport " + npc.id()))));
        }
        return true;
    }
}
