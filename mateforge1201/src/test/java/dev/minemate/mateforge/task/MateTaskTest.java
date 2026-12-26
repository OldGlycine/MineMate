package dev.minemate.mateforge.task;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MateTaskTest {
    @Test void generationAndFirstCancellationWin() {
        var token=new CancellationToken(3);
        assertTrue(token.valid(3));
        assertFalse(token.valid(4));
        token.cancel("stop");
        token.cancel("preempted");
        assertFalse(token.valid(3));
        assertEquals("stop",token.reason());
    }
    @Test void taskSchemaAndCompletion() {
        var task=new MateTask(42,"craft_item",new JsonObject());
        var initial=task.snapshot();
        assertEquals(Set.of("task_id","tool","args","status","stage","elapsed_s","progress","result","error","logs"),initial.keySet());
        for (int i=0;i<9;i++) task.stage("s"+i);
        assertFalse(task.done.isDone());
        task.finish("completed",Map.of("crafted",1),null);
        assertTrue(task.done.isDone());
        assertEquals("t_42",task.id);
        assertEquals("running",initial.get("status"));
        assertEquals(1d,task.progress);
        assertEquals(List.of("s3","s4","s5","s6","s7","s8"),task.snapshot().get("logs"));
    }
    @Test void rejectNonFiniteCoordinates() {
        var args=new JsonObject();
        args.addProperty("x","NaN");
        var task=new MateTask(1,"go_to",args);
        assertThrows(IllegalArgumentException.class,()->task.number("x",0));
    }
}
