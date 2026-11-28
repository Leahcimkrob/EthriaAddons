package de.ethria.Commands.BlockDataKeeperSubcommands;

import de.ethria.Database.DatabaseManager;
import org.bukkit.command.CommandSender;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;

public final class Convert {
    private final DatabaseManager database;
    public Convert(DatabaseManager database){this.database=database;}
    public boolean execute(CommandSender sender,String[] args){
        if(!sender.hasPermission("ethriaaddons.command.blockdatakeeper.convert")){sender.sendMessage("Keine Berechtigung.");return true;}
        if(args.length!=3){sender.sendMessage("Verwendung: /blockdatakeeper convert <sqlite|mysql> <sqlite|mysql>");return true;}
        try{database.convert("blockdatakeeper",args[1],args[2]);sender.sendMessage("BlockDataKeeper-Datenbank konvertiert.");}
        catch(SQLException|IllegalArgumentException ex){sender.sendMessage("Konvertierung fehlgeschlagen: "+ex.getMessage());database.getPluginLogger().log(Level.SEVERE,"BlockDataKeeper conversion failed",ex);}return true;
    }
    public List<String> complete(String prefix){return List.of("sqlite","mysql").stream().filter(s->s.startsWith(prefix.toLowerCase(Locale.ROOT))).toList();}
}
