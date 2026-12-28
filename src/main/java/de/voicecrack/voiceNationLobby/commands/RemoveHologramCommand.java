package de.voicecrack.voiceNationLobby.commands;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.managers.HologramManager;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;

public final class RemoveHologramCommand implements CommandExecutor, TabCompleter {
    private final JavaPlugin plugin;
    private final LobbyConfig config;
    private final HologramManager manager;

    public RemoveHologramCommand(JavaPlugin plugin, LobbyConfig config, HologramManager manager) {
        this.plugin = plugin;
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
        if (args.length > 1) {
            LobbyText.tell(player, config, "Usage: /removehologram [id|nearest].");
            return true;
        }
        try {
            if (!manager.remove(player, args.length == 0 ? "nearest" : args[0])) {
                LobbyText.tell(player, config, "No matching hologram was found.");
                return true;
            }
        } catch (IllegalStateException exception) {
            plugin.getLogger().log(Level.SEVERE, "Could not persist removal of a hologram.", exception);
            LobbyText.tell(player, config, "The hologram could not be removed.");
            return true;
        }
        LobbyText.tell(player, config, "Hologram removed.");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("voicenation.lobby.build") || args.length != 1) return List.of();
        List<String> ids = new ArrayList<>(manager.list().stream()
                .map(HologramManager.HologramInfo::id).toList());
        ids.add("nearest");
        String prefix = args[0].toLowerCase(Locale.ROOT);
        return ids.stream().filter(id -> id.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
