package dev.dsavisualizer;

import com.intellij.debugger.engine.DebugProcess;
import com.intellij.debugger.engine.DebugProcessImpl;
import com.intellij.debugger.engine.events.SuspendContextCommandImpl;
import com.intellij.debugger.engine.requests.RequestManagerImpl;
import com.intellij.debugger.requests.ClassPrepareRequestor;
import com.intellij.debugger.ui.breakpoints.FilteredRequestor;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.vfs.VirtualFile;
import com.sun.jdi.*;
import com.sun.jdi.event.LocatableEvent;
import com.sun.jdi.request.BreakpointRequest;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Records every executed line of the classes in one source file, without stopping the program:
 * puts a silent breakpoint on each line, takes a snapshot of the frame when it is hit, and lets the program continue.
 */
final class Recorder implements FilteredRequestor, ClassPrepareRequestor {
    private static final Logger LOG = Logger.getInstance(Recorder.class);
    static final int MAX_STEPS = 5000;

    record Step(int line, FrameSnapshot snapshot) {}

    final VirtualFile file;
    private final List<String> classNames;
    final List<Step> steps = Collections.synchronizedList(new ArrayList<>());
    private final Set<ReferenceType> instrumented = ConcurrentHashMap.newKeySet();
    private volatile boolean attached;
    volatile boolean hitLimit;
    private DebugProcessImpl process;

    Recorder(VirtualFile file, List<String> classNames) {
        this.file = file;
        this.classNames = classNames;
    }

    /** Call on the debugger manager thread once the VM is attached. */
    void attach(DebugProcessImpl process) {
        if (attached) return;
        attached = true;
        this.process = process;
        RequestManagerImpl requests = process.getRequestsManager();
        for (String name : classNames) {
            requests.callbackOnPrepareClasses(this, name);
            requests.callbackOnPrepareClasses(this, name + "$*");
        }
        for (ReferenceType type : process.getVirtualMachineProxy().allClasses()) {
            for (String name : classNames) {
                if (type.name().equals(name) || type.name().startsWith(name + "$")) processClassPrepare(process, type);
            }
        }
    }

    @Override
    public void processClassPrepare(DebugProcess debugProcess, ReferenceType type) {
        if (!instrumented.add(type)) return;
        RequestManagerImpl requests = ((DebugProcessImpl) debugProcess).getRequestsManager();
        try {
            // one breakpoint per (method, line): the first bytecode of that line
            Map<String, Location> firstPerLine = new LinkedHashMap<>();
            for (Location loc : type.allLineLocations()) {
                String key = loc.method().name() + loc.method().signature() + ":" + loc.lineNumber();
                Location old = firstPerLine.get(key);
                if (old == null || loc.codeIndex() < old.codeIndex()) firstPerLine.put(key, loc);
            }
            for (Location loc : firstPerLine.values()) {
                if (loc.lineNumber() <= 0) continue;
                BreakpointRequest request = requests.createBreakpointRequest(this, loc);
                requests.enableRequest(request);
            }
        } catch (AbsentInformationException e) {
            LOG.info("No line info for " + type.name() + " (compiled without -g?)");
        } catch (Exception e) {
            LOG.warn("Could not instrument " + type.name(), e);
        }
    }

    @Override
    public boolean processLocatableEvent(SuspendContextCommandImpl action, LocatableEvent event) {
        if (hitLimit) return false;
        try {
            ThreadReference thread = event.thread();
            FrameSnapshot snap = FrameReader.read(thread.frame(0), thread.frameCount());
            steps.add(new Step(event.location().lineNumber() - 1, snap));
            if (steps.size() >= MAX_STEPS) {
                hitLimit = true;
                if (process != null) process.getRequestsManager().deleteRequest(this);
            }
        } catch (Exception e) {
            LOG.debug("Could not record step", e);
        }
        return false; // never stop the program
    }

    @Override
    public String getSuspendPolicy() {
        return "SuspendThread";
    }
}
