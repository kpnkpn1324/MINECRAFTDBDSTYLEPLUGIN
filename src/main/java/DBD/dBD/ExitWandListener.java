package DBD.dBD;

import org.bukkit.Material;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;

public final class ExitWandListener implements Listener {

    private final ExitAreaManager areas;

    // ✅ 닿음 감지용 태그 (우클릭용 exit_interaction과 분리)
    private static final String TAG_TOUCH = "exit_touch";

    // ✅ 생성 타일 간격(클수록 적게 생성됨)
    private static final double TILE = 2.0;

    public ExitWandListener(ExitAreaManager areas) {
        this.areas = areas;
    }

    private boolean isWand(ItemStack item) {
        return item != null && item.getType() == Material.BLAZE_ROD; // 네 직업 아이템이면 여기만 바꿔
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onUse(PlayerInteractEvent e) {
        if (!isWand(e.getItem())) return;

        Player p = e.getPlayer();
        Action a = e.getAction();

        // ✅ Pos1
        if (a == Action.LEFT_CLICK_BLOCK && e.getClickedBlock() != null) {
            e.setCancelled(true);
            areas.setPos1(p, e.getClickedBlock().getLocation());
            p.sendMessage("§a[Exit] Pos1: §f" + fmt(areas.getPos1(p)));
            return;
        }

        // ✅ Pos2 + 즉시 생성
        if (a == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null) {
            e.setCancelled(true);
            areas.setPos2(p, e.getClickedBlock().getLocation());
            p.sendMessage("§a[Exit] Pos2: §f" + fmt(areas.getPos2(p)));

            // Pos1 없으면 생성 못 함
            if (!areas.hasBoth(p)) {
                p.sendMessage("§c[Exit] Pos1부터 먼저 찍어야 함");
                return;
            }

            Location l1 = areas.getPos1(p);
            Location l2 = areas.getPos2(p);
            if (!l1.getWorld().equals(l2.getWorld())) {
                p.sendMessage("§c[Exit] Pos1/Pos2가 다른 월드임");
                return;
            }

            int created = createTouchInteractions(l1, l2);
            p.sendMessage("§a[Exit] 닿음 감지 Interaction 생성: §f" + created + "개 §7(tag=" + TAG_TOUCH + ")");
        }
    }

    private int createTouchInteractions(Location l1, Location l2) {
        World w = l1.getWorld();

        // ✅ 월드 전체 exit_touch Interaction 싹 삭제
        int removed = 0;
        for (Interaction it : w.getEntitiesByClass(Interaction.class)) {
            if (!it.getScoreboardTags().contains(TAG_TOUCH)) continue;
            it.remove();
            removed++;
        }

        // (선택) 로그/메시지로 확인하고 싶으면:
        // Bukkit.getLogger().info("[Exit] removed exit_touch: " + removed);

        // ====== 여기부터 기존 생성 로직 그대로 ======

        int minX = Math.min(l1.getBlockX(), l2.getBlockX());
        int minY = Math.min(l1.getBlockY(), l2.getBlockY());
        int minZ = Math.min(l1.getBlockZ(), l2.getBlockZ());
        int maxX = Math.max(l1.getBlockX(), l2.getBlockX());
        int maxY = Math.max(l1.getBlockY(), l2.getBlockY());
        int maxZ = Math.max(l1.getBlockZ(), l2.getBlockZ());

        final float width = 1.0f;
        final float height = (maxY - minY) + 1.0f;
        final double centerY = minY;

        int created = 0;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                Location spawn = new Location(w, x + 0.5, centerY, z + 0.5);

                w.spawn(spawn, Interaction.class, it -> {
                    it.addScoreboardTag(TAG_TOUCH);
                    it.addScoreboardTag("exit_gate");
                    it.setInteractionWidth(width);
                    it.setInteractionHeight(height);
                    it.setResponsive(false);
                });

                created++;
            }
        }

        return created;
    }




    private static String fmt(Location l) {
        return l.getWorld().getName() + " " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ();
    }
}
