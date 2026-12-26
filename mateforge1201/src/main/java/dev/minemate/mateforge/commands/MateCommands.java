package dev.minemate.mateforge.commands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.arguments.*;
import dev.minemate.mateforge.MateForgeMod;
import dev.minemate.mateforge.lifecycle.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import static net.minecraft.commands.Commands.*;

public final class MateCommands {
    private static final MateManager MANAGER = MateManager.INSTANCE;

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, MateForgeMod mod) {
        var root = literal("mate").requires(s -> s.hasPermission(2)
            || (s.getPlayer() != null && s.getServer().isSingleplayerOwner(s.getPlayer().getGameProfile())));
        for (String action : new String[]{"spawn","despawn","status"}) {
            root.then(literal(action).executes(c -> run(c,action,action.equals("spawn") ? "Mate" : null,mod))
                .then(argument("name",StringArgumentType.word())
                    .executes(c -> run(c,action,StringArgumentType.getString(c,"name"),mod))));
        }
        root.then(literal("takeover")
            .requires(s -> s.source==s.getServer() || s.source==s.getPlayer() && MANAGER.authorized(s.getPlayer()))
            .executes(c -> run(c,"takeover",null,mod))
            .then(argument("player",StringArgumentType.word())
                .executes(c -> run(c,"takeover",StringArgumentType.getString(c,"player"),mod))));
        root.then(literal("look").then(argument("yaw",FloatArgumentType.floatArg())
            .then(argument("pitch",FloatArgumentType.floatArg(-90,90))
                .executes(c -> run(c,"look",null,mod)))));
        root.then(literal("lookat").then(argument("x",DoubleArgumentType.doubleArg())
            .then(argument("y",DoubleArgumentType.doubleArg()).then(argument("z",DoubleArgumentType.doubleArg())
                .executes(c -> run(c,"lookat",null,mod))))));
        root.then(literal("walk").then(argument("blocks", DoubleArgumentType.doubleArg(0,10000))
            .executes(c -> run(c,"walk",null,mod)).then(argument("yaw",FloatArgumentType.floatArg())
                .executes(c -> run(c,"walkYaw",null,mod)))));
        for (String action : new String[]{"jump","swing","stop","resume"})
            root.then(literal(action).executes(c -> run(c,action,null,mod)));
        root.then(literal("selftest").executes(c -> run(c,"quick",null,mod))
            .then(literal("quick").executes(c -> run(c,"quick",null,mod)))
            .then(literal("full").executes(c -> run(c,"full",null,mod))));
        dispatcher.register(root);
    }

    private static int run(CommandContext<CommandSourceStack> c, String action, String name, MateForgeMod mod) {
        var source = c.getSource();
        try {
            if (mod.testing()) throw new IllegalStateException("Selftest running");
            String result;
            if (action.equals("takeover")) {
                if (name!=null) {
                    boolean on=name.equalsIgnoreCase("on");
                    MANAGER.takeover(!name.equalsIgnoreCase("off"),on ?
                        (source.getPlayer()==null ? "" : source.getPlayer().getGameProfile().getName()) : name);
                }
                result=MANAGER.controlState().toString();
            } else if (action.equals("resume")) {
                String who = source.getPlayer() == null ? "server" : source.getPlayer().getGameProfile().getName();
                if (MANAGER.events != null) {
                    MANAGER.events.emit("mate_resume", java.util.Map.of("player", who, "source", "command"));
                }
                result = "MateForge resume signal sent.";
            } else if (action.equals("stop") && MANAGER.target()!=null) {
                MANAGER.target().stop("command");
                result="Stopped";
            } else if (action.equals("quick") || action.equals("full")) {
                mod.test(action,false);
                result = "Selftest started: " + action;
            } else {
                MateSession bot;
                if (action.equals("spawn")) bot = MANAGER.spawn(name, source.getPlayer());
                else if (name != null) bot = MANAGER.find(name);
                else bot = MANAGER.all().stream().findFirst().orElse(null);
                if (bot == null) throw new IllegalStateException("No matching bot");
                var m = bot.movement();
                switch (action) {
                    case "despawn" -> MANAGER.despawn(bot.id.name());
                    case "look" -> m.look(FloatArgumentType.getFloat(c,"yaw"), FloatArgumentType.getFloat(c,"pitch"));
                    case "lookat" -> m.lookAt(DoubleArgumentType.getDouble(c,"x"),
                        DoubleArgumentType.getDouble(c,"y"),DoubleArgumentType.getDouble(c,"z"));
                    case "walk","walkYaw" -> m.walk(DoubleArgumentType.getDouble(c,"blocks"),
                        action.equals("walk") ? bot.player().getYRot() : FloatArgumentType.getFloat(c,"yaw"));
                    case "jump" -> m.jump();
                    case "swing" -> m.swing();
                    case "stop" -> { bot.tasks.stop("command"); m.stop(); }
                }
                result = bot.id.name() + " " + bot.state() + " " + bot.player().position()
                    + " " + bot.metrics().asMap();
            }
            source.sendSuccess(() -> Component.literal(result), false);
            return 1;
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal(e.toString()));
            return 0;
        }
    }
}
