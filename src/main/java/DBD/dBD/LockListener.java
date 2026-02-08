package DBD.dBD;

import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;

public final class LockListener implements Listener {
    private final LockManager lockManager;
    private final RhythmPenaltyManager rhythm; // ✅ 추가

    public LockListener(LockManager lockManager, RhythmPenaltyManager rhythm) {
        this.lockManager = lockManager;
        this.rhythm = rhythm;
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
        if (!e.isSneaking()) return;

        // ✅ 리듬게임 중이면 쉬프트 언락 금지
        if (rhythm != null && rhythm.isInRhythm(e.getPlayer().getUniqueId())) {
            return;
        }

        lockManager.unlock(e.getPlayer());
    }
}
