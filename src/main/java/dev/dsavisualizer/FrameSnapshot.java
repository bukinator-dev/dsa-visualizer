package dev.dsavisualizer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Values read from one paused stack frame: arrays/strings/lists, int variables, and (where the reader supports it)
 * 2D grids, maps/sets, an object graph of linked nodes (linked lists, trees), every simple variable, and the call stack.
 */
public final class FrameSnapshot {
    /** An array (or a String shown as a char array). */
    record ArrayData(String name, List<String> values, int length, boolean isString) {}

    /** A 2D array; {@code rows} holds at most {@link FrameReader#MAX_GRID} x {@link FrameReader#MAX_GRID} cells. */
    record GridData(String name, List<List<String>> rows, int rowCount, int colCount) {}

    /** A map or set. For sets the value of each entry is null. Entries are in iteration order. */
    record MapData(String name, String kind, List<Entry> entries, int size) {
        record Entry(String key, String value) {}
    }

    /**
     * One object of a linked structure (list node, tree node, graph node).
     * {@code links}: field name (or {@code children[i]}) → id of the target node, or {@link #NULL} for null.
     */
    record Node(long id, String type, String value, Map<String, Long> links) {}

    static final long NULL = -1;

    final Map<String, ArrayData> arrays = new LinkedHashMap<>();
    final Map<String, Integer> ints = new LinkedHashMap<>();
    /** Shape of a sequence in {@link #arrays}: "list", "stack", "queue", "deque", "heap" (absent = plain array/string). */
    final Map<String, String> arrayKinds = new LinkedHashMap<>();
    final Map<String, GridData> grids = new LinkedHashMap<>();
    final Map<String, MapData> maps = new LinkedHashMap<>();
    /** All nodes reachable from the frame's reference variables, by object id. */
    final Map<Long, Node> nodes = new LinkedHashMap<>();
    /** Reference variable → node id it points to ({@link #NULL} for a null node variable). */
    final Map<String, Long> refs = new LinkedHashMap<>();
    /** Every variable as display text, in frame order (for the variables table). */
    final Map<String, String> scalars = new LinkedHashMap<>();
    /** Methods on the stack, innermost first (only frames of the recorded file's classes). */
    final List<String> callStack = new ArrayList<>();
    /** Identifies the method invocation: method name + signature + stack depth. */
    String methodKey = "";

    boolean has(String name) {
        return scalars.containsKey(name) || ints.containsKey(name) || arrays.containsKey(name)
                || grids.containsKey(name) || maps.containsKey(name) || refs.containsKey(name);
    }
}
