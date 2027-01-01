package de.voicecrack.voiceNationLobby.config;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Map;

public final class LobbyConfig {
    public static final String PREFIX =
            "<gradient:#E03CE0:#FF55FF><bold>VoiceNation</bold></gradient> <dark_gray>┃ <gray>";

    private final JavaPlugin plugin;
    private volatile List<LampColumn> lampColumns;

    public LobbyConfig(JavaPlugin plugin) {
        this.plugin = plugin;
        plugin.getConfig().addDefault("spawn.world", "world");
        plugin.getConfig().addDefault("spawn.x", 0.5);
        plugin.getConfig().addDefault("spawn.y", 80.0);
        plugin.getConfig().addDefault("spawn.z", 0.5);
        plugin.getConfig().addDefault("spawn.yaw", 0.0);
        plugin.getConfig().addDefault("spawn.pitch", 0.0);
        plugin.getConfig().addDefault("spawn.void-y", 0.0);
        plugin.getConfig().addDefault("jump-pads.max-height-offset", 0.25);
        plugin.getConfig().addDefault("lobby-world",
                plugin.getConfig().getString("spawn.world", "world"));
        plugin.getConfig().addDefault("lobby-worlds", List.of());
        plugin.getConfig().addDefault("lamps.enabled", true);
        plugin.getConfig().options().copyDefaults(true);
        plugin.saveConfig();
        lampColumns = loadLampColumns();
    }

    public void reload() {
        lampColumns = loadLampColumns();
    }

    public Location spawnLocation() {
        World world = Bukkit.getWorld(plugin.getConfig().getString("spawn.world", "world"));
        if (world == null) world = Bukkit.getWorlds().get(0);
        return new Location(world, plugin.getConfig().getDouble("spawn.x", 0.5),
                plugin.getConfig().getDouble("spawn.y", 80.0), plugin.getConfig().getDouble("spawn.z", 0.5),
                (float) plugin.getConfig().getDouble("spawn.yaw", 0.0),
                (float) plugin.getConfig().getDouble("spawn.pitch", 0.0));
    }

    public boolean isLobby(World world) {
        if (world == null) return false;
        if (!Bukkit.getWorlds().isEmpty() && world.equals(Bukkit.getWorlds().get(0))) return true;
        if (world.equals(spawnLocation().getWorld())) return true;
        if (world.getName().equals(plugin.getConfig().getString("lobby-world", "world"))) return true;
        return plugin.getConfig().getStringList("lobby-worlds").contains(world.getName());
    }

    public void warnIfLobbyWorldDiffersFromMainWorld() {
        if (Bukkit.getWorlds().isEmpty()) return;
        String configuredWorld = plugin.getConfig().getString("lobby-world", "world");
        String mainWorld = Bukkit.getWorlds().get(0).getName();
        if (!mainWorld.equals(configuredWorld)) {
            plugin.getLogger().warning("Configured lobby-world '" + configuredWorld
                    + "' differs from the loaded main world '" + mainWorld
                    + "'. Lobby protection also covers the main world; add other lobby worlds to lobby-worlds.");
        }
    }

    public String currentLobby() {
        return plugin.getConfig().getString("servers.current-lobby", "lobby");
    }

    public String serverName() {
        return plugin.getConfig().getString("server-name", "lobby").toLowerCase(java.util.Locale.ROOT);
    }

    public List<String> lobbyServers() {
        return plugin.getConfig().getStringList("servers.lobbies");
    }

    public List<Map<?, ?>> gameModes() {
        return plugin.getConfig().getMapList("game-modes");
    }

    public DatabaseSettings databaseSettings() {
        String username = System.getenv().getOrDefault("VN_DB_USERNAME",
                plugin.getConfig().getString("database.username"));
        String password = System.getenv().getOrDefault("VN_DB_PASSWORD",
                plugin.getConfig().getString("database.password"));
        return new DatabaseSettings(plugin.getConfig().getString("database.host"),
                plugin.getConfig().getInt("database.port"), plugin.getConfig().getString("database.schema"),
                username, password, plugin.getConfig().getInt("database.pool-size", 10),
                plugin.getConfig().getLong("database.connection-timeout-ms", 10000));
    }

    public Material jumpPadMaterial() {
        try {
            return Material.valueOf(plugin.getConfig()
                    .getString("jump-pad.material", "LIGHT_WEIGHTED_PRESSURE_PLATE"));
        } catch (IllegalArgumentException exception) {
            return Material.LIGHT_WEIGHTED_PRESSURE_PLATE;
        }
    }

    public boolean isJumpPad(Block block) {
        return block != null && block.getType() == jumpPadMaterial();
    }

    public double jumpPadForwardPower() {
        return plugin.getConfig().getDouble("jump-pad.forward-power", 1.15);
    }

    public double jumpPadUpPower() {
        return plugin.getConfig().getDouble("jump-pad.up-power", 0.85);
    }

    public long jumpPadCooldownMillis() {
        return plugin.getConfig().getLong("jump-pad.cooldown-ms", 800);
    }

    public double jumpPadMaxHeightOffset() {
        return plugin.getConfig().getDouble("jump-pads.max-height-offset", 0.25);
    }

    public double voidY() {
        return plugin.getConfig().getDouble("spawn.void-y", 0.0);
    }

    public boolean lampsEnabled() {
        return plugin.getConfig().getBoolean("lamps.enabled", true);
    }

    public long lampStepTicks() {
        return Math.max(1, plugin.getConfig().getLong("lamps.step-ticks", 4));
    }

    public List<LampColumn> lampColumns() {
        return lampColumns;
    }

    private List<LampColumn> loadLampColumns() {
        List<LampColumn> columns = new java.util.ArrayList<>();
        for (Map<?, ?> value : plugin.getConfig().getMapList("lamps.columns")) {
            try {
                Map<?, ?> start = (Map<?, ?>) value.get("start");
                Map<?, ?> end = (Map<?, ?>) value.get("end");
                Object worldValue = value.get("world");
                String world = worldValue == null ? "world" : worldValue.toString();
                int startX = coordinate(start, "x");
                int startY = coordinate(start, "y");
                int startZ = coordinate(start, "z");
                int endX = coordinate(end, "x");
                int endY = coordinate(end, "y");
                int endZ = coordinate(end, "z");
                columns.add(new LampColumn(world, startX, startY, startZ, endX, endY, endZ));
            } catch (RuntimeException exception) {
                plugin.getLogger().warning("Invalid lamp column configuration: " + value);
            }
        }
        return List.copyOf(columns);
    }

    private int coordinate(Map<?, ?> coordinates, String axis) {
        if (coordinates == null || !(coordinates.get(axis) instanceof Number value)) {
            throw new IllegalArgumentException("Missing lamp coordinate: " + axis);
        }
        return value.intValue();
    }

    public List<String> rewardCommands() {
        return plugin.getConfig().getStringList("rewards.commands");
    }

    public String prefix() {
        return PREFIX;
    }

    public record DatabaseSettings(String host, int port, String schema, String username, String password,
                                   int poolSize, long connectionTimeoutMillis) {
    }

    public record LampColumn(String world, int startX, int startY, int startZ,
                             int endX, int endY, int endZ) {
    }
}
