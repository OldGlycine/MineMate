package dev.minemate.mateforge.test;

import com.google.gson.*;
import com.mojang.logging.LogUtils;
import dev.minemate.mateforge.bridge.MateHttpServer;
import dev.minemate.mateforge.lifecycle.*;
import dev.minemate.mateforge.recipe.RecipeIndex;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.ModList;
import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import static java.nio.charset.StandardCharsets.UTF_8;
import static dev.minemate.mateforge.interaction.ItemsAccess.*;

/** Only fixture setup, independent assertions and teardown touch the server directly.
 * HTTP waits, the SSE reader and polling all run off the server thread. */
public final class Phase1SelfTestRunner {
    private static final Gson JSON=new GsonBuilder().setPrettyPrinting().create();
    private final MinecraftServer server;
    private final MateHttpServer http;
    private final MateManager manager=MateManager.INSTANCE;
    private final String name="P1_"+UUID.randomUUID().toString().substring(0,8);
    private final String mode;
    private final boolean gto;
    private final List<String> cases;
    private final Map<String,Object> results=Collections.synchronizedMap(new LinkedHashMap<>());
    private final Set<String> events=ConcurrentHashMap.newKeySet();
    private final ExecutorService clients=Executors.newFixedThreadPool(2,r -> {
        Thread t=new Thread(r,"MateForge Phase 1 HTTP");
        t.setDaemon(true);
        return t;
    });
    private final List<BlockPos> placed=new ArrayList<>();
    private boolean emptySite;
    private volatile int tick;
    private volatile boolean finished;
    private int start,stage;
    private MateSession bot;
    private BlockPos origin;
    private boolean detour, sawPath;

    public static boolean supports(String mode) {
        return mode.equals("p1_forge") || mode.equals("p1_gto");
    }

    public Phase1SelfTestRunner(MinecraftServer server,MateHttpServer http,String mode) {
        this.server=server; this.http=http; this.mode=mode;
        gto=mode.equals("p1_gto");
        cases=gto?List.of("gto_recipe_index_scale","gto_navigate_and_mine","gto_durable_tool_craft",
            "gto_chest_furnace_and_inspect","gto_async_stop_and_idempotency","gto_mspt_budget"):
            List.of("http_and_sse","recipe_index_and_search","navigate_and_mine_wood","craft_wood_to_pickaxe",
                "mine_stone_and_craft_stone_tier","smelt_and_chest","async_interrupt_and_idempotency","mspt_budget");
    }
    private static void require(boolean ok,String error) {
        if (!ok) throw new IllegalStateException(error);
    }
    private <T> T main(Supplier<T> work) throws Exception {
        return server.submit(work).get(10,TimeUnit.SECONDS);
    }
    private void pass(Map<String,?> metrics) {
        results.put(cases.get(stage++),Map.of("pass",true,"metrics",metrics,"error",""));
    }
    private void place(BlockPos at,Block block) {
        var level=server.overworld();
        require(level.isEmptyBlock(at) && level.setBlockAndUpdate(at,block.defaultBlockState()),"fixture obstructed "+at);
        placed.add(at);
    }
    private void setup() {
        require(http!=null && manager.all().isEmpty() && server.isDedicatedServer(),"isolated dedicated server and HTTP required");
        bot=manager.spawn(name,null);
        var p=bot.player();
        origin=new BlockPos(p.getBlockX(),p.level().getMaxBuildHeight()-20,p.getBlockZ());
        for (var at:BlockPos.betweenClosed(origin.offset(-5,0,-5),origin.offset(5,2,30)))
            require(server.overworld().isEmptyBlock(at),"test space occupied");
        emptySite=true;
        for (int x=-5;x<=5;x++) for (int z=-5;z<=30;z++) place(origin.offset(x,-1,z),Blocks.SMOOTH_STONE);
        for (int x=-1;x<=1;x++) for (int y=0;y<2;y++) place(origin.offset(x,y,4),Blocks.BRICKS);
        for (int z=9;z<=12;z++) place(origin.offset(0,0,z),Blocks.OAK_LOG);
        if (!gto) for (int z=15;z<=25;z++) place(origin.offset(0,0,z),Blocks.STONE);
        if (gto) p.getInventory().add(new ItemStack(Items.IRON_AXE));
        p.setDeltaMovement(Vec3.ZERO);
        p.fallDistance=0;
        p.connection.teleport(origin.getX()+0.5,origin.getY(),origin.getZ()+0.5,0,0);
    }
    public boolean tick() {
        tick=server.getTickCount();
        if (start==0) {
            start=tick;
            try { setup(); clients.submit(this::run); }
            catch (Exception e) { fail(e); }
        }
        if (bot!=null && origin!=null && !finished) {
            var p=bot.player();
            if (Math.abs(p.getBlockX()-origin.getX())>=2 && p.getBlockZ()==origin.getZ()+4) detour=true;
            if (!bot.tasks.path().isEmpty()) sawPath=true;
        }
        if (!finished && tick-start>24000) fail(new TimeoutException("phase1 watchdog"));
        if (!finished) return false;
        cleanup();
        server.halt(false);
        return true;
    }
    private void fail(Throwable error) {
        LogUtils.getLogger().error("Phase 1 test {}",stage,error);
        if (stage<cases.size()) results.put(cases.get(stage),Map.of("pass",false,"error",error.toString()));
        finished=true;
    }
    public void abort() { finished=true; cleanup(); }
    private void cleanup() {
        clients.shutdownNow();
        boolean cleaned=true;
        try {
            if (bot!=null) manager.despawn(name);
            var level=server.overworld();
            if (emptySite) {
                for (var pos:BlockPos.betweenClosed(origin.offset(-5,0,-5),origin.offset(5,1,30))) {
                    var state=level.getBlockState(pos);
                    if (state.is(Blocks.CRAFTING_TABLE) || state.is(Blocks.FURNACE)) level.removeBlock(pos,false);
                }
            }
            for (int i=placed.size()-1;i>=0;i--) level.removeBlock(placed.get(i),false);
            cleaned=manager.find(name)==null && placed.stream().allMatch(level::isEmptyBlock);
        } catch (Exception e) { cleaned=false; LogUtils.getLogger().error("Phase 1 cleanup",e); }
        for (String key:cases) results.putIfAbsent(key,Map.of("pass",false,"error","skipped"));
        var report=Map.of("mode",mode,"tests",results,"cleaned",cleaned,"sessionErrors",manager.errors(),
            "mods",ModList.get().getMods().stream().map(m->m.getModId()).sorted().toList());
        try {
            Files.writeString(server.getServerDirectory().toPath().resolve("mateforge_phase1_report.json"),JSON.toJson(report));
        } catch (IOException ex) { LogUtils.getLogger().error("Phase 1 report",ex); }
    }
    private HttpURLConnection connect(String path) throws IOException {
        var c=(HttpURLConnection)new URL(http.url+path).openConnection(Proxy.NO_PROXY);
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(3000);
        c.setReadTimeout(45000);
        if (!path.equals("/health")) c.setRequestProperty("Authorization",http.authorization());
        return c;
    }
    private JsonObject call(String path,Object body) throws IOException {
        var c=connect(path);
        try {
            if (body!=null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type","application/json");
                try (var out=c.getOutputStream()) { out.write(JSON.toJson(body).getBytes(UTF_8)); }
            }
            int status=c.getResponseCode();
            try (var in=status==200?c.getInputStream():c.getErrorStream()) {
                var o=JsonParser.parseString(new String(in.readAllBytes(),UTF_8)).getAsJsonObject();
                require(status==200 && (!o.has("ok") || o.get("ok").getAsBoolean()),path+" "+o);
                return o;
            }
        } finally { c.disconnect(); }
    }
    private void listen() {
        try {
            var stream=connect("/events");
            require(stream.getContentType().startsWith("text/event-stream"),"SSE MIME");
            try (var reader=new BufferedReader(new InputStreamReader(stream.getInputStream(),UTF_8))) {
                for (String line; !finished && (line=reader.readLine())!=null;) if (line.startsWith("data:")) {
                    var o=JsonParser.parseString(line.substring(5)).getAsJsonObject();
                    var type=o.get("type").getAsString();
                    events.add(type+(o.has("task_id")?"/"+o.get("task_id").getAsString():""));
                }
            } finally { stream.disconnect(); }
        } catch (Exception e) { if (!finished) LogUtils.getLogger().warn("Phase 1 SSE",e); }
    }
    private void await(String event) throws InterruptedException {
        for (int i=0;i<200 && !events.contains(event);i++) Thread.sleep(20);
        require(events.contains(event),"missing SSE "+event);
    }
    private JsonObject tool(String name,Object args) throws Exception {
        var response=call("/tool",Map.of("tool",name,"args",args,"wait_s",28,"request_id",UUID.randomUUID().toString()));
        var task=response.getAsJsonObject("task");
        String id=task.get("task_id").getAsString();
        for (int i=0;i<360 && task.get("status").getAsString().equals("running");i++) {
            Thread.sleep(250);
            task=call("/task?id="+id,null).getAsJsonObject("task");
        }
        require(task.get("status").getAsString().equals("completed"),task.toString());
        await("task_started/"+id);
        await("task_done/"+id);
        return task.getAsJsonObject("result");
    }
    private JsonObject inventory() throws IOException { return call("/state",null).getAsJsonObject("inventory"); }
    private static int qty(JsonObject inventory,String key) { return inventory.has(key)?inventory.get(key).getAsInt():0; }
    private void craft(String item,int amount) throws Exception {
        var result=tool("craft_item",Map.of("item",item,"count",amount));
        require(result.get("crafted").getAsInt()==amount,"craft count "+item);
        if (Set.of("wooden_pickaxe","stone_pickaxe","furnace").contains(item))
            require(result.get("recovered").getAsBoolean() && qty(inventory(),"crafting_table")==1,"table return");
    }
    private void run() {
        try {
            clients.submit(this::listen);
            await("connected");
            require(call("/health",null).get("connected").getAsBoolean(),"health");
            var state=call("/state",null);
            require(state.get("connected").getAsBoolean() && state.has("inventory") && state.has("craftableNow"),"state");
            tool("go_to",Map.of("x",origin.getX(),"y",origin.getY(),"z",origin.getZ(),"range",0));
            if (!gto) pass(Map.of("events",List.copyOf(events)));
            recipes();
            var mine=tool("mine_block",Map.of("block","log","count",4));
            require(mine.get("broken").getAsInt()==4 && mine.get("collected").getAsInt()==4
                && qty(inventory(),"oak_log")==4 && main(()->sawPath && detour),"wood pickup/path "+mine);
            pass(Map.of("mine",mine,"detour",true));
            if (gto) durable();
            else survival();
            furnace();
            interrupt();
            var metrics=main(bot::metrics);
            require(metrics.samples()>40 && metrics.avgControlTickMs()<1 && main(manager::errors)==0,"MSPT or session errors "+metrics);
            pass(metrics.asMap());
            finished=true;
        } catch (Throwable e) { fail(e); }
    }
    private void recipes() throws Exception {
        String target=gto?main(()->id(RecipeIndex.current.crafting().get(0).output())):"wooden_pickaxe";
        var request=Map.of("tool","search_recipes","args",Map.of("item",target));
        if (gto) call("/tool",request);
        long begin=System.nanoTime();
        var result=call("/tool",request);
        double ms=(System.nanoTime()-begin)/1e6;
        int indexed=result.get("craftingCount").getAsInt();
        require(!result.getAsJsonArray("recipes").isEmpty(),"no recipes for "+target);
        if (gto) require(indexed>=5000 && ms<50,"index "+indexed+" search "+ms+"ms");
        else require(result.getAsJsonArray("recipes").get(0).getAsJsonObject().getAsJsonArray("missing").size()==5,"pickaxe ingredients");
        pass(Map.of("indexed",indexed,"smelting",result.get("smeltingCount"),"searchMs",ms));
    }
    private void survival() throws Exception {
        craft("planks",16);
        require(qty(inventory(),"oak_planks")==16 && qty(inventory(),"oak_log")==0,"planks");
        craft("crafting_table",1);
        craft("stick",4);
        craft("wooden_pickaxe",1);
        var wood=inventory();
        require(qty(wood,"wooden_pickaxe")==1 && qty(wood,"stick")==2 && qty(wood,"oak_planks")==7,"wood balance");
        pass(Map.of("inventory",wood));
        var stone=tool("mine_block",Map.of("block","stone","count",11));
        require(qty(inventory(),"cobblestone")==11 && stone.get("broken").getAsInt()==11,"stone balance");
        craft("stone_pickaxe",1);
        craft("furnace",1);
        var tier=inventory();
        require(qty(tier,"stone_pickaxe")==1 && qty(tier,"furnace")==1 && qty(tier,"cobblestone")==0 && qty(tier,"stick")==0,"tier balance");
        pass(Map.of("inventory",tier,"mine",stone));
    }
    private void durable() throws Exception {
        var sample=main(()->{
            place(bot.player().blockPosition().east(2),Blocks.CRAFTING_TABLE);
            return DurableFixture.prepare(bot.player());
        });
        var result=tool("craft_item",Map.of("item",sample.output(),"count",sample.amount(),"recipe_id",sample.recipe(),"force_table",true));
        int damage=main(()->sample.verify(bot.player()));
        require(result.get("crafted").getAsInt()==sample.amount(),"durable output");
        pass(Map.of("recipe",sample.recipe(),"output",sample.output(),"tool",sample.tool(),"before",sample.damage(),
            "after",damage,"inventory",inventory()));
    }
    private record FurnaceCase(String input,String output,int quantity,BlockPos chest) {}
    private FurnaceCase prepareFurnace() {
        var p=bot.player();
        if (gto) {
            p.getInventory().clearContent();
            p.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
            p.getInventory().add(new ItemStack(Items.FURNACE));
        }
        var chest=p.blockPosition().west(2);
        place(chest,Blocks.CHEST);
        for (var item:List.of(Items.RAW_IRON,Items.SAND,Items.COBBLESTONE,Items.BEEF,Items.POTATO)) {
            var input=new ItemStack(item);
            var c=new SimpleContainer(input.copy());
            var recipe=p.level().getRecipeManager().getRecipeFor(RecipeType.SMELTING,c,p.level());
            if (recipe.isEmpty()) continue;
            var output=recipe.get().assemble(c,p.level().registryAccess());
            if (!gto) require(item==Items.RAW_IRON && output.is(Items.IRON_INGOT) && output.getCount()==1,"iron recipe");
            var fixture=new FurnaceCase(shortName(input),shortName(output),output.getCount(),chest);
            p.getInventory().add(input);
            p.getInventory().add(new ItemStack(Items.COAL));
            return fixture;
        }
        throw new IllegalStateException("no furnace fixture recipe");
    }
    private JsonArray inspect(BlockPos at) throws IOException {
        var data=call("/tool",Map.of("tool","inspect_block","args",Map.of("x",at.getX(),"y",at.getY(),"z",at.getZ())));
        require(data.get("id").getAsString().equals("minecraft:chest") && data.get("hasBlockEntity").getAsBoolean(),"inspect chest");
        return data.getAsJsonArray("slots");
    }
    private void furnace() throws Exception {
        var f=main(this::prepareFurnace);
        var expected=inventory();
        require(qty(expected,f.input)==1 && qty(expected,"coal")==1 && qty(expected,f.output)==0 && inspect(f.chest).isEmpty(),"initial inventory");
        var smelt=tool("smelt_item",Map.of("item",f.input,"count",1));
        expected.remove(f.input);
        expected.remove("coal");
        expected.addProperty(f.output,f.quantity);
        require(smelt.get("recovered").getAsBoolean() && inventory().equals(expected),"smelt balance "+smelt);
        var transfer=Map.of("item",f.output,"count",f.quantity);
        tool("store_in_chest",transfer);
        var slots=inspect(f.chest);
        var stored=expected.deepCopy();
        stored.remove(f.output);
        require(slots.size()==1 && slots.get(0).getAsJsonObject().get("item").getAsString().equals(f.output)
            && slots.get(0).getAsJsonObject().get("count").getAsInt()==f.quantity && inventory().equals(stored),"store balance");
        tool("take_from_chest",transfer);
        require(inventory().equals(expected) && inspect(f.chest).isEmpty(),"take balance");
        pass(Map.of("inventory",expected,"chest",slots,"smelt",smelt));
    }
    private void interrupt() throws Exception {
        var request=Map.of("tool","explore","args",Map.of("distance",28),"request_id",UUID.randomUUID().toString());
        var first=call("/tool",request);
        var id=first.get("task_id").getAsString();
        require(call("/tool",request).get("task_id").getAsString().equals(id),"duplicate execution");
        call("/tool",Map.of("tool","search_recipes","args",Map.of("item","stick")));
        call("/tool",Map.of("tool","inspect_block","args",Map.of("x",origin.getX(),"y",origin.getY()-1,"z",origin.getZ())));
        var voxels=call("/voxels",null);
        require(voxels.getAsJsonObject("activeTask").get("task_id").getAsString().equals(id)
            && voxels.getAsJsonArray("blocks").size()==2475 && voxels.get("path").isJsonArray()
            && voxels.has("targetBlock") && voxels.has("inventory"),"queries interrupted task or voxels incomplete");
        int before=tick;
        var stop=call("/stop",Map.of("reason","selftest"));
        int elapsed=tick-before;
        require(elapsed<=2 && stop.get("stopped_task_id").getAsString().equals(id),"stop latency "+elapsed);
        var task=call("/task?id="+id,null).getAsJsonObject("task");
        require(task.get("status").getAsString().equals("stopped"),"not stopped");
        require(call("/tool",request).get("task_id").getAsString().equals(id),"replay after stop");
        await("task_started/"+id);
        await("task_stopped/"+id);
        pass(Map.of("task_id",id,"stopTicks",elapsed,"events",List.copyOf(events)));
    }
}
