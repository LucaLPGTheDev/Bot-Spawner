package req.bots;

import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.MemoryNPCDataStore;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.npc.NPCRegistry;
import net.citizensnpcs.trait.Equipment;
import net.citizensnpcs.trait.ScoreboardTrait;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.io.File;
import java.nio.file.Files;
import java.util.*;

public class ReqBots extends JavaPlugin implements Listener {
    private static class Bot {
        final NPC npc; final String name; final String team;
        boolean fighting, visible, dead;
        String enemyTeam, enemyPlayer, lastAttacker;
        LivingEntity target; Location lastSeenLoc, lookLoc;
        long reactionUntil, nextAttack, nextRetarget, lastSeen, strafeSwitch, noiseUntil;
        double strafe = 1, aimErr = 180, nx, ny, nz;
        final int offset = new Random().nextInt(12);
        Bot(NPC npc, String name, String team) { this.npc = npc; this.name = name; this.team = team; }
        Player me() { return (Player) npc.getEntity(); }
    }

    private NPCRegistry registry;
    private final List<String> names = new ArrayList<>();
    private final Map<UUID, Bot> bots = new LinkedHashMap<>();
    private final Random rng = new Random();
    private long tick = 0, lastSound = 0;
    private String fightA, fightB;

    private static final String[] DEATHS = {"fell from a high place", "was blown up by Creeper",
            "tried to swim in lava", "drowned", "burned to death", "was killed by magic"};

    private static final Map<String, ChatColor> COLORS = Map.ofEntries(
            Map.entry("blue", ChatColor.BLUE), Map.entry("red", ChatColor.RED), Map.entry("green", ChatColor.GREEN),
            Map.entry("lime", ChatColor.GREEN), Map.entry("yellow", ChatColor.YELLOW), Map.entry("orange", ChatColor.GOLD),
            Map.entry("gold", ChatColor.GOLD), Map.entry("aqua", ChatColor.AQUA), Map.entry("cyan", ChatColor.AQUA),
            Map.entry("pink", ChatColor.LIGHT_PURPLE), Map.entry("purple", ChatColor.DARK_PURPLE),
            Map.entry("black", ChatColor.BLACK), Map.entry("gray", ChatColor.GRAY), Map.entry("grey", ChatColor.GRAY),
            Map.entry("white", ChatColor.WHITE));

    @Override
    public void onEnable() {
        saveDefaultConfig();
        saveResource("names.txt", false);
        loadNames();
        registry = CitizensAPI.createAnonymousNPCRegistry(new MemoryNPCDataStore());
        getServer().getPluginManager().registerEvents(this, this);
        getCommand("bot").setExecutor(this);
        Bukkit.getScheduler().runTaskTimer(this, this::tickAll, 1L, 1L);
    }

    @Override
    public void onDisable() {
        for (Bot b : new ArrayList<>(bots.values())) b.npc.destroy();
        bots.clear();
        if (registry != null) registry.deregisterAll();
    }

    private void loadNames() {
        names.clear();
        try {
            for (String l : Files.readAllLines(new File(getDataFolder(), "names.txt").toPath()))
                if (!l.isBlank()) names.add(l.trim());
        } catch (Exception ex) { getLogger().warning("Could not read names.txt"); }
        getLogger().info("Loaded " + names.size() + " bot names.");
    }

    private String randomName() {
        for (int i = 0; i < 50 && !names.isEmpty(); i++) {
            String n = names.get(rng.nextInt(names.size()));
            if (!nameUsed(n)) return n;
        }
        return "Bot" + rng.nextInt(99999);
    }

    private boolean nameUsed(String n) {
        if (Bukkit.getPlayerExact(n) != null) return true;
        for (Bot b : bots.values()) if (b.name.equalsIgnoreCase(n)) return true;
        return false;
    }

    private List<double[]> layout(String f, int n, double sp) {
        List<double[]> out = new ArrayList<>();
        switch (f.toLowerCase()) {
            case "circle" -> {
                double R = sp * Math.sqrt(n / Math.PI) * 1.05;
                for (int i = 0; i < n; i++) {
                    double r = R * Math.sqrt((i + 0.5) / n), a = i * 2.399963;
                    out.add(new double[]{r * Math.cos(a), r * Math.sin(a)});
                }
            }
            case "triangle" -> {
                int rows = (int) Math.ceil((-1 + Math.sqrt(1 + 8.0 * n)) / 2), placed = 0;
                for (int j = 0; j < rows; j++) {
                    int cnt = Math.min(j + 1, n - placed);
                    for (int k = 0; k < cnt; k++)
                        out.add(new double[]{(k - (cnt - 1) / 2.0) * sp, ((rows - 1) / 2.0 - j) * sp});
                    placed += cnt;
                }
            }
            default -> {
                int side = (int) Math.ceil(Math.sqrt(n)), rows = (int) Math.ceil(n / (double) side);
                for (int i = 0; i < n; i++) {
                    int row = i / side, col = i % side, inRow = Math.min(side, n - row * side);
                    out.add(new double[]{(col - (inRow - 1) / 2.0) * sp, (row - (rows - 1) / 2.0) * sp});
                }
            }
        }
        return out;
    }

    private Location ground(World w, double x, double y, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z), sy = (int) Math.floor(y) + 4;
        for (int yy = sy; yy >= sy - 14 && yy > w.getMinHeight(); yy--) {
            Block b = w.getBlockAt(bx, yy, bz);
            if (b.getType().isSolid() && w.getBlockAt(bx, yy + 1, bz).isPassable() && w.getBlockAt(bx, yy + 2, bz).isPassable())
                return new Location(w, x, yy + 1, z);
        }
        return new Location(w, x, y, z);
    }

    private void spawnFormation(Player p, int n, String format, String team, String forcedName) {
        Location o = p.getLocation();
        double yaw = Math.toRadians(o.getYaw());
        Vector fwd = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vector center = o.toVector().add(fwd.clone().multiply(getConfig().getDouble("spawn-distance", 5.0)));
        List<Location> locs = new ArrayList<>();
        for (double[] off : layout(format, n, getConfig().getDouble("spacing", 2.0))) {
            Vector pos = center.clone().add(right.clone().multiply(off[0])).add(fwd.clone().multiply(off[1]));
            Location l = ground(o.getWorld(), pos.getX(), o.getY(), pos.getZ());
            l.setYaw(o.getYaw());
            locs.add(l);
        }
        Iterator<Location> it = locs.iterator();
        new BukkitRunnable() {
            boolean first = true;
            public void run() {
                for (int i = 0; i < 4 && it.hasNext(); i++) {
                    String nm = (first && forcedName != null) ? forcedName : randomName();
                    first = false;
                    spawnBot(nm, it.next(), team);
                }
                if (!it.hasNext()) cancel();
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private Bot spawnBot(String name, Location loc, String team) {
        NPC npc = registry.createNPC(EntityType.PLAYER, name);
        npc.setProtected(false);
        npc.data().setPersistent(NPC.Metadata.REMOVE_FROM_TABLIST, false);
        npc.getNavigator().getDefaultParameters().range(80f).speedModifier(1.25f)
                .distanceMargin(0.7).stuckAction(null).avoidWater(true);
        Bot b = new Bot(npc, name, team);
        npc.getNavigator().getDefaultParameters().lookAtFunction(nav -> b.visible ? b.lookLoc : null);
        if (team != null) npc.getOrAddTrait(ScoreboardTrait.class).setColor(chat(team));
        equip(npc, team);
        npc.spawn(loc);
        if (!npc.isSpawned()) { npc.destroy(); return null; }
        bots.put(npc.getEntity().getUniqueId(), b);
        Bukkit.broadcastMessage("§e" + name + " joined the game");
        return b;
    }

    private ChatColor chat(String team) { return COLORS.getOrDefault(team.toLowerCase(), ChatColor.WHITE); }

    private Color dye(ChatColor c) {
        return switch (c) {
            case BLUE -> Color.fromRGB(40, 80, 255); case RED -> Color.fromRGB(220, 30, 30);
            case GREEN -> Color.fromRGB(40, 200, 40); case YELLOW -> Color.fromRGB(255, 230, 30);
            case GOLD -> Color.fromRGB(255, 140, 0); case AQUA -> Color.fromRGB(40, 220, 220);
            case LIGHT_PURPLE -> Color.fromRGB(255, 100, 200); case DARK_PURPLE -> Color.fromRGB(150, 40, 200);
            case BLACK -> Color.fromRGB(20, 20, 20); case GRAY -> Color.fromRGB(130, 130, 130);
            default -> Color.WHITE;
        };
    }

    private ItemStack leather(Material m, Color c) {
        ItemStack i = new ItemStack(m);
        LeatherArmorMeta meta = (LeatherArmorMeta) i.getItemMeta();
        meta.setColor(c); i.setItemMeta(meta);
        return i;
    }

    private void equip(NPC npc, String team) {
        Equipment eq = npc.getOrAddTrait(Equipment.class);
        eq.set(Equipment.EquipmentSlot.HAND, new ItemStack(Material.IRON_SWORD));
        if (team == null) return;
        Color c = dye(chat(team));
        eq.set(Equipment.EquipmentSlot.HELMET, leather(Material.LEATHER_HELMET, c));
        eq.set(Equipment.EquipmentSlot.CHESTPLATE, leather(Material.LEATHER_CHESTPLATE, c));
        eq.set(Equipment.EquipmentSlot.LEGGINGS, leather(Material.LEATHER_LEGGINGS, c));
        eq.set(Equipment.EquipmentSlot.BOOTS, leather(Material.LEATHER_BOOTS, c));
    }

    private void tickAll() {
        tick++;
        for (Bot b : new ArrayList<>(bots.values()))
            if (b.fighting && !b.dead && b.npc.isSpawned()) think(b);
    }

    private boolean valid(Player me, LivingEntity t) {
        return t != null && !t.isDead() && t.isValid() && t.getWorld().equals(me.getWorld());
    }

    private LivingEntity nearestEnemy(Bot b) {
        Location l = b.me().getLocation();
        LivingEntity best = null; double bd = Double.MAX_VALUE;
        for (Bot o : bots.values()) {
            if (o == b || o.dead || !o.npc.isSpawned() || o.team == null || b.enemyTeam == null
                    || !o.team.equalsIgnoreCase(b.enemyTeam) || !o.me().getWorld().equals(l.getWorld())) continue;
            double d = o.me().getLocation().distanceSquared(l);
            if (d < bd) { bd = d; best = o.me(); }
        }
        if (b.enemyPlayer != null) {
            Player p = Bukkit.getPlayerExact(b.enemyPlayer);
            if (p != null && p.isValid() && !p.isDead() && p.getWorld().equals(l.getWorld())
                    && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)) {
                double d = p.getLocation().distanceSquared(l);
                if (d < bd) best = p;
            }
        }
        return best;
    }

    private boolean canSee(Player me, LivingEntity t) {
        Location eye = me.getEyeLocation();
        Vector dir = t.getLocation().add(0, t.getHeight() * 0.6, 0).toVector().subtract(eye.toVector());
        double d = dir.length();
        if (d > 48 || d < 0.01) return d < 0.01;
        if (d > 5 && Math.toDegrees(eye.getDirection().angle(dir)) > 95) return false;
        RayTraceResult r = me.getWorld().rayTraceBlocks(eye, dir.clone().normalize(), d, FluidCollisionMode.NEVER, true);
        return r == null;
    }

    private void think(Bot b) {
        Player me = b.me();
        if (tick >= b.nextRetarget) {
            b.nextRetarget = tick + 20 + rng.nextInt(10);
            LivingEntity best = nearestEnemy(b);
            if (best != null && (!valid(me, b.target) || me.getLocation().distanceSquared(best.getLocation())
                    < 0.5 * me.getLocation().distanceSquared(b.target.getLocation()))) {
                b.target = best; b.visible = false;
            }
        }
        if (!valid(me, b.target)) { b.target = null; b.visible = false; b.npc.getNavigator().cancelNavigation(); return; }

        double dist = me.getLocation().distance(b.target.getLocation());
        if (dist < 5 && b.visible == false && dist < 3) b.visible = true;

        if ((tick + b.offset) % 3 == 0) {
            boolean vis = canSee(me, b.target);
            if (vis && !b.visible) b.reactionUntil = tick + 5 + rng.nextInt(9);
            b.visible = vis;
            if (vis) { b.lastSeen = tick; b.lastSeenLoc = b.target.getLocation(); }
        }
        if ((tick + b.offset) % 4 == 0) move(b, me, dist);

        if (b.visible && tick >= b.reactionUntil) { aim(b, me); combat(b, me, dist); }
    }

    private void move(Bot b, Player me, double dist) {
        var nav = b.npc.getNavigator();
        Location tl = b.target.getLocation();
        me.setSprinting(dist > 3.5);
        if (!b.visible) {
            nav.setTarget(b.lastSeenLoc != null && tick - b.lastSeen < 100 ? b.lastSeenLoc : tl);
            return;
        }
        if (dist > 3.4) { nav.setTarget(tl); return; }
        if (tick >= b.strafeSwitch) {
            b.strafeSwitch = tick + 20 + rng.nextInt(40);
            b.strafe = rng.nextInt(6) == 0 ? 0 : (rng.nextBoolean() ? 1 : -1);
        }
        Vector to = tl.toVector().subtract(me.getLocation().toVector()).setY(0);
        if (to.lengthSquared() < 1e-4) return;
        to.normalize();
        Vector side = new Vector(-to.getZ(), 0, to.getX()).multiply(b.strafe * 1.6);
        double hold = dist < 1.6 ? 3.0 : 2.4;
        nav.setTarget(tl.clone().subtract(to.clone().multiply(hold)).add(side));
    }

    private static double wrap(double d) { d %= 360; if (d > 180) d -= 360; if (d < -180) d += 360; return d; }

    private void aim(Bot b, Player me) {
        Location eye = me.getEyeLocation();
        if (tick >= b.noiseUntil) {
            b.noiseUntil = tick + 6 + rng.nextInt(8);
            b.nx = (rng.nextDouble() - 0.5) * 0.35; b.ny = (rng.nextDouble() - 0.5) * 0.3; b.nz = (rng.nextDouble() - 0.5) * 0.35;
        }
        Location chest = b.target.getLocation().add(b.nx, b.target.getHeight() * 0.62 + b.ny, b.nz);
        Vector d = chest.toVector().subtract(eye.toVector());
        double wantYaw = Math.toDegrees(Math.atan2(-d.getX(), d.getZ()));
        double wantPitch = -Math.toDegrees(Math.atan2(d.getY(), Math.hypot(d.getX(), d.getZ())));
        double cy = eye.getYaw(), cp = eye.getPitch();
        double k = 0.26 + rng.nextDouble() * 0.1;
        double sy = Math.max(-32, Math.min(32, wrap(wantYaw - cy) * k));
        double sp = Math.max(-18, Math.min(18, (wantPitch - cp) * k));
        double ny = cy + sy, np = cp + sp;
        b.aimErr = Math.hypot(wrap(wantYaw - ny), wantPitch - np);
        double ry = Math.toRadians(ny), rp = Math.toRadians(np);
        Vector dir = new Vector(-Math.sin(ry) * Math.cos(rp), -Math.sin(rp), Math.cos(ry) * Math.cos(rp));
        b.lookLoc = eye.clone().add(dir.multiply(8));
        b.npc.faceLocation(b.lookLoc);
    }

    private void combat(Bot b, Player me, double dist) {
        if (dist <= 3.0 && b.aimErr <= 14 && tick >= b.nextAttack) {
            b.nextAttack = tick + 10 + rng.nextInt(5) + (rng.nextInt(12) == 0 ? 8 : 0);
            me.swingMainHand();
            if (rng.nextInt(100) < 7) return;
            double dmg = 6.0;
            if (!me.isOnGround() && me.getVelocity().getY() < 0) dmg *= 1.5;
            b.target.damage(dmg, me);
        }
        if (dist < 3.6 && me.isOnGround() && rng.nextInt(70) == 0) {
            Vector v = me.getVelocity(); v.setY(0.42); me.setVelocity(v);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        Bot b = bots.get(e.getEntity().getUniqueId());
        if (b == null) return;
        Entity d = e.getDamager();
        if (d instanceof Projectile pr && pr.getShooter() instanceof Entity s) d = s;
        b.lastAttacker = d.getName();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        Bot b = bots.get(e.getEntity().getUniqueId());
        if (b == null || b.dead) return;
        b.dead = true;
        e.getDrops().clear(); e.setDroppedExp(0);
        if (e instanceof PlayerDeathEvent pde) pde.deathMessage(null);
        Bukkit.broadcastMessage(b.name + " " + (b.lastAttacker != null ? "was slain by " + b.lastAttacker
                : DEATHS[rng.nextInt(DEATHS.length)]));
        if (tick - lastSound >= 3) {
            lastSound = tick;
            for (Player p : Bukkit.getOnlinePlayers())
                p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, SoundCategory.MASTER, 1f, 1f);
        }
        UUID id = e.getEntity().getUniqueId();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            bots.remove(id);
            b.npc.destroy();
            Bukkit.broadcastMessage("§e" + b.name + " left the game");
            checkWin();
        }, 20L);
    }

    private long alive(String team) {
        return bots.values().stream().filter(x -> !x.dead && x.team != null && x.team.equalsIgnoreCase(team)).count();
    }

    private void checkWin() {
        if (fightA == null) return;
        String winner = alive(fightA) == 0 ? fightB : alive(fightB) == 0 ? fightA : null;
        if (winner == null) return;
        Bukkit.broadcastMessage("§6Team " + winner + " wins the fight!");
        stopFight();
    }

    private void stopFight() {
        fightA = fightB = null;
        for (Bot b : bots.values()) {
            b.fighting = false; b.target = null; b.visible = false;
            if (b.npc.isSpawned()) b.npc.getNavigator().cancelNavigation();
        }
    }

    private String clean(String t) {
        return t.toLowerCase().startsWith("team:") ? t.substring(5) : t;
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String l, String[] a) {
        if (a.length == 0) {
            s.sendMessage("§e/bot spawn <amount> <square|circle|triangle> [Team:false|Team:Blue]");
            s.sendMessage("§e/bot fight <player|false> <TeamA> <TeamB> §7| §e/bot stop|kill|list|random|reload");
            return true;
        }
        switch (a[0].toLowerCase()) {
            case "spawn" -> {
                if (!(s instanceof Player p)) { s.sendMessage("§cPlayers only."); return true; }
                String team = null; List<String> rest = new ArrayList<>();
                for (int i = 1; i < a.length; i++) {
                    if (a[i].toLowerCase().startsWith("team:")) {
                        String t = a[i].substring(5);
                        if (!t.isBlank() && !t.equalsIgnoreCase("false")) team = t;
                    } else rest.add(a[i]);
                }
                if (rest.isEmpty()) { s.sendMessage("§cUsage: /bot spawn <amount> <format> [Team:Blue]"); return true; }
                int max = getConfig().getInt("max-bots", 200);
                if (rest.get(0).matches("\\d+")) {
                    int n = Math.max(1, Math.min(max, Integer.parseInt(rest.get(0))));
                    String fmt = rest.size() > 1 ? rest.get(1).toLowerCase() : "square";
                    if (!List.of("square", "circle", "triangle").contains(fmt)) {
                        s.sendMessage("§cFormats: square, circle, triangle"); return true;
                    }
                    spawnFormation(p, n, fmt, team, null);
                } else {
                    if (nameUsed(rest.get(0))) { s.sendMessage("§cThat name is already online."); return true; }
                    spawnFormation(p, 1, "square", team, rest.get(0));
                }
            }
            case "random" -> {
                if (!(s instanceof Player p)) { s.sendMessage("§cPlayers only."); return true; }
                int n = a.length > 1 && a[1].matches("\\d+") ? Integer.parseInt(a[1]) : 1;
                spawnFormation(p, Math.min(n, getConfig().getInt("max-bots", 200)), "square", null, null);
            }
            case "fight" -> {
                if (a.length < 4) { s.sendMessage("§cUsage: /bot fight <player|false> <TeamA> <TeamB>"); return true; }
                String user = a[1].equalsIgnoreCase("false") ? null : a[1];
                String ta = clean(a[2]), tb = clean(a[3]);
                if (alive(ta) == 0 || alive(tb) == 0) { s.sendMessage("§cBoth teams need bots first."); return true; }
                fightA = ta; fightB = tb;
                for (Bot b : bots.values()) {
                    if (b.team == null || b.dead) continue;
                    if (b.team.equalsIgnoreCase(ta)) { b.fighting = true; b.enemyTeam = tb; b.enemyPlayer = null; }
                    else if (b.team.equalsIgnoreCase(tb)) { b.fighting = true; b.enemyTeam = ta; b.enemyPlayer = user; }
                }
                Bukkit.broadcastMessage("§6Fight started: Team " + ta + " vs Team " + tb
                        + (user != null ? " §7(" + user + " fights with " + ta + ")" : ""));
            }
            case "stop" -> { stopFight(); s.sendMessage("§eFight stopped."); }
            case "kill" -> {
                if (a.length < 2) { s.sendMessage("§cUsage: /bot kill <name|all|team:Blue>"); return true; }
                String q = a[1]; int n = 0;
                for (Bot b : new ArrayList<>(bots.values())) {
                    boolean hit = q.equalsIgnoreCase("all") || b.name.equalsIgnoreCase(q)
                            || (q.toLowerCase().startsWith("team:") && b.team != null && b.team.equalsIgnoreCase(q.substring(5)));
                    if (hit && !b.dead && b.npc.isSpawned()) { b.me().setHealth(0); n++; }
                }
                if (n == 0) s.sendMessage("§cNo matching bots.");
            }
            case "list" -> {
                Map<String, Integer> t = new TreeMap<>();
                for (Bot b : bots.values()) t.merge(b.team == null ? "(no team)" : b.team, 1, Integer::sum);
                s.sendMessage("§eBots: " + bots.size() + " " + t);
            }
            case "reload" -> { loadNames(); reloadConfig(); s.sendMessage("§eReloaded."); }
            default -> s.sendMessage("§cUnknown subcommand.");
        }
        return true;
    }
}
