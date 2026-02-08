package DBD.dBD;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.GameMode;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Vector3f;

import java.util.*;

public final class ExitLockManager {

    public float getProgressRatio(UUID interactionUuid) {
        ExitState st = stateByInteraction.get(interactionUuid);
        if (st == null) return 0f;
        return Math.min(1.0f, st.ticks / (float) st.totalTicks);
    }

    public boolean isInteractionLocked(UUID interactionUuid) {
        for (ExitLock l : locks.values()) {
            if (l.interactionUuid.equals(interactionUuid)) return true;
        }
        return false;
    }

    // ✅ Exit 전용 태그(컴퓨터랑 절대 공유 금지)
    public static final String TAG_EXIT_INTERACTION = "exit_interaction";
    public static final String TAG_EXIT_GATE = "exit_gate";
    public static final String TAG_EXIT_TIME = "exittime"; // 기존 exittime 말고 이걸로 바꿔라
    public static final String TAG_EXIT_TOUCH = "exit_touch";
    public static final String TAG_EXIT_DOOR = "door";

    private final Plugin plugin;

    // player -> lock
    private final Map<UUID, ExitLock> locks = new HashMap<>();
    // interaction -> state(저장)
    private final Map<UUID, ExitState> stateByInteraction = new HashMap<>();

    // ✅ 락 직후 가짜 쉬프트 이벤트 방지
    private final Map<UUID, Integer> unlockGraceTicks = new HashMap<>();

    // ===== TP 고정 오프셋(필요하면 네 값으로 조절) =====
    private Vector localPosOffset = new Vector(-0.5, 0.05, 0.6);
    private Vector localLookOffset = new Vector(0.0, 0, 0.6);

    public ExitLockManager(Plugin plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public boolean isExitLocked(Player p) {
        return locks.containsKey(p.getUniqueId());
    }

    public boolean isInUnlockGrace(Player p) {
        return unlockGraceTicks.containsKey(p.getUniqueId());
    }

    public void lock(Player player, Interaction interaction) {
        if (!interaction.getScoreboardTags().contains(TAG_EXIT_INTERACTION)) return;

        UUID pid = player.getUniqueId();
        UUID iid = interaction.getUniqueId();

        // 이미 Exit 락 중이면 유지(원하면 재락 정책 바꿀 수 있음)
        if (locks.containsKey(pid)) return;

        // ✅ Exit 루트 Display 찾기
        Entity root = findNearestTagged(interaction.getLocation(), TAG_EXIT_GATE, 6.0);
        if (!(root instanceof Display d) || d.isDead()) {
            player.sendMessage("exit_gate Display를 못 찾음");
            return;
        }

        ExitState st = stateByInteraction.computeIfAbsent(iid, k -> new ExitState());

        // ✅ exit_touch Interaction 1개 바인딩
        if (st.exitTouchUuid == null) {
            Entity te = findNearestTagged(interaction.getLocation(), TAG_EXIT_TOUCH, 10.0);
            if (te instanceof Interaction touch && !touch.isDead()) {
                st.exitTouchUuid = touch.getUniqueId();
            } else {
                player.sendMessage("exit_touch Interaction을 못 찾음");
                // exit_touch가 필수면 return; 로 바꿔도 됨
            }
        }

        // ✅ Exit 타이머(블록디스플레이) 1개만 바인딩(절대 다른 오브젝트 영향 X)
        if (st.exittimeUuid == null) {
            BlockDisplay bd = findNearestBlockDisplayTagged(interaction.getLocation(), TAG_EXIT_TIME, 10.0);
            if (bd != null) {
                st.exittimeUuid = bd.getUniqueId();

                // base X/Y 저장 + 기본 숨김(view_range=0)
                Transformation t = bd.getTransformation();
                Vector3f s = t.getScale();
                st.baseX = s.x;
                st.baseY = s.y;
                bd.setViewRange(0f);

                // 현재 ticks 기준으로 반영(저장된 상태 복원)
                applyZScale(bd, st.baseX, st.baseY, st.zFromTicks());
            }
        }

        locks.put(pid, new ExitLock(iid, d.getUniqueId()));

        // ✅ 락 직후 가짜 쉬프트 방지
        unlockGraceTicks.put(pid, 10);

        //player.sendMessage("Exit 락 진입");
    }

    public void unlock(Player player) {
        UUID pid = player.getUniqueId();
        ExitLock lock = locks.remove(pid);
        if (lock == null) return;

        // ✅ 이 interaction에 더 이상 락 걸린 사람이 없으면 게이지 처리
        if (!isInteractionLocked(lock.interactionUuid)) {
            ExitState st = stateByInteraction.get(lock.interactionUuid);
            if (st != null && st.exittimeUuid != null) {
                Entity te = Bukkit.getEntity(st.exittimeUuid);
                if (te instanceof BlockDisplay bd && !bd.isDead()) {
                    // 계속 보이게(원하면 0f로 숨겨도 됨)
                    bd.setViewRange(128f);
                    applyZScale(bd, st.baseX, st.baseY, st.zFromTicks());
                }
            }
        }

        //player.sendMessage("Exit 락 해제");
    }

    private void tick() {
        // grace tick 감소
        Iterator<Map.Entry<UUID, Integer>> itg = unlockGraceTicks.entrySet().iterator();
        while (itg.hasNext()) {
            Map.Entry<UUID, Integer> e = itg.next();
            int v = e.getValue() - 1;
            if (v <= 0) itg.remove();
            else e.setValue(v);
        }

        // interaction별 현재 락 인원수 (Exit도 멀티 가능)
        Map<UUID, Integer> countByInteraction = new HashMap<>();
        for (ExitLock l : locks.values()) {
            countByInteraction.merge(l.interactionUuid, 1, Integer::sum);
        }

        // 문 열기 1회 방지용(완료된 interaction에 대해 한번만)
        Set<UUID> completedNow = new HashSet<>();

        Iterator<Map.Entry<UUID, ExitLock>> it = locks.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, ExitLock> en = it.next();
            UUID pid = en.getKey();
            ExitLock lock = en.getValue();

            Player p = Bukkit.getPlayer(pid);
            if (p == null || !p.isOnline()) { it.remove(); continue; }

            Entity rootEnt = Bukkit.getEntity(lock.rootDisplayUuid);
            if (!(rootEnt instanceof Display root) || root.isDead()) { it.remove(); continue; }

            ExitState st = stateByInteraction.get(lock.interactionUuid);
            if (st == null) { it.remove(); continue; }

            // ✅ 완료 전까지만 TP 고정 (완료 후엔 자유 이동)
            if (st.ticks < st.totalTicks) {
                Location rootLoc = root.getLocation().clone();
                Location base = rootLoc.clone().add(rotateByDisplay(root, localPosOffset));
                Location lookAt = rootLoc.clone().add(rotateByDisplay(root, localLookOffset));
                applyLookAt(base, lookAt);

                if (p.isInsideVehicle()) p.leaveVehicle();
                p.teleport(base);
                p.setRotation(base.getYaw(), base.getPitch());
            }

            // ✅ Exit 타이머 진행: "락 중" && "미완료"일 때만 ticks 증가
            if (st.exittimeUuid != null && st.ticks < st.totalTicks) {
                int count = countByInteraction.getOrDefault(lock.interactionUuid, 1);

                // 1명=1.0, 2명 이상=1.5
                float mult = (count >= 2) ? 1.5f : 1.0f;

                st.progressFloat += mult;
                while (st.progressFloat >= 1.0f && st.ticks < st.totalTicks) {
                    st.progressFloat -= 1.0f;
                    st.ticks++;
                }

                Entity te = Bukkit.getEntity(st.exittimeUuid);
                if (te instanceof BlockDisplay bd && !bd.isDead()) {
                    bd.setViewRange(64f);
                    applyZScale(bd, st.baseX, st.baseY, st.zFromTicks());
                }
            }

            // ✅ 완료되면 문 열기(1회만)
            if (st.ticks >= st.totalTicks) {
                completedNow.add(lock.interactionUuid);
            }
        }

        // ✅ 완료된 interaction들에 대해 문 열기 실행
        for (UUID interactionUuid : completedNow) {
            openDoorSmoothly(interactionUuid);
        }

        // =========================================================
        // ✅ 핵심 요구사항:
        //   exittime 게이지가 다 찼으면(락 여부 무관)
        //   exit_touch 주변(0.2 이내)로 오는 플레이어는 관전자로 변경
        // =========================================================
        for (ExitState st : stateByInteraction.values()) {
            if (st == null) continue;
            if (st.ticks < st.totalTicks) continue;         // 게이지 다 찼을 때만
            if (st.exitTouchUuid == null) continue;         // exit_touch가 있어야 함

            Entity e = Bukkit.getEntity(st.exitTouchUuid);
            if (!(e instanceof Interaction touch) || touch.isDead()) continue;

            Location c = touch.getLocation();
            double scan = 3; // 주변 검색 범위(넉넉하게), 실제 판정은 0.2로 함

            for (Entity near : c.getWorld().getNearbyEntities(c, scan, scan, scan)) {
                if (!(near instanceof Player p)) continue;
                if (!p.isOnline()) continue;

                // ✅ 0.2 블럭 이내 판정(요구사항 그대로)ㄴ
                if (isNearTouch(p, st.exitTouchUuid, 1.2)) {
                    if (p.getGameMode() != GameMode.SPECTATOR) {
                        p.setGameMode(GameMode.SPECTATOR);
                    }
                }
            }
        }
    }

    private void openDoorSmoothly(UUID interactionUuid) {
        ExitState st = stateByInteraction.get(interactionUuid);
        if (st == null) return;

        if (st.doorOpened) return; // ✅ 1회만
        st.doorOpened = true;

        Entity te = (st.exittimeUuid != null) ? Bukkit.getEntity(st.exittimeUuid) : null;
        if (te == null) return;

        Location center = te.getLocation();

        List<BlockDisplay> doors = new ArrayList<>();
        for (Entity e : center.getWorld().getNearbyEntities(center, 16, 16, 16)) {
            if (e instanceof BlockDisplay bd && bd.getScoreboardTags().contains(TAG_EXIT_DOOR)) {
                doors.add(bd);
            }
        }
        if (doors.isEmpty()) return;

        final int totalTicks = 20 * 5; // 5초
        final float moveY = 10.5f;

        Map<UUID, Vector3f> startPos = new HashMap<>();
        for (BlockDisplay bd : doors) {
            Transformation t = bd.getTransformation();
            startPos.put(bd.getUniqueId(), new Vector3f(t.getTranslation()));
        }

        Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            int tick = 0;

            @Override
            public void run() {
                tick++;
                float alpha = Math.min(1f, tick / (float) totalTicks);

                for (BlockDisplay bd : doors) {
                    if (bd.isDead()) continue;

                    Transformation t = bd.getTransformation();
                    Vector3f start = startPos.get(bd.getUniqueId());
                    if (start == null) continue;

                    Vector3f newPos = new Vector3f(
                            start.x,
                            start.y + moveY * alpha,
                            start.z
                    );

                    bd.setTransformation(new Transformation(
                            newPos,
                            t.getLeftRotation(),
                            t.getScale(),
                            t.getRightRotation()
                    ));
                }

                if (tick >= totalTicks) {
                    Bukkit.getScheduler().cancelTask(this.hashCode());
                }
            }
        }, 1L, 1L);
    }

    // ======= helpers =======

    private Entity findNearestTagged(Location center, String tag, double radius) {
        double r2 = radius * radius;
        Entity best = null;
        double bestDist = Double.MAX_VALUE;

        for (Entity e : center.getWorld().getNearbyEntities(center, radius, radius, radius)) {
            if (!e.getScoreboardTags().contains(tag)) continue;
            double d = e.getLocation().distanceSquared(center);
            if (d <= r2 && d < bestDist) {
                bestDist = d;
                best = e;
            }
        }
        return best;
    }

    private BlockDisplay findNearestBlockDisplayTagged(Location center, String tag, double radius) {
        double r2 = radius * radius;
        BlockDisplay best = null;
        double bestDist = Double.MAX_VALUE;

        for (Entity e : center.getWorld().getNearbyEntities(center, radius, radius, radius)) {
            if (!(e instanceof BlockDisplay bd)) continue;
            if (!bd.getScoreboardTags().contains(tag)) continue;

            double d = bd.getLocation().distanceSquared(center);
            if (d <= r2 && d < bestDist) {
                bestDist = d;
                best = bd;
            }
        }
        return best;
    }

    private static Vector rotateByDisplay(Display display, Vector local) {
        Transformation t = display.getTransformation();
        org.joml.Quaternionf rot = new org.joml.Quaternionf(t.getLeftRotation());
        rot.mul(t.getRightRotation());

        org.joml.Vector3f v = new org.joml.Vector3f((float) local.getX(), (float) local.getY(), (float) local.getZ());
        rot.transform(v);
        return new Vector(v.x, v.y, v.z);
    }

    private static void applyLookAt(Location from, Location to) {
        Vector dir = to.toVector().subtract(from.toVector());
        if (dir.lengthSquared() < 1e-6) return;

        double x = dir.getX(), y = dir.getY(), z = dir.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-x, z));
        float pitch = (float) Math.toDegrees(Math.atan2(-y, Math.sqrt(x * x + z * z)));

        from.setYaw(yaw);
        from.setPitch(pitch);
    }

    private static void applyZScale(BlockDisplay bd, float baseX, float baseY, float z) {
        Transformation t = bd.getTransformation();
        bd.setTransformation(new Transformation(
                t.getTranslation(),
                t.getLeftRotation(),
                new Vector3f(baseX, baseY, z),
                t.getRightRotation()
        ));
    }

    // ✅ 거리 판정 (겹침 X) — radius는 0.2 넣으면 0.2칸 이내
    private boolean isNearTouch(Player p, UUID touchUuid, double radius) {
        Entity e = Bukkit.getEntity(touchUuid);
        if (!(e instanceof Interaction it) || it.isDead()) return false;

        if (!it.getScoreboardTags().contains(TAG_EXIT_TOUCH)) return false;
        if (!it.getWorld().equals(p.getWorld())) return false;

        double r2 = radius * radius;
        return it.getLocation().toVector().distanceSquared(p.getLocation().toVector()) <= r2;
    }

    private static final class ExitLock {
        final UUID interactionUuid;
        final UUID rootDisplayUuid;

        ExitLock(UUID interactionUuid, UUID rootDisplayUuid) {
            this.interactionUuid = interactionUuid;
            this.rootDisplayUuid = rootDisplayUuid;
        }
    }

    private static final class ExitState {
        UUID exittimeUuid = null;
        UUID exitTouchUuid = null;

        int ticks = 0;
        float progressFloat = 0f;
        float baseX = 0.0625f;
        float baseY = 0.375f;
        final int totalTicks = 20 * 60;  // 디버깅용 (원래 60초면 20*60)
        final float targetZ = 2.25f;

        boolean doorOpened = false; // ✅ 문 열기 1회 방지

        float zFromTicks() {
            float a = Math.min(1.0f, ticks / (float) totalTicks);
            return targetZ * a;
        }
    }
}
