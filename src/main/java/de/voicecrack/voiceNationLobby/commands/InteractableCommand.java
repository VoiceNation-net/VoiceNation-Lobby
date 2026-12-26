package de.voicecrack.voiceNationLobby.commands;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Marker;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class InteractableCommand implements CommandExecutor, TabCompleter {
    private static final String PERMISSION = "voicenation.lobby.build";
    private static final String SCOREBOARD_TAG = "interactable";
    private final LobbyConfig config;

    public InteractableCommand(LobbyConfig config) {
        this.config = config;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            LobbyText.tell(sender, config, "You do not have permission to use this command.");
            return true;
        }
        if (!(sender instanceof Player player)) {
            LobbyText.tell(sender, config, "Only players can use this command.");
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("remove")) {
            removeNearbyMarkers(player);
            return true;
        }
        if (args.length != 3) {
            LobbyText.tell(player, config, "Usage: /interactable <x> <y> <z> or /interactable remove");
            return true;
        }

        try {
            Location playerLocation = player.getLocation();
            double x = coordinate(args[0], playerLocation.getX());
            double y = coordinate(args[1], playerLocation.getY());
            double z = coordinate(args[2], playerLocation.getZ());
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new NumberFormatException();
            }
            if (isInteger(args[0]) && isInteger(args[1]) && isInteger(args[2])) {
                x += 0.5;
                z += 0.5;
            }
            Location location = new Location(player.getWorld(), x, y, z);
            Marker marker = (Marker) player.getWorld().spawnEntity(location, EntityType.MARKER);
            if (!marker.addScoreboardTag(SCOREBOARD_TAG)) {
                marker.remove();
                LobbyText.tell(player, config, "The interactable marker could not be created.");
                return true;
            }
            LobbyText.tell(player, config, "Created an interactable marker at <white>"
                    + format(location.getX()) + ", " + format(location.getY()) + ", " + format(location.getZ())
                    + "</white>.");
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
        } catch (NumberFormatException exception) {
            LobbyText.tell(player, config, "Coordinates must be valid finite numbers or use ~ for your position.");
        } catch (IllegalArgumentException exception) {
            LobbyText.tell(player, config, "The interactable marker could not be created at those coordinates.");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!(sender instanceof Player player) || !sender.hasPermission(PERMISSION) || args.length == 0) {
            return List.of();
        }
        if (args.length == 1) {
            List<String> suggestions = new ArrayList<>();
            suggestions.add("~");
            suggestions.add(Integer.toString(targetBlock(player, 0)));
            suggestions.add("remove");
            return matching(suggestions, args[0]);
        }
        if (args.length <= 3) {
            return matching(List.of("~", Integer.toString(targetBlock(player, args.length - 1))), args[args.length - 1]);
        }
        return List.of();
    }

    private void removeNearbyMarkers(Player player) {
        Location playerLocation = player.getLocation();
        int removed = 0;
        for (Entity entity : player.getNearbyEntities(2.0, 2.0, 2.0)) {
            if (entity.getType() == EntityType.MARKER && entity.getScoreboardTags().contains(SCOREBOARD_TAG)
                    && entity.getLocation().distanceSquared(playerLocation) <= 4.0) {
                entity.remove();
                removed++;
            }
        }
        LobbyText.tell(player, config, "Removed <white>" + removed + "</white> interactable marker"
                + (removed == 1 ? "" : "s") + " nearby.");
        if (removed > 0) {
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
        }
    }

    private static double coordinate(String input, double origin) {
        if (input.startsWith("~")) {
            String offset = input.substring(1);
            return offset.isEmpty() ? origin : origin + Double.parseDouble(offset);
        }
        return Double.parseDouble(input);
    }

    private static boolean isInteger(String input) {
        try {
            Integer.parseInt(input);
            return true;
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    private static int targetBlock(Player player, int axis) {
        Block target = player.getTargetBlockExact(100);
        Location location = target == null ? player.getLocation() : target.getLocation();
        return switch (axis) {
            case 0 -> location.getBlockX();
            case 1 -> location.getBlockY();
            default -> location.getBlockZ();
        };
    }

    private static List<String> matching(List<String> values, String prefix) {
        String normalizedPrefix = prefix.toLowerCase(Locale.ROOT);
        return values.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(normalizedPrefix)).toList();
    }

    private static String format(double coordinate) {
        return String.format(Locale.ROOT, "%.2f", coordinate);
    }
}
