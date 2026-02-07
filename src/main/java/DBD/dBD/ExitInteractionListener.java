package DBD.dBD;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;

public final class ExitInteractionListener implements Listener {

    private final ExitLockManager exit;

    public ExitInteractionListener(ExitLockManager exit) {
        this.exit = exit;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onClick(PlayerInteractAtEntityEvent e) {
        Entity clicked = e.getRightClicked();
        if (!(clicked instanceof Interaction it)) return;
        if (!it.getScoreboardTags().contains(ExitLockManager.TAG_EXIT_INTERACTION)) return;

        // ✅ 월드에 있는 컴퓨터(progress_text)가 전부 100%일 때만 탈출구 클릭 허용
        if (!allComputersCompleted(it.getWorld())) {
            e.setCancelled(true);
            e.getPlayer().sendMessage("§c아직 모든 컴퓨터가 100%가 아닙니다.");
            return;
        }

        // ✅ 조건 통과 -> Exit 락 진입
        exit.lock(e.getPlayer(), it);

        // ✅ 게이지(ExitTime) 표시만 보이게 (스케일/진행은 ExitLockManager가 전담)
        for (Entity near : it.getWorld().getNearbyEntities(it.getLocation(), 16, 16, 16)) {
            if (near instanceof BlockDisplay bd && bd.getScoreboardTags().contains(ExitLockManager.TAG_EXIT_TIME)) {
                bd.setViewRange(64f);
            }
        }
    }

    private static boolean allComputersCompleted(World w) {
        int total = 0;
        int done = 0;

        for (TextDisplay td : w.getEntitiesByClass(TextDisplay.class)) {
            if (!td.getScoreboardTags().contains("progress_text")) continue;
            total++;
            if (isCompletedProgressText(td)) done++;
        }

        // 컴퓨터가 아예 없으면(맵 세팅 실수 등) 소프트락 방지로 "허용" 처리
        if (total == 0) return true;

        return done >= total;
    }

    // "100%" / "100" / "100..." 허용
    private static boolean isCompletedProgressText(TextDisplay td) {
        Component c = td.text();
        String plain = PlainTextComponentSerializer.plainText().serialize(c);
        if (plain == null) return false;

        String s = plain.trim();
        return s.equals("100%") || s.equals("100") || s.startsWith("100");
    }
}
