package io.github.axyom.openwig;

import bml.preferences.Page;
import bml.preferences.PreferenceProvider;
import bml.preferences.Preferences;
import bml.preferences.Section;

/** OpenWig's controls in Bitwig's Settings (Framework: Settings), on the shared Mods page. */
public final class OpenwigSettings implements PreferenceProvider {
    @Override
    public void declare(Preferences preferences) {
        Page mods = preferences.page("mods", "Mods"); // the shared page: same ID and label in every mod
        Section mine = preferences.section(mods, "openwig", "OpenWig Bridge");
        preferences.checkbox("mod_tools", "Mod tools: let MCP clients write, build and install mods")
                .in(mine)
                .value(ModTools::enabled, ModTools::setEnabled);
    }
}
