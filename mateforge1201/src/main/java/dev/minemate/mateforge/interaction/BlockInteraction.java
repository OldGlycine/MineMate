package dev.minemate.mateforge.interaction;

import dev.minemate.mateforge.control.ControlTarget;
import dev.minemate.mateforge.movement.MovementController;
import dev.minemate.mateforge.movement.NavigationService;
import dev.minemate.mateforge.task.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.*;
import java.util.*;
import java.util.function.Predicate;
import static dev.minemate.mateforge.interaction.ItemsAccess.*;

public final class BlockInteraction implements Skill {
    private final ControlTarget bot;
    private final MateTask task;
    private final NavigationService nav;
    public BlockInteraction(ControlTarget bot,MateTask task,NavigationService nav) {
        this.bot=bot; this.task=task; this.nav=nav;
    }
    public static BlockPos find(ServerPlayer p,int radius,Predicate<BlockState> match) {
        for (var at:BlockPos.withinManhattan(p.blockPosition(),radius,Math.min(radius,5),radius)) {
            if (p.level().hasChunkAt(at) && match.test(p.level().getBlockState(at))) return at.immutable();
        }
        return null;
    }
    /** Fast chunk-palette-accelerated universal block/fluid lookup up to 128 blocks across loaded chunks. */
    public static Map<String,Object> findBlocks(ServerPlayer p,String query,int radius,int limit) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) throw new IllegalArgumentException("missing_block");
        int r = Math.max(1, Math.min(128, radius));
        int yr = Math.min(r, 48);
        int lim = Math.max(1, Math.min(16, limit));
        var origin = p.blockPosition();
        var level = p.level();
        int rSq = r * r;
        int minY = Math.max(level.getMinBuildHeight(), origin.getY() - yr);
        int maxY = Math.min(level.getMaxBuildHeight() - 1, origin.getY() + yr);
        int minSec = level.getSectionIndex(minY);
        int maxSec = level.getSectionIndex(maxY);
        int originCx = origin.getX() >> 4;
        int originCz = origin.getZ() >> 4;
        int maxChunkR = (r >> 4) + 1;

        Predicate<BlockState> stateMatch = state -> {
            if (state.isAir()) return false;
            var key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            String fullId = key.toString().toLowerCase(Locale.ROOT);
            String path = key.getPath().toLowerCase(Locale.ROOT);
            return fullId.equals(q) || path.equals(q) || fullId.contains(q) || path.contains(q);
        };

        boolean playerOnSurface = level.canSeeSky(origin) || level.canSeeSky(origin.above());
        var matches = new ArrayList<Map<String,Object>>();
        var fallbackSurfaceOrUnderground = new ArrayList<Map<String,Object>>();
        var fallbackFluid = new ArrayList<Map<String,Object>>();
        int maxCollect = Math.max(lim * 24, 96);

        outer:
        for (int ring = 0; ring <= maxChunkR; ring++) {
            for (int dcx = -ring; dcx <= ring; dcx++) {
                for (int dcz = -ring; dcz <= ring; dcz++) {
                    if (Math.max(Math.abs(dcx), Math.abs(dcz)) != ring) continue;
                    int cx = originCx + dcx;
                    int cz = originCz + dcz;
                    LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                    if (chunk == null) continue;
                    var sections = chunk.getSections();
                    int baseX = cx << 4;
                    int baseZ = cz << 4;
                    for (int si = maxSec; si >= minSec; si--) {
                        if (si < 0 || si >= sections.length) continue;
                        var sec = sections[si];
                        if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(stateMatch)) continue;
                        int baseY = level.getSectionYFromSectionIndex(si) << 4;
                        int yLo = Math.max(0, minY - baseY);
                        int yHi = Math.min(15, maxY - baseY);
                        for (int ly = yHi; ly >= yLo; ly--) {
                            int wy = baseY + ly;
                            int dy = wy - origin.getY();
                            int dySq = dy * dy;
                            for (int lx = 0; lx < 16; lx++) {
                                int wx = baseX + lx;
                                int dx = wx - origin.getX();
                                int dxSq = dx * dx;
                                if (dxSq + dySq > rSq) continue;
                                for (int lz = 0; lz < 16; lz++) {
                                    int wz = baseZ + lz;
                                    int dz = wz - origin.getZ();
                                    int dSq = dxSq + dySq + dz * dz;
                                    if (dSq > rSq) continue;
                                    var state = sec.getBlockState(lx, ly, lz);
                                    if (!stateMatch.test(state)) continue;
                                    var key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
                                    double dist = Math.sqrt(dSq);
                                    var fluid = state.getFluidState();
                                    boolean sky = level.canSeeSky(new BlockPos(wx, wy + 1, wz));
                                    var entry = new LinkedHashMap<String,Object>();
                                    entry.put("x", wx);
                                    entry.put("y", wy);
                                    entry.put("z", wz);
                                    entry.put("id", key.toString());
                                    entry.put("dist", Math.round(dist * 10.0) / 10.0);
                                    entry.put("sky", sky);
                                    if (!fluid.isEmpty()) {
                                        entry.put("source", fluid.isSource());
                                        if (fluid.isSource()) {
                                            if (!playerOnSurface || sky) matches.add(entry);
                                            else if (fallbackSurfaceOrUnderground.size() < lim * 8) fallbackSurfaceOrUnderground.add(entry);
                                        } else if (fallbackFluid.size() < lim * 4) {
                                            fallbackFluid.add(entry);
                                        }
                                    } else {
                                        if (!playerOnSurface || sky) matches.add(entry);
                                        else if (fallbackSurfaceOrUnderground.size() < lim * 8) fallbackSurfaceOrUnderground.add(entry);
                                    }
                                    if (matches.size() >= maxCollect) break outer;
                                }
                            }
                        }
                    }
                }
            }
            // Once we have found plenty of preferred (surface/source) matches in inner rings, stop scanning outer rings.
            if (matches.size() >= lim * 8) break;
        }
        if (matches.isEmpty()) matches.addAll(fallbackSurfaceOrUnderground);
        if (matches.isEmpty()) matches.addAll(fallbackFluid);
        matches.sort(Comparator.comparingDouble(m -> ((Number) m.get("dist")).doubleValue()));
        // Prefer spatially diverse candidates (>= 4 blocks apart) so callers see multiple veins/shores instead of clumped blocks!
        var out = new ArrayList<Map<String,Object>>(lim);
        var deferred = new ArrayList<Map<String,Object>>();
        for (var cand : matches) {
            if (out.size() >= lim) break;
            int cx = ((Number) cand.get("x")).intValue();
            int cy = ((Number) cand.get("y")).intValue();
            int cz = ((Number) cand.get("z")).intValue();
            boolean farEnough = true;
            for (var chosen : out) {
                int dx = cx - ((Number) chosen.get("x")).intValue();
                int dy = cy - ((Number) chosen.get("y")).intValue();
                int dz = cz - ((Number) chosen.get("z")).intValue();
                if (dx * dx + dy * dy + dz * dz < 16) {
                    farEnough = false;
                    break;
                }
            }
            if (farEnough) out.add(cand);
            else deferred.add(cand);
        }
        for (var cand : deferred) {
            if (out.size() >= lim) break;
            out.add(cand);
        }
        return Map.of("ok", true, "query", q, "radius", r, "max_radius", 128, "found", !out.isEmpty(), "blocks", out);
    }

    /** Fast universal entity lookup up to 128 blocks across loaded chunks (villagers, mobs, players, drops, modded entities). */
    public static Map<String,Object> findEntities(ServerPlayer p,String query,int radius,int limit) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        int r = Math.max(1, Math.min(128, radius));
        int lim = Math.max(1, Math.min(24, limit));
        var level = p.level();
        var list = level.getEntities(p, p.getBoundingBox().inflate(r), e -> {
            if (!e.isAlive() || e == p) return false;
            if (q.isEmpty()) return true;
            String typeId = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().toLowerCase(Locale.ROOT);
            String name = e.getName().getString().toLowerCase(Locale.ROOT);
            return typeId.equals(q) || typeId.contains(q) || name.contains(q);
        });
        list.sort(Comparator.comparingDouble(p::distanceToSqr));
        var out = new ArrayList<Map<String,Object>>(Math.min(lim, list.size()));
        for (Entity e : list) {
            if (out.size() >= lim) break;
            var entry = new LinkedHashMap<String,Object>();
            entry.put("id", e.getId());
            entry.put("type", BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString());
            entry.put("name", e.getName().getString());
            entry.put("x", Math.round(e.getX() * 10.0) / 10.0);
            entry.put("y", Math.round(e.getY() * 10.0) / 10.0);
            entry.put("z", Math.round(e.getZ() * 10.0) / 10.0);
            entry.put("dist", Math.round(p.distanceTo(e) * 10.0) / 10.0);
            out.add(entry);
        }
        return Map.of("ok", true, "query", q, "radius", r, "count", out.size(), "entities", out);
    }
    static void slot(List<Object> slots,int i,ItemStack stack) {
        if (!stack.isEmpty()) slots.add(Map.of("slot",i,"item",shortName(stack),"count",stack.getCount(),"damage",stack.getDamageValue()));
    }
    public static Map<String,Object> inspect(ServerPlayer p,BlockPos at) {
        var level=p.level();
        if (!level.hasChunkAt(at) || level.isOutsideBuildHeight(at)) throw new IllegalArgumentException("unloaded_block");
        var state=level.getBlockState(at);
        var entity=level.getBlockEntity(at);
        var data=new LinkedHashMap<String,Object>();
        var properties=new TreeMap<String,String>();
        state.getValues().forEach((k,v)->properties.put(k.getName(),v.toString()));
        data.put("ok",true);
        data.put("id",BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
        data.put("properties",properties);
        var fluidState=state.getFluidState();
        if (!fluidState.isEmpty()) {
            data.put("fluid",Map.of(
                "id",BuiltInRegistries.FLUID.getKey(fluidState.getType()).toString(),
                "source",fluidState.isSource(),
                "amount",fluidState.getAmount()
            ));
        }
        data.put("facing",properties.get("facing"));
        data.put("hasBlockEntity",entity!=null);
        var slots=new ArrayList<Object>();
        var caps=new ArrayList<String>();
        data.put("blockEntityType",entity==null ? null : BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()).toString());
        data.put("caps",CapabilityScan.inspect(entity,caps,entity instanceof Container ? null : slots));
        data.put("menu",MenuAccess.summary(p));
        if (entity!=null) {
            try {
                if (entity instanceof Container c) {
                    for (int i=0;i<Math.min(CapabilityScan.MAX_SLOTS,c.getContainerSize());i++) slot(slots,i,c.getItem(i));
                }
            } catch (RuntimeException | LinkageError ex) { data.put("slots_error","capability_read_failed"); }
            if (entity instanceof AbstractFurnaceBlockEntity furnace) {
                var nbt=furnace.saveWithoutMetadata();
                data.put("furnace",Map.of("cookTime",nbt.getInt("CookTime"),"cookTimeTotal",nbt.getInt("CookTimeTotal"),
                    "burnTime",nbt.getInt("BurnTime")));
            }
        }
        data.put("slots",slots);
        data.put("capabilities",caps);
        return data;
    }
    public static void use(ControlTarget bot,BlockPos at,Direction face,boolean sneak) {
        var p=bot.player();
        var level=p.level();
        if (!level.hasChunkAt(at) || !p.canReach(at,0) || !level.mayInteract(p,at))
            throw new IllegalStateException("out_of_reach_or_protected");
        var state=level.getBlockState(at);
        var fluid=state.getFluidState();
        var stack=p.getMainHandItem();
        boolean emptyBucket=stack.getItem() instanceof BucketItem bi && bi.getFluid()==Fluids.EMPTY;
        if (emptyBucket && !fluid.isEmpty() && !fluid.isSource()) {
            throw new IllegalStateException("not_fluid_source");
        }
        var center=fluid.isEmpty() ? Vec3.atCenterOf(at) : new Vec3(at.getX()+0.5,at.getY()+0.88,at.getZ()+0.5);
        var hit=center.add(Vec3.atLowerCornerOf(face.getNormal()).scale(0.5));
        float aimYaw=MovementController.yaw(center.x-p.getX(),center.z-p.getZ());
        float aimPitch=Math.max(-90f,Math.min(90f,(float)Math.toDegrees(Math.atan2(p.getEyeY()-center.y,Math.hypot(center.x-p.getX(),center.z-p.getZ())))));
        p.setYRot(aimYaw);
        p.setYHeadRot(aimYaw);
        p.setXRot(aimPitch);
        bot.movement().lookAt(center.x,center.y,center.z);
        MenuAccess.prepareOpen(bot);
        boolean wasSneaking=p.isShiftKeyDown();
        p.setShiftKeyDown(sneak);
        try {
            var result=p.gameMode.useItemOn(p,level,stack,InteractionHand.MAIN_HAND,
                new BlockHitResult(hit,face,at,false));
            if (!result.consumesAction() && !stack.isEmpty()) {
                // Universal vanilla fallback for fluid/raycast item uses (e.g. BucketItem scooping water/lava, bottle filling, etc.)
                result=p.gameMode.useItem(p,level,stack,InteractionHand.MAIN_HAND);
            }
            if (!result.consumesAction() && emptyBucket && fluid.isSource()
                && state.getBlock() instanceof BucketPickup pickup && p.mayUseItemAt(at,face,stack)) {
                // Shore-edge / tall-grass occlusion fallback using exact Vanilla BucketPickup contract (same permission checks as BucketItem)
                var filled=pickup.pickupBlock(level,at,state);
                if (!filled.isEmpty()) {
                    var updated=ItemUtils.createFilledResult(stack,p,filled,false);
                    p.setItemInHand(InteractionHand.MAIN_HAND,updated);
                    pickup.getPickupSound(state).ifPresent(snd -> p.playSound(snd,1.0F,1.0F));
                    result=InteractionResult.sidedSuccess(false);
                }
            }
            if (!result.consumesAction()) throw new IllegalStateException("use_denied");
            bot.movement().swing();
            if (p.containerMenu!=p.inventoryMenu) {
                var provider=level.getBlockState(at).getMenuProvider(level,at);
                if (provider!=null) MenuAccess.title(p.containerMenu,provider.getDisplayName().getString());
            }
        } finally { p.setShiftKeyDown(wasSneaking); }
    }
    private static boolean space(ServerPlayer p,BlockPos at) {
        var level=p.level();
        return level.hasChunkAt(at) && level.isEmptyBlock(at) && level.getFluidState(at).isEmpty()
            && level.getBlockState(at.below()).isFaceSturdy(level,at.below(),Direction.UP)
            && level.getEntities(null,new AABB(at)).isEmpty() && p.canReach(at.below(),0);
    }
    public static BlockPos place(ControlTarget bot,String item,BlockPos at) {
        var p=bot.player();
        if (at==null) for (var v:BlockPos.withinManhattan(p.blockPosition(),3,0,3)) {
            if (space(p,v)) { at=v.immutable(); break; }
        }
        if (at==null || !p.level().hasChunkAt(at) || !p.level().getBlockState(at).canBeReplaced())
            throw new IllegalStateException("no_free_space");
        String q=item==null ? "" : item.trim().toLowerCase(Locale.ROOT);
        equip(p,s -> s.getItem() instanceof BlockItem && (id(s).equals(full(q)) || (!q.contains(":") && id(s).endsWith(":"+q))));
        var block=((BlockItem)p.getMainHandItem().getItem()).getBlock();
        RuntimeException lastErr=null;
        for (var dir:Direction.values()) {
            var support=at.relative(dir);
            if (!p.level().hasChunkAt(support) || p.level().getBlockState(support).canBeReplaced()) continue;
            try {
                use(bot,support,dir.getOpposite(),true);
                if (p.level().getBlockState(at).is(block) || !p.level().getBlockState(at).canBeReplaced()) return at;
            } catch (RuntimeException ex) {
                lastErr=ex;
            }
        }
        if (lastErr!=null) throw lastErr;
        throw new IllegalStateException("no_support");
    }
    static void requireFreeMenu(boolean busy) {
        if (busy) throw new IllegalStateException("menu_busy");
    }
    static BlockPos blockedHalf(BlockPos at,BlockPos connected,Predicate<BlockPos> blocked) {
        if (blocked.test(at)) return at;
        return connected!=null && blocked.test(connected) ? connected : null;
    }
    static void chestFeedback(ServerPlayer p,BlockPos at,Map<String,Object> result) {
        var level=p.level();
        var state=level.getBlockState(at);
        if (!(state.getBlock() instanceof ChestBlock)) return;
        BlockPos connected=state.getValue(ChestBlock.TYPE)==ChestType.SINGLE ? null
            : at.relative(ChestBlock.getConnectedDirection(state));
        var blocked=blockedHalf(at,connected,pos -> ChestBlock.isChestBlockedAt(level,pos));
        if (blocked!=null) {
            result.put("lid_blocked",true);
            result.put("lid_blocked_by",BuiltInRegistries.BLOCK.getKey(level.getBlockState(blocked.above()).getBlock()).toString());
        }
    }
    public Object tick() {
        if (task.tool.equals("use_block")) requireFreeMenu(bot.player().containerMenu!=bot.player().inventoryMenu);
        boolean place=task.tool.equals("place_block");
        BlockPos at=place && !task.args.has("x") && !task.args.has("y") && !task.args.has("z") ? null : task.position();
        task.target(at,0);
        if (place && at!=null && bot.player().getBoundingBox().intersects(new AABB(at))) {
            // Step 1 block aside when standing inside the exact target cell so block placement never collides with own body!
            var p=bot.player();
            for (var dir:Direction.Plane.HORIZONTAL) {
                var side=at.relative(dir);
                if (dev.minemate.mateforge.movement.PathPlanner.safe(p,side)) {
                    if (!nav.reach(side,0.6)) return null;
                    break;
                }
            }
        }
        if (at!=null) {
            var p=bot.player();
            if (place && at.getY() > p.blockPosition().getY() + 2) {
                // Target is elevated (e.g. high wall/pillar): walk to ground below it, then verify actual reach immediately!
                var baseGoal=new BlockPos(at.getX(),p.blockPosition().getY(),at.getZ());
                if (!p.canReach(at,0) && !nav.reachBlock(baseGoal,3)) return null;
                if (!p.canReach(at,0)) throw new IllegalStateException("out_of_reach");
            } else if (!nav.reachBlock(at,3)) return null;
        }
        task.stage(place?"place":"use");
        if (place) at=place(bot,task.str("block",""),at);
        else {
            String item=task.str("item","");
            if (!item.isBlank()) equip(bot.player(),s -> id(s).equals(full(item)));
            use(bot,at,Direction.valueOf(task.str("face","up").toUpperCase(Locale.ROOT)),
                Boolean.parseBoolean(task.str("sneak","false")));
        }
        var result=inspect(bot.player(),at);
        if (!place) chestFeedback(bot.player(),at,result);
        return result;
    }
}
