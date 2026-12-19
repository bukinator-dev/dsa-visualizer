package dev.dsavisualizer;

import java.awt.Color;
import java.util.List;
import java.util.Set;

/** What one block of arrows shows: an array's cells and the pointers into it. */
record ArrayView(String name,
                 List<String> values,
                 int length,
                 boolean isString,
                 List<Pointer> pointers,
                 Set<Integer> changedCells,
                 int xStart) {

    record Pointer(String name, int index, Integer previousIndex, Color color) {}
}
