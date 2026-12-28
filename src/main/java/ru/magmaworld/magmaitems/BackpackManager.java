package ru.magmaworld.magmaitems;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class BackpackManager implements Listener {

    private static final int PREVIEW_LIMIT = 5;
    private static final int MAX_BACKPACKS_IN_INVENTORY = 3;

    private final MagmaItems plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    private final NamespacedKey tierKey;
    private final NamespacedKey uuidKey;

    private final File storageFolder;
    private final Map<UUID, Session> activeSessions = new HashMap<>();
    private final Set<UUID> lockedBackpacks = new HashSet<>();
    private final Map<UUID, Long> combatUntil = new HashMap<>();
    private final BukkitTask autoSaveTask;

    public BackpackManager(MagmaItems plugin) {
        this.plugin = plugin;
        this.tierKey = new NamespacedKey(plugin, "backpack_tier");
        this.uuidKey = new NamespacedKey(plugin, "backpack_uuid");
        this.storageFolder = new File(plugin.getDataFolder(), "backpacks");
        if (!storageFolder.exists()) {
            storageFolder.mkdirs();
        }
        this.autoSaveTask = Bukkit.getScheduler().runTaskTimer(plugin, this::saveActiveOnly, 20L * 60, 20L * 60);
    }

    public enum Tier {
        MAGMA("magma", 18, Material.ORANGE_BUNDLE, "<gradient:#9D00FF:#C800FF>Магмовый рюкзак</gradient>"),
        CRYSTAL("crystal", 27, Material.MAGENTA_BUNDLE, "<gradient:#C800FF:#E100FF>Кристальный рюкзак</gradient>"),
        ABYSS("abyss", 54, Material.PURPLE_BUNDLE, "<gradient:#9D00FF:#E100FF>Бездонный рюкзак</gradient>");

        public final String id;
        public final int size;
        public final Material material;
        public final String titleMini;

        Tier(String id, int size, Material material, String titleMini) {
            this.id = id;
            this.size = size;
            this.material = material;
            this.titleMini = titleMini;
        }

        public static Tier fromId(String id) {
            if (id == null) return null;
            return switch (id.toLowerCase(Locale.ROOT)) {
                case "magma", "backpack_magma", "1", "tier1" -> MAGMA;
                case "crystal", "backpack_crystal", "2", "tier2" -> CRYSTAL;
                case "abyss", "backpack_abyss", "3", "tier3" -> ABYSS;
                default -> null;
            };
        }
    }

    private record Session(int heldSlot, UUID backpackUuid, Tier tier, Inventory inventory) {}

    public ItemStack createBackpack(Tier tier) {
        ItemStack item = new ItemStack(tier.material);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        meta.displayName(miniMessage.deserialize(tier.titleMini).decoration(TextDecoration.ITALIC, false));
        meta.setMaxStackSize(1);
        meta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP);

        UUID id = UUID.randomUUID();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(tierKey, PersistentDataType.STRING, tier.id);
        pdc.set(uuidKey, PersistentDataType.STRING, id.toString());

        meta.lore(buildLore(tier, new ItemStack[tier.size]));
        item.setItemMeta(meta);
        return item;
    }

    private List<Component> buildLore(Tier tier, ItemStack[] contents) {
        List<Component> lore = new ArrayList<>();

        int usedSlots = 0;
        List<ItemStack> nonEmpty = new ArrayList<>();
        for (ItemStack stack : contents) {
            if (stack != null && stack.getType() != Material.AIR) {
                usedSlots++;
                nonEmpty.add(stack);
            }
        }

        lore.add(miniMessage.deserialize("<gray>Заполнено: <white>" + usedSlots + "<gray>/<white>" + tier.size)
                .decoration(TextDecoration.ITALIC, false));
        lore.add(Component.empty());

        if (nonEmpty.isEmpty()) {
            lore.add(miniMessage.deserialize("<dark_gray>Пусто").decoration(TextDecoration.ITALIC, false));
        } else {
            int shown = Math.min(PREVIEW_LIMIT, nonEmpty.size());
            for (int i = 0; i < shown; i++) {
                ItemStack s = nonEmpty.get(i);
                Component itemName = getItemDisplayName(s);
                Component line = Component.text("• ")
                        .color(NamedTextColor.GRAY)
                        .append(itemName)
                        .append(Component.text(" x" + s.getAmount()).color(NamedTextColor.WHITE))
                        .decoration(TextDecoration.ITALIC, false);
                lore.add(line);
            }
            if (nonEmpty.size() > PREVIEW_LIMIT) {
                int more = nonEmpty.size() - PREVIEW_LIMIT;
                lore.add(miniMessage.deserialize("<gray>и ещё <white>" + more + "<gray>...")
                        .decoration(TextDecoration.ITALIC, false));
            }
        }

        lore.add(Component.empty());
        lore.add(miniMessage.deserialize("<color:#C800FF>ПКМ</color><gray> — открыть рюкзак")
                .decoration(TextDecoration.ITALIC, false));
        lore.add(miniMessage.deserialize("<dark_gray>В PvP только класть • Не взрывается")
                .decoration(TextDecoration.ITALIC, false));

        return lore;
    }

    private Component getItemDisplayName(ItemStack item) {
        if (item.hasItemMeta() && item.getItemMeta().hasDisplayName()) {
            return item.getItemMeta().displayName().decoration(TextDecoration.ITALIC, false);
        }
        return Component.translatable(item.getType().translationKey())
                .decoration(TextDecoration.ITALIC, false);
    }

    private void updateItemLore(Player player, int slot, Tier tier, UUID uuid, Inventory inv) {
        ItemStack backpackItem = player.getInventory().getItem(slot);
        if (!matchesSessionItem(backpackItem, uuid)) return;

        ItemMeta meta = backpackItem.getItemMeta();
        if (meta == null) return;

        meta.setMaxStackSize(1);
        meta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        meta.lore(buildLore(tier, inv.getContents()));
        backpackItem.setItemMeta(meta);
        player.getInventory().setItem(slot, backpackItem);
    }

    public boolean isBackpack(ItemStack item) {
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(tierKey, PersistentDataType.STRING);
    }

    public int countBackpacks(Player player) {
        int count = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (isBackpack(item)) count++;
        }
        ItemStack off = player.getInventory().getItemInOffHand();
        if (isBackpack(off) && !containsRef(player.getInventory().getContents(), off)) {
            count++;
        }
        return count;
    }

    private boolean containsRef(ItemStack[] contents, ItemStack target) {
        for (ItemStack s : contents) {
            if (s == target) return true;
        }
        return false;
    }

    private UUID getUuid(ItemStack item) {
        if (!isBackpack(item)) return null;
        String raw = item.getItemMeta().getPersistentDataContainer().get(uuidKey, PersistentDataType.STRING);
        if (raw == null) return null;
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private boolean matchesSessionItem(ItemStack item, UUID expectedUuid) {
        UUID actual = getUuid(item);
        return actual != null && actual.equals(expectedUuid);
    }

    private Tier getTier(ItemStack item) {
        if (!isBackpack(item)) return null;
        String id = item.getItemMeta().getPersistentDataContainer().get(tierKey, PersistentDataType.STRING);
        return Tier.fromId(id);
    }

    private UUID getOrAssignUuid(Player player, int slot, ItemStack item) {
        UUID existing = getUuid(item);
        if (existing != null) return existing;

        ItemMeta meta = item.getItemMeta();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        UUID generated = UUID.randomUUID();
        pdc.set(uuidKey, PersistentDataType.STRING, generated.toString());
        meta.setMaxStackSize(1);
        item.setItemMeta(meta);
        player.getInventory().setItem(slot, item);
        return generated;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPvpDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = switch (event.getDamager()) {
            case Player p -> p;
            case org.bukkit.entity.Projectile proj when proj.getShooter() instanceof Player p -> p;
            default -> null;
        };
        if (attacker == null || attacker.equals(victim)) return;

        int seconds = Math.max(1, plugin.getConfig().getInt("Pvp.combat-seconds", 30));
        long until = System.currentTimeMillis() + seconds * 1000L;
        combatUntil.put(victim.getUniqueId(), until);
        combatUntil.put(attacker.getUniqueId(), until);
    }

    private boolean isInCombat(Player player) {
        if (!plugin.getConfig().getBoolean("Pvp.only-in-pvp", true)) {
            return false;
        }
        Long until = combatUntil.get(player.getUniqueId());
        if (until != null) {
            if (until > System.currentTimeMillis()) {
                return true;
            }
            combatUntil.remove(player.getUniqueId());
        }
        if (player.hasMetadata("combat") || player.hasMetadata("in_combat") || player.hasMetadata("pvptag")) {
            return true;
        }
        Plugin combatLogX = Bukkit.getPluginManager().getPlugin("CombatLogX");
        if (combatLogX != null && combatLogX.isEnabled()) {
            try {
                Object api = combatLogX.getClass().getMethod("getAPI").invoke(combatLogX);
                Object combatManager = api.getClass().getMethod("getCombatManager").invoke(api);
                Method isInCombat = combatManager.getClass().getMethod("isInCombat", Player.class);
                return Boolean.TRUE.equals(isInCombat.invoke(combatManager, player));
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Item itemEntity)) return;
        if (!isBackpack(itemEntity.getItemStack())) return;

        switch (event.getCause()) {
            case BLOCK_EXPLOSION, ENTITY_EXPLOSION, FIRE, FIRE_TICK, LAVA, LIGHTNING -> event.setCancelled(true);
            default -> {
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        protectDroppedBackpacks(event.blockList().stream().map(org.bukkit.block.Block::getLocation).toList());
        Iterator<org.bukkit.block.Block> it = event.blockList().iterator();
        while (it.hasNext()) {
            org.bukkit.block.Block b = it.next();
            if (b.getState() instanceof org.bukkit.inventory.InventoryHolder holder) {
                for (ItemStack s : holder.getInventory().getContents()) {
                    if (isBackpack(s)) {
                        it.remove();
                        break;
                    }
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        protectDroppedBackpacks(event.blockList().stream().map(org.bukkit.block.Block::getLocation).toList());
    }

    private void protectDroppedBackpacks(List<org.bukkit.Location> locations) {
        for (org.bukkit.Location loc : locations) {
            if (loc.getWorld() == null) continue;
            for (org.bukkit.entity.Entity entity : loc.getWorld().getNearbyEntities(loc, 4, 4, 4)) {
                if (entity instanceof Item itemEntity && isBackpack(itemEntity.getItemStack())) {
                    entity.setInvulnerable(true);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (!isBackpack(event.getItem().getItemStack())) return;

        if (countBackpacks(player) >= MAX_BACKPACKS_IN_INVENTORY) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        Player player = event.getPlayer();
        int slot = player.getInventory().getHeldItemSlot();
        ItemStack item = player.getInventory().getItem(slot);
        if (!isBackpack(item)) return;

        event.setCancelled(true);
        event.setUseItemInHand(Event.Result.DENY);

        if (activeSessions.containsKey(player.getUniqueId())) return;

        Tier tier = getTier(item);
        if (tier == null) return;

        UUID backpackUuid = getOrAssignUuid(player, slot, item);
        if (lockedBackpacks.contains(backpackUuid)) {
            player.sendMessage(miniMessage.deserialize("<red>Этот рюкзак уже открыт."));
            return;
        }

        Inventory inv = Bukkit.createInventory(null, tier.size,
                miniMessage.deserialize(tier.titleMini).decoration(TextDecoration.ITALIC, false));
        loadContents(backpackUuid, inv);

        lockedBackpacks.add(backpackUuid);
        activeSessions.put(player.getUniqueId(), new Session(slot, backpackUuid, tier, inv));

        player.openInventory(inv);
        player.playSound(player.getLocation(), Sound.ITEM_BUNDLE_INSERT, 0.9f, 1.0f);

        if (isInCombat(player)) {
            String prefix = plugin.getConfig().getString("messages.prefix", "");
            player.sendMessage(plugin.format(prefix + "<yellow>PvP-режим: можно только класть лут, забирать нельзя."));
        }
    }
        @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        ItemStack cursor = event.getCursor();
        ItemStack current = event.getCurrentItem();
        Inventory top = event.getView().getTopInventory();
        Inventory clicked = event.getClickedInventory();

        // Запрет держать более 3 рюкзаков в инвентаре при переносе из внешнего инвентаря
        if (clicked == top && isBackpack(cursor) && countBackpacks(player) >= MAX_BACKPACKS_IN_INVENTORY) {
            Session s = activeSessions.get(player.getUniqueId());
            if (s == null) {
                event.setCancelled(true);
                player.sendMessage(plugin.format(plugin.getConfig().getString("messages.prefix", "") + "<red>Максимум 3 рюкзака в инвентаре!"));
                return;
            }
        }

        Session session = activeSessions.get(player.getUniqueId());
        if (session == null) {
            // Запрет класть рюкзак в оффхенд, если в основной руке уже рюкзак (и наоборот)
            if (event.getSlot() == 40 && isBackpack(cursor) && isBackpack(player.getInventory().getItemInMainHand())) {
                event.setCancelled(true);
                player.sendMessage(plugin.format(plugin.getConfig().getString("messages.prefix", "") + "<red>Нельзя носить 2 рюкзака одновременно!"));
            }
            return;
        }

        if (clicked == player.getInventory() && event.getSlot() == session.heldSlot()) {
            event.setCancelled(true);
            return;
        }
        if (event.getHotbarButton() == session.heldSlot()) {
            event.setCancelled(true);
            return;
        }

        if (clicked == top && isForbiddenInside(cursor)) {
            event.setCancelled(true);
            return;
        }
        if (event.isShiftClick() && clicked == player.getInventory() && isForbiddenInside(current)) {
            event.setCancelled(true);
            return;
        }

        if (isInCombat(player)) {
            InventoryAction action = event.getAction();

            if (clicked == top && event.isShiftClick()) {
                event.setCancelled(true);
                denyPvpTake(player);
                return;
            }

            if (clicked == top) {
                boolean hasItemInSlot = current != null && current.getType() != Material.AIR;
                boolean hasCursor = cursor != null && cursor.getType() != Material.AIR;

                boolean taking = action == InventoryAction.PICKUP_ALL
                        || action == InventoryAction.PICKUP_HALF
                        || action == InventoryAction.PICKUP_ONE
                        || action == InventoryAction.PICKUP_SOME
                        || action == InventoryAction.COLLECT_TO_CURSOR
                        || action == InventoryAction.CLONE_STACK
                        || action == InventoryAction.DROP_ALL_SLOT
                        || action == InventoryAction.DROP_ONE_SLOT
                        || (action == InventoryAction.HOTBAR_SWAP && hasItemInSlot)
                        || (action == InventoryAction.SWAP_WITH_CURSOR && hasItemInSlot && hasCursor);

                if (taking) {
                    event.setCancelled(true);
                    denyPvpTake(player);
                }
            }
        }
    }

    private void denyPvpTake(Player player) {
        String prefix = plugin.getConfig().getString("messages.prefix", "");
        player.sendMessage(plugin.format(prefix + "<red>В PvP нельзя забирать предметы из рюкзака!"));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Session session = activeSessions.get(player.getUniqueId());
        if (session == null) return;

        int topSize = event.getView().getTopInventory().getSize();
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot < topSize && isForbiddenInside(event.getOldCursor())) {
                event.setCancelled(true);
                return;
            }
            if (rawSlot >= topSize) {
                int playerSlot = event.getView().convertSlot(rawSlot);
                if (playerSlot == session.heldSlot()) {
                    event.setCancelled(true);
                    return;
                }
            }
        }
    }

    @EventHandler
    public void onSwapHand(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (activeSessions.containsKey(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        boolean mainBp = isBackpack(event.getMainHandItem());
        boolean offBp = isBackpack(event.getOffHandItem());
        if (mainBp && offBp) {
            event.setCancelled(true);
            player.sendMessage(plugin.format(plugin.getConfig().getString("messages.prefix", "") + "<red>Нельзя носить 2 рюкзака одновременно!"));
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        Session session = activeSessions.get(event.getPlayer().getUniqueId());
        if (session != null && matchesSessionItem(event.getItemDrop().getItemStack(), session.backpackUuid())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        closeSessionAndSave(event.getEntity(), false);
        combatUntil.remove(event.getEntity().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        closeSessionAndSave(event.getPlayer(), false);
        combatUntil.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        closeSessionAndSave(player, true);
    }

    private void closeSessionAndSave(Player player, boolean playSound) {
        Session session = activeSessions.remove(player.getUniqueId());
        if (session == null) return;

        try {
            saveContents(session.backpackUuid(), session.inventory());
            updateItemLore(player, session.heldSlot(), session.tier(), session.backpackUuid(), session.inventory());
        } finally {
            lockedBackpacks.remove(session.backpackUuid());
        }

        if (playSound) {
            player.playSound(player.getLocation(), Sound.ITEM_BUNDLE_DROP_CONTENTS, 0.9f, 1.0f);
        }
    }

    private void saveActiveOnly() {
        for (Map.Entry<UUID, Session> entry : Map.copyOf(activeSessions).entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            Session session = entry.getValue();
            if (player != null && player.isOnline()) {
                saveContents(session.backpackUuid(), session.inventory());
                updateItemLore(player, session.heldSlot(), session.tier(), session.backpackUuid(), session.inventory());
            }
        }
    }

    public void saveAllAndClose() {
        if (autoSaveTask != null) {
            autoSaveTask.cancel();
        }
        for (Map.Entry<UUID, Session> entry : Map.copyOf(activeSessions).entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            Session session = entry.getValue();
            if (player != null) {
                saveContents(session.backpackUuid(), session.inventory());
                updateItemLore(player, session.heldSlot(), session.tier(), session.backpackUuid(), session.inventory());
                player.closeInventory();
            }
            lockedBackpacks.remove(session.backpackUuid());
        }
        activeSessions.clear();
    }

    private boolean isForbiddenInside(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return false;
        String name = item.getType().name();
        return isBackpack(item) || name.endsWith("SHULKER_BOX") || name.endsWith("BUNDLE");
    }

    private File fileFor(UUID uuid) {
        return new File(storageFolder, uuid + ".yml");
    }

    private void loadContents(UUID uuid, Inventory inv) {
        File file = fileFor(uuid);
        if (!file.exists()) return;

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack stack = cfg.getItemStack("slots." + i);
            if (stack != null) {
                inv.setItem(i, stack);
            }
        }
    }

    private void saveContents(UUID uuid, Inventory inv) {
        YamlConfiguration cfg = new YamlConfiguration();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack != null && stack.getType() != Material.AIR) {
                cfg.set("slots." + i, stack);
            }
        }
        try {
            cfg.save(fileFor(uuid));
        } catch (IOException e) {
            plugin.getLogger().warning("Не удалось сохранить рюкзак " + uuid + ": " + e.getMessage());
        }
    }
}
