package fr.diamondlava;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.util.*;

/**
 * 1) Un item "appât" (diamant) au sol laisse les villageois indifférents ;
 *    s'il touche la lave, ils courent vers lui en sautant.
 * 2) Un villageois piégé sur une île de blocs, une fois relié à la terre ferme
 *    par un joueur (pont), marche vers ce joueur comme un vrai joueur.
 */
public final class DiamondLavaLure extends JavaPlugin implements Listener {

    private record Lure(World world, Location location, long expiresAt) {}
    private record Placement(Location location, long timeMillis) {}
    private record Follow(UUID player, long expiresMillis) {}

    private static final BlockFace[] HORIZONTAL =
            {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};

    private final List<Lure> lures = new ArrayList<>();
    private final Set<UUID> stranded = new HashSet<>();
    private final Map<UUID, Placement> lastPlacement = new HashMap<>();
    private final Map<UUID, Follow> following = new HashMap<>();

    private Set<Material> lureItems = EnumSet.noneOf(Material.class);
    private double radius, speed, jump;
    private long lureTicks;
    private int islandMaxSize;
    private long liberatorWindowMillis, followMillis;
    private double liberatorRadius, followSpeed, followStopDistance;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        var c = getConfig();

        for (String name : c.getStringList("lure-items")) {
            Material m = Material.matchMaterial(name);
            if (m != null) lureItems.add(m);
            else getLogger().warning("Item inconnu dans lure-items : " + name);
        }
        radius = c.getDouble("radius", 24.0);
        lureTicks = (long) (c.getDouble("lure-seconds", 6) * 20);
        speed = c.getDouble("speed", 0.25);
        jump = c.getDouble("jump", 0.42);

        islandMaxSize = c.getInt("island-max-size", 40);
        liberatorWindowMillis = (long) (c.getDouble("liberator-window-seconds", 20) * 1000);
        liberatorRadius = c.getDouble("liberator-radius", 16.0);
        followMillis = (long) (c.getDouble("follow-seconds", 60) * 1000);
        followSpeed = c.getDouble("follow-speed", 1.3);
        followStopDistance = c.getDouble("follow-stop-distance", 2.5);

        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::lureTick, 2L, 2L);
        getServer().getScheduler().runTaskTimer(this, this::followTick, 5L, 5L);
        getServer().getScheduler().runTaskTimer(this, this::scanStranded, 20L, 20L);
    }

    // ------------------------------------------------------------------
    // Partie 1 : appât dans la lave
    // ------------------------------------------------------------------

    @EventHandler
    public void onItemLavaDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Item item)) return;
        if (!lureItems.contains(item.getItemStack().getType())) return;
        if (event.getCause() != DamageCause.LAVA) return;

        World world = item.getWorld();
        lures.add(new Lure(world, item.getLocation().clone(), world.getGameTime() + lureTicks));
    }

    private void lureTick() {
        if (lures.isEmpty()) return;
        lures.removeIf(l -> l.world().getGameTime() > l.expiresAt());

        for (Lure lure : lures) {
            for (Villager v : lure.world().getNearbyEntitiesByType(Villager.class, lure.location(), radius)) {
                push(v, lure.location());
            }
        }
    }

    /** Pousse le villageois vers la cible, avec un saut quand il touche le sol. */
    private void push(Villager v, Location target) {
        Vector toTarget = target.toVector().subtract(v.getLocation().toVector());
        toTarget.setY(0);
        if (toTarget.lengthSquared() < 0.25) return;

        Vector velocity = toTarget.normalize().multiply(speed);
        velocity.setY(v.isOnGround() ? jump : v.getVelocity().getY());
        v.setVelocity(velocity);
    }

    // ------------------------------------------------------------------
    // Partie 2 : villageois piégé, libéré par un pont
    // ------------------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        lastPlacement.put(event.getPlayer().getUniqueId(),
                new Placement(event.getBlock().getLocation(), System.currentTimeMillis()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastPlacement.remove(event.getPlayer().getUniqueId());
    }

    /** Toutes les secondes : repère les villageois piégés, et ceux qui viennent d'être libérés. */
    private void scanStranded() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            for (Villager v : p.getWorld().getNearbyEntitiesByType(Villager.class, p.getLocation(), 32)) {
                UUID id = v.getUniqueId();
                if (following.containsKey(id) || !v.isOnGround()) continue;

                if (isIsolated(v.getLocation().getBlock())) {
                    stranded.add(id);
                } else if (stranded.remove(id)) {
                    // Il était piégé, il est maintenant relié à la terre ferme.
                    Player liberator = findLiberator(v);
                    if (liberator != null) {
                        following.put(id, new Follow(liberator.getUniqueId(),
                                System.currentTimeMillis() + followMillis));
                    }
                }
            }
        }
    }

    private Player findLiberator(Villager v) {
        long now = System.currentTimeMillis();
        Player best = null;
        long bestTime = 0;
        for (var e : lastPlacement.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            Placement pl = e.getValue();
            if (p == null || !p.isOnline() || p.getWorld() != v.getWorld()) continue;
            if (now - pl.timeMillis() > liberatorWindowMillis) continue;
            if (pl.location().getWorld() != v.getWorld()) continue;
            if (pl.location().distance(v.getLocation()) > liberatorRadius) continue;
            if (pl.timeMillis() > bestTime) {
                bestTime = pl.timeMillis();
                best = p;
            }
        }
        return best;
    }

    private void followTick() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, Follow>> it = following.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            Entity ent = Bukkit.getEntity(e.getKey());
            Player p = Bukkit.getPlayer(e.getValue().player());

            if (!(ent instanceof Villager v) || !v.isValid() || p == null || !p.isOnline()
                    || v.getWorld() != p.getWorld() || now > e.getValue().expiresMillis()) {
                it.remove();
                continue;
            }
            if (v.getLocation().distance(p.getLocation()) < followStopDistance) continue;

            // Pathfinding vanilla (marche, monte les marches, contourne) ...
            boolean pathFound = v.getPathfinder().moveTo(p, followSpeed);
            // ... et à défaut de chemin, on le pousse directement vers le joueur.
            if (!pathFound) push(v, p.getLocation());
        }
    }

    /**
     * Vrai si, depuis ce bloc, on ne peut atteindre que très peu de blocs marchables
     * (= île isolée). Le parcours s'arrête dès qu'il dépasse island-max-size.
     */
    private boolean isIsolated(Block start) {
        if (!isStandable(start)) return false;

        Set<Block> seen = new HashSet<>();
        Deque<Block> queue = new ArrayDeque<>();
        seen.add(start);
        queue.add(start);

        while (!queue.isEmpty()) {
            if (seen.size() > islandMaxSize) return false;
            Block b = queue.poll();
            for (BlockFace f : HORIZONTAL) {
                // monte d'1 bloc, de niveau, ou descend jusqu'à 3 blocs
                for (int dy = 1; dy >= -3; dy--) {
                    Block n = b.getRelative(f.getModX(), dy, f.getModZ());
                    if (!isStandable(n)) continue;
                    if (seen.add(n)) queue.add(n);
                    break;
                }
            }
        }
        return true;
    }

    private boolean isStandable(Block b) {
        return b.isPassable() && !b.isLiquid()
                && b.getRelative(BlockFace.UP).isPassable()
                && b.getRelative(BlockFace.DOWN).getType().isSolid();
    }
}
