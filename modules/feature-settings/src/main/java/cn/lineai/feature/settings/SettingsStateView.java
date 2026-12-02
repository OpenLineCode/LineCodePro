package cn.lineai.feature.settings;

/**
 * Implemented by settings pages that reflect the shared settings state.
 *
 * <p>The host renders every visible page through this contract instead of branching on concrete
 * page classes, so a new settings screen does not grow the app shell.</p>
 */
public interface SettingsStateView {

    /**
     * Syncs the page controls to the given settings state.
     *
     * @param state current settings state from the presenter
     */
    void render(SettingsState state);
}
