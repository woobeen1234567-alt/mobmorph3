package kr.mobmorph;

import org.bukkit.Bukkit;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * OP 전용 몹 변신 플러그인 (몹 안에 들어가는 방식)
 * /변신 <몹 이름>  : 그 몹을 소환해서 올라타고, 내가 움직이는 대로 몹이 움직임 (한글 또는 영어 이름)
 * /변신 해제       : 원래대로 (웅크리기 Shift 를 눌러도 풀림)
 * /변신 목록       : 쓸 수 있는 이름 보기
 *
 * 원리: 몹을 소환해 그 위에 올라타고, 내 몸은 다른 사람들에게 숨김.
 *       몹은 텔레포트하지 않고 WASD/점프 입력대로 속도로 움직임.
 */
public class MobMorph extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {

    private static final String PREFIX = "§d[변신] §f";

    /** 날아다니는 몹 (점프=위, 달리기=아래) */
    private static final Set<String> FLYERS = Set.of(
            "bat", "bee", "parrot", "allay", "vex", "blaze", "ghast", "phantom",
            "ender_dragon", "happy_ghast");

    /** 플레이어 → 변신 몹 */
    private final Map<UUID, LivingEntity> morphs = new HashMap<>();
    /** 변신 몹 → 플레이어 */
    private final Map<UUID, UUID> mobOwner = new HashMap<>();
    /** 맞고 밀려나는 동안 입력을 잠깐 무시할 남은 틱 (플레이어 기준) */
    private final Map<UUID, Integer> knock = new HashMap<>();
    /** 한글 이름 → 영어 이름 */
    private final Map<String, String> koNames = new LinkedHashMap<>();
    private NamespacedKey tagKey;

    @Override
    public void onEnable() {
        tagKey = new NamespacedKey(this, "morph_mob");
        fillKoreanNames();

        Bukkit.getPluginManager().registerEvents(this, this);
        getCommand("변신").setExecutor(this);
        getCommand("변신").setTabCompleter(this);
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 1L, 1L);

        // 서버가 꺼질 때 남은 변신 몹 청소
        Bukkit.getWorlds().forEach(w -> w.getLivingEntities().forEach(this::removeIfOrphan));
        getLogger().info("MobMorph 켜짐: OP 전용 /변신 (몹 안에 들어가는 방식)");
    }

    @Override
    public void onDisable() {
        for (UUID id : new ArrayList<>(morphs.keySet())) {
            LivingEntity mob = morphs.remove(id);
            if (mob != null) finish(id, Bukkit.getPlayer(id), mob);
        }
    }

    private void fillKoreanNames() {
        String[][] pairs = {
                {"좀비", "zombie"}, {"크리퍼", "creeper"}, {"스켈레톤", "skeleton"}, {"거미", "spider"},
                {"동굴거미", "cave_spider"}, {"엔더맨", "enderman"}, {"마녀", "witch"}, {"슬라임", "slime"},
                {"마그마큐브", "magma_cube"}, {"블레이즈", "blaze"}, {"가스트", "ghast"}, {"위더", "wither"},
                {"위더스켈레톤", "wither_skeleton"}, {"엔더드래곤", "ender_dragon"}, {"피글린", "piglin"},
                {"좀비피글린", "zombified_piglin"}, {"허스크", "husk"}, {"드라운드", "drowned"},
                {"팬텀", "phantom"}, {"필리저", "pillager"}, {"소환사", "evoker"}, {"방랑상인", "wandering_trader"},
                {"마을주민", "villager"}, {"철골렘", "iron_golem"}, {"눈골렘", "snow_golem"}, {"소", "cow"},
                {"돼지", "pig"}, {"양", "sheep"}, {"닭", "chicken"}, {"말", "horse"}, {"당나귀", "donkey"},
                {"라마", "llama"}, {"늑대", "wolf"}, {"고양이", "cat"}, {"오셀롯", "ocelot"}, {"여우", "fox"},
                {"토끼", "rabbit"}, {"앵무새", "parrot"}, {"박쥐", "bat"}, {"꿀벌", "bee"}, {"거북이", "turtle"},
                {"판다", "panda"}, {"북극곰", "polar_bear"}, {"오징어", "squid"}, {"돌고래", "dolphin"},
                {"아홀로틀", "axolotl"}, {"염소", "goat"}, {"개구리", "frog"}, {"낙타", "camel"},
                {"스니퍼", "sniffer"}, {"워든", "warden"}, {"호글린", "hoglin"}, {"스트라이더", "strider"},
                {"좀벌레", "silverfish"}, {"엔더마이트", "endermite"}, {"수호자", "guardian"},
                {"셜커", "shulker"}, {"버섯소", "mooshroom"}, {"아르마딜로", "armadillo"}, {"브리즈", "breeze"}
        };
        for (String[] p : pairs) koNames.put(p[0], p[1]);
    }

    // =====================================================================
    // 이름 찾기
    // =====================================================================
    private boolean isAllowed(EntityType t) {
        return t != null && t.isAlive() && t.isSpawnable() && !t.getKey().getKey().equals("player");
    }

    private EntityType findType(String input) {
        String key = koNames.getOrDefault(input, input).toLowerCase(Locale.ROOT).replace(' ', '_');
        NamespacedKey nk = NamespacedKey.fromString("minecraft:" + key);
        if (nk == null) return null;
        EntityType t = Registry.ENTITY_TYPE.get(nk);
        return isAllowed(t) ? t : null;
    }

    // =====================================================================
    // 명령어
    // =====================================================================
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("플레이어만 사용할 수 있어요.");
            return true;
        }
        if (!p.isOp()) {
            p.sendMessage(PREFIX + "§cOP만 쓸 수 있어요.");
            return true;
        }
        if (args.length == 0) {
            p.sendMessage(PREFIX + "사용법");
            p.sendMessage("§7/변신 <몹 이름> §f- 그 몹 안에 들어가기 (예: /변신 좀비, /변신 cow)");
            p.sendMessage("§7/변신 해제 §f- 원래대로 (웅크리기 Shift 로도 풀려요)");
            p.sendMessage("§7/변신 목록 §f- 쓸 수 있는 한글 이름 보기");
            return true;
        }

        String arg = args[0];
        if (arg.equals("해제") || arg.equalsIgnoreCase("off")) {
            if (unmorph(p)) {
                p.sendMessage(PREFIX + "원래 모습으로 돌아왔어요.");
            } else {
                p.sendMessage(PREFIX + "§c변신 중이 아니에요.");
            }
            return true;
        }
        if (arg.equals("목록") || arg.equalsIgnoreCase("list")) {
            p.sendMessage(PREFIX + "한글 이름: §7" + String.join(", ", koNames.keySet()));
            p.sendMessage("§8영어 이름(zombie, cow 등)도 돼요. 입력하다가 Tab 키를 누르면 자동으로 나와요.");
            return true;
        }

        EntityType type = findType(arg);
        if (type == null) {
            p.sendMessage(PREFIX + "§c그런 몹은 없어요. /변신 목록 으로 이름을 확인해 보세요.");
            return true;
        }
        morph(p, type, arg);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] args) {
        List<String> out = new ArrayList<>();
        if (!s.isOp() || args.length != 1) return out;

        out.add("해제");
        out.add("목록");
        out.addAll(koNames.keySet());
        for (EntityType t : Registry.ENTITY_TYPE) {
            if (isAllowed(t)) out.add(t.getKey().getKey());
        }
        String last = args[0].toLowerCase(Locale.ROOT);
        out.removeIf(x -> !x.toLowerCase(Locale.ROOT).startsWith(last));
        return out;
    }

    // =====================================================================
    // 변신 / 해제
    // =====================================================================
    private void morph(Player p, EntityType type, String shownName) {
        unmorph(p); // 이미 변신 중이면 먼저 해제

        Entity spawned;
        try {
            spawned = p.getWorld().spawnEntity(p.getLocation(), type);
        } catch (RuntimeException ex) {
            p.sendMessage(PREFIX + "§c그 몹으로는 변신할 수 없어요.");
            getLogger().warning("변신 몹 소환 실패(" + type.getKey() + "): " + ex);
            return;
        }
        if (!(spawned instanceof LivingEntity mob) || !mob.isValid()) {
            spawned.remove();
            p.sendMessage(PREFIX + "§c그 몹으로는 변신할 수 없어요. §7(평화로움 난이도에서는 적대 몹이 소환되지 않아요)");
            return;
        }

        mob.setSilent(true);
        mob.setCollidable(false);   // 누구에게도 안 밀림
        mob.setPersistent(false);
        mob.setRemoveWhenFarAway(false);
        if (mob instanceof Mob m) m.setAware(false); // 혼자 걷거나 공격하지 않음 (물리는 그대로)
        mob.setGravity(!FLYERS.contains(type.getKey().getKey()));
        mob.getPersistentDataContainer().set(tagKey, PersistentDataType.BYTE, (byte) 1);

        // 몹 안에 들어감 (텔레포트 없이 올라탐)
        if (!mob.addPassenger(p)) {
            mob.remove();
            p.sendMessage(PREFIX + "§c그 몹에는 들어갈 수 없어요. §7(엔더드래곤처럼 탈 수 없는 몹이 있어요)");
            return;
        }

        // 다른 사람들에게는 내 몸이 안 보이고 몹만 보임
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.equals(p)) other.hideEntity(this, p);
        }

        morphs.put(p.getUniqueId(), mob);
        mobOwner.put(mob.getUniqueId(), p.getUniqueId());
        p.sendMessage(PREFIX + "§a" + shownName + "(으)로 변신했어요! §7(WASD로 움직이고 점프가 돼요. 웅크리기 Shift 나 /변신 해제 로 돌아와요)");
        if (FLYERS.contains(type.getKey().getKey())) {
            p.sendMessage("§8(날 수 있는 몹이에요. 점프=위로, 달리기=아래로)");
        }
        if (p.getGameMode() == org.bukkit.GameMode.CREATIVE || p.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
            p.sendMessage("§8(크리에이티브/관전 모드에서는 몹이 맞아도 피해를 입지 않아요)");
        }
    }

    /** 변신을 풀고 true 반환. 변신 중이 아니었으면 false */
    private boolean unmorph(Player p) {
        LivingEntity mob = morphs.remove(p.getUniqueId());
        if (mob == null) return false;
        finish(p.getUniqueId(), p, mob);
        return true;
    }

    /** 몹을 없애고 내 몸을 원래대로 (p는 오프라인이면 null) */
    private void finish(UUID id, Player p, LivingEntity mob) {
        mobOwner.remove(mob.getUniqueId());
        knock.remove(id);

        boolean online = p != null && p.isOnline();
        if (online && !p.isDead() && mob.isValid() && mob.getPassengers().contains(p)) {
            Location base = mob.getLocation();
            Location face = p.getLocation();
            mob.removePassenger(p);
            base.setYaw(face.getYaw());
            base.setPitch(face.getPitch());
            p.teleport(base); // 풀릴 때 한 번만, 몹이 서 있던 바닥으로
        }
        mob.remove();

        if (online) {
            for (Player other : Bukkit.getOnlinePlayers()) {
                other.showEntity(this, p);
            }
        }
    }

    // =====================================================================
    // 매 틱: 몹을 입력대로 움직임 (텔레포트 없음)
    // =====================================================================
    private void tick() {
        Iterator<Map.Entry<UUID, LivingEntity>> it = morphs.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, LivingEntity> e = it.next();
            UUID id = e.getKey();
            Player p = Bukkit.getPlayer(id);
            LivingEntity mob = e.getValue();

            boolean gone = p == null || !p.isOnline() || p.isDead() || !mob.isValid()
                    || !mob.getPassengers().contains(p);
            if (gone) {
                it.remove();
                boolean stillHere = p != null && p.isOnline() && !p.isDead();
                finish(id, p, mob);
                if (stillHere) p.sendMessage(PREFIX + "변신이 풀렸어요.");
                continue;
            }
            drive(id, p, mob);
        }
    }

    private void drive(UUID id, Player p, LivingEntity mob) {
        // 몹이 내가 보는 방향을 봄
        Location look = p.getLocation();
        mob.setRotation(look.getYaw(), look.getPitch());

        // 맞고 밀려나는 동안은 입력을 무시
        Integer k = knock.get(id);
        if (k != null) {
            if (k <= 1) knock.remove(id); else knock.put(id, k - 1);
            return;
        }

        Input in = p.getCurrentInput();
        boolean flyer = !mob.hasGravity();

        double forward = (in.isForward() ? 1 : 0) - (in.isBackward() ? 1 : 0);
        double side = (in.isRight() ? 1 : 0) - (in.isLeft() ? 1 : 0);

        double yaw = Math.toRadians(look.getYaw());
        double vx = -Math.sin(yaw) * forward + -Math.cos(yaw) * side;
        double vz = Math.cos(yaw) * forward + -Math.sin(yaw) * side;
        double len = Math.hypot(vx, vz);
        double speed = flyer ? 0.25 : (in.isSprint() ? 0.28 : 0.2);
        if (len > 0) {
            vx = vx / len * speed;
            vz = vz / len * speed;
        }

        double vy = mob.getVelocity().getY();
        if (flyer) {
            vy = in.isJump() ? 0.3 : (in.isSprint() ? -0.3 : 0.0);
        } else if (in.isJump() && mob.isOnGround()) {
            vy = 0.42;
        }
        mob.setVelocity(new Vector(vx, vy, vz));
    }

    private void removeIfOrphan(Entity en) {
        if (en.getPersistentDataContainer().has(tagKey, PersistentDataType.BYTE)
                && !mobOwner.containsKey(en.getUniqueId())) {
            en.remove();
        }
    }

    // =====================================================================
    // 이벤트
    // =====================================================================
    /** 변신 몹을 때리면 몹은 안 죽고, 그 피해가 변신한 사람에게 전달됨 */
    @EventHandler(ignoreCancelled = true)
    public void onMobDamage(EntityDamageEvent e) {
        UUID ownerId = mobOwner.get(e.getEntity().getUniqueId());
        if (ownerId == null) return;

        e.setCancelled(true); // 몹 자체는 절대 안 죽음
        if (!(e instanceof EntityDamageByEntityEvent byEntity)) return;

        // 폭발 같은 건 내 몸도 따로 맞으니, 직접 때린 경우만 전달 (두 번 맞지 않게)
        EntityDamageEvent.DamageCause cause = e.getCause();
        if (cause != EntityDamageEvent.DamageCause.ENTITY_ATTACK
                && cause != EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK
                && cause != EntityDamageEvent.DamageCause.PROJECTILE) return;

        Player owner = Bukkit.getPlayer(ownerId);
        LivingEntity mob = morphs.get(ownerId);
        Entity damager = byEntity.getDamager();
        if (owner == null || mob == null || damager.equals(owner)) return;
        if (damager instanceof Projectile proj && owner.equals(proj.getShooter())) return;

        mob.playHurtAnimation(0f); // 맞았다는 걸 보이게 몹이 빨갛게 번쩍임

        // 맞은 몹이 뒤로 밀려남 (잠깐 입력 무시)
        Vector dir = mob.getLocation().toVector().subtract(damager.getLocation().toVector()).setY(0);
        if (dir.lengthSquared() > 0.0001) {
            dir.normalize().multiply(0.45);
            mob.setVelocity(new Vector(dir.getX(), 0.32, dir.getZ()));
            knock.put(ownerId, 6);
        }

        owner.damage(byEntity.getDamage(), damager);
    }

    /** 변신 몹이 다른 대상을 노리지 않게, 다른 몹이 변신 몹을 노리지도 않게 */
    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetEvent e) {
        if (mobOwner.containsKey(e.getEntity().getUniqueId())
                || (e.getTarget() != null && mobOwner.containsKey(e.getTarget().getUniqueId()))) {
            e.setCancelled(true);
        }
    }

    /** 변신 몹과 상호작용(거래, 안장 등) 못 하게 */
    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent e) {
        if (mobOwner.containsKey(e.getRightClicked().getUniqueId())) {
            e.setCancelled(true);
        }
    }

    /** 새로 들어온 사람에게도 변신 중인 사람의 몸이 안 보이게 */
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player joiner = e.getPlayer();
        for (UUID id : morphs.keySet()) {
            Player morphed = Bukkit.getPlayer(id);
            if (morphed != null && !morphed.equals(joiner)) joiner.hideEntity(this, morphed);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        unmorph(e.getPlayer());
    }

    /** 혹시 남은 변신 몹이 불러와지면 지움 */
    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) removeIfOrphan(en);
    }
}
