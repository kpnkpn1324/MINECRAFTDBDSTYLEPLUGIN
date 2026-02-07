package DBD.dBD;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

public final class ExitCommand implements BasicCommand {

    private final Plugin plugin;

    public ExitCommand(Plugin plugin) {
        this.plugin = plugin;
    }

    private static final String EXIT_SUMMON =
            "summon block_display ~ ~ ~ {Passengers:[" +
                    "{id:\"minecraft:block_display\",block_state:{Name:\"minecraft:iron_block\",Properties:{}},transformation:[0.4375f,0f,0f,0.3125f,0f,3.625f,0f,0.5f,0f,0f,3.125f,-1.5625f,0f,0f,0f,1f],Tags:[\"door\",\"exit_gate\"]}," +
                    "{id:\"minecraft:block_display\",block_state:{Name:\"minecraft:bedrock\",Properties:{}},transformation:[0.4375f,0f,0f,0.3125f,0f,0.5f,0f,0f,0f,0f,3.125f,-1.5625f,0f,0f,0f,1f],Tags:[\"door\",\"exit_gate\"]}," +
                    "{id:\"minecraft:block_display\",block_state:{Name:\"minecraft:cyan_terracotta\",Properties:{}},transformation:[1f,0f,0f,0f,0f,5.0625f,0f,0f,0f,0f,0.4375f,-2f,0f,0f,0f,1f],Tags:[\"exit_gate\"]}," +
                    "{id:\"minecraft:block_display\",block_state:{Name:\"minecraft:cyan_terracotta\",Properties:{}},transformation:[1f,0f,0f,0f,0f,5.0625f,0f,0f,0f,0f,0.4375f,1.5625f,0f,0f,0f,1f],Tags:[\"exit_gate\"]}," +
                    "{id:\"minecraft:block_display\",block_state:{Name:\"minecraft:cyan_terracotta\",Properties:{}},transformation:[1f,0f,0f,0f,0f,0.9375f,0f,4.125f,0f,0f,4f,-2f,0f,0f,0f,1f],Tags:[\"exit_gate\"]}," +
                    "{id:\"minecraft:block_display\",block_state:{Name:\"minecraft:lime_concrete\",Properties:{}},transformation:[0.0625f,0f,0f,-0.0625f,0f,0.375f,0f,4.375f,0f,0f,2.25f,-1.1875f,0f,0f,0f,1f],Tags:[\"exittime\",\"exit_gate\"]},{id:\"minecraft:block_display\",block_state:{Name:\"minecraft:white_concrete\",Properties:{}},transformation:[0.0625f,0f,0f,1f,0f,4.125f,0f,0f,0f,0f,3.125f,-1.5625f,0f,0f,0f,1f],Tags:[\"exit_gate\"]}," +
                    "{id:\"minecraft:interaction\",Tags:[\"exit_interaction\",\"exit_gate\"],width:2.0f,height:3.0f,response:1b}" +
                    "]}";

    @Override
    public void execute(CommandSourceStack stack, String[] args) {
        if (!(stack.getSender() instanceof Player player)) {
            stack.getSender().sendMessage("플레이어만 사용 가능");
            return;
        }

        // 기존 삭제(너가 확인한 exittime 태그 기준이 제일 안정적)
        String killCmd = "execute at " + player.getName() +
                " run kill @e[type=minecraft:block_display,tag=exit_gate]";

        String killint = "execute at " + player.getName() +
                " run kill @e[type=minecraft:interaction,tag=exit_gate]";

        String summonCmd = "execute at " + player.getName() +
                " run " + EXIT_SUMMON;

        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), killCmd);
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), killint);
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), summonCmd);

        // ✅ 소환 직후 exittime은 view_range=0으로 "완전 숨김"
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (Entity e : player.getWorld().getNearbyEntities(player.getLocation(), 64, 64, 64)) {
                if (e instanceof BlockDisplay bd && bd.getScoreboardTags().contains("exittime")) {
                    bd.setViewRange(0f);
                }
            }
        }, 1L);

        player.sendMessage("탈출구 생성됨 (exittime 숨김 상태)");
    }
}
