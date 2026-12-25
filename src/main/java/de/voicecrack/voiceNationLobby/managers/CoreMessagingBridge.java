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

    public void unregisterChannels() {
        plugin.getServer().getMessenger().unregisterIncomingPluginChannel(plugin, BUNGEE_CHANNEL, this);
        plugin.getServer().getMessenger().unregisterOutgoingPluginChannel(plugin, BUNGEE_CHANNEL);
        plugin.getServer().getMessenger().unregisterIncomingPluginChannel(plugin, CORE_CHANNEL, this);
        plugin.getServer().getMessenger().unregisterOutgoingPluginChannel(plugin, CORE_CHANNEL);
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
        if (!plugin.isEnabled() || !player.isOnline()) return;
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeUTF(command);
            output.writeInt(values.length);
            for (String value : values) output.writeUTF(value == null ? "" : value);
            player.sendPluginMessage(plugin, CORE_CHANNEL, bytes.toByteArray());
        } catch (IOException exception) {
            plugin.getLogger().log(Level.WARNING, "Could not send VoiceNation-Core message.", exception);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            plugin.getLogger().log(Level.FINE, "Could not send a VoiceNation-Core message after disconnect.", exception);
        }
    }

    public void runCoreCommand(Player player, String command) {
        sendCore(player, "RUN_COMMAND", player.getUniqueId().toString(), player.getName(), command);
    }

    public void sendPunishment(Player player, String targetName, String category, String evidence) {
        sendCore(player, "EXECUTE_PUNISH", targetName, category, evidence);
    }

    public void sendReport(Player player, String targetName, String reportType, String evidence) {
        sendCore(player, "EXECUTE_REPORT", targetName, reportType, evidence);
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
        if (!plugin.isEnabled() || !connectionCarrier.isOnline()) return;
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
            if (plugin.isEnabled()) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (plugin.isEnabled() && connectionCarrier.isOnline()) {
                        handleCoreMessage(connectionCarrier, command, fields);
                    }
                });
            }
        } catch (IOException exception) {
            plugin.getLogger().log(Level.WARNING, "Received an invalid VoiceNation-Core message.", exception);
        } catch (IllegalStateException exception) {
            plugin.getLogger().log(Level.FINE, "Ignored a VoiceNation-Core message during plugin shutdown.", exception);
        }
    }

    private void sendBungee(Player player, String... values) {
        if (!plugin.isEnabled() || !player.isOnline()) return;
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             DataOutputStream output = new DataOutputStream(bytes)) {
            for (String value : values) output.writeUTF(value);
            player.sendPluginMessage(plugin, BUNGEE_CHANNEL, bytes.toByteArray());
        } catch (IOException exception) {
            plugin.getLogger().log(Level.WARNING, "Could not send proxy message.", exception);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            plugin.getLogger().log(Level.FINE, "Could not send a proxy message after disconnect.", exception);
        }
    }

    private void handleBungeeMessage(byte[] message) {
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(message))) {
            String subchannel = input.readUTF();
            if (subchannel.equals("PlayerCount")) {
                serverCounts.put(input.readUTF(), input.readInt());
                try {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (plugin.isEnabled() && guiManager != null) guiManager.refreshLobbySelector();
                    });
                } catch (IllegalStateException exception) {
                    plugin.getLogger().log(Level.FINE, "Ignored a proxy response during plugin shutdown.", exception);
                }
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
            if (fields.size() != 2 || fields.get(1).isBlank()) {
                plugin.getLogger().warning("Core sent PLAYER_SERVER with an invalid field count or server name.");
                return;
            }
            try {
                playerServers.put(UUID.fromString(fields.get(0)), fields.get(1));
            } catch (IllegalArgumentException exception) {
                plugin.getLogger().warning("Core sent an invalid player UUID.");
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
            if (!hasValidGuiPayload(command, fields.subList(2, fields.size()))) {
                plugin.getLogger().warning("Core sent " + command + " with an invalid payload field count.");
                return;
            }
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

    private boolean hasValidGuiPayload(String command, List<String> fields) {
        return switch (command) {
            case "OPEN_PUNISH_GUI" -> validPunishGuiPayload(fields);
            case "OPEN_REPORT_GUI" -> fields.size() == 2;
            case "OPEN_REPORT_REVIEW_GUI" -> fields.size() == 2 && isPositiveInteger(fields.get(0));
            case "OPEN_FRIEND_GUI" -> fields.isEmpty();
            case "OPEN_PARTY_GUI" -> fields.stream().allMatch(this::isUuid);
            case "PARTY_DATA_RESPONSE" -> validPartyData(fields);
            default -> false;
        };
    }

    private boolean validPunishGuiPayload(List<String> fields) {
        if ((fields.size() != 2 && fields.size() != 3)
                || (!fields.get(0).isBlank() && !isUuid(fields.get(0)))) {
            return false;
        }
        return fields.size() == 2 || isPositiveInteger(fields.get(2));
    }

    private boolean validPartyData(List<String> fields) {
        if (fields.size() != 3
                || (!fields.get(1).equals("true") && !fields.get(1).equals("false"))
                || (!fields.get(0).isEmpty() && !isUuid(fields.get(0)))) {
            return false;
        }
        if (fields.get(2).isEmpty()) return true;
        for (String member : fields.get(2).split(",", -1)) {
            if (!isUuid(member)) return false;
        }
        return true;
    }

    private boolean isUuid(String value) {
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private boolean isPositiveInteger(String value) {
        try {
            return Integer.parseInt(value) > 0;
        } catch (NumberFormatException exception) {
            return false;
        }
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
