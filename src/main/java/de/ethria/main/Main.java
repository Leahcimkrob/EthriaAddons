package de.ethria.main;

import de.ethria.Commands.EthriaAddonCommand;
import de.ethria.Commands.DragonEggCutterCommand;
import de.ethria.Commands.HoloPanelSubcommands.Editor;
import de.ethria.HoloPanel.HoloPanelEngine;
import de.ethria.Commands.LocateBiomeCommand;
import de.ethria.Commands.LocateBiomeTabCompleter;
import de.ethria.Commands.HoloPanelCommand;
import de.ethria.Commands.AutoMessageCommand;
import de.ethria.Commands.ViewNbtCommand;
import de.ethria.Commands.BlockDataKeeperSubcommands.Check;
import de.ethria.Scheduler.AutoMessageScheduler;
import de.ethria.Database.DatabaseManager;
import de.ethria.Language.LanguageManager;
import de.ethria.Config.DragonEggConfig;
import de.ethria.Config.LocateBiomeConfig;
import de.ethria.Config.YamlDefaults;
import org.bukkit.configuration.file.YamlConfiguration;
import java.io.File;
import de.ethria.Listener.ClickListener;
import de.ethria.Listener.BlockDataKeeperListener;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.sql.SQLException;
import java.util.logging.Level;

public final class Main extends JavaPlugin {

    private static final Set<String> ALIAS_TARGETS = Set.of("ethriaaddon", "holopanel", "locatebiome");
    private final Map<String, Command> registeredAliases = new LinkedHashMap<>();

    public static String Prefix;
    public static NamespacedKey HOLOPANEL_ID_KEY;
    private DatabaseManager databaseManager;
    private AutoMessageScheduler autoMessageScheduler;
    private LanguageManager languageManager;
    private Editor holoPanelEditor;
    private HoloPanelCommand holoPanelCommand;
    private AutoMessageCommand autoMessageCommand;
    private ViewNbtCommand viewNbtCommand;
    private BlockDataKeeperListener blockDataKeeperListener;
    private File autoMessageConfigFile;
    private File autoMessageGuiConfigFile;
    private YamlConfiguration autoMessageConfig;
    private int LBTimeout;
    private double LBMoney;
    private String DependPlotSquaredWorld;
    private boolean DependPlotSquared, FDragonEgg, LBEnabled, HoloPanelEnabled;

    private ArrayList<String> FDragonEggMaterial = new ArrayList<>();
    private ArrayList<String> FDragonEggKey = new ArrayList<>();
    private ArrayList<String> FDragonEggID = new ArrayList<>();
    private ArrayList<String> FDragonEggName = new ArrayList<>();
    private ArrayList<String> FDragonEggLore = new ArrayList<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getConfig().options().copyDefaults(true);
        saveConfig();
        HOLOPANEL_ID_KEY = new NamespacedKey(this, "holopanel_id");
        languageManager = new LanguageManager(this);
        languageManager.load();
        autoMessageConfigFile = new File(getDataFolder(), "Addons/AutoMesssage/automessage.yml");
        autoMessageConfig = YamlDefaults.loadAndUpdate(this, "Addons/AutoMesssage/automessage.yml", autoMessageConfigFile);
        autoMessageGuiConfigFile = new File(getDataFolder(), "Addons/AutoMesssage/automessageGUi.yml");
        YamlDefaults.loadAndUpdate(this, "Addons/AutoMesssage/automessageGUi.yml", autoMessageGuiConfigFile);
        getCommand("ethriaaddon").setExecutor(new EthriaAddonCommand(this, languageManager));
        getCommand("ethriaaddon").setTabCompleter((org.bukkit.command.TabCompleter) getCommand("ethriaaddon").getExecutor());
        try {
            databaseManager = new DatabaseManager(this);
            try {
                databaseManager.initializeHoloPanel();
            } catch (SQLException exception) {
                getLogger().log(Level.SEVERE, "Could not initialize the HoloPanel database.", exception);
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
            try {
                databaseManager.initializeAutoMessage();
            } catch (SQLException exception) {
                getLogger().log(Level.SEVERE, "Could not initialize the AutoMessage database. Check Addons/AutoMesssage/automessage.yml (database.mysql.database).", exception);
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
            try { databaseManager.initializeBlockDataKeeper(); }
            catch (SQLException exception) { getLogger().log(Level.SEVERE, "Could not initialize BlockDataKeeper database.", exception); getServer().getPluginManager().disablePlugin(this); return; }
        } catch (SQLException | IllegalArgumentException exception) {
            getLogger().log(Level.SEVERE, "Could not initialize database configuration.", exception);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        Prefix = ChatColor.translateAlternateColorCodes('&', getConfig().getString("Prefix", "&9&lEthria &8≫ "));
        FDragonEgg = getConfig().getBoolean("DragonEgg", true);
        LBEnabled = getConfig().getBoolean("LocateBiome", true);
        HoloPanelEnabled = getConfig().getBoolean("HoloPanel", true);
        DependPlotSquared = getConfig().getBoolean("PlotSquaredCheck", true);
        DependPlotSquaredWorld = getConfig().getString("PlotSquaredWorld", "world");

        // DragonEgg-Settings laden
        DragonEggConfig dragonegg = new DragonEggConfig(this, FDragonEggMaterial, FDragonEggKey, FDragonEggID, FDragonEggName, FDragonEggLore);
        dragonegg.readConfig();
        // LocateBiome-Settings laden
        loadLocateBiomeSettings();

        DependPlotSquared = DependPlotSquared && checkRequirements();
        getServer().getPluginManager().registerEvents(new ClickListener(DependPlotSquared, DependPlotSquaredWorld, FDragonEgg, FDragonEggMaterial, FDragonEggID, FDragonEggName, FDragonEggLore), this);
        updateLocateBiomeCommand();
        getCommand("locatebiome").setTabCompleter(new LocateBiomeTabCompleter());
        if (HoloPanelEnabled) {
            HoloPanelEngine holoPanelEngine = new HoloPanelEngine(this, databaseManager);
            try {
                holoPanelEngine.restoreAll();
            } catch (SQLException exception) {
                getLogger().log(Level.WARNING, "Could not restore saved HoloPanels.", exception);
            }
            holoPanelEditor = new Editor(this, databaseManager, languageManager, holoPanelEngine);
            getServer().getPluginManager().registerEvents(holoPanelEditor, this);
            holoPanelCommand = new HoloPanelCommand(this, databaseManager, languageManager, holoPanelEditor);
        } else {
            holoPanelCommand = new HoloPanelCommand(this, databaseManager, languageManager, null);
        }
        getCommand("holopanel").setExecutor(holoPanelCommand);
        getCommand("holopanel").setTabCompleter(holoPanelCommand);
        autoMessageCommand = new AutoMessageCommand(this, databaseManager, languageManager);
        getServer().getPluginManager().registerEvents(autoMessageCommand.configGui(), this);
        getServer().getPluginManager().registerEvents(autoMessageCommand.editor(), this);
        if (getConfig().getBoolean("AutoMessage", true)) {
            autoMessageScheduler = new AutoMessageScheduler(this, databaseManager);
            autoMessageScheduler.start();
        }
        getCommand("automessage").setExecutor(autoMessageCommand);
        getCommand("automessage").setTabCompleter(autoMessageCommand);
        viewNbtCommand = new ViewNbtCommand(this, languageManager);
        getServer().getPluginManager().registerEvents(viewNbtCommand, this);
        getCommand("viewnbt").setExecutor(viewNbtCommand);
        getCommand("viewnbt").setTabCompleter(viewNbtCommand);
        DragonEggCutterCommand dragonEggCutterCommand = new DragonEggCutterCommand(
                FDragonEggKey, FDragonEggMaterial, FDragonEggID, FDragonEggName, FDragonEggLore, languageManager);
        getCommand("dragoneggcutter").setExecutor(dragonEggCutterCommand);
        blockDataKeeperListener = new BlockDataKeeperListener(this, databaseManager);
        getServer().getPluginManager().registerEvents(blockDataKeeperListener, this);
        Check blockDataCheck = new Check(this, databaseManager);
        getCommand("blockdatakeeper").setExecutor(blockDataCheck);
        getCommand("blockdatakeeper").setTabCompleter(blockDataCheck);
        if (Bukkit.getPluginManager().isPluginEnabled("ItemsAdder")) {
            try {
                Class<?> placedEvent = Class.forName("dev.lone.itemsadder.api.Events.FurniturePlacedEvent");
                org.bukkit.event.Listener itemsAdderListener = new org.bukkit.event.Listener() {};
                org.bukkit.plugin.EventExecutor executor = (listener, event) -> blockDataKeeperListener.itemsAdderFurniturePlaced(event);
                getServer().getPluginManager().registerEvent((Class<? extends org.bukkit.event.Event>) placedEvent,
                        itemsAdderListener, org.bukkit.event.EventPriority.MONITOR, executor, this, true);
                Class<?> breakEvent = Class.forName("dev.lone.itemsadder.api.Events.FurnitureBreakEvent");
                org.bukkit.plugin.EventExecutor breakExecutor = (listener, event) -> blockDataKeeperListener.itemsAdderFurnitureBreak(event);
                getServer().getPluginManager().registerEvent((Class<? extends org.bukkit.event.Event>) breakEvent,
                        itemsAdderListener, org.bukkit.event.EventPriority.HIGHEST, breakExecutor, this, true);
            } catch (ClassNotFoundException exception) {
                getLogger().warning("ItemsAdder is enabled, but its FurniturePlacedEvent is unavailable.");
            }
        }
        getCommand("dragoneggcutter").setTabCompleter(dragonEggCutterCommand);
        registerCommandAliases();
        Bukkit.getConsoleSender().sendMessage(Prefix + "§a§lEthriaAddons aktiviert! §2(v" + this.getDescription().getVersion() + ")");
    }

    @Override
    public void onDisable() {
        if (blockDataKeeperListener != null) blockDataKeeperListener.shutdown();
        if (autoMessageScheduler != null) autoMessageScheduler.stop();
        Bukkit.getConsoleSender().sendMessage(Prefix + "§c§lEthriaAddons deaktiviert! §4(v" + this.getDescription().getVersion() + ")");
    }

    public void reloadPluginConfiguration() {
        org.bukkit.configuration.file.FileConfiguration previousConfig = getConfig();
        String previousPrefix = Prefix;
        reloadConfig();
        try {
            getConfig().options().copyDefaults(true);
            saveConfig();
            languageManager.reload();
            new DragonEggConfig(this, FDragonEggMaterial, FDragonEggKey, FDragonEggID, FDragonEggName, FDragonEggLore).readConfig();
            loadLocateBiomeSettings();
            updateLocateBiomeCommand();
            if (databaseManager != null) databaseManager.reloadConfigDefaults();
            if (holoPanelEditor != null) holoPanelEditor.reloadGuiConfig();
            if (autoMessageCommand != null) autoMessageCommand.reloadGuiConfigs();
            if (viewNbtCommand != null) viewNbtCommand.reloadGuiConfig();
            Prefix = ChatColor.translateAlternateColorCodes('&', getConfig().getString("Prefix", "&9&lEthria &8≫ "));
        } catch (RuntimeException exception) {
            getConfig().set("Prefix", previousConfig.getString("Prefix", "&9&lEthria &8≫ "));
            Prefix = previousPrefix;
            throw exception;
        }
        registerCommandAliases();
    }

    public void reloadAutoMessageConfig() {
        autoMessageConfig = YamlDefaults.loadAndUpdate(this, "Addons/AutoMesssage/automessage.yml", autoMessageConfigFile);
        YamlDefaults.loadAndUpdate(this, "Addons/AutoMesssage/automessageGUi.yml", autoMessageGuiConfigFile);
        if (autoMessageCommand != null) autoMessageCommand.reloadGuiConfigs();
        if (databaseManager != null) databaseManager.reloadConfigDefaults();
        if (autoMessageScheduler != null) autoMessageScheduler.restart();
    }

    public YamlConfiguration autoMessageConfig() { return autoMessageConfig; }
    public LanguageManager languageManager() { return languageManager; }
    public File autoMessageConfigFile() { return autoMessageConfigFile; }
    public AutoMessageScheduler autoMessageScheduler() { return autoMessageScheduler; }

    private void loadLocateBiomeSettings() {
        LocateBiomeConfig config = new LocateBiomeConfig(this);
        LBEnabled = getConfig().getBoolean("LocateBiome", true) && config.isEnabled();
        LBMoney = config.getMoney();
        LBTimeout = config.getTimeoutMinutes();
    }

    private void updateLocateBiomeCommand() {
        getCommand("locatebiome").setExecutor(new LocateBiomeCommand(this, LBEnabled, LBMoney, LBTimeout, languageManager));
    }

    private void registerCommandAliases() {
        for (Command alias : registeredAliases.values()) {
            getServer().getCommandMap().getKnownCommands().values().removeIf(registered -> registered == alias);
        }
        registeredAliases.clear();

        if (getConfig().getConfigurationSection("command_aliases") == null) {
            return;
        }

        getConfig().getConfigurationSection("command_aliases").getValues(false).forEach((configuredAlias, configuredTarget) -> {
            if (!(configuredTarget instanceof String targetValue)) {
                getLogger().warning("Ignoring command alias '" + configuredAlias + "': target must be a string.");
                return;
            }
            String alias = configuredAlias.toLowerCase(Locale.ROOT).trim();
            String[] targetParts = targetValue.trim().split("\\s+");
            if (targetParts.length == 0 || targetParts[0].isBlank()) {
                getLogger().warning("Ignoring command alias '" + configuredAlias + "': target is empty.");
                return;
            }
            String rootCommand = targetParts[0].toLowerCase(Locale.ROOT);
            if (!alias.matches("[a-z0-9_-]+") || ALIAS_TARGETS.contains(alias) || !ALIAS_TARGETS.contains(rootCommand)) {
                getLogger().warning("Ignoring invalid or conflicting command alias '" + configuredAlias + "'.");
                return;
            }

            Command target = getCommand(rootCommand);
            if (target == null) {
                getLogger().warning("Ignoring command alias '" + alias + "': command '" + rootCommand + "' is not registered.");
                return;
            }
            String[] fixedArgs = java.util.Arrays.copyOfRange(targetParts, 1, targetParts.length);
            Command aliasCommand = new Command(alias) {
                @Override
                public boolean execute(CommandSender sender, String commandLabel, String[] args) {
                    String[] forwarded = new String[fixedArgs.length + args.length];
                    System.arraycopy(fixedArgs, 0, forwarded, 0, fixedArgs.length);
                    System.arraycopy(args, 0, forwarded, fixedArgs.length, args.length);
                    return target.execute(sender, commandLabel, forwarded);
                }

                @Override
                public java.util.List<String> tabComplete(CommandSender sender, String commandLabel, String[] args) {
                    String[] forwarded = new String[fixedArgs.length + args.length];
                    System.arraycopy(fixedArgs, 0, forwarded, 0, fixedArgs.length);
                    System.arraycopy(args, 0, forwarded, fixedArgs.length, args.length);
                    java.util.List<String> completions = target.tabComplete(sender, commandLabel, forwarded);
                    return completions == null ? java.util.List.of() : completions;
                }
            };
            aliasCommand.setDescription("Alias for /" + targetValue);
            aliasCommand.setUsage("/" + alias + (fixedArgs.length == 0 ? "" : " " + String.join(" ", fixedArgs)));
            if (!getServer().getCommandMap().getKnownCommands().containsKey(alias)
                    && getServer().getCommandMap().register("ethriaaddons", aliasCommand)) {
                registeredAliases.put(alias, aliasCommand);
            } else {
                getLogger().warning("Could not register command alias '" + alias + "': name is already in use.");
            }
        });
    }

    private boolean checkRequirements() {
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
            if (plugin.getName().startsWith("PlotSquared")) {
                return true;
            }
        }
        return false;
    }
}
