package de.voicecrack.voiceNationLobby.managers;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class CoreMessagingBridge implements PluginMessageListener {
    private static final String BUNGEE_CHANNEL = "BungeeCord";
    private static final String CORE_CHANNEL = "voicenation:main";

    private final JavaPlugin plugin;
    private final LobbyConfig config;
    private final Map<String, Integer> serverCounts = new ConcurrentHashMap<>();
    private final Map<UUID, String> playerServers = new ConcurrentHashMap<>();
    private GuiManager guiManager;

    public CoreMessagingBridge(JavaPlugin plugin, LobbyConfig config) {
        this.plugin = plugin;
        this.config = config;
    }

    public void registerChannels() {
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, BUNGEE_CHANNEL);
        plugin.getServer().getMessenger().registerIncomingPluginChannel(plugin, BUNGEE_CHANNEL, this);
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, CORE_CHANNEL);
        plugin.getServer().getMessenger().registerIncomingPluginChannel(plugin, CORE_CHANNEL, this);
    }

    public void setGuiManager(GuiManager guiManager) {
        this.guiManager = guiManager;
    }

    public void setPlayerServer(UUID player, String server) {
        playerServers.put(player, server);
    }

    public void removePlayer(UUID player) {
        playerServers.remove(player);
    }

    public String playerServer(UUID player) {
        return playerServers.getOrDefault(player, "Unknown");
    }

    public int playerCount(String server) {
        return serverCounts.getOrDefault(server, -1);
    }

    public void connect(Player player, String server) {
        sendBungee(player, "Connect", server);
    }

    public void requestPlayerCount(Player player, String server) {
        sendBungee(player, "PlayerCount", server);
    }

    public void requestServerList(Player player) {
        sendBungee(player, "GetServers");
    }

    public void sendCore(Player player, String command, String... values) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeUTF(command);
            output.writeInt(values.length);
            for (String value : values) output.writeUTF(value == null ? "" : value);
            player.sendPluginMessage(plugin, CORE_CHANNEL, bytes.toByteArray());
        } catch (IOException exception) {
            plugin.getLogger().log(Level.WARNING, "Could not send VoiceNation-Core message.", exception);
        }
    }

    public void runCoreCommand(Player player, String command) {
        sendCore(player, "RUN_COMMAND", player.getUniqueId().toString(), player.getName(), command);
    }

    public void sendPunishment(Player player, String targetName, String category, String evidence) {
        sendCore(player, "EXECUTE_PUNISH", targetName, category, evidence);
    }

    public void sendReport(Player player, String targetName, String reportType, String reason) {
        sendCore(player, "EXECUTE_REPORT", targetName, reportType, reason);
    }

    public void sendReportDenied(Player player, Object reportId) {
        sendCore(player, "REPORT_DENY", player.getUniqueId().toString(), String.valueOf(reportId));
    }

    public void sendReportPunished(Player player, Object reportId, String category, String evidence) {
        sendCore(player, "REPORT_PUNISH", player.getUniqueId().toString(),
                String.valueOf(reportId), category, evidence);
    }

    @Override
    public void onPluginMessageReceived(String channel, Player connectionCarrier, byte[] message) {
        if (channel.equals(BUNGEE_CHANNEL)) {
            handleBungeeMessage(message);
            return;
        }
        if (!channel.equals(CORE_CHANNEL)) return;
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(message))) {
            String command = input.readUTF();
            int argumentCount = input.readInt();
            if (argumentCount < 0 || argumentCount > 16) {
                throw new IOException("Invalid VoiceNation payload argument count.");
            }
            List<String> fields = new ArrayList<>(argumentCount);
            for (int i = 0; i < argumentCount; i++) fields.add(input.readUTF());
            if (input.available() != 0) throw new IOException("Unexpected trailing VoiceNation payload bytes.");
            Bukkit.getScheduler().runTask(plugin, () -> handleCoreMessage(connectionCarrier, command, fields));
        } catch (IOException exception) {
            plugin.getLogger().log(Level.WARNING, "Received an invalid VoiceNation-Core message.", exception);
        }
    }

    private void sendBungee(Player player, String... values) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             DataOutputStream output = new DataOutputStream(bytes)) {
            for (String value : values) output.writeUTF(value);
            player.sendPluginMessage(plugin, BUNGEE_CHANNEL, bytes.toByteArray());
        } catch (IOException exception) {
            plugin.getLogger().log(Level.WARNING, "Could not send proxy message.", exception);
        }
    }

    private void handleBungeeMessage(byte[] message) {
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(message))) {
            String subchannel = input.readUTF();
            if (subchannel.equals("PlayerCount")) {
                serverCounts.put(input.readUTF(), input.readInt());
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (guiManager != null) guiManager.refreshLobbySelector();
                });
            } else if (subchannel.equals("GetServers")) {
                String[] servers = input.readUTF().split(",\\s*");
                config.setProxyCache(List.of(servers));
            }
        } catch (IOException exception) {
            plugin.getLogger().log(Level.FINE, "Ignored an unrecognized proxy response.", exception);
        }
    }

    public void handleCoreMessage(Player connectionCarrier, String command, List<String> fields) {
        if (command.equals("PLAYER_SERVER")) {
            if (fields.size() >= 2) {
                try {
                    playerServers.put(UUID.fromString(fields.get(0)), fields.get(1));
                } catch (IllegalArgumentException exception) {
                    plugin.getLogger().warning("Core sent an invalid player UUID.");
                }
            }
            return;
        }
        if (guiManager == null) return;
        if ((command.startsWith("OPEN_") && command.endsWith("_GUI"))
                || command.equals("PARTY_DATA_RESPONSE")) {
            if (fields.size() < 2) {
                plugin.getLogger().warning("Core sent " + command + " without viewer UUID/name.");
                return;
            }
            String viewerUuid = fields.get(0);
            String viewerName = fields.get(1);
            Player viewer = resolveViewer(viewerUuid, viewerName);
            if (viewer == null || !viewer.isOnline()) {
                plugin.getLogger().warning("Could not resolve online viewer for " + command + " ("
                        + viewerUuid + ", " + viewerName + ").");
                return;
            }
            guiManager.handleCoreMessage(viewer, command, fields.subList(2, fields.size()));
            return;
        }
        guiManager.handleCoreMessage(connectionCarrier, command, fields);
    }

    private Player resolveViewer(String viewerUuid, String viewerName) {
        if (viewerUuid != null && !viewerUuid.isBlank()) {
            try {
                Player viewer = Bukkit.getPlayer(UUID.fromString(viewerUuid));
                if (viewer != null && viewer.isOnline()) return viewer;
            } catch (IllegalArgumentException ignored) {
                // Fall back to the supplied name when the UUID is missing or invalid.
            }
        }
        if (viewerName != null && !viewerName.isBlank()) {
            Player viewer = Bukkit.getPlayerExact(viewerName);
            if (viewer != null && viewer.isOnline()) return viewer;
        }
        return null;
    }
}
