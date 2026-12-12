package fr.diamondlava;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Un diamant posé au sol laisse les villageois indifférents.
 * Un diamant qui touche la lave devient un appât : les villageois proches
 * courent vers lui en sautant.
 */
public final class DiamondLavaLure extends JavaPlugin implements Listener {

    private record Lure(World world, Location location, long expiresAt) {}

    private final List<Lure> lures = new ArrayList<>();

    private double radius;
    private long lureTicks;
    private double speed;
    private double jump;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        radius = getConfig().getDouble("radius", 24.0);
        lureTicks = (long) (getConfig().getDouble("lure-seconds", 6) * 20);
        speed = getConfig().getDouble("speed", 0.25);
        jump = getConfig().getDouble("jump", 0.42);

        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 2L, 2L);
    }

    /** Un diamant (entité item) subit des dégâts de lave : on crée un appât. */
    @EventHandler
    public void onItemLavaDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Item item)) return;
        if (item.getItemStack().getType() != Material.DIAMOND) return;
        if (event.getCause() != DamageCause.LAVA) return;

        World world = item.getWorld();
        lures.add(new Lure(world, item.getLocation().clone(), world.getGameTime() + lureTicks));
    }

    private void tick() {
        if (lures.isEmpty()) return;

        lures.removeIf(l -> l.world().getGameTime() > l.expiresAt());

        for (Lure lure : lures) {
            Location target = lure.location();
            for (Villager villager : lure.world().getNearbyEntitiesByType(Villager.class, target, radius)) {
                Vector toTarget = target.toVector().subtract(villager.getLocation().toVector());
                toTarget.setY(0);
                if (toTarget.lengthSquared() < 0.25) continue; // déjà dessus

                Vector velocity = toTarget.normalize().multiply(speed);
                // Saut uniquement quand le villageois touche le sol
                velocity.setY(villager.isOnGround() ? jump : villager.getVelocity().getY());
                villager.setVelocity(velocity);
            }
        }
    }
}
