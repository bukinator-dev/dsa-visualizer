package dev.dsavisualizer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Values read from one paused stack frame: its arrays/strings and its int variables. */
public final class FrameSnapshot {
    /** An array (or a String shown as a char array). */
    record ArrayData(String name, List<String> values, int length, boolean isString) {}

    final Map<String, ArrayData> arrays = new LinkedHashMap<>();
    final Map<String, Integer> ints = new LinkedHashMap<>();
    /** Identifies the method invocation: method name + signature + stack depth. */
    String methodKey = "";
}
