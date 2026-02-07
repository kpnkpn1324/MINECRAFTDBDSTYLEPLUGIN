package DBD.dBD;

import io.papermc.paper.command.brigadier.BasicCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class DBD extends JavaPlugin {

    @Override
    public void onEnable() {
        getLogger().info("DBD Plugin has been enabled!");


        this.registerCommand("test", new TestCommand());
        ExitAreaManager areaManager = new ExitAreaManager();

        this.registerCommand("exit", new ExitCommand(this));


        LockManager lockManager = new LockManager(this);
        getServer().getPluginManager().registerEvents(new LockListener(lockManager), this);

        ExitLockManager exit = new ExitLockManager(this);

        getServer().getPluginManager().registerEvents(new ExitInteractionListener(exit), this);
        getServer().getPluginManager().registerEvents(new ExitSneakListener(exit), this);

        getServer().getPluginManager().registerEvents(new ExitWandListener(areaManager), this);


    }

    @Override
    public void onDisable() {
        // Plugin shutdown logic
        getLogger().info("DBD Plugin has been disabled!");
    }
}
