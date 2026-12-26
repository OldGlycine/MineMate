package dev.minemate.mateforge.interaction;

import dev.minemate.mateforge.control.ControlTarget;
import dev.minemate.mateforge.movement.NavigationService;
import dev.minemate.mateforge.task.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;

import java.util.*;
import static dev.minemate.mateforge.interaction.ItemsAccess.*;

public final class CombatAndNeeds implements Skill {
    private final ControlTarget bot;
    private final ServerPlayer p;
    private final MateTask task;
    private final NavigationService nav;
    private Mob mob;
    private boolean eating,attacked;
    private int before,age,dropId=-1,dropTicks;
    private final Set<Integer> skipDrops=new HashSet<>();
    public CombatAndNeeds(ControlTarget bot,MateTask task,NavigationService nav) {
        this.bot=bot; this.p=bot.player(); this.task=task; this.nav=nav;
        before=total(p);
    }
    private Object pickup() {
        task.stage("pickup");
        if (nav.waitingForBridgeRecovery()) return null;
        var drop=p.level().getEntitiesOfClass(ItemEntity.class,p.getBoundingBox().inflate(10),
                e -> e.isAlive() && !skipDrops.contains(e.getId()) &&
                    (p.getInventory().getFreeSlot()>=0 || p.getInventory().getSlotWithRemainingSpace(e.getItem())>=0))
            .stream().min(Comparator.comparingDouble(p::distanceToSqr)).orElse(null);
        if (drop==null || ++age>140) {
            nav.reset();
            return Map.of("collected",total(p)-before,"attacked",attacked);
        }
        if (drop.getId()!=dropId) {
            dropId=drop.getId();
            dropTicks=0;
        }
        if (++dropTicks>40) {
            skipDrops.add(drop.getId());
            nav.reset();
            dropId=-1;
            return null;
        }
        try {
            if (p.distanceTo(drop)<=2.2 && Math.abs(drop.getY()-p.getY())<=1.2) {
                bot.movement().walkTo(drop.getX(),drop.getZ());
            } else if (nav.reach(drop.blockPosition(),0)) {
                bot.movement().walkTo(drop.getX(),drop.getZ());
            }
        } catch (IllegalStateException ex) {
            skipDrops.add(drop.getId());
            nav.reset();
            dropId=-1;
        }
        return null;
    }
    private Object attack() {
        if (mob==null) {
            String type=task.str("mob_type",task.str("mob","hostile"));
            mob=p.level().getEntitiesOfClass(Mob.class,p.getBoundingBox().inflate(24),e -> e.isAlive() &&
                (Set.of("hostile","enemy","").contains(type)? e instanceof Enemy :
                BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().equals(full(type))))
                .stream().min(Comparator.comparingDouble(p::distanceToSqr)).orElseThrow();
            double best=0;
            int slot=p.getInventory().selected;
            for (int i=0;i<36;i++) {
                var attrs=p.getInventory().getItem(i).getAttributeModifiers(EquipmentSlot.MAINHAND);
                double damage=attrs.get(Attributes.ATTACK_DAMAGE).stream().mapToDouble(a->a.getAmount()).sum();
                if (damage>best) { slot=i; best=damage; }
            }
            select(p,slot);
        }
        if (!mob.isAlive()) return pickup();
        if (!p.hasLineOfSight(mob) || !p.canReach(mob, 0)) {
            if (!nav.reach(mob.blockPosition(), 1)) return null;
            if (!p.hasLineOfSight(mob) || !p.canReach(mob, 0)) {
                if (!nav.reach(mob.blockPosition(), 0)) return null;
                if (!p.hasLineOfSight(mob) || !p.canReach(mob, 0)) throw new IllegalStateException("out_of_reach");
            }
        }
        task.stage("attack");
        bot.movement().lookAt(mob.getX(),mob.getEyeY(),mob.getZ());
        if (p.getAttackStrengthScale(0)<1) return null;
        p.attack(mob);
        bot.movement().swing();
        attacked=true;
        return Boolean.parseBoolean(task.str("kill","true")) ? null : Map.of("attacked",true);
    }
    static EquipmentSlot equipmentSlot(ItemStack stack) {
        var equipable=Equipable.get(stack);
        return equipmentSlot(equipable==null ? null : equipable.getEquipmentSlot(),stack.getItem() instanceof ShieldItem);
    }
    static EquipmentSlot equipmentSlot(EquipmentSlot declared,boolean shield) {
        if (shield) return EquipmentSlot.OFFHAND;
        return declared!=null && declared.getType()==EquipmentSlot.Type.ARMOR ? declared : EquipmentSlot.MAINHAND;
    }
    static <T> void swapEquipment(List<T> inventory,int source,T worn,java.util.function.Consumer<T> wear) {
        T selected=inventory.get(source);
        wear.accept(selected);
        inventory.set(source,worn);
    }
    private Map<String,Object> equipWorn() {
        var selected=p.getMainHandItem();
        var slot=equipmentSlot(selected);
        String name=shortName(selected);
        if (slot!=EquipmentSlot.MAINHAND) {
            var worn=p.getItemBySlot(slot);
            // Single equipment items swap into the vacated inventory slot, even when full.
            var one=selected.copyWithCount(1);
            if (selected.getCount()>1 && !worn.isEmpty() && p.getInventory().getFreeSlot()<0)
                throw new IllegalStateException("inventory_full");
            if (selected.getCount()==1) {
                swapEquipment(p.getInventory().items,p.getInventory().selected,worn,stack -> p.setItemSlot(slot,stack));
            } else {
                selected.shrink(1);
                if (!worn.isEmpty()) p.getInventory().add(worn);
                p.setItemSlot(slot,one);
            }
            p.getInventory().setChanged();
            p.inventoryMenu.broadcastChanges();
        }
        return Map.of("equipped",name,"slot",slot.getName());
    }
    public Object tick() {
        switch (task.tool) {
            case "attack_nearest": return attack();
            case "pickup": return pickup();
            case "sleep":
                var bed=BlockInteraction.find(p,12,s->s.is(BlockTags.BEDS));
                if (bed==null || !p.level().dimensionType().bedWorks()) throw new IllegalStateException("no_safe_bed");
                if (!nav.reach(bed,2)) return null;
                BlockInteraction.use(bot,bed,Direction.UP,false);
                if (!p.isSleeping()) throw new IllegalStateException("cannot_sleep");
                return Map.of("sleeping",true);
            default:
                if (eating) return p.isUsingItem()?null:Map.of("ate",true);
                String name=task.str("item","");
                String mode=task.str("mode","auto");
                boolean eat=mode.equals("eat") || mode.equals("auto") && name.isBlank();
                equip(p,s -> (name.isBlank() || id(s).equals(full(name))) && (!eat || s.isEdible()));
                if (!eat) return equipWorn();
                if (!p.gameMode.useItem(p,p.level(),p.getMainHandItem(),InteractionHand.MAIN_HAND).consumesAction())
                    throw new IllegalStateException("cannot_eat");
                eating=true;
                return null;
        }
    }
    public void close() { if (eating && p.isUsingItem()) p.stopUsingItem(); }
}
