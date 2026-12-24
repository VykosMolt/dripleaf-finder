package autismclient.api;

import autismclient.modules.Module;

public abstract class SimpleAddon extends AutismAddon {
    protected SimpleAddon(int apiVersion, String id) {}
    protected abstract void initialize();
    protected final AddonRegistrationResult registerModule(Module module) { return null; }
}
