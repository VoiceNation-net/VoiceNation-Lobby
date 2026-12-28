package de.voicecrack.voiceNationLobby.commands;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.managers.NpcManager;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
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

public final class SpawnNpcCommand implements CommandExecutor, TabCompleter {
    private static final String PERMISSION = "voicenation.lobby.build";
    private final JavaPlugin plugin;
    private final LobbyConfig config;
    private final NpcManager manager;

    public SpawnNpcCommand(JavaPlugin plugin, LobbyConfig config, NpcManager manager) {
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
        if (!player.hasPermission(PERMISSION)) {
            LobbyText.tell(player, config, "You do not have permission to do that.");
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("teleport")) {
            if (!manager.teleport(player, args[1])) LobbyText.tell(player, config, "NPC not found.");
            else LobbyText.tell(player, config, "Teleported to the NPC.");
            return true;
        }
        if (args.length < 2) {
            LobbyText.tell(player, config,
                    "Usage: /spawnnpc <server|gui|command> <value> (commands may contain spaces).");
            return true;
        }
        String action = args[0].toLowerCase(Locale.ROOT);
        String value = String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)).trim();
        if (value.isBlank()) {
            LobbyText.tell(player, config, "Enter a value for the NPC action.");
            return true;
        }
        if (action.equals("gui") && !List.of("rewards", "friends", "navigator", "lobbies")
                .contains(value.toLowerCase(Locale.ROOT))) {
            LobbyText.tell(player, config, "Choose rewards, friends, navigator, or lobbies.");
            return true;
        }
        try {
            NpcManager.NpcInfo npc = manager.create(player, action,
                    action.equals("gui") ? value.toLowerCase(Locale.ROOT) : value);
            LobbyText.tell(player, config, "NPC created with ID " + npc.id() + ".");
        } catch (IllegalArgumentException exception) {
            LobbyText.tell(player, config, "Usage: /spawnnpc <server|gui|command> <value>.");
        } catch (IllegalStateException exception) {
            plugin.getLogger().log(Level.SEVERE, "Could not persist a newly-created lobby NPC.", exception);
            LobbyText.tell(player, config, "The NPC could not be saved.");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission(PERMISSION)) return List.of();
        if (args.length == 1) return matching(List.of("server", "gui", "command", "teleport"), args[0]);
        if (args.length == 2 && args[0].equalsIgnoreCase("gui")) {
            return matching(List.of("rewards", "friends", "navigator", "lobbies"), args[1]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("teleport")) {
            return matching(manager.list().stream().map(NpcManager.NpcInfo::id).toList(), args[1]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("server")) {
            List<String> servers = new ArrayList<>(config.lobbyServers());
            for (Map<?, ?> row : config.gameModes()) {
                Object server = row.get("server");
                if (server != null) servers.add(server.toString());
            }
            servers.addAll(config.proxyCache());
            return matching(servers.stream().distinct().toList(), args[1]);
        }
        return List.of();
    }

    private List<String> matching(List<String> values, String prefix) {
        return values.stream().filter(value -> value.toLowerCase(Locale.ROOT)
                .startsWith(prefix.toLowerCase(Locale.ROOT))).toList();
    }
}
