package DBD.dBD;

import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;

public final class LockListener implements Listener {
    private final LockManager lockManager;

    public LockListener(LockManager lockManager) {
        this.lockManager = lockManager;
    }

    @EventHandler
    public void onClick(PlayerInteractAtEntityEvent e) {
        if (!(e.getRightClicked() instanceof Interaction interaction)) return;
        if (!interaction.getScoreboardTags().contains("project_interaction")) return;

        Player player = e.getPlayer();
        lockManager.lock(player, interaction);
        e.setCancelled(true);
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent e) {
        if (!e.isSneaking()) return; // 쉬프트 눌렀을 때만
        lockManager.unlock(e.getPlayer());
    }
}