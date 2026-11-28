package de.ethria.Commands.BlockDataKeeperSubcommands;

import de.ethria.Database.DatabaseManager;
import de.ethria.main.Main;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.Map;

public final class Check implements CommandExecutor, TabCompleter {
    private final Main plugin;
    private final DatabaseManager database;

    public Check(Main plugin, DatabaseManager database) {
        this.plugin = plugin;
        this.database = database;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("ethriaaddons.command.blockdatakeeper.check")) {
            sender.sendMessage(plugin.languageManager().message("blockdatakeeper.check.no-permission"));
            return true;
        }
        if (args.length != 2 || !args[0].equalsIgnoreCase("check")) {
            sender.sendMessage(plugin.languageManager().message("blockdatakeeper.check.usage"));
            return true;
        }
        boolean all = args[1].equalsIgnoreCase("all");
        if (!all && !args[1].equalsIgnoreCase("chunk")) {
            sender.sendMessage(plugin.languageManager().message("blockdatakeeper.check.usage"));
            return true;
        }
        if (!all && !(sender instanceof Player)) {
            sender.sendMessage(plugin.languageManager().message("blockdatakeeper.check.player-only"));
            return true;
        }
        String world = all ? null : ((Player) sender).getWorld().getName();
        int cx = all ? 0 : ((Player) sender).getLocation().getBlockX() >> 4;
        int cz = all ? 0 : ((Player) sender).getLocation().getBlockZ() >> 4;
        sender.sendMessage(plugin.languageManager().message("blockdatakeeper.check.started"));
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try { return database.loadBlockDataChunks(database.blockDataServerId()); }
            catch (Exception exception) { throw new java.util.concurrent.CompletionException(exception); }
        }).whenComplete((chunks, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null) {
                sender.sendMessage(plugin.languageManager().message("blockdatakeeper.check.failed", "error", String.valueOf(error.getCause().getMessage())));
                return;
            }
            ArrayDeque<Map.Entry<String, java.util.List<int[]>>> selected = new ArrayDeque<>();
            chunks.entrySet().stream().filter(entry -> {
                String[] key=entry.getKey().split(":");
                if (key.length != 3) return false;
                if (all) return true;
                int chunkX = parse(key[1]);
                int chunkZ = parse(key[2]);
                return key[0].equals(world)
                        && chunkX >= cx - 2 && chunkX <= cx + 2
                        && chunkZ >= cz - 2 && chunkZ <= cz + 2;
            }).forEach(selected::add);
            new ChunkRun(sender, selected).next();
        }));
        return true;
    }

    @Override
    public java.util.List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("ethriaaddons.command.blockdatakeeper.check")) return java.util.List.of();
        if (args.length == 1) return "check".startsWith(args[0].toLowerCase(java.util.Locale.ROOT)) ? java.util.List.of("check") : java.util.List.of();
        if (args.length == 2 && args[0].equalsIgnoreCase("check")) {
            String prefix=args[1].toLowerCase(java.util.Locale.ROOT);
            return java.util.List.of("all","chunk").stream().filter(value->value.startsWith(prefix)).toList();
        }
        return java.util.List.of();
    }

    private int parse(String value) { try { return Integer.parseInt(value); } catch (NumberFormatException ignored) { return Integer.MIN_VALUE; } }

    private final class ChunkRun {
        private final CommandSender sender;
        private final ArrayDeque<Map.Entry<String, java.util.List<int[]>>> chunks;
        private int checked, removed, failed, pendingDeletes;
        private boolean summarySent;
        private ChunkRun(CommandSender sender, ArrayDeque<Map.Entry<String, java.util.List<int[]>>> chunks) { this.sender=sender; this.chunks=chunks; }
        private void next() {
            var entry=chunks.poll();
            if (entry==null) {
                if (pendingDeletes==0) sendSummary();
                return;
            }
            String[] key=entry.getKey().split(":");
            if(key.length!=3) { failed++; next(); return; }
            var world=plugin.getServer().getWorld(key[0]);
            int x=parse(key[1]),z=parse(key[2]);
            if(world==null || x==Integer.MIN_VALUE || z==Integer.MIN_VALUE) { failed+=entry.getValue().size(); next(); return; }
            boolean wasLoaded=world.isChunkLoaded(x,z);
            world.getChunkAtAsync(x,z,true).whenComplete((chunk,error)->plugin.getServer().getScheduler().runTask(plugin,()->{
                if(error!=null || chunk==null) failed+=entry.getValue().size();
                else for(int[] pos:entry.getValue()) {
                    checked++;
                    if(world.getBlockAt(pos[0],pos[1],pos[2]).getType().isAir()) {
                        pendingDeletes++;
                        databaseDelete(entry.getKey().split(":")[0],pos[0],pos[1],pos[2]);
                    }
                }
                if(!wasLoaded && world.isChunkLoaded(x,z)) world.unloadChunkRequest(x,z);
                plugin.getServer().getScheduler().runTaskLater(plugin,this::next,1L);
            }));
        }
        private void databaseDelete(String world,int x,int y,int z) {
            java.util.concurrent.CompletableFuture.supplyAsync(()->{
                try { database.deleteBlockData(database.blockDataServerId(),world,x,y,z); return true; }
                catch(Exception exception) { plugin.getLogger().warning("BlockDataKeeper check cleanup failed: "+exception.getMessage()); return false; }
            }).whenComplete((deleted,error)->plugin.getServer().getScheduler().runTask(plugin,()->{
                if(error==null && Boolean.TRUE.equals(deleted)) removed++; else failed++;
                pendingDeletes--;
                if(chunks.isEmpty() && pendingDeletes==0) sendSummary();
            }));
        }
        private void sendSummary() {
            if (summarySent) return;
            summarySent = true;
            sender.sendMessage(plugin.languageManager().message("blockdatakeeper.check.completed", "deleted", String.valueOf(removed), "checked", String.valueOf(checked), "failed", String.valueOf(failed)));
        }
    }
}
