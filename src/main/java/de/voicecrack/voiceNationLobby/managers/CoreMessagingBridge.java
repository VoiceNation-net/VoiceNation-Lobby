package de.voicecrack.voiceNationLobby.managers;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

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
import java.util.function.ToLongFunction;
import java.util.logging.Level;

public final class CoreMessagingBridge implements PluginMessageListener {
    private static final String BUNGEE_CHANNEL = "BungeeCord";
    private static final String CORE_CHANNEL = "voicenation:main";
    private static final long SERVER_CHECK_TIMEOUT_TICKS = 40L;

    private final JavaPlugin plugin;
    private final LobbyConfig config;
    private final ToLongFunction<Player> playtimeProvider;
    private final Map<String, Integer> serverCounts = new ConcurrentHashMap<>();
    private final Map<UUID, String> playerServers = new ConcurrentHashMap<>();
    private final Map<UUID, PendingServerCheck> pendingServerChecks = new ConcurrentHashMap<>();
    private GuiManager guiManager;
    private AdminSpectateManager adminSpectateManager;
    private Runnable serverListUpdateListener = () -> { };

    public CoreMessagingBridge(JavaPlugin plugin, LobbyConfig config, ToLongFunction<Player> playtimeProvider) {
        this.plugin = plugin;
        this.config = config;
        this.playtimeProvider = playtimeProvider;
    }

    public void unregisterChannels() {
        pendingServerChecks.values().forEach(pending -> pending.timeout().cancel());
        pendingServerChecks.clear();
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

    public void setAdminSpectateManager(AdminSpectateManager adminSpectateManager) {
        this.adminSpectateManager = adminSpectateManager;
    }

    public void setServerListUpdateListener(Runnable listener) {
        serverListUpdateListener = listener == null ? () -> { } : listener;
    }

    public void setPlayerServer(UUID player, String server) {
        playerServers.put(player, server);
    }

    public void removePlayer(UUID player) {
        playerServers.remove(player);
        PendingServerCheck pending = pendingServerChecks.remove(player);
        if (pending != null) pending.timeout().cancel();
    }

    public String playerServer(UUID player) {
        return playerServers.getOrDefault(player, "Unknown");
    }

    public int playerCount(String server) {
        Integer exact = serverCounts.get(server);
        if (exact != null) return exact;
        return serverCounts.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(server))
                .map(Map.Entry::getValue)
                .findFirst().orElse(-1);
    }

    public void connect(Player player, String server) {
        connectWhenAvailable(player, server);
    }

    public void connectWhenAvailable(Player player, String targetServer) {
        if (!plugin.isEnabled() || !player.isOnline() || targetServer == null || targetServer.isBlank()) return;
        UUID playerId = player.getUniqueId();
        BukkitTask timeout = Bukkit.getScheduler().runTaskLater(plugin,
                () -> completeServerCheck(playerId, targetServer, false, false), SERVER_CHECK_TIMEOUT_TICKS);
        PendingServerCheck pending = new PendingServerCheck(targetServer, timeout);
        PendingServerCheck previous = pendingServerChecks.put(playerId, pending);
        if (previous != null) previous.timeout().cancel();
        sendCore(player, "SERVER_STATUS_REQUEST", playerId.toString(), player.getName(), targetServer);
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
                List<String> servers = new ArrayList<>();
                for (String server : input.readUTF().split(",\\s*")) {
                    if (!server.isBlank()) servers.add(server);
                }
                config.setProxyCache(List.copyOf(servers));
                serverListUpdateListener.run();
            }
        } catch (IOException exception) {
            plugin.getLogger().log(Level.FINE, "Ignored an unrecognized proxy response.", exception);
        }
    }

    public void handleCoreMessage(Player connectionCarrier, String command, List<String> fields) {
        if (command.equals("PLAYTIME_REQUEST")) {
            handlePlaytimeRequest(fields);
            return;
        }
        if (command.equals("ADMIN_SPECTATE_START")) {
            handleAdminSpectateStart(fields);
            return;
        }
        if (command.equals("ADMIN_SPECTATE_STOP")) {
            handleAdminSpectateStop(fields);
            return;
        }
        if (command.equals("TELEPORT_SPAWN")) {
            handleSpawnTeleport(connectionCarrier, fields);
            return;
        }
        if (command.equals("SERVER_STATUS_RESPONSE")) {
            handleServerStatusResponse(connectionCarrier, fields);
            return;
        }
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

    private void handlePlaytimeRequest(List<String> fields) {
        if (fields.size() != 1) {
            plugin.getLogger().warning("Core sent PLAYTIME_REQUEST with an invalid field count.");
            return;
        }
        final UUID playerId;
        try {
            playerId = UUID.fromString(fields.get(0));
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("Core sent PLAYTIME_REQUEST with an invalid player UUID.");
            return;
        }
        Player player = Bukkit.getPlayer(playerId);
        if (player == null || !player.isOnline()) {
            plugin.getLogger().warning("Could not resolve the player for PLAYTIME_REQUEST.");
            return;
        }

        long seconds = playtimeProvider.applyAsLong(player);
        sendCore(player, "PLAYTIME_RESPONSE", playerId.toString(), Long.toString(seconds));
    }

    private void handleAdminSpectateStart(List<String> fields) {
        if (fields.size() != 2 || adminSpectateManager == null) {
            plugin.getLogger().warning("Core sent ADMIN_SPECTATE_START with invalid fields.");
            return;
        }
        try {
            UUID adminId = UUID.fromString(fields.get(0));
            UUID targetId = UUID.fromString(fields.get(1));
            Player admin = Bukkit.getPlayer(adminId);
            Player target = Bukkit.getPlayer(targetId);
            if (admin == null || target == null || !adminSpectateManager.start(admin, target)) {
                plugin.getLogger().warning("Could not start admin spectate for the requested players.");
            }
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("Core sent invalid player UUIDs in ADMIN_SPECTATE_START.");
        }
    }

    private void handleAdminSpectateStop(List<String> fields) {
        if (fields.size() != 1 || adminSpectateManager == null) {
            plugin.getLogger().warning("Core sent ADMIN_SPECTATE_STOP with invalid fields.");
            return;
        }
        try {
            adminSpectateManager.stop(UUID.fromString(fields.get(0)));
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("Core sent an invalid player UUID in ADMIN_SPECTATE_STOP.");
        }
    }

    private void handleSpawnTeleport(Player connectionCarrier, List<String> fields) {
        if (fields.size() != 2 || !connectionCarrier.getUniqueId().toString().equals(fields.get(0))
                || !connectionCarrier.getName().equals(fields.get(1))) {
            plugin.getLogger().warning("Core sent TELEPORT_SPAWN with an invalid viewer header.");
            return;
        }
        if (connectionCarrier.teleport(config.spawnLocation())) {
            connectionCarrier.playSound(connectionCarrier.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT,
                    0.8f, 1.0f);
            LobbyText.tell(connectionCarrier, config, "Teleported to the lobby spawn.");
        } else {
            LobbyText.tell(connectionCarrier, config, "Could not teleport you to the lobby spawn.");
        }
    }

    private void handleServerStatusResponse(Player connectionCarrier, List<String> fields) {
        if (fields.size() != 5 || !connectionCarrier.getUniqueId().toString().equals(fields.get(0))
                || !connectionCarrier.getName().equals(fields.get(1))
                || fields.get(2).isBlank()
                || (!fields.get(3).equals("true") && !fields.get(3).equals("false"))
                || (!fields.get(4).equals("true") && !fields.get(4).equals("false"))) {
            plugin.getLogger().warning("Core sent SERVER_STATUS_RESPONSE with invalid fields.");
            return;
        }
        completeServerCheck(connectionCarrier.getUniqueId(), fields.get(2), Boolean.parseBoolean(fields.get(3)),
                Boolean.parseBoolean(fields.get(4)));
    }

    private void completeServerCheck(UUID playerId, String targetServer, boolean available, boolean alreadyConnected) {
        PendingServerCheck pending = pendingServerChecks.get(playerId);
        if (pending == null || !pending.targetServer().equalsIgnoreCase(targetServer)
                || !pendingServerChecks.remove(playerId, pending)) {
            return;
        }
        pending.timeout().cancel();
        Player player = Bukkit.getPlayer(playerId);
        if (player == null || !player.isOnline()) return;
        if (alreadyConnected) {
            notifyAlreadyConnected(player, pending.targetServer());
        } else if (available) {
            connectToServer(player, pending.targetServer());
        } else {
            notifyUnavailable(player, pending.targetServer());
        }
    }

    private void connectToServer(Player player, String server) {
        player.closeInventory();
        LobbyText.tell(player, config, "<green>Connecting to <white>" + LobbyText.escape(server)
                + "</white>...</green>");
        sendBungee(player, "Connect", server);
    }

    private void notifyAlreadyConnected(Player player, String server) {
        notifyConnectionFailure(player, "<red>You are already connected to <white>"
                + LobbyText.escape(server) + "</white>!</red>");
    }

    private void notifyUnavailable(Player player, String server) {
        notifyConnectionFailure(player, "<red>Server <white>" + LobbyText.escape(server)
                + "</white> is currently unavailable.</red>");
    }

    private void notifyConnectionFailure(Player player, String message) {
        player.closeInventory();
        LobbyText.tell(player, config, message);
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1.0f, 0.7f);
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

    private record PendingServerCheck(String targetServer, BukkitTask timeout) {
    }
}
