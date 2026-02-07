package DBD.dBD;

import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class ExitAreaManager {
    private final Map<UUID, Location> pos1 = new HashMap<>();
    private final Map<UUID, Location> pos2 = new HashMap<>();

    public void setPos1(Player p, Location l) { pos1.put(p.getUniqueId(), l); }
    public void setPos2(Player p, Location l) { pos2.put(p.getUniqueId(), l); }

    public Location getPos1(Player p) { return pos1.get(p.getUniqueId()); }
    public Location getPos2(Player p) { return pos2.get(p.getUniqueId()); }

    public boolean hasBoth(Player p) {
        return getPos1(p) != null && getPos2(p) != null;
    }

    public void clear(Player p) {
        pos1.remove(p.getUniqueId());
        pos2.remove(p.getUniqueId());
    }
}
