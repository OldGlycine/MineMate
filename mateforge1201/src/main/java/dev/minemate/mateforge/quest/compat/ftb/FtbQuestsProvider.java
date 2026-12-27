package dev.minemate.mateforge.quest.compat.ftb;

import dev.minemate.mateforge.interaction.ItemsAccess;
import dev.minemate.mateforge.quest.QuestProvider;
import dev.minemate.mateforge.task.MateTask;
import java.util.*;
import java.util.stream.Stream;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class FtbQuestsProvider implements QuestProvider {
    private final FtbReflection api=new FtbReflection();

    static long parseId(String id) {
        if (!id.matches("[0-9a-fA-F]{16}")) throw new IllegalArgumentException("invalid_quest_object_id");
        return Long.parseUnsignedLong(id,16);
    }
    private String id(Object value) { return (String)api.call(value,"getCodeString"); }
    private String title(Object value) {
        try { return ((Component)api.call(value,"getTitle")).getString(); }
        catch (FtbReflection.Unavailable ex) { return id(value); }
    }
    private List<String> dependencies(Object quest) {
        try (var stream=(Stream<?>)api.call(quest,"streamDependencies")) {
            return stream.map(this::id).toList();
        }
    }

    static boolean eligible(boolean locked,boolean completed,boolean blocked,boolean claimed,boolean canClaim) {
        return !locked && completed && !blocked && !claimed && canClaim;
    }
    private boolean claimed(Object team,ServerPlayer p,Object reward) {
        return api.flag(team,"isRewardClaimed",p.getUUID(),reward);
    }
    private boolean claimable(Object team,ServerPlayer p,Object reward) {
        return eligible(api.flag(team,"isLocked"),api.flag(team,"isCompleted",api.call(reward,"rewardQuest")),
            api.flag(team,"isRewardBlocked",reward),claimed(team,p,reward),
            api.flag(api.call(team,"getClaimType",p.getUUID(),reward),"canClaim"));
    }
    private Map<String,Object> task(Object team,Object task) {
        return Map.of("id",id(task),"title",title(task),"progress",api.call(team,"getProgress",task),
            "max",api.call(task,"getMaxProgress"),"completed",api.flag(team,"isCompleted",task));
    }
    private List<?> choices(Object reward) {
        var table=api.call(reward,"getTable");
        return table==null ? List.of() : (List<?>)api.call(table,"getWeightedRewards");
    }
    private Map<String,Object> details(Object reward) {
        var row=new LinkedHashMap<String,Object>();
        row.put("id",id(reward));
        row.put("type",api.call(api.call(reward,"getType"),"getTypeId").toString());
        row.put("title",title(reward));
        boolean item=api.item.isInstance(reward);
        row.put("item",item ? ItemsAccess.id((ItemStack)api.call(reward,"getItem")) : null);
        row.put("base_count",item ? api.call(reward,"getCount") : 0);
        row.put("choice_required",api.choice.isInstance(reward));
        return row;
    }
    private Map<String,Object> reward(Object team,ServerPlayer p,Object reward) {
        var row=details(reward);
        row.put("claimed",claimed(team,p,reward));
        row.put("claimable",claimable(team,p,reward));
        if (api.choice.isInstance(reward)) {
            var options=new ArrayList<Map<String,Object>>();
            for (var entry:choices(reward)) {
                var option=details(api.call(entry,"selected"));
                option.put("choice_index",options.size());
                options.add(option);
            }
            row.put("choices",options);
        }
        return row;
    }
    public Map<String,Object> list(ServerPlayer p,Query query) {
        var file=api.file();
        var team=api.call(file,"getOrCreateTeamData",p);
        var counts=new HashMap<String,Integer>();
        var links=new IdentityHashMap<Object,List<String>>();
        for (var chapter:api.members(file,"getAllChapters")) {
            for (var quest:api.members(chapter,"getQuests")) {
                var deps=dependencies(quest);
                links.put(quest,deps);
                for (var dep:deps) counts.merge(dep,1,Integer::sum);
            }
        }
        var chapters=new LinkedHashMap<String,String>();
        var questsById=new HashMap<String,Object>();
        for (var chapter:api.members(file,"getAllChapters")) {
            for (var quest:api.members(chapter,"getQuests")) {
                questsById.put(id(quest).toUpperCase(Locale.ROOT), quest);
            }
        }
        var rows=new ArrayList<Map<String,Object>>();
        for (var chapter:api.members(file,"getVisibleChapters",team)) {
            String code=id(chapter), name=title(chapter);
            chapters.put(code,name);
            if (!query.matches(code,name)) continue;
            for (var q:api.members(chapter,"getQuests")) {
                if (rows.size()>=query.limit()) break;
                if (!api.flag(q,"isVisible",team)) continue;
                String qid = id(q);
                if (!query.matchesQuestId(qid)) continue;
                boolean complete=api.flag(team,"isCompleted",q);
                String status=complete ? "completed" : api.flag(team,"isStarted",q) ? "in_progress"
                    : !api.flag(team,"isLocked") && api.flag(team,"canStartTasks",q) ? "available" : "locked";
                if (!query.accepts(status,complete)) continue;
                var rewards=api.members(q,"getRewards").stream().map(r -> reward(team,p,r)).toList();
                if (!query.accepts(status,rewards.stream().anyMatch(r -> Boolean.TRUE.equals(r.get("claimable"))))) continue;
                var tasks=api.members(q,"getTasks").stream().map(t -> task(team,t)).toList();
                String qTitle = title(q);
                if (!query.search().isBlank()) {
                    var hay = new ArrayList<String>();
                    hay.add(qid);
                    hay.add(qTitle);
                    hay.add(name);
                    for (var tRow : tasks) hay.add(String.valueOf(tRow.get("title")));
                    for (var rRow : rewards) {
                        hay.add(String.valueOf(rRow.get("title")));
                        if (rRow.get("item") != null) hay.add(String.valueOf(rRow.get("item")));
                    }
                    if (!query.matchesSearch(hay.toArray(String[]::new))) continue;
                }
                var deps = links.getOrDefault(q,List.of());
                var row = new LinkedHashMap<String,Object>();
                row.put("chapter",code);
                row.put("chapter_title",name);
                row.put("id",qid);
                row.put("title",qTitle);
                row.put("dependencies",deps);
                row.put("dependentsCount",counts.getOrDefault(qid,0));
                row.put("status",status);
                row.put("tasks",tasks);
                row.put("rewards",rewards);
                if ("locked".equals(status) && !deps.isEmpty()) {
                    var unmet = new ArrayList<Map<String,Object>>();
                    for (var depId : deps) {
                        if (unmet.size() >= 8) break;
                        Object depQ = questsById.get(depId.toUpperCase(Locale.ROOT));
                        if (depQ == null || api.flag(team,"isCompleted",depQ)) continue;
                        String depStatus = api.flag(team,"isStarted",depQ) ? "in_progress"
                            : !api.flag(team,"isLocked") && api.flag(team,"canStartTasks",depQ) ? "available" : "locked";
                        var depTasks = api.members(depQ,"getTasks").stream().map(t -> task(team,t)).toList();
                        unmet.add(Map.of("id",depId,"title",title(depQ),"status",depStatus,"tasks",depTasks));
                    }
                    if (!unmet.isEmpty()) row.put("unmet_dependencies",unmet);
                }
                rows.add(row);
            }
        }
        return Map.of("ok",true,"provider","ftbquests","chapters",chapters,"quests",rows);
    }
    private static int inventory(ServerPlayer p,ItemStack expected,boolean room) {
        int total=0;
        for (var stack:p.getInventory().items) {
            if (room && stack.isEmpty()) total+=expected.getMaxStackSize();
            else if (ItemStack.isSameItemSameTags(stack,expected))
                total+=room ? Math.max(0,expected.getMaxStackSize()-stack.getCount()) : stack.getCount();
        }
        return total;
    }
    static int choiceIndex(String raw,int size) {
        if (raw.isBlank()) throw new IllegalArgumentException("choice_required");
        int i=Integer.parseInt(raw);
        if (i<0 || i>=size) throw new IllegalArgumentException("invalid_choice_index");
        return i;
    }
    public Map<String,Object> claim(ServerPlayer p,MateTask t) {
        var file=api.file();
        var team=api.call(file,"getOrCreateTeamData",p);
        var reward=api.call(file,"getReward",parseId(t.str("reward_id","")));
        if (reward==null || !claimable(team,p,reward)) return Map.of("ok",false,"error","reward_not_claimable");
        Object selected=reward;
        boolean choice=api.choice.isInstance(reward);
        if (choice) {
            var options=choices(reward);
            String raw=t.str("choice_index","");
            if (raw.isBlank()) return Map.of("ok",false,"error","choice_required","reward",reward(team,p,reward));
            selected=api.call(options.get(choiceIndex(raw,options.size())),"selected");
            if (api.choice.isInstance(selected)) return Map.of("ok",false,"error","choice_required");
        }
        var expected=api.item.isInstance(selected) ? ((ItemStack)api.call(selected,"getItem")).copy() : null;
        int base=expected==null ? 0 : (int)api.call(selected,"getCount");
        int before=expected==null ? 0 : inventory(p,expected,false);
        if (expected!=null && (expected.isEmpty() || inventory(p,expected,true)<base))
            return Map.of("ok",false,"error","inventory_full");
        // ChoiceReward.claim is a no-op. Mark the parent first to prevent a repeated payout on retry.
        api.call(team,"claimReward",p,reward,true);
        if (!claimed(team,p,reward)) return Map.of("ok",false,"error","claim_unconfirmed");
        if (choice) api.call(selected,"claim",p,true);
        p.containerMenu.broadcastChanges();
        int delta=expected==null ? 0 : inventory(p,expected,false)-before;
        var out=new LinkedHashMap<String,Object>();
        out.put("reward_id",id(reward));
        out.put("claimed",true);
        out.put("ok",expected==null || delta>=base);
        if (expected!=null) {
            out.put("item",ItemsAccess.id(expected));
            out.put("received",delta);
            out.put("base_count",base);
            if (delta<base) out.put("error","reward_inventory_unconfirmed");
        }
        return out;
    }
    public Map<String,Object> submit(ServerPlayer p,MateTask t) {
        var file=api.file();
        var team=api.call(file,"getOrCreateTeamData",p);
        var task=api.call(file,"getTask",parseId(t.str("task_id","")));
        if (task==null || api.flag(team,"isLocked") || api.flag(team,"isCompleted",task)
            || !api.flag(team,"canStartTasks",api.call(task,"taskQuest")))
            return Map.of("ok",false,"error","task_not_available");
        var before=api.call(team,"getProgress",task);
        api.call(file,"withPlayerContext",p,(Runnable)() -> api.call(task,"submitTask",team,p));
        p.containerMenu.broadcastChanges();
        var result=task(team,task);
        return Map.of("ok",true,"task",result,"progress_before",before,"changed",!before.equals(result.get("progress")));
    }
}
