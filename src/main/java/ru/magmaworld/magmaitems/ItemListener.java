package ru.magmaworld.magmaitems;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;

public class ItemListener implements Listener {

    private record CageZone(World world, int minX, int maxX, int minY, int maxY, int minZ, int maxZ, long expiresAt) {}

    private static final int EVENT_HALF_SIZE = 25;
    private static final int EVENT_MARGIN = 3;

    private final MagmaItems plugin;
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Long> pvpTimers = new HashMap<>();
    private final Map<UUID, Long> shackledPlayers = new HashMap<>();
    private final Map<UUID, Long> noFallPlayers = new HashMap<>();
    private final List<CageZone> activeCages = new ArrayList<>();

    public ItemListener(MagmaItems plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPvpDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = null;

        if (event.getDamager() instanceof Player p) {
            attacker = p;
        } else if (event.getDamager() instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            attacker = p;
        }

        if (attacker != null && !attacker.equals(victim)) {
            int combatSec = plugin.getConfig().getInt("Pvp.combat-seconds",
                    plugin.getConfig().getInt("pvp.combat-seconds", 30));
            long until = System.currentTimeMillis() + (combatSec * 1000L);
            pvpTimers.put(victim.getUniqueId(), until);
            pvpTimers.put(attacker.getUniqueId(), until);
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        pvpTimers.remove(event.getEntity().getUniqueId());
    }

    private boolean isInPvp(Player player) {
        Long until = pvpTimers.get(player.getUniqueId());
        return until != null && until > System.currentTimeMillis();
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;

        Player player = event.getPlayer();

        if (event.getItem() != null && event.getItem().getType() == Material.ENDER_PEARL) {
            if (isInsideActiveCage(player.getLocation())) {
                event.setCancelled(true);
                player.sendActionBar(plugin.format("<red>Внутри Магма-Клетки нельзя кидать эндер-перлы!"));
                return;
            }
        }

        if (event.getHand() != EquipmentSlot.HAND) return;

        ItemStack item = player.getInventory().getItemInMainHand();
        String id = plugin.getItemManager().getItemId(item);
        if (id == null) return;

        event.setCancelled(true);

        if (isBlockedByWorldGuard(player.getLocation())) {
            player.sendActionBar(plugin.format(plugin.getConfig().getString("messages.wg-deny", "")));
            return;
        }

        if ((id.equals("magma_cage") || id.equals("phoenix_platform")) && isNearEventZone(player.getLocation())) {
            player.sendActionBar(plugin.format("<red>Этот предмет нельзя использовать в зоне ивента!"));
            return;
        }

        if (id.equals("phoenix_platform") && isInsideActiveCage(player.getLocation())) {
            player.sendActionBar(plugin.format("<red>Нельзя использовать Платформу Феникса внутри Магма-Клетки!"));
            return;
        }

        boolean onlyInPvp = plugin.getConfig().getBoolean("Pvp.only-in-pvp",
                plugin.getConfig().getBoolean("pvp.only-in-pvp", true));
        boolean checkCooldown = id.equals("fix_bottle") || !onlyInPvp || isInPvp(player);

        String cdKey = player.getUniqueId() + ":" + id;
        long now = System.currentTimeMillis();

        if (checkCooldown && cooldowns.containsKey(cdKey) && cooldowns.get(cdKey) > now) {
            long left = (cooldowns.get(cdKey) - now) / 1000 + 1;
            String msg = plugin.getConfig().getString("messages.cooldown", "").replace("%time%", String.valueOf(left));
            player.sendActionBar(plugin.format(msg));
            return;
        }

        int defaultCd = id.equals("fix_bottle") ? 240 : 30;
        int cdSec = plugin.getConfig().getInt("items." + id + ".cooldown", defaultCd);
        cooldowns.put(cdKey, now + (cdSec * 1000L));

        if (player.getGameMode() != GameMode.CREATIVE) {
            item.setAmount(item.getAmount() - 1);
        }

        activateItem(player, id);
    }
        private void activateItem(Player player, String id) {
        Location loc = player.getLocation();
        World world = player.getWorld();

        switch (id) {
            case "abyss_flash" -> {
                double r = plugin.getConfig().getDouble("items.abyss_flash.radius", 6.0);
                world.spawnParticle(Particle.PORTAL, loc.clone().add(0, 1, 0), 80, 1.5, 1, 1.5, 0.2);
                world.playSound(loc, Sound.ENTITY_ENDERMAN_SCREAM, 1f, 0.8f);
                for (Player target : getNearbyEnemies(player, r)) {
                    target.setVelocity(new Vector(0, 0.85, 0));
                    target.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 100, 0));
                    target.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 120, 0));
                    target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 100, 1));
                }
            }
            case "magma_cage" -> {
                int dur = plugin.getConfig().getInt("items.magma_cage.duration", 15);
                world.playSound(loc, Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN, 1f, 0.7f);
                Map<Block, BlockData> saved = new LinkedHashMap<>();
                int cx = loc.getBlockX(), cy = loc.getBlockY(), cz = loc.getBlockZ();
                activeCages.add(new CageZone(world, cx - 2, cx + 3, cy - 1, cy + 4, cz - 2, cz + 3,
                        System.currentTimeMillis() + (dur * 1000L)));
                for (int x = -2; x <= 3; x++) {
                    for (int y = -1; y <= 4; y++) {
                        for (int z = -2; z <= 3; z++) {
                            Block b = world.getBlockAt(cx + x, cy + y, cz + z);
                            if (!canCageReplace(b)) continue;

                            boolean isBorderX = (x == -2 || x == 3);
                            boolean isBorderZ = (z == -2 || z == 3);
                            boolean isBorderY = (y == -1 || y == 4);

                            if (isBorderX || isBorderZ || isBorderY) {
                                Material mat;
                                if ((y == 4 && !isBorderX && !isBorderZ) || (y == 2 && isBorderX && isBorderZ)) {
                                    mat = Material.SHROOMLIGHT;
                                } else if ((x + y + z) % 2 == 0) {
                                    mat = Material.MAGMA_BLOCK;
                                } else {
                                    mat = Material.CRYING_OBSIDIAN;
                                }
                                placeCageBlock(b, mat, saved);
                            } else {
                                if (b.getType() != Material.AIR) {
                                    placeCageBlock(b, Material.AIR, saved);
                                }
                            }
                        }
                    }
                }
                scheduleBlockRestore(saved, dur);
            }
            case "phoenix_platform" -> {
                int dur = plugin.getConfig().getInt("items.phoenix_platform.duration", 15);
                world.playSound(loc, Sound.ENTITY_BLAZE_SHOOT, 1f, 1.1f);
                Map<Block, BlockData> saved = new LinkedHashMap<>();
                float pitch = loc.getPitch();
                int cx = loc.getBlockX(), cy = loc.getBlockY(), cz = loc.getBlockZ();

                if (pitch > 45) {
                    for (int x = -2; x <= 2; x++) {
                        for (int z = -2; z <= 2; z++) {
                            placeSoftBlock(world.getBlockAt(cx + x, cy - 1, cz + z), Material.OBSIDIAN, saved);
                        }
                    }
                } else if (pitch < -45) {
                    for (int x = -2; x <= 2; x++) {
                        for (int z = -2; z <= 2; z++) {
                            placeSoftBlock(world.getBlockAt(cx + x, cy + 3, cz + z), Material.OBSIDIAN, saved);
                        }
                    }
                } else {
                    Vector dir = loc.getDirection().setY(0).normalize();
                    if (Math.abs(dir.getX()) > Math.abs(dir.getZ())) {
                        int sx = dir.getX() > 0 ? 2 : -2;
                        for (int y = 0; y <= 4; y++) {
                            for (int z = -2; z <= 2; z++) {
                                placeSoftBlock(world.getBlockAt(cx + sx, cy + y, cz + z), Material.OBSIDIAN, saved);
                            }
                        }
                    } else {
                        int sz = dir.getZ() > 0 ? 2 : -2;
                        for (int y = 0; y <= 4; y++) {
                            for (int x = -2; x <= 2; x++) {
                                placeSoftBlock(world.getBlockAt(cx + x, cy + y, cz + sz), Material.OBSIDIAN, saved);
                            }
                        }
                    }
                }
                scheduleBlockRestore(saved, dur);
            }
            case "star_dust" -> {
                double r = plugin.getConfig().getDouble("items.star_dust.radius", 12.0);
                int dur = plugin.getConfig().getInt("items.star_dust.duration", 10);
                world.spawnParticle(Particle.END_ROD, loc.clone().add(0, 1, 0), 70, 2, 1, 2, 0.1);
                world.playSound(loc, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.2f, 1.2f);
                for (Player target : getNearbyEnemies(player, r)) {
                    target.removePotionEffect(PotionEffectType.INVISIBILITY);
                    target.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, dur * 20, 0));
                }
            }
            case "magma_cleanse" -> {
                double heal = plugin.getConfig().getDouble("items.magma_cleanse.heal", 8.0);
                world.spawnParticle(Particle.HEART, loc.clone().add(0, 1.5, 0), 15, 0.5, 0.5, 0.5);
                world.playSound(loc, Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.4f);
                Set<PotionEffectType> negative = Set.of(
                        PotionEffectType.BLINDNESS, PotionEffectType.NAUSEA, PotionEffectType.SLOWNESS,
                        PotionEffectType.MINING_FATIGUE, PotionEffectType.WEAKNESS, PotionEffectType.POISON,
                        PotionEffectType.WITHER, PotionEffectType.HUNGER, PotionEffectType.DARKNESS
                );
                for (PotionEffect effect : player.getActivePotionEffects()) {
                    if (negative.contains(effect.getType())) {
                        player.removePotionEffect(effect.getType());
                    }
                }
                double maxHp = Objects.requireNonNull(player.getAttribute(Attribute.MAX_HEALTH)).getValue();
                player.setHealth(Math.min(maxHp, player.getHealth() + heal));
            }
            case "fire_vortex" -> {
                double r = plugin.getConfig().getDouble("items.fire_vortex.radius", 6.0);
                double power = plugin.getConfig().getDouble("items.fire_vortex.power", 1.6);
                int fireSec = plugin.getConfig().getInt("items.fire_vortex.fire-seconds", 5);
                world.spawnParticle(Particle.FLAME, loc.clone().add(0, 1, 0), 90, 1.5, 0.5, 1.5, 0.15);
                world.playSound(loc, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1.2f);
                for (Player target : getNearbyEnemies(player, r)) {
                    Vector push = target.getLocation().toVector().subtract(loc.toVector()).normalize().multiply(power).setY(0.6);
                    target.setVelocity(push);
                    target.setFireTicks(fireSec * 20);
                }
            }
            case "shackle_crystal" -> {
                double r = plugin.getConfig().getDouble("items.shackle_crystal.radius", 7.0);
                int dur = plugin.getConfig().getInt("items.shackle_crystal.duration", 8);
                world.spawnParticle(Particle.WITCH, loc.clone().add(0, 1, 0), 60, 1.5, 1, 1.5, 0.1);
                world.playSound(loc, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 1f, 0.8f);
                for (Player target : getNearbyEnemies(player, r)) {
                    shackledPlayers.put(target.getUniqueId(), System.currentTimeMillis() + (dur * 1000L));
                    target.sendActionBar(plugin.format(plugin.getConfig().getString("messages.shackle-blocked", "")));
                }
            }
            case "blood_shroud" -> {
                double r = plugin.getConfig().getDouble("items.blood_shroud.radius", 5.0);
                int dur = plugin.getConfig().getInt("items.blood_shroud.duration", 8);
                world.spawnParticle(Particle.LARGE_SMOKE, loc.clone().add(0, 1, 0), 120, r / 2, 1.2, r / 2, 0.02);
                world.playSound(loc, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 1f, 0.7f);
                player.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, dur * 20, 1));
                player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, dur * 20, 1));
            }
            case "fire_dash" -> {
                double power = plugin.getConfig().getDouble("items.fire_dash.power", 1.8);
                world.spawnParticle(Particle.FLAME, loc, 40, 0.4, 0.2, 0.4, 0.1);
                world.playSound(loc, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1f, 1.1f);
                Vector dash = loc.getDirection().normalize().multiply(power);
                dash.setY(Math.max(0.45, dash.getY() + 0.35));
                player.setVelocity(dash);
                noFallPlayers.put(player.getUniqueId(), System.currentTimeMillis() + 6000L);
            }
            case "titan_curse" -> {
                double r = plugin.getConfig().getDouble("items.titan_curse.radius", 6.0);
                int dur = plugin.getConfig().getInt("items.titan_curse.duration", 8);
                world.spawnParticle(Particle.ANGRY_VILLAGER, loc.clone().add(0, 1, 0), 35, 1.5, 1, 1.5);
                world.playSound(loc, Sound.ENTITY_IRON_GOLEM_HURT, 1f, 0.5f);
                for (Player target : getNearbyEnemies(player, r)) {
                    target.addPotionEffect(new PotionEffect(PotionEffectType.MINING_FATIGUE, dur * 20, 2));
                    target.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, dur * 20, 1));
                }
            }
            case "fix_bottle" -> repairEquippedArmor(player, loc, world);
        }
        }
        private void repairEquippedArmor(Player player, Location loc, World world) {
        ItemStack[] armor = player.getInventory().getArmorContents();
        int repaired = 0;

        for (int i = 0; i < armor.length; i++) {
            ItemStack piece = armor[i];
            if (piece == null || piece.getType() == Material.AIR) continue;
            if (!(piece.getItemMeta() instanceof Damageable damageable)) continue;
            if (damageable.getDamage() <= 0) continue;

            damageable.setDamage(0);
            piece.setItemMeta(damageable);
            armor[i] = piece;
            repaired++;
        }

        String prefix = plugin.getConfig().getString("messages.prefix", "");
        if (repaired > 0) {
            player.getInventory().setArmorContents(armor);
            world.spawnParticle(Particle.HAPPY_VILLAGER, loc.clone().add(0, 1.2, 0), 25, 0.6, 0.6, 0.6, 0.05);
            world.playSound(loc, Sound.BLOCK_ANVIL_USE, 0.9f, 1.3f);
            String msg = plugin.getConfig().getString("messages.fix-done", "<green>Надетая броня успешно починена!");
            player.sendMessage(plugin.format(prefix + msg));
        } else {
            String msg = plugin.getConfig().getString("messages.fix-nothing", "<gray>На вас нет повреждённой брони.");
            player.sendMessage(plugin.format(prefix + msg));
        }
    }

    private boolean isNearEventZone(Location loc) {
        int limit = EVENT_HALF_SIZE + EVENT_MARGIN;
        for (Plugin other : Bukkit.getPluginManager().getPlugins()) {
            if (!other.isEnabled()) continue;
            try {
                Location center = getEventCenter(other);
                if (center != null && loc.getWorld().equals(center.getWorld())
                        && Math.abs(loc.getBlockX() - center.getBlockX()) <= limit
                        && Math.abs(loc.getBlockZ() - center.getBlockZ()) <= limit) {
                    return true;
                }
            } catch (ReflectiveOperationException e) {
                plugin.getLogger().warning("Не удалось получить зону ивента " + other.getName() + ": " + e);
            }
        }
        return false;
    }

    private Location getEventCenter(Plugin other) throws ReflectiveOperationException {
        return switch (other.getClass().getName()) {
            case "ru.magmaworld.shulkerboss.MagmaShulkerBoss" -> (Location) readField(other, "shulkerLoc");
            case "ru.magmaworld.mystic.MysticPlugin" -> (Location) readField(other, "center");
            case "ru.magmaworld.magmastorm.MagmaStorm" ->
                    callLocation(readField(other, "stormManager"), "getCenterLocation");
            case "ru.magmaworld.catevent.MagmCatEventPlugin" ->
                    callLocation(readField(other, "arenaManager"), "getCenter");
            default -> null;
        };
    }

    private Object readField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private Location callLocation(Object target, String methodName) throws ReflectiveOperationException {
        if (target == null) return null;
        Method method = target.getClass().getMethod(methodName);
        return (Location) method.invoke(target);
    }

    private boolean isInsideActiveCage(Location loc) {
        long now = System.currentTimeMillis();
        activeCages.removeIf(c -> c.expiresAt() <= now);
        int x = loc.getBlockX(), y = loc.getBlockY(), z = loc.getBlockZ();
        for (CageZone c : activeCages) {
            if (c.world().equals(loc.getWorld())
                    && x >= c.minX() && x <= c.maxX()
                    && y >= c.minY() && y <= c.maxY()
                    && z >= c.minZ() && z <= c.maxZ()) {
                return true;
            }
        }
        return false;
    }

    private void placeCageBlock(Block b, Material mat, Map<Block, BlockData> saved) {
        if (!plugin.getProtectedBlocks().containsKey(b)) {
            saved.put(b, b.getBlockData().clone());
        }
        b.setType(mat);
    }

    private void placeSoftBlock(Block b, Material mat, Map<Block, BlockData> saved) {
        if (isInsideActiveCage(b.getLocation())) return;
        if (canSoftReplace(b)) {
            if (!plugin.getProtectedBlocks().containsKey(b)) {
                saved.put(b, b.getBlockData().clone());
            }
            b.setType(mat);
        }
    }

    private boolean canCageReplace(Block b) {
        if (b.getState() instanceof Container) return false;
        Material t = b.getType();
        return t != Material.BEDROCK && t != Material.END_PORTAL_FRAME && t != Material.END_PORTAL
                && t != Material.NETHER_PORTAL && t != Material.RESPAWN_ANCHOR && t != Material.BEACON;
    }

    private boolean canSoftReplace(Block b) {
        Material t = b.getType();
        return t == Material.AIR || t == Material.CAVE_AIR || t == Material.WATER || t == Material.LAVA
                || t == Material.SHORT_GRASS || t == Material.TALL_GRASS || t == Material.SNOW;
    }

    private void scheduleBlockRestore(Map<Block, BlockData> blocks, int seconds) {
        plugin.getProtectedBlocks().putAll(blocks);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (Map.Entry<Block, BlockData> entry : blocks.entrySet()) {
                Block b = entry.getKey();
                if (plugin.getProtectedBlocks().remove(b) != null) {
                    b.setBlockData(entry.getValue());
                }
            }
        }, seconds * 20L);
    }

    private List<Player> getNearbyEnemies(Player caster, double radius) {
        List<Player> list = new ArrayList<>();
        for (Player p : caster.getWorld().getPlayers()) {
            if (!p.equals(caster) && p.getGameMode() != GameMode.SPECTATOR && p.getGameMode() != GameMode.CREATIVE) {
                if (p.getLocation().distanceSquared(caster.getLocation()) <= radius * radius) {
                    list.add(p);
                }
            }
        }
        return list;
    }

    private boolean isBlockedByWorldGuard(Location loc) {
        if (!plugin.getConfig().getBoolean("worldguard.enabled", true)) return false;
        if (Bukkit.getPluginManager().getPlugin("WorldGuard") == null) return false;
        try {
            List<String> blocked = plugin.getConfig().getStringList("worldguard.blocked-regions");
            ApplicableRegionSet set = WorldGuard.getInstance().getPlatform().getRegionContainer()
                    .createQuery().getApplicableRegions(BukkitAdapter.adapt(loc));
            for (ProtectedRegion region : set) {
                if (blocked.contains(region.getId().toLowerCase())) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    @EventHandler
    public void onBlockBreak(BlockBreakEvent event) {
        if (plugin.getProtectedBlocks().containsKey(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getCause() == PlayerTeleportEvent.TeleportCause.ENDER_PEARL) {
            Player p = event.getPlayer();
            if (isInsideActiveCage(p.getLocation()) || isInsideActiveCage(event.getTo())) {
                event.setCancelled(true);
                p.sendActionBar(plugin.format("<red>Внутри Магма-Клетки нельзя кидать эндер-перлы!"));
                return;
            }
            Long until = shackledPlayers.get(p.getUniqueId());
            if (until != null && until > System.currentTimeMillis()) {
                event.setCancelled(true);
                p.sendActionBar(plugin.format(plugin.getConfig().getString("messages.shackle-blocked", "")));
            }
        }
    }

    @EventHandler
    public void onConsume(PlayerItemConsumeEvent event) {
        if (event.getItem().getType() == Material.CHORUS_FRUIT) {
            Player p = event.getPlayer();
            if (isInsideActiveCage(p.getLocation())) {
                event.setCancelled(true);
                p.sendActionBar(plugin.format("<red>Внутри Магма-Клетки нельзя есть хорус!"));
                return;
            }
            Long until = shackledPlayers.get(p.getUniqueId());
            if (until != null && until > System.currentTimeMillis()) {
                event.setCancelled(true);
                p.sendActionBar(plugin.format(plugin.getConfig().getString("messages.shackle-blocked", "")));
            }
        }
    }

    @EventHandler
    public void onFallDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && event.getCause() == EntityDamageEvent.DamageCause.FALL) {
            Long until = noFallPlayers.get(player.getUniqueId());
            if (until != null && until > System.currentTimeMillis()) {
                event.setCancelled(true);
                noFallPlayers.remove(player.getUniqueId());
            }
        }
    }
}
