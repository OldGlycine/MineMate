package dev.minemate.mateforge.bridge;

import com.google.gson.*;
import com.sun.net.httpserver.*;
import dev.minemate.mateforge.lifecycle.*;
import dev.minemate.mateforge.control.ControlTarget;
import dev.minemate.mateforge.control.FrameCapture;
import dev.minemate.mateforge.interaction.MenuAccess;
import dev.minemate.mateforge.quest.QuestProviderRegistry;
import dev.minemate.mateforge.interaction.BlockInteraction;
import dev.minemate.mateforge.recipe.RecipeIndex;
import dev.minemate.mateforge.task.MateTask;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import java.util.function.Function;
import java.util.function.Predicate;
import java.io.*;
import java.net.*;
import dev.minemate.mateforge.task.RequestCache;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class MateHttpServer implements AutoCloseable {
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();
    private final MinecraftServer server;
    private final HttpServer http;
    private final ExecutorService workers = Executors.newFixedThreadPool(32);
    private final Semaphore streams = new Semaphore(6), waiters = new Semaphore(6),
        frameWaiters = new Semaphore(2), cachedFrameWriters = new Semaphore(6);
    private final String token = UUID.randomUUID().toString();
    private final DiscoveryFile discovery;
    private final RequestCache<Object> immediate = new RequestCache<>();
    private final MateManager manager = MateManager.INSTANCE;
    public final String url;

    public MateHttpServer(MinecraftServer server) throws IOException {
        this.server = server;
        int port = Integer.parseInt(System.getenv().getOrDefault("MF_BRIDGE_PORT","25680"));
        http = HttpServer.create(new InetSocketAddress("127.0.0.1",port),32);
        http.setExecutor(workers);
        http.createContext("/",this::handle);
        url = "http://127.0.0.1:" + http.getAddress().getPort();
        http.start();
        try {
            discovery = new DiscoveryFile(DiscoveryFile.location(),http.getAddress().getPort(),token,player());
        } catch (IOException | RuntimeException e) {
            http.stop(0);
            workers.shutdownNow();
            throw e;
        }
    }
    public String authorization() { return "Bearer "+token; }
    private String player() {
        var target=manager.target();
        return target==null ? "MateBot" : target.name();
    }
    public void updatePlayer() throws IOException { discovery.player(player()); }
    static Map<String,Object> health(List<?> bots, float mspt) {
        var data = new LinkedHashMap<String,Object>();
        data.put("ok",true);
        data.put("backend","forge-serverplayer");
        data.put("modVersion","0.2.0");
        data.put("protocol","mineflayer-mcp-v1");
        data.put("minecraftVersion","1.20.1");
        data.put("allowInsecureCoding",false);
        data.put("connected",!bots.isEmpty());
        data.put("bots",bots);
        data.put("msptAvg",mspt);
        return data;
    }
    private static void reply(HttpExchange req,int code,Object data) throws IOException {
        byte[] bytes = JSON.toJson(data).getBytes(UTF_8);
        req.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");
        req.sendResponseHeaders(code,bytes.length);
        req.getResponseBody().write(bytes);
    }
    private static String field(JsonObject body,String key) {
        return body.has(key) && !body.get(key).isJsonNull() ? body.get(key).getAsString() : "";
    }
    private void handle(HttpExchange req) throws IOException {
        try (req) {
            req.getResponseHeaders().set("Cache-Control","no-store");
            String path = req.getRequestURI().getPath();
            boolean get = "GET".equals(req.getRequestMethod());
            String auth = req.getRequestHeaders().getFirst("Authorization");
            if (!(get && path.equals("/health")) &&
                (auth == null || !MessageDigest.isEqual(auth.getBytes(UTF_8),authorization().getBytes(UTF_8)))) {
                reply(req,401,Map.of("ok",false,"error","unauthorized")); return;
            }
            if (get && path.equals("/events")) {
                if (!streams.tryAcquire()) { req.sendResponseHeaders(429,-1); return; }
                try { manager.events.serve(req); } finally { streams.release(); }
                return;
            }
            if (get && path.equals("/frame")) {
                int maxEdge = 1280;
                float quality = 0.82f;
                boolean fresh = false;
                long minCaptureId = 0L;
                String q = req.getRequestURI().getRawQuery();
                if (q != null) {
                    for (String part : q.split("&")) {
                        if (part.startsWith("max_edge=")) try { maxEdge = Integer.parseInt(part.substring(9)); } catch (NumberFormatException ignored) {}
                        else if (part.startsWith("quality=")) try {
                            float v = Float.parseFloat(part.substring(8));
                            quality = v > 1.0f ? v / 100.0f : v;
                        } catch (NumberFormatException ignored) {}
                        else if (part.equals("fresh=1") || part.equals("fresh=true")) fresh = true;
                        else if (part.startsWith("min_capture_id=")) try { minCaptureId = Long.parseLong(part.substring(15)); } catch (NumberFormatException ignored) {}
                    }
                }
                try {
                    FrameCapture.CapturedFrame cf = FrameCapture.tryCached(maxEdge, quality, fresh, minCaptureId);
                    Semaphore sem = cf != null ? cachedFrameWriters : frameWaiters;
                    if (!sem.tryAcquire()) {
                        reply(req, 503, Map.of("ok", false, "error", "frame_busy"));
                        return;
                    }
                    try {
                        if (cf == null) {
                            cf = FrameCapture.captureFrame(maxEdge, quality, fresh, minCaptureId, 2000);
                        }
                        if (cf.epoch() != FrameCapture.currentEpoch() || !FrameCapture.available()) {
                            throw new IllegalStateException("frame_stale");
                        }
                        byte[] jpg = cf.jpegBytes();
                        req.getResponseHeaders().set("Content-Type", "image/jpeg");
                        req.getResponseHeaders().set("X-Frame-Capture-Id", Long.toString(cf.captureId()));
                        req.getResponseHeaders().set("X-Frame-Epoch", Long.toString(cf.epoch()));
                        req.getResponseHeaders().set("X-Frame-Age-Ms", Long.toString(cf.ageMs()));
                        req.getResponseHeaders().set("X-Frame-Width", Integer.toString(cf.width()));
                        req.getResponseHeaders().set("X-Frame-Height", Integer.toString(cf.height()));
                        req.sendResponseHeaders(200, jpg.length);
                        req.getResponseBody().write(jpg);
                    } finally {
                        sem.release();
                    }
                } catch (RuntimeException ex) {
                    reply(req, 503, Map.of("ok", false, "error", ex.getMessage() == null ? "frame_unavailable" : ex.getMessage()));
                }
                return;
            }
            if (!(get ? Set.of("/health","/state","/task","/voxels","/takeover").contains(path)
                : "POST".equals(req.getRequestMethod()) && Set.of("/tool","/stop","/chat","/takeover").contains(path))) {
                reply(req,404,Map.of("ok",false,"error","not_found")); return;
            }
            Object response;
            try {
                byte[] raw = req.getRequestBody().readNBytes(65537);
                if (raw.length > 65536) throw new IllegalArgumentException("body_too_large");
                var body = raw.length==0 ? new JsonObject() : JsonParser.parseString(new String(raw,UTF_8)).getAsJsonObject();
                String query = req.getRequestURI().getRawQuery();
                if (get && query!=null && query.startsWith("id="))
                    body.addProperty("task_id",URLDecoder.decode(query.substring(3),UTF_8));
                String tool = switch (path) {
                    case "/takeover" -> get ? "/takeover" : "takeover";
                    case "/tool" -> field(body,"tool").trim().toLowerCase(Locale.ROOT);
                    case "/stop" -> "stop";
                    case "/chat" -> "chat";
                    default -> path;
                };
                var args = path.equals("/tool") ? (body.has("args") ? body.getAsJsonObject("args") : new JsonObject()) : body;
                long ms = body.has("wait_s") ? Math.min(30000,Math.round(1000*body.get("wait_s").getAsDouble())) : 0;
                String requestId = field(body,"request_id");
                long expectedGen = body.has("expected_control_gen") && !body.get("expected_control_gen").isJsonNull()
                    ? body.get("expected_control_gen").getAsLong() : -1L;
                String expectedTarget = field(body, "expected_target");
                ControlTarget owner = manager.target();
                MateTask cancel = null;
                boolean genBumped = false;
                // A replayed tool-stop must never cancel the next generation.
                if (requestId.isBlank() && (tool.equals("stop") || tool.equals("stop_current_task"))) {
                    manager.bumpControlGeneration();
                    genBumped = true;
                    if (owner != null) {
                        cancel = owner.tasks().active();
                        if (cancel != null) cancel.token.cancel(field(args,"reason").isBlank()?"http_stop":field(args,"reason"));
                    }
                }
                MateTask stopped = cancel;
                boolean alreadyBumped = genBumped;
                var pending=server.submit(() -> dispatch(tool,args,requestId,stopped,owner,expectedGen,expectedTarget,alreadyBumped));
                try { response=pending.get(5,TimeUnit.SECONDS); }
                catch (TimeoutException ex) { pending.cancel(false); throw ex; }
                if (response instanceof MateTask task) {
                    if (ms>0 && waiters.tryAcquire()) {
                        try { task.done.get(ms,TimeUnit.MILLISECONDS); }
                        catch (TimeoutException ignored) {}
                        finally { waiters.release(); }
                    }
                    response = server.submit(() -> {
                        String st = task.status();
                        boolean ok = !st.equals("failed") && !st.equals("stopped");
                        var map = new LinkedHashMap<String,Object>();
                        map.put("ok", ok);
                        map.put("completed", st.equals("completed"));
                        map.put("task_id", task.id);
                        map.put("status", st);
                        map.put("task", task.snapshot());
                        map.put("state", state());
                        return map;
                    }).get(5,TimeUnit.SECONDS);
                }
            } catch (Exception ex) {
                Throwable cause = ex instanceof ExecutionException ? ex.getCause() : ex;
                int code = ex instanceof TimeoutException ? 503
                    : (cause != null && "control_generation_mismatch".equals(cause.getMessage())) ? 409 : 400;
                reply(req, code, Map.of("ok",false,"error",cause.toString()));
                return;
            }
            reply(req,response instanceof Map<?,?> map && Boolean.FALSE.equals(map.get("ok")) ? 400 : 200,response);
        }
    }

    static <P> P chatSender(String sender,P bot,Function<String,P> online,Predicate<P> real) {
        if (sender.isBlank()) return bot;
        P player=online.apply(sender.trim());
        if (player==null || player==bot || !real.test(player))
            throw new IllegalArgumentException("sender_not_online_or_not_real");
        return player;
    }

    static String canonical(String tool) {
        return switch(tool) {
            case "goto" -> "go_to";
            case "follow" -> "follow_player";
            case "mine","collect_block" -> "mine_block";
            case "craft" -> "craft_item";
            case "smelt" -> "smelt_item";
            case "place" -> "place_block";
            case "attack" -> "attack_nearest";
            case "collect_drops" -> "pickup";
            case "move_away" -> "explore";
            case "go_to_bed" -> "sleep";
            default -> tool;
        };
    }
    private Map<String,Object> state() { return StateSnapshot.snapshot(server,"/state"); }

    static boolean bool(JsonObject args,String key,boolean fallback) {
        if (!args.has(key)) return fallback;
        var value=args.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean())
            throw new IllegalArgumentException("invalid_"+key);
        return value.getAsBoolean();
    }
    static void broadcast(JsonObject args,Runnable send,Runnable emit) {
        boolean enabled=bool(args,"emit_event",true);
        send.run();
        if (enabled) emit.run();
    }

    private Object dispatch(String tool,JsonObject args,String request,MateTask stopped,ControlTarget owner,long expectedGen,String expectedTarget,boolean alreadyBumped) {
        var replay = immediate.get(request);
        if (replay != null) return replay;
        manager.checkControl();
        var bot = manager.target();
        if (owner!=bot && !tool.startsWith("/") && !tool.equals("takeover"))
            throw new IllegalStateException("control_changed");
        boolean readOnlyTool = tool.startsWith("/")
            || Set.of("stop","stop_current_task","state","get_state","task","get_task_status",
                "search_recipes","inspect_block","find_block","find_entities","inspect_menu","list_quests").contains(tool);
        if (tool.equals("takeover")) {
            // Takeover ACQUISITION (`enabled=true`) MUST carry current expected_control_gen (prevents post-STOP delayed takeover!).
            // Emergency takeover RELEASE (`enabled=false`) is UNCONDITIONALLY permitted (matching POST /stop, even if caller sends stale gen).
            boolean acquiring = args.has("enabled") && bool(args, "enabled", false);
            if (acquiring) {
                if (expectedGen <= 0 || expectedGen != manager.controlGeneration())
                    throw new IllegalStateException("control_generation_mismatch");
            }
        } else if (!readOnlyTool) {
            // Fail closed: EVERY mutating tool (including POST /chat) MUST supply the current controlGeneration (and matching target if given).
            if (expectedGen <= 0 || expectedGen != manager.controlGeneration())
                throw new IllegalStateException("control_generation_mismatch");
            if (!expectedTarget.isBlank() && (bot == null || !expectedTarget.equalsIgnoreCase(bot.name())))
                throw new IllegalStateException("control_generation_mismatch");
        }
        var out = new LinkedHashMap<String,Object>();
        out.put("ok",true);
        switch (tool) {
            case "/health" -> {
                out.putAll(StateSnapshot.snapshot(server,tool));
                out.put("connected",bot!=null);
                out.put("player",player());
                out.put("controlGeneration",manager.controlGeneration());
                out.put("frameStats",FrameCapture.stats());
                out.put("activeTask",bot == null || bot.tasks().active()==null ? null : bot.tasks().active().snapshot());
                return out;
            }
            case "takeover","/takeover" -> {
                if (tool.equals("takeover")) {
                    if (!args.has("enabled")) throw new IllegalArgumentException("missing_enabled");
                    manager.takeover(bool(args,"enabled",false),field(args,"player").trim());
                }
                out.putAll(manager.controlState());
                boolean enabled="takeover".equals(out.get("controlMode"));
                out.put("enabled",enabled);
                out.put("player",enabled ? out.get("controlledPlayer") : null);
                immediate.put(request,out);
                return out;
            }
            case "/voxels","/state" -> { return StateSnapshot.snapshot(server,tool); }
            case "state","get_state" -> { return Map.of("ok",true,"state",state()); }
            case "/task","task","get_task_status" -> {
                var task = bot==null ? null : bot.tasks().get(field(args,"task_id"));
                out.put("task",task==null ? null : task.snapshot());
                out.put("state",state());
                return out;
            }
            case "stop","stop_current_task" -> {
                if (!alreadyBumped) manager.bumpControlGeneration();
                if (bot!=null && stopped==null) stopped=bot.tasks().active();
                if (bot!=null && bot.tasks().active()==stopped) {
                    bot.tasks().stop(field(args,"reason").isBlank()?"http_stop":field(args,"reason"));
                    bot.movement().stop();
                }
                out.put("stopped_task_id",stopped==null ? null : stopped.id);
                out.put("controlGeneration",manager.controlGeneration());
                out.put("state",state());
                immediate.put(request,out);
                return out;
            }
        }
        if (bot==null || !bot.active()) throw new IllegalStateException("offline");
        var t = new MateTask(0,tool,args);
        return switch(tool) {
            case "chat" -> {
                String msg = t.str("text",t.str("message","")).replaceAll("[\\r\\n]+"," ");
                if (msg.isBlank()) throw new IllegalArgumentException("empty_text");
                msg = msg.substring(0,Math.min(msg.length(),220));
                var players=server.getPlayerList();
                String senderName=field(args,"sender");
                var sender=senderName.trim().equalsIgnoreCase(bot.name()) && manager.real(bot.player())
                    ? bot.player() : chatSender(senderName,bot.player(),players::getPlayerByName,manager::real);
                boolean self=sender==bot.player() && !manager.real(sender);
                String text=msg;
                broadcast(args,() -> players.broadcastSystemMessage(Component.translatable("chat.type.text",
                    sender.getDisplayName(),Component.literal(text)),false),
                    () -> manager.events.chat(sender.getGameProfile().getName(),text,self));
                var sent = Map.of("ok",true,"sent",msg);
                immediate.put(request,sent);
                yield sent;
            }
            case "inspect_menu","menu_transfer","close_menu","list_quests","claim_reward","submit_quest" -> {
                Object result=tool.endsWith("_menu") || tool.equals("menu_transfer")
                    ? MenuAccess.execute(bot.player(),t)
                    : QuestProviderRegistry.execute(bot.player(),t);
                immediate.put(request,result);
                yield result;
            }
            case "search_recipes" -> RecipeIndex.current.search(bot.player(),t.str("item",""),(int)t.number("limit",8));
            case "inspect_block" -> BlockInteraction.inspect(bot.player(),t.position());
            case "find_block" -> BlockInteraction.findBlocks(bot.player(),t.str("block",t.str("query","")),
                (int)t.number("radius",48),(int)t.number("limit",5));
            case "find_entities" -> BlockInteraction.findEntities(bot.player(),t.str("query",t.str("type","")),
                (int)t.number("radius",64),(int)t.number("limit",12));
            default -> {
                String action=canonical(tool);
                if (Set.of("go_to","follow_player","explore","go_to_surface").contains(action)
                    && !bot.movement().available())
                    yield Map.of("ok",false,"error","movement_bridge_unavailable");
                yield bot.tasks().start(action,args,request);
            }
        };
    }
    @Override public void close() throws IOException {
        http.stop(0);
        workers.shutdownNow();
        discovery.close();
    }
}
