package dev.minemate.mateforge.task;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RequestCacheTest {
    @Test void retriesReuseTaskUntilExpiry() {
        var clock=new AtomicLong();
        var cache=new RequestCache<Object>(clock::get,2,100);
        var task=new Object();
        cache.put("id",task);
        clock.set(99);
        assertSame(task,cache.get("id"));
        clock.incrementAndGet();
        assertNull(cache.get("id"));
    }
    @Test void boundedHistoryAndNoImplicitDeduplication() {
        var cache=new RequestCache<Integer>(()->0,2,100);
        cache.put("a",1);
        cache.put("b",2);
        cache.put("",0);
        assertNull(cache.get(""));
        assertEquals(1,cache.get("a"));
        cache.put("c",3);
        assertNull(cache.get("a"));
        assertEquals(2,cache.get("b"));
        assertEquals(3,cache.get("c"));
    }
}
