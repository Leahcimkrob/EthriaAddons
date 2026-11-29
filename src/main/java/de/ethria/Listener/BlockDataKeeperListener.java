package de.ethria.Listener;

import de.ethria.Database.DatabaseManager;
import de.ethria.main.Main;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.ArmorStand;
import org.bukkit.block.BlockFace;
import org.bukkit.inventory.ItemStack;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class BlockDataKeeperListener implements Listener {
    private final Main plugin; private final DatabaseManager db; private final String server;
    private final Map<String,String> cache = new ConcurrentHashMap<>();
    private final Map<String,Object> locks = new ConcurrentHashMap<>();
    private final AtomicBoolean preloadComplete = new AtomicBoolean(false);
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> { Thread t=new Thread(r,"BlockDataKeeper-DB");t.setDaemon(true);return t; });
    public BlockDataKeeperListener(Main plugin, DatabaseManager db) {
        this.plugin=plugin;this.db=db;this.server=db.blockDataServerId();
        worker.execute(() -> {
            try {
                Map<String,String> loaded=db.loadBlockData(server);
                cache.putAll(loaded);
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    try { reconcileChunks(db.loadBlockDataChunks(server)); }
                    catch (Exception ex) { plugin.getLogger().warning("BlockDataKeeper chunk preload failed: "+ex.getMessage()); preloadComplete.set(true); }
                });
            } catch(Exception e){plugin.getLogger().warning("BlockDataKeeper preload failed: "+e.getMessage()); preloadComplete.set(true);}
        });
    }
    public void shutdown() { worker.shutdown(); }
    private String key(Block b) { return b.getWorld().getName()+":"+b.getX()+":"+b.getY()+":"+b.getZ(); }
    private void reconcileChunks(Map<String,java.util.List<int[]>> chunks) {
        java.util.ArrayDeque<ChunkAudit> pending=new java.util.ArrayDeque<>();
        chunks.forEach((key,positions)->{String[] p=key.split(":");if(p.length==3)try{pending.add(new ChunkAudit(p[0],Integer.parseInt(p[1]),Integer.parseInt(p[2]),positions));}catch(NumberFormatException ignored){}});
        auditNextChunk(pending);
    }

    private void auditNextChunk(java.util.ArrayDeque<ChunkAudit> pending) {
        ChunkAudit audit=pending.poll();
        if (audit==null) { preloadComplete.set(true); return; }
        org.bukkit.World world=plugin.getServer().getWorld(audit.world());
        if (world==null) { plugin.getLogger().warning("BlockDataKeeper skipped missing world '"+audit.world()+"'."); auditNextChunk(pending); return; }
        boolean alreadyLoaded=world.isChunkLoaded(audit.chunkX(),audit.chunkZ());
        world.getChunkAtAsync(audit.chunkX(),audit.chunkZ(),true).whenComplete((chunk,error)->
                plugin.getServer().getScheduler().runTask(plugin,()->{
                    if (error==null && chunk!=null) {
                        for (int[] pos:audit.positions()) {
                            if (world.getBlockAt(pos[0],pos[1],pos[2]).getType().isAir()) forget(audit.world(),pos[0],pos[1],pos[2]);
                        }
                    } else if (error!=null) plugin.getLogger().warning("Could not audit BlockDataKeeper chunk " + audit.world()+" "+audit.chunkX()+","+audit.chunkZ()+": "+error.getMessage());
                    if (!alreadyLoaded && world.isChunkLoaded(audit.chunkX(),audit.chunkZ())) world.unloadChunkRequest(audit.chunkX(),audit.chunkZ());
                    plugin.getServer().getScheduler().runTaskLater(plugin,()->auditNextChunk(pending),1L);
                }));
    }
    private record ChunkAudit(String world,int chunkX,int chunkZ,java.util.List<int[]> positions) { }
    private void forget(String world, int x, int y, int z) {
        String k=world+":"+x+":"+y+":"+z; cache.remove(k);
        worker.execute(() -> { try { db.deleteBlockData(server,world,x,y,z); } catch(Exception ex){plugin.getLogger().warning("BlockDataKeeper delete failed: "+ex.getMessage());} });
    }
    private void save(String world, int x, int y, int z, ItemStack item) {
        if (!hasItemComponentsToPreserve(item)) return;
        ItemStack saved=item.clone(); saved.setAmount(1);
        String data=Base64.getEncoder().encodeToString(saved.serializeAsBytes());
        String k=world+":"+x+":"+y+":"+z; cache.put(k,data);
        synchronized(locks.computeIfAbsent(k,key->new Object())) {
            worker.execute(() -> { try { db.saveBlockData(server,world,x,y,z,data); } catch(Exception ex){plugin.getLogger().warning("BlockDataKeeper save failed: "+ex.getMessage());} });
        }
    }
    @EventHandler(ignoreCancelled=true) public void place(BlockPlaceEvent e) {
        Block b=e.getBlockPlaced();
        ItemStack placed=e.getItemInHand();
        save(b.getWorld().getName(),b.getX(),b.getY(),b.getZ(),placed);
    }

    @EventHandler(ignoreCancelled=true) public void hangingPlace(HangingPlaceEvent e) {
        ItemStack placed=e.getItemStack();
        if (placed == null || placed.getType().isAir()) placed=e.getPlayer().getInventory().getItem(e.getHand());
        save(e.getBlock().getWorld().getName(),e.getBlock().getX(),e.getBlock().getY(),e.getBlock().getZ(),placed);
    }

    @EventHandler(ignoreCancelled=true) public void entityPlace(EntityPlaceEvent e) {
        if (e.getEntity() instanceof ItemDisplay display) {
            Block support=e.getBlock().getRelative(e.getBlockFace());
            save(support.getWorld().getName(),support.getX(),support.getY(),support.getZ(),display.getItemStack());
        } else if (e.getEntity() instanceof ArmorStand stand) {
            ItemStack helmet=stand.getEquipment() == null ? null : stand.getEquipment().getHelmet();
            Block support=e.getBlock().getRelative(e.getBlockFace());
            save(support.getWorld().getName(),support.getX(),support.getY(),support.getZ(),helmet);
        }
    }

    public void itemsAdderFurniturePlaced(org.bukkit.event.Event event) {
        if (!event.getClass().getName().equals("dev.lone.itemsadder.api.Events.FurniturePlacedEvent")) return;
        try {
            Entity entity=(Entity)event.getClass().getMethod("getBukkitEntity").invoke(event);
            Object furniture=event.getClass().getMethod("getFurniture").invoke(event);
            ItemStack template=furniture==null?null:(ItemStack)furniture.getClass().getMethod("getItemStack").invoke(furniture);
            ItemStack item=null;
            if (event instanceof org.bukkit.event.player.PlayerEvent playerEvent && template!=null) {
                var inventory=playerEvent.getPlayer().getInventory();
                for (ItemStack candidate:inventory.getContents()) {
                    if (candidate==null || candidate.getType()!=template.getType()) continue;
                    if (hasItemComponentsToPreserve(candidate) && isSameItemsAdderItem(candidate,template)) { item=candidate.clone(); break; }
                }
            }
            if (!hasItemComponentsToPreserve(item)) item=entity instanceof ItemFrame frame ? frame.getItem()
                    : entity instanceof ItemDisplay display ? display.getItemStack()
                    : entity instanceof ArmorStand stand && stand.getEquipment()!=null ? stand.getEquipment().getHelmet() : null;
            if (!hasItemComponentsToPreserve(item)) item=template;
            Block at=entity.getLocation().getBlock();
            save(at.getWorld().getName(),at.getX(),at.getY(),at.getZ(),item);
        } catch (ReflectiveOperationException | ClassCastException exception) {
            plugin.getLogger().fine("Could not read ItemsAdder furniture placement: "+exception.getMessage());
        }
    }

    private boolean isSameItemsAdderItem(ItemStack candidate,ItemStack template) {
        try {
            Class<?> customStack=Class.forName("dev.lone.itemsadder.api.CustomStack");
            Object left=customStack.getMethod("byItemStack",ItemStack.class).invoke(null,candidate);
            Object right=customStack.getMethod("byItemStack",ItemStack.class).invoke(null,template);
            if (left==null||right==null) return false;
            String leftId=(String)customStack.getMethod("getNamespacedID").invoke(left);
            String rightId=(String)customStack.getMethod("getNamespacedID").invoke(right);
            return leftId!=null&&leftId.equals(rightId);
        } catch (ReflectiveOperationException exception) { return false; }
    }

    public void itemsAdderFurnitureBreak(org.bukkit.event.Event event) {
        if (!event.getClass().getName().equals("dev.lone.itemsadder.api.Events.FurnitureBreakEvent")) return;
        try {
            Entity entity=(Entity)event.getClass().getMethod("getBukkitEntity").invoke(event);
            Block at=entity.getLocation().getBlock();
            String k=key(at);
            String data=cache.get(k);
            if (data == null) return;
            ItemStack restored=ItemStack.deserializeBytes(Base64.getDecoder().decode(data));
            restored.setAmount(1);
            restoreFurnitureDrop(entity,at,k,restored,10);
        } catch (ReflectiveOperationException | IllegalArgumentException exception) {
            plugin.getLogger().warning("Could not restore ItemsAdder furniture drop: "+exception.getMessage());
        }
    }

    private void restoreFurnitureDrop(Entity entity, Block at, String k, ItemStack restored, int attemptsLeft) {
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                var nearby=entity.getWorld().getNearbyEntities(entity.getLocation(),3,3,3).stream()
                        .filter(org.bukkit.entity.Item.class::isInstance)
                        .map(org.bukkit.entity.Item.class::cast)
                        .filter(drop -> drop.getItemStack().getType() == restored.getType())
                        .filter(drop -> isSameItemsAdderItem(drop.getItemStack(),restored))
                        .findFirst();
                if (nearby.isPresent()) {
                    ItemStack generated=nearby.get().getItemStack();
                    org.bukkit.inventory.meta.ItemMeta target=generated.getItemMeta();
                    org.bukkit.inventory.meta.ItemMeta source=restored.getItemMeta();
                    target.displayName(source.hasCustomName() ? source.displayName() : null);
                    target.itemName(source.hasItemName() ? source.itemName() : null);
                    target.lore(source.hasLore() ? source.lore() : null);
                    copyDyedColor(source, target);
                    copyEnchantments(source, target);
                    generated.setItemMeta(target);
                    nearby.get().setItemStack(generated);
                }
                if (attemptsLeft > 1) restoreFurnitureDrop(entity,at,k,restored,attemptsLeft-1);
                else if (nearby.isPresent()) {
                    cache.remove(k);
                    forget(at.getWorld().getName(),at.getX(),at.getY(),at.getZ());
                } else plugin.getLogger().warning("ItemsAdder furniture drop was not found after retries at " + k);
            }, 1L);
    }


    @EventHandler(ignoreCancelled=true) public void hangingBreak(HangingBreakEvent e) {
        if (!(e.getEntity() instanceof ItemFrame frame)) return;
        if (plugin.getServer().getPluginManager().isPluginEnabled("ItemsAdder")) return;
        removeAndDrop(frame.getLocation().getBlock().getRelative(frame.getAttachedFace()),frame.getItem());
    }

    @EventHandler public void itemDisplayBreak(org.bukkit.event.entity.EntityDeathEvent e) {
        if (!(e.getEntity() instanceof ItemDisplay display)) return;
        if (plugin.getServer().getPluginManager().isPluginEnabled("ItemsAdder")) return;
        Block support=display.getLocation().getBlock();
        removeAndDrop(support,display.getItemStack());
    }

    private void removeAndDrop(Block block, ItemStack entityItem) {
        String k=key(block); String data=cache.remove(k);
        if (data != null) {
            try { ItemStack restored=ItemStack.deserializeBytes(Base64.getDecoder().decode(data)); restored.setAmount(1); block.getWorld().dropItemNaturally(block.getLocation(),restored); }
            catch (IllegalArgumentException ex) { plugin.getLogger().warning("Could not restore ItemsAdder furniture item: "+ex.getMessage()); }
        }
        forget(block.getWorld().getName(),block.getX(),block.getY(),block.getZ());
    }
    @EventHandler(ignoreCancelled=true) public void breakBlock(BlockBreakEvent e) {
        Block b=e.getBlock(); String k=key(b); String data=cache.get(k);
        if(data==null) return;
        try {
            ItemStack saved=ItemStack.deserializeBytes(Base64.getDecoder().decode(data));
            if (saved.getType() == b.getType()) {
                if (b.getState() instanceof org.bukkit.block.ShulkerBox) {
                    // Let Bukkit create the shulker drop from its live block state so its
                    // inventory contents are preserved. Metadata is applied in BlockDropItemEvent.
                } else {
                    saved.setAmount(1);
                    e.setDropItems(false);
                    b.getWorld().dropItemNaturally(b.getLocation(), saved);
                }
            }
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("Could not restore broken block item data: "+exception.getMessage());
        }
        cache.remove(k);
        synchronized(locks.computeIfAbsent(k,x->new Object())) { worker.execute(() -> { try { db.deleteBlockData(server,b.getWorld().getName(),b.getX(),b.getY(),b.getZ()); } catch(Exception ex){plugin.getLogger().warning("BlockDataKeeper delete failed: "+ex.getMessage());} }); }
    }

    @EventHandler(ignoreCancelled=true)
    public void restoreShulkerDrop(BlockDropItemEvent event) {
        Block block = event.getBlock();
        if (!(block.getState() instanceof org.bukkit.block.ShulkerBox)) return;
        String data = cache.get(key(block));
        if (data == null) return;
        try {
            ItemStack saved = ItemStack.deserializeBytes(Base64.getDecoder().decode(data));
            if (saved.getType() != block.getType()) return;
            org.bukkit.inventory.meta.ItemMeta savedMeta = saved.getItemMeta();
            for (org.bukkit.entity.Item droppedEntity : event.getItems()) {
                ItemStack dropped = droppedEntity.getItemStack();
                if (dropped.getType() != block.getType()) continue;
                org.bukkit.inventory.meta.ItemMeta dropMeta = dropped.getItemMeta();
                if (savedMeta != null && dropMeta != null) {
                    dropMeta.displayName(savedMeta.hasCustomName() ? savedMeta.displayName() : null);
                    dropMeta.itemName(savedMeta.hasItemName() ? savedMeta.itemName() : null);
                    dropMeta.lore(savedMeta.hasLore() ? savedMeta.lore() : null);
                    copyDyedColor(savedMeta, dropMeta);
                    copyEnchantments(savedMeta, dropMeta);
                    dropped.setItemMeta(dropMeta);
                    droppedEntity.setItemStack(dropped);
                }
                break;
            }
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("Could not restore shulker metadata: " + exception.getMessage());
        }
    }

    @EventHandler(ignoreCancelled=true)
    public void blockChanged(org.bukkit.event.block.BlockPhysicsEvent event) {
        if (preloadComplete.get() && event.getChangedType().isAir()) forget(event.getBlock().getWorld().getName(),event.getBlock().getX(),event.getBlock().getY(),event.getBlock().getZ());
    }

    private boolean hasItemComponentsToPreserve(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        var meta = item.getItemMeta();
        return meta.hasCustomName() || meta.hasItemName() || meta.hasLore()
                || meta.hasEnchants() || meta.hasEnchantmentGlintOverride();
    }

    private void copyDyedColor(org.bukkit.inventory.meta.ItemMeta source, org.bukkit.inventory.meta.ItemMeta target) {
        if (source instanceof org.bukkit.inventory.meta.LeatherArmorMeta sourceColor
                && target instanceof org.bukkit.inventory.meta.LeatherArmorMeta targetColor) {
            targetColor.setColor(sourceColor.getColor());
        }
    }

    private void copyEnchantments(org.bukkit.inventory.meta.ItemMeta source, org.bukkit.inventory.meta.ItemMeta target) {
        // Merge enchantments instead of replacing the target meta. ItemsAdder drops can
        // carry their own custom components and enchantments that must remain untouched.
        source.getEnchants().forEach((enchantment, level) -> target.addEnchant(enchantment, level, true));
        if (source.hasEnchantmentGlintOverride()) {
            target.setEnchantmentGlintOverride(source.getEnchantmentGlintOverride());
        }
    }

}
