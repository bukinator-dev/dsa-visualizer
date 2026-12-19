package dev.dsavisualizer;

import com.intellij.ide.util.PropertiesComponent;

final class PointerArrowsSettings {
    private static final String KEY = "dev.dsavisualizer.enabled";

    private PointerArrowsSettings() {}

    static boolean isEnabled() {
        return PropertiesComponent.getInstance().getBoolean(KEY, true);
    }

    static void setEnabled(boolean enabled) {
        PropertiesComponent.getInstance().setValue(KEY, enabled, true);
    }
}
