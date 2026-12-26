package dev.minemate.mateforge.quest.compat.ftb;

import java.lang.invoke.*;
import java.util.*;
import java.util.stream.Stream;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

/** Bind public API declarations once via MethodHandles (avoids resolving unrelated client-only GuiGraphics methods on dedicated servers). */
public final class FtbReflection {
    private static final String ROOT="dev.ftb.mods.ftbquests.quest.";
    private final Map<String,MethodHandle> handles=new HashMap<>();
    private final MethodHandle instance;
    final Class<?> choice,item;

    public static final class Unavailable extends RuntimeException {
        Unavailable(Throwable cause) { super(cause); }
    }
    private static Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(ROOT+name,false,FtbReflection.class.getClassLoader());
    }
    private void bind(MethodHandles.Lookup lookup,String key,Class<?> owner,String name,Class<?> ret,Class<?>... args)
        throws NoSuchMethodException, IllegalAccessException {
        handles.put(key,lookup.findVirtual(owner,name,MethodType.methodType(ret,args)));
    }
    private void bind(MethodHandles.Lookup lookup,Class<?> owner,String name,Class<?> ret,Class<?>... args)
        throws NoSuchMethodException, IllegalAccessException {
        bind(lookup,name,owner,name,ret,args);
    }
    FtbReflection() {
        try {
            var lookup=MethodHandles.publicLookup();
            var server=type("ServerQuestFile");
            var file=type("BaseQuestFile");
            var team=type("TeamData");
            var object=type("QuestObject");
            var base=type("QuestObjectBase");
            var chapter=type("Chapter");
            var quest=type("Quest");
            var task=type("task.Task");
            var reward=type("reward.Reward");
            var claimType=type("reward.RewardClaimType");
            var rewardType=type("reward.RewardType");
            var table=type("loot.RewardTable");
            var weighted=type("loot.WeightedReward");
            choice=type("reward.ChoiceReward");
            item=type("reward.ItemReward");
            instance=lookup.findStaticGetter(server,"INSTANCE",server);
            bind(lookup,server,"withPlayerContext",void.class,ServerPlayer.class,Runnable.class);
            bind(lookup,file,"getOrCreateTeamData",team,Entity.class);
            bind(lookup,file,"getAllChapters",List.class);
            bind(lookup,file,"getVisibleChapters",List.class,team);
            bind(lookup,file,"getReward",reward,long.class);
            bind(lookup,file,"getTask",task,long.class);
            bind(lookup,base,"getCodeString",String.class);
            bind(lookup,base,"getTitle",Component.class);
            bind(lookup,chapter,"getQuests",List.class);
            bind(lookup,object,"isVisible",boolean.class,team);
            bind(lookup,quest,"streamDependencies",Stream.class);
            bind(lookup,quest,"getTasks",Collection.class);
            bind(lookup,quest,"getRewards",Collection.class);
            bind(lookup,task,"getMaxProgress",long.class);
            bind(lookup,task,"submitTask",void.class,team,ServerPlayer.class);
            bind(lookup,team,"isLocked",boolean.class);
            bind(lookup,team,"isCompleted",boolean.class,object);
            bind(lookup,team,"isStarted",boolean.class,object);
            bind(lookup,team,"canStartTasks",boolean.class,quest);
            bind(lookup,team,"getProgress",long.class,task);
            bind(lookup,team,"isRewardBlocked",boolean.class,reward);
            bind(lookup,team,"isRewardClaimed",boolean.class,UUID.class,reward);
            bind(lookup,team,"getClaimType",claimType,UUID.class,reward);
            bind(lookup,claimType,"canClaim",boolean.class);
            bind(lookup,team,"claimReward",void.class,ServerPlayer.class,reward,boolean.class);
            bind(lookup,reward,"getType",rewardType);
            bind(lookup,rewardType,"getTypeId",ResourceLocation.class);
            bind(lookup,reward,"claim",void.class,ServerPlayer.class,boolean.class);
            bind(lookup,item,"getItem",ItemStack.class);
            bind(lookup,item,"getCount",int.class);
            bind(lookup,choice,"getTable",table);
            bind(lookup,table,"getWeightedRewards",List.class);
            bind(lookup,"selected",weighted,"getReward",reward);
            bind(lookup,"rewardQuest",reward,"getQuest",quest);
            bind(lookup,"taskQuest",task,"getQuest",quest);
        } catch (ReflectiveOperationException | LinkageError ex) { throw new Unavailable(ex); }
    }
    Object file() {
        try {
            Object file=instance.invoke();
            if (file==null) throw new Unavailable(new IllegalStateException("quest_file_not_ready"));
            return file;
        } catch (Throwable e) {
            if (e instanceof Error err && !(err instanceof LinkageError)) throw err;
            throw new Unavailable(e);
        }
    }
    Object call(Object target,String method,Object... args) {
        try {
            var list=new ArrayList<>(args.length+1);
            list.add(target);
            Collections.addAll(list,args);
            return handles.get(method).invokeWithArguments(list);
        } catch (Throwable e) {
            if (e instanceof Error err && !(err instanceof LinkageError)) throw err;
            throw new Unavailable(e);
        }
    }
    boolean flag(Object target,String method,Object... args) { return (boolean)call(target,method,args); }
    Collection<?> members(Object target,String method,Object... args) {
        return (Collection<?>)call(target,method,args);
    }
}
