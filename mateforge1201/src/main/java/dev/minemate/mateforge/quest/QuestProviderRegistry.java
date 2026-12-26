package dev.minemate.mateforge.quest;

import dev.minemate.mateforge.quest.compat.ftb.*;
import dev.minemate.mateforge.task.MateTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.ModList;
import java.util.*;
import java.util.function.Supplier;

public final class QuestProviderRegistry {
    private static final QuestProvider VANILLA=new VanillaAdvancementsProvider();
    private static QuestProvider provider;

    static QuestProvider select(boolean loaded,Supplier<QuestProvider> factory) {
        if (loaded) try { return factory.get(); }
        catch (FtbReflection.Unavailable | LinkageError e) {
            com.mojang.logging.LogUtils.getLogger().warn("Optional quest adapter unavailable",e);
        }
        return VANILLA;
    }
    public static Map<String,Object> execute(ServerPlayer p,MateTask request) {
        if (provider==null) provider=select(ModList.get().isLoaded("ftbquests"),FtbQuestsProvider::new);
        try { return provider.run(p,request); }
        catch (FtbReflection.Unavailable | LinkageError e) {
            com.mojang.logging.LogUtils.getLogger().warn("Quest operation unavailable",e);
            // An invocation may have had side effects. Never retry a write.
            if (!request.tool.equals("list_quests") || provider==VANILLA)
                return Map.of("ok",false,"error","quest_provider_unavailable");
            var out=new LinkedHashMap<>(VANILLA.run(p,request));
            out.put("warning","quest_provider_unavailable");
            return out;
        }
    }
}
