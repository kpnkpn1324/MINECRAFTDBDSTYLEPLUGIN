package DBD.dBD;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.*;

public final class RhythmPenaltyManager implements Listener {

    private final Plugin plugin;
    private final LockAdapter lock;
    private final Random rng = new Random();

    // =========================
    // 트리거 룰
    // =========================
    private static final int CHECK_PERIOD_TICKS = 20 * 10; // 5초
    private static final double TRIGGER_CHANCE = 0.7;     // 테스트용 100%
    private static final long COOLDOWN_MS = 6000;

    // =========================
    // 판정(ms)
    // =========================
    private static final int PERFECT = 90;
    private static final int GREAT   = 160;
    private static final int GOOD    = 230;

    // ✅ 시간초과(노트 지나가면 실패 처리). 너무 크면 "계속 남아있다가 시간초과" 느낌이 남
    private static final int AUTO_MISS_AFTER = GOOD + 200; // 430ms 추천

    // =========================
    // 노트 생성
    // =========================
    private static final int GAP_MIN = 700;
    private static final int GAP_MAX = 1000;
    private static final int GENERATE_AHEAD_MS = 1500;

    // =========================
    // UI
    // =========================
    private static final int UI_RANGE_MS = 800;
    private static final int NOTES_TO_CLEAR = 3;

    // =========================
    // FAIL 연출
    // =========================
    private static final int GLOW_FAIL_TICKS = 20 * 5; // 5초

    // =========================
    // 내부 타입
    // =========================
    private record Note(long timeMs) {}

    private static final class Session {
        final UUID playerId;
        final long startMs;
        final Deque<Note> notes = new ArrayDeque<>();
        long lastNoteMs = 0;
        int cleared = 0;

        Session(UUID playerId) {
            this.playerId = playerId;
            this.startMs = System.currentTimeMillis();
        }
    }

    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<UUID, Long> lastTriggerMs = new HashMap<>();

    public RhythmPenaltyManager(Plugin plugin, LockAdapter lock) {
        this.plugin = plugin;
        this.lock = lock;
    }

    public boolean isInRhythm(UUID playerId) {
        return sessions.containsKey(playerId);
    }

    // =========================
    // 시작
    // =========================
    public void start() {
        new BukkitRunnable() {
            int tick = 0;

            @Override public void run() {
                tick++;

                // ✅ UI/노트/타임아웃은 매틱
                tickSessions();

                // ✅ 트리거 체크는 5초마다
                if (tick < CHECK_PERIOD_TICKS) return;
                tick = 0;

                long now = System.currentTimeMillis();

                for (UUID pid : lock.getLockedPlayers()) {
                    if (sessions.containsKey(pid)) continue;
                    if (!lock.isLocked(pid)) continue;

                    // ✅ lock 직후 grace면 트리거 금지 (너 LockManager unlockGraceTicks)
                    if (lock.isInGrace(pid)) continue;

                    long last = lastTriggerMs.getOrDefault(pid, 0L);
                    if (now - last < COOLDOWN_MS) continue;
                    if (rng.nextDouble() > TRIGGER_CHANCE) continue;

                    Player p = Bukkit.getPlayer(pid);
                    if (p == null || !p.isOnline()) continue;

                    beginSession(p);
                    lastTriggerMs.put(pid, now);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void beginSession(Player p) {
        sessions.put(p.getUniqueId(), new Session(p.getUniqueId()));
        // 시작 사운드
        p.playSound(p.getLocation(),
                org.bukkit.Sound.BLOCK_NOTE_BLOCK_PLING,
                1.0f, 1.2f);

        p.sendTitle("§cRHYTHM!", "§e실패하면 §c들킴", 0, 25, 10);
    }

    // =========================
    // 틱 처리
    // =========================
    private void tickSessions() {
        long now = System.currentTimeMillis();
        Iterator<Session> it = sessions.values().iterator();

        while (it.hasNext()) {
            Session s = it.next();
            Player p = Bukkit.getPlayer(s.playerId);

            if (p == null || !p.isOnline() || !lock.isLocked(s.playerId)) {
                it.remove();
                continue;
            }

            long songMs = now - s.startMs;

            generateNotes(s, songMs);

            if (autoMiss(s, songMs)) {
                failAndUnlock(p, "§c시간초과");
                it.remove();
                continue;
            }

            if (s.cleared >= NOTES_TO_CLEAR) {
                p.playSound(p.getLocation(),
                        org.bukkit.Sound.BLOCK_NOTE_BLOCK_CHIME,
                        1.2f, 1.6f);
                p.sendTitle("§aCLEAR", "", 0, 25, 10);
                it.remove();
                continue;
            }

            p.sendTitle(
                    "§eRhythm §7(" + s.cleared + "/" + NOTES_TO_CLEAR + ")",
                    buildUI(s, songMs),
                    0, 10, 0
            );
        }
    }

    // =========================
    // 입력 처리 (좌클릭 = ARM_SWING)
    // =========================
    @EventHandler
    public void onSwing(PlayerAnimationEvent e) {
        if (e.getAnimationType() != PlayerAnimationType.ARM_SWING) return;

        Player p = e.getPlayer();
        Session s = sessions.get(p.getUniqueId());
        if (s == null) return;

        handleHit(p, s);
    }

    private void handleHit(Player p, Session s) {
        if (!lock.isLocked(p.getUniqueId())) {
            sessions.remove(p.getUniqueId());
            return;
        }

        long nowMs = System.currentTimeMillis() - s.startMs;

        Note target = s.notes.peekFirst();
        if (target == null) {
            failAndUnlock(p, "§c잘못된 입력");
            sessions.remove(p.getUniqueId());
            return;
        }

        long diff = nowMs - target.timeMs();
        Judge j = judge(diff);

        if (j == Judge.MISS) {
            failAndUnlock(p, "§cMISS (" + diff + "ms)");
            sessions.remove(p.getUniqueId());
            return;
        }

        s.notes.pollFirst();
        s.cleared++;

        switch (j) {
            case PERFECT -> p.playSound(p.getLocation(),
                    org.bukkit.Sound.BLOCK_NOTE_BLOCK_CHIME,
                    1.0f, 1.3f);
            case GREAT -> p.playSound(p.getLocation(),
                    org.bukkit.Sound.BLOCK_NOTE_BLOCK_BELL,
                    1.0f, 1.1f);
            case GOOD -> p.playSound(p.getLocation(),
                    org.bukkit.Sound.BLOCK_NOTE_BLOCK_HARP,
                    1.0f, 1.0f);
        }

        p.sendTitle(
                j == Judge.PERFECT ? "§bPERFECT" :
                        j == Judge.GREAT   ? "§aGREAT"   : "§eGOOD",
                "§7" + diff + "ms",
                0, 6, 4
        );
    }

    // =========================
    // 판정
    // =========================
    private enum Judge { PERFECT, GREAT, GOOD, MISS }

    private Judge judge(long diff) {
        long a = Math.abs(diff);
        if (a <= PERFECT) return Judge.PERFECT;
        if (a <= GREAT)   return Judge.GREAT;
        if (a <= GOOD)    return Judge.GOOD;
        return Judge.MISS;
    }

    // =========================
    // 노트 관리
    // =========================
    private void generateNotes(Session s, long nowMs) {
        while (s.lastNoteMs < nowMs + GENERATE_AHEAD_MS) {

            int gap = GAP_MIN + rng.nextInt(GAP_MAX - GAP_MIN + 1);

            // ✅ 판정선 도달 시점 기준
            s.lastNoteMs += gap;

            s.notes.addLast(new Note(s.lastNoteMs));
        }
    }

    private boolean autoMiss(Session s, long nowMs) {
        Note first = s.notes.peekFirst();
        if (first == null) return false;
        return nowMs - first.timeMs() > AUTO_MISS_AFTER;
    }

    // =========================
    // UI
    // =========================
    private String buildUI(Session s, long nowMs) {
        Note n = s.notes.peekFirst();
        String bar = (n == null) ? "§8|§7-----------" : laneBar(nowMs - n.timeMs());
        return "§f[L-CLICK] §7" + bar;
    }

    private String laneBar(long diffMs) {
        final int len = 11;

        // 너무 멀리 있으면 숨김(정지처럼 보이는 문제 해결)
        if (diffMs < -UI_RANGE_MS) return "§8|§7-----------";

        // 지나가면 숨김(이후 autoMiss에서 실패 처리)
        if (diffMs > AUTO_MISS_AFTER) return "§8|§7-----------";

        long clamped = Math.max(-UI_RANGE_MS, Math.min(UI_RANGE_MS, diffMs));

        // -UI_RANGE → 오른쪽 끝, 0 → 왼쪽 판정선
        int pos = (int) Math.round((-clamped / (double) UI_RANGE_MS) * (len - 1));
        pos = Math.max(0, Math.min(len - 1, pos));

        StringBuilder sb = new StringBuilder("§8|§7");
        for (int i = 0; i < len; i++) sb.append(i == pos ? "§f●§7" : "─");
        return sb.toString();
    }

    // =========================
    // FAIL
    // =========================
    private void failAndUnlock(Player p, String reason) {
        // 실패 사운드
        p.playSound(p.getLocation(),
                org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS,
                1.0f, 0.6f);
        // 발광 5초
        p.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, GLOW_FAIL_TICKS, 0, false, false, true));
        p.sendTitle("§4FAIL", reason, 0, 25, 10);
        lock.forceUnlockByPlayer(p.getUniqueId());
    }
}
