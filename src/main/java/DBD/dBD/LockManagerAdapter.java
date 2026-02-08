package DBD.dBD;

import java.util.Set;
import java.util.UUID;

public final class LockManagerAdapter implements LockAdapter {
    private final LockManager lm;

    public LockManagerAdapter(LockManager lm) {
        this.lm = lm;
    }

    @Override
    public Set<UUID> getLockedPlayers() {
        return lm.getLockedPlayers();
    }

    @Override
    public boolean isLocked(UUID playerId) {
        return lm.isPlayerLocked(playerId);
    }

    @Override
    public boolean isInGrace(UUID playerId) {
        return lm.isInUnlockGrace(playerId);
    }

    @Override
    public void forceUnlock(UUID playerId) {
        lm.forceUnlockPlayer(playerId);
    }

    @Override
    public void forceUnlockByPlayer(UUID playerId) {
        UUID interaction = lm.getInteractionOfPlayer(playerId);
        if (interaction == null) return;

        // ✅ 같은 컴퓨터에 lock된 모든 플레이어 언락
        for (UUID pid : lm.getPlayersLockedToInteraction(interaction)) {
            lm.forceUnlockPlayer(pid);
        }
    }
}
