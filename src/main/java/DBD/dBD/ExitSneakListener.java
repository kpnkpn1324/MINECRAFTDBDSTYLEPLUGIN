package DBD.dBD;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerToggleSneakEvent;

public final class ExitSneakListener implements Listener {

    private final ExitLockManager exit;

    public ExitSneakListener(ExitLockManager exit) {
        this.exit = exit;
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent e) {
        if (!e.isSneaking()) return;

        // ✅ Exit 락 중인 사람만 해제 (컴퓨터 락엔 영향 0)
        if (!exit.isExitLocked(e.getPlayer())) return;

        // ✅ 락 직후 가짜 이벤트 방지
        if (exit.isInUnlockGrace(e.getPlayer())) return;

        exit.unlock(e.getPlayer());
    }
}
