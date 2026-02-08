package DBD.dBD;

import org.bukkit.plugin.java.JavaPlugin;

public final class DBD extends JavaPlugin {

    @Override
    public void onEnable() {
        getLogger().info("DBD Plugin has been enabled!");

        // =========================
        // 명령어
        // =========================
        this.registerCommand("test", new TestCommand());
        this.registerCommand("exit", new ExitCommand(this));

        // =========================
        // Area / Exit
        // =========================
        ExitAreaManager areaManager = new ExitAreaManager();
        ExitLockManager exitLockManager = new ExitLockManager(this);

        // =========================
        // Lock 시스템
        // =========================
        LockManager lockManager = new LockManager(this);
        LockAdapter lockAdapter = new LockManagerAdapter(lockManager);

        // =========================
        // 리듬 패널티 시스템
        // =========================
        RhythmPenaltyManager rhythmManager =
                new RhythmPenaltyManager(this, lockAdapter);

        // 👉 리듬 매니저를 LockManager에도 주입 (선택적이지만 안전)
        lockManager.setRhythmManager(rhythmManager);

        // =========================
        // 이벤트 등록 순서 중요
        // =========================
        // 1. 리듬 매니저
        getServer().getPluginManager().registerEvents(rhythmManager, this);
        rhythmManager.start();

        // 2. Lock 관련 (리듬 참조 필요)
        getServer().getPluginManager().registerEvents(
                new LockListener(lockManager, rhythmManager),
                this
        );

        // 3. Exit 관련
        getServer().getPluginManager().registerEvents(
                new ExitInteractionListener(exitLockManager),
                this
        );
        getServer().getPluginManager().registerEvents(
                new ExitSneakListener(exitLockManager),
                this
        );
        getServer().getPluginManager().registerEvents(
                new ExitWandListener(areaManager),
                this
        );
    }

    @Override
    public void onDisable() {
        getLogger().info("DBD Plugin has been disabled!");
    }
}
