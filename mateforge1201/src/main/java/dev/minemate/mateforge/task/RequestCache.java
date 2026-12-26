package dev.minemate.mateforge.task;

import java.util.LinkedHashMap;
import java.util.function.LongSupplier;

/** Server-thread replay window, bounded by both age and count. */
public final class RequestCache<T> {
    private record Value<T>(long time,T result) {}
    private final LinkedHashMap<String,Value<T>> cache=new LinkedHashMap<>();
    private final LongSupplier clock;
    private final int limit;
    private final long ttl;

    public RequestCache() { this(System::nanoTime,128,300_000_000_000L); }
    RequestCache(LongSupplier clock,int limit,long ttl) {
        this.clock=clock; this.limit=limit; this.ttl=ttl;
    }
    public T get(String key) {
        var value=cache.get(key);
        if (value==null) return null;
        if (clock.getAsLong()-value.time<ttl) return value.result;
        cache.remove(key);
        return null;
    }
    public void put(String key,T result) {
        if (key.isBlank()) return;
        cache.put(key,new Value<>(clock.getAsLong(),result));
        if (cache.size()>limit) cache.remove(cache.keySet().iterator().next());
    }
}
