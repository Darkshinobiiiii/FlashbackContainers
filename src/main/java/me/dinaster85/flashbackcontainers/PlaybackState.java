package me.dinaster85.flashbackcontainers;

import com.moulberry.flashback.playback.ReplayServer;
import net.minecraft.client.Minecraft;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

// Written by the replay server thread, read by the render thread.
// Both are in the same JVM, so volatile is enough (the mouse queue is synchronized).
public class PlaybackState {

    // state == null means nothing is open, animatable == false when it came from seeking
    public record Snapshot(ContainerState state, int localPlayerId, long version, boolean animatable) {}

    // mouse points of one tick, jumpId changes when they must not be smoothed from the previous ones (seeking)
    public record Mouse(List<ActionContainerMouse.Point> points, long jumpId) {}

    // The replay server ticks on its own clock. Keeping one tick in reserve stops the cursor from
    // freezing and then jumping when two server ticks land between two client ticks.
    private static final int MAX_BUFFERED_MOUSE = 2;

    private static final AtomicLong version = new AtomicLong();
    private static final Deque<Mouse> mouseQueue = new ArrayDeque<>();
    private static volatile Snapshot current;
    private static volatile boolean hasMouse = false;
    private static volatile WeakReference<ReplayServer> recordedServer = new WeakReference<>(null);
    private static long jumps = 0;

    public static Snapshot get() { return current; }
    public static boolean hasMouse() { return hasMouse; }

    // true if the replay that is playing was recorded with this addon
    public static boolean isRecordedReplay() {
        ReplayServer server = recordedServer.get();
        return server != null && server == Minecraft.getInstance().getSingleplayerServer();
    }

    public static void markRecorded(ReplayServer server) {
        if (recordedServer.get() != server) recordedServer = new WeakReference<>(server);
    }

    public static void set(ContainerState state, int localPlayerId, boolean animatable) {
        Snapshot previous = current;
        if (previous != null && previous.localPlayerId() == localPlayerId) {
            if (previous.state() == null && state == null) return;
            if (state != null && state.sameContents(previous.state())) return;
        }

        if (state == null) clearMouse();
        current = new Snapshot(state, localPlayerId, version.incrementAndGet(), animatable);
    }

    public static void setData(int containerId, int[] data, boolean animatable) {
        Snapshot previous = current;
        if (previous == null || previous.state() == null || previous.state().containerId() != containerId) return;

        current = new Snapshot(previous.state().withData(data), previous.localPlayerId(), version.incrementAndGet(), animatable);
    }

    public static synchronized void setMouse(List<ActionContainerMouse.Point> points, boolean jump) {
        if (jump) {
            jumps++;
            mouseQueue.clear();
        }
        mouseQueue.add(new Mouse(List.copyOf(points), jumps));
        while (mouseQueue.size() > MAX_BUFFERED_MOUSE) mouseQueue.poll();
        hasMouse = true;
    }

    // one tick's worth of movement, null if the server has not produced a new one yet
    public static synchronized Mouse nextMouse() {
        return mouseQueue.poll();
    }

    private static synchronized void clearMouse() {
        mouseQueue.clear();
        hasMouse = false;
        jumps++;
    }

    // Flashback rewound to a snapshot, whatever was open is not valid anymore
    public static void clear() {
        current = null;
        clearMouse();
    }
}
