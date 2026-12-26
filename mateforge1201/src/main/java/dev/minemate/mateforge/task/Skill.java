package dev.minemate.mateforge.task;

public interface Skill {
    /** Advance one server tick. A non-null result completes this task. */
    Object tick();
    default void close() {}
}
