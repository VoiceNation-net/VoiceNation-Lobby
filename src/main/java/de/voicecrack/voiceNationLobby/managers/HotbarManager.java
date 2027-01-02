package de.voicecrack.voiceNationLobby.managers;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.database.DatabaseManager;
import de.voicecrack.voiceNationLobby.util.LobbyItems;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class HotbarManager {
    public enum Visibility {
        ALL,
        FRIENDS,
        NONE
    }

    private final JavaPlugin plugin;
    private final LobbyConfig config;
    private final DatabaseManager database;
    private final NamespacedKey hotbarActionKey;
    private final Map<UUID, Visibility> visibility = new ConcurrentHashMap<>();
    private final Set<UUID> changedVisibility = ConcurrentHashMap.newKeySet();

    public HotbarManager(JavaPlugin plugin, LobbyConfig config, DatabaseManager database) {
        this.plugin = plugin;
        this.config = config;
        this.database = database;
        this.hotbarActionKey = new NamespacedKey(plugin, "lobby_hotbar_action");
    }

    public void setHotbar(Player player) {
        player.getInventory().setItem(0, hotbarItem("navigator", "compass",
                "<gradient:#E03CE0:#FF55FF>Navigator</gradient>", List.of("<gray>Choose a game mode")));
        ItemStack friends = LobbyItems.playerHead(database, player, "<#FF55FF>Friends</#FF55FF>",
                List.of("<gray>View your friends and requests"));
        tagHotbarItem(friends, "friends");
        player.getInventory().setItem(1, friends);
        player.getInventory().setItem(4, hotbarItem("rewards", "ender_chest",
                "<#E03CE0>Daily Rewards</#E03CE0>", List.of("<gray>Claim your daily reward")));
        player.getInventory().setItem(7, visibilityItem(Visibility.ALL));
        player.getInventory().setItem(8, hotbarItem("selector", "nether_star",
                "<#FF55FF>Lobby Selector</#FF55FF>", List.of("<gray>Choose a lobby")));
    }

    public void initializePlayer(Player player) {
        visibility.put(player.getUniqueId(), Visibility.ALL);
        changedVisibility.remove(player.getUniqueId());
    }

    public void loadVisibility(Player player) {
        UUID uuid = player.getUniqueId();
        database.loadVisibility(uuid).thenAccept(value -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || changedVisibility.contains(uuid)) return;
            try {
                visibility.put(uuid, Visibility.valueOf(value.toUpperCase(java.util.Locale.ROOT)));
            } catch (IllegalArgumentException exception) {
                plugin.getLogger().warning("Invalid saved player visibility for " + uuid + ": " + value);
                visibility.put(uuid, Visibility.ALL);
            }
            player.getInventory().setItem(7, visibilityItem(visibility.get(uuid)));
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) applyVisibilityToOnlinePlayers();
            }, 5L);
        })).exceptionally(error -> {
            plugin.getLogger().log(Level.WARNING, "Could not load player visibility for " + player.getName(), error);
            return null;
        });
    }

    public void removePlayer(UUID uuid) {
        visibility.remove(uuid);
        changedVisibility.remove(uuid);
    }

    public String hotbarAction(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer()
                .get(hotbarActionKey, PersistentDataType.STRING);
    }

    public boolean isHotbarItem(ItemStack item) {
        return hotbarAction(item) != null;
    }

    public void cycleVisibility(Player player) {
        Visibility current = visibility.getOrDefault(player.getUniqueId(), Visibility.ALL);
        Visibility next = switch (current) {
            case ALL -> Visibility.FRIENDS;
            case FRIENDS -> Visibility.NONE;
            case NONE -> Visibility.ALL;
        };
        visibility.put(player.getUniqueId(), next);
        changedVisibility.add(player.getUniqueId());
        player.getInventory().setItem(7, visibilityItem(next));
        applyVisibilityToOnlinePlayers();
        database.saveVisibility(player.getUniqueId(), next.name()).exceptionally(error -> {
            plugin.getLogger().log(Level.WARNING, "Could not save player visibility for " + player.getName(), error);
            return null;
        });
        LobbyText.tell(player, config, "Player visibility: " + next.name().toLowerCase(java.util.Locale.ROOT) + ".");
    }

    public void applyVisibilityToOnlinePlayers() {
        for (Player online : Bukkit.getOnlinePlayers()) applyVisibility(online);
    }

    public void applyVisibility(Player viewer) {
        Visibility mode = visibility.getOrDefault(viewer.getUniqueId(), Visibility.ALL);
        if (mode == Visibility.ALL) {
            for (Player target : Bukkit.getOnlinePlayers()) viewer.showPlayer(plugin, target);
        } else if (mode == Visibility.NONE) {
            for (Player target : Bukkit.getOnlinePlayers()) {
                if (target == viewer || target.hasPermission("voicenation.lobby.vanish.bypass")) {
                    viewer.showPlayer(plugin, target);
                } else {
                    viewer.hidePlayer(plugin, target);
                }
            }
        } else {
            database.friends(viewer.getUniqueId()).thenAccept(friends -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (visibility.getOrDefault(viewer.getUniqueId(), Visibility.ALL) != mode) return;
                Set<UUID> visible = Set.copyOf(friends);
                for (Player target : Bukkit.getOnlinePlayers()) {
                    if (target == viewer || visible.contains(target.getUniqueId())
                            || target.hasPermission("voicenation.lobby.vanish.bypass")) {
                        viewer.showPlayer(plugin, target);
                    } else {
                        viewer.hidePlayer(plugin, target);
                    }
                }
            })).exceptionally(error -> {
                plugin.getLogger().log(Level.WARNING,
                        "Could not load friends for player visibility of " + viewer.getName(), error);
                return null;
            });
        }
    }

    private ItemStack visibilityItem(Visibility mode) {
        return switch (mode) {
            case ALL -> hotbarItem("visibility", "lime_dye",
                    "<gray>Players: <green>All", List.of("<gray>Click to change"));
            case FRIENDS -> hotbarItem("visibility", "orange_dye",
                    "<gray>Players: <gold>Friends Only", List.of("<gray>Click to change"));
            case NONE -> hotbarItem("visibility", "red_dye",
                    "<gray>Players: <red>None", List.of("<gray>Click to change"));
        };
    }

    private ItemStack hotbarItem(String action, String model, String name, List<String> lore) {
        ItemStack item = LobbyItems.item(Material.PAPER, name, lore);
        ItemMeta meta = item.getItemMeta();
        meta.setItemModel(NamespacedKey.minecraft(model));
        meta.getPersistentDataContainer().set(hotbarActionKey, PersistentDataType.STRING, action);
        item.setItemMeta(meta);
        return item;
    }

    private void tagHotbarItem(ItemStack item, String action) {
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(hotbarActionKey, PersistentDataType.STRING, action);
        item.setItemMeta(meta);
    }
}
