package ru.greshariki.music;

import com.xxmicloxx.NoteBlockAPI.event.SongEndEvent;
import com.xxmicloxx.NoteBlockAPI.model.Song;
import com.xxmicloxx.NoteBlockAPI.songplayer.RadioSongPlayer;
import com.xxmicloxx.NoteBlockAPI.utils.NBSDecoder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class GresharikiMusic extends JavaPlugin implements Listener {

    private final List<String> songNames = new ArrayList<>();
    private RadioSongPlayer current;      // что играет сейчас (глобально, для всех)
    private String currentName = null;
    private int volume = 100;             // громкость 0-100
    private float speed = 1.0f;           // скорость 0.25-2.0
    private final Map<UUID, Integer> page = new HashMap<>();

    @Override
    public void onEnable() {
        File dir = new File(getDataFolder(), "songs");
        if (!dir.exists()) dir.mkdirs();
        loadSongs();
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("GresharikiMusic запущен, треков найдено: " + songNames.size());
    }

    private void loadSongs() {
        songNames.clear();
        File dir = new File(getDataFolder(), "songs");
        File[] files = dir.listFiles((d, name) -> name.toLowerCase().endsWith(".nbs"));
        if (files == null) return;
        for (File f : files) {
            songNames.add(f.getName().replaceAll("(?i)\\.nbs$", ""));
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) return true;

        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            loadSongs();
            p.sendMessage("§6[GresharikiMusic] §fПерезагружено треков: §e" + songNames.size());
            return true;
        }
        openGUI(p);
        return true;
    }

    // ---------- GUI ----------

    private void openGUI(Player p) {
        int curPage = page.getOrDefault(p.getUniqueId(), 0);
        Inventory inv = Bukkit.createInventory(null, 54,
                "§8GresharikiMusic §7— стр. " + (curPage + 1));

        // Треки: слоты 0-44
        int start = curPage * 45;
        for (int i = 0; i < 45 && start + i < songNames.size(); i++) {
            inv.setItem(i, item(Material.NOTE_BLOCK,
                    "§6" + songNames.get(start + i),
                    "§7Клик — включить всем"));
        }

        // Панель управления: слоты 45-53
        inv.setItem(45, item(Material.REDSTONE_BLOCK, "§c■ Стоп"));
        inv.setItem(46, item(isPlaying() ? Material.EMERALD_BLOCK : Material.GRAY_DYE,
                isPlaying() ? "§a|| Пауза" : "§f▶ Продолжить"));
        inv.setItem(47, item(Material.ARROW, "§fГромкость −10% §8(" + volume + "%)"));
        inv.setItem(48, item(Material.ARROW, "§fГромкость +10% §8(" + volume + "%)"));
        inv.setItem(49, item(Material.SUGAR, "§fСкорость −0.25 §8(" + speed + "x)"));
        inv.setItem(50, item(Material.GUNPOWDER, "§fСкорость +0.25 §8(" + speed + "x)"));
        inv.setItem(51, item(Material.SPECTRAL_ARROW, "§e← Назад"));
        inv.setItem(52, item(Material.TIPPED_ARROW, "§eВперёд →"));
        inv.setItem(53, item(Material.JUKEBOX,
                "§6Сейчас играет: " + (currentName == null ? "§7ничего" : "§e" + currentName)));

        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.4f);
    }

    private ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        if (lore.length > 0) meta.setLore(Arrays.asList(lore));
        it.setItemMeta(meta);
        return it;
    }

    private boolean isPlaying() {
        return current != null && current.isPlaying();
    }

    // ---------- Кнопки ----------

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTitle().startsWith("§8GresharikiMusic"))) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;

        int slot = e.getSlot();
        Player player = (Player) e.getWhoClicked();

        switch (slot) {
            case 45 -> stop();
            case 46 -> togglePause();
            case 47 -> setVolume(volume - 10);
            case 48 -> setVolume(volume + 10);
            case 49 -> setSpeed(speed - 0.25f);
            case 50 -> setSpeed(speed + 0.25f);
            case 51 -> flipPage(player, -1);
            case 52 -> flipPage(player, +1);
            default -> {
                int curPage = page.getOrDefault(player.getUniqueId(), 0);
                int index = curPage * 45 + slot;
                if (slot < 45 && index < songNames.size()) {
                    play(player, songNames.get(index));
                }
            }
        }
        // перерисовать меню через тик, чтобы индикаторы обновились
        Bukkit.getScheduler().runTask(this, () -> openGUI(player));
    }

    private void flipPage(Player p, int dir) {
        int curPage = page.getOrDefault(p.getUniqueId(), 0);
        int maxPage = Math.max(0, (songNames.size() - 1) / 45);
        int next = Math.min(Math.max(curPage + dir, 0), maxPage);
        page.put(p.getUniqueId(), next);
    }

    // ---------- Плеер ----------

    private void play(Player who, String name) {
        stop();
        File file = new File(getDataFolder(), "songs/" + name + ".nbs");
        Song song = NBSDecoder.parse(file);
        if (song == null) {
            who.sendMessage("§c[GresharikiMusic] Не удалось прочитать " + name + ".nbs");
            return;
        }
        current = new RadioSongPlayer(song);   // радио-режим: играет всем, блоки не нужны
        current.setVolume((byte) volume);
        current.setSpeed(speed);
        for (Player online : Bukkit.getOnlinePlayers()) {
            current.addPlayer(online);
        }
        current.setPlaying(true);
        currentName = name;
        Bukkit.broadcastMessage("§6[GresharikiMusic] §fСейчас играет: §e" + name
                + " §7(громкость " + volume + "%, скорость " + speed + "x)");
    }

    private void stop() {
        if (current != null) {
            current.setPlaying(false);
            current.destroy();
            current = null;
            currentName = null;
        }
    }

    private void togglePause() {
        if (current != null) current.setPlaying(!current.isPlaying());
    }

    private void setVolume(int v) {
        volume = Math.min(100, Math.max(0, v));
        if (current != null) current.setVolume((byte) volume);
    }

    private void setSpeed(float s) {
        speed = Math.min(2.0f, Math.max(0.25f, s));
        if (current != null) current.setSpeed(speed);
    }

    // ---------- События ----------

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (current != null) current.addPlayer(e.getPlayer()); // зашёл — тоже слышит
    }

    @EventHandler
    public void onSongEnd(SongEndEvent e) {
        if (e.getSongPlayer() == current) {
            current = null;
            currentName = null;
        }
    }
}
