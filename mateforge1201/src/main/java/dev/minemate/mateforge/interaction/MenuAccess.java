package dev.minemate.mateforge.interaction;

import dev.minemate.mateforge.control.*;
import dev.minemate.mateforge.task.MateTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import java.util.*;
import java.util.function.Predicate;

/** All writes use native PICKUP clicks on the server thread. */
public final class MenuAccess {
    private static final int MAX_SLOTS=512;
    private static final Map<AbstractContainerMenu,String> TITLES=new WeakHashMap<>();
    private static final Map<AbstractContainerMenu,Observation> OBSERVED=new WeakHashMap<>();
    private record Observation(int container,int state,List<ItemStack> stacks) {}

    public final AbstractContainerMenu menu;
    private final ServerPlayer p;
    private final LdMenu ld;
    private final int container;

    public MenuAccess(ServerPlayer p) { this(p,false); }
    private MenuAccess(ServerPlayer p,boolean readOnly) {
        this.p=p;
        menu=p.containerMenu;
        container=menu.containerId;
        ld=LdMenu.adapt(menu);
        valid();
        if (!readOnly && !menu.getCarried().isEmpty()) throw new IllegalStateException("cursor_busy");
    }
    static void title(AbstractContainerMenu menu,String title) { TITLES.put(menu,title); }
    public static void prepareOpen(ControlTarget target) {
        var player=target.player();
        if (!player.containerMenu.getCarried().isEmpty()) throw new IllegalStateException("cursor_busy");
        if (player.containerMenu==player.inventoryMenu) return;
        if (target instanceof TakeoverTarget) throw new IllegalStateException("menu_busy");
        player.closeContainer();
    }
    public void valid() {
        if (p.containerMenu!=menu || menu.containerId!=container || !menu.stillValid(p))
            throw new IllegalStateException("menu_closed");
        if (ld!=null) ld.validate();
    }
    private boolean ghost(Slot slot) { return ld!=null && ld.ghost(slot); }
    static String role(boolean player,boolean ghost) { return ghost ? "ghost" : player ? "player" : "machine"; }
    static void guard(boolean ghost,boolean active) {
        if (ghost || !active) throw new IllegalStateException(ghost ? "ghost_slot" : "inactive_slot");
    }
    private Slot checked(int index) {
        valid();
        if (index<0 || index>=menu.slots.size()) throw new IllegalArgumentException("invalid_slot");
        Slot s=menu.getSlot(index);
        guard(ghost(s),s.index==index && s.isActive());
        return s;
    }
    private void click(int index,int button) {
        checked(index);
        menu.clicked(index,button,ClickType.PICKUP,p);
    }
    public int inventory(int index) { return menu.findSlot(p.getInventory(),index).orElseThrow(); }
    public boolean playerSlot(Slot slot) {
        return (slot.container==p.getInventory() && slot.getContainerSlot()>=0 && slot.getContainerSlot()<36)
            || (ld!=null && ld.player(slot));
    }
    public static Map<String,Object> summary(ServerPlayer p) {
        if (p.containerMenu==p.inventoryMenu) return null;
        try { return new MenuAccess(p,true).describe(); }
        catch (RuntimeException | LinkageError e) { return Map.of("error","menu_unavailable"); }
    }
    private Map<String,Object> describe() {
        valid();
        menu.broadcastChanges();
        var rows=new ArrayList<Map<String,Object>>();
        var stacks=new ArrayList<ItemStack>();
        for (int i=0;i<Math.min(MAX_SLOTS,menu.slots.size());i++) {
            var slot=menu.getSlot(i);
            var stack=slot.getItem();
            stacks.add(stack.copy());
            boolean phantom=ghost(slot);
            boolean writable=!phantom && slot.isActive() && !(slot instanceof ResultSlot) && !(slot instanceof FurnaceResultSlot)
                && (stack.isEmpty() || slot.mayPlace(stack));
            rows.add(Map.of("i",i,"role",role(playerSlot(slot),phantom),"writable",writable,
                "item",stack.isEmpty() ? "" : ItemsAccess.id(stack),"count",stack.getCount(),
                "max_stack",stack.isEmpty() ? slot.getMaxStackSize() : slot.getMaxStackSize(stack)));
        }
        OBSERVED.put(menu,new Observation(container,menu.getStateId(),stacks));
        return Map.of("container_id",container,"state_id",menu.getStateId(),"slots",rows,"cursor_empty",menu.getCarried().isEmpty(),
            "title",TITLES.getOrDefault(menu,menu.getClass().getSimpleName()),"truncated",rows.size()<menu.slots.size());
    }
    static boolean sameObserved(ItemStack a, ItemStack b) {
        if (a.isEmpty() && b.isEmpty()) return true;
        if (a.isEmpty() || b.isEmpty()) return false;
        return a.is(b.getItem()) && a.getCount() == b.getCount();
    }
    static void version(int expectedId,int expectedState,int actualId,int actualState) {
        if (expectedId!=actualId || expectedState!=actualState) throw new IllegalStateException("stale_menu");
    }
    private void verify(MateTask t) {
        if (t.tool.equals("close_menu")) {
            // Explicit close_menu validates explicit container_id/state_id if supplied, but never fails solely because a
            // running machine (e.g. active furnace/boiler) ticked its progress bar and bumped state_id!
            if (t.args.has("container_id") || t.args.has("state_id")) {
                int expCid = t.args.has("container_id") ? Integer.parseInt(t.str("container_id", "")) : container;
                int expSid = t.args.has("state_id") ? Integer.parseInt(t.str("state_id", "")) : menu.getStateId();
                version(expCid, expSid, container, menu.getStateId());
            }
            return;
        }
        var previous=OBSERVED.get(menu);
        if (previous==null) throw new IllegalStateException("inspect_menu_first");
        version(previous.container,previous.state,container,menu.getStateId());
        version(Integer.parseInt(t.str("container_id",""+previous.container)),
            Integer.parseInt(t.str("state_id",""+previous.state)),container,menu.getStateId());
        if (previous.stacks.size()!=menu.slots.size()) throw new IllegalStateException("menu_size_changed_or_too_large");
        for (int i=0;i<menu.slots.size();i++)
            if (!sameObserved(previous.stacks.get(i),menu.getSlot(i).getItem()))
                throw new IllegalStateException("slot_changed");
    }
    public static Map<String,Object> execute(ServerPlayer p,MateTask t) {
        if (t.tool.equals("close_menu") && p.containerMenu==p.inventoryMenu && ControlFrame.isScreenOpen(p.getUUID())) {
            ControlFrame.requestCloseScreen();
            return Map.of("ok",true,"closed",true,"client_screen_closed",true);
        }
        var a=new MenuAccess(p,t.tool.equals("inspect_menu"));
        if (t.tool.equals("inspect_menu")) return Map.of("ok",true,"menu",a.describe());
        if (a.menu==p.inventoryMenu) throw new IllegalStateException("no_open_menu");
        a.verify(t);
        if (t.tool.equals("close_menu")) {
            a.close();
            ControlFrame.requestCloseScreen();
            return Map.of("ok",true,"closed",true);
        }
        if (p.isSpectator()) throw new IllegalStateException("spectator");
        boolean store=switch (t.str("direction","")) {
            case "to_container" -> true;
            case "to_player" -> false;
            default -> throw new IllegalArgumentException("invalid_direction");
        };
        int machine=slotArg(t,"slot",-1);
        int from=slotArg(t,"from_slot",store ? -1 : machine);
        int to=slotArg(t,"to_slot",store ? machine : -1);
        int count=Integer.parseInt(t.str("count","64"));
        String item=t.str("item","");
        if (count<=0 || count>4096 || machine>=0 && machine!=(store ? to : from))
            throw new IllegalArgumentException("invalid_transfer");
        if (from>=0) {
            var source=a.checked(from);
            if (a.playerSlot(source)!=store || !source.hasItem() ||
                !item.isEmpty() && !ItemsAccess.id(source.getItem()).equals(ItemsAccess.full(item)))
                throw new IllegalArgumentException("source_mismatch");
        }
        if (to>=0 && a.playerSlot(a.checked(to))==store) throw new IllegalArgumentException("destination_mismatch");
        int moved=a.transfer(s -> (from<0 || s.index==from) && a.playerSlot(s)==store,
            s -> (to<0 || s.index==to) && a.playerSlot(s)!=store,
            s -> item.isEmpty() || ItemsAccess.id(s).equals(ItemsAccess.full(item)),count);
        if (moved==0) throw new IllegalStateException("nothing_transferred");
        return Map.of("ok",true,"moved",moved,"menu",a.describe());
    }
    private static int slotArg(MateTask t,String key,int fallback) {
        if (!t.args.has(key)) return fallback;
        int index=Integer.parseInt(t.str(key,""));
        if (index<0) throw new IllegalArgumentException("invalid_slot");
        return index;
    }
    private int room(Slot slot,ItemStack s) {
        if (!slot.isActive() || ghost(slot) || !slot.mayPlace(s)
            || slot.hasItem() && !ItemStack.isSameItemSameTags(s,slot.getItem())) return 0;
        return Math.max(0,Math.min(slot.getMaxStackSize(s),s.getMaxStackSize())-slot.getItem().getCount());
    }
    private void deposit(Predicate<Slot> target) {
        for (boolean occupied:new boolean[]{true,false}) for (var slot:menu.slots) {
            var carried=menu.getCarried();
            if (carried.isEmpty()) return;
            if (slot.hasItem()==occupied && target.test(slot) && room(slot,carried)>0) click(slot.index,0);
        }
        if (!menu.getCarried().isEmpty()) throw new IllegalStateException("inventory_full");
    }
    public void take(int index) {
        var source=checked(index);
        var stack=source.getItem().copy();
        int capacity=menu.slots.stream().filter(this::playerSlot).mapToInt(s -> room(s,stack)).sum();
        if (!menu.getCarried().isEmpty() || !source.mayPickup(p) || stack.isEmpty() || capacity<stack.getCount())
            throw new IllegalStateException("cannot_take_result");
        try {
            click(index,0);
            if (!ItemStack.matches(stack,menu.getCarried())) throw new IllegalStateException("pickup_denied");
            deposit(this::playerSlot);
        } finally { sync(source); }
    }
    private void sync(Slot source) {
        if (menu!=p.containerMenu) return;
        try {
            var cursor=menu.getCarried();
            if (!cursor.isEmpty() && room(source,cursor)>=cursor.getCount()) click(source.index,0);
            if (!menu.getCarried().isEmpty()) deposit(this::playerSlot);
        } finally { menu.broadcastChanges(); }
    }
    static void amount(int total,int n,boolean returnable) {
        if (n<=0 || n>total || n<total && !returnable) throw new IllegalStateException("unsafe_partial_transfer");
    }
    static boolean conserved(int source,int dest,int afterSource,int afterDest,int moved,int cursor) {
        return cursor==0 && afterSource==source-moved && afterDest==dest+moved;
    }
    public void move(int from,int to,int n) {
        Slot src=checked(from), dst=checked(to);
        var original=src.getItem().copy();
        int before=dst.getItem().getCount();
        amount(original.getCount(),n,src.mayPlace(original));
        if (p.isSpectator() || src==dst || src instanceof ResultSlot || !menu.getCarried().isEmpty()
            || !src.mayPickup(p) || room(dst,original)<n) throw new IllegalStateException("transfer_denied");
        try {
            click(from,0);
            if (!ItemStack.matches(menu.getCarried(),original)) throw new IllegalStateException("pickup_mismatch");
            if (room(dst,original)<n || dst.getItem().getCount()!=before)
                throw new IllegalStateException("destination_changed");
            if (original.getCount()==n) click(to,0);
            else for (int i=0;i<n;i++) {
                if (menu.getCarried().getCount()!=original.getCount()-i || room(dst,original)<1)
                    throw new IllegalStateException("transfer_interrupted");
                click(to,1);
            }
            if (!menu.getCarried().isEmpty() && room(src,menu.getCarried())>=menu.getCarried().getCount()) click(from,0);
            if (!conserved(original.getCount(),before,src.getItem().getCount(),dst.getItem().getCount(),n,menu.getCarried().getCount())
                || !ItemStack.isSameItemSameTags(original,dst.getItem())
                || src.hasItem() && !ItemStack.isSameItemSameTags(original,src.getItem()))
                throw new IllegalStateException("transfer_mismatch");
        } finally { sync(src); }
    }
    public int transfer(Predicate<Slot> source,Predicate<Slot> target,Predicate<ItemStack> match,int wanted) {
        int moved=0;
        for (var src:menu.slots) {
            if (moved==wanted) break;
            if (!source.test(src) || ghost(src) || !src.isActive() || !src.hasItem()
                || !match.test(src.getItem()) || !src.mayPickup(p)) continue;
            for (var dst:menu.slots) {
                if (!src.hasItem() || moved==wanted || !match.test(src.getItem())) break;
                if (!target.test(dst)) continue;
                int n=Math.min(wanted-moved,Math.min(src.getItem().getCount(),room(dst,src.getItem())));
                if (n>0) { move(src.index,dst.index,n); moved+=n; }
            }
        }
        return moved;
    }
    public void clearGrid(int size) {
        for (int i=1;i<=size;i++) if (menu.getSlot(i).hasItem()) take(i);
    }
    public void close() {
        if (menu!=p.containerMenu || !menu.getCarried().isEmpty()) return;
        try {
            menu.broadcastChanges();
        } finally {
            OBSERVED.remove(menu);
            if (p.containerMenu==menu && menu!=p.inventoryMenu) p.closeContainer();
        }
    }
}
