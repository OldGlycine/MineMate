package dev.minemate.mateforge.bridge;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

public final class EventStream {
    private static final Gson JSON = new Gson();
    private final Set<BlockingQueue<Map<String,Object>>> clients = ConcurrentHashMap.newKeySet();
    private final Deque<Map<String,Object>> recent = new ArrayDeque<>();
    public String lastChat = "";

    public List<?> recent() { return List.copyOf(recent); }

    private static Map<String,Object> event(String type, Map<String,?> fields) {
        var value = new LinkedHashMap<String,Object>(fields);
        value.put("type",type);
        value.put("ts",System.currentTimeMillis());
        return value;
    }
    // Server thread only. Slow readers never hold up the tick.
    public void emit(String type, Map<String,?> fields) {
        var value = event(type,fields);
        if (recent.size() == 12) recent.removeFirst();
        recent.addLast(value);
        for (var q : clients) if (!q.offer(value)) {
            q.poll();
            q.offer(value);
        }
    }
    public void chat(String sender, String message, boolean self) {
        lastChat = message;
        emit("chat",Map.of("sender",sender,"message",message,"self",self));
    }
    public void closeAll() {
        emit("world_closing", Map.of("reason", "server_stopping"));
    }
    public void serve(HttpExchange req) throws IOException {
        var q = new ArrayBlockingQueue<Map<String,Object>>(64);
        clients.add(q);
        try {
            req.getResponseHeaders().set("Content-Type","text/event-stream; charset=utf-8");
            req.sendResponseHeaders(200,0);
            var out = req.getResponseBody();
            var frame = event("connected",Map.of());
            while (!Thread.currentThread().isInterrupted()) {
                String s = "event: "+frame.get("type")+"\ndata: "+JSON.toJson(frame)+"\n\n";
                out.write(s.getBytes(StandardCharsets.UTF_8));
                out.flush();
                if ("world_closing".equals(frame.get("type"))) break;
                frame = q.poll(10,TimeUnit.SECONDS);
                if (frame == null) frame = event("heartbeat",Map.of());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally { clients.remove(q); }
    }
}
