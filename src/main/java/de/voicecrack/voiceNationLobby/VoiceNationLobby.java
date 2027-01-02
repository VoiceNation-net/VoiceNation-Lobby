package de.voicecrack.voiceNationLobby;

import com.destroystokyo.paper.profile.ProfileProperty;
import de.voicecrack.voiceNationLobby.commands.HotbarCommand;
import de.voicecrack.voiceNationLobby.commands.InteractableCommand;
import de.voicecrack.voiceNationLobby.commands.LobbyAdminCommand;
import de.voicecrack.voiceNationLobby.commands.AdminSpectateMenuCommand;
import de.voicecrack.voiceNationLobby.commands.LobbyActionCommand;
import de.voicecrack.voiceNationLobby.commands.UuidCommand;
import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.database.DatabaseManager;
import de.voicecrack.voiceNationLobby.gui.GuiTitleBuilder;
import de.voicecrack.voiceNationLobby.listeners.GuiClickListener;
import de.voicecrack.voiceNationLobby.listeners.AdminClientHelper;
import de.voicecrack.voiceNationLobby.listeners.HotbarInteractListener;
import de.voicecrack.voiceNationLobby.listeners.LobbyMovementListener;
import de.voicecrack.voiceNationLobby.listeners.LobbyProtectionListener;
import de.voicecrack.voiceNationLobby.managers.CoreMessagingBridge;
import de.voicecrack.voiceNationLobby.managers.AdminSpectateManager;
import de.voicecrack.voiceNationLobby.managers.GuiManager;
import de.voicecrack.voiceNationLobby.managers.HotbarManager;
import de.voicecrack.voiceNationLobby.managers.LampAnimator;
import de.voicecrack.voiceNationLobby.integrations.TabHook;
import de.voicecrack.voiceNationLobby.integrations.PlaytimeCache;
import de.voicecrack.voiceNationLobby.expansions.VoiceNationLobbyExpansion;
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
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Objects;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

public final class VoiceNationLobby extends JavaPlugin implements Listener {
    private static final long PLAYTIME_SYNC_INTERVAL_TICKS = 60L * 20L;

    private LobbyConfig lobbyConfig;
    private GuiTitleBuilder guiTitleBuilder;
    private DatabaseManager databaseManager;
    private PlaytimeCache playtimeCache;
    private LampAnimator lampAnimator;
    private CoreMessagingBridge messaging;
    private AdminSpectateManager adminSpectateManager;
    private VoiceNationLobbyExpansion placeholderExpansion;
    private TabHook tabHook;
    private BukkitTask playtimeSyncTask;
    private BukkitTask serverCountsTask;
    private final Set<CompletableFuture<Void>> pendingPlaytimeWrites = ConcurrentHashMap.newKeySet();
    private final Set<CompletableFuture<Void>> pendingProfileTasks = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean hologramRefreshWarningLogged = new AtomicBoolean();
    private volatile CompletableFuture<Void> offlinePlaytimeBackfill = CompletableFuture.completedFuture(null);

    @Override
    public void onEnable() {
        saveDefaultConfig();
        saveResource("gui-textures.yml", false);
        lobbyConfig = new LobbyConfig(this);
        lobbyConfig.warnIfLobbyWorldDiffersFromMainWorld();
        guiTitleBuilder = new GuiTitleBuilder(this);
        databaseManager = new DatabaseManager(lobbyConfig, this::setPlayerServer);
        playtimeCache = new PlaytimeCache(this, databaseManager);
        messaging = new CoreMessagingBridge(this, lobbyConfig, this::getPapiPlaytimeSeconds);
        messaging.setServerCountsUpdateListener(this::refreshFancyHolograms);
        HotbarManager hotbarManager = new HotbarManager(this, lobbyConfig, databaseManager);
        GuiManager guiManager = new GuiManager(this, lobbyConfig, databaseManager, messaging, guiTitleBuilder);
        adminSpectateManager = new AdminSpectateManager(this, lobbyConfig);
        AdminSpectateMenuCommand adminSpectateMenu =
                new AdminSpectateMenuCommand(lobbyConfig, adminSpectateManager, guiTitleBuilder);
        messaging.setGuiManager(guiManager);
        messaging.setAdminSpectateManager(adminSpectateManager);
        messaging.registerChannels();
        serverCountsTask = getServer().getScheduler().runTaskTimer(this, this::requestServerCounts, 1L, 100L);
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
        Objects.requireNonNull(getCommand("lobbyaction"), "Missing /lobbyaction in plugin.yml")
                .setExecutor(new LobbyActionCommand(lobbyConfig, messaging, guiManager));
        PluginCommand lobbyAdminCommand = Objects.requireNonNull(getCommand("vnlobby"),
                "Missing /vnlobby in plugin.yml");
        LobbyAdminCommand lobbyAdminExecutor = new LobbyAdminCommand(this, lobbyConfig);
        lobbyAdminCommand.setExecutor(lobbyAdminExecutor);
        lobbyAdminCommand.setTabCompleter(lobbyAdminExecutor);

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            placeholderExpansion = new VoiceNationLobbyExpansion(this, databaseManager, messaging, playtimeCache);
            if (!placeholderExpansion.register()) {
                getLogger().warning("Could not register the VoiceNation PlaceholderAPI expansion.");
            }
        }
        registerTabHookIfAvailable();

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
        if (placeholderExpansion != null) {
            placeholderExpansion.shutdown();
            placeholderExpansion.unregister();
        }
        if (tabHook != null) tabHook.close();
        if (playtimeCache != null) playtimeCache.shutdown();
        if (lampAnimator != null) lampAnimator.stop();
        if (playtimeSyncTask != null) playtimeSyncTask.cancel();
        if (serverCountsTask != null) serverCountsTask.cancel();
        try {
            CompletableFuture.allOf(offlinePlaytimeBackfill,
                            CompletableFuture.allOf(pendingPlaytimeWrites.toArray(CompletableFuture[]::new)),
                            CompletableFuture.allOf(pendingProfileTasks.toArray(CompletableFuture[]::new)))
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
        Player player = event.getPlayer();
        if (playtimeCache != null) playtimeCache.refresh(player.getUniqueId());
        synchronizePlaytime(player);
        savePlayerSkin(player);
        requestServerCounts();
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        synchronizePlaytime(event.getPlayer());
    }

    @EventHandler
    public void onPluginEnable(PluginEnableEvent event) {
        String pluginName = event.getPlugin().getName();
        if (pluginName.equalsIgnoreCase("TAB") || pluginName.equalsIgnoreCase("TAB-Bridge")) {
            registerTabHookIfAvailable();
        }
    }

    private void registerTabHookIfAvailable() {
        if (tabHook != null || databaseManager == null || playtimeCache == null) return;
        if (!Bukkit.getPluginManager().isPluginEnabled("TAB")
                && !Bukkit.getPluginManager().isPluginEnabled("TAB-Bridge")) return;
        TabHook candidate = new TabHook(this, databaseManager, playtimeCache);
        if (candidate.register()) {
            tabHook = candidate;
        } else {
            candidate.close();
        }
    }

    private void requestServerCounts() {
        Player carrier = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        if (carrier != null && messaging != null) messaging.requestServerCounts(carrier);
    }

    private void refreshFancyHolograms() {
        Plugin fancyHolograms = Bukkit.getPluginManager().getPlugin("FancyHolograms");
        if (fancyHolograms == null || !fancyHolograms.isEnabled()) return;

        try {
            Object api = fancyHolograms;
            try {
                Method get = fancyHolograms.getClass().getMethod("get");
                if (Modifier.isStatic(get.getModifiers())) {
                    Object singleton = get.invoke(null);
                    if (singleton != null) api = singleton;
                }
            } catch (NoSuchMethodException ignored) {
                // Some versions expose the manager directly from the plugin instance.
            }

            Object manager = api.getClass().getMethod("getHologramManager").invoke(api);
            Object value = manager.getClass().getMethod("getHolograms").invoke(manager);
            if (!(value instanceof Iterable<?> holograms)) {
                throw new IllegalStateException("FancyHolograms returned a non-iterable hologram collection.");
            }
            for (Object hologram : holograms) {
                if (hologram != null) refreshHologram(hologram);
            }
            hologramRefreshWarningLogged.set(false);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError exception) {
            if (hologramRefreshWarningLogged.compareAndSet(false, true)) {
                getLogger().log(Level.WARNING, "Could not refresh FancyHolograms after the server-count update.",
                        exception);
            }
        }
    }

    private void refreshHologram(Object hologram) throws ReflectiveOperationException {
        for (String methodName : new String[] {"forceUpdate", "refreshForViewers"}) {
            try {
                hologram.getClass().getMethod(methodName).invoke(hologram);
                return;
            } catch (NoSuchMethodException ignored) {
                // Try the other supported refresh method.
            }
        }
        throw new NoSuchMethodException("FancyHolograms hologram has no supported refresh method.");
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

    public void reloadLobbyConfiguration() {
        saveDefaultConfig();
        saveResource("gui-textures.yml", false);
        reloadConfig();
        lobbyConfig.reload();
        guiTitleBuilder.reload();
        lobbyConfig.warnIfLobbyWorldDiffersFromMainWorld();
        if (lampAnimator != null) {
            lampAnimator.stop();
            lampAnimator.start();
        }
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

    private void savePlayerSkin(Player player) {
        ProfileProperty texture = player.getPlayerProfile().getProperties().stream()
                .filter(property -> property.getName().equals("textures"))
                .findFirst()
                .orElse(null);
        if (texture == null || texture.getValue().isBlank()) return;
        trackProfileTask(databaseManager.savePlayerSkin(player.getUniqueId(),
                texture.getValue(), texture.getSignature()), "save the player skin for " + player.getName());
    }

    private void trackProfileTask(CompletableFuture<Void> task, String description) {
        pendingProfileTasks.add(task);
        task.whenComplete((ignored, failure) -> {
            pendingProfileTasks.remove(task);
            if (failure != null) {
                getLogger().log(Level.WARNING, "Could not " + description + ".", failure);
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
