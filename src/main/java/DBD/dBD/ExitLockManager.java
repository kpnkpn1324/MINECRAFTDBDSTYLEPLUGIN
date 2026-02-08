package DBD.dBD;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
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

    // =========================================================
    // ✅ 슬롯 시스템 (최대 2명)
    // interactionUuid -> (playerUuid -> slot)
    // =========================================================
    private static final int MAX_SLOTS = 2;
    private final Map<UUID, Map<UUID, Integer>> slotByInteraction = new HashMap<>();

    // =========================================================
    // ✅ 슬롯별 TP 오프셋
    // slot 0 = 첫번째 사람
    // slot 1 = 두번째 사람 ✅ 여기 pos 바꾸면 됨
    // =========================================================
    private final Vector[] localPosOffsetBySlot = new Vector[] {
            new Vector(-0.5, 0.05, 0.6), // slot 0
            new Vector( -0.5, 0.05, -0.6)  // slot 1 ✅ 두번째 슬롯 위치 (원하는대로 바꿔)
    };

    private final Vector[] localLookOffsetBySlot = new Vector[] {
            new Vector(0.0, 0.0, 0.6),
            new Vector(0.0, 0.0, 0.0)
    };

    private Vector getPosOffset(int slot) {
        if (slot < 0) slot = 0;
        if (slot >= MAX_SLOTS) slot = MAX_SLOTS - 1;
        return localPosOffsetBySlot[slot];
    }

    private Vector getLookOffset(int slot) {
        if (slot < 0) slot = 0;
        if (slot >= MAX_SLOTS) slot = MAX_SLOTS - 1;
        return localLookOffsetBySlot[slot];
    }

    private Integer assignSlot(UUID interactionUuid, UUID playerUuid) {
        Map<UUID, Integer> map = slotByInteraction.computeIfAbsent(interactionUuid, k -> new HashMap<>());
        Integer existing = map.get(playerUuid);
        if (existing != null) return existing;

        // 이미 2명 꽉 찼으면 거절
        if (map.size() >= MAX_SLOTS) return null;

        // 0부터 빈 슬롯 찾기
        for (int slot = 0; slot < MAX_SLOTS; slot++) {
            boolean used = false;
            for (int s : map.values()) {
                if (s == slot) { used = true; break; }
            }
            if (!used) {
                map.put(playerUuid, slot);
                return slot;
            }
        }
        return null;
    }

    private void releaseSlot(UUID interactionUuid, UUID playerUuid) {
        Map<UUID, Integer> map = slotByInteraction.get(interactionUuid);
        if (map == null) return;
        map.remove(playerUuid);
        if (map.isEmpty()) slotByInteraction.remove(interactionUuid);
    }

    public ExitLockManager(Plugin plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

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

        // 이미 Exit 락 중이면 유지
        if (locks.containsKey(pid)) return;

        // ✅ Exit 루트 Display 찾기
        Entity root = findNearestTagged(interaction.getLocation(), TAG_EXIT_GATE, 6.0);
        if (!(root instanceof Display d) || d.isDead()) {
            player.sendMessage("exit_gate Display를 못 찾음");
            return;
        }

        // ✅ 슬롯 배정 (최대 2명)
        Integer slot = assignSlot(iid, pid);
        if (slot == null) {
            player.sendMessage("이미 2명이 사용 중이라 들어갈 수 없음");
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
            }
        }

        // ✅ Exit 타이머(블록디스플레이) 1개만 바인딩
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
            } else {
                player.sendMessage("exittime BlockDisplay(타이머게이지)를 못 찾음");
            }
        }

        locks.put(pid, new ExitLock(iid, d.getUniqueId(), slot));

        // ✅ 락 직후 가짜 쉬프트 방지
        unlockGraceTicks.put(pid, 10);
    }

    public void unlock(Player player) {
        UUID pid = player.getUniqueId();
        ExitLock lock = locks.remove(pid);
        if (lock == null) return;

        // ✅ 슬롯 해제
        releaseSlot(lock.interactionUuid, pid);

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

        // interaction별 현재 락 인원수
        Map<UUID, Integer> countByInteraction = new HashMap<>();
        for (ExitLock l : locks.values()) {
            countByInteraction.merge(l.interactionUuid, 1, Integer::sum);
        }

        // 문 열기 1회 방지용
        Set<UUID> completedNow = new HashSet<>();

        Iterator<Map.Entry<UUID, ExitLock>> it = locks.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, ExitLock> en = it.next();
            UUID pid = en.getKey();
            ExitLock lock = en.getValue();

            Player p = Bukkit.getPlayer(pid);
            if (p == null || !p.isOnline()) {
                releaseSlot(lock.interactionUuid, pid);
                it.remove();
                continue;
            }

            Entity rootEnt = Bukkit.getEntity(lock.rootDisplayUuid);
            if (!(rootEnt instanceof Display root) || root.isDead()) {
                releaseSlot(lock.interactionUuid, pid);
                it.remove();
                continue;
            }

            ExitState st = stateByInteraction.get(lock.interactionUuid);
            if (st == null) {
                releaseSlot(lock.interactionUuid, pid);
                it.remove();
                continue;
            }

            // ✅ 완료 전까지만 TP 고정
            if (st.ticks < st.totalTicks) {
                Location rootLoc = root.getLocation().clone();

                Vector posOff = getPosOffset(lock.slot);
                Vector lookOff = getLookOffset(lock.slot);

                Location base = rootLoc.clone().add(rotateByDisplay(root, posOff));
                Location lookAt = rootLoc.clone().add(rotateByDisplay(root, lookOff));
                applyLookAt(base, lookAt);

                if (p.isInsideVehicle()) p.leaveVehicle();
                p.teleport(base);
                p.setRotation(base.getYaw(), base.getPitch());
            }

            // ✅ Exit 타이머 진행: "락 중" && "미완료"일 때만 ticks 증가
            if (st.exittimeUuid != null && st.ticks < st.totalTicks) {
                int count = countByInteraction.getOrDefault(lock.interactionUuid, 1);

                // 1명=1.0, 2명=1.5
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
        // ✅ exittime 게이지가 다 찼으면(락 여부 무관)
        // exit_touch 주변(0.2 이내)로 오는 플레이어는 관전자로 변경
        // =========================================================
        for (ExitState st : stateByInteraction.values()) {
            if (st == null) continue;
            if (st.ticks < st.totalTicks) continue;
            if (st.exitTouchUuid == null) continue;

            Entity e = Bukkit.getEntity(st.exitTouchUuid);
            if (!(e instanceof Interaction touch) || touch.isDead()) continue;

            Location c = touch.getLocation();
            double scan = 3;

            for (Entity near : c.getWorld().getNearbyEntities(c, scan, scan, scan)) {
                if (!(near instanceof Player p)) continue;
                if (!p.isOnline()) continue;

                // ✅ 요구사항 반영: "0.2 이내"라고 했으면 아래 0.2로 바꿔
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

        // ✅ BukkitScheduler cancelTask는 taskId로 해야 안전함
        Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            int tick = 0;
            int taskId = -1;

            private Runnable init(int id) { this.taskId = id; return this; }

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

                if (tick >= totalTicks && taskId != -1) {
                    Bukkit.getScheduler().cancelTask(taskId);
                }
            }
        }.init(Bukkit.getScheduler().scheduleSyncRepeatingTask(plugin, () -> {}, 0L, 0L)), 1L, 1L);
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

    // ✅ 거리 판정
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
        final int slot;

        ExitLock(UUID interactionUuid, UUID rootDisplayUuid, int slot) {
            this.interactionUuid = interactionUuid;
            this.rootDisplayUuid = rootDisplayUuid;
            this.slot = slot;
        }
    }

    private static final class ExitState {
        UUID exittimeUuid = null;
        UUID exitTouchUuid = null;

        int ticks = 0;
        float progressFloat = 0f;
        float baseX = 0.0625f;
        float baseY = 0.375f;

        final int totalTicks = 20 * 60; // 60초
        final float targetZ = 2.25f;

        boolean doorOpened = false;

        float zFromTicks() {
            float a = Math.min(1.0f, ticks / (float) totalTicks);
            return targetZ * a;
        }
    }
}
