package DBD.dBD;

import java.util.Set;
import java.util.UUID;



public interface LockAdapter {
    Set<UUID> getLockedPlayers();
    boolean isLocked(UUID playerId);
    boolean isInGrace(UUID playerId); // ✅ 락 직후 입력 방지용
    void forceUnlock(UUID playerId);
    void forceUnlockByPlayer(UUID playerId);
}
