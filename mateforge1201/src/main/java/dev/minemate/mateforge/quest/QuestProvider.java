package dev.minemate.mateforge.quest;

import dev.minemate.mateforge.task.MateTask;
import net.minecraft.server.level.ServerPlayer;
import java.util.*;

public interface QuestProvider {
    record Query(String filter,String chapter,int limit,String search,String questId) {
        public Query(String filter,String chapter,int limit) {
            this(filter,chapter,limit,"","");
        }
        public Query {
            filter = (filter == null || filter.isBlank()) ? "all" : filter.trim().toLowerCase(Locale.ROOT);
            chapter = chapter == null ? "" : chapter.trim();
            search = search == null ? "" : search.trim();
            questId = questId == null ? "" : questId.trim();
            if (!Set.of("all","claimable","available","in_progress","completed","locked").contains(filter))
                throw new IllegalArgumentException("invalid_filter");
            limit=Math.max(1,Math.min(limit,100));
        }
        public boolean matches(String id,String title) {
            if (chapter.isBlank()) return true;
            String q = chapter.toLowerCase(Locale.ROOT);
            return id.equalsIgnoreCase(chapter) || title.equalsIgnoreCase(chapter)
                || title.toLowerCase(Locale.ROOT).contains(q);
        }
        public boolean matchesQuestId(String id) {
            return questId.isBlank() || id.equalsIgnoreCase(questId);
        }
        public boolean matchesSearch(String... haystacks) {
            if (search.isBlank()) return true;
            String q = search.toLowerCase(Locale.ROOT);
            for (String h : haystacks) {
                if (h != null && h.toLowerCase(Locale.ROOT).contains(q)) return true;
            }
            return false;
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
            case "list_quests" -> list(player,new Query(
                request.str("filter","all"),
                request.str("chapter",""),
                Integer.parseInt(request.str("limit","20")),
                request.str("search",request.str("query","")),
                request.str("quest_id","")
            ));
            case "claim_reward" -> claim(player,request);
            case "submit_quest" -> submit(player,request);
            default -> throw new IllegalArgumentException("unknown_quest_tool");
        };
    }
}
