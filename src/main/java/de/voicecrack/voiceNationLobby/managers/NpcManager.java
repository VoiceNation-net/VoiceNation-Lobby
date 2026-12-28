package de.voicecrack.voiceNationLobby.managers;

import de.voicecrack.voiceNationLobby.util.LobbyText;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.Color;
import org.bukkit.entity.Display;
import org.bukkit.Material;
import org.bukkit.inventory.EntityEquipment;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class NpcManager implements Listener {
    private static final String NPC_TAG = "voicenation_npc";
    private static final long CLICK_COOLDOWN_MILLIS = 500L;
    private final JavaPlugin plugin;
    private final GuiManager guiManager;
    private final CoreMessagingBridge messaging;
    private final File file;
    private final NamespacedKey npcIdKey;
    private final NamespacedKey hologramIdKey;
    private final Map<String, NpcRecord> npcs = new HashMap<>();
    private final Map<UUID, Long> lastClicks = new ConcurrentHashMap<>();
    private final BukkitTask countRefreshTask;

    public NpcManager(JavaPlugin plugin, GuiManager guiManager, CoreMessagingBridge messaging) {
        this.plugin = plugin;
        this.guiManager = guiManager;
        this.messaging = messaging;
        this.file = new File(plugin.getDataFolder(), "npcs.yml");
        this.npcIdKey = new NamespacedKey(plugin, "lobby_npc_id");
        this.hologramIdKey = new NamespacedKey(plugin, "lobby_npc_hologram_id");
        load();
        spawnAvailable();
        countRefreshTask = Bukkit.getScheduler().runTaskTimer(plugin, this::requestServerCounts, 20L, 600L);
    }

    public NpcInfo create(Player creator, String action, String value) {
        if (action == null || !Set.of("server", "gui", "command").contains(action)
                || value == null || value.isBlank()) {
            throw new IllegalArgumentException("Unsupported NPC action.");
        }
        Location location = creator.getLocation().clone();
        String id = UUID.randomUUID().toString();
        NpcRecord record = new NpcRecord(id, location.getWorld().getName(), location.getX(), location.getY(),
                location.getZ(), location.getYaw(), location.getPitch(), action, value, creator.getName(), null, null);
        npcs.put(id, record);
        save();
        spawn(record, location.getWorld().getChunkAt(location));
        refreshServerDisplays();
        return record.info();
    }

    public boolean remove(Player player, String idOrNearest) {
        NpcRecord record = resolve(player, idOrNearest);
        if (record == null) return false;
        npcs.remove(record.id());
        try {
            save();
        } catch (IllegalStateException exception) {
            npcs.put(record.id(), record);
            throw exception;
        }
        removeEntities(record);
        return true;
    }

    public List<NpcInfo> list() {
        return npcs.values().stream().map(NpcRecord::info).toList();
    }

    public boolean teleport(Player player, String id) {
        NpcRecord record = find(id);
        if (record == null) return false;
        World world = Bukkit.getWorld(record.world());
        if (world == null) return false;
        Location target = record.location(world);
        return player.teleport(target);
    }

    public void refreshServerDisplays() {
        for (NpcRecord record : npcs.values()) {
            if (!record.action().equals("server")) continue;
            TextDisplay display = findDisplay(record);
            if (display != null) display.text(serverText(record.value(), messaging.playerCount(record.value())));
        }
    }

    public void shutdown() {
        if (countRefreshTask != null) countRefreshTask.cancel();
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        for (NpcRecord record : npcs.values()) {
            if (record.world().equals(event.getWorld().getName())) spawn(record, null);
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        for (NpcRecord record : npcs.values()) {
            if (inChunk(record, event.getChunk().getWorld(), event.getChunk().getX(), event.getChunk().getZ())) {
                spawn(record, event.getChunk());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onRightClick(PlayerInteractEntityEvent event) {
        handleRightClick(event.getPlayer(), event.getRightClicked(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onRightClickAt(PlayerInteractAtEntityEvent event) {
        handleRightClick(event.getPlayer(), event.getRightClicked(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onLeftClick(PrePlayerAttackEntityEvent event) {
        NpcRecord record = recordFor(event.getAttacked());
        if (record == null) return;
        event.setCancelled(true);
        trigger(event.getPlayer(), record);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onNpcDamage(EntityDamageEvent event) {
        if (recordFor(event.getEntity()) != null) event.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastClicks.remove(event.getPlayer().getUniqueId());
    }

    private void handleRightClick(org.bukkit.entity.Player player, Entity entity,
                                  org.bukkit.event.player.PlayerInteractEntityEvent event) {
        NpcRecord record = recordFor(entity);
        if (record == null) return;
        event.setCancelled(true);
        trigger(player, record);
    }

    private void trigger(org.bukkit.entity.Player player, NpcRecord record) {
        long now = System.currentTimeMillis();
        Long lastClick = lastClicks.get(player.getUniqueId());
        if (lastClick != null && now - lastClick < CLICK_COOLDOWN_MILLIS) return;
        lastClicks.put(player.getUniqueId(), now);
        switch (record.action()) {
            case "server" -> messaging.connectWhenAvailable(player, record.value());
            case "gui" -> openGui(player, record.value());
            case "command" -> player.performCommand(record.value().startsWith("/")
                    ? record.value().substring(1) : record.value());
            default -> plugin.getLogger().warning("NPC " + record.id() + " has an unsupported action.");
        }
    }

    private void openGui(org.bukkit.entity.Player player, String gui) {
        switch (gui.toLowerCase(java.util.Locale.ROOT)) {
            case "rewards" -> guiManager.openRewards(player);
            case "friends" -> guiManager.openFriends(player, 0);
            case "navigator" -> guiManager.openNavigator(player, 0);
            case "lobbies" -> guiManager.openLobbySelector(player);
            default -> plugin.getLogger().warning("NPC GUI action is invalid: " + gui);
        }
    }

    private void requestServerCounts() {
        org.bukkit.entity.Player carrier = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        if (carrier == null) return;
        Set<String> servers = new HashSet<>();
        for (NpcRecord record : npcs.values()) {
            if (record.action().equals("server")) servers.add(record.value());
        }
        servers.forEach(server -> messaging.requestPlayerCount(carrier, server));
    }

    private void spawnAvailable() {
        for (NpcRecord record : npcs.values()) {
            World world = Bukkit.getWorld(record.world());
            if (world != null) spawn(record, null);
        }
    }

    private void spawn(NpcRecord original, org.bukkit.Chunk suppliedChunk) {
        World world = Bukkit.getWorld(original.world());
        if (world == null) return;
        org.bukkit.Chunk chunk = suppliedChunk;
        if (chunk == null) {
            Location location = original.location(world);
            chunk = world.getChunkAt(location);
        }
        Entity existingNpc = findTagged(chunk, npcIdKey, original.id());
        Entity existingDisplay = findTagged(chunk, hologramIdKey, original.id());
        if (existingNpc instanceof Villager villager && existingDisplay instanceof TextDisplay display) {
            npcs.put(original.id(), original.withEntities(villager.getUniqueId(), display.getUniqueId()));
            display.text(displayText(original));
            return;
        }
        Location location = original.location(world);
        Villager villager = existingNpc instanceof Villager found ? found
                : world.spawn(location, Villager.class, spawned -> {
                    spawned.addScoreboardTag(NPC_TAG);
                    spawned.setInvulnerable(true);
                    spawned.setGravity(false);
                    spawned.setSilent(true);
                    spawned.setAI(false);
                    spawned.setAware(false);
                    spawned.setPersistent(true);
                    spawned.getPersistentDataContainer().set(npcIdKey, PersistentDataType.STRING, original.id());
                    EntityEquipment equipment = spawned.getEquipment();
                    equipment.setHelmet(customHead(original.owner()));
                });
        TextDisplay display = existingDisplay instanceof TextDisplay found ? found
                : world.spawn(location.clone().add(0, 2.25, 0), TextDisplay.class, spawned -> {
                    spawned.setBillboard(Display.Billboard.CENTER);
                    spawned.setBackgroundColor(Color.fromARGB(128, 12, 12, 16));
                    spawned.setLineWidth(240);
                    spawned.setPersistent(true);
                    spawned.getPersistentDataContainer().set(hologramIdKey, PersistentDataType.STRING, original.id());
                });
        display.text(displayText(original));
        npcs.put(original.id(), original.withEntities(villager.getUniqueId(), display.getUniqueId()));
        save();
    }

    private ItemStack customHead(String owner) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        if (head.getItemMeta() instanceof SkullMeta meta) {
            OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(owner);
            meta.setOwningPlayer(offlinePlayer);
            head.setItemMeta(meta);
        }
        return head;
    }

    private Component displayText(NpcRecord record) {
        if (record.action().equals("server")) {
            return serverText(record.value(), messaging.playerCount(record.value()));
        }
        String label = record.action().equals("gui") ? record.value() : "Click to interact";
        return LobbyText.cleanMiniMessage("<gradient:#E03CE0:#FF55FF>" + LobbyText.escape(label)
                + "</gradient>");
    }

    private Component serverText(String server, int count) {
        String playerLine = count < 0 ? "<gray>Players: <white>Loading..."
                : "<gray>Players: <white>" + count;
        return LobbyText.cleanMiniMessage("<gradient:#E03CE0:#FF55FF>" + LobbyText.escape(server)
                + "</gradient>\n" + playerLine);
    }

    private Entity findTagged(org.bukkit.Chunk chunk, NamespacedKey key, String id) {
        for (Entity entity : chunk.getEntities()) {
            if (id.equals(entity.getPersistentDataContainer().get(key, PersistentDataType.STRING))) return entity;
        }
        return null;
    }

    private TextDisplay findDisplay(NpcRecord record) {
        if (record.displayId() != null && Bukkit.getEntity(record.displayId()) instanceof TextDisplay display) {
            return display;
        }
        World world = Bukkit.getWorld(record.world());
        if (world == null) return null;
        org.bukkit.Chunk chunk = world.getChunkAt(record.location(world));
        Entity entity = findTagged(chunk, hologramIdKey, record.id());
        return entity instanceof TextDisplay display ? display : null;
    }

    private NpcRecord resolve(org.bukkit.entity.Player player, String idOrNearest) {
        if (idOrNearest != null && !idOrNearest.equalsIgnoreCase("nearest")) return find(idOrNearest);
        NpcRecord nearest = null;
        double closest = Double.MAX_VALUE;
        for (NpcRecord record : npcs.values()) {
            if (!record.world().equals(player.getWorld().getName())) continue;
            double distance = player.getLocation().distanceSquared(record.location(player.getWorld()));
            if (distance < closest) {
                closest = distance;
                nearest = record;
            }
        }
        return nearest;
    }

    private NpcRecord find(String id) {
        if (id == null) return null;
        NpcRecord exact = npcs.get(id);
        if (exact != null) return exact;
        return npcs.values().stream().filter(npc -> npc.id().startsWith(id)).findFirst().orElse(null);
    }

    private NpcRecord recordFor(Entity entity) {
        String id = entity.getPersistentDataContainer().get(npcIdKey, PersistentDataType.STRING);
        return id == null ? null : npcs.get(id);
    }

    private void removeEntities(NpcRecord record) {
        removeEntity(record.entityId());
        removeEntity(record.displayId());
        World world = Bukkit.getWorld(record.world());
        if (world == null) return;
        org.bukkit.Chunk chunk = world.getChunkAt(record.location(world));
        for (Entity entity : chunk.getEntities()) {
            if (record.id().equals(entity.getPersistentDataContainer().get(npcIdKey, PersistentDataType.STRING))
                    || record.id().equals(entity.getPersistentDataContainer()
                    .get(hologramIdKey, PersistentDataType.STRING))) entity.remove();
        }
    }

    private void removeEntity(UUID id) {
        if (id == null) return;
        Entity entity = Bukkit.getEntity(id);
        if (entity != null) entity.remove();
    }

    private boolean inChunk(NpcRecord record, World world, int chunkX, int chunkZ) {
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
                if (!file.createNewFile()) throw new IOException("Could not create NPC data file.");
            } catch (IOException exception) {
                throw new IllegalStateException("Could not create " + file.getName(), exception);
            }
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        for (String id : yaml.getKeys(false)) {
            try {
                String path = id + ".";
                String world = yaml.getString(path + "world");
                String action = yaml.getString(path + "action");
                String value = yaml.getString(path + "value");
                if (world == null || value == null
                        || !Set.of("server", "gui", "command").contains(action)) {
                    throw new IllegalArgumentException("NPC is missing a valid world, action or value.");
                }
                npcs.put(id, new NpcRecord(id, world,
                        yaml.getDouble(path + "x"), yaml.getDouble(path + "y"), yaml.getDouble(path + "z"),
                        (float) yaml.getDouble(path + "yaw"), (float) yaml.getDouble(path + "pitch"),
                        action, value,
                        yaml.getString(path + "owner", "Steve"),
                        uuidOrNull(yaml.getString(path + "entity")),
                        uuidOrNull(yaml.getString(path + "display"))));
            } catch (RuntimeException exception) {
                plugin.getLogger().log(Level.WARNING, "Ignoring invalid NPC entry " + id + ".", exception);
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
        for (NpcRecord record : npcs.values()) {
            String path = record.id() + ".";
            yaml.set(path + "world", record.world());
            yaml.set(path + "x", record.x());
            yaml.set(path + "y", record.y());
            yaml.set(path + "z", record.z());
            yaml.set(path + "yaw", record.yaw());
            yaml.set(path + "pitch", record.pitch());
            yaml.set(path + "action", record.action());
            yaml.set(path + "value", record.value());
            yaml.set(path + "owner", record.owner());
            yaml.set(path + "entity", record.entityId() == null ? null : record.entityId().toString());
            yaml.set(path + "display", record.displayId() == null ? null : record.displayId().toString());
        }
        try {
            yaml.save(file);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not save NPC data.", exception);
        }
    }

    private record NpcRecord(String id, String world, double x, double y, double z, float yaw, float pitch,
                             String action, String value, String owner, UUID entityId, UUID displayId) {
        private NpcInfo info() {
            return new NpcInfo(id, action, value, world, x, y, z);
        }

        private Location location(World world) {
            return new Location(world, x, y, z, yaw, pitch);
        }

        private NpcRecord withEntities(UUID entity, UUID display) {
            return new NpcRecord(id, world, x, y, z, yaw, pitch, action, value, owner, entity, display);
        }
    }

    public record NpcInfo(String id, String action, String value, String world, double x, double y, double z) {
    }
}
