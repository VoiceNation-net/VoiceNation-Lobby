package de.voicecrack.voiceNationLobby.managers;

import de.voicecrack.voiceNationLobby.config.LobbyConfig;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Lightable;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;

public final class LampAnimator {
    private final JavaPlugin plugin;
    private final LobbyConfig config;
    private long phase;
    private BukkitTask task;

    public LampAnimator(JavaPlugin plugin, LobbyConfig config) {
        this.plugin = plugin;
        this.config = config;
    }

    public void start() {
        if (!config.lampsEnabled() || config.lampColumns().isEmpty()) return;
        long period = config.lampStepTicks();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::animate, period, period);
    }

    public void stop() {
        if (task != null) task.cancel();
        task = null;
    }

    private void animate() {
        for (LobbyConfig.LampColumn column : config.lampColumns()) {
            World world = Bukkit.getWorld(column.world());
            if (world == null) continue;
            List<LampBlock> blocks = blocksBetween(column);
            LampBlock active = blocks.get((int) (phase % blocks.size()));
            for (LampBlock position : blocks) {
                Block block = world.getBlockAt(position.x(), position.y(), position.z());
                if (block.getBlockData() instanceof Lightable lightable) {
                    boolean lit = position.equals(active);
                    if (lightable.isLit() != lit) {
                        lightable.setLit(lit);
                        block.setBlockData(lightable, false);
                    }
                }
            }
        }
        phase++;
    }

    private List<LampBlock> blocksBetween(LobbyConfig.LampColumn column) {
        int deltaX = column.endX() - column.startX();
        int deltaY = column.endY() - column.startY();
        int deltaZ = column.endZ() - column.startZ();
        int steps = Math.max(Math.abs(deltaX), Math.max(Math.abs(deltaY), Math.abs(deltaZ)));
        if (steps == 0) return List.of(new LampBlock(column.startX(), column.startY(), column.startZ()));

        List<LampBlock> blocks = new ArrayList<>(steps + 1);
        for (int step = 0; step <= steps; step++) {
            blocks.add(new LampBlock(
                    column.startX() + (int) Math.round(deltaX * step / (double) steps),
                    column.startY() + (int) Math.round(deltaY * step / (double) steps),
                    column.startZ() + (int) Math.round(deltaZ * step / (double) steps)));
        }
        return blocks.stream().distinct().toList();
    }

    private record LampBlock(int x, int y, int z) {
    }
}
