package dev.dsavisualizer;

import com.intellij.openapi.vfs.VirtualFile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The steps recorded for one Run with Arrows: a snapshot per executed line of one file. */
public abstract class Recording {
    public record Step(int line, FrameSnapshot snapshot) {}

    final VirtualFile file;
    final int maxSteps;
    final List<Step> steps = Collections.synchronizedList(new ArrayList<>());
    volatile boolean hitLimit;

    protected Recording(VirtualFile file, int maxSteps) {
        this.file = file;
        this.maxSteps = maxSteps;
    }

    /** Adds a step; returns false once the limit is reached (the caller should stop recording). */
    protected boolean add(Step step) {
        if (hitLimit) return false;
        steps.add(step);
        if (steps.size() >= maxSteps) hitLimit = true;
        return !hitLimit;
    }
}
