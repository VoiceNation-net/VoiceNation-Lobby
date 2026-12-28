package de.voicecrack.voiceNationLobby.managers;

import de.voicecrack.voiceNationLobby.database.DatabaseManager;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;

public final class HologramManager implements Listener {
    private final JavaPlugin plugin;
    private final DatabaseManager database;
    private final File file;
    private final NamespacedKey hologramIdKey;
    private final Map<String, HologramRecord> holograms = new HashMap<>();
    private final Set<String> refreshInProgress = ConcurrentHashMap.newKeySet();
    private final BukkitTask refreshTask;

    public HologramManager(JavaPlugin plugin, DatabaseManager database) {
        this.plugin = plugin;
        this.database = database;
        this.file = new File(plugin.getDataFolder(), "holograms.yml");
        this.hologramIdKey = new NamespacedKey(plugin, "lobby_hologram_id");
        load();
        spawnAvailable();
        refreshTask = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshLeaderboards, 600L, 600L);
    }

    public HologramInfo createText(org.bukkit.entity.Player creator, String text) {
        LobbyText.cleanMiniMessage(text);
        Location location = creator.getLocation().clone().add(0, 2.3, 0);
        return create(location, "text", text);
    }

    public HologramInfo createLeaderboard(org.bukkit.entity.Player creator, String category) {
        if (category == null || category.isBlank() || category.length() > 32) {
            throw new IllegalArgumentException("Leaderboard gamemode must contain 1 to 32 characters.");
        }
        Location location = creator.getLocation().clone().add(0, 2.3, 0);
        HologramInfo info = create(location, "leaderboard", category);
        refresh(info.id());
        return info;
    }

    public boolean remove(org.bukkit.entity.Player player, String idOrNearest) {
        HologramRecord record = resolve(player, idOrNearest);
        if (record == null) return false;
        holograms.remove(record.id());
        try {
            save();
        } catch (IllegalStateException exception) {
            holograms.put(record.id(), record);
            throw exception;
        }
        removeEntities(record);
        return true;
    }

    public List<HologramInfo> list() {
        return holograms.values().stream().map(HologramRecord::info).toList();
    }

    public boolean teleport(org.bukkit.entity.Player player, String id) {
        HologramRecord record = find(id);
        if (record == null) return false;
        World world = Bukkit.getWorld(record.world());
        return world != null && player.teleport(record.location(world));
    }

    public void shutdown() {
        if (refreshTask != null) refreshTask.cancel();
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        for (HologramRecord record : holograms.values()) {
            if (record.world().equals(event.getWorld().getName())) spawn(record, null);
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        for (HologramRecord record : holograms.values()) {
            if (inChunk(record, event.getChunk().getWorld(), event.getChunk().getX(), event.getChunk().getZ())) {
                spawn(record, event.getChunk());
            }
        }
    }

    private HologramInfo create(Location location, String type, String value) {
        String id = UUID.randomUUID().toString();
        HologramRecord record = new HologramRecord(id, location.getWorld().getName(), location.getX(),
                location.getY(), location.getZ(), location.getYaw(), location.getPitch(), type, value, null);
        holograms.put(id, record);
        save();
        spawn(record, location.getWorld().getChunkAt(location));
        return record.info();
    }

    private void refreshLeaderboards() {
        for (HologramRecord record : holograms.values()) {
            if (record.type().equals("leaderboard")) refresh(record.id());
        }
    }

    private void refresh(String id) {
        HologramRecord record = holograms.get(id);
        if (record == null || !record.type().equals("leaderboard") || !refreshInProgress.add(id)) return;
        var result = record.value().equalsIgnoreCase("playtime")
                ? database.playtimeLeaderboard() : database.statsLeaderboard(record.value());
        result.whenComplete((entries, failure) -> {
            refreshInProgress.remove(id);
            if (failure != null) {
                plugin.getLogger().log(Level.WARNING, "Could not refresh leaderboard hologram " + id + ".",
                        unwrap(failure));
                return;
            }
            if (!plugin.isEnabled()) return;
            try {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    HologramRecord current = holograms.get(id);
                    if (current == null) return;
                    TextDisplay display = findDisplay(current);
                    if (display != null) display.text(leaderboardText(current.value(), entries));
                });
            } catch (IllegalStateException exception) {
                plugin.getLogger().log(Level.FINE, "Ignored leaderboard update during plugin shutdown.", exception);
            }
        });
    }

    private RuntimeException unwrap(Throwable failure) {
        if (failure instanceof CompletionException completion && completion.getCause() != null) {
            return new RuntimeException(completion.getCause());
        }
        return failure instanceof RuntimeException runtime ? runtime : new RuntimeException(failure);
    }

    private net.kyori.adventure.text.Component leaderboardText(
            String category, List<DatabaseManager.LeaderboardEntry> entries) {
        String title = category.equalsIgnoreCase("playtime") ? "Top Playtime" : "Top " + category;
        StringBuilder text = new StringBuilder("<gradient:#E03CE0:#FF55FF>")
                .append(LobbyText.escape(title)).append("</gradient>");
        for (int i = 0; i < 10; i++) {
            text.append('\n').append("<#E03CE0>").append(i + 1).append(".</#E03CE0> ");
            if (i >= entries.size()) {
                text.append("<gray>---</gray>");
                continue;
            }
            DatabaseManager.LeaderboardEntry entry = entries.get(i);
            text.append("<#FF55FF>").append(LobbyText.escape(entry.username())).append("</#FF55FF> ")
                    .append("<gray>- <white>");
            if (category.equalsIgnoreCase("playtime")) {
                long seconds = Math.max(0, entry.score());
                text.append(seconds / 3600).append("h ").append(seconds % 3600 / 60).append("m");
            } else {
                text.append(Math.max(0, entry.score()));
            }
        }
        return LobbyText.cleanMiniMessage(text.toString());
    }

    private void spawnAvailable() {
        for (HologramRecord record : holograms.values()) {
            if (Bukkit.getWorld(record.world()) != null) spawn(record, null);
        }
    }

    private void spawn(HologramRecord original, org.bukkit.Chunk suppliedChunk) {
        World world = Bukkit.getWorld(original.world());
        if (world == null) return;
        org.bukkit.Chunk chunk = suppliedChunk == null
                ? world.getChunkAt(original.location(world)) : suppliedChunk;
        Entity existing = findTagged(chunk, original.id());
        if (existing instanceof TextDisplay display) {
            holograms.put(original.id(), original.withEntity(display.getUniqueId()));
            display.text(initialText(original));
            if (original.type().equals("leaderboard")) refresh(original.id());
            return;
        }
        TextDisplay display = world.spawn(original.location(world), TextDisplay.class, spawned -> {
            spawned.setBillboard(Display.Billboard.CENTER);
            spawned.setBackgroundColor(Color.fromARGB(128, 12, 12, 16));
            spawned.setLineWidth(320);
            spawned.setPersistent(true);
            spawned.getPersistentDataContainer().set(hologramIdKey, PersistentDataType.STRING, original.id());
            spawned.text(initialText(original));
        });
        HologramRecord updated = original.withEntity(display.getUniqueId());
        holograms.put(updated.id(), updated);
        save();
        if (updated.type().equals("leaderboard")) refresh(updated.id());
    }

    private net.kyori.adventure.text.Component initialText(HologramRecord record) {
        if (record.type().equals("text")) return LobbyText.cleanMiniMessage(record.value());
        return leaderboardText(record.value(), List.of());
    }

    private Entity findTagged(org.bukkit.Chunk chunk, String id) {
        for (Entity entity : chunk.getEntities()) {
            if (id.equals(entity.getPersistentDataContainer().get(hologramIdKey, PersistentDataType.STRING))) {
                return entity;
            }
        }
        return null;
    }

    private TextDisplay findDisplay(HologramRecord record) {
        if (record.entityId() != null && Bukkit.getEntity(record.entityId()) instanceof TextDisplay display) {
            return display;
        }
        World world = Bukkit.getWorld(record.world());
        if (world == null) return null;
        Entity entity = findTagged(world.getChunkAt(record.location(world)), record.id());
        return entity instanceof TextDisplay display ? display : null;
    }

    private HologramRecord resolve(org.bukkit.entity.Player player, String idOrNearest) {
        if (idOrNearest != null && !idOrNearest.equalsIgnoreCase("nearest")) return find(idOrNearest);
        HologramRecord nearest = null;
        double closest = Double.MAX_VALUE;
        for (HologramRecord record : holograms.values()) {
            if (!record.world().equals(player.getWorld().getName())) continue;
            double distance = player.getLocation().distanceSquared(record.location(player.getWorld()));
            if (distance < closest) {
                closest = distance;
                nearest = record;
            }
        }
        return nearest;
    }

    private HologramRecord find(String id) {
        if (id == null) return null;
        HologramRecord exact = holograms.get(id);
        if (exact != null) return exact;
        return holograms.values().stream().filter(entry -> entry.id().startsWith(id)).findFirst().orElse(null);
    }

    private void removeEntities(HologramRecord record) {
        if (record.entityId() != null) {
            Entity existing = Bukkit.getEntity(record.entityId());
            if (existing != null) existing.remove();
        }
        World world = Bukkit.getWorld(record.world());
        if (world == null) return;
        org.bukkit.Chunk chunk = world.getChunkAt(record.location(world));
        for (Entity entity : chunk.getEntities()) {
            if (record.id().equals(entity.getPersistentDataContainer().get(hologramIdKey, PersistentDataType.STRING))) {
                entity.remove();
            }
        }
    }

    private boolean inChunk(HologramRecord record, World world, int chunkX, int chunkZ) {
        return record.world().equals(world.getName())
                && ((int) Math.floor(record.x()) >> 4) == chunkX
                && ((int) Math.floor(record.z()) >> 4) == chunkZ;
    }

    private void load() {
        if (!file.exists()) {
            try {
                if (!file.getParentFile().exists() && !file.getParentFile().mkdirs()) {
                    throw new IOException("Could not create plugin data directory.");
                }
                if (!file.createNewFile()) throw new IOException("Could not create hologram data file.");
            } catch (IOException exception) {
                throw new IllegalStateException("Could not create " + file.getName(), exception);
            }
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        for (String id : yaml.getKeys(false)) {
            try {
                String path = id + ".";
                String type = yaml.getString(path + "type");
                String value = yaml.getString(path + "value");
                String world = yaml.getString(path + "world");
                if (!"text".equals(type) && !"leaderboard".equals(type)) {
                    throw new IllegalArgumentException("Invalid hologram type.");
                }
                if (world == null || value == null || value.isBlank()) {
                    throw new IllegalArgumentException("Hologram is missing a world or value.");
                }
                holograms.put(id, new HologramRecord(id, world,
                        yaml.getDouble(path + "x"), yaml.getDouble(path + "y"), yaml.getDouble(path + "z"),
                        (float) yaml.getDouble(path + "yaw"), (float) yaml.getDouble(path + "pitch"),
                        type, value, uuidOrNull(yaml.getString(path + "entity"))));
            } catch (RuntimeException exception) {
                plugin.getLogger().log(Level.WARNING, "Ignoring invalid hologram entry " + id + ".", exception);
            }
        }
    }

    private UUID uuidOrNull(String value) {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (HologramRecord record : holograms.values()) {
            String path = record.id() + ".";
            yaml.set(path + "world", record.world());
            yaml.set(path + "x", record.x());
            yaml.set(path + "y", record.y());
            yaml.set(path + "z", record.z());
            yaml.set(path + "yaw", record.yaw());
            yaml.set(path + "pitch", record.pitch());
            yaml.set(path + "type", record.type());
            yaml.set(path + "value", record.value());
            yaml.set(path + "entity", record.entityId() == null ? null : record.entityId().toString());
        }
        try {
            yaml.save(file);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not save hologram data.", exception);
        }
    }

    private record HologramRecord(String id, String world, double x, double y, double z, float yaw, float pitch,
                                  String type, String value, UUID entityId) {
        private HologramInfo info() {
            return new HologramInfo(id, type, value, world, x, y, z);
        }

        private Location location(World world) {
            return new Location(world, x, y, z, yaw, pitch);
        }

        private HologramRecord withEntity(UUID entity) {
            return new HologramRecord(id, world, x, y, z, yaw, pitch, type, value, entity);
        }
    }

    public record HologramInfo(String id, String type, String value, String world,
                               double x, double y, double z) {
    }
}
