package de.voicecrack.voiceNationLobby.commands;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.database.DatabaseManager;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

public final class UuidCommand implements TabExecutor {
    private final JavaPlugin plugin;
    private final LobbyConfig config;
    private final DatabaseManager database;

    public UuidCommand(JavaPlugin plugin, LobbyConfig config, DatabaseManager database) {
        this.plugin = plugin;
        this.config = config;
        this.database = database;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("voicenation.command.uuid")) {
            LobbyText.tell(sender, config, "You do not have permission to use this command.");
            return true;
        }
        if (args.length != 1) {
            LobbyText.tell(sender, config, "Usage: /uuid <player>");
            return true;
        }
        Player online = Bukkit.getPlayerExact(args[0]);
        if (online != null) {
            sendUuid(sender, online.getName(), online.getUniqueId());
            return true;
        }
        database.findPlayer(args[0]).thenAccept(found -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (found == null) LobbyText.tell(sender, config, "No cached UUID was found for "
                    + LobbyText.escape(args[0]) + ".");
            else sendUuid(sender, found.getValue(), found.getKey());
        })).exceptionally(error -> {
            plugin.getLogger().log(Level.WARNING, "Could not find cached player " + args[0], error);
            Bukkit.getScheduler().runTask(plugin, () -> LobbyText.tell(sender, config, "The player lookup failed."));
            return null;
        });
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) return Collections.emptyList();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        Set<String> names = new HashSet<>(database.knownNames().values());
        for (Player online : Bukkit.getOnlinePlayers()) names.add(online.getName());
        return names.stream().filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).sorted().toList();
    }

    private void sendUuid(CommandSender sender, String name, UUID uuid) {
        String value = uuid.toString();
        sender.sendMessage(MiniMessage.miniMessage().deserialize(config.prefix()
                        + "<white>" + LobbyText.escape(name) + "'s UUID: <#FF55FF>" + value)
                .clickEvent(ClickEvent.copyToClipboard(value)));
    }
}
