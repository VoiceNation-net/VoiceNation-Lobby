package de.voicecrack.voiceNationLobby;

import de.voicecrack.voiceNationLobby.commands.HotbarCommand;
import de.voicecrack.voiceNationLobby.commands.InteractableCommand;
import de.voicecrack.voiceNationLobby.commands.AdminSpectateMenuCommand;
import de.voicecrack.voiceNationLobby.commands.UuidCommand;
import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.database.DatabaseManager;
import de.voicecrack.voiceNationLobby.listeners.GuiClickListener;
import de.voicecrack.voiceNationLobby.listeners.HotbarInteractListener;
import de.voicecrack.voiceNationLobby.listeners.LobbyMovementListener;
import de.voicecrack.voiceNationLobby.listeners.LobbyProtectionListener;
import de.voicecrack.voiceNationLobby.managers.CoreMessagingBridge;
import de.voicecrack.voiceNationLobby.managers.AdminSpectateManager;
import de.voicecrack.voiceNationLobby.managers.GuiManager;
import de.voicecrack.voiceNationLobby.managers.HotbarManager;
import de.voicecrack.voiceNationLobby.managers.LampAnimator;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;
import java.util.logging.Level;

public final class VoiceNationLobby extends JavaPlugin {
    private LobbyConfig lobbyConfig;
    private DatabaseManager databaseManager;
    private LampAnimator lampAnimator;
    private CoreMessagingBridge messaging;
    private AdminSpectateManager adminSpectateManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        lobbyConfig = new LobbyConfig(this);
        lobbyConfig.warnIfLobbyWorldDiffersFromMainWorld();
        messaging = new CoreMessagingBridge(this, lobbyConfig);
        databaseManager = new DatabaseManager(lobbyConfig, messaging::setPlayerServer);
        HotbarManager hotbarManager = new HotbarManager(this, lobbyConfig, databaseManager);
        GuiManager guiManager = new GuiManager(this, lobbyConfig, databaseManager, messaging);
        adminSpectateManager = new AdminSpectateManager(this, lobbyConfig);
        AdminSpectateMenuCommand adminSpectateMenu =
                new AdminSpectateMenuCommand(lobbyConfig, adminSpectateManager);
        messaging.setGuiManager(guiManager);
        messaging.setAdminSpectateManager(adminSpectateManager);
        messaging.registerChannels();
        databaseManager.seedOfflinePlayers(Bukkit.getOfflinePlayers());

        LobbyMovementListener movementListener =
                new LobbyMovementListener(this, lobbyConfig, databaseManager, hotbarManager, messaging);
        LobbyProtectionListener protectionListener =
                new LobbyProtectionListener(lobbyConfig, movementListener, hotbarManager, adminSpectateManager);
        getServer().getPluginManager().registerEvents(protectionListener, this);
        protectionListener.protectLoadedCushions();
        getServer().getPluginManager().registerEvents(movementListener, this);
        getServer().getPluginManager().registerEvents(new GuiClickListener(guiManager, adminSpectateMenu), this);
        getServer().getPluginManager().registerEvents(adminSpectateManager, this);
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
        if (lampAnimator != null) lampAnimator.stop();
        if (databaseManager != null) databaseManager.close();
        getLogger().info("VoiceNation-Lobby disabled.");
    }
}
