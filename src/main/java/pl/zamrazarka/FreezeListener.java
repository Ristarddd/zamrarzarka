package pl.zamrazarka;

import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * Blokuje akcje zamrożonych graczy. Co jest blokowane, ustawiasz w config.yml w sekcji "zamrozenie".
 */
public final class FreezeListener implements Listener {

    private final Zamrazarka plugin;

    FreezeListener(Zamrazarka plugin) {
        this.plugin = plugin;
    }

    private boolean opcja(String klucz) {
        return plugin.getConfig().getBoolean("zamrozenie." + klucz, true);
    }

    private boolean zamrozony(Player p) {
        return plugin.czyZamrozony(p);
    }

    // ───────────── ruch ─────────────

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location z = e.getFrom();
        Location d = e.getTo();
        if (d == null) {
            return;
        }
        if (z.getX() == d.getX() && z.getY() == d.getY() && z.getZ() == d.getZ()) {
            return; // tylko obrót głową - pozwalamy
        }
        if (!zamrozony(e.getPlayer())) {
            return;
        }
        Location nowa = z.clone();
        nowa.setYaw(d.getYaw());
        nowa.setPitch(d.getPitch());
        e.setTo(nowa);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        PlayerTeleportEvent.TeleportCause c = e.getCause();
        if ((c == PlayerTeleportEvent.TeleportCause.ENDER_PEARL || c == PlayerTeleportEvent.TeleportCause.CHORUS_FRUIT)
                && zamrozony(e.getPlayer()) && opcja("blokuj-teleport-perla")) {
            e.setCancelled(true);
        }
    }

    // ───────────── budowanie i interakcje ─────────────

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (zamrozony(e.getPlayer()) && opcja("blokuj-budowanie")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (zamrozony(e.getPlayer()) && opcja("blokuj-budowanie")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (zamrozony(e.getPlayer()) && opcja("blokuj-interakcje")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (zamrozony(e.getPlayer()) && opcja("blokuj-interakcje")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (zamrozony(e.getPlayer()) && opcja("blokuj-wyrzucanie")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && zamrozony(p) && opcja("blokuj-podnoszenie")) {
            e.setCancelled(true);
        }
    }

    // ───────────── walka, życie, głód ─────────────

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && zamrozony(p) && opcja("niesmiertelny")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p && zamrozony(p) && opcja("blokuj-bicie")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFood(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && zamrozony(p) && opcja("blokuj-glod")) {
            e.setCancelled(true);
        }
    }

    // ───────────── czat i komendy ─────────────

    @EventHandler(ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        if (zamrozony(e.getPlayer()) && opcja("blokuj-czat")) {
            e.setCancelled(true);
            plugin.wiad(e.getPlayer(), "blokada-czat");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (!zamrozony(p) || !opcja("blokuj-komendy")) {
            return;
        }
        String surowa = e.getMessage().substring(1).trim().toLowerCase();
        String baza = surowa.split(" ")[0];
        if (baza.contains(":")) {
            baza = baza.substring(baza.indexOf(':') + 1);
        }
        for (String dozwolona : plugin.getConfig().getStringList("zamrozenie.dozwolone-komendy")) {
            if (dozwolona.equalsIgnoreCase(baza)) {
                return;
            }
        }
        e.setCancelled(true);
        plugin.wiad(p, "blokada-komenda");
    }

    // ───────────── wejście na serwer ─────────────

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        plugin.pokazPasek(p);
        if (zamrozony(p)) {
            plugin.wiad(p, "join-zamrozony");
        }
    }
}
