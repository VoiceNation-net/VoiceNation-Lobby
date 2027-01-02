package de.voicecrack.voiceNationLobby.util;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import de.voicecrack.voiceNationLobby.database.DatabaseManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.UUID;

public final class SkullBuilder {
    private SkullBuilder() {
    }

    public static void applySkin(SkullMeta meta, UUID uuid, String playerName, DatabaseManager database) {
        DatabaseManager.PlayerSkin skin = database.cachedPlayerSkin(uuid);
        if (skin != null) {
            PlayerProfile profile = playerName == null || playerName.isBlank()
                    ? Bukkit.createProfile(uuid) : Bukkit.createProfile(uuid, playerName);
            profile.setProperty(new ProfileProperty("textures", skin.value(), skin.signature()));
            meta.setPlayerProfile(profile);
            return;
        }

        Player online = Bukkit.getPlayer(uuid);
        if (online != null && online.getPlayerProfile().hasTextures()) {
            meta.setPlayerProfile(online.getPlayerProfile());
            return;
        }
        meta.setOwningPlayer(Bukkit.getOfflinePlayer(uuid));
    }
}
