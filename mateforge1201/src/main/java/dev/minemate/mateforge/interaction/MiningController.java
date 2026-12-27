package dev.minemate.mateforge.interaction;

import dev.minemate.mateforge.control.ControlTarget;
import dev.minemate.mateforge.movement.*;
import dev.minemate.mateforge.task.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import static dev.minemate.mateforge.interaction.ItemsAccess.*;

public final class MiningController implements Skill {
    private final ControlTarget bot;
    private final ServerPlayer p;
    private final MateTask task;
    private final NavigationService nav;
    private final String name;
    private final int count;
    private int broken, before, collected, ticks, wait, remaining, priorPickups;
    private final Set<Integer> oldDrops=new HashSet<>();
    private final List<ItemEntity> spawned=new ArrayList<>();
    private Direction face=Direction.UP;
    private BlockPos at;
    private BlockState original;
    private net.minecraft.server.level.ServerLevel miningLevel;
    private boolean started, gathering;
    private Iterator<BlockPos> search;
    private final Set<BlockPos> skip = new HashSet<>();
    private final boolean down, recovery, vein;
    private boolean veinUsed;

    public MiningController(ControlTarget bot,MateTask task,NavigationService nav) { this(bot,task,nav,null); }
    public MiningController(ControlTarget bot,MateTask task,NavigationService nav,BlockPos station) {
        this.bot=bot; this.task=task; this.nav=nav; p=bot.player();
        down=task.tool.equals("dig_down");
        recovery=station!=null;
        at=station;
        name=recovery ? BuiltInRegistries.BLOCK.getKey(p.level().getBlockState(at).getBlock()).toString()
            : task.str("block",task.str("type",""));
        count=recovery?1:down?(int)Math.max(1,Math.min(20,task.number("depth",6))):task.count(4);
        String veinArg = task.str("vein", "");
        this.vein = !down && !recovery && (veinArg.isBlank() ? count >= 3 : Boolean.parseBoolean(veinArg));
        if (!down && name.isBlank()) throw new IllegalArgumentException("missing_block");
    }

    private static boolean isGrass(String id) {
        return switch (id) {
            case "minecraft:grass","minecraft:tall_grass","minecraft:fern","minecraft:large_fern" -> true;
            default -> false;
        };
    }
    private boolean matches(BlockState s) {
        return !s.isAir() && matches(name,BuiltInRegistries.BLOCK.getKey(s.getBlock()),
            () -> s.is(BlockTags.LOGS),() -> s.is(BlockTags.LEAVES));
    }
    static boolean matches(String name,ResourceLocation id,BooleanSupplier log,BooleanSupplier leaves) {
        return switch (name) {
            case "wood","log" -> log.getAsBoolean();
            case "leaves" -> leaves.getAsBoolean();
            case "grass" -> isGrass(id.toString());
            case "stone","cobblestone" -> id.toString().equals("minecraft:stone") || id.toString().equals("minecraft:cobblestone");
            case "coal","iron","copper","gold","diamond" -> id.getPath().equals(name+"_ore") || id.getPath().endsWith("_"+name+"_ore");
            default -> id.toString().equals(full(name)) || (!name.contains(":") && id.getPath().equals(name.toLowerCase(Locale.ROOT)));
        };
    }
    static int selectBestSlot(int currentSlot, IntFunction<Float> speedAt, IntPredicate canHarvest) {
        int best = currentSlot;
        float speed = canHarvest.test(currentSlot) ? speedAt.apply(currentSlot) : -1f;
        for (int i = 0; i < 36; i++) {
            if (!canHarvest.test(i)) continue;
            float rate = speedAt.apply(i);
            if (rate > speed) { best = i; speed = rate; }
        }
        return best;
    }
    private void choose(BlockState state) {
        select(p, fastestSlot(state));
        if (!state.canHarvestBlock(p.level(),at,p))
            throw new IllegalStateException("cannot_harvest:"+name);
    }
    private int fastestSlot(BlockState state) {
        return selectBestSlot(
            p.getInventory().selected,
            i -> p.getInventory().getItem(i).getDestroySpeed(state),
            i -> !state.requiresCorrectToolForDrops() || p.getInventory().getItem(i).isCorrectToolForDrops(state)
        );
    }
    static ClipContext.Block clipMode(boolean emptyCollision) {
        return emptyCollision ? ClipContext.Block.OUTLINE : ClipContext.Block.COLLIDER;
    }
    static boolean tooSlow(float progress,int ticks) {
        return ticks>=30 && progress<0.001f;
    }
    private void action(Action action) {
        p.gameMode.handleBlockBreakAction(at,action,face,p.level().getMaxBuildHeight(),0);
    }
    private List<ItemEntity> drops() {
        double inflate = vein ? 6.0 : 3.0;
        return p.level().getEntitiesOfClass(ItemEntity.class,new AABB(at).inflate(inflate),ItemEntity::isAlive);
    }
    private Object collect() {
        task.stage("collect");
        var items=spawned.stream().filter(ItemEntity::isAlive).toList();
        ++wait;
        // If all spawned drops are already collected, finish immediately with zero idle delay!
        if (!spawned.isEmpty() && items.isEmpty()) {
            wait = 100;
        } else if (spawned.isEmpty() && wait <= 2) {
            return null;
        } else if (!items.isEmpty() && wait <= 2) {
            return null;
        }
        if (bot.movement().available() && !items.isEmpty() && wait<45) {
            if (nav.waitingForBridgeRecovery()) return null;
            var item=items.get(0);
            try {
                if (p.distanceTo(item)<=2.4 && Math.abs(item.getY()-p.getY())<=1.2) {
                    bot.movement().walkTo(item.getX(),item.getZ());
                    return null;
                }
                if (!nav.reach(item.blockPosition(),0)) return null;
                if (p.distanceTo(item)>0.7) bot.movement().walkTo(item.getX(),item.getZ());
                return null;
            } catch (IllegalStateException ex) {
                // Unreachable drop: don't abort the entire mining task; move on cleanly!
                nav.reset();
            }
        }
        nav.reset();
        int picked=task.collected()-priorPickups;
        // Some modded harvest handlers insert directly instead of spawning an entity.
        collected+=spawned.isEmpty()?Math.max(0,total(p)-before):picked;
        int left=items.stream().mapToInt(e->e.getItem().getCount()).sum();
        remaining+=left;
        boolean full=p.getInventory().getFreeSlot()<0 && items.stream().noneMatch(e->
            p.getInventory().getSlotWithRemainingSpace(e.getItem())>=0);
        if (broken>=count || full && left>0) {
            if (recovery && (collected<1 || count(p,name)<1)) throw new IllegalStateException("station_not_collected");
            var res = new LinkedHashMap<String,Object>();
            res.put("broken",broken);
            res.put("collected",collected);
            res.put("remainingDrops",remaining);
            res.put("inventoryFull",full);
            if (veinUsed) res.put("veinMined",true);
            return res;
        }
        gathering=false;
        at=null;
        task.target(null,0);
        return null;
    }

    public Object tick() {
        if (gathering) return collect();
        var level=p.level();
        if (at==null && down) {
            if (!p.onGround()) return null;
            var center=Vec3.atBottomCenterOf(p.blockPosition());
            if (center.subtract(p.position()).horizontalDistance()>0.18) {
                if (nav.waitingForBridgeRecovery()) return null;
                bot.movement().walkTo(center.x,center.z);
                return null;
            }
            bot.movement().stop();
            at=p.blockPosition().below();
            var floor=level.getBlockState(at.below());
            if (PathPlanner.dangerous(p,at.below()) || !floor.isFaceSturdy(level,at.below(),Direction.UP) || !floor.getFluidState().isEmpty())
                throw new IllegalStateException("unsafe_drop");
            for (var dir:Direction.values()) {
                var near=at.relative(dir);
                if (!level.hasChunkAt(near) || level.getFluidState(near).is(FluidTags.LAVA)) throw new IllegalStateException("unsafe_drop");
            }
        }
        if (at==null) {
            task.stage("locate");
            if (search==null) search=BlockPos.withinManhattan(p.blockPosition(),24,8,24).iterator();
            long end=System.nanoTime()+450_000;
            do {
                if (!search.hasNext()) throw new IllegalStateException("block_not_found:"+name);
                var v=search.next();
                if (level.hasChunkAt(v) && !skip.contains(v) && !v.equals(p.blockPosition().below()) && matches(level.getBlockState(v))) {
                    at=v.immutable();
                    search=null;
                    break;
                }
            } while (System.nanoTime()<end);
            if (at==null) return null;
        }
        if (!started) {
            task.target(at,0);
            if (!down) {
                BlockPos navGoal = at.getY() > p.blockPosition().getY() + 1
                    ? new BlockPos(at.getX(), Math.max(p.blockPosition().getY(), at.getY() - 2), at.getZ())
                    : at;
                try {
                    if (!p.canReach(at, 0) || !p.onGround() && !p.isInWater()) {
                        if (!nav.reach(navGoal, 2.6)) return null;
                    }
                } catch (IllegalStateException ex) {
                    boolean fatalNav = ex instanceof NavigationException navEx && navEx.isFatalBudget();
                    if (!recovery && !fatalNav && "path_blocked".equals(ex.getMessage()) && skip.size() < 48) {
                        skip.add(at);
                        at = null;
                        nav.reset();
                        return null;
                    }
                    throw ex;
                }
            }
            if (!level.hasChunkAt(at) || !p.canReach(at,0)) {
                if (!recovery && !down && skip.size() < 48) { skip.add(at); at = null; nav.reset(); return null; }
                throw new IllegalStateException("out_of_reach");
            }
            original=level.getBlockState(at);
            if (!down && !matches(original)) throw new IllegalStateException("block_changed");
            var hit=level.clip(new ClipContext(p.getEyePosition(),Vec3.atCenterOf(at),
                clipMode(original.getCollisionShape(level,at).isEmpty()),ClipContext.Fluid.NONE,p));
            if (!at.equals(hit.getBlockPos())) {
                if (recovery || down || skip.size()>=48) throw new IllegalStateException("path_blocked");
                skip.add(at); at=null; nav.reset(); return null;
            }
            if (!down && at.equals(p.blockPosition().below())) {
                if (!recovery && skip.size() < 48) { skip.add(at); at = null; nav.reset(); return null; }
                throw new IllegalStateException("unsafe_drop");
            }
            face=hit.getDirection();
            choose(original);
            before=total(p);
            priorPickups=task.collected();
            oldDrops.clear();
            for (var entity:drops()) oldDrops.add(entity.getId());
            task.stage("break");
            bot.movement().lookAt(at.getX()+0.5,at.getY()+0.5,at.getZ()+0.5);
            miningLevel=p.serverLevel();
            started=true;
            ticks=0;
            action(Action.START_DESTROY_BLOCK);
        }
        if (!p.canReach(at,0)) throw new IllegalStateException("out_of_reach");
        if (ticks%5==0) bot.movement().swing();
        float progress=original.getDestroyProgress(p,level,at);
        double fraction=Math.min(1,progress*++ticks);
        task.target(at,fraction);
        int brokeThisStep = 1;
        if (level.getBlockState(at).is(original.getBlock())) {
            if (tooSlow(progress,ticks)) {
                close();
                throw new IllegalStateException("tool_too_slow_or_required:"+name);
            }
            if (fraction<1) return null;
            boolean wantVein = vein && (count - broken) >= 2 && FtbUltimineCompat.isAvailable();
            boolean ultActive = false;
            List<BlockPos> ultPositions = List.of();
            if (wantVein) {
                bot.movement().lookAt(at.getX()+0.5,at.getY()+0.5,at.getZ()+0.5);
                ultActive = FtbUltimineCompat.begin(p);
            }
            try {
                action(Action.STOP_DESTROY_BLOCK);
            } finally {
                if (ultActive) ultPositions = FtbUltimineCompat.end(p);
            }
            if (level.getBlockState(at).is(original.getBlock())) {
                if (ticks>20 && ticks*progress>1.5) throw new IllegalStateException("break_denied");
                return null;
            }
            if (ultPositions.size() > 1) {
                int cleared = 0;
                for (BlockPos bp : ultPositions) {
                    if (!level.getBlockState(bp).is(original.getBlock())) cleared++;
                }
                if (cleared > 1) {
                    brokeThisStep = cleared;
                    veinUsed = true;
                }
            }
        }
        started=false;
        spawned.clear();
        int spawnedCount = 0;
        for (var entity:drops()) if (!oldDrops.contains(entity.getId())) {
            task.trackDrop(entity.getId());
            spawned.add(entity);
            spawnedCount += Math.max(1, entity.getItem().getCount());
        }
        int invDelta = Math.max(0, total(p) - before);
        if (vein && (spawnedCount > 1 || invDelta > 1) && brokeThisStep == 1) {
            // FTB Ultimine clears its internal cache before returning from blockBroken; infer vein harvest from spawned drops / direct pickups.
            brokeThisStep = Math.max(spawnedCount, invDelta);
            veinUsed = true;
        }
        gathering=true;
        wait=0;
        broken += brokeThisStep;
        task.progress=Math.min(1.0,(double)broken/count);
        task.target(null,0);
        return null;
    }
    public void close() {
        FtbUltimineCompat.end(p);
        if (!started) return;
        started=false;
        if (p.serverLevel()==miningLevel && !p.hasDisconnected()) action(Action.ABORT_DESTROY_BLOCK);
    }
}
