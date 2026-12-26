package dev.minemate.mateforge.quest;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementProgress;
import java.util.*;

public final class VanillaAdvancementsProvider implements QuestProvider {
    static String status(boolean done,boolean started,boolean parentDone) {
        return done ? "completed" : started ? "in_progress" : parentDone ? "available" : "locked";
    }
    static Map<String,Object> criterion(String name,boolean done) {
        return Map.of("id",name,"title",name,"progress",done ? 1 : 0,"max",1,"completed",done);
    }
    static List<Map<String,Object>> criteria(AdvancementProgress progress) {
        var tasks=new ArrayList<Map<String,Object>>();
        progress.getCompletedCriteria().forEach(name -> tasks.add(criterion(name,true)));
        progress.getRemainingCriteria().forEach(name -> tasks.add(criterion(name,false)));
        return tasks;
    }
    private static String title(Advancement a) {
        return a.getDisplay()==null ? a.getId().toString() : a.getDisplay().getTitle().getString();
    }
    public Map<String,Object> list(ServerPlayer p,Query query) {
        var rows=new ArrayList<Map<String,Object>>();
        var chapters=new LinkedHashMap<String,String>();
        var data=p.getAdvancements();
        for (var a:p.server.getAdvancements().getAllAdvancements()) {
            if (a.getDisplay()==null) continue;
            var root=a.getRoot();
            var chapter=root.getId().toString();
            chapters.putIfAbsent(chapter,title(root));
            if (rows.size()>=query.limit() || !query.matches(chapter,chapters.get(chapter))) continue;
            var progress=data.getOrStartProgress(a);
            var parent=a.getParent();
            String status=status(progress.isDone(),progress.hasProgress(),
                parent==null || data.getOrStartProgress(parent).isDone());
            if (!query.accepts(status,false)) continue;
            var tasks=criteria(progress);
            int dependents=0;
            for (var child:a.getChildren()) dependents++;
            rows.add(Map.of("chapter",chapter,"chapter_title",title(root),"id",a.getId().toString(),"title",title(a),
                "dependencies",parent==null ? List.of() : List.of(parent.getId().toString()),
                "dependentsCount",dependents,"status",status,"tasks",tasks,"rewards",List.of()));
        }
        return Map.of("ok",true,"provider","vanilla","chapters",chapters,"quests",rows);
    }
}
