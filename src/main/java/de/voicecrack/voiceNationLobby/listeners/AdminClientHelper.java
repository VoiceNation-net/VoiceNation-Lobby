package de.voicecrack.voiceNationLobby.listeners;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.logging.Level;

public final class AdminClientHelper implements Listener {
    private static final byte OP_PERMISSION_LEVEL_TWO = 26;
    private final JavaPlugin plugin;

    public AdminClientHelper(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!player.hasPermission("minecraft.command.gamemode")
                && !player.hasPermission("voicenation.lobby.build")) return;
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!plugin.isEnabled() || !player.isOnline()) return;
            try {
                sendPermissionLevelTwo(player);
            } catch (ReflectiveOperationException | RuntimeException exception) {
                plugin.getLogger().log(Level.WARNING,
                        "Could not enable the client gamemode switcher for " + player.getName() + ".", exception);
            }
        }, 2L);
    }

    private void sendPermissionLevelTwo(Player player) throws ReflectiveOperationException {
        Object serverPlayer = invokeNoArg(player, "getHandle");
        ClassLoader loader = serverPlayer.getClass().getClassLoader();
        Class<?> packetType = Class.forName(
                "net.minecraft.network.protocol.game.ClientboundEntityEventPacket", true, loader);
        Constructor<?> constructor = null;
        for (Constructor<?> candidate : packetType.getDeclaredConstructors()) {
            Class<?>[] parameters = candidate.getParameterTypes();
            if (parameters.length == 2 && parameters[0].isInstance(serverPlayer)
                    && (parameters[1] == byte.class || parameters[1] == Byte.class)) {
                constructor = candidate;
                break;
            }
        }
        if (constructor == null) throw new NoSuchMethodException("No entity-event packet constructor found.");
        constructor.setAccessible(true);
        Object packet = constructor.newInstance(serverPlayer, OP_PERMISSION_LEVEL_TWO);

        Object connection = readField(serverPlayer, "connection");
        Method send = null;
        for (Class<?> type = connection.getClass(); type != null && send == null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.getParameterCount() == 1
                        && method.getParameterTypes()[0].isAssignableFrom(packetType)) {
                    send = method;
                    break;
                }
            }
        }
        if (send == null) throw new NoSuchMethodException("No packet send method found on player connection.");
        send.setAccessible(true);
        send.invoke(connection, packet);
    }

    private Object invokeNoArg(Object target, String name) throws ReflectiveOperationException {
        Method method = target.getClass().getMethod(name);
        method.setAccessible(true);
        return method.invoke(target);
    }

    private Object readField(Object target, String name) throws ReflectiveOperationException {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                // Continue through server implementation superclasses.
            }
        }
        throw new NoSuchFieldException("No " + name + " field found on server player.");
    }
}
