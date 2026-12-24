package autismclient.api.module;

public final class ActionSetting extends Setting<Void, ActionSetting> {
    public ActionSetting(String id, String name, Runnable action) {}
    public ActionSetting buttonLabel(String text) { return this; }
}
