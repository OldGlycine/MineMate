package dev.minemate.mateforge.task;

import java.util.concurrent.atomic.AtomicReference;

public final class CancellationToken {
    private final long generation;
    private final AtomicReference<String> reason = new AtomicReference<>();

    public CancellationToken(long generation) { this.generation = generation; }
    public void cancel(String why) { reason.compareAndSet(null, why); }
    public String reason() { return reason.get(); }
    public boolean valid(long current) { return current == generation && reason() == null; }
}
