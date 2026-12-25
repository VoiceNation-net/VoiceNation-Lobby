package de.voicecrack.voiceNationLobby.managers;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import de.voicecrack.voiceNationLobby.database.DatabaseManager;
import de.voicecrack.voiceNationLobby.gui.VoiceNationGuiHolder;
import de.voicecrack.voiceNationLobby.util.LobbyItems;
import de.voicecrack.voiceNationLobby.util.LobbyText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

import static de.voicecrack.voiceNationLobby.gui.VoiceNationGuiHolder.GuiType;

public final class GuiManager {
    private static final String REASON_PLACEHOLDER = "Type reason...";

    private final JavaPlugin plugin;
    private final LobbyConfig config;
    private final DatabaseManager database;
    private final CoreMessagingBridge messaging;
    private final Map<UUID, PendingReasonSession> pendingReasonSessions = new ConcurrentHashMap<>();

    public GuiManager(JavaPlugin plugin, LobbyConfig config, DatabaseManager database,
                      CoreMessagingBridge messaging) {
        this.plugin = plugin;
        this.config = config;
        this.database = database;
        this.messaging = messaging;
    }

    public static net.kyori.adventure.text.Component cleanMiniMessage(String input) {
        return LobbyText.cleanMiniMessage(input);
    }

    public void openNavigator(Player player, int page) {
        openSelector(player, GuiType.NAVIGATOR, page, config.gameModes(), this::navigatorItem);
    }

    public void openFriends(Player player, int page) {
        CompletableFuture<List<UUID>> friends = database.friends(player.getUniqueId());
        CompletableFuture<List<Map<String, Object>>> requests = database.requestsFor(player.getUniqueId());
        friends.thenCombine(requests, FriendData::new).thenAccept(data ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    List<GuiEntry> entries = new ArrayList<>();
                    for (UUID uuid : data.friends()) {
                        String name = database.cachedName(uuid);
                        Player online = Bukkit.getPlayer(uuid);
                        String status = online == null ? "Offline" : "Online";
                        String server = online == null ? "" : messaging.playerServer(uuid);
                        entries.add(new GuiEntry(playerHead(Bukkit.getOfflinePlayer(uuid),
                                "<#FF55FF>" + escape(name) + "</#FF55FF>",
                                List.of("<gray>Status: " + (online == null ? "<red>" : "<green>") + status,
                                        "<gray>Server: <white>" + escape(server), "<gray>Click to join")),
                                online == null ? "friend-offline:" + uuid : "friend-online:" + uuid));
                    }
                    for (Map<String, Object> request : data.requests()) {
                        UUID sender = database.uuidValue(request, "sender_uuid", "from_uuid", "requester_uuid",
                                "player_uuid", "uuid");
                        if (sender == null) continue;
                        String name = database.cachedName(sender);
                        entries.add(new GuiEntry(playerHead(Bukkit.getOfflinePlayer(sender),
                                "<yellow>Friend request: " + escape(name),
                                List.of("<green>Click to accept", "<red>Shift-click to decline")),
                                "request:" + sender));
                    }
                    if (player.isOnline()) {
                        openGuiEntries(player, GuiType.FRIENDS, page, entries, "<#FF55FF>Friends</#FF55FF>");
                    }
                })).exceptionally(error -> {
            plugin.getLogger().log(Level.WARNING, "Could not load friends for " + player.getName(), error);
            Bukkit.getScheduler().runTask(plugin, () ->
                    LobbyText.tell(player, config, "Your friends could not be loaded."));
            return null;
        });
    }

    public void openRewards(Player player) {
        database.reward(player.getUniqueId()).thenAccept(reward -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) return;
            List<String> lore = new ArrayList<>();
            lore.add("<gray>Streak: <white>" + reward.streak());
            if (reward.ready()) {
                lore.add("<green>Ready to claim");
                lore.add("<gray>Click to claim");
            } else {
                lore.add("<red>Available in " + LobbyText.formatDuration(reward.remainingMillis()));
            }
            VoiceNationGuiHolder holder = new VoiceNationGuiHolder(GuiType.REWARDS, Map.of());
            Inventory inventory = Bukkit.createInventory(holder, 27,
                    cleanMiniMessage("<#E03CE0>Daily Rewards</#E03CE0>"));
            holder.setInventory(inventory);
            fillFrame(inventory);
            inventory.setItem(13, item(Material.EMERALD, "<#FF55FF>Daily Reward</#FF55FF>", lore));
            player.openInventory(inventory);
        })).exceptionally(error -> {
            plugin.getLogger().log(Level.WARNING, "Could not load daily reward for " + player.getName(), error);
            Bukkit.getScheduler().runTask(plugin, () ->
                    LobbyText.tell(player, config, "Your reward could not be loaded."));
            return null;
        });
    }

    public void openLobbySelector(Player player) {
        List<String> servers = config.lobbyServers();
        for (String server : servers) messaging.requestPlayerCount(player, server);
        List<Map<?, ?>> rows = new ArrayList<>();
        for (String server : servers) rows.add(Map.of("name", server, "server", server));
        openSelector(player, GuiType.LOBBY_SELECTOR, 0, rows, this::lobbyItem);
    }

    private void openPunishGui(Player player, String targetUuid, String targetName) {
        openPunishGui(player, targetUuid, targetName, null);
    }

    private void openPunishGui(Player player, String targetUuid, String targetName, String reportId) {
        if (targetUuid == null || targetUuid.isBlank() || targetName == null || targetName.isBlank()) {
            List<GuiEntry> entries = new ArrayList<>();
            for (Player online : Bukkit.getOnlinePlayers()) {
                entries.add(new GuiEntry(playerHead(online, "<#FF55FF>" + escape(online.getName()) + "</#FF55FF>",
                        List.of("<gray>Click to choose")), "punish-target:" + online.getUniqueId()));
            }
            openGuiEntries(player, GuiType.PUNISH_PLAYERS, 0, entries,
                    "<#E03CE0>Punish: <white>Select Player", reportId);
            return;
        }
        Map<String, Object> data = new HashMap<>();
        data.put("targetUuid", targetUuid);
        data.put("targetName", targetName);
        if (reportId != null && !reportId.isBlank()) {
            String validReportId = normalizeReportId(reportId);
            if (validReportId == null) {
                plugin.getLogger().warning("Ignoring invalid report ID in punish GUI: " + reportId);
            } else {
                data.put("reportId", Integer.parseInt(validReportId));
            }
        }
        VoiceNationGuiHolder holder = new VoiceNationGuiHolder(GuiType.PUNISH_CATEGORIES, data);
        Inventory inventory = Bukkit.createInventory(holder, 27,
                cleanMiniMessage("<#E03CE0>Punish: <white>" + escape(targetName)));
        holder.setInventory(inventory);
        fillFrame(inventory);
        String[] categories = {"chat_minor", "toxicity", "advertising", "bugusing", "cheating", "ban_evasion"};
        Material[] materials = {Material.PAPER, Material.SPIDER_EYE, Material.OAK_SIGN,
                Material.REDSTONE, Material.IRON_SWORD, Material.ENDER_EYE};
        for (int i = 0; i < categories.length; i++) {
            inventory.setItem(10 + i, item(materials[i], "<#FF55FF>" + categories[i] + "</#FF55FF>",
                    List.of("<gray>Click to enter a reason")));
        }
        inventory.setItem(16, item(Material.BARRIER, "<red>Deny Report (No Violation)</red>", List.of()));
        player.openInventory(inventory);
    }

    private void openPunishReasonGui(Player player, String targetName, String category, String duration,
                                     String reportId, boolean directMode, String punishmentType) {
        if (targetName == null || targetName.isBlank() || category == null || category.isBlank()) {
            plugin.getLogger().warning("Ignoring punishment reason GUI with missing target or category.");
            return;
        }
        String validReportId = normalizeReportId(reportId);
        if (reportId != null && !reportId.isBlank() && validReportId == null) {
            plugin.getLogger().warning("Ignoring invalid report ID in punishment reason GUI: " + reportId);
        }

        PendingReasonSession session = new PendingReasonSession(targetName, category,
                duration == null ? "" : duration.trim(), validReportId, directMode, punishmentType, null);
        openReasonGui(player, session, "<#E03CE0>Enter Reason: <white>" + escape(targetName));
    }

    private void openReportReasonGui(Player player, String targetName, String reportType) {
        if (targetName == null || targetName.isBlank()
                || (!"CHAT".equals(reportType) && !"GAMEPLAY".equals(reportType))) {
            plugin.getLogger().warning("Ignoring report reason GUI with invalid target or report type.");
            return;
        }
        PendingReasonSession session = new PendingReasonSession(targetName, null, "", null,
                false, null, reportType);
        openReasonGui(player, session, "<#E03CE0>Report Reason: <white>" + escape(targetName));
    }

    private void openReasonGui(Player player, PendingReasonSession session, String title) {
        UUID playerId = player.getUniqueId();
        if (pendingReasonSessions.remove(playerId) != null
                && player.getOpenInventory().getTopInventory().getType()
                == org.bukkit.event.inventory.InventoryType.ANVIL) {
            player.getOpenInventory().getTopInventory().clear();
            player.closeInventory();
        }
        AnvilView view = MenuType.ANVIL.builder()
                .title(cleanMiniMessage(title))
                .build(player);
        pendingReasonSessions.put(playerId, session);
        ItemStack paper = new ItemStack(Material.PAPER);
        ItemMeta meta = paper.getItemMeta();
        meta.displayName(Component.text(REASON_PLACEHOLDER).decoration(TextDecoration.ITALIC, false));
        paper.setItemMeta(meta);
        AnvilInventory inventory = view.getTopInventory();
        inventory.setFirstItem(paper);
        view.setRepairCost(0);
        player.openInventory(view);
    }

    private void openReportGui(Player player, String targetUuid, String targetName,
                               List<String> proxyPlayers) {
        if ((targetName == null || targetName.isBlank()) && targetUuid != null && !targetUuid.isBlank()) {
            UUID targetId = parseUuid(targetUuid);
            if (targetId != null) {
                Player onlineTarget = Bukkit.getPlayer(targetId);
                targetName = onlineTarget == null ? database.cachedName(targetId) : onlineTarget.getName();
            }
        }
        if (targetName != null && !targetName.isBlank()) {
            openReportType(player, targetUuid, targetName);
            return;
        }
        database.loadKnownPlayers().whenComplete((knownPlayers, failure) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) return;
                    if (failure != null) {
                        plugin.getLogger().log(Level.WARNING,
                                "Could not load known players for the report menu.", failure);
                    }
                    Map<UUID, String> known = failure == null ? knownPlayers : database.knownNames();
                    Map<String, ReportTarget> targets = new LinkedHashMap<>();
                    for (Map.Entry<UUID, String> entry : known.entrySet()) {
                        addReportTarget(targets, entry.getKey(), entry.getValue(), player);
                    }
                    for (Player online : Bukkit.getOnlinePlayers()) {
                        addReportTarget(targets, online.getUniqueId(), online.getName(), player);
                    }
                    for (String proxyField : proxyPlayers) {
                        for (String value : proxyField.split("[,;]")) {
                            addProxyReportTarget(targets, value, known, player);
                        }
                    }
                    List<GuiEntry> entries = new ArrayList<>();
                    for (ReportTarget target : targets.values()) {
                        OfflinePlayer offlinePlayer = target.uuid() == null
                                ? Bukkit.getOfflinePlayer(target.name()) : Bukkit.getOfflinePlayer(target.uuid());
                        entries.add(new GuiEntry(
                                playerHead(offlinePlayer,
                                        "<#FF55FF>" + escape(target.name()) + "</#FF55FF>",
                                        List.of("<gray>Select report type", "<gray>Click to continue")),
                                target.uuid() == null ? "report-name:" + target.name()
                                        : "report-target:" + target.uuid()));
                    }
                    openGuiEntries(player, GuiType.REPORT_PLAYERS, 0, entries,
                            "<#FF55FF>Report: Select Player</#FF55FF>");
                }));
    }

    private void addProxyReportTarget(Map<String, ReportTarget> targets, String rawValue,
                                      Map<UUID, String> known, Player reporter) {
        String value = rawValue.trim().replace("[", "").replace("]", "");
        if (value.isBlank()) return;
        for (String separator : List.of("=", ":", "|")) {
            int index = value.indexOf(separator);
            if (index <= 0 || index >= value.length() - 1) continue;
            String left = value.substring(0, index).trim();
            String right = value.substring(index + 1).trim();
            UUID uuid = parseUuid(left);
            if (uuid != null) {
                addReportTarget(targets, uuid, right, reporter);
                return;
            }
            uuid = parseUuid(right);
            if (uuid != null) {
                addReportTarget(targets, uuid, left, reporter);
                return;
            }
        }
        UUID uuid = parseUuid(value);
        if (uuid != null) {
            Player online = Bukkit.getPlayer(uuid);
            String name = online == null ? known.getOrDefault(uuid, uuid.toString()) : online.getName();
            addReportTarget(targets, uuid, name, reporter);
            return;
        }
        Player online = Bukkit.getPlayerExact(value);
        if (online != null) {
            addReportTarget(targets, online.getUniqueId(), online.getName(), reporter);
            return;
        }
        for (Map.Entry<UUID, String> entry : known.entrySet()) {
            if (entry.getValue().equalsIgnoreCase(value)) {
                addReportTarget(targets, entry.getKey(), entry.getValue(), reporter);
                return;
            }
        }
        addReportTarget(targets, null, value, reporter);
    }

    private UUID parseUuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private void addReportTarget(Map<String, ReportTarget> targets, UUID uuid, String name, Player reporter) {
        if (name == null || name.isBlank()
                || (uuid != null && uuid.equals(reporter.getUniqueId()))
                || name.equalsIgnoreCase(reporter.getName())) return;
        String key = uuid == null ? name.toLowerCase(Locale.ROOT) : uuid.toString();
        targets.put(key, new ReportTarget(uuid, name));
    }

    private void openReportType(Player player, String targetUuid, String targetName) {
        VoiceNationGuiHolder holder = new VoiceNationGuiHolder(GuiType.REPORT_TYPE,
                Map.of("targetUuid", targetUuid, "targetName", targetName));
        Inventory inventory = Bukkit.createInventory(holder, 27,
                cleanMiniMessage("<#FF55FF>Report: <white>" + escape(targetName)));
        holder.setInventory(inventory);
        fillFrame(inventory);
        inventory.setItem(11, item(Material.PAPER, "<#FF55FF>Chat Report",
                List.of("<gray>Report chat behavior")));
        inventory.setItem(15, item(Material.IRON_SWORD, "<#E03CE0>Gameplay Report",
                List.of("<gray>Report gameplay behavior")));
        inventory.setItem(22, item(Material.BARRIER, "<red>Cancel", List.of()));
        player.openInventory(inventory);
    }

    private void openReviewGui(Player player, int reportId, String reporter, String target,
                               String reason, String log) {
        VoiceNationGuiHolder holder = new VoiceNationGuiHolder(GuiType.REPORT_REVIEW,
                Map.of("reportId", reportId, "targetName", target));
        Inventory inventory = Bukkit.createInventory(holder, 27,
                cleanMiniMessage("<#FF55FF>Review Report</#FF55FF>"));
        holder.setInventory(inventory);
        fillFrame(inventory);
        inventory.setItem(4, item(Material.PAPER, "<#FF55FF>Report " + reportId + "</#FF55FF>",
                List.of("<gray>Reporter: <white>" + escape(reporter), "<gray>Target: <white>" + escape(target),
                        "<gray>Reason: <white>" + escape(reason),
                        "<gray>Chat log / Replay: <white>" + escape(log))));
        String[] categories = {"chat_minor", "toxicity", "advertising", "bugusing", "cheating", "ban_evasion"};
        Material[] materials = {Material.PAPER, Material.SPIDER_EYE, Material.OAK_SIGN,
                Material.REDSTONE, Material.IRON_SWORD, Material.ENDER_EYE};
        for (int i = 0; i < categories.length; i++) {
            inventory.setItem(10 + i, item(materials[i], "<#FF55FF>" + categories[i] + "</#FF55FF>",
                    List.of("<gray>Punish and close this report")));
        }
        inventory.setItem(16, item(Material.BARRIER, "<red>Deny Report (No Violation)</red>",
                List.of("<gray>Close this report without punishment")));
        player.openInventory(inventory);
    }

    private void openPartyGui(Player player, List<String> fields) {
        if (fields.isEmpty()) {
            messaging.sendCore(player, "PARTY_DATA_REQUEST", player.getUniqueId().toString());
            return;
        }
        boolean hasCoreState = fields.size() >= 3
                && (fields.get(1).equalsIgnoreCase("true") || fields.get(1).equalsIgnoreCase("false"));
        String leader = hasCoreState ? fields.get(0) : "";
        boolean privateMode = hasCoreState && Boolean.parseBoolean(fields.get(1));
        List<String> memberValues = hasCoreState && !fields.get(2).isBlank()
                ? List.of(fields.get(2).split(",")) : hasCoreState ? List.of() : fields;
        List<GuiEntry> members = new ArrayList<>();
        for (String value : memberValues) {
            if (value.isBlank()) continue;
            String memberName = value;
            ItemStack memberHead;
            try {
                UUID memberId = UUID.fromString(value);
                Player online = Bukkit.getPlayer(memberId);
                memberName = online != null ? online.getName() : database.cachedName(memberId);
                memberHead = playerHead(online == null ? Bukkit.getOfflinePlayer(memberId) : online,
                        "<#FF55FF>" + escape(memberName) + "</#FF55FF>", List.of("<gray>Party member"));
            } catch (IllegalArgumentException exception) {
                memberHead = item(Material.PLAYER_HEAD, "<#FF55FF>" + escape(memberName) + "</#FF55FF>",
                        List.of("<gray>Party member"));
            }
            members.add(new GuiEntry(memberHead, value));
        }
        renderPartyPage(player, members, 0, leader, privateMode);
    }

    private void renderPartyPage(Player player, List<GuiEntry> members, int page, String leader, boolean privateMode) {
        Map<String, Object> data = new HashMap<>();
        data.put("page", page);
        data.put("entries", members);
        data.put("leader", leader);
        data.put("private", privateMode);
        VoiceNationGuiHolder holder = new VoiceNationGuiHolder(GuiType.PARTY, data);
        Inventory inventory = Bukkit.createInventory(holder, 27, cleanMiniMessage("<#FF55FF>Party</#FF55FF>"));
        holder.setInventory(inventory);
        fillFrame(inventory);
        int start = page * 7;
        int visible = Math.min(7, Math.max(0, members.size() - start));
        int firstSlot = visible == 0 ? 13 : 13 - (visible - 1) / 2;
        for (int i = 0; i < visible; i++) inventory.setItem(firstSlot + i, members.get(start + i).item());
        if (page > 0) inventory.setItem(18, item(Material.ARROW, "<#FF55FF>Previous Page</#FF55FF>", List.of()));
        inventory.setItem(20, item(Material.LEVER, "<#FF55FF>Private Mode: "
                        + (privateMode ? "<green>Enabled" : "<red>Disabled"),
                List.of("<gray>Click to toggle party privacy")));
        inventory.setItem(22, item(Material.BARRIER, "<red>Close</red>", List.of()));
        inventory.setItem(24, item(Material.BARRIER, "<red>Leave Party</red>", List.of()));
        if (start + visible < members.size()) {
            inventory.setItem(26, item(Material.ARROW, "<#FF55FF>Next Page</#FF55FF>", List.of()));
        }
        player.openInventory(inventory);
    }

    public void handleGuiClick(Player player, VoiceNationGuiHolder holder, int slot, boolean shiftClick) {
        switch (holder.type()) {
            case NAVIGATOR, LOBBY_SELECTOR -> handleSelectorClick(player, holder, slot);
            case FRIENDS, PUNISH_PLAYERS, REPORT_PLAYERS -> handlePlayerListClick(player, holder, slot, shiftClick);
            default -> handleSpecialGuiClick(player, holder, slot);
        }
    }

    @SuppressWarnings("unchecked")
    private void handleSelectorClick(Player player, VoiceNationGuiHolder holder, int slot) {
        Map<String, Object> data = holder.data();
        int page = (int) data.get("page");
        List<Map<?, ?>> rows = (List<Map<?, ?>>) data.get("rows");
        if (slot == 22) {
            player.closeInventory();
        } else if (slot == 18 || slot == 26) {
            int nextPage = Math.max(0, page + (slot == 26 ? 1 : -1));
            EntryItem itemFactory = holder.type() == GuiType.NAVIGATOR ? this::navigatorItem : this::lobbyItem;
            openSelector(player, holder.type(), nextPage, rows, itemFactory);
        } else {
            int firstSlot = (int) data.get("firstSlot");
            int visible = Math.min(7, Math.max(0, rows.size() - page * 7));
            int index = page * 7 + slot - firstSlot;
            if (slot >= firstSlot && slot < firstSlot + visible && index < rows.size()) {
                messaging.connect(player, String.valueOf(rows.get(index).get("server")));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void handlePlayerListClick(Player player, VoiceNationGuiHolder holder, int slot, boolean shiftClick) {
        Map<String, Object> data = holder.data();
        int page = (int) data.get("page");
        List<GuiEntry> entries = (List<GuiEntry>) data.get("entries");
        if (slot == 40) {
            player.closeInventory();
            return;
        }
        if (slot == 36 || slot == 44) {
            int nextPage = Math.max(0, page + (slot == 44 ? 1 : -1));
            if (holder.type() == GuiType.FRIENDS) openFriends(player, nextPage);
            else openGuiEntries(player, holder.type(), nextPage, entries, String.valueOf(data.get("title")));
            return;
        }
        if (slot < 0 || slot >= 36) return;
        int index = page * 36 + slot;
        if (index >= entries.size()) return;
        String[] action = entries.get(index).action().split(":", 2);
        switch (holder.type()) {
            case FRIENDS -> handleFriendEntry(player, action[0], UUID.fromString(action[1]), shiftClick);
            case PUNISH_PLAYERS -> {
                UUID targetId = UUID.fromString(action[1]);
                Player target = Bukkit.getPlayer(targetId);
                if (target != null) openPunishGui(player, targetId.toString(), target.getName(),
                        (String) holder.data().get("reportId"));
            }
            case REPORT_PLAYERS -> {
                if (action[0].equals("report-name")) {
                    openReportType(player, "", action[1]);
                } else {
                    UUID targetId = UUID.fromString(action[1]);
                    Player target = Bukkit.getPlayer(targetId);
                    String targetName = target == null ? database.cachedName(targetId) : target.getName();
                    openReportType(player, targetId.toString(), targetName);
                }
            }
            default -> { }
        }
    }

    private void handleFriendEntry(Player player, String action, UUID targetId, boolean shiftClick) {
        String targetName = database.cachedName(targetId);
        if (action.equals("friend-online")) {
            Player target = Bukkit.getPlayer(targetId);
            if (target == null) {
                LobbyText.tell(player, config, "That friend is no longer online.");
                return;
            }
            messaging.runCoreCommand(player, "friend jump " + target.getName());
        } else if (action.equals("request")) {
            messaging.runCoreCommand(player, "friend " + (shiftClick ? "deny " : "accept ") + targetName);
            Bukkit.getScheduler().runTaskLater(plugin, () -> openFriends(player, 0), 5L);
        }
    }

    public void refreshLobbySelector() {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            Inventory inventory = viewer.getOpenInventory().getTopInventory();
            if (!(inventory.getHolder() instanceof VoiceNationGuiHolder holder)
                    || holder.type() != GuiType.LOBBY_SELECTOR) continue;
            @SuppressWarnings("unchecked")
            List<Map<?, ?>> rows = (List<Map<?, ?>>) holder.data().get("rows");
            int page = (int) holder.data().getOrDefault("page", 0);
            int firstSlot = (int) holder.data().get("firstSlot");
            int visible = Math.min(7, Math.max(0, rows.size() - page * 7));
            for (int i = 0; i < visible; i++) {
                inventory.setItem(firstSlot + i, lobbyItem(rows.get(page * 7 + i)));
            }
        }
    }

    public void handleCoreMessage(Player player, String command, List<String> fields) {
        switch (command) {
            case "OPEN_PUNISH_GUI" -> {
                String targetUuid = field(fields, 0, "");
                String targetName = field(fields, 1, "");
                String reportId = reportIdField(fields, 2);
                if (reportId == null && fields.size() > 2) reportId = fields.get(2);
                openPunishGui(player, targetUuid, targetName, reportId);
            }
            case "OPEN_PUNISH_REASON_GUI" -> {
                String targetName = field(fields, 0, "");
                String category = field(fields, 1, "");
                String thirdField = field(fields, 2, "");
                String reportId = normalizeReportId(thirdField);
                String duration = field(fields, 3, "");
                if (reportId == null && !thirdField.isBlank()) {
                    duration = thirdField;
                    reportId = reportIdField(fields, 3);
                }
                openPunishReasonGui(player, targetName, category, duration, reportId, false, null);
            }
            case "OPEN_DIRECT_PUNISH_REASON_GUI" -> {
                String targetName = field(fields, 0, "");
                String punishmentType = field(fields, 1, "").toUpperCase(Locale.ROOT);
                String duration = field(fields, 2, "");
                String category = field(fields, 3, "");
                String reportId = reportIdField(fields, 4);
                openPunishReasonGui(player, targetName, category, duration, reportId, true, punishmentType);
            }
            case "OPEN_REPORT_GUI" -> {
                TargetSelection target = targetSelection(fields);
                openReportGui(player, target.uuid(), target.name(),
                        fields.size() > 2 ? fields.subList(2, fields.size()) : List.of());
            }
            case "OPEN_REPORT_REVIEW_GUI" -> openReportReviewMessage(player, fields);
            case "OPEN_FRIEND_GUI" -> openFriends(player, 0);
            case "OPEN_PARTY_GUI", "PARTY_DATA_RESPONSE" -> openPartyGui(player, fields);
            default -> { }
        }
    }

    private void openReportReviewMessage(Player player, List<String> fields) {
        String reportIdText = normalizeReportId(field(fields, 0, ""));
        if (reportIdText == null) {
            plugin.getLogger().warning("Ignoring report review with invalid reportId in payload: " + fields);
            return;
        }
        int reportId = Integer.parseInt(reportIdText);
        if (fields.size() >= 5) {
            openReviewGui(player, reportId, field(fields, 1, "Unknown"),
                    field(fields, 2, "Unknown"), field(fields, 3, "No reason provided"),
                    field(fields, 4, "No log / replay ID"));
            return;
        }
        if (fields.size() >= 2) {
            openReviewGui(player, reportId, "Unknown", field(fields, 1, "Unknown"),
                    "No reason provided", "No log / replay ID");
            return;
        }
        if (database == null) {
            openReviewGui(player, reportId, "Unknown", "Unknown",
                    "No reason provided", "No log / replay ID");
            return;
        }
        database.findReport(Integer.toString(reportId)).thenAccept(report -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) return;
            if (report == null) {
                openReviewGui(player, reportId, "Unknown", "Unknown",
                        "No reason provided", "No log / replay ID");
                return;
            }
            openReviewGui(player, reportId,
                    reportValue(report, "reporter_name", "reporter", "reporter_uuid", "created_by"),
                    reportValue(report, "target_name", "target", "target_uuid", "reported_player"),
                    reportValue(report, "reason", "description", "category", "type"),
                    reportValue(report, "chat_log", "chatlog", "replay_id", "log_id"));
        })).exceptionally(error -> {
            plugin.getLogger().log(Level.WARNING, "Could not load report " + reportId, error);
            Bukkit.getScheduler().runTask(plugin, () ->
                    LobbyText.tell(player, config, "The report could not be loaded."));
            return null;
        });
    }

    private TargetSelection targetSelection(List<String> fields) {
        String first = field(fields, 0, "").trim();
        String second = field(fields, 1, "").trim();
        UUID firstId = parseUuid(first);
        UUID secondId = parseUuid(second);
        if (firstId != null) return new TargetSelection(first, secondId == null ? second : "");
        if (secondId != null) return new TargetSelection(second, first);
        if (!first.isBlank()) return new TargetSelection("", first);
        return new TargetSelection("", second);
    }

    private String reportIdField(List<String> fields, int preferredIndex) {
        return normalizeReportId(field(fields, preferredIndex, ""));
    }

    private void openSelector(Player player, GuiType type, int page, List<Map<?, ?>> rows, EntryItem itemFactory) {
        int pageSize = 7;
        int start = Math.max(0, page) * pageSize;
        int visible = Math.min(pageSize, Math.max(0, rows.size() - start));
        int firstSlot = visible == 0 ? 13 : 13 - (visible - 1) / 2;
        Map<String, Object> data = Map.of("page", page, "rows", rows, "firstSlot", firstSlot);
        VoiceNationGuiHolder holder = new VoiceNationGuiHolder(type, data);
        String title = type == GuiType.NAVIGATOR
                ? "<#FF55FF>Navigator</#FF55FF>" : "<#FF55FF>Lobby Selector</#FF55FF>";
        Inventory inventory = Bukkit.createInventory(holder, 27, cleanMiniMessage(title));
        holder.setInventory(inventory);
        fillFrame(inventory);
        for (int i = 0; i < visible; i++) inventory.setItem(firstSlot + i, itemFactory.create(rows.get(start + i)));
        if (page > 0) inventory.setItem(18, item(Material.ARROW, "<#FF55FF>Previous Page</#FF55FF>", List.of()));
        inventory.setItem(22, item(Material.BARRIER, "<red>Close</red>", List.of()));
        if (start + visible < rows.size()) {
            inventory.setItem(26, item(Material.ARROW, "<#FF55FF>Next Page</#FF55FF>", List.of()));
        }
        player.openInventory(inventory);
    }

    private void openGuiEntries(Player player, GuiType type, int page, List<GuiEntry> entries, String title) {
        openGuiEntries(player, type, page, entries, title, null);
    }

    private void openGuiEntries(Player player, GuiType type, int page, List<GuiEntry> entries, String title,
                                String reportId) {
        Map<String, Object> data = new HashMap<>();
        data.put("page", page);
        data.put("entries", entries);
        data.put("title", title);
        if (reportId != null && !reportId.isBlank()) data.put("reportId", reportId);
        VoiceNationGuiHolder holder = new VoiceNationGuiHolder(type, data);
        Inventory inventory = Bukkit.createInventory(holder, 45, cleanMiniMessage(title));
        holder.setInventory(inventory);
        int start = Math.max(0, page) * 36;
        for (int i = start; i < Math.min(entries.size(), start + 36); i++) {
            inventory.setItem(i - start, entries.get(i).item());
        }
        if (page > 0) inventory.setItem(36, item(Material.ARROW, "<#FF55FF>Previous Page</#FF55FF>", List.of()));
        inventory.setItem(40, item(Material.BARRIER, "<red>Close</red>", List.of()));
        if (start + 36 < entries.size()) {
            inventory.setItem(44, item(Material.ARROW, "<#FF55FF>Next Page</#FF55FF>", List.of()));
        }
        player.openInventory(inventory);
    }

    private void fillFrame(Inventory inventory) {
        ItemStack pane = item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        int rows = inventory.getSize() / 9;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            int row = slot / 9;
            int column = slot % 9;
            if (row == 0 || row == rows - 1 || column == 0 || column == 8) inventory.setItem(slot, pane.clone());
        }
    }

    private void handleSpecialGuiClick(Player player, VoiceNationGuiHolder holder, int slot) {
        switch (holder.type()) {
            case REWARDS -> {
                if (slot == 13) claimReward(player);
            }
            case PUNISH_CATEGORIES -> handlePunishCategoryClick(player, holder, slot);
            case REPORT_TYPE -> {
                if (slot == 11 || slot == 15) {
                    String type = slot == 11 ? "CHAT" : "GAMEPLAY";
                    openReportReasonGui(player, String.valueOf(holder.data().get("targetName")), type);
                } else if (slot == 22) {
                    player.closeInventory();
                }
            }
            case REPORT_REVIEW -> handleReportReviewClick(player, holder, slot);
            case PARTY -> handlePartyClick(player, holder, slot);
            default -> { }
        }
    }

    private void handlePunishCategoryClick(Player player, VoiceNationGuiHolder holder, int slot) {
        String[] categories = {"chat_minor", "toxicity", "advertising", "bugusing", "cheating", "ban_evasion"};
        if (slot >= 10 && slot < 10 + categories.length) {
            String reportId = String.valueOf(holder.data().getOrDefault("reportId", ""));
            openPunishReasonGui(player, String.valueOf(holder.data().get("targetName")),
                    categories[slot - 10], "", reportId, false, null);
        } else if (slot == 16) {
            handleReportDenyClick(player, holder);
        }
    }

    public void handleReportReviewClick(Player player, VoiceNationGuiHolder holder, int slot) {
        String id = normalizeReportId(holder.data().get("reportId"));
        if (slot < 10 || slot > 16) return;
        if (id == null) {
            plugin.getLogger().warning("Report review click ignored: holder has invalid reportId.");
            player.closeInventory();
            return;
        }
        if (slot == 16) {
            handleReportDenyClick(player, holder);
            return;
        }
        if (slot >= 10 && slot < 16) {
            String[] categories = {"chat_minor", "toxicity", "advertising", "bugusing", "cheating", "ban_evasion"};
            openPunishReasonGui(player, String.valueOf(holder.data().get("targetName")),
                    categories[slot - 10], "", id, false, null);
        }
    }

    public boolean hasPendingReasonSession(Player player) {
        return pendingReasonSessions.containsKey(player.getUniqueId());
    }

    public void handlePrepareAnvil(PrepareAnvilEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player)
                || !hasPendingReasonSession(player)) return;

        String renameText = event.getView().getRenameText();
        ItemStack result = new ItemStack(Material.PAPER);
        ItemMeta meta = result.getItemMeta();
        String resultName = renameText == null || renameText.isEmpty() ? " " : renameText;
        meta.displayName(Component.text(resultName).decoration(TextDecoration.ITALIC, false));
        result.setItemMeta(meta);
        event.setResult(result);
        event.getView().setRepairCost(0);
    }

    public void handleReasonOutputClick(Player player, String reason) {
        PendingReasonSession session = pendingReasonSessions.get(player.getUniqueId());
        if (session == null) return;
        String trimmedReason = reason == null ? "" : reason.trim();
        if (trimmedReason.isBlank() || trimmedReason.equalsIgnoreCase(REASON_PLACEHOLDER)) {
            player.sendMessage(cleanMiniMessage(
                    "<red>Please type a reason in the text field above first."));
            return;
        }
        if (!pendingReasonSessions.remove(player.getUniqueId(), session)) return;
        if (session.reportType() != null) {
            messaging.sendReport(player, session.targetName(), session.reportType(), trimmedReason);
        } else {
            sendPunishment(player, session, trimmedReason);
        }
        InventoryView openView = player.getOpenInventory();
        if (openView.getTopInventory().getType() == org.bukkit.event.inventory.InventoryType.ANVIL) {
            openView.getTopInventory().clear();
        }
        player.closeInventory();
    }

    public void handlePunishReasonClose(Player player, Inventory inventory) {
        if (pendingReasonSessions.remove(player.getUniqueId()) != null) inventory.clear();
    }

    public void handleReportDenyClick(Player player, VoiceNationGuiHolder holder) {
        String reportId = normalizeReportId(holder.data().get("reportId"));
        if (reportId != null) {
            messaging.sendReportDenied(player, reportId);
            player.closeInventory();
            return;
        }
        if (holder.data().containsKey("reportId")) {
            plugin.getLogger().warning("Report denial ignored: holder has invalid reportId.");
            player.closeInventory();
            return;
        }
        player.closeInventory();
        LobbyText.tell(player, config, "No punishment applied.");
    }

    private void sendPunishment(Player player, PendingReasonSession session, String evidence) {
        String normalizedReportId = normalizeReportId(session.reportId());
        if (normalizedReportId != null) {
            messaging.sendReportPunished(player, normalizedReportId, session.category(), evidence);
            return;
        }
        if (session.directMode()) {
            String escapedEvidence = evidence.replace("\\", "\\\\").replace("\"", "\\\"");
            String type = session.punishmentType().toLowerCase(Locale.ROOT);
            String command = type.equals("warn")
                    ? "warn " + session.targetName() + " " + session.category()
                    : type + " " + session.targetName() + " " + session.duration() + " " + session.category();
            messaging.runCoreCommand(player, command + " \"" + escapedEvidence + "\"");
            return;
        }
        messaging.sendPunishment(player, session.targetName(), session.category(), evidence);
    }

    private String normalizeReportId(Object value) {
        if (value == null) return null;
        String reportId = value.toString().trim();
        reportId = reportId.replaceFirst("(?i)^report\\s*(?:id\\s*)?[:#]?\\s*", "");
        if (reportId.startsWith("#")) reportId = reportId.substring(1).trim();
        try {
            int numericId = Integer.parseInt(reportId);
            return numericId > 0 ? Integer.toString(numericId) : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private void handlePartyClick(Player player, VoiceNationGuiHolder holder, int slot) {
        Map<String, Object> data = holder.data();
        List<GuiEntry> entries = (List<GuiEntry>) data.get("entries");
        int page = (int) data.get("page");
        if (slot == 18 || slot == 26) {
            renderPartyPage(player, entries, Math.max(0, page + (slot == 26 ? 1 : -1)),
                    String.valueOf(data.get("leader")), (boolean) data.get("private"));
        } else if (slot == 20) {
            boolean privateMode = !(boolean) data.getOrDefault("private", false);
            data.put("private", privateMode);
            holder.getInventory().setItem(20, item(Material.LEVER, "<#FF55FF>Private Mode: "
                            + (privateMode ? "<green>Enabled" : "<red>Disabled"),
                    List.of("<gray>Click to change party privacy")));
            messaging.runCoreCommand(player, "party private");
            Bukkit.getScheduler().runTaskLater(plugin,
                    () -> messaging.sendCore(player, "PARTY_DATA_REQUEST", player.getUniqueId().toString()), 5L);
        } else if (slot == 24) {
            messaging.runCoreCommand(player, "party leave");
            player.closeInventory();
        } else if (slot == 22) {
            player.closeInventory();
        }
    }

    private void claimReward(Player player) {
        database.claimReward(player.getUniqueId()).thenAccept(result -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) return;
            if (!result.claimed()) {
                LobbyText.tell(player, config, "Your next reward is available in "
                        + LobbyText.formatDuration(result.remainingMillis()) + ".");
                openRewards(player);
                return;
            }
            for (String command : config.rewardCommands()) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.replace("%player%", player.getName())
                        .replace("%uuid%", player.getUniqueId().toString())
                        .replace("%streak%", Integer.toString(result.streak())));
            }
            player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.15f);
            LobbyText.tell(player, config, "Daily reward claimed. Your streak is " + result.streak() + ".");
            openRewards(player);
        })).exceptionally(error -> {
            plugin.getLogger().log(Level.WARNING, "Could not claim daily reward for " + player.getName(), error);
            Bukkit.getScheduler().runTask(plugin, () ->
                    LobbyText.tell(player, config, "Your reward could not be claimed."));
            return null;
        });
    }

    private void resolveReport(Player player, String id, String status) {
        int reportId;
        try {
            reportId = Integer.parseInt(id);
        } catch (NumberFormatException exception) {
            LobbyText.tell(player, config, "This report has an invalid ID.");
            return;
        }
        database.resolveReport(reportId, player.getName(), status).thenAccept(updated ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!updated && player.isOnline()) LobbyText.tell(player, config, "This report is already closed.");
                })).exceptionally(error -> {
            plugin.getLogger().log(Level.WARNING, "Could not resolve report " + reportId, error);
            Bukkit.getScheduler().runTask(plugin, () ->
                    LobbyText.tell(player, config, "The report could not be closed."));
            return null;
        });
    }

    private ItemStack navigatorItem(Map<?, ?> row) {
        return item(parseMaterial(String.valueOf(row.containsKey("material") ? row.get("material") : "GRASS_BLOCK"),
                        Material.GRASS_BLOCK),
                "<#FF55FF>" + escape(String.valueOf(row.get("name"))) + "</#FF55FF>",
                List.of("<gray>Server: <white>" + escape(String.valueOf(row.get("server"))),
                        "<gray>Click to connect"));
    }

    private ItemStack lobbyItem(Map<?, ?> row) {
        String server = String.valueOf(row.get("server"));
        int count = messaging.playerCount(server);
        return item(Material.NETHER_STAR, "<#FF55FF>" + escape(server) + "</#FF55FF>",
                List.of(count < 0 ? "<gray>Players: <white>Loading..." : "<gray>Players: <white>" + count,
                        "<gray>Click to connect"));
    }

    private ItemStack item(Material material, String name, List<String> lore) {
        return LobbyItems.item(material, name, lore);
    }

    private ItemStack playerHead(OfflinePlayer player, String name, List<String> lore) {
        return LobbyItems.playerHead(player, name, lore);
    }

    private Material parseMaterial(String name, Material fallback) {
        try {
            return Material.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            return fallback;
        }
    }

    private String reportValue(Map<String, Object> report, String... columns) {
        for (String column : columns) {
            Object value = report.get(column);
            if (value == null || value.toString().isBlank()) continue;
            try {
                UUID uuid = UUID.fromString(value.toString());
                return database.cachedName(uuid);
            } catch (IllegalArgumentException ignored) {
                return value.toString();
            }
        }
        return "Unknown";
    }

    private String field(List<String> values, int index, String fallback) {
        return index < values.size() ? values.get(index) : fallback;
    }

    private String escape(String input) {
        return LobbyText.escape(input);
    }

    private interface EntryItem {
        ItemStack create(Map<?, ?> row);
    }

    private record GuiEntry(ItemStack item, String action) {
    }

    private record FriendData(List<UUID> friends, List<Map<String, Object>> requests) {
    }

    private record TargetSelection(String uuid, String name) {
    }

    private record ReportTarget(UUID uuid, String name) {
    }

    private record PendingReasonSession(String targetName, String category, String duration,
                                        String reportId, boolean directMode, String punishmentType,
                                        String reportType) {
    }
}
