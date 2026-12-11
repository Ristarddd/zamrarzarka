package pl.zamrazarka;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public final class Zamrazarka extends JavaPlugin implements TabExecutor {

    private static final LegacyComponentSerializer LEG = LegacyComponentSerializer.legacyAmpersand();
    private static final String OMIN = "zamrazarka.omin";

    /** Gracze zamrożeni pojedynczo (komendą /zz zamroz <gracz>). */
    private final Set<UUID> zamrozeni = ConcurrentHashMap.newKeySet();
    /** Gracze odmrożeni pojedynczo w trakcie globalnego zamrożenia. */
    private final Set<UUID> wyjatki = ConcurrentHashMap.newKeySet();

    private volatile boolean globalne = false;
    private boolean pauza = false;
    private String pauzaPowod = "";

    private BukkitTask odliczanie;
    private BossBar pasek;
    private boolean odliczanieZamrozilo = false;

    private record Odliczanie(int sekundy, String tekst, boolean zamroz, boolean odmrozNaKoncu, boolean pasek,
                              String koniecTytul, String koniecPodtytul, List<String> komendy) {
    }

    // ───────────────────────── start / stop ─────────────────────────

    @Override
    public void onEnable() {
        saveDefaultConfig();
        var cmd = getCommand("zamrazarka");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(new FreezeListener(this), this);

        // Co 2 sekundy przypomina zamrożonym graczom, że są zamrożeni (napis nad paskiem przedmiotów)
        new BukkitRunnable() {
            @Override
            public void run() {
                przypomnienie();
            }
        }.runTaskTimer(this, 40L, 40L);
    }

    @Override
    public void onDisable() {
        zatrzymaj(false);
    }

    // ───────────────────────── pomocnicze ─────────────────────────

    public static Component kol(String s) {
        return LEG.deserialize(s == null ? "" : s);
    }

    private String msg(String klucz, String... pary) {
        String t = getConfig().getString("wiadomosci." + klucz, "&c[brak klucza wiadomosci." + klucz + "]");
        for (int i = 0; i + 1 < pary.length; i += 2) {
            t = t.replace(pary[i], pary[i + 1]);
        }
        return t;
    }

    public void wiad(CommandSender s, String klucz, String... pary) {
        s.sendMessage(kol(getConfig().getString("wiadomosci.prefix", "") + msg(klucz, pary)));
    }

    private void dzwiek(Player p, String sciezka) {
        String k = getConfig().getString(sciezka, "");
        if (k != null && !k.isEmpty()) {
            p.playSound(p.getLocation(), k, 1f, 1f);
        }
    }

    private static String formatCzasu(int t) {
        if (t >= 3600) {
            return String.format("%d:%02d:%02d", t / 3600, (t % 3600) / 60, t % 60);
        }
        if (t >= 60) {
            return String.format("%d:%02d", t / 60, t % 60);
        }
        return String.valueOf(t);
    }

    public boolean czyZamrozony(Player p) {
        UUID id = p.getUniqueId();
        if (zamrozeni.contains(id)) {
            return true;
        }
        return globalne && !wyjatki.contains(id) && !p.hasPermission(OMIN);
    }

    public void pokazPasek(Player p) {
        if (pasek != null) {
            p.showBossBar(pasek);
        }
    }

    private void przypomnienie() {
        if (odliczanie != null) {
            return; // w trakcie odliczania gracze i tak widzą timer
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (czyZamrozony(p)) {
                String tekst = pauza ? msg("pauza-actionbar", "%powod%", pauzaPowod) : msg("zamrozony-actionbar");
                p.sendActionBar(kol(tekst));
            }
        }
    }

    // ───────────────────────── komendy ─────────────────────────

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (a.length == 0 || a[0].equalsIgnoreCase("pomoc")) {
            pomoc(s);
            return true;
        }
        switch (a[0].toLowerCase()) {
            case "zamroz" -> zamroz(s, a);
            case "odmroz" -> odmroz(s, a);
            case "odliczanie" -> odliczanieKomenda(s, a);
            case "event" -> event(s, a);
            case "stop" -> stop(s);
            case "pauza" -> pauzaKomenda(s, a);
            case "wznow" -> wznow(s);
            case "ogloszenie" -> ogloszenie(s, a);
            case "status" -> status(s);
            case "przeladuj" -> {
                reloadConfig();
                wiad(s, "przeladowano");
            }
            default -> wiad(s, "nieznana-komenda");
        }
        return true;
    }

    private void zamroz(CommandSender s, String[] a) {
        if (a.length < 2) {
            wiad(s, "uzycie", "%uzycie%", "/zz zamroz <gracz|wszyscy>");
            return;
        }
        if (a[1].equalsIgnoreCase("wszyscy")) {
            globalne = true;
            wyjatki.clear();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (czyZamrozony(p)) {
                    wiad(p, "zamrozono-ciebie");
                }
            }
            wiad(s, "zamrozono-wszystkich");
            return;
        }
        Player t = Bukkit.getPlayerExact(a[1]);
        if (t == null) {
            wiad(s, "brak-gracza", "%gracz%", a[1]);
            return;
        }
        zamrozeni.add(t.getUniqueId());
        wyjatki.remove(t.getUniqueId());
        wiad(t, "zamrozono-ciebie");
        wiad(s, "zamrozono-gracza", "%gracz%", t.getName());
    }

    private void odmroz(CommandSender s, String[] a) {
        if (a.length < 2) {
            wiad(s, "uzycie", "%uzycie%", "/zz odmroz <gracz|wszyscy>");
            return;
        }
        if (a[1].equalsIgnoreCase("wszyscy")) {
            odmrozWszystkich();
            wiad(s, "odmrozono-wszystkich");
            return;
        }
        Player t = Bukkit.getPlayerExact(a[1]);
        if (t == null) {
            wiad(s, "brak-gracza", "%gracz%", a[1]);
            return;
        }
        zamrozeni.remove(t.getUniqueId());
        if (globalne && !t.hasPermission(OMIN)) {
            wyjatki.add(t.getUniqueId());
        }
        wiad(t, "odmrozono-ciebie");
        wiad(s, "odmrozono-gracza", "%gracz%", t.getName());
    }

    private void odmrozWszystkich() {
        List<Player> byli = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (czyZamrozony(p)) {
                byli.add(p);
            }
        }
        globalne = false;
        pauza = false;
        wyjatki.clear();
        zamrozeni.clear();
        for (Player p : byli) {
            wiad(p, "odmrozono-ciebie");
        }
    }

    private void odliczanieKomenda(CommandSender s, String[] a) {
        if (a.length < 2) {
            wiad(s, "uzycie", "%uzycie%", "/zz odliczanie <sekundy> [tekst]");
            return;
        }
        int sek;
        try {
            sek = Integer.parseInt(a[1]);
        } catch (NumberFormatException e) {
            wiad(s, "zla-liczba");
            return;
        }
        if (sek < 1 || sek > 86400) {
            wiad(s, "zla-liczba");
            return;
        }
        String tekst = a.length > 2
                ? String.join(" ", Arrays.copyOfRange(a, 2, a.length))
                : getConfig().getString("odliczanie.domyslny-tekst", "&7Start za");
        startOdliczania(new Odliczanie(sek, tekst, false, false,
                getConfig().getBoolean("odliczanie.pasek", true),
                getConfig().getString("odliczanie.koniec-tytul", "&a&lSTART!"),
                getConfig().getString("odliczanie.koniec-podtytul", ""),
                List.of()));
        wiad(s, "odliczanie-start", "%czas%", formatCzasu(sek));
    }

    private void event(CommandSender s, String[] a) {
        ConfigurationSection sec = getConfig().getConfigurationSection("eventy");
        if (a.length < 2) {
            wiad(s, "lista-eventow", "%lista%", sec == null ? "-" : String.join(", ", sec.getKeys(false)));
            return;
        }
        String klucz = null;
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                if (k.equalsIgnoreCase(a[1])) {
                    klucz = k;
                    break;
                }
            }
        }
        if (klucz == null) {
            wiad(s, "brak-eventu", "%nazwa%", a[1]);
            return;
        }
        ConfigurationSection e = sec.getConfigurationSection(klucz);
        Odliczanie o = new Odliczanie(
                Math.max(1, e.getInt("czas", 10)),
                e.getString("tekst", "&7Start za"),
                e.getBoolean("zamroz", false),
                e.getBoolean("odmroz-na-koncu", true),
                e.getBoolean("pasek", true),
                e.getString("koniec-tytul", getConfig().getString("odliczanie.koniec-tytul", "&a&lSTART!")),
                e.getString("koniec-podtytul", getConfig().getString("odliczanie.koniec-podtytul", "")),
                e.getStringList("komendy-na-koncu"));
        startOdliczania(o);
        wiad(s, "odliczanie-start", "%czas%", formatCzasu(o.sekundy()));
    }

    private void stop(CommandSender s) {
        if (odliczanie == null) {
            wiad(s, "brak-odliczania");
            return;
        }
        zatrzymaj(true);
        wiad(s, "odliczanie-stop");
    }

    private void pauzaKomenda(CommandSender s, String[] a) {
        String powod = a.length > 1
                ? String.join(" ", Arrays.copyOfRange(a, 1, a.length))
                : getConfig().getString("pauza.domyslny-powod", "");
        pauza = true;
        pauzaPowod = powod;
        globalne = true;
        wyjatki.clear();
        Title t = Title.title(
                kol(getConfig().getString("pauza.tytul", "&c&lPAUZA")),
                kol(getConfig().getString("pauza.podtytul", "%powod%").replace("%powod%", powod)),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofSeconds(1)));
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(t);
        }
        wiad(s, "pauza-wlaczona");
    }

    private void wznow(CommandSender s) {
        if (!pauza) {
            wiad(s, "brak-pauzy");
            return;
        }
        odmrozWszystkich();
        Title t = Title.title(
                kol(getConfig().getString("pauza.wznow-tytul", "&a&lWZNOWIONO")),
                kol(getConfig().getString("pauza.wznow-podtytul", "")),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofSeconds(1)));
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(t);
            dzwiek(p, "ustawienia.dzwiek-konca");
        }
    }

    private void ogloszenie(CommandSender s, String[] a) {
        if (a.length < 2) {
            wiad(s, "ogloszenie-brak-tekstu");
            return;
        }
        String tekst = String.join(" ", Arrays.copyOfRange(a, 1, a.length));
        Title t = Title.title(
                kol(getConfig().getString("ogloszenie.tytul", "&6&lOGŁOSZENIE")),
                kol(tekst),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(5), Duration.ofSeconds(1)));
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(t);
            p.sendMessage(kol(getConfig().getString("wiadomosci.prefix", "") + "&6" + tekst));
            dzwiek(p, "ogloszenie.dzwiek");
        }
    }

    private void status(CommandSender s) {
        int zamrozonychOnline = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (czyZamrozony(p)) {
                zamrozonychOnline++;
            }
        }
        s.sendMessage(kol("&8&m        &r &bZamrażarka &7- status &8&m        "));
        s.sendMessage(kol(" &7Zamrożenie wszystkich: " + (globalne ? "&aWŁĄCZONE" : "&cwyłączone")));
        s.sendMessage(kol(" &7Pauza: " + (pauza ? "&aWŁĄCZONA &7(" + pauzaPowod + ")" : "&cwyłączona")));
        s.sendMessage(kol(" &7Odliczanie: " + (odliczanie != null ? "&aTRWA" : "&cbrak")));
        s.sendMessage(kol(" &7Zamrożonych graczy online: &e" + zamrozonychOnline));
    }

    // ───────────────────────── pomoc ─────────────────────────

    private void linia(CommandSender s, String komenda, String opis, String sugestia) {
        s.sendMessage(kol(" &e" + komenda + " &8- &7" + opis)
                .clickEvent(ClickEvent.suggestCommand(sugestia))
                .hoverEvent(HoverEvent.showText(kol("&7Kliknij, aby wpisać:\n&e" + sugestia))));
    }

    private void pomoc(CommandSender s) {
        s.sendMessage(kol("&8&m          &r &b&lZamrażarka &7- pomoc dla adminów &8&m          "));
        s.sendMessage(kol("&7Skrót: &e/zz &7(to samo co /zamrazarka). Kliknij komendę, aby wpisać ją na czacie."));
        s.sendMessage(Component.empty());

        s.sendMessage(kol("&b&lZAMRAŻANIE GRACZY"));
        linia(s, "/zz zamroz wszyscy", "zamraża wszystkich (też tych, którzy wejdą później)", "/zz zamroz wszyscy");
        linia(s, "/zz zamroz <gracz>", "zamraża jednego gracza", "/zz zamroz ");
        linia(s, "/zz odmroz wszyscy", "odmraża wszystkich", "/zz odmroz wszyscy");
        linia(s, "/zz odmroz <gracz>", "odmraża jednego gracza", "/zz odmroz ");
        s.sendMessage(Component.empty());

        s.sendMessage(kol("&b&lODLICZANIE NA EKRANIE"));
        linia(s, "/zz odliczanie <sekundy> [tekst]", "zwykły timer z napisem i paskiem", "/zz odliczanie ");
        linia(s, "/zz event <nazwa>", "gotowy event z configu (start serwera, PvP...)", "/zz event ");
        linia(s, "/zz event", "pokazuje listę dostępnych eventów", "/zz event");
        linia(s, "/zz stop", "przerywa odliczanie (i odmraża, jeśli timer zamroził)", "/zz stop");
        s.sendMessage(Component.empty());

        s.sendMessage(kol("&b&lKOMUNIKATY"));
        linia(s, "/zz pauza [powód]", "zamraża wszystkich i pokazuje napis PAUZA", "/zz pauza ");
        linia(s, "/zz wznow", "kończy pauzę i odmraża wszystkich", "/zz wznow");
        linia(s, "/zz ogloszenie <tekst>", "duży napis na środku ekranu dla wszystkich", "/zz ogloszenie ");
        s.sendMessage(Component.empty());

        s.sendMessage(kol("&b&lINNE"));
        linia(s, "/zz status", "pokazuje, co jest teraz włączone", "/zz status");
        linia(s, "/zz przeladuj", "przeładowuje config.yml", "/zz przeladuj");
        s.sendMessage(Component.empty());

        s.sendMessage(kol("&b&lGDZIE CO USTAWIĆ &7(plugins/Zamrazarka/config.yml)"));
        s.sendMessage(kol(" &eeventy: &7własne timery i komunikaty (start serwera, event, restart)"));
        s.sendMessage(kol(" &epauza: &7napisy pauzy i wznowienia"));
        s.sendMessage(kol(" &ezamrozenie: &7co zamrożony gracz może, a czego nie"));
        s.sendMessage(kol(" &eustawienia: &7wygląd cyfr, kolor paska, dźwięki"));
        s.sendMessage(kol(" &ewiadomosci: &7wszystkie teksty z czatu"));
        s.sendMessage(kol(" &7Uprawnienie &ezamrazarka.omin &7chroni gracza przed zamrożeniem wszystkich."));
    }

    // ───────────────────────── odliczanie ─────────────────────────

    private void startOdliczania(Odliczanie o) {
        zatrzymaj(false);

        if (o.zamroz()) {
            globalne = true;
            pauza = false;
            wyjatki.clear();
            odliczanieZamrozilo = true;
        }

        final int caly = o.sekundy();
        final int duzyNapisOd = getConfig().getInt("ustawienia.duzy-napis-od-sekundy", 10);
        final String format = getConfig().getString("ustawienia.format-liczby", "&e&l%czas%");

        if (o.pasek()) {
            BossBar.Color kolor;
            try {
                kolor = BossBar.Color.valueOf(getConfig().getString("ustawienia.kolor-paska", "YELLOW").toUpperCase());
            } catch (IllegalArgumentException e) {
                kolor = BossBar.Color.YELLOW;
            }
            pasek = BossBar.bossBar(Component.empty(), 1f, kolor, BossBar.Overlay.PROGRESS);
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.showBossBar(pasek);
            }
        }

        final int[] ile = {caly};
        odliczanie = new BukkitRunnable() {
            @Override
            public void run() {
                if (ile[0] <= 0) {
                    cancel();
                    odliczanie = null;
                    koniec(o);
                    return;
                }
                int t = ile[0];
                String czas = formatCzasu(t);

                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (t <= duzyNapisOd) {
                        p.showTitle(Title.title(
                                kol(format.replace("%czas%", czas)),
                                kol(o.tekst()),
                                Title.Times.times(Duration.ZERO, Duration.ofMillis(1200), Duration.ofMillis(300))));
                        dzwiek(p, "ustawienia.dzwiek-odliczania");
                    } else {
                        p.sendActionBar(kol(o.tekst() + " &e" + czas));
                    }
                }
                if (pasek != null) {
                    pasek.name(kol(o.tekst() + " &e" + czas));
                    pasek.progress(Math.max(0f, Math.min(1f, t / (float) caly)));
                }
                ile[0]--;
            }
        }.runTaskTimer(this, 0L, 20L);
    }

    private void koniec(Odliczanie o) {
        boolean odmroz = o.odmrozNaKoncu() && odliczanieZamrozilo;
        zatrzymaj(false);
        if (odmroz) {
            odmrozWszystkich();
        }

        Title t = Title.title(
                kol(o.koniecTytul()),
                kol(o.koniecPodtytul()),
                Title.Times.times(Duration.ZERO, Duration.ofSeconds(3), Duration.ofMillis(500)));
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(t);
            dzwiek(p, "ustawienia.dzwiek-konca");
        }
        for (String komenda : o.komendy()) {
            String k = komenda.startsWith("/") ? komenda.substring(1) : komenda;
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), k);
        }
    }

    /** Zatrzymuje timer i chowa pasek. Jeśli odmroz=true i timer sam zamroził graczy, odmraża ich. */
    private void zatrzymaj(boolean odmroz) {
        if (odliczanie != null) {
            odliczanie.cancel();
            odliczanie = null;
        }
        if (pasek != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(pasek);
            }
            pasek = null;
        }
        if (odmroz && odliczanieZamrozilo) {
            odmrozWszystkich();
        }
        odliczanieZamrozilo = false;
    }

    // ───────────────────────── podpowiedzi (TAB) ─────────────────────────

    private static List<String> filtr(List<String> lista, String poczatek) {
        String p = poczatek.toLowerCase();
        return lista.stream().filter(x -> x.toLowerCase().startsWith(p)).collect(Collectors.toList());
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        if (a.length == 1) {
            return filtr(List.of("pomoc", "zamroz", "odmroz", "odliczanie", "event", "stop", "pauza",
                    "wznow", "ogloszenie", "status", "przeladuj"), a[0]);
        }
        if (a.length == 2) {
            switch (a[0].toLowerCase()) {
                case "zamroz", "odmroz" -> {
                    List<String> l = new ArrayList<>();
                    l.add("wszyscy");
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        l.add(p.getName());
                    }
                    return filtr(l, a[1]);
                }
                case "event" -> {
                    ConfigurationSection sec = getConfig().getConfigurationSection("eventy");
                    if (sec != null) {
                        return filtr(new ArrayList<>(sec.getKeys(false)), a[1]);
                    }
                }
                case "odliczanie" -> {
                    return filtr(List.of("10", "30", "60", "300"), a[1]);
                }
                default -> {
                }
            }
        }
        return List.of();
    }
}
