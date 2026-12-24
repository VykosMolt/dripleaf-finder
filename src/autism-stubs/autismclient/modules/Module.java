package autismclient.modules;

import autismclient.api.module.Setting;

public abstract class Module {
    public final boolean isEnabled() { return false; }
    public final void setEnabled(boolean on) {}
    protected final <T, S extends Setting<T, S>> S add(S setting) { return setting; }
    public void onDisable() {}
    public boolean settingsShareable() { return true; }
    protected String externalSettingValue(String id) { return null; }
    protected boolean setExternalSettingValue(String id, String value) { return false; }
}
