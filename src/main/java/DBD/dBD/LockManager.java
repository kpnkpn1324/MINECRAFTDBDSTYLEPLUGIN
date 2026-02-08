package DBD.dBD;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;
import java.util.UUID;
import java.util.*;

public final class LockManager {




    // ✅ 현재 락된 플레이어 목록
    public Set<UUID> getLockedPlayers() {
        return new HashSet<>(locks.keySet());
    }

    // ✅ 플레이어가 락 상태인지
    public boolean isPlayerLocked(UUID playerId) {
        return locks.containsKey(playerId);
    }

    // ✅ 강제 언락(리듬게임 실패 시 호출용)
    public void forceUnlockPlayer(UUID playerId) {
        Player p = Bukkit.getPlayer(playerId);
        if (p != null) unlock(p);
        else locks.remove(playerId); // 오프라인이면 맵 정리만
    }



    // =========================
    // ✅ 위치 오프셋(플레이어가 서 있을 위치) - display 로컬 기준
    // =========================
    private Vector localPosOffsetSlot0 = new Vector(-0.5, 0.05, 0.6);
    // 슬롯1 "추가 오프셋"(slot0에 더해짐). 절대값으로 쓰고 싶으면 tick()에 주석 참고
    private Vector localPosOffsetSlot1Extra = new Vector(-0.1, 0.05, 1.6);

    // =========================
    // ✅ 시점 오프셋(플레이어가 "바라볼 지점") - display 로컬 기준 (슬롯별)
    // =========================
    private Vector localLookOffsetSlot0 = new Vector(0.0, 0.1, 0.9);
    private Vector localLookOffsetSlot1 = new Vector(0.0, 0.1, 1.9);

    private final Plugin plugin;

    // player -> lock
    private final Map<UUID, Lock> locks = new HashMap<>();

    // interaction -> [slot0, slot1]
    private final Map<UUID, UUID[]> slots = new HashMap<>();

    // interaction -> progress state (나갔다 들어와도 유지)
    private final Map<UUID, ProgressState> progressByInteraction = new HashMap<>();

    // ✅ 락 직후 가짜 쉬프트 이벤트 방지
    private final Map<UUID, Integer> unlockGraceTicks = new HashMap<>();

    private RhythmPenaltyManager rhythmManager;
    public void setRhythmManager(RhythmPenaltyManager rpm) {
        this.rhythmManager = rpm;
    }
    // =========================
    // ✅ 월드별 보스바 (progress_text 완료/전체 표시)
    // =========================
    private final Map<UUID, BossBar> worldBars = new HashMap<>();
    private int bossbarTick = 0; // 20틱마다 갱신

    public LockManager(Plugin plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    // =========================
    // ✅ setter/getter (명령어/GUI 연동용)
    // =========================
    public void setLocalPosOffsetSlot0(Vector v) { this.localPosOffsetSlot0 = v.clone(); }
    public void setLocalPosOffsetSlot1Extra(Vector v) { this.localPosOffsetSlot1Extra = v.clone(); }

    public void setLocalLookOffsetSlot0(Vector v) { this.localLookOffsetSlot0 = v.clone(); }
    public void setLocalLookOffsetSlot1(Vector v) { this.localLookOffsetSlot1 = v.clone(); }

    public Vector getLocalPosOffsetSlot0() { return localPosOffsetSlot0.clone(); }
    public Vector getLocalPosOffsetSlot1Extra() { return localPosOffsetSlot1Extra.clone(); }

    public Vector getLocalLookOffsetSlot0() { return localLookOffsetSlot0.clone(); }
    public Vector getLocalLookOffsetSlot1() { return localLookOffsetSlot1.clone(); }




    public boolean isInUnlockGrace(UUID playerId) {
        return unlockGraceTicks.containsKey(playerId);
    }

    // =========================
    // ✅ 태그 엔티티(루트 display 등) 찾기
    // =========================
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

    // ✅ 진행도 표시용 TextDisplay 찾기 (태그: progress_text)
    private TextDisplay findNearestTextDisplayTagged(Location center, String tag, double radius) {
        double r2 = radius * radius;
        TextDisplay best = null;
        double bestDist = Double.MAX_VALUE;

        for (Entity e : center.getWorld().getNearbyEntities(center, radius, radius, radius)) {
            if (!(e instanceof TextDisplay td)) continue;
            if (!td.getScoreboardTags().contains(tag)) continue;

            double d = td.getLocation().distanceSquared(center);
            if (d <= r2 && d < bestDist) {
                bestDist = d;
                best = td;
            }
        }
        return best;
    }

    // =========================
    // ✅ display 회전에 맞춰 로컬 벡터 회전 (스케일 미반영, 회전만)
    // =========================
    private static Vector rotateByDisplay(Display display, Vector local) {
        org.bukkit.util.Transformation t = display.getTransformation();

        org.joml.Quaternionf rot = new org.joml.Quaternionf(t.getLeftRotation());
        rot.mul(t.getRightRotation());

        org.joml.Vector3f v = new org.joml.Vector3f(
                (float) local.getX(),
                (float) local.getY(),
                (float) local.getZ()
        );
        rot.transform(v);

        return new Vector(v.x, v.y, v.z);
    }

    // =========================
    // ✅ from 위치가 to 위치를 바라보도록 yaw/pitch 설정
    // =========================
    private static void applyLookAt(Location from, Location to) {
        Vector dir = to.toVector().subtract(from.toVector());
        if (dir.lengthSquared() < 1e-6) return;

        double x = dir.getX();
        double y = dir.getY();
        double z = dir.getZ();

        float yaw = (float) Math.toDegrees(Math.atan2(-x, z));
        float pitch = (float) Math.toDegrees(Math.atan2(-y, Math.sqrt(x * x + z * z)));

        from.setYaw(yaw);
        from.setPitch(pitch);
    }

    // =========================
    // ✅ 완료 텍스트 판정 ("100%" / "100" / "100..." 허용)
    // =========================
    private static boolean isCompletedProgressText(TextDisplay td) {
        Component c = td.text();
        String plain = PlainTextComponentSerializer.plainText().serialize(c);
        if (plain == null) return false;

        String s = plain.trim();
        if (s.equals("100%") || s.equals("100")) return true;
        return s.startsWith("100");
    }

    // =========================
    // ✅ 월드별 보스바 갱신: done/total
    // =========================
    private void updateWorldBossBars() {
        Set<UUID> aliveWorlds = new HashSet<>();

        for (World w : Bukkit.getWorlds()) {
            aliveWorlds.add(w.getUID());

            int total = 0;
            int done = 0;

            for (TextDisplay td : w.getEntitiesByClass(TextDisplay.class)) {
                if (!td.getScoreboardTags().contains("progress_text")) continue;

                total++;
                if (isCompletedProgressText(td)) done++;
            }

            // 대상이 없으면 보스바 제거
            if (total <= 0) {
                BossBar old = worldBars.remove(w.getUID());
                if (old != null) old.removeAll();
                continue;
            }

            // 보스바 생성/획득
            BossBar bar = worldBars.computeIfAbsent(w.getUID(), id ->
                    Bukkit.createBossBar("0/0", BarColor.WHITE, BarStyle.SOLID)
            );

            bar.setTitle(done + "/" + total);

            double prog = (double) done / (double) total;
            if (prog < 0) prog = 0;
            if (prog > 1) prog = 1;
            bar.setProgress(prog);

            bar.setColor((done >= total) ? BarColor.GREEN : BarColor.WHITE);

            // ✅ 해당 월드 플레이어에게만 표시
            Set<UUID> shouldHave = new HashSet<>();
            for (Player p : w.getPlayers()) {
                shouldHave.add(p.getUniqueId());
                if (!bar.getPlayers().contains(p)) bar.addPlayer(p);
            }

            // 다른 월드로 간 플레이어 제거
            for (Player p : new ArrayList<>(bar.getPlayers())) {
                if (p == null || !p.isOnline() || !shouldHave.contains(p.getUniqueId())) {
                    bar.removePlayer(p);
                }
            }
        }

        // 언로드된 월드 정리
        Iterator<Map.Entry<UUID, BossBar>> it = worldBars.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, BossBar> e = it.next();
            if (!aliveWorlds.contains(e.getKey())) {
                e.getValue().removeAll();
                it.remove();
            }
        }
    }

    // =========================
    // ✅ lock / unlock (프로젝트 전용)
    // =========================
    public void lock(Player player, Interaction interaction) {
        UUID p = player.getUniqueId();
        UUID i = interaction.getUniqueId();

        // ✅ 이미 100% 완료면 진입 금지
        ProgressState ps0 = progressByInteraction.get(i);
        if (ps0 != null && ps0.progress >= 100) {
            player.sendMessage("§a이미 해킹완료된 컴퓨터입니다.");
            return;
        }

// (보강) progressState가 아직 없을 때도, progress_text가 100%면 막기
        TextDisplay td0 = findNearestTextDisplayTagged(interaction.getLocation(), "progress_text", 6.0);
        if (td0 != null && isCompletedProgressText(td0)) {
            player.sendMessage("§a이미 해킹완료된 컴퓨터입니다.");
            return;
        }

        // ✅ 이미 락 상태면(어딘가에 고정중이면) 다시 lock 시도 무시
        if (locks.containsKey(p)) {
            return;
        }

        unlock(player); // 플레이어가 다른 곳에 lock 중이면 해제
        unlockGraceTicks.put(p, 10);

        UUID[] arr = slots.computeIfAbsent(i, k -> new UUID[2]);

        int slot = -1;
        if (arr[0] == null) slot = 0;
        else if (arr[1] == null) slot = 1;

        if (slot == -1) {
            player.sendMessage("이미 2명이 해킹중입니다");
            return;
        }

        // ✅ 루트 display 찾기 (project_root 전용)
        Entity root = findNearestTagged(interaction.getLocation(), "project_root", 6.0);
        if (!(root instanceof Display)) {
            player.sendMessage("루트 block_display(project_root)를 못 찾음");
            return;
        }

        // ✅ interaction 진행 상태 가져오기(없으면 생성) -> 나갔다 들어와도 유지
        ProgressState ps = progressByInteraction.computeIfAbsent(i, k -> new ProgressState());

        // ✅ progress_text 텍스트 연결 + 현재 진행도 표시(초기화 X)
        TextDisplay td = findNearestTextDisplayTagged(interaction.getLocation(), "progress_text", 6.0);
        if (td != null) {
            ps.textUuid = td.getUniqueId();
            NamedTextColor c = (ps.progress >= 100) ? NamedTextColor.GREEN : NamedTextColor.WHITE;
            td.text(Component.text(ps.progress + "%", c));
        }

        arr[slot] = p;
        locks.put(p, new Lock(i, root.getUniqueId(), slot));

        //player.sendMessage("고정됨 (슬롯 " + (slot + 1) + ")");
    }

    public void unlock(Player player) {
        UUID p = player.getUniqueId();
        Lock lock = locks.remove(p);
        if (lock == null) return;

        UUID[] arr = slots.get(lock.interactionUuid);
        if (arr != null) {
            if (Objects.equals(arr[0], p)) arr[0] = null;
            if (Objects.equals(arr[1], p)) arr[1] = null;
            if (arr[0] == null && arr[1] == null) slots.remove(lock.interactionUuid);
        }

        //player.sendMessage("고정 해제됨");
    }

    // =========================
    // ✅ tick: TP 고정 + 진행도(+2/초, 2명=1.5배) + 100% 완료 처리
    // =========================
    private void tick() {
        // grace tick 감소
        Iterator<Map.Entry<UUID, Integer>> it2 = unlockGraceTicks.entrySet().iterator();
        while (it2.hasNext()) {
            Map.Entry<UUID, Integer> e = it2.next();
            int v = e.getValue() - 1;
            if (v <= 0) it2.remove();
            else e.setValue(v);
        }

        // interaction별 현재 lock 인원수(2명이면 1.5배)
        Map<UUID, Integer> countByInteraction = new HashMap<>();
        for (Lock l : locks.values()) {
            countByInteraction.merge(l.interactionUuid, 1, Integer::sum);
        }

        Set<UUID> progressed = new HashSet<>();
        Set<UUID> completedInteractions = new HashSet<>();

        Iterator<Map.Entry<UUID, Lock>> it = locks.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Lock> entry = it.next();
            UUID playerId = entry.getKey();
            Lock lock = entry.getValue();

            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline()) { it.remove(); continue; }

            Entity tEnt = Bukkit.getEntity(lock.lookTargetUuid);
            if (!(tEnt instanceof Display display) || display.isDead()) { it.remove(); continue; }

            Location displayLoc = display.getLocation().clone();

            Vector localPos = localPosOffsetSlot0.clone();
            if (lock.slot == 1) localPos.add(localPosOffsetSlot1Extra);

            Location base = displayLoc.clone().add(rotateByDisplay(display, localPos));

            Vector localLook = (lock.slot == 1)
                    ? localLookOffsetSlot1.clone()
                    : localLookOffsetSlot0.clone();

            Location lookAt = displayLoc.clone().add(rotateByDisplay(display, localLook));
            applyLookAt(base, lookAt);

            if (player.isInsideVehicle()) player.leaveVehicle();
            player.teleport(base);
            player.setRotation(base.getYaw(), base.getPitch());

            // 진행도: interaction별로 1회만
            if (progressed.add(lock.interactionUuid)) {
                if (rhythmManager != null && rhythmManager.isInRhythm(playerId)) {
                    continue;
                }

                ProgressState ps = progressByInteraction.get(lock.interactionUuid);
                if (ps != null && ps.progress < 100) {
                    ps.tickCounter++;
                    if (ps.tickCounter >= 20) { // 1초
                        ps.tickCounter = 0;

                        int count = countByInteraction.getOrDefault(lock.interactionUuid, 1);
                        int add = (count >= 2) ? 3 : 2; // ✅ 2명=1.5배

                        ps.progress = Math.min(100, ps.progress + add);

                        if (ps.textUuid != null) {
                            Entity te = Bukkit.getEntity(ps.textUuid);
                            if (te instanceof TextDisplay td) {
                                td.text(Component.text(ps.progress + "%", NamedTextColor.WHITE));
                            }
                        }

                        if (ps.progress >= 100) {
                            if (ps.textUuid != null) {
                                Entity te = Bukkit.getEntity(ps.textUuid);
                                if (te instanceof TextDisplay td) {
                                    td.text(Component.text("100%", NamedTextColor.GREEN));
                                }
                            }
                            completedInteractions.add(lock.interactionUuid);
                        }
                    }
                }
            }
        }

        for (UUID interactionUuid : completedInteractions) {
            UUID[] arr = slots.get(interactionUuid);
            if (arr != null) {
                for (UUID pid : arr) {
                    if (pid == null) continue;
                    Player p = Bukkit.getPlayer(pid);
                    if (p != null && p.isOnline()) {
                        unlock(p);
                    } else {
                        locks.remove(pid);
                    }
                }
            }

            ProgressState ps = progressByInteraction.get(interactionUuid);
            if (ps != null) {
                ps.progress = 100;
                ps.tickCounter = 0;
            }
        }

        // 보스바는 1초마다 갱신
        bossbarTick++;
        if (bossbarTick >= 20) {
            bossbarTick = 0;
            updateWorldBossBars();
        }
    }

    // =========================
    // 데이터 클래스들
    // =========================
    private static final class Lock {
        final UUID interactionUuid;
        final UUID lookTargetUuid;
        final int slot;

        Lock(UUID interactionUuid, UUID lookTargetUuid, int slot) {
            this.interactionUuid = interactionUuid;
            this.lookTargetUuid = lookTargetUuid;
            this.slot = slot;
        }
    }

    private static final class ProgressState {
        int progress = 0;
        int tickCounter = 0;
        UUID textUuid = null;
    }

    // 플레이어가 lock된 interaction UUID 얻기
    public UUID getInteractionOfPlayer(UUID playerId) {
        Lock l = locks.get(playerId);
        return (l == null) ? null : l.interactionUuid;
    }

    // 특정 interaction에 lock된 모든 플레이어 UUID
    public Set<UUID> getPlayersLockedToInteraction(UUID interactionUuid) {
        Set<UUID> out = new HashSet<>();
        for (Map.Entry<UUID, Lock> e : locks.entrySet()) {
            if (e.getValue().interactionUuid.equals(interactionUuid)) {
                out.add(e.getKey());
            }
        }
        return out;
    }
}
