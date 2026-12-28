package de.voicecrack.voiceNationLobby;

import de.voicecrack.voiceNationLobby.commands.HotbarCommand;
import de.voicecrack.voiceNationLobby.commands.InteractableCommand;
import de.voicecrack.voiceNationLobby.commands.AdminSpectateMenuCommand;
import de.voicecrack.voiceNationLobby.commands.ListHologramsCommand;
import de.voicecrack.voiceNationLobby.commands.ListNpcsCommand;
import de.voicecrack.voiceNationLobby.commands.RemoveHologramCommand;
import de.voicecrack.voiceNationLobby.commands.RemoveNpcCommand;
import de.voicecrack.voiceNationLobby.commands.SpawnHologramCommand;
import de.voicecrack.voiceNationLobby.commands.SpawnNpcCommand;
import de.voicecrack.voiceNationLobby.commands.UuidCommand;
import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.database.DatabaseManager;
import de.voicecrack.voiceNationLobby.listeners.GuiClickListener;
import de.voicecrack.voiceNationLobby.listeners.AdminClientHelper;
import de.voicecrack.voiceNationLobby.listeners.HotbarInteractListener;
import de.voicecrack.voiceNationLobby.listeners.LobbyMovementListener;
import de.voicecrack.voiceNationLobby.listeners.LobbyProtectionListener;
import de.voicecrack.voiceNationLobby.managers.CoreMessagingBridge;
import de.voicecrack.voiceNationLobby.managers.AdminSpectateManager;
import de.voicecrack.voiceNationLobby.managers.GuiManager;
import de.voicecrack.voiceNationLobby.managers.HotbarManager;
import de.voicecrack.voiceNationLobby.managers.HologramManager;
import de.voicecrack.voiceNationLobby.managers.NpcManager;
import de.voicecrack.voiceNationLobby.managers.LampAnimator;
import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Objects;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

public final class VoiceNationLobby extends JavaPlugin implements Listener {
    private static final long PLAYTIME_SYNC_INTERVAL_TICKS = 5 * 60 * 20L;

    private LobbyConfig lobbyConfig;
    private DatabaseManager databaseManager;
    private LampAnimator lampAnimator;
    private CoreMessagingBridge messaging;
    private AdminSpectateManager adminSpectateManager;
    private NpcManager npcManager;
    private HologramManager hologramManager;
    private BukkitTask playtimeSyncTask;
    private final Set<CompletableFuture<Void>> pendingPlaytimeWrites = ConcurrentHashMap.newKeySet();
    private volatile CompletableFuture<Void> offlinePlaytimeBackfill = CompletableFuture.completedFuture(null);

    @Override
    public void onEnable() {
        saveDefaultConfig();
        lobbyConfig = new LobbyConfig(this);
        lobbyConfig.warnIfLobbyWorldDiffersFromMainWorld();
        databaseManager = new DatabaseManager(lobbyConfig, this::setPlayerServer);
        messaging = new CoreMessagingBridge(this, lobbyConfig, this::getPapiPlaytimeSeconds);
        HotbarManager hotbarManager = new HotbarManager(this, lobbyConfig, databaseManager);
        GuiManager guiManager = new GuiManager(this, lobbyConfig, databaseManager, messaging);
        adminSpectateManager = new AdminSpectateManager(this, lobbyConfig);
        AdminSpectateMenuCommand adminSpectateMenu =
                new AdminSpectateMenuCommand(lobbyConfig, adminSpectateManager);
        messaging.setGuiManager(guiManager);
        messaging.setAdminSpectateManager(adminSpectateManager);
        messaging.registerChannels();
        npcManager = new NpcManager(this, guiManager, messaging);
        hologramManager = new HologramManager(this, databaseManager);
        messaging.setPlayerCountUpdateListener(npcManager::refreshServerDisplays);
        databaseManager.seedOfflinePlayers(Bukkit.getOfflinePlayers());
        scheduleOfflinePlaytimeBackfill();

        LobbyMovementListener movementListener =
                new LobbyMovementListener(this, lobbyConfig, databaseManager, hotbarManager, messaging);
        LobbyProtectionListener protectionListener =
                new LobbyProtectionListener(lobbyConfig, movementListener, hotbarManager, adminSpectateManager);
        getServer().getPluginManager().registerEvents(protectionListener, this);
        protectionListener.protectLoadedCushions();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(movementListener, this);
        getServer().getPluginManager().registerEvents(new GuiClickListener(guiManager, adminSpectateMenu), this);
        getServer().getPluginManager().registerEvents(adminSpectateManager, this);
        getServer().getPluginManager().registerEvents(new AdminClientHelper(this), this);
        getServer().getPluginManager().registerEvents(npcManager, this);
        getServer().getPluginManager().registerEvents(hologramManager, this);
        getServer().getPluginManager().registerEvents(
                new HotbarInteractListener(lobbyConfig, hotbarManager, guiManager), this);

        PluginCommand uuidCommand = Objects.requireNonNull(getCommand("uuid"), "Missing /uuid in plugin.yml");
        UuidCommand uuidExecutor = new UuidCommand(this, lobbyConfig, databaseManager);
        uuidCommand.setExecutor(uuidExecutor);
        uuidCommand.setTabCompleter(uuidExecutor);
        Objects.requireNonNull(getCommand("hotbar"), "Missing /hotbar in plugin.yml")
                .setExecutor(new HotbarCommand(lobbyConfig, hotbarManager));
        PluginCommand interactableCommand = Objects.requireNonNull(
                getCommand("interactable"), "Missing /interactable in plugin.yml");
        InteractableCommand interactableExecutor = new InteractableCommand(lobbyConfig);
        interactableCommand.setExecutor(interactableExecutor);
        interactableCommand.setTabCompleter(interactableExecutor);
        Objects.requireNonNull(getCommand("adminspectatemenu"), "Missing /adminspectatemenu in plugin.yml")
                .setExecutor(adminSpectateMenu);
        PluginCommand spawnNpcCommand = Objects.requireNonNull(getCommand("spawnnpc"));
        SpawnNpcCommand spawnNpcExecutor = new SpawnNpcCommand(this, lobbyConfig, npcManager);
        spawnNpcCommand.setExecutor(spawnNpcExecutor);
        spawnNpcCommand.setTabCompleter(spawnNpcExecutor);
        PluginCommand removeNpcCommand = Objects.requireNonNull(getCommand("removenpc"));
        RemoveNpcCommand removeNpcExecutor = new RemoveNpcCommand(this, lobbyConfig, npcManager);
        removeNpcCommand.setExecutor(removeNpcExecutor);
        removeNpcCommand.setTabCompleter(removeNpcExecutor);
        Objects.requireNonNull(getCommand("listnpcs")).setExecutor(new ListNpcsCommand(lobbyConfig, npcManager));
        PluginCommand spawnHologramCommand = Objects.requireNonNull(getCommand("spawnhologram"));
        SpawnHologramCommand spawnHologramExecutor =
                new SpawnHologramCommand(this, lobbyConfig, hologramManager);
        spawnHologramCommand.setExecutor(spawnHologramExecutor);
        spawnHologramCommand.setTabCompleter(spawnHologramExecutor);
        PluginCommand removeHologramCommand = Objects.requireNonNull(getCommand("removehologram"));
        RemoveHologramCommand removeHologramExecutor =
                new RemoveHologramCommand(this, lobbyConfig, hologramManager);
        removeHologramCommand.setExecutor(removeHologramExecutor);
        removeHologramCommand.setTabCompleter(removeHologramExecutor);
        Objects.requireNonNull(getCommand("listholograms"))
                .setExecutor(new ListHologramsCommand(lobbyConfig, hologramManager));

        playtimeSyncTask = getServer().getScheduler().runTaskTimer(this, () ->
                Bukkit.getOnlinePlayers().forEach(this::synchronizePlaytime),
                PLAYTIME_SYNC_INTERVAL_TICKS, PLAYTIME_SYNC_INTERVAL_TICKS);
        lampAnimator = new LampAnimator(this, lobbyConfig);
        lampAnimator.start();
        databaseManager.start().whenComplete((ignored, failure) -> {
            if (failure != null) {
                getLogger().log(Level.SEVERE, "Could not connect to the VoiceNation database.", failure);
                Bukkit.getScheduler().runTask(this, () -> Bukkit.getPluginManager().disablePlugin(this));
                return;
            }
            databaseManager.loadPlayerCache().exceptionally(error -> {
                getLogger().log(Level.WARNING, "Could not preload cached player names.", error);
                return null;
            });
        });
        getLogger().info("VoiceNation-Lobby enabled.");
    }

    @Override
    public void onDisable() {
        if (messaging != null) messaging.unregisterChannels();
        if (adminSpectateManager != null) adminSpectateManager.stopAll();
        if (npcManager != null) npcManager.shutdown();
        if (hologramManager != null) hologramManager.shutdown();
        if (lampAnimator != null) lampAnimator.stop();
        if (playtimeSyncTask != null) playtimeSyncTask.cancel();
        try {
            CompletableFuture.allOf(offlinePlaytimeBackfill,
                            CompletableFuture.allOf(pendingPlaytimeWrites.toArray(CompletableFuture[]::new)))
                    .get(5, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            getLogger().log(Level.WARNING, "Interrupted while saving pending playtime values.", exception);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException exception) {
            getLogger().log(Level.WARNING, "Could not finish saving all pending playtime values.", exception);
        }
        if (databaseManager != null) databaseManager.close();
        getLogger().info("VoiceNation-Lobby disabled.");
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        synchronizePlaytime(event.getPlayer());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        synchronizePlaytime(event.getPlayer());
    }

    public long getPapiPlaytimeSeconds(Player player) {
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            String value = PlaceholderAPI.setPlaceholders(player, "%player_seconds_played%");
            if (value != null && !value.equals("%player_seconds_played%")) {
                try {
                    long seconds = Long.parseLong(value.trim());
                    if (seconds >= 0) return seconds;
                } catch (NumberFormatException ignored) {
                    // Fall back to the same vanilla statistic used by the Player expansion.
                }
            }
        }
        return Math.max(0, player.getStatistic(Statistic.PLAY_ONE_MINUTE) / 20L);
    }

    private void synchronizePlaytime(Player player) {
        long seconds = getPapiPlaytimeSeconds(player);
        CompletableFuture<Void> write = databaseManager.savePlaytime(player, seconds);
        pendingPlaytimeWrites.add(write);
        write.whenComplete((ignored, failure) -> {
            pendingPlaytimeWrites.remove(write);
            if (failure != null) {
                getLogger().log(Level.WARNING, "Could not synchronize playtime for " + player.getName() + ".", failure);
            }
        });
    }

    private void scheduleOfflinePlaytimeBackfill() {
        getServer().getScheduler().runTaskLater(this, () -> {
            OfflinePlayer[] knownPlayers = Bukkit.getOfflinePlayers();
            offlinePlaytimeBackfill = CompletableFuture.supplyAsync(() -> {
                Map<UUID, Long> playtimes = new HashMap<>();
                for (OfflinePlayer player : knownPlayers) {
                    long seconds = player.getStatistic(Statistic.PLAY_ONE_MINUTE) / 20L;
                    if (seconds > 0) playtimes.put(player.getUniqueId(), seconds);
                }
                return playtimes;
            }).thenCompose(databaseManager::backfillOfflinePlaytimes);
            offlinePlaytimeBackfill.whenComplete((ignored, failure) -> {
                if (failure != null) {
                    getLogger().log(Level.WARNING, "Could not backfill offline playtime statistics.", failure);
                }
            });
        }, 1L);
    }

    private void setPlayerServer(java.util.UUID playerId, String serverName) {
        CoreMessagingBridge currentMessaging = messaging;
        if (currentMessaging != null) currentMessaging.setPlayerServer(playerId, serverName);
    }
}
