package ru.greenshield.admin;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Green Shield Admin — полностью русское админ-меню (/admin menu). Разделы: Игроки, Наказания
 * (кик/бан/мут/разбан/размут), Логи (CoreProtect), Быстрые действия, Режим игры, Время, Погода,
 * Телепорты, Информация, Сервер.
 */
public final class GreenShieldAdmin extends JavaPlugin implements Listener, TabCompleter {

  private static final LegacyComponentSerializer LEG =
      LegacyComponentSerializer.builder()
          .character('§')
          .hexColors()
          .useUnusualXRepeatedCharacterHexFormat()
          .build();

  enum Menu {
    MAIN,
    PLAYERS,
    PLAYER,
    PUNISH_LIST,
    PUNISH_PLAYER,
    PARDON,
    LOGS,
    QUICK,
    GAMEMODE,
    TIME,
    WEATHER,
    TELEPORT_TO,
    INFO,
    SERVER
  }

  private enum Prompt {
    UNBAN,
    UNMUTE,
    LOG_PLAYER
  }

  private final Map<UUID, Prompt> prompts = new HashMap<>();
  private final Set<String> muted = new HashSet<>();
  private final Set<UUID> inspecting = new HashSet<>();
  private boolean internalInspectCall;

  public static class Holder implements InventoryHolder {
    final Menu menu;
    final UUID target;
    final List<UUID> list;
    Inventory inv;

    Holder(Menu menu, UUID target, List<UUID> list) {
      this.menu = menu;
      this.target = target;
      this.list = list;
    }

    @Override
    public Inventory getInventory() {
      return inv;
    }
  }

  @Override
  public void onEnable() {
    saveDefaultConfig();
    muted.clear();
    for (String n : getConfig().getStringList("muted")) muted.add(n.toLowerCase(Locale.ROOT));
    getServer().getPluginManager().registerEvents(this, this);
    getCommand("admin").setTabCompleter(this);
    getLogger().info("GreenShieldAdmin включён: /admin menu — русское админ-меню.");
  }

  private void saveMuted() {
    getConfig().set("muted", new ArrayList<>(muted));
    saveConfig();
  }

  // ------------------------------------------------------------------ command

  @Override
  public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
    if (!command.getName().equalsIgnoreCase("admin")) return false;
    if (!sender.hasPermission("gsadmin.admin")) {
      sender.sendMessage(c("§cУ вас нет прав для использования админ-меню."));
      return true;
    }
    String sub = args.length == 0 ? "menu" : args[0].toLowerCase(Locale.ROOT);
    if (sub.equals("help")) {
      sendHelp(sender);
      return true;
    }
    if (sub.equals("menu")) {
      if (!(sender instanceof Player p)) {
        sender.sendMessage(
            c("§cАдмин-меню доступно только игрокам. В консоли используйте /admin help."));
        return true;
      }
      open(p, Menu.MAIN, null);
      return true;
    }
    sender.sendMessage(c("§cНеизвестная команда. Используй §f/admin menu §cили §f/admin help§c."));
    return true;
  }

  @Override
  public List<String> onTabComplete(
      CommandSender sender, Command command, String alias, String[] args) {
    if (args.length == 1) {
      List<String> out = new ArrayList<>();
      String pref = args[0].toLowerCase(Locale.ROOT);
      if ("menu".startsWith(pref)) out.add("menu");
      if ("help".startsWith(pref)) out.add("help");
      return out;
    }
    return new ArrayList<>();
  }

  private void sendHelp(CommandSender sender) {
    sender.sendMessage(c("§a§lАдмин-меню Green Shield"));
    sender.sendMessage(c("§7• §f/admin menu §7— открыть меню со всеми функциями."));
    sender.sendMessage(c("§7• §f/admin help §7— эта справка."));
    sender.sendMessage(c("§7В меню у каждого предмета есть описание — просто наведи курсор."));
    sender.sendMessage(c("§7Наказания (кик, бан, мут, разбан, размут) — в разделе §fНаказания§7."));
    sender.sendMessage(
        c("§7Логи блоков и действий игроков (CoreProtect) — в разделе §fЛоги действий§7."));
  }

  // ------------------------------------------------------------------ items

  private static Component c(String s) {
    return LEG.deserialize(s);
  }

  private ItemStack item(Material mat, String name, String... lore) {
    ItemStack it = new ItemStack(mat);
    ItemMeta meta = it.getItemMeta();
    if (meta != null) {
      meta.displayName(c(name));
      if (lore.length > 0) {
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(c(s));
        meta.lore(l);
      }
      it.setItemMeta(meta);
    }
    return it;
  }

  private ItemStack head(Player owner, String name, List<String> lore) {
    ItemStack it = new ItemStack(Material.PLAYER_HEAD);
    if (it.getItemMeta() instanceof SkullMeta meta) {
      meta.setOwningPlayer(owner);
      meta.displayName(c(name));
      List<Component> l = new ArrayList<>();
      for (String s : lore) l.add(c(s));
      meta.lore(l);
      it.setItemMeta(meta);
    }
    return it;
  }

  private void border(Inventory inv) {
    int size = inv.getSize();
    int rows = size / 9;
    ItemStack glass = item(Material.GRAY_STAINED_GLASS_PANE, " ");
    for (int i = 0; i < size; i++) {
      int row = i / 9;
      int col = i % 9;
      if (row == 0 || row == rows - 1 || col == 0 || col == 8) {
        inv.setItem(i, glass);
      }
    }
  }

  private static String modeName(GameMode m) {
    return switch (m) {
      case SURVIVAL -> "Выживание";
      case CREATIVE -> "Креатив";
      case ADVENTURE -> "Приключение";
      case SPECTATOR -> "Наблюдатель";
    };
  }

  private boolean isMuted(Player p) {
    return muted.contains(p.getName().toLowerCase(Locale.ROOT));
  }

  private static String state(boolean on) {
    return on ? "§aвключено" : "§cвыключено";
  }

  // ------------------------------------------------------------------ open menus

  private void open(Player p, Menu menu, UUID target) {
    List<UUID> list = new ArrayList<>();
    Holder holder = new Holder(menu, target, list);
    Inventory inv;
    switch (menu) {
      case MAIN -> {
        inv = Bukkit.createInventory(holder, 45, c("§8Админ-меню"));
        buildMain(inv);
      }
      case PLAYERS -> {
        inv = Bukkit.createInventory(holder, 54, c("§8Игроки онлайн"));
        buildPlayers(inv, list, "§eНажми, чтобы открыть меню игрока.");
      }
      case PUNISH_LIST -> {
        inv = Bukkit.createInventory(holder, 54, c("§8Наказания — выбери игрока"));
        buildPlayers(inv, list, "§eНажми, чтобы открыть наказания игрока.");
      }
      case TELEPORT_TO -> {
        inv = Bukkit.createInventory(holder, 54, c("§8Телепорт к игроку"));
        buildPlayers(inv, list, "§eНажми, чтобы телепортироваться к игроку.");
      }
      case PLAYER -> {
        Player t = target == null ? null : Bukkit.getPlayer(target);
        if (t == null) {
          p.sendMessage(c("§cИгрок не в сети."));
          return;
        }
        inv = Bukkit.createInventory(holder, 45, c("§8Игрок: " + t.getName()));
        buildPlayer(inv, t);
      }
      case PUNISH_PLAYER -> {
        Player t = target == null ? null : Bukkit.getPlayer(target);
        if (t == null) {
          p.sendMessage(c("§cИгрок не в сети."));
          return;
        }
        inv = Bukkit.createInventory(holder, 45, c("§8Наказания: " + t.getName()));
        buildPunishPlayer(inv, t);
      }
      case PARDON -> {
        inv = Bukkit.createInventory(holder, 27, c("§8Разбан и размут"));
        buildPardon(inv);
      }
      case LOGS -> {
        inv = Bukkit.createInventory(holder, 27, c("§8Логи действий"));
        buildLogs(inv, p);
      }
      case QUICK -> {
        inv = Bukkit.createInventory(holder, 45, c("§8Быстрые действия"));
        buildQuick(inv, p);
      }
      case GAMEMODE -> {
        String title = "§8Режим игры";
        if (target != null) {
          Player t = Bukkit.getPlayer(target);
          if (t == null) {
            p.sendMessage(c("§cИгрок не в сети."));
            return;
          }
          title = "§8Режим: " + t.getName();
        }
        inv = Bukkit.createInventory(holder, 27, c(title));
        buildGamemode(inv);
      }
      case TIME -> {
        inv = Bukkit.createInventory(holder, 27, c("§8Время суток"));
        buildTime(inv);
      }
      case WEATHER -> {
        inv = Bukkit.createInventory(holder, 27, c("§8Погода"));
        buildWeather(inv);
      }
      case INFO -> {
        inv = Bukkit.createInventory(holder, 27, c("§8Информация о сервере"));
        buildInfo(inv, p);
      }
      case SERVER -> {
        inv = Bukkit.createInventory(holder, 27, c("§8Управление сервером"));
        buildServer(inv, p);
      }
      default -> {
        return;
      }
    }
    holder.inv = inv;
    p.openInventory(inv);
  }

  private void buildMain(Inventory inv) {
    border(inv);
    inv.setItem(
        10,
        item(
            Material.PLAYER_HEAD,
            "§a§lИгроки",
            "§7Список всех игроков на сервере.",
            "§7Нажми на игрока, чтобы открыть его меню:",
            "§7телепорт, лечение, режим игры."));
    inv.setItem(
        12,
        item(
            Material.IRON_SWORD,
            "§c§lНаказания",
            "§7Выбери игрока и накажи его:",
            "§7кик, бан или мут."));
    inv.setItem(
        14,
        item(
            Material.NAME_TAG,
            "§a§lРазбан и размут",
            "§7Снятие наказаний: разбан и размут",
            "§7по нику игрока (даже если он не в сети)."));
    inv.setItem(
        16,
        item(
            Material.SPYGLASS,
            "§a§lЛоги действий",
            "§7Кто ломал, ставил блоки и открывал сундуки",
            "§7(через CoreProtect): осмотр блока и история игрока."));
    inv.setItem(
        20,
        item(
            Material.GOLDEN_APPLE,
            "§a§lБыстрые действия",
            "§7Лечение, еда, полёт, бессмертие,",
            "§7невидимость, скорость и снятие эффектов."));
    inv.setItem(
        22,
        item(
            Material.GRASS_BLOCK,
            "§a§lРежим игры",
            "§7Выживание, креатив, приключение",
            "§7или наблюдатель для себя."));
    inv.setItem(24, item(Material.ENDER_PEARL, "§a§lТелепорты", "§7Телепорт к выбранному игроку."));
    inv.setItem(
        28,
        item(
            Material.CLOCK,
            "§a§lВремя суток",
            "§7День, полдень, ночь или полночь",
            "§7во всех мирах."));
    inv.setItem(
        30, item(Material.SUNFLOWER, "§a§lПогода", "§7Ясно, дождь или гроза во всех мирах."));
    inv.setItem(
        32, item(Material.BOOK, "§a§lИнформация о сервере", "§7Онлайн, TPS, память, ядро и мир."));
    inv.setItem(
        34,
        item(
            Material.REDSTONE,
            "§a§lУправление сервером",
            "§7Белый список, сохранение мира,",
            "§7список плагинов."));
    inv.setItem(
        39, item(Material.KNOWLEDGE_BOOK, "§a§lПомощь", "§7Краткая справка по командам и меню."));
    inv.setItem(41, item(Material.BARRIER, "§c§lЗакрыть", "§7Закрыть админ-меню."));
  }

  private void buildPlayers(Inventory inv, List<UUID> list, String actionLore) {
    border(inv);
    for (Player pl : Bukkit.getOnlinePlayers()) {
      if (list.size() >= 45) break;
      int slot = list.size();
      list.add(pl.getUniqueId());
      inv.setItem(
          slot,
          head(
              pl,
              "§a" + pl.getName(),
              List.of(
                  "§7Здоровье: §f" + (int) Math.ceil(pl.getHealth()) + " §7из §f20",
                  "§7Режим: §f" + modeName(pl.getGameMode()),
                  "§7Пинг: §f" + pl.getPing() + " мс",
                  "§7Чат: " + (isMuted(pl) ? "§cзамучен" : "§aможет писать"),
                  actionLore)));
    }
    inv.setItem(45, item(Material.ARROW, "§e§lНазад", "§7Вернуться назад."));
    inv.setItem(53, item(Material.BARRIER, "§c§lЗакрыть", "§7Закрыть меню."));
  }

  private void buildPlayer(Inventory inv, Player t) {
    border(inv);
    inv.setItem(
        10,
        item(
            Material.ENDER_PEARL,
            "§a§lТелепорт к игроку",
            "§7Ты переместишься к игроку §f" + t.getName() + "§7."));
    inv.setItem(
        12,
        item(
            Material.LEAD,
            "§a§lПритянуть игрока к себе",
            "§7Игрок §f" + t.getName() + " §7переместится к тебе."));
    inv.setItem(
        14,
        item(
            Material.GOLDEN_APPLE, "§a§lВылечить", "§7Восстановить здоровье игрока до максимума."));
    inv.setItem(
        16,
        item(Material.COOKED_BEEF, "§a§lНакормить", "§7Восстановить сытость и насыщение игрока."));
    inv.setItem(
        20,
        item(
            Material.GRASS_BLOCK,
            "§a§lРежим игры",
            "§7Открыть выбор режима игры",
            "§7для игрока §f" + t.getName() + "§7."));
    inv.setItem(
        24,
        item(
            Material.IRON_SWORD,
            "§c§lНаказания",
            "§7Открыть раздел наказаний для игрока:",
            "§7кик, бан и мут."));
    inv.setItem(39, item(Material.ARROW, "§e§lНазад", "§7К списку игроков."));
    inv.setItem(41, item(Material.BARRIER, "§c§lЗакрыть", "§7Закрыть меню."));
  }

  private void buildPardon(Inventory inv) {
    border(inv);
    inv.setItem(
        10,
        item(
            Material.NAME_TAG,
            "§a§lРазбан игрока",
            "§7Нажми и напиши в чат ник игрока,",
            "§7которого нужно разбанить.",
            "§7Работает и для игроков не в сети."));
    inv.setItem(
        12,
        item(
            Material.BELL,
            "§a§lРазмут игрока",
            "§7Нажми и напиши в чат ник игрока,",
            "§7с которого нужно снять мут.",
            "§7Работает и для игроков не в сети."));
    inv.setItem(18, item(Material.ARROW, "§e§lНазад", "§7Вернуться в главное меню."));
    inv.setItem(26, item(Material.BARRIER, "§c§lЗакрыть", "§7Закрыть меню."));
  }

  private void buildPunishPlayer(Inventory inv, Player t) {
    border(inv);
    boolean isMuted = isMuted(t);
    inv.setItem(
        10,
        item(
            Material.IRON_DOOR,
            "§c§lКикнуть",
            "§7Кикнуть игрока с сервера.",
            "§7Причина: §fНарушение правил сервера"));
    inv.setItem(
        12,
        item(
            Material.IRON_BARS,
            "§4§lЗабанить",
            "§7Забанить игрока навсегда.",
            "§7Причина: §fНарушение правил сервера"));
    if (isMuted) {
      inv.setItem(
          14,
          item(
              Material.BELL,
              "§a§lРазмутить",
              "§7Сейчас: §cзамучен",
              "§7Нажми, чтобы разрешить игроку писать в чат."));
    } else {
      inv.setItem(
          14,
          item(
              Material.BELL,
              "§c§lЗамутить",
              "§7Сейчас: §aможет писать в чат",
              "§7Нажми, чтобы запретить игроку писать в чат."));
    }
    inv.setItem(39, item(Material.ARROW, "§e§lНазад", "§7К списку игроков."));
    inv.setItem(41, item(Material.BARRIER, "§c§lЗакрыть", "§7Закрыть меню."));
  }

  private void buildLogs(Inventory inv, Player p) {
    border(inv);
    boolean on = inspecting.contains(p.getUniqueId());
    if (on) {
      inv.setItem(
          10,
          item(
              Material.SPYGLASS,
              "§e§lОсмотр блока: ВКЛЮЧЁН",
              "§7Режим проверки CoreProtect сейчас активен.",
              "§7Кликни по любому блоку в мире — увидишь,",
              "§7кто его ставил, ломал или открывал.",
              "§eНажми, чтобы выключить режим осмотра."));
    } else {
      inv.setItem(
          10,
          item(
              Material.SPYGLASS,
              "§a§lОсмотр блока",
              "§7Сейчас: §cвыключен",
              "§7Нажми, чтобы включить режим проверки CoreProtect.",
              "§7Потом кликни по блоку в мире — увидишь,",
              "§7кто его ставил, ломал или открывал."));
    }
    inv.setItem(
        12,
        item(
            Material.BOOK,
            "§a§lИстория игрока",
            "§7Нажми и введи ник игрока в чат.",
            "§7Покажу последние действия игрока за час",
            "§7(ломал, ставил, открывал сундуки)."));
    inv.setItem(
        14,
        item(
            Material.COMPASS,
            "§a§lИзменения рядом",
            "§7Показать последние изменения блоков",
            "§7в радиусе 10 блоков от тебя за 30 минут."));
    inv.setItem(
        16,
        item(
            Material.PAPER,
            "§a§lЧто видно в логах",
            "§7CoreProtect пишет: кто ломал и ставил блоки,",
            "§7кто открывал сундуки и двери, кто брал предметы.",
            "§7Убийства игроков в лог не попадают."));
    inv.setItem(18, item(Material.ARROW, "§e§lНазад", "§7Вернуться в главное меню."));
    inv.setItem(26, item(Material.BARRIER, "§c§lЗакрыть", "§7Закрыть меню."));
  }

  private void buildQuick(Inventory inv, Player p) {
    border(inv);
    inv.setItem(
        10,
        item(
            Material.GOLDEN_APPLE,
            "§a§lВылечить себя",
            "§7Восстановить своё здоровье до максимума."));
    inv.setItem(
        12,
        item(Material.COOKED_BEEF, "§a§lНакормить себя", "§7Восстановить сытость и насыщение."));
    inv.setItem(
        14,
        item(
            Material.FEATHER,
            "§a§lПолёт",
            "§7Сейчас: " + state(p.getAllowFlight()),
            "§7Нажми, чтобы включить или выключить полёт."));
    inv.setItem(
        16,
        item(
            Material.TOTEM_OF_UNDYING,
            "§a§lБессмертие",
            "§7Сейчас: " + state(p.isInvulnerable()),
            "§7Нажми, чтобы включить или выключить бессмертие."));
    inv.setItem(
        20,
        item(
            Material.ENDER_EYE,
            "§a§lНевидимость",
            "§7Сейчас: " + state(p.isInvisible()),
            "§7Нажми, чтобы стать невидимым или видимым."));
    inv.setItem(
        22,
        item(
            Material.SUGAR,
            "§a§lСкорость",
            "§7Сейчас: " + (p.getWalkSpeed() > 0.3f ? "§aбыстрая" : "§fобычная"),
            "§7Нажми, чтобы ускориться или вернуть обычную скорость."));
    inv.setItem(
        24,
        item(Material.MILK_BUCKET, "§a§lСнять эффекты", "§7Убрать все зелья и эффекты с себя."));
    inv.setItem(39, item(Material.ARROW, "§e§lНазад", "§7Вернуться в главное меню."));
    inv.setItem(41, item(Material.BARRIER, "§c§lЗакрыть", "§7Закрыть меню."));
  }

  private void buildGamemode(Inventory inv) {
    border(inv);
    inv.setItem(
        10, item(Material.GRASS_BLOCK, "§a§lВыживание", "§7Установить обычный режим выживания."));
    inv.setItem(
        12,
        item(
            Material.DIAMOND_BLOCK,
            "§a§lКреатив",
            "§7Установить режим креатива — полёт и безлимитные блоки."));
    inv.setItem(
        14,
        item(
            Material.COMPASS,
            "§a§lПриключение",
            "§7Установить режим приключения — блоки нельзя ломать."));
    inv.setItem(
        16,
        item(
            Material.ENDER_EYE,
            "§a§lНаблюдатель",
            "§7Установить режим наблюдателя — полёт сквозь блоки."));
    inv.setItem(18, item(Material.ARROW, "§e§lНазад", "§7Вернуться назад."));
    inv.setItem(26, item(Material.BARRIER, "§c§lЗакрыть", "§7Закрыть меню."));
  }

  private void buildTime(Inventory inv) {
    border(inv);
    inv.setItem(10, item(Material.SUNFLOWER, "§a§lДень", "§7Установить утро (1000 тиков)."));
    inv.setItem(12, item(Material.CLOCK, "§a§lПолдень", "§7Установить полдень (6000 тиков)."));
    inv.setItem(14, item(Material.COAL, "§a§lНочь", "§7Установить ночь (13000 тиков)."));
    inv.setItem(
        16, item(Material.BLACK_WOOL, "§a§lПолночь", "§7Установить полночь (18000 тиков)."));
    inv.setItem(18, item(Material.ARROW, "§e§lНазад", "§7Вернуться в главное меню."));
    inv.setItem(26, item(Material.BARRIER, "§c§lЗакрыть", "§7Закрыть меню."));
  }

  private void buildWeather(Inventory inv) {
    border(inv);
    inv.setItem(10, item(Material.SUNFLOWER, "§a§lЯсно", "§7Включить ясную погоду."));
    inv.setItem(12, item(Material.WATER_BUCKET, "§a§lДождь", "§7Включить дождь."));
    inv.setItem(14, item(Material.LIGHTNING_ROD, "§a§lГроза", "§7Включить грозу с молниями."));
    inv.setItem(18, item(Material.ARROW, "§e§lНазад", "§7Вернуться в главное меню."));
    inv.setItem(26, item(Material.BARRIER, "§c§lЗакрыть", "§7Закрыть меню."));
  }

  private void buildInfo(Inventory inv, Player p) {
    border(inv);
    int online = Bukkit.getOnlinePlayers().size();
    int max = Bukkit.getMaxPlayers();
    double[] tpsArr = Bukkit.getTPS();
    double tps = tpsArr.length > 0 ? Math.min(20.0, tpsArr[0]) : 20.0;
    Runtime rt = Runtime.getRuntime();
    long used = (rt.totalMemory() - rt.freeMemory()) / 1048576L;
    long maxMem = rt.maxMemory() / 1048576L;
    inv.setItem(
        10,
        item(
            Material.PLAYER_HEAD,
            "§a§lОнлайн",
            "§7Игроков на сервере: §f" + online + " §7из §f" + max));
    inv.setItem(
        12,
        item(
            Material.CLOCK,
            "§a§lTPS",
            "§7Текущий TPS: §f" + String.format(Locale.US, "%.1f", tps) + " §7(норма — 20.0)"));
    inv.setItem(
        14,
        item(
            Material.EMERALD,
            "§a§lПамять",
            "§7Используется: §f" + used + " МБ §7из §f" + maxMem + " МБ"));
    inv.setItem(
        16,
        item(
            Material.NAME_TAG,
            "§a§lСервер",
            "§7Ядро: §f" + Bukkit.getVersion(),
            "§7Мир: §f" + p.getWorld().getName()));
    inv.setItem(18, item(Material.ARROW, "§e§lНазад", "§7Вернуться в главное меню."));
    inv.setItem(26, item(Material.BARRIER, "§c§lЗакрыть", "§7Закрыть меню."));
  }

  private void buildServer(Inventory inv, Player p) {
    border(inv);
    boolean wl = Bukkit.hasWhitelist();
    inv.setItem(
        10,
        item(
            Material.WHITE_WOOL,
            "§a§lБелый список",
            "§7Сейчас: " + state(wl),
            "§7Нажми, чтобы переключить.",
            "§7При включённом списке зайти могут только",
            "§7игроки из белого списка."));
    inv.setItem(
        12,
        item(
            Material.EMERALD_BLOCK,
            "§a§lСохранить мир",
            "§7Сохранить все миры и данные игроков на диск."));
    int n = Bukkit.getPluginManager().getPlugins().length;
    inv.setItem(
        14,
        item(
            Material.COMMAND_BLOCK,
            "§a§lПлагины сервера",
            "§7Загружено плагинов: §f" + n,
            "§7Список: в консоли или /plugins"));
    inv.setItem(18, item(Material.ARROW, "§e§lНазад", "§7Вернуться в главное меню."));
    inv.setItem(26, item(Material.BARRIER, "§c§lЗакрыть", "§7Закрыть меню."));
  }

  // ------------------------------------------------------------------ click handling

  @EventHandler
  public void onDrag(InventoryDragEvent e) {
    if (e.getView().getTopInventory().getHolder() instanceof Holder) {
      e.setCancelled(true);
    }
  }

  @EventHandler
  public void onClick(InventoryClickEvent e) {
    if (!(e.getView().getTopInventory().getHolder() instanceof Holder holder)) return;
    e.setCancelled(true);
    if (!(e.getWhoClicked() instanceof Player p)) return;
    if (e.getClickedInventory() == null) return;
    if (!e.getClickedInventory().equals(e.getView().getTopInventory())) return;
    int slot = e.getRawSlot();
    if (slot < 0 || slot >= e.getView().getTopInventory().getSize()) return;
    handle(p, holder, slot);
  }

  private void handle(Player p, Holder h, int slot) {
    switch (h.menu) {
      case MAIN -> handleMain(p, slot);
      case PLAYERS, PUNISH_LIST, TELEPORT_TO -> handlePlayerList(p, h, slot);
      case PLAYER -> handlePlayerMenu(p, h, slot);
      case PUNISH_PLAYER -> handlePunishPlayer(p, h, slot);
      case PARDON -> handlePardon(p, slot);
      case LOGS -> handleLogs(p, slot);
      case QUICK -> handleQuick(p, slot);
      case GAMEMODE -> handleGamemode(p, h, slot);
      case TIME -> handleTime(p, slot);
      case WEATHER -> handleWeather(p, slot);
      case INFO -> {
        if (slot == 18) open(p, Menu.MAIN, null);
        else if (slot == 26) p.closeInventory();
      }
      case SERVER -> handleServer(p, slot);
    }
  }

  private void handleMain(Player p, int slot) {
    switch (slot) {
      case 10 -> open(p, Menu.PLAYERS, null);
      case 12 -> open(p, Menu.PUNISH_LIST, null);
      case 14 -> open(p, Menu.PARDON, null);
      case 16 -> open(p, Menu.LOGS, null);
      case 20 -> open(p, Menu.QUICK, null);
      case 22 -> open(p, Menu.GAMEMODE, null);
      case 24 -> open(p, Menu.TELEPORT_TO, null);
      case 28 -> open(p, Menu.TIME, null);
      case 30 -> open(p, Menu.WEATHER, null);
      case 32 -> open(p, Menu.INFO, null);
      case 34 -> open(p, Menu.SERVER, null);
      case 39 -> {
        p.closeInventory();
        sendHelp(p);
      }
      case 41 -> p.closeInventory();
    }
  }

  private void handlePlayerList(Player p, Holder h, int slot) {
    if (slot == 45) {
      open(p, Menu.MAIN, null);
      return;
    }
    if (slot == 53) {
      p.closeInventory();
      return;
    }
    if (slot < 0 || slot >= h.list.size()) return;
    UUID id = h.list.get(slot);
    if (h.menu == Menu.TELEPORT_TO) {
      Player t = Bukkit.getPlayer(id);
      if (t == null) {
        p.sendMessage(c("§cИгрок уже не в сети."));
        return;
      }
      p.closeInventory();
      p.teleport(t);
      p.sendMessage(c("§aТы телепортировался к игроку §f" + t.getName() + "§a."));
    } else if (h.menu == Menu.PUNISH_LIST) {
      open(p, Menu.PUNISH_PLAYER, id);
    } else {
      open(p, Menu.PLAYER, id);
    }
  }

  private void handlePlayerMenu(Player p, Holder h, int slot) {
    Player t = h.target == null ? null : Bukkit.getPlayer(h.target);
    if (slot == 39) {
      open(p, Menu.PLAYERS, null);
      return;
    }
    if (slot == 41) {
      p.closeInventory();
      return;
    }
    if (t == null) {
      p.sendMessage(c("§cИгрок уже не в сети."));
      p.closeInventory();
      return;
    }
    switch (slot) {
      case 10 -> {
        p.closeInventory();
        p.teleport(t);
        p.sendMessage(c("§aТы телепортировался к игроку §f" + t.getName() + "§a."));
      }
      case 12 -> {
        p.closeInventory();
        t.teleport(p);
        t.sendMessage(c("§eАдминистратор §f" + p.getName() + " §eпритянул тебя к себе."));
        p.sendMessage(c("§aИгрок §f" + t.getName() + " §aпритянут к тебе."));
      }
      case 14 -> {
        heal(t);
        p.sendMessage(c("§aИгрок §f" + t.getName() + " §aвылечен."));
      }
      case 16 -> {
        feed(t);
        p.sendMessage(c("§aИгрок §f" + t.getName() + " §aнакормлен."));
      }
      case 20 -> open(p, Menu.GAMEMODE, t.getUniqueId());
      case 24 -> open(p, Menu.PUNISH_PLAYER, t.getUniqueId());
    }
  }

  private void handlePardon(Player p, int slot) {
    switch (slot) {
      case 10 ->
          askPrompt(
              p, Prompt.UNBAN, "§eНапиши в чат ник игрока для разбана. §7Для отмены — «отмена».");
      case 12 ->
          askPrompt(
              p, Prompt.UNMUTE, "§eНапиши в чат ник игрока для размута. §7Для отмены — «отмена».");
      case 18 -> open(p, Menu.MAIN, null);
      case 26 -> p.closeInventory();
    }
  }

  private void handlePunishPlayer(Player p, Holder h, int slot) {
    if (slot == 39) {
      open(p, Menu.PUNISH_LIST, null);
      return;
    }
    if (slot == 41) {
      p.closeInventory();
      return;
    }
    Player t = h.target == null ? null : Bukkit.getPlayer(h.target);
    if (t == null) {
      p.sendMessage(c("§cИгрок уже не в сети."));
      p.closeInventory();
      return;
    }
    switch (slot) {
      case 10 -> {
        t.kick(c("§cВы кикнуты администратором.\n§7Причина: §fНарушение правил сервера"));
        p.closeInventory();
        p.sendMessage(c("§aИгрок §f" + t.getName() + " §aкикнут."));
      }
      case 12 -> {
        ban(t, p);
        p.closeInventory();
        p.sendMessage(c("§aИгрок §f" + t.getName() + " §aзабанен навсегда."));
      }
      case 14 -> {
        String key = t.getName().toLowerCase(Locale.ROOT);
        if (muted.contains(key)) {
          muted.remove(key);
          saveMuted();
          t.sendMessage(c("§aАдминистратор снял с тебя мут. Теперь ты можешь писать в чат."));
          p.sendMessage(c("§aИгрок §f" + t.getName() + " §aразмучен."));
        } else {
          muted.add(key);
          saveMuted();
          t.sendMessage(c("§cАдминистратор запретил тебе писать в чат (мут)."));
          p.sendMessage(c("§aИгрок §f" + t.getName() + " §aзамучен."));
        }
        open(p, Menu.PUNISH_PLAYER, t.getUniqueId());
      }
    }
  }

  private void handleLogs(Player p, int slot) {
    switch (slot) {
      case 10 -> {
        UUID id = p.getUniqueId();
        boolean wasOn = inspecting.contains(id);
        boolean ok;
        internalInspectCall = true;
        try {
          ok = p.performCommand("co inspect");
        } finally {
          internalInspectCall = false;
        }
        if (!ok) {
          p.sendMessage(c("§cПлагин CoreProtect не найден на сервере."));
          return;
        }
        if (wasOn) {
          inspecting.remove(id);
          p.sendMessage(c("§cРежим осмотра блоков выключен."));
        } else {
          inspecting.add(id);
          p.sendMessage(
              c(
                  "§aРежим осмотра блоков включён. §7Закрой меню и кликни по блоку в мире —"
                      + " увидишь, кто его ставил, ломал или открывал. Чтобы выключить, снова нажми"
                      + " на этот предмет в меню."));
        }
        open(p, Menu.LOGS, null);
      }
      case 12 ->
          askPrompt(
              p,
              Prompt.LOG_PLAYER,
              "§eНапиши в чат ник игрока для проверки логов. §7Для отмены — «отмена».");
      case 14 -> {
        p.closeInventory();
        if (!p.performCommand("co lookup r:10 t:30m")) {
          p.sendMessage(c("§cПлагин CoreProtect не найден на сервере."));
        }
      }
      case 18 -> open(p, Menu.MAIN, null);
      case 26 -> p.closeInventory();
    }
  }

  private void handleQuick(Player p, int slot) {
    switch (slot) {
      case 10 -> {
        heal(p);
        p.sendMessage(c("§aЗдоровье восстановлено."));
        open(p, Menu.QUICK, null);
      }
      case 12 -> {
        feed(p);
        p.sendMessage(c("§aСытость восстановлена."));
        open(p, Menu.QUICK, null);
      }
      case 14 -> {
        boolean v = !p.getAllowFlight();
        p.setAllowFlight(v);
        if (!v) p.setFlying(false);
        p.sendMessage(c(v ? "§aПолёт включён." : "§cПолёт выключен."));
        open(p, Menu.QUICK, null);
      }
      case 16 -> {
        boolean v = !p.isInvulnerable();
        p.setInvulnerable(v);
        p.sendMessage(c(v ? "§aБессмертие включено." : "§cБессмертие выключено."));
        open(p, Menu.QUICK, null);
      }
      case 20 -> {
        boolean v = !p.isInvisible();
        p.setInvisible(v);
        p.sendMessage(c(v ? "§aНевидимость включена." : "§cНевидимость выключена."));
        open(p, Menu.QUICK, null);
      }
      case 22 -> {
        boolean fast = p.getWalkSpeed() > 0.3f;
        p.setWalkSpeed(fast ? 0.2f : 0.4f);
        p.setFlySpeed(fast ? 0.1f : 0.2f);
        p.sendMessage(c(fast ? "§eСкорость обычная." : "§aСкорость увеличена."));
        open(p, Menu.QUICK, null);
      }
      case 24 -> {
        for (var eff : new ArrayList<>(p.getActivePotionEffects())) {
          p.removePotionEffect(eff.getType());
        }
        p.sendMessage(c("§aВсе эффекты сняты."));
        open(p, Menu.QUICK, null);
      }
      case 39 -> open(p, Menu.MAIN, null);
      case 41 -> p.closeInventory();
    }
  }

  private void handleGamemode(Player p, Holder h, int slot) {
    if (slot == 18) {
      if (h.target == null) open(p, Menu.MAIN, null);
      else open(p, Menu.PLAYER, h.target);
      return;
    }
    if (slot == 26) {
      p.closeInventory();
      return;
    }
    Player t = h.target == null ? p : Bukkit.getPlayer(h.target);
    if (t == null) {
      p.sendMessage(c("§cИгрок уже не в сети."));
      return;
    }
    GameMode gm =
        switch (slot) {
          case 10 -> GameMode.SURVIVAL;
          case 12 -> GameMode.CREATIVE;
          case 14 -> GameMode.ADVENTURE;
          case 16 -> GameMode.SPECTATOR;
          default -> null;
        };
    if (gm == null) return;
    t.setGameMode(gm);
    p.sendMessage(
        c(
            "§aРежим игры §f"
                + modeName(gm)
                + " §aустановлен"
                + (t == p ? "" : " для игрока §f" + t.getName())));
    p.closeInventory();
  }

  private void handleTime(Player p, int slot) {
    if (slot == 18) {
      open(p, Menu.MAIN, null);
      return;
    }
    if (slot == 26) {
      p.closeInventory();
      return;
    }
    long time =
        switch (slot) {
          case 10 -> 1000L;
          case 12 -> 6000L;
          case 14 -> 13000L;
          case 16 -> 18000L;
          default -> -1L;
        };
    if (time < 0) return;
    for (var w : Bukkit.getWorlds()) w.setTime(time);
    p.sendMessage(c("§aВремя суток установлено во всех мирах."));
    p.closeInventory();
  }

  private void handleWeather(Player p, int slot) {
    if (slot == 18) {
      open(p, Menu.MAIN, null);
      return;
    }
    if (slot == 26) {
      p.closeInventory();
      return;
    }
    if (slot != 10 && slot != 12 && slot != 14) return;
    for (var w : Bukkit.getWorlds()) {
      switch (slot) {
        case 10 -> {
          w.setStorm(false);
          w.setThundering(false);
        }
        case 12 -> {
          w.setStorm(true);
          w.setThundering(false);
        }
        case 14 -> {
          w.setStorm(true);
          w.setThundering(true);
        }
      }
    }
    p.sendMessage(c("§aПогода изменена во всех мирах."));
    p.closeInventory();
  }

  private void handleServer(Player p, int slot) {
    switch (slot) {
      case 10 -> {
        boolean nw = !Bukkit.hasWhitelist();
        Bukkit.setWhitelist(nw);
        p.sendMessage(c(nw ? "§aБелый список включён." : "§cБелый список выключен."));
        open(p, Menu.SERVER, null);
      }
      case 12 -> {
        Bukkit.savePlayers();
        for (var w : Bukkit.getWorlds()) w.save();
        p.sendMessage(c("§aМир и данные игроков сохранены."));
        open(p, Menu.SERVER, null);
      }
      case 18 -> open(p, Menu.MAIN, null);
      case 26 -> p.closeInventory();
    }
  }

  // ------------------------------------------------------------------ actions

  private static void heal(Player t) {
    t.setHealth(min(20.0, t.getMaxHealth()));
    t.setFireTicks(0);
  }

  private static void feed(Player t) {
    t.setFoodLevel(20);
    t.setSaturation(20f);
    t.setExhaustion(0f);
  }

  private static double min(double a, double b) {
    return a < b ? a : b;
  }

  private void ban(Player t, Player by) {
    BanList ban = Bukkit.getBanList(BanList.Type.NAME);
    ban.addBan(t.getName(), "Нарушение правил сервера", (java.util.Date) null, by.getName());
    t.kick(c("§4Вы забанены администратором.\n§7Причина: §fНарушение правил сервера"));
  }

  private void askPrompt(Player p, Prompt pr, String msg) {
    prompts.put(p.getUniqueId(), pr);
    p.closeInventory();
    p.sendMessage(c(msg));
  }

  @EventHandler(priority = EventPriority.LOWEST)
  public void onChat(AsyncChatEvent e) {
    Player p = e.getPlayer();
    Prompt pr = prompts.get(p.getUniqueId());
    if (pr != null) {
      e.setCancelled(true);
      String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
      prompts.remove(p.getUniqueId());
      Bukkit.getScheduler().runTask(this, () -> handlePrompt(p, pr, text));
      return;
    }
    if (isMuted(p)) {
      e.setCancelled(true);
      p.sendMessage(c("§cТы замучен и не можешь писать в чат."));
    }
  }

  private void handlePrompt(Player p, Prompt pr, String text) {
    if (text.isEmpty() || text.equalsIgnoreCase("отмена")) {
      p.sendMessage(c("§eДействие отменено."));
      return;
    }
    if (pr == Prompt.UNBAN) {
      BanList ban = Bukkit.getBanList(BanList.Type.NAME);
      if (!ban.isBanned(text)) {
        p.sendMessage(c("§cИгрок §f" + text + " §cне забанен."));
        return;
      }
      ban.pardon(text);
      p.sendMessage(c("§aИгрок §f" + text + " §aразбанен."));
    } else if (pr == Prompt.UNMUTE) {
      String key = text.toLowerCase(Locale.ROOT);
      if (!muted.remove(key)) {
        p.sendMessage(c("§cИгрок §f" + text + " §cне замучен."));
        return;
      }
      saveMuted();
      Player t = Bukkit.getPlayerExact(text);
      if (t != null)
        t.sendMessage(c("§aАдминистратор снял с тебя мут. Теперь ты можешь писать в чат."));
      p.sendMessage(c("§aИгрок §f" + text + " §aразмучен."));
    } else if (pr == Prompt.LOG_PLAYER) {
      String nick = text.split("\\s+")[0];
      if (!nick.matches("[A-Za-z0-9_]{2,16}")) {
        p.sendMessage(
            c("§cНеверный ник. Ник состоит из латинских букв, цифр и _ (2–16 символов)."));
        return;
      }
      if (!p.performCommand("co lookup u:" + nick + " t:1h")) {
        p.sendMessage(c("§cПлагин CoreProtect не найден на сервере."));
      }
    }
  }

  @EventHandler
  public void onCommand(PlayerCommandPreprocessEvent e) {
    if (internalInspectCall) return;
    String msg = e.getMessage().toLowerCase(Locale.ROOT).trim();
    if (msg.equals("/co inspect")
        || msg.equals("/co i")
        || msg.equals("/coreprotect inspect")
        || msg.equals("/coreprotect i")) {
      UUID id = e.getPlayer().getUniqueId();
      if (!inspecting.remove(id)) inspecting.add(id);
    }
  }

  @EventHandler
  public void onQuit(PlayerQuitEvent e) {
    prompts.remove(e.getPlayer().getUniqueId());
    inspecting.remove(e.getPlayer().getUniqueId());
  }
}
