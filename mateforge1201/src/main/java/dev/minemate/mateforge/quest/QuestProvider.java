package dev.minemate.mateforge.quest;

import dev.minemate.mateforge.task.MateTask;
import net.minecraft.server.level.ServerPlayer;
import java.util.*;

public interface QuestProvider {
    record Query(String filter,String chapter,int limit) {
        public Query {
            if (!Set.of("all","claimable","available","in_progress","completed").contains(filter))
                throw new IllegalArgumentException("invalid_filter");
            limit=Math.max(1,Math.min(limit,100));
        }
        public boolean matches(String id,String title) {
            if (chapter.isBlank()) return true;
            String q = chapter.toLowerCase(Locale.ROOT);
            return id.equalsIgnoreCase(chapter) || title.equalsIgnoreCase(chapter)
                || title.toLowerCase(Locale.ROOT).contains(q);
        }
        public boolean accepts(String status,boolean claimable) {
            return filter.equals("all") || filter.equals(status)
                || filter.equals("claimable") && claimable;
        }
    }
    Map<String,Object> list(ServerPlayer player,Query query);
    default Map<String,Object> claim(ServerPlayer p,MateTask request) {
        return Map.of("ok",false,"error","unsupported");
    }
    default Map<String,Object> submit(ServerPlayer p,MateTask request) {
        return Map.of("ok",false,"error","unsupported");
    }
    default Map<String,Object> run(ServerPlayer player,MateTask request) {
        return switch (request.tool) {
            case "list_quests" -> list(player,new Query(request.str("filter","all"),request.str("chapter",""),
                Integer.parseInt(request.str("limit","20"))));
            case "claim_reward" -> claim(player,request);
            case "submit_quest" -> submit(player,request);
            default -> throw new IllegalArgumentException("unknown_quest_tool");
        };
    }
}
