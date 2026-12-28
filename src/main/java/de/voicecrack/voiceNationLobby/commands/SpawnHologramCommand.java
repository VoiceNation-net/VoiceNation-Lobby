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
import java.util.Map;
import java.util.logging.Level;

public final class SpawnHologramCommand implements CommandExecutor, TabCompleter {
    private final JavaPlugin plugin;
    private final LobbyConfig config;
    private final HologramManager manager;

    public SpawnHologramCommand(JavaPlugin plugin, LobbyConfig config, HologramManager manager) {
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
        if (args.length == 2 && args[0].equalsIgnoreCase("teleport")) {
            if (!manager.teleport(player, args[1])) LobbyText.tell(player, config, "Hologram not found.");
            else LobbyText.tell(player, config, "Teleported to the hologram.");
            return true;
        }
        if (args.length < 2) {
            LobbyText.tell(player, config,
                    "Usage: /spawnhologram <leaderboard <playtime|gamemode>|text <MiniMessage text>>.");
            return true;
        }
        try {
            HologramManager.HologramInfo hologram;
            if (args[0].equalsIgnoreCase("text")) {
                String text = String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length))
                        .replace("\\n", "\n");
                hologram = manager.createText(player, text);
            } else if (args[0].equalsIgnoreCase("leaderboard") && args.length == 2) {
                hologram = manager.createLeaderboard(player, args[1]);
            } else {
                LobbyText.tell(player, config,
                        "Usage: /spawnhologram leaderboard <playtime|gamemode> or /spawnhologram text <text>.");
                return true;
            }
            LobbyText.tell(player, config, "Hologram created with ID " + hologram.id() + ".");
        } catch (IllegalArgumentException exception) {
            LobbyText.tell(player, config, "The hologram text or leaderboard type is invalid.");
        } catch (IllegalStateException exception) {
            plugin.getLogger().log(Level.SEVERE, "Could not persist a newly-created hologram.", exception);
            LobbyText.tell(player, config, "The hologram could not be saved.");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("voicenation.lobby.build")) return List.of();
        if (args.length == 1) return matching(List.of("leaderboard", "text", "teleport"), args[0]);
        if (args.length == 2 && args[0].equalsIgnoreCase("teleport")) {
            return matching(manager.list().stream().map(HologramManager.HologramInfo::id).toList(), args[1]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("leaderboard")) {
            List<String> names = new ArrayList<>();
            names.add("playtime");
            for (Map<?, ?> mode : config.gameModes()) {
                for (String key : List.of("gamemode", "name", "id")) {
                    Object value = mode.get(key);
                    if (value != null) names.add(value.toString());
                }
            }
            return matching(names.stream().distinct().toList(), args[1]);
        }
        return List.of();
    }

    private List<String> matching(List<String> values, String prefix) {
        return values.stream().filter(value -> value.toLowerCase(Locale.ROOT)
                .startsWith(prefix.toLowerCase(Locale.ROOT))).toList();
    }
}
