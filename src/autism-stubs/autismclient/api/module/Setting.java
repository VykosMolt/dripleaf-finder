package autismclient.api.module;

@SuppressWarnings("unchecked")
public abstract class Setting<T, S extends Setting<T, S>> {
    public final S description(String text) { return (S) this; }
    public final S unit(String unit) { return (S) this; }
    public final S readonlySummary() { return (S) this; }
    public final S availableOffline() { return (S) this; }
    public final S requiresWorld() { return (S) this; }
    public final S keepOnReset() { return (S) this; }
}
